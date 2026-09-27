package io.plotnik.piserver.freewriting;

import java.nio.file.*;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class KeywordStoreTest {
    @TempDir Path directory;
    Path file;
    KeywordStore store;
    final LocalDate date = LocalDate.parse("2026-09-01");

    @BeforeEach void setup() throws Exception {
        file = KeywordFixture.create(directory);
        store = new KeywordStore(file);
    }

    void sql(String sql) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file); Statement s = c.createStatement()) { s.execute(sql); }
    }

    List<String> rows(String sql) throws Exception {
        List<String> result = new ArrayList<>();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file); Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            while (r.next()) {
                List<String> row = new ArrayList<>();
                for (int i=1;i<=r.getMetaData().getColumnCount();i++) row.add(r.getString(i));
                result.add(String.join("|", row));
            }
        }
        return result;
    }

    @AfterEach void integrity() throws Exception {
        assertEquals(List.of("ok"), rows("PRAGMA integrity_check"));
        assertEquals(List.of(), rows("PRAGMA foreign_key_check"));
    }

    @Test void rejectsMissingWithoutCreatingFile() {
        Path missing = directory.resolve("missing.sqlite3");
        assertThrows(IllegalStateException.class, () -> new KeywordStore(missing));
        assertFalse(Files.exists(missing));
    }

    @Test void rejectsVersionSchemaAndJournal() throws Exception {
        sql("PRAGMA user_version=1");
        assertThrows(IllegalStateException.class, () -> new KeywordStore(file));
        sql("PRAGMA user_version=2");
        sql("DROP INDEX entries_diary_date");
        assertThrows(IllegalStateException.class, () -> new KeywordStore(file));
        sql("CREATE INDEX entries_diary_date ON entries(diary_date)");
        sql("PRAGMA journal_mode=WAL");
        assertThrows(IllegalStateException.class, () -> new KeywordStore(file));
        sql("PRAGMA journal_mode=DELETE");
    }

    @Test void verifiesEveryConnectionAndForeignKeyBehavior() throws Exception {
        for (int i=0;i<2;i++) {
            try (Connection c = store.connect(false); Statement s = c.createStatement()) {
                for (String[] expectation : new String[][]{{"foreign_keys","1"},{"synchronous","2"},{"busy_timeout","1000"}}) {
                    try (ResultSet r=s.executeQuery("PRAGMA " + expectation[0])) { assertTrue(r.next()); assertEquals(expectation[1],r.getString(1)); }
                }
                assertThrows(SQLException.class, () -> s.execute("DELETE FROM tags WHERE name='old'"));
                assertThrows(SQLException.class, () -> s.execute("INSERT INTO entry_tags VALUES(99,99)"));
            }
        }
        try (Connection c = store.connect(true); Statement s = c.createStatement()) { s.execute("DELETE FROM entries WHERE id=3000000001"); }
        assertEquals(List.of(), rows("SELECT * FROM entry_tags WHERE entry_id=3000000001"));
    }

    @Test void resolvesChainsRecreatesTargetsAndPreservesEverythingElse() throws Exception {
        sql("INSERT INTO keyword_aliases VALUES('alias','middle'),('middle','target')");
        List<String> metadata = rows("SELECT * FROM entries ORDER BY id");
        List<String> schema = rows("SELECT type,name,sql FROM sqlite_schema ORDER BY name");
        assertEquals(List.of(), store.filtered("alias"));
        store.replace(date, List.of("ALIAS", "target", "new", "NEW"));
        assertEquals(List.of("new","target"), store.noteTags(date));
        assertEquals(List.of("target"), store.filtered("alias"));
        assertEquals(List.of(date), store.dates("ALIAS"));
        assertEquals(metadata, rows("SELECT * FROM entries ORDER BY id"));
        assertEquals(schema, rows("SELECT type,name,sql FROM sqlite_schema ORDER BY name"));
        assertEquals(List.of("other"), store.noteTags(date.plusDays(1)));
        assertEquals(List.of("alias|middle","middle|target"), rows("SELECT * FROM keyword_aliases ORDER BY alias"));
        store.replace(date, List.of());
        assertEquals(List.of(), store.noteTags(date));
        assertTrue(store.names().containsAll(List.of("old","new","target")));
        assertEquals(List.of("2"), rows("PRAGMA user_version"));
        assertEquals(List.of("delete"), rows("PRAGMA journal_mode"));
    }

    @Test void readsUnionButRejectsAmbiguousAndMissingDates() throws Exception {
        sql("INSERT INTO entries VALUES(3,'third','2026-09-01','h','f','t')");
        sql("INSERT INTO entry_tags VALUES(3,4000000001)");
        assertEquals(List.of("old","other"),store.noteTags(date));
        assertEquals(List.of(date,date.plusDays(1)),store.dates("other"));
        assertThrows(IllegalArgumentException.class, () -> store.replace(date,List.of("new")));
        assertThrows(IllegalArgumentException.class, () -> store.replace(date.minusDays(1),List.of()));
    }

    @Test void rejectsInvalidInputAndAliasesWithoutPartialChanges() throws Exception {
        for (List<String> invalid : Arrays.asList(null, List.of(""), List.of(" \u0085"), Arrays.asList("new", null)))
            assertThrows(IllegalArgumentException.class, () -> store.replace(date,invalid));
        sql("INSERT INTO keyword_aliases VALUES('a','b'),('b','a'),('bad',' BAD '),('self','self'),('old','other')");
        for (String alias : List.of("a","bad","self","old"))
            assertThrows(IllegalArgumentException.class, () -> store.replace(date,List.of("new",alias)));
        assertEquals(List.of("old"),store.noteTags(date));
        assertFalse(store.names().contains("new"));
    }

    @Test void rollsBackLateSqlFailureAndLockFailure() throws Exception {
        sql("CREATE TRIGGER fail_assignment BEFORE INSERT ON entry_tags WHEN (SELECT name FROM tags WHERE id=NEW.tag_id)='fail' BEGIN SELECT RAISE(ABORT,'forced late failure'); END");
        assertThrows(RuntimeException.class, () -> store.replace(date,List.of("new","fail")));
        assertEquals(List.of("old"),store.noteTags(date));
        assertFalse(store.names().contains("new"));
        try (Connection c = store.connect(true)) {
            c.setAutoCommit(false);
            assertThrows(RuntimeException.class, () -> store.replace(date,List.of("locked")));
            c.rollback();
        }
        assertEquals(List.of("old"),store.noteTags(date));
    }

    @Test void rejectsMissingTablesColumnsAndForeignKeys() throws Exception {
        sql("ALTER TABLE entries RENAME COLUMN content_hash TO wrong_hash");
        assertThrows(IllegalStateException.class, () -> new KeywordStore(file));
        sql("ALTER TABLE entries RENAME COLUMN wrong_hash TO content_hash");
        sql("DROP TABLE entry_tags");
        sql("CREATE TABLE entry_tags(entry_id INTEGER NOT NULL,tag_id INTEGER NOT NULL,PRIMARY KEY(entry_id,tag_id))");
        sql("CREATE INDEX entry_tags_tag_entry ON entry_tags(tag_id,entry_id)");
        assertThrows(IllegalStateException.class, () -> new KeywordStore(file));
        sql("DROP TABLE keyword_aliases");
        assertThrows(IllegalStateException.class, () -> new KeywordStore(file));
    }

    @Test void databaseFailurePreventsSpringStartup() {
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
            .withBean(KeywordStore.class, () -> new KeywordStore(directory.resolve("missing.sqlite3")))
            .run(context -> assertNotNull(context.getStartupFailure()));
    }

    @Test void seesExternalChangesWithoutReload() throws Exception {
        sql("INSERT INTO tags(name) VALUES('external')");
        assertTrue(store.names().contains("external"));
        sql("INSERT INTO entry_tags SELECT 3000000000,id FROM tags WHERE name='external'");
        assertEquals(List.of("external","old"),store.noteTags(date));
        sql("INSERT INTO keyword_aliases VALUES('lookup','external')");
        assertEquals(List.of("external"),store.filtered("lookup"));
        sql("UPDATE keyword_aliases SET canonical_name='other' WHERE alias='lookup'");
        assertEquals(List.of("other"),store.filtered("lookup"));
    }
}
