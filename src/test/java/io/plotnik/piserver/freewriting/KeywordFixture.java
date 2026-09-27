package io.plotnik.piserver.freewriting;

import java.nio.file.*;
import java.sql.*;

public final class KeywordFixture {
    public static Path create(Path directory) throws Exception {
        Files.createDirectories(directory);
        Path file = directory.resolve("diary.sqlite3");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE entries(id INTEGER PRIMARY KEY,path TEXT NOT NULL UNIQUE,diary_date TEXT NOT NULL,content_hash TEXT NOT NULL,fingerprint TEXT NOT NULL,indexed_at TEXT NOT NULL)");
            s.execute("CREATE TABLE tags(id INTEGER PRIMARY KEY,name TEXT NOT NULL UNIQUE)");
            s.execute("CREATE TABLE entry_tags(entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,tag_id INTEGER NOT NULL REFERENCES tags(id),PRIMARY KEY(entry_id,tag_id))");
            s.execute("CREATE TABLE keyword_aliases(alias TEXT PRIMARY KEY NOT NULL,canonical_name TEXT NOT NULL)");
            s.execute("CREATE INDEX entry_tags_tag_entry ON entry_tags(tag_id,entry_id)");
            s.execute("CREATE INDEX entries_diary_date ON entries(diary_date)");
            s.execute("PRAGMA user_version=2");
            s.execute("INSERT INTO entries VALUES(3000000000,'original/path','2026-09-01','hash','fingerprint','timestamp'),(3000000001,'other/path','2026-09-02','h2','f2','t2')");
            s.execute("INSERT INTO tags VALUES(4000000000,'old'),(4000000001,'other')");
            s.execute("INSERT INTO entry_tags VALUES(3000000000,4000000000),(3000000001,4000000001)");
        }
        return file;
    }
}
