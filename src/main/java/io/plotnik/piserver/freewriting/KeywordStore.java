package io.plotnik.piserver.freewriting;

import java.nio.file.*;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;

import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.*;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteOpenMode;
import org.sqlite.SQLiteDataSource;

import io.plotnik.piserver.config.FwConfig;
import io.plotnik.piserver.freewriting.dao.FwDate;
import io.plotnik.piserver.freewriting.dao.KeywordMapper;

/** Opens a fresh connection for each operation; no state survives database handoff. */
@Service
public class KeywordStore {
    private final Path file;
    private final SqlSessionFactory sessions;

    @Autowired
    public KeywordStore(FwConfig config, @Value("${freewriting.keywords}") String folder) {
        this(config.path().resolve(folder).resolve("diary.sqlite3"));
    }

    public KeywordStore(Path file) {
        this.file = file.toAbsolutePath();
        Configuration configuration = new Configuration(new Environment("sqlite",
                new JdbcTransactionFactory(), new SQLiteDataSource()));
        configuration.setLocalCacheScope(LocalCacheScope.STATEMENT);
        configuration.setCacheEnabled(false);
        configuration.addMapper(KeywordMapper.class);
        sessions = new SqlSessionFactoryBuilder().build(configuration);
        validate();
    }

    Connection connect(boolean write) throws SQLException {
        if (!Files.isRegularFile(file)) throw new SQLException("Keyword database is missing: " + file);
        SQLiteConfig config = new SQLiteConfig();
        config.resetOpenMode(SQLiteOpenMode.CREATE);
        config.enforceForeignKeys(true);
        config.setSynchronous(SQLiteConfig.SynchronousMode.FULL);
        config.setBusyTimeout(1000);
        config.setTransactionMode(write ? SQLiteConfig.TransactionMode.IMMEDIATE : SQLiteConfig.TransactionMode.DEFERRED);
        Connection c = config.createConnection("jdbc:sqlite:" + file);
        try {
            if (!"1".equals(pragma(c, "foreign_keys"))) throw new SQLException("Foreign keys must be enabled");
            if (!"delete".equalsIgnoreCase(pragma(c, "journal_mode"))) throw new SQLException("Keyword database requires DELETE journal mode");
            if (!"2".equals(pragma(c, "user_version"))) throw new SQLException("Keyword database requires schema version 2");
            return c;
        } catch (Exception e) {
            c.close();
            throw e;
        }
    }

    private static String pragma(Connection c, String name) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("PRAGMA " + name)) {
            return r.next() ? r.getString(1) : null;
        }
    }

    public void validate() {
        try (Connection c = connect(false)) {
            SchemaValidator.validate(c);
        } catch (SQLException e) {
            throw new IllegalStateException("Invalid keyword database: " + e.getMessage(), e);
        }
        read(m -> { m.names(); m.aliases(); return null; });
    }

    private <T> T transaction(boolean write, Function<KeywordMapper, T> work) {
        try (Connection c = connect(write)) {
            c.setAutoCommit(false); // Driver starts BEGIN IMMEDIATE for writes, DEFERRED for reads.
            try (SqlSession session = sessions.openSession(c)) {
                try {
                    T result = work.apply(session.getMapper(KeywordMapper.class));
                    session.commit(true);
                    return result;
                } catch (RuntimeException e) {
                    session.rollback(true);
                    throw e;
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Keyword database operation failed: " + e.getMessage(), e);
        }
    }

    private <T> T read(Function<KeywordMapper, T> work) { return transaction(false, work); }

    static String resolve(KeywordMapper m, String name) {
        Set<String> visited = new HashSet<>();
        while (true) {
            if (!visited.add(name)) throw new IllegalArgumentException("Keyword alias cycle: " + name);
            String target = m.target(name);
            if (target == null) return name;
            if (!name.equals(KeywordNames.normalize(name)) || m.isTag(name)
                    || !target.equals(KeywordNames.normalize(target)) || target.isEmpty())
                throw new IllegalArgumentException("Malformed keyword alias: " + name);
            name = target;
        }
    }

    public List<String> names() { return read(KeywordMapper::names); }

    public List<String> filtered(String filter) {
        String needle = KeywordNames.normalize(filter);
        return read(m -> {
            Set<String> names = new TreeSet<>(m.names());
            Set<String> result = new TreeSet<>();
            names.stream().filter(n -> n.contains(needle)).forEach(result::add);
            for (String alias : m.aliases()) {
                if (alias.contains(needle)) {
                    String canonical = resolve(m, alias);
                    if (names.contains(canonical)) result.add(canonical);
                }
            }
            return new ArrayList<>(result);
        });
    }

    public List<String> noteTags(LocalDate date) { return read(m -> m.noteTags(FwDate.format(date))); }

    public List<LocalDate> dates(String name) {
        return read(m -> m.dates(resolve(m, KeywordNames.required(name))).stream().map(FwDate::parse).toList());
    }

    public void replace(LocalDate date, List<String> names) {
        transaction(true, m -> {
            List<Long> entries = m.entries(FwDate.format(date));
            if (entries.size() != 1) throw new IllegalArgumentException(entries.isEmpty()
                    ? "No indexed entry for date " + date : "Ambiguous indexed entries for date " + date);
            if (names == null) throw new IllegalArgumentException("Keyword list must not be null");
            Set<String> canonical = new LinkedHashSet<>();
            for (String name : names) canonical.add(resolve(m, KeywordNames.required(name)));
            long id = entries.getFirst();
            m.clear(id);
            for (String name : canonical) {
                m.ensureTag(name);
                m.assign(id, name);
            }
            return null;
        });
    }
}
