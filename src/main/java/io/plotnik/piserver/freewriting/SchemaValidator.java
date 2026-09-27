package io.plotnik.piserver.freewriting;

import java.sql.*;
import java.util.*;

/** Checks the schema contract without creating, migrating, or repairing objects. */
final class SchemaValidator {
    private SchemaValidator() {}

    static void validate(Connection c) throws SQLException {
        table(c, "entries", Map.of("id", "INTEGER:0:1", "path", "TEXT:1:0",
                "diary_date", "TEXT:1:0", "content_hash", "TEXT:1:0",
                "fingerprint", "TEXT:1:0", "indexed_at", "TEXT:1:0"));
        table(c, "tags", Map.of("id", "INTEGER:0:1", "name", "TEXT:1:0"));
        table(c, "entry_tags", Map.of("entry_id", "INTEGER:1:1", "tag_id", "INTEGER:1:2"));
        table(c, "keyword_aliases", Map.of("alias", "TEXT:1:1", "canonical_name", "TEXT:1:0"));
        index(c, "entries", null, true, List.of("path"));
        index(c, "tags", null, true, List.of("name"));
        index(c, "keyword_aliases", null, true, List.of("alias"));
        index(c, "entry_tags", null, true, List.of("entry_id", "tag_id"));
        index(c, "entries", "entries_diary_date", false, List.of("diary_date"));
        index(c, "entry_tags", "entry_tags_tag_entry", false, List.of("tag_id", "entry_id"));
        Set<String> foreignKeys = new HashSet<>();
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("PRAGMA foreign_key_list(entry_tags)")) {
            while (r.next()) foreignKeys.add(r.getString("from") + ":" + r.getString("table")
                    + ":" + r.getString("to") + ":" + r.getString("on_delete"));
        }
        if (!foreignKeys.equals(Set.of("entry_id:entries:id:CASCADE", "tag_id:tags:id:NO ACTION")))
            throw new SQLException("Invalid entry_tags foreign keys");
    }

    private static void table(Connection c, String name, Map<String, String> expected) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("SELECT type FROM sqlite_schema WHERE name=?")) {
            s.setString(1, name);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next() || !"table".equals(r.getString(1))) throw new SQLException("Missing table: " + name);
            }
        }
        Map<String, String> actual = new HashMap<>();
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("PRAGMA table_info(" + name + ")")) {
            while (r.next()) actual.put(r.getString("name"), r.getString("type").toUpperCase(Locale.ROOT)
                    + ":" + r.getInt("notnull") + ":" + r.getInt("pk"));
        }
        if (!actual.equals(expected)) throw new SQLException("Invalid columns or primary key in " + name);
    }

    private static void index(Connection c, String table, String name, boolean unique, List<String> columns) throws SQLException {
        List<String> candidates = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("PRAGMA index_list(" + table + ")")) {
            while (r.next()) {
                if ((name == null || name.equals(r.getString("name")))
                        && (r.getInt("unique") == 1) == unique && r.getInt("partial") == 0)
                    candidates.add(r.getString("name"));
            }
        }
        for (String candidate : candidates) {
            List<String> actual = new ArrayList<>();
            try (PreparedStatement s = c.prepareStatement("SELECT name FROM pragma_index_info(?) ORDER BY seqno")) {
                s.setString(1, candidate);
                try (ResultSet r = s.executeQuery()) { while (r.next()) actual.add(r.getString(1)); }
            }
            if (actual.equals(columns)) return;
        }
        throw new SQLException("Missing or invalid index on " + table + columns);
    }
}
