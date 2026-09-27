# Replace Appery with SQLite

## Summary

Use the existing schema-2 database at `<freewriting root>/<freewriting.keywords>/diary.sqlite3`. SQLite becomes the keyword catalog and assignment store; Markdown files continue supplying optional URLs and categories.

Only update keywords for existing indexed entries. Leave diary indexing and entry metadata to the external indexer.

## Implementation

- Add `freewriting.keywords: keywords/` to `application.yml`, resolved against the existing `FwConfig` root. Remove Appery configuration, client, DTO, and its otherwise-unused HTTP dependency.

- Add a SQLite support using MyBatis. Open the existing file without creation; reject missing files, unsupported schema versions, missing required schema objects, or non-DELETE journal mode. Validate during startup outside the controller’s swallowed initialization errors.

- Enable and verify foreign keys on every connection, use FULL synchronous writes and a 1-second busy timeout. Preserve all schema objects and existing entry metadata.

- Query SQLite directly for keyword data, avoiding persistent assignment and alias caches. Keep `/reloadTags` as a compatibility endpoint that validates and rereads database state.

- Normalize names using "input.toLowerCase(Locale.ROOT);"

- Normalize Markdown names to match canonical keywords. Use only matching SQLite keywords in catalog/category responses; missing Markdown definitions yield `url: null` and no categories. For normalization collisions, combine categories and reject conflicting URLs.

## API behavior and writes

- Preserve existing routes, request fields, response shapes, and `OpResult` mutation responses.

- `/fw/tags` lists canonical SQLite keywords. Filter matches include aliases whose final target exists, returning the canonical name once.

- Note reads return the union of keywords for that date; keyword-to-date lookup resolves aliases and returns distinct dates in ascending order.

- `/updateNoteTags` continues checking that the diary note exists. Within an immediate transaction, require exactly one SQLite entry for its date; return failure for missing or ambiguous entries.

- Normalize submitted keywords, reject null or empty normalized names, resolve alias chains inside the transaction, and deduplicate canonical names. Allow new canonical keywords and recreate absent alias targets.

- Replace only the selected entry’s memberships. An empty list clears its keywords. Preserve entry IDs, paths, dates, hashes, fingerprints, timestamps, and every alias; do not prune unused tags.

- Roll back the complete update on malformed aliases, cycles, database locks, or SQL failures. Return a useful failure message without publishing partial in-memory state.

## Validation

Use disposable schema-2 fixtures, never mutate the supplied diary database.

- Test missing files, unsupported versions, invalid schema, journal mode, and foreign-key enforcement.
- Verify normalization against the shared mapping, including Cyrillic, `Straße`, sigma, compatibility characters, and Python whitespace.
- Cover new keywords, aliases, alias chains, absent canonical targets, deduplication, empty lists, and cycle rejection.
- Verify keyword replacement preserves all entry metadata and other entries’ memberships; force a late failure to confirm rollback.
- Test multiple entries per date: union on reads, rejection on writes.
- Test Markdown enrichment, uncategorized keywords, canonical autocomplete, and fresh reads after external database changes.
- Run controller compatibility tests and the Gradle test/build checks. Verify fixture integrity, foreign keys, schema version, and journal mode after mutations.

## Assumptions and rollout

- The existing SQLite contents are authoritative; no Appery data import is required.
- No indexing, keyword-merge endpoint, schema migration, or automatic backup is added.
- Applications use sequential database handoff. Document stopping the other writer before using this server or replacing the database file.
- Document configuration, nullable keyword URLs, startup failures, and the existing-entry-only write restriction in the README.
