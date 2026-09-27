# SQLite database contract

## Quick implementation brief

- Use the existing database, currently schema **2** (`PRAGMA user_version`); fail if the expected file is missing. Do not silently create an empty database.
- Preserve all four tables, indexes, entry metadata, and keyword aliases.
- Enable foreign keys on every connection. Keep **DELETE** journal mode and **FULL** synchronous writes.
- Normalize extracted keywords, resolve aliases, then deduplicate canonical names before writing relationships.
- Update an entry and its relationships atomically. Preserve aliases even when pruning all entries and tags.
- Use sequential handoff between applications unless a compatible cross-application operation lock is explicitly implemented.
- Do not invent hash, fingerprint, timestamp, or path-generation conventions: those belong to the original indexer and require verification in its source.

## Exact schema

The following DDL reproduces the observed version-2 schema. It is reference material, not a script to run against the existing database. SQLite also creates internal indexes for the UNIQUE and non-integer PRIMARY KEY constraints.

```sql
CREATE TABLE entries (
    id INTEGER PRIMARY KEY,
    path TEXT NOT NULL UNIQUE,
    diary_date TEXT NOT NULL,
    content_hash TEXT NOT NULL,
    fingerprint TEXT NOT NULL,
    indexed_at TEXT NOT NULL
);

CREATE TABLE tags (
    id INTEGER PRIMARY KEY,
    name TEXT NOT NULL UNIQUE
);

CREATE TABLE entry_tags (
    entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
    tag_id INTEGER NOT NULL REFERENCES tags(id),
    PRIMARY KEY (entry_id, tag_id)
);

CREATE INDEX entry_tags_tag_entry ON entry_tags(tag_id, entry_id);

CREATE TABLE keyword_aliases (
    alias TEXT PRIMARY KEY NOT NULL,
    canonical_name TEXT NOT NULL
);

CREATE INDEX entries_diary_date ON entries(diary_date);
```

There are no application triggers or views in the inspected database. The schema has no `AUTOINCREMENT`, explicit collation, date-format CHECK constraint, or automatic normalization. Application code must enforce the conventions below.

### `entries`: indexed diary files

| Column | Meaning and write contract |
| --- | --- |
| `id` | SQLite integer primary key. Use Java `long`/JDBC BIGINT-compatible access. Preserve an existing ID when updating an entry. |
| `path` | Unique file identifier/path stored by the indexer. Preserve exact text; this repository does not define whether paths are relative or absolute, their base directory, or separator policy. |
| `diary_date` | Diary date as zero-padded `YYYY-MM-DD` text. Multiple entries can share a date. Validate actual calendar dates; the app rejects year `0000`. |
| `content_hash` | Indexer-owned content-change metadata. The hash algorithm, input bytes, and encoding are not defined here. Preserve during keyword-only edits. |
| `fingerprint` | Indexer-owned extraction-configuration fingerprint used in unchanged-entry decisions. Its construction is not defined here. Preserve during keyword-only edits. |
| `indexed_at` | Indexer-owned indexing timestamp stored as text. The exact timestamp format and timezone contract are not defined here. Preserve during keyword-only edits. |

Diary body text is **not** stored in this database. There is no tag occurrence count, source-text offset, or extraction confidence. For new or reindexed entries, inspect the original indexer before generating metadata. Do not replace these values with placeholders or a newly chosen algorithm if round-trip compatibility is required.

### `tags`: current canonical keywords

`id` is an integer primary key; `name` is unique, non-null text. Names use the normalization contract below. SQL uniqueness uses the default binary comparison, so SQLite itself does not prevent differently cased or otherwise non-normalized duplicates.

A tag can exist with no relationships. Normal pruning may remove unused tags. Do not use IDs as durable identities across separate database copies or delete/recreate operations; aliases identify targets by **name**.

### `entry_tags`: many-to-many membership

Each row means “this entry has this keyword.” The composite primary key allows at most one membership per entry/tag pair. A keyword repeated in one diary file still counts once. An entry can have zero keywords.

With foreign keys enabled, deleting an entry cascades to its memberships. Deleting a tag with memberships is blocked: the tag foreign key has no delete cascade. Delete or transfer those memberships first. The `(tag_id, entry_id)` index supports reverse lookups; the primary-key index supports entry lookups.

### `keyword_aliases`: persistent merge decisions

`alias` is an old keyword name; `canonical_name` is its replacement. Both are normalized text. The target deliberately has **no foreign key** to `tags`: a canonical tag can be pruned and later recreated without losing the merge decision.

Example: after merging `москва` into `город`, store `москва → город`, remove the `москва` tag, and move its memberships to `город`. After subsequently merging `город` into `парк`, store both `москва → парк` and `город → парк`. 

Application invariants, not SQL constraints:

- No self-mappings or cycles.
- An alias should not simultaneously be an active `tags.name`.
- Retain mappings even if either name has no tag row, including after deleting every entry.
- A future extraction of an alias recreates only its final canonical tag, if needed.
- Defensively resolve chains from other writers; reject malformed mappings or cycles and roll back the update.

Search joins aliases to existing canonical tags, so an alias with an absent target is hidden from autocomplete until that tag reappears. Absence is valid and is not a reason to delete the alias.

## Keyword normalization for Java

Apply these operations in order:

1. Unicode **NFKC** normalization.
2. Full Unicode **case folding**, using the shared Unicode 15.1.0 case-fold mapping.
3. Split on the Python-compatible whitespace set below, remove empty pieces, and join with one ASCII space. This trims leading/trailing whitespace as well as collapsing runs.

Whitespace code points: `U+0009–000D`, `U+001C–0020`, `U+0085`, `U+00A0`, `U+1680`, `U+2000–200A`, `U+2028–2029`, `U+202F`, `U+205F`, `U+3000`. `U+FEFF` is not included.

The implementation and portable mapping are in `lib/normalization.ts` and `lib/casefold.json`. Give the Java agent these files along with this document. Iterate Unicode code points when applying the map. Java lowercasing alone is insufficient: for example, `Straße → strasse` and final sigma `ς → σ`. Verify the Java normalization library's Unicode data compatibility rather than assuming identical results across runtime versions. Reject empty normalized extracted names at the application boundary.

Compatibility example from the existing tests:

```text
Input (escaped): "  МОСКВА\n\u0085 Ａ Straße  ς "
Expected:       "москва a strasse σ"
```

Normalize incoming extracted names before alias lookup. Existing merge selections use exact stored canonical names; the merge function does not normalize free-text inputs.

## Reading from Java

Use prepared statements and bound values. Map IDs and counts to `long`; treat `diary_date` as `LocalDate` at the application boundary and store ISO date text. Use a read transaction when multiple queries must describe one consistent snapshot.

Inclusive date-range keyword frequencies:

```sql
SELECT t.name, COUNT(*) AS count
FROM entries e
JOIN entry_tags et ON et.entry_id = e.id
JOIN tags t ON t.id = et.tag_id
WHERE e.diary_date BETWEEN ? AND ?
GROUP BY t.id
ORDER BY count DESC, t.name ASC;
```

Because memberships are unique, this counts entries containing each keyword. It does not count days or word occurrences. Count entries separately to include entries without tags:

```sql
SELECT COUNT(*) FROM entries WHERE diary_date BETWEEN ? AND ?;
SELECT MIN(diary_date), MAX(diary_date) FROM entries;

SELECT t.id, t.name
FROM entry_tags et JOIN tags t ON t.id = et.tag_id
WHERE et.entry_id = ?
ORDER BY t.name;

SELECT canonical_name FROM keyword_aliases WHERE alias = ?;
```

Date bounds are NULL for an empty database. String date comparisons require the fixed date format above. Do not join aliases into frequency aggregation: aliases are resolution rules, not additional occurrences.

## Writing and reindexing from Java

For each connection, before starting a transaction, enable `PRAGMA foreign_keys=ON` and verify it returns `1`. Check `PRAGMA journal_mode` is `delete`; do not silently switch the shared file to WAL. Set `PRAGMA synchronous=FULL` for writes and a bounded busy timeout (e.g. 1000 ms).

Use a transaction for each logical update; an immediate write transaction matches mutation behavior of other apps that use this database. Configure this using the selected JDBC driver's supported transaction mode, or explicitly manage `BEGIN IMMEDIATE`/`COMMIT`/`ROLLBACK`. Do not accidentally combine an already-started JDBC transaction with another `BEGIN`. On any failure, roll back the entire logical update.

Recommended entry indexing sequence, all within the same transaction:

1. Locate the entry by exact `path`. Apply the original indexer's hash/fingerprint skip rules if implementing compatible incremental indexing.
2. Normalize extracted keywords. Resolve each through `keyword_aliases` to its final name, detecting cycles. Deduplicate the resolved names. Resolve from the database in this transaction, not a cache surviving database handoff.
3. Insert a new entry or update its metadata using the verified indexer conventions. Preserve an existing entry's ID. Avoid `INSERT OR REPLACE` on entries: its replacement semantics can remove memberships through the delete cascade.
4. Ensure a `tags` row exists for each canonical name and look up its ID. Recreate a missing canonical tag, never the alias tag.
5. Replace this entry's memberships with the resolved set, inserting each pair once. Do not delete other entries' memberships.
6. Optionally prune globally unused tags using the query below. Never prune aliases based on tag presence.
7. Commit only after every step succeeds.

```sql
DELETE FROM tags
WHERE NOT EXISTS (
    SELECT 1 FROM entry_tags et WHERE et.tag_id = tags.id
);
```

A keyword merge already updates stored memberships; it must not change `entries` metadata or force extraction of unchanged files. If the Java project maintains checkpoints, rebuild or reconcile them from the handed-off SQLite state rather than treating a stale checkpoint as authoritative.

## Implementing an equivalent keyword merge

Before the operation, serialize writers and create an integrity-checked backup. Within one immediate transaction, validate that source and target differ, both are existing tags, and neither is an alias. Recheck these conditions after acquiring the transaction even if a UI preview already did so.

Execute the following in order. `:source` and `:target` are descriptive placeholders; use JDBC `?` parameters in implementation.

```sql
INSERT OR IGNORE INTO entry_tags(entry_id, tag_id)
SELECT entry_id, (SELECT id FROM tags WHERE name = :target)
FROM entry_tags
WHERE tag_id = (SELECT id FROM tags WHERE name = :source);

DELETE FROM entry_tags
WHERE tag_id = (SELECT id FROM tags WHERE name = :source);

DELETE FROM tags WHERE name = :source;

UPDATE keyword_aliases
SET canonical_name = :target
WHERE canonical_name = :source;

INSERT INTO keyword_aliases(alias, canonical_name)
VALUES (:source, :target);
```

Commit the complete operation or roll it all back. `INSERT OR IGNORE` deduplicates entries already containing the target. The final count is `sourceCount + targetCount - overlapCount`. Merges affect the entire database, regardless of the UI's date filter. Preserve all `entries` columns.

## Backups

No backups required when updating database file.

## Validation checklist for the Java agent

Use disposable fixture databases, not the real diary database.

- Missing files and unsupported versions fail without creating or modifying a database.
- Schema-2 opening preserves all existing data and schema objects.
- Unicode normalization matches the shared mapping and whitespace rules.
- Extracting alias A after A → B stores only B; extracting both A and B creates one membership.
- A → B → C resolves to C; cycles and self-mappings fail without partial writes.
- Pruning every entry preserves aliases; extracting A later recreates B.
- Merging overlapping tags preserves the target ID, avoids duplicate memberships, flattens aliases, and leaves entry metadata unchanged.
- Entry deletion cascades memberships; referenced-tag deletion is rejected with foreign keys enabled.
- A late write failure rolls back all entry, membership, and alias changes in the operation.
- Date filtering is inclusive, counts multiple entries on the same date, and includes untagged entries in entry totals.

Run these checks after fixture mutations and before accepting a returned database:

```sql
PRAGMA user_version;       -- expected: 2
PRAGMA journal_mode;       -- expected: delete
PRAGMA integrity_check;    -- expected: one row containing ok
PRAGMA foreign_key_check;  -- expected: no rows
```

These checks do not validate normalization, alias cycles, or metadata-generation compatibility; test those separately. The inspected live database passed integrity and foreign-key checks when this document was written.

The original indexer's implementation is needed to settle path representation, content hashing, extraction fingerprint construction, indexing timestamp format, and incremental skip rules before Java generates or replaces that metadata.
