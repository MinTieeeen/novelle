# Novelle Backend

REST API for **Novelle**, a web platform for reading and writing serialized stories, built for the HK261 DBMS assignment. It uses **Microsoft SQL Server 2019** as the system of record and **Redis** for caching, view counting, draft autosave, sessions, rate limiting and locks.

Both run locally in Docker (`novelle/docker-compose.yml`). The data model, business rules and Redis key design are specified in [`../../docs/data-dictionary.md`](../../docs/data-dictionary.md).

---

## 1. Features

The platform has three roles. A new account is always `READER`. A reader becomes `AUTHOR` after an admin approves their request, and stays an author permanently. `ADMIN` accounts are seeded or created by another admin.

| # | Feature | Roles | Main endpoints |
|---|---|---|---|
| F1 | Home page: recently updated, new and top-rated stories | All | `GET /api/home` |
| F2 | Search and filter stories (keyword, genre, tag, status, chapter count, rating) | All | `GET /api/stories` |
| F3 | Story detail with table of contents; author page | All | `GET /api/stories/{slug}`, `GET /api/authors/{authorId}` |
| F4 | Read a chapter and save reading progress | All | `GET /api/chapters/{chapterId}`, `PUT /api/reading-progress/{storyId}` |
| F5 | Library: reading history, followed stories and authors, reading lists | READER, AUTHOR | `/api/library/**`, `/api/reading-lists/**` |
| F6 | Rate and review a story | READER, AUTHOR | `/api/stories/{storyId}/ratings` |
| F7 | Request to become an author and track its status | READER | `/api/author-requests` |
| F8 | Manage own stories (create, edit, soft delete, genres, tags) | AUTHOR | `/api/studio/stories/**` |
| F9 | Write chapters: volumes, autosave, publish now or schedule, revision history | AUTHOR | `/api/studio/chapters/**` |
| F10 | Author dashboard: views, followers, ratings | AUTHOR | `GET /api/studio/dashboard` |
| F11 | Manage users (ban, unban, create admin) and review author requests | ADMIN | `/api/admin/users/**`, `/api/admin/author-requests/**` |
| F12 | Moderate content (hide, unhide, delete stories; delete reviews) and manage genres and tags | ADMIN | `/api/admin/stories/**`, `/api/admin/ratings/**`, `/api/admin/genres/**`, `/api/admin/tags/**` |
| F13 | Platform statistics dashboard | ADMIN | `/api/admin/stats/**` |
| — | Register, log in, log out, profile | All | `/api/auth/**`, `/api/me` |

The full, always-current endpoint list is served by Swagger UI (see [section 4.7](#47-verify)).

---

## 2. Tech stack

| Area | Technology |
|---|---|
| Language and runtime | Java 21 |
| Framework | Spring Boot 3.5.x: Web, Validation, Security, Actuator, Data Redis, Session Data Redis |
| Database access | **MyBatis** (`mybatis-spring-boot-starter`): mapper interfaces + XML mappers with hand-written SQL, dynamic SQL, stored procedure calls |
| Transactions | Spring `@Transactional` with `DataSourceTransactionManager` |
| Database | Microsoft SQL Server 2019 Express + Full-Text Search, in Docker (image built from `novelle/docker/sqlserver/Dockerfile`); JDBC driver `mssql-jdbc` |
| Schema management | Plain SQL scripts in `database/`, run with `sqlcmd` (no migration tool) |
| Mock data | Plain SQL scripts in `database/seed/` (no Java seeder) |
| Cache and realtime data | Redis Stack 7.4 via Lettuce |
| Password hashing | BCrypt |
| HTML sanitizing | jsoup (chapter content allowlist) |
| API docs | springdoc-openapi (Swagger UI) |
| Build | Maven (wrapper included) |
| Tests | JUnit 5, Mockito, AssertJ, Spring Boot Test (MockMvc) |

**Why MyBatis:** the assignment is about comparing database behaviour, so the SQL each feature runs should be visible and controllable. MyBatis keeps every statement in an XML file, where it can be copied into SSMS, examined with an execution plan and quoted in the report. It also maps directly onto the stored procedures, `ROWVERSION` checks and multi-condition search that the design relies on.

---

## 3. Project structure

The code is organized **by layer**. Each layer package (`controller`, `service`, `mapper`, `model`, `dto`) is flat and holds the classes of every feature; class names carry the feature (`AuthController`, `StoryService`, `ChapterMapper`). Technical building blocks that are not a layer (Redis cache, rate limiting, view counters, jobs, security plumbing, MyBatis type handlers) live under `infrastructure/`. All MyBatis XML files are in `resources/mapper/`, one per mapper interface with the same name.

```
novelle_backend/
├─ pom.xml
├─ mvnw, mvnw.cmd                     Maven wrapper
├─ database/
│  ├─ bootstrap/                      run once as sa
│  │  ├─ 00_create_database.sql       NovelleDB (collation Vietnamese_100_CI_AI, Query Store on)
│  │  └─ 01_create_logins_users.sql   logins novelle_migrator / novelle_app / novelle_readonly
│  ├─ schema/                         run as novelle_migrator, in file-name order
│  │  ├─ 01_tables.sql                the 18 tables
│  │  ├─ 02_indexes.sql               secondary and filtered unique indexes
│  │  ├─ 03_fulltext.sql              catalog ftc_Novelle, full-text index on Story (Vietnamese word breaker)
│  │  ├─ 04_views.sql                 vw_PublicStory, vw_AuthorStats
│  │  ├─ 05_procedures.sql            sp_PublishChapter, sp_ApproveAuthorRequest, sp_FlushViews, …
│  │  ├─ 06_triggers.sql              derived counters, chapter revisions
│  │  └─ 07_reference_data.sql        the 20 genres
│  ├─ seed/                           10_corpus … 90_finalize (mock data), 99_reset (delete all data)
│  └─ queries/                        99_check_invariants.sql, 40_demo_approve_race.sql
├─ scripts/
│  ├─ db-setup.ps1 / .sh              creates the database, logins and schema
│  └─ db-seed.ps1 / .sh               loads (or resets) the mock data
└─ src/
   ├─ main/
   │  ├─ java/com/novelle/
   │  │  ├─ NovelleApplication.java
   │  │  ├─ config/                   Security, CORS, scheduling, OpenAPI, Web MVC
   │  │  ├─ controller/               REST controllers (AuthController, StoryController, …)
   │  │  ├─ service/                  Business rules and transactions (AuthService, StoryService, …)
   │  │  ├─ mapper/                   MyBatis @Mapper interfaces (UserMapper, StoryMapper, …)
   │  │  ├─ model/                    Row objects (AppUser, Story, Chapter, …)
   │  │  ├─ dto/                      Request and response records
   │  │  ├─ exception/                ApiError, ApiException, ErrorCode, GlobalExceptionHandler
   │  │  └─ infrastructure/
   │  │     ├─ security/              SessionUser, CurrentUser, UserStatusFilter, JSON 401/403 handlers
   │  │     ├─ mybatis/               Type handlers (ROWVERSION, TVP for sp_FlushViews)
   │  │     ├─ cache/                 CacheService (cache-aside), CacheKeys, RedisLockService
   │  │     ├─ ratelimit/             @RateLimited annotation and Redis-backed interceptor
   │  │     ├─ views/                 View counters on Redis and their flush to SQL Server
   │  │     ├─ jobs/                  ScheduledPublisher + ScheduledPublishJob (sp_PublishScheduled)
   │  │     └─ html/                  HtmlSanitizer (jsoup allowlist), WordCounter, SlugGenerator
   │  └─ resources/
   │     ├─ application.yml           shared settings (datasource, MyBatis, limits, TTLs)
   │     ├─ application-local.yml     Redis from docker compose (default profile)
   │     ├─ application-aws.yml       Redis on EC2 through the SSM tunnel
   │     ├─ mapper/                   MyBatis XML mappers (25 files)
   │     └─ redis/                    Lua scripts (views-record, views-drain, views-restore, lock-release)
   └─ test/java/com/novelle/
      ├─ service/, infrastructure/, dto/, exception/   unit tests (no database, no Redis)
      └─ integration/                 API tests on the real database and Redis, rolled back
```

### What each package does

| Package | Responsibility |
|---|---|
| `config` | Builds the security filter chain, session cookie, CSRF, CORS, `RedisTemplate` serializers, scheduler, OpenAPI metadata and the Web MVC interceptors. |
| `controller` | Maps HTTP to service calls and validates request DTOs. No business logic. |
| `service` | Business rules RB1–RB16 and ownership checks, `@Transactional` boundaries, cache reads and evictions. |
| `mapper` | MyBatis interfaces; the SQL is in the XML file of the same name. |
| `model` | Plain Java objects that MyBatis maps rows into. |
| `dto` | Request and response records sent over HTTP, plus `PageRequest` / `PageResponse`. |
| `exception` | `ApiError` JSON format and `GlobalExceptionHandler` (validation, 401, 403, 404, 409, 429, stored-procedure error numbers 50001–50007). |
| `infrastructure.security` | Session principal, current-user accessor, `UserStatusFilter` (see [section 5.1](#51-request-pipeline)). |
| `infrastructure.mybatis` | `RowVersion` type handler; `ViewDeltaBatchTypeHandler` (table-valued parameter of `sp_FlushViews`). |
| `infrastructure.cache` | `CacheService.getOrLoad(key, ttl, loader)` and `evict(...)` (fail open); key names in `CacheKeys`; optional `RedisLockService` (`lock:*`). |
| `infrastructure.ratelimit` | Fixed-window counters `rl:<name>:<ip or userId>` applied with `@RateLimited("<name>")`. |
| `infrastructure.views` | Counts views on Redis (Lua scripts in `resources/redis/`) and moves them to SQL Server (`ViewFlusher`, `ViewFlushJob`). |
| `infrastructure.jobs` | Scheduled publishing; Spring `@Scheduled` is used instead of SQL Server Agent, which Express does not have. |
| `infrastructure.html` | Sanitizes chapter HTML before it is saved; word count; slugs. |

### MyBatis usage rules

| Need | How it is written |
|---|---|
| Simple CRUD | `<select>`, `<insert useGeneratedKeys="true" keyProperty="…">`, `<update>`, `<delete>` in the mapper's XML file |
| Multi-condition search | Dynamic SQL with `<where>`, `<if>`, `<foreach>` (genre and tag lists); never string concatenation |
| Paging | `ORDER BY … OFFSET #{offset} ROWS FETCH NEXT #{size} ROWS ONLY`, written in the SQL |
| Joins (story detail, table of contents) | `<resultMap>` with `<association>` and `<collection>` |
| Stored procedures | `<select statementType="CALLABLE">{call dbo.sp_PublishChapter(#{chapterId}, #{userId})}</select>` |
| Optimistic locking | `UPDATE … WHERE … AND UpdatedAt = #{version}`; the mapper returns the affected row count, and 0 means conflict |
| Column mapping | SQL Server columns are PascalCase (`StoryId`), Java fields camelCase (`storyId`). Auto-mapping matches them case-insensitively; explicit `<resultMap>`s only for nested results |
| Parameters | Always `#{…}` (prepared statement). `${…}` only for whitelisted `ORDER BY` columns chosen in the service |

---

## 4. Configuration and running

### 4.1 Prerequisites

- JDK 21
- Docker Desktop (runs SQL Server and Redis)
- `sqlcmd` on the host (ODBC Driver 17/18 command-line tools), to run the database scripts
- Node.js + npm, only if the demo password is given as plain text (`db-seed` makes its BCrypt hash)
- Optional: SSMS or Azure Data Studio (`127.0.0.1,14330`), RedisInsight (<http://localhost:8001>)

### 4.2 Settings: one file, `novelle/.env`

Every part of the project (this backend, the `db-*` scripts, docker compose, category_lab) reads **`novelle/.env`**. Copy the committed template `novelle/.env.example` to `novelle/.env` and fill in the secrets; every non-secret key already has a working default there. `application.yml` imports the file (`optional:file:../.env[.properties]`), so Maven must be run from `novelle_backend/`. Secrets never go into `application*.yml`.

| Variable | Default | Used by |
|---|---|---|
| `DB_HOST`, `DB_PORT`, `DB_NAME` | `127.0.0.1`, `14330`, `NovelleDB` | Datasource, `db-*` scripts, lab. Port 14330 avoids a local SQLEXPRESS on 1433 |
| `DB_ADMIN_USER`, `DB_ADMIN_PASSWORD` | `sa`, — | `db-setup` (bootstrap). The password also becomes the `sa` password when the container is first created |
| `MIGRATOR_PASSWORD`, `APP_PASSWORD`, `RO_PASSWORD` | — | Passwords of `novelle_migrator` (schema, seed), `novelle_app` (this application), `novelle_readonly` |
| `DEMO_PASSWORD` or `DEMO_PASSWORD_HASH` | — | Password of every seeded account (`db-seed`) |
| `DB_MEMORY_LIMIT_MB` | `2048` | Memory of the SQL Server container |
| `REDIS_PORT`, `REDIS_INSIGHT_PORT` | `6379`, `8001` | Docker compose and the `local` profile |
| `RL_*` | see template | Rate limits per endpoint (`RL_ENABLED=false` turns all off) |
| `CACHE_*_TTL` | `1h`, `2m`, `10m`, `30m`, `5m` | Cache-aside TTLs (genres, home, story, chapter, admin stats) |
| `VIEWS_*` | `views:`, `30m`, `Asia/Ho_Chi_Minh`, `60s`, … | View counters and their flush |
| `JOBS_ENABLED` | `true` | `false` turns off every `@Scheduled` job (view flush, scheduled publishing): tests and local checks only |
| `CATALOG_*`, `READING_LIST_*`, `STUDIO_*` | see template | Home blocks, reading-list limits, draft TTL, content size, scheduling window |
| `APP_DEMO_REDIS_LOCK`, `AUTHOR_REQUEST_LOCK_TTL` | `false`, `5s` | Optional Redis lock before approving / rejecting an author request (concurrency demo only) |
| `APP_CORS_ORIGINS`, `SERVER_PORT` | `http://localhost:5173`, `8080` | CORS, HTTP port (set as environment variables if needed) |

Password policy: `DB_ADMIN_PASSWORD` and the three login passwords need 8+ characters with three of upper case, lower case, digit and symbol, and must not contain a single quote.

### 4.3 Spring profiles

Profiles only switch Redis; the database is always `DB_HOST:DB_PORT`.

| Profile | Redis | Use |
|---|---|---|
| `local` (default) | Redis Stack from docker compose, `localhost:${REDIS_PORT}` | Daily development |
| `aws` | Redis Stack on the EC2 bastion through the SSM tunnel, `localhost:16379` | Only while that instance still exists |

### 4.4 First run

From `novelle/`:

```bash
cp .env.example .env               # then fill in DB_ADMIN_PASSWORD, MIGRATOR/APP/RO_PASSWORD, DEMO_PASSWORD
docker compose up -d               # sqlserver + redis; the first time builds the SQL Server + Full-Text image
docker compose ps                  # wait until both are "healthy" (SQL Server needs ~20 s)
```

From `novelle/novelle_backend/` (Windows PowerShell shown; Git Bash / Linux use the `.sh` scripts):

```powershell
.\scripts\db-setup.ps1             # database, logins, schema 01..07 (idempotent, safe to re-run)
.\scripts\db-seed.ps1              # mock data, ~20 s
.\mvnw spring-boot:run             # API on http://localhost:8080 (profile local)
```

`db-setup` prints what it created: 18 tables, the full-text index with `language_id = 1066` (Vietnamese word breaker), 20 genres. `db-seed` loads about 200 users, 150 stories and 3,454 chapters (~130 MB) and prints the row count of every table.

Check the data afterwards; this must return no rows:

```bash
sqlcmd -S 127.0.0.1,14330 -U novelle_readonly -P <RO_PASSWORD> -d NovelleDB -C -f 65001 -i database/queries/99_check_invariants.sql
```

Notes:

- Use `127.0.0.1`, not `localhost`, with `sqlcmd` on Windows: ODBC Driver 17 cannot reach the container by that name. The `db-*` scripts translate `localhost` themselves.
- Run the scripts from `novelle_backend/` (they `cd` there themselves); `sqlcmd` is always called with `-f 65001` because the scripts contain Vietnamese text.
- Stop the app by PID on Windows: stopping `mvnw` leaves `java` listening on 8080.

### 4.5 Daily use

```bash
docker compose up -d               # from novelle/: data stays in the volumes mssql-data and redis-data
./mvnw spring-boot:run             # from novelle_backend/
docker compose stop                # stop, keep the data
```

### 4.6 Database schema and data (no migration tool)

The schema is managed by the SQL scripts in `database/` only; the application never creates or changes tables.

| Task | How |
|---|---|
| Change a view, procedure or trigger | Edit `04`–`06` (`CREATE OR ALTER`), run `db-setup` again |
| Change a table | Edit `01`/`02`, mirror it in the mappers and `docs/data-dictionary.md`, then rebuild (next row) |
| Reload the mock data | `.\scripts\db-seed.ps1 reset` (deletes all rows except genres), then `.\scripts\db-seed.ps1` |
| Rebuild everything from scratch | `docker compose down -v` (deletes the SQL Server and Redis volumes), `docker compose up -d`, `db-setup`, `db-seed` |

Script rules: tables are created only `IF OBJECT_ID(...) IS NULL`; views, procedures and triggers use `CREATE OR ALTER`; no SQL Server Agent (scheduled work is a Spring `@Scheduled` job). A migration tool (for example Flyway) could take `database/schema` as its baseline later.

### 4.7 Verify

- Health check: <http://localhost:8080/actuator/health> → `{"status":"UP"}`
- Swagger UI: <http://localhost:8080/swagger-ui.html>
- Quick checks: `GET /api/genres` (20 genres), `GET /api/stories?q=tien` (full-text, accent-insensitive)
- Seeded accounts (password = `DEMO_PASSWORD`): `admin`, `admin02`, `admin03` (ADMIN), `author01` … `author30` (AUTHOR; `author01` owns the demo stories), `reader01` (has follows, history, ratings, lists), `reader02` (no activity: demo of the whole author-request flow), `reader03` … `reader167`.

### 4.8 Tests and build

```bash
./mvnw clean test      # needs sqlserver + redis running and the database seeded
./mvnw package         # builds target/novelle-backend-*.jar
```

- **Unit tests** (`service/`, `infrastructure/`, `dto/`, `exception/`): JUnit 5 + Mockito, no Spring context, no database.
- **Integration tests** (`integration/*IntegrationTest`): `@SpringBootTest` + MockMvc + `@Transactional` against the real local database and Redis. Every SQL write is rolled back at the end of each test and the Redis keys a test creates are deleted, so the seeded data is not changed. Scheduled jobs are off (`TestProperties.JOBS_OFF`) and test view counters use the `it:views:` prefix.
- Always use `clean`: classes compiled by the IDE in `target/` can otherwise cause "Unresolved compilation problem".

### 4.9 Troubleshooting

| Symptom | Cause and fix |
|---|---|
| `docker compose up` says `set DB_ADMIN_PASSWORD in novelle/.env` | The `sa` password is missing in `.env` |
| SQL Server container exits right after starting | `DB_ADMIN_PASSWORD` does not meet the password policy; fix it, then `docker compose down -v` and start again |
| `Login failed for user 'sa'` after changing `DB_ADMIN_PASSWORD` | The `sa` password is set only when the volume is created. Use the old password, or recreate the volume (`docker compose down -v`, loses the data) |
| `sqlcmd`: "target machine actively refused it" / timeout | Container not healthy yet (`docker compose ps`), or `localhost` used instead of `127.0.0.1` |
| Every request returns 500, log shows Redis connection errors | Redis is not running (`docker compose up -d redis`) |
| Search returns nothing right after seeding | The full-text index populates in the background; wait a few seconds |

---

## 5. How it works

### 5.1 Request pipeline

```
Client (React SPA, cookie SESSION + X-XSRF-TOKEN header)
  │
  ▼
Spring Security filter chain
  ├─ SessionRepositoryFilter   loads the session from Redis (spring:session:*)
  ├─ CorsFilter                CORS headers for the allowed origins (APP_CORS_ORIGINS)
  ├─ UserStatusFilter          re-reads Role and Status of the logged-in user by primary key;
  │                            BANNED users are logged out (RB12), role changes apply at once
  ├─ CsrfFilter                checks the XSRF token on POST/PUT/PATCH/DELETE
  └─ Authorization rules       /api/studio/** → AUTHOR, /api/admin/** → ADMIN, writes need login
  │
  ▼
RateLimitInterceptor (@RateLimited endpoints, Redis INCR + EXPIRE)  → 429 when exceeded
  │
  ▼
Controller      validates the request DTO (Bean Validation) and maps it to a service call
  │
  ▼
Service         applies business rules (ownership, RB1–RB16), opens the @Transactional boundary,
  │             and reads or evicts the Redis cache
  ▼
Mapper          MyBatis interface; the SQL is in resources/mapper/*Mapper.xml
  │
  ▼
SQL Server      constraints, triggers and stored procedures enforce invariants inside the database

Any exception → GlobalExceptionHandler → ApiError JSON { status, code, message, details }
```

Sessions use the default (non-indexed) Spring Session Redis repository, so they work without keyspace notifications. Because roles are re-checked on every request by `UserStatusFilter`, existing sessions never need to be looked up by user.

### 5.2 Public read side (F1–F3): cache-aside

1. `StoryService.getDetail(slug)` calls `CacheService.getOrLoad("cache:story:{id}", 10 min, loader)`.
2. On a cache miss, the loader calls `StoryMapper.findDetailBySlug`, a join over Story, Author, StoryGenre/Genre, StoryTag/Tag and Volume/Chapter, restricted to published data (`vw_PublicStory`). A `<resultMap>` with nested collections builds the result, and the JSON is stored in Redis.
3. Any write that changes the story (edit, publish, hide, new rating) evicts `cache:story:{id}` and, when needed, `cache:home`.
4. Search (`GET /api/stories`) is never cached. `StorySearchMapper.search` adds one `CONTAINSTABLE` per search term (prefix match, accent-insensitive catalog) and each optional filter through `<if>` / `<foreach>`, then pages with `OFFSET … FETCH`.

### 5.3 Reading a chapter (F4)

Spec: [`../../docs/module-reading.md`](../../docs/module-reading.md). `GET /api/chapters/{chapterId}` (`ChapterReadService.read`):

1. `ChapterMapper.findPublicNav` runs on **every** request: `Chapter ⋈ vw_PublicStory ⟕ Volume` plus two correlated subqueries for the previous / next public chapter. No row → 404 `CHAPTER_NOT_FOUND`, so hiding or deleting a story or chapter takes effect even while its content is cached.
2. Title, content, word count and publish time come from `cache:chapter:{id}` (30 min), loaded by `findContent` on a miss.
3. For a logged-in user, `ReadingHistoryMapper.touch` runs one `MERGE ReadingHistory WITH (HOLDLOCK) … OUTPUT inserted.ScrollPercent`: another chapter moves the position there with scroll 0, the same chapter keeps the scroll, which is returned as `myScrollPercent`. The frontend calls `PUT /api/reading-progress/{storyId}` while the user scrolls (the service checks that the chapter belongs to the story, RB5).
4. `ViewCounterService` runs `views-record.lua`: `SET views:seen:{chapterId}:{viewer} NX EX 1800`, and only if that succeeds `INCR views:story:{id}:{yyyyMMdd}`, `INCR views:chapter:{id}:{yyyyMMdd}`, `SADD views:dirty`. The day is the Vietnam calendar day of the view. Redis down → the view is skipped, the page still loads.

### 5.4 View counter flush (write-behind)

`ViewFlushJob` calls `ViewFlusher.flush()` `VIEWS_FLUSH_INTERVAL` after the previous run ended (`fixedDelay`), and once more on a graceful shutdown. It exists only when `JOBS_ENABLED=true`; tests call `ViewFlusher` directly.

1. `views-drain.lua` takes up to `VIEWS_FLUSH_BATCH` members with `SPOP views:dirty` and `GETDEL`s their counters in one script, so a view arriving meanwhile starts a new counter and several instances never flush the same counter.
2. The batch goes to `sp_FlushViews` as the table-valued parameter `dbo.ViewDeltaTable` (`ViewDeltaBatchTypeHandler` builds a `SQLServerDataTable` and calls `setStructured`). The procedure adds the values to `Story.ViewCount`, `Chapter.ViewCount` and `StoryViewDaily` in one transaction.
3. If the call fails, `views-restore.lua` adds the counts back (`INCRBY` + `SADD`). If Redis itself is lost, at most about one flush interval of views is lost; this is the documented RPO for this data.

### 5.5 Studio: writing and publishing chapters (F8–F10)

Spec: [`../../docs/module-studio.md`](../../docs/module-studio.md).

1. **Ownership:** `/api/studio/**` is AUTHOR only, and every query also filters `AuthorId = @me AND IsDeleted = 0` (RB1, RB2). A story, volume or chapter of someone else returns **404**, so its existence is not revealed.
2. **Autosave:** the editor calls `PUT /api/studio/chapters/{id}/draft` every few seconds. The draft is stored only in the Redis hash `draft:{userId}:{chapterId}` (TTL `STUDIO_DRAFT_TTL`), so typing does not create database writes.
3. **Save:** `PUT /api/studio/chapters/{id}` sends the content together with the `version` the client last loaded. `version` is `UpdatedAt`, not `RowVer`: `sp_FlushViews` and the follow / rating triggers change `RowVer` every minute, which would give false conflicts.
   - The HTML is sanitized with jsoup and the word count is computed.
   - In one `@Transactional` method (one connection): `sp_set_session_context 'user_id'`, then `StudioChapterMapper.updateContent` runs `UPDATE … WHERE UpdatedAt = #{version}`. 0 rows → **409 `STALE_DATA`**.
   - The `trg_Chapter_Revision` trigger stores the previous version in `ChapterRevision` (10 newest kept), and the Redis draft is deleted. A published chapter also runs `sp_RecalcStoryStats` and evicts its caches.
4. **Publish now:** `POST /api/studio/chapters/{id}/publish` calls `sp_PublishChapter` through a `CALLABLE` statement. In one transaction it changes the chapter status, clears `ScheduledAt` and updates `Story.ChapterCount`, `WordCount`, `LastChapterAt` and, on the first publish, `PublishedAt` (RB9). The service then evicts the story and home caches. A story can be published (`DRAFT → PUBLISHED`) only once it has a published chapter; a story `HIDDEN` by an admin keeps its status.
5. **Schedule:** the chapter is saved as `SCHEDULED` with `ScheduledAt`. `ScheduledPublishJob` calls `sp_PublishScheduled` every `STUDIO_PUBLISH_INTERVAL` (RB11), because SQL Server Express has no SQL Server Agent; the procedure reads due rows `WITH (UPDLOCK, READPAST)`, so instances never wait on each other.
6. **Numbering:** new chapters and volumes get `MAX + 1` read `WITH (UPDLOCK, HOLDLOCK)` inside the `INSERT … SELECT`, so two concurrent inserts never collide on the unique index.
7. **Revisions:** `GET .../revisions` lists previous versions; restoring one goes through the normal save, so the replaced text becomes a new revision, since `ChapterRevision` is append-only (RB10).
8. **Dashboard:** `GET /api/studio/dashboard[/views|/stories|/followers]`: `vw_AuthorStats`, views per Vietnam day / month from `StoryViewDaily` (missing periods filled with 0), per-story stats with an "above my average rating" subquery, newest followers.

### 5.6 Becoming an author (F7, F11)

Spec: [`../../docs/module-author-request.md`](../../docs/module-author-request.md).

1. An `ACTIVE` `READER` submits a request (`POST /api/author-requests`: proposed pen name, introduction). `AuthorRequestService` re-reads the role from the database, rejects a second `PENDING` request (the filtered unique index `UX_AuthorRequest_Pending` stops a concurrent one, RB14) and a pen name already used by an author. The reader can list (`GET /me`) and cancel (`POST /{id}/cancel`) their requests.
2. An admin lists the queue (`GET /api/admin/author-requests?status=`, `PENDING` oldest first, with a "previously rejected" flag) and approves or rejects one. `AuthorRequestReviewService` is deliberately **not** `@Transactional`: it pre-checks the status (404 / 409 early) and calls `sp_ApproveAuthorRequest` / `sp_RejectAuthorRequest`, which open their own transaction and:
   - lock the request row `WITH (UPDLOCK, HOLDLOCK)` and check that it is still `PENDING`;
   - set it to `APPROVED`, change the user's role to `AUTHOR` and create the `Author` row, all in one transaction (RB15).
3. If two admins act on the same request at the same time, the second one waits on the lock, then finds a non-`PENDING` status: error 50001 → **409 `ALREADY_PROCESSED`**. With `APP_DEMO_REDIS_LOCK=true` the service first takes `lock:author-request:{id}` (`SET NX PX`, released by a compare-and-delete Lua script); a busy lock answers 409 `REVIEW_IN_PROGRESS`. It exists only to compare with SQL Server locking; `database/queries/40_demo_approve_race.sql` shows the two-session race by hand.
4. The applicant's next request already has the `AUTHOR` role because of `UserStatusFilter`.

### 5.7 Library and ratings (F5, F6)

Spec: [`../../docs/module-library.md`](../../docs/module-library.md).

**Ratings.** `PUT /api/stories/{storyId}/ratings/me` inserts or updates the user's rating with `MERGE dbo.Rating WITH (HOLDLOCK)` in `RatingMapper`. Authors cannot rate their own stories and admins cannot rate at all (RB4, RB16). The `trg_Rating` trigger recalculates `Story.RatingAvg` and `RatingCount` in the same transaction (every rating of one story updates that story row: a hot row), the service reads the new values back and evicts `cache:story:{id}`. `GET /api/stories/{storyId}/ratings` returns the 1–5 distribution (`GROUP BY Score`) and a page of ratings; `GET …/ratings/me` answers 204 when the user has not rated. Writes are limited by `rl:rating:u{userId}`.

**Library.**

- **Follow** stories and authors: `PUT` / `DELETE` are idempotent (`INSERT … WHERE NOT EXISTS … WITH (UPDLOCK, HOLDLOCK)`); `trg_Follow` / `trg_AuthorFollow` keep `Story.FollowCount` / `Author.FollowerCount`. Only public stories can be followed; unfollowing works for hidden ones.
- **Reading lists**: every write first locks the list row (`WITH (UPDLOCK)`, ownership check in the same statement), so `OrderNo = MAX + 1` and `ItemCount` stay correct under concurrent writes. Reorder is one `UPDATE … FROM … JOIN (VALUES …)`. Private lists of other users answer 404; public ones are readable by anyone and listed on `GET /api/users/{username}/reading-lists`.
- **History**: `GET /api/library/history` lists the positions written by F4, public stories only.
- The personal GETs under public paths (`/api/stories/*/follow`, `/api/stories/*/ratings/me`, `/api/authors/*/follow`) are listed as `authenticated()` in `SecurityConfig` before the public `/api/stories/**` rule.

### 5.8 Administration (F11–F13)

- **Ban or unban:** sets `Status`, `BanReason`, `BannedBy` and `BannedAt`. Admins cannot ban themselves, and the last active admin cannot be banned (RB16). The banned user's next request is rejected by `UserStatusFilter`.
- **Moderation:** hide or unhide a story with a `HiddenReason`, soft delete a story (`sp_DeleteStory`), delete an abusive review. Each action evicts the related caches.
- **Statistics:** read-only aggregate queries in `StatsMapper.xml` (views per day and month, stories per genre, users per role, authors above the platform average) using `GROUP BY`, `HAVING` and subqueries, cached for `CACHE_STATS_TTL`.

### 5.9 Mock data (SQL seed scripts)

`scripts/db-seed.ps1|.sh` runs `database/seed/10 … 90` as `novelle_migrator`:

| Script | Content |
|---|---|
| `10_corpus.sql` | Helper schema `seed`: number table, reference "now", deterministic random function `fn_Rnd`, slug function, Vietnamese text corpus |
| `20_users.sql` | 200 users: 3 admins, 30 authors (each with one `APPROVED` request and an `Author` row, RB13), 167 readers (4 banned); 46 author requests; all with the BCrypt hash of `DEMO_PASSWORD` |
| `30_catalog.sql` | 150 stories (128 published, 15 draft, 7 hidden), genres, 60 tags, volumes |
| `40_chapters.sql` | Chapters with generated HTML text (story 4 of `author01` has 2 scheduled and 1 draft chapter), older revisions |
| `50_activity.sql` | Follows, ratings, reading history, reading lists, daily views (a few "hot" stories get most of the activity) |
| `90_finalize.sql` | Recalculates every derived column (counters, averages), drops the `seed` schema, prints row counts |

The data is deterministic, so every member gets the same database; the DBMS Lab relies on this. Long `NVARCHAR(MAX)` text is built in slices of 250 rows with `OPTION (RECOMPILE)` and joins against `seed.Nums` are capped with `TOP (200)`; this kept the scripts fast on small instances. `db-seed reset` runs `99_reset.sql` (`-v CONFIRM=YES`), which deletes all rows except genres and restarts the identity counters.

---

## 6. Conventions

- Database tables and columns use PascalCase (`[User]` in brackets); Java fields and JSON use camelCase.
- All SQL lives in XML mappers or in `database/`; no SQL strings in Java code.
- All timestamps are stored as `DATETIME2(3)` in UTC. Dates for Vietnam time are computed with `AT TIME ZONE 'SE Asia Standard Time'`.
- `database/schema` is the single source of truth for the schema. A change to a table is made there and mirrored in the affected mappers and in `data-dictionary.md`.
- Procedures use `SET XACT_ABORT ON` and `BEGIN TRY / CATCH` with rollback and re-`THROW`; error numbers 50001–50007 are mapped to HTTP status codes in `GlobalExceptionHandler`.
- Triggers handle sets of rows (`inserted` / `deleted` may hold many rows or none).
- No secrets in git: they live only in `novelle/.env`, and the bootstrap scripts receive passwords as SQLCMD variables (`-v`).
