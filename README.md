# pi-server

JSON-server on Raspberry Pi

Requires JDK 21. The Gradle wrapper supplies the supported Gradle version.

## Running locally

```sh
./gradlew bootRun
```

## Freewriting keywords

Keywords and note assignments come from the existing schema-2 SQLite database at
`~/Documents/pi/fw/keywords/diary.sqlite3`. `freewriting.keywords` defaults to
`keywords/` in `application.yml`, resolved against the root supplied by `FwConfig`.
Override it with `--freewriting.keywords=/absolute/folder/` when needed; the folder
must contain `diary.sqlite3`. No database creation, migration, or Appery import runs.

Startup fails if the file is missing, the schema version is not 2, required tables,
columns, keys or indexes are invalid, or journal mode is not DELETE. Connections
use verified foreign keys, FULL synchronous writes, and a 1000 ms busy timeout.

Stop the external indexer or other writer before using this server. Stop this
server before another application writes or replaces the database file. This is a
sequential handoff; no shared application lock or automatic backup is provided.

`/fw/updateNoteTags` keeps the existing `d` and `newTags` request fields and
`success`/`message` result. The diary note must exist and exactly one indexed entry
must match its date. Missing or ambiguous indexed entries fail. Keywords are
replaced atomically; an empty list clears them. New canonical keywords are allowed,
alias chains resolve to their final names, and absent targets are recreated.
Invalid names, malformed aliases, cycles, locks, and SQL errors fail the whole
update. Entry metadata, other entries, unused keywords, and aliases are preserved.

Names use the database contract's NFKC, Unicode 15.1 full case folding, and
Python-compatible whitespace normalization. This takes precedence over the plan's
lowercase-only instruction. ICU4J 74.2 pins the Unicode data; the contract's shared
`lib/casefold.json` and `lib/normalization.ts` were not supplied in this repository.
See the [ICU 74 Unicode version documentation](https://icu.unicode.org/download/74).

`/fw/tags` lists SQLite canonical names, including alias matches for autocomplete.
Note reads union keywords across entries sharing a date; keyword date lookups
resolve aliases and return distinct dates in ascending order. Reads query SQLite
freshly, and `/fw/reloadTags` validates and rereads the database for compatibility.

Markdown under `freewriting.tags` supplies optional URLs and `# category` lines.
Only names present in SQLite appear in catalog/category responses. Keywords without
Markdown enrichment have `url: null` and no categories. Normalized Markdown name
collisions combine categories; conflicting URLs reject the reload and preserve the
previous definitions. `/fw/reloadNotes` reloads Markdown definitions as before.

Tests create disposable SQLite fixtures and never write to the diary database.

Pattern usage order is stored in `<freewriting root>/.state/fw-patterns-sort.json`.
The server creates `.state` when saving the first search. This writable state lives
outside Tomcat's temporary deployment directory and survives server restarts.

## Building the WAR file

1. Run `./gradlew clean build`.
2. Copy `build/libs/pi.war` to Tomcat 11 (Servlet 6.1). Older Tomcat versions are not supported by Spring Boot 4.

## Swagger

<http://localhost:8080/swagger-ui/index.html>

## Running a single test

```sh
./gradlew test --tests "io.plotnik.piserver.freewriting.FreewritingTest"
```

## Actuator

- <http://localhost:8080/actuator>
  Provides a hypermedia-driven list of all available actuator endpoints.

- <http://localhost:8080/actuator/health>
  Shows application health information. It is one of the few endpoints exposed by default even without the wildcard (`*`) exposure.

- <http://localhost:8080/actuator/info>
  Displays arbitrary application info (such as build or version information).

- <http://localhost:8080/actuator/beans>
  Lists all the Spring beans in your application context along with their details.

- <http://localhost:8080/actuator/configprops>
  Exposes a list of all `@ConfigurationProperties` beans and their properties.

- <http://localhost:8080/actuator/env>
  Shows the environment properties and profiles for the application.

- <http://localhost:8080/actuator/mappings>
  Displays a list of all `@RequestMapping` paths and the corresponding handler methods.

- <http://localhost:8080/actuator/metrics>
  Provides various application metrics (e.g., JVM stats, HTTP request metrics).
  _Often combined with further querying, e.g., `/actuator/metrics/jvm.memory.used`._

- <http://localhost:8080/actuator/loggers>
  Exposes and lets you change the logging levels of your application’s loggers.

- <http://localhost:8080/actuator/threaddump>
  Returns a thread dump, which is useful for diagnosing performance issues or deadlocks.

- <http://localhost:8080/actuator/heapdump>
  Generates and returns a heap dump file of the application’s memory (provided the underlying JVM supports it).
  _Note: This endpoint is typically resource-intensive and should be used with caution._

- <http://localhost:8080/actuator/httptrace>
  Shows trace information for HTTP requests. _This endpoint is available only if you have enabled HTTP tracing; it is not always active by default._

- <http://localhost:8080/actuator/auditevents>
  Displays audit events (if auditing is configured in your application).

- <http://localhost:8080/actuator/scheduledtasks>
  Lists scheduled tasks if you are using Spring’s scheduling support.

- <http://localhost:8080/actuator/shutdown>
  Allows the application to be gracefully shut down via an HTTP endpoint.
  _By default, this endpoint is disabled due to security concerns and must be explicitly enabled._

### Important Considerations

- **Security:** Exposing all endpoints, especially sensitive ones like `/actuator/env` or `/actuator/shutdown`, may pose a security risk in production environments. It is advisable to secure these endpoints using Spring Security or to limit exposure to trusted networks.

- **Endpoint Availability:** Some endpoints only become available if specific conditions are met (e.g., the presence of certain libraries, explicit enablement in configuration, or certain actuator properties). For example, `/actuator/heapdump` depends on the JVM’s support for heap dumping, and `/actuator/httptrace` must be enabled explicitly if you want to capture HTTP trace data.

- **Version Differences:** The exact set of endpoints can differ between Spring Boot versions. Always refer to the [Spring Boot Actuator documentation](https://docs.spring.io/spring-boot/docs/current/reference/html/actuator.html) for the version you are using to confirm which endpoints are provided and their default security and exposure settings.