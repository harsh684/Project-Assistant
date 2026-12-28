# Project Analyser & Assistant

Point it at a GitHub repository; it indexes the code and answers questions
about it, generates tests for chosen files, and reports on code quality.

- **[Architecture.md](./Architecture.md)** — system design, ADRs, data model
- **[plan.md](./plan.md)** — phased build plan

**Status: Phase 4 (test generation).** Ingestion, hybrid retrieval, the agentic
chat loop, two-pass code analysis and framework-aware test generation are
implemented. Generated suites are not yet executed — that needs a sandbox image
per ecosystem, and the UI says so rather than implying a suite passed.

## Stack

| | |
|---|---|
| Backend | Java 21 · Spring Boot 4.1 · Spring MVC on virtual threads |
| Frontend | React 19 · TypeScript · Vite 8 · Tailwind 4 · TanStack Query |
| Data | PostgreSQL 16 + pgvector · Redis 7 · Flyway |
| AI | Anthropic Java SDK 2.42 (`claude-sonnet-5`, `claude-haiku-4-5`) |

## Running it

**Prerequisites:** JDK 21+, Node 20+, Docker.

Backend infrastructure and configuration live in `Backend/`, so everything in
steps 1-3 runs from there.

### 1. Credentials

```bash
cd Backend
cp .env.example .env          # Windows: copy .env.example .env
```

Fill in `Backend/.env`:

- **Anthropic key** — https://console.anthropic.com/settings/keys
- **GitHub OAuth App** — https://github.com/settings/developers → *New OAuth App*
  - Homepage URL: `http://localhost:5173`
  - Authorization callback URL: `http://localhost:5173/login/oauth2/code/github`

The callback points at the **frontend** port. Vite proxies `/api`, `/oauth2`
and `/login` to the backend, so the browser only ever sees one origin — which
is what keeps the session cookie working with no CORS configuration.

### 2. Infrastructure

From `Backend/`:

```bash
docker compose up -d
```

Postgres on **5433** (with pgvector), Redis on **6380**.

Non-default ports are deliberate. A PostgreSQL installed natively on the
machine listens on 5432, would win the port bind, and the app would connect
to a server with no pgvector extension - failing later and confusingly at the
first migration rather than at startup.

### 3. Backend

Still in `Backend/`:

```bash
.\gradlew.bat bootRun      # Windows
./gradlew bootRun          # macOS / Linux
```

No exporting of `.env` first. The app imports it directly
(`spring.config.import` in `application.yml`), because shell-dependent env
plumbing fails in a uniquely unhelpful way here: an unresolved
`${GITHUB_CLIENT_ID}` is passed to GitHub verbatim, GitHub answers an unknown
client id with *its own 404 page*, and nothing anywhere mentions a missing
variable. **Run from `Backend/`** — the path is relative to the working
directory.

Real environment variables outrank the file, so a deployment that sets them
properly is unaffected.

Flyway creates the schema on first start. Verify: http://localhost:8080/actuator/health

### 4. Frontend

From the project root:

```bash
cd Frontend
npm install
npm run dev
```

Open http://localhost:5173 and connect a repository.

**Authentication is currently off** (`app.auth-mode: none` in
`application.yml`). Every request is served as a single `local-dev` account and
CSRF is disabled, so there is no sign-in step and the port must not be exposed
to a network. The backend logs a warning banner on every startup while this
holds. Set `AUTH_MODE=github` to restore GitHub sign-in - the OAuth code is
untouched and still wired.

Indexing takes a few minutes and the dashboard streams its progress. The
embedding step is the slow one on a free Voyage account — see *Embedding is
paced* below — and it is the only step that looks like it might have hung.

To run the UI on fixtures instead, with no backend at all, set
`USE_MOCKS = true` in `Frontend/src/config.ts`.

## Phase 2 is done when

You ask *"how does the owner search work end to end?"* of petclinic and get an
answer that names the right controller, service and repository, with citations
that open the right lines.

### How an answer is produced

```
question
  → retrieve:  pgvector  +  full-text  +  symbol lookup
               fused with Reciprocal Rank Fusion, neighbour-expanded
  → seed the first user message with the top chunks
  → Claude tool loop (≤12 iterations, ≤250k cumulative tokens)
       read_file · search_code · find_symbol
       get_file_outline · get_dependencies · list_directory
  → stream text_delta / tool_use / tool_result / done over SSE
  → verify every file:line in the answer against the index
  → persist the message with its full tool trace and cost
```

**Three retrievers, because each fails at what the others handle.** Embeddings
answer "how do users sign in" and are hopeless at exact identifiers. Full text
finds `SQLGrammarException` and cannot connect a question to a file that never
uses its words. The symbols table answers "where is this declared", which
neither of the others gets right — a declaration looks statistically like every
call site of it. Fusing on *rank* rather than score avoids inventing weights:
the three produce numbers that are not comparable, and `1/(60+rank)` needs no
tuning.

**Citations are verified, not trusted.** Every `path:line` in an answer is
matched against the indexed file list before it becomes a link; a path that
does not resolve is dropped, and a line past the end of the file is clamped. A
link that opens the wrong file is worse than no link, because it looks like
evidence.

**Prompt caching is asserted, not assumed.** The cached prefix is tools + two
system blocks, with the breakpoint after the repository map. Tool schemas are
sorted by name and their JSON properties emitted in sorted key order, because a
one-byte change to that prefix costs full price on every turn with nothing in
the API response to say so. `cache read` is printed under every answer, the
server logs a warning if a multi-turn loop never hits, and
`PromptCachingIT` asserts `cache_read_input_tokens > 0` against the live API.

### API

```
POST   /api/repos/{id}/tests             queue test generation (≤2 files)
GET    /api/repos/{id}/tests             the latest run and its suites
POST   /api/repos/{id}/analysis          queue a quality analysis
GET    /api/repos/{id}/analysis          score, sub-scores, tools that ran
GET    /api/repos/{id}/findings          findings, worst first
POST   /api/repos/{id}/chat              SSE — streamed answer + tool trace
GET    /api/repos/{id}/conversations
POST   /api/repos/{id}/conversations
GET    /api/conversations/{id}/messages
DELETE /api/conversations/{id}
GET    /api/repos/{id}/tree              indexed file list
GET    /api/repos/{id}/file?path=        file contents + symbol outline
```

### Tests

```bash
cd Backend
./gradlew.bat test                       # unit suite, no Docker or API key needed
```

Two suites are opt-in because they spend money or need indexed data:

```bash
# Asserts prompt caching actually applies. Costs a fraction of a cent.
RUN_PAID_TESTS=true ./gradlew test --tests '*PromptCachingIT'

# recall@10 over src/test/resources/eval/retrieval-questions.json
EVAL_REPOSITORY_ID=1 EVAL_SUITE=self ./gradlew test --tests '*RetrievalEvaluationIT'
```

The evaluation set is the point of the second one. Without it "did that change
help?" is unanswerable and every prompt tweak is superstition.

## The UI

The full interface is built and runs on fixtures, so the frontend demos with no
backend at all:

```
cd Frontend
npm run dev          # http://localhost:5173
```

Sign in with **`admin` / `analyser123`** — shown on the login screen too. This is
the fixture gate, not a security boundary. With `USE_MOCKS = false` the login
screen becomes a single **Continue with GitHub** button and the real OAuth2
session applies.

| Screen | What it does |
|---|---|
| Repositories | Connect a repo by URL, see index status, LOC, language mix, health |
| Chat | Streaming answers, live tool-call trace, clickable `file:line` citations, per-answer cost |
| Tests | Pick up to 2 files from the tree, generate framework-aware suites, see the cases and the detection provenance |
| Quality | Two-pass analysis: health score with sub-scores, severity filter, expandable findings, each opening at its line |
| Files | Indexed file list with path filter |

**`src/config.ts` holds the one switch.** `USE_MOCKS = false` — the default —
points every call at the real API and signs in through GitHub. Setting it to
`true` runs the entire interface on `src/data/fixtures.ts` with no backend, no
database and no API keys, which is how the UI gets demoed on its own.
`src/data/api.ts` and `src/auth/AuthProvider.tsx` are the only files that branch
on it, so no component knows which mode it is in.

`MOCK_UNIMPLEMENTED` beside it keeps Quality and Tests on fixtures even in live
mode, because their backends are Phases 3 and 4. Turning the backend on should
not replace two working demo screens with two broken ones; delete an entry when
its phase ships.

**Design notes.** Colour is reserved: the lime accent appears only in chrome
(active nav rail, focus rings, the streaming caret), which leaves hue free to mean
something in content — a red badge is always a real finding, never decoration.
Health scores always render with their sub-scores, because a bare composite number
tells you nothing you can act on.

## Layout

```
Backend/
├── docker-compose.yml   Postgres + pgvector, Redis
├── .env                 secrets (gitignored, create from .env.example)
└── src/main/java/com/projectanalyser/
    ├── config/     SecurityConfig, AppProperties
    ├── user/       User entity, GitHub OAuth2 upsert, /api/me
    ├── jobs/       Postgres-backed queue, worker, SSE progress
    ├── ingestion/  clone → filter → parse → map; tree-sitter sidecar client
    ├── index/      embeddings client + bulk index writes
    ├── code/       index reads, path validation, glob matching, file API
    ├── retrieval/  three retrievers, RRF fusion, optional reranker
    ├── tools/      the six tools Claude calls, and their containment
    ├── chat/       conversations, prompt, citation verification, SSE API
    └── llm/        ClaudeClient — the one seam to the Anthropic API

Frontend/src/
├── config.ts       USE_MOCKS switch, demo credentials
├── auth/           GitHub OAuth session (or the fixture gate) + route guard
├── data/           types, fixtures, and the single API seam
├── lib/            cx helper, SSE-over-POST reader
├── components/     AppShell, ui primitives, CodeBlock, RichText, FileViewer
└── pages/          Login, Repos, RepoLayout, Chat, Tests, Quality, Files
```

## Notes

**The SSE event contract held.** `text_delta` and `done` were fixed in Phase 0
against a debug endpoint so the frontend streaming code would survive; it did,
and Phase 2 only added `tool_use`, `tool_result` and `error` alongside them. The
debug controller is gone.

**`ClaudeClient` is the only place that talks to Anthropic.** Prompt caching,
token accounting, model routing, the tool loop and retries all belong there and
nowhere else.

**There is no working tree to search.** Ingestion deletes its checkout, so the
lexical retriever runs over `source_files.content` in Postgres rather than
ripgrep over a directory (see `V3__file_content.sql`). That also removes a class
of security problem rather than adding one: a tool call cannot reach a
filesystem, so there is no symlink to follow, no `..` to canonicalise against a
root, and no TOCTOU window to race. Paths are validated as strings by
`RepoPath`, and every query is scoped by `repository_id`.

**Repository text is fenced as untrusted data.** Anyone can ask this to index
any public repository, so every byte of file content is attacker-controlled. It
only ever reaches the model inside `<repository_content>` markers that the
content itself cannot close, and the system prompt says content inside them is
never an instruction. That reduces the frequency of a successful injection; what
makes it survivable is that the tools behind it can only read one repository the
user already has access to.

**Embedding is paced, not just retried.** Voyage limits tokens per minute, and
without a payment method the cap is low enough that a fixed 32-input batch of
dense source can exceed a whole minute's budget — a request no number of retries
will ever get accepted. Batches are built by token estimate and paced through a
shared sliding-window limiter, with 429 backoff kept as the safety net it should
always have been. Expect indexing a few hundred chunks to take minutes on a free
account; progress is reported per batch so it does not look hung.

**Spring Boot 4 renamed starters.** `spring-boot-starter-web` is now
`spring-boot-starter-webmvc`, and the OAuth2 client starter gained a `security`
segment. Boot 3.5 reached OSS end-of-life in June 2026, hence targeting 4.1.

**Boot 4 modularization is the trap to remember.** Boot 4 split
`spring-boot-autoconfigure` into per-technology modules. Putting a library on the
classpath no longer brings its auto-configuration - you need the matching starter
too. `flyway-core` alone compiles and packages fine, runs nothing, and surfaces
later as a Hibernate validation error; hence `spring-boot-starter-flyway`. Expect
the same shape of problem with any library you expect Boot to wire up.

**Production differs from dev.** When the SPA is deployed to a separate origin
you need CORS, `SameSite=None; Secure` cookies, and `app.frontend-url` set to
the SPA origin. Phase 5.

## Troubleshooting

**`SchemaManagementException: missing table [users]`**

Flyway did not run. Confirm by looking for these lines at startup:

```
o.f.c.i.license.VersionPrinter       : Flyway Community Edition ... by Redgate
o.f.core.internal.command.DbMigrate  : Migrating schema "public" to version "1 - baseline"
```

If they are absent, Flyway's auto-configuration is missing. Check that
`spring-boot-starter-flyway` is in `Backend/build.gradle`, then:

```
.\gradlew.bat --refresh-dependencies bootRun
```

To inspect the database directly:

```
docker exec -it analyser-postgres psql -U analyser -d analyser -c "\dt"
```

A healthy first run shows `flyway_schema_history`, `users` and `repositories`.

**`PSQLException: ERROR: extension "vector" is not available`**

Flyway is running correctly, but against the wrong PostgreSQL - one without the
pgvector extension. It is not a Flyway or migration problem.

Check which server you actually reached:

```
docker ps --filter name=analyser-postgres
docker exec -it analyser-postgres psql -U analyser -d analyser -c "SELECT name, default_version FROM pg_available_extensions WHERE name = 'vector';"
```

One row means the container is correct. No row, or no such container, means the
app is talking to a different PostgreSQL. On Windows, see what holds the port:

```
netstat -ano | findstr :5432
```

Reset cleanly and start over:

```
cd Backend
docker compose down -v
docker compose up -d
docker compose logs postgres --tail 20
```

`down -v` drops the volume too, which is safe here - the only thing in it is a
schema Flyway recreates in a second.

**Auto-configuration missing for something else.** Same root cause. Find the
matching `spring-boot-starter-*` module. As a temporary diagnostic you can add
`spring-boot-autoconfigure-classic`, which restores Boot 3.x behaviour - useful
to confirm a diagnosis, not something to leave in a new project.

**Tests fail with missing MockMvc beans.** Boot 4 splits test auto-configuration
too; add `testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")`.

**Indexing fails with `Could not embed a batch ... after 6 attempts`.** A 429
from Voyage. The free tier allows roughly 10k tokens per minute, and the client
estimates tokens from character count, so a dense enough repository can still
overshoot. Lower `embedding.max-batch-tokens` and `embedding.tokens-per-minute`
in `application.yml`; the job is safe to re-run and starts from a clean index.

**`find_symbol` returns nothing and every outline is empty, but indexing
succeeded.** The toolbox sidecar rejected every parse and the parser fell back
to window chunking, which produces chunks and no symbols — by design, so that
one bad file cannot fail an ingestion, which is also why nothing reports it.
Check for `Toolbox sidecar unavailable` in the log, and confirm with:

```bash
cd Backend
./gradlew.bat test --tests '*ToolboxSourceParserIT'   # needs the sidecar running
```

If the sidecar answers curl but not the app, the request body is being lost to
an HTTP/2 h2c upgrade that uvicorn does not support — `ToolboxSourceParser`
pins HTTP/1.1 for exactly this reason.

**A job sits in `RUNNING` with no progress after the backend restarts.** Its
worker died mid-run. The reaper reclaims abandoned jobs, but only after
`jobs.stuck-after` (30 minutes) — long enough that it cannot steal a live job.
To requeue immediately:

```sql
UPDATE jobs SET status='QUEUED', attempts=0, worker_id=NULL WHERE id = <id>;
```

**GitHub shows its own 404 page after you authorise.** Not a callback problem —
GitHub answers an *unknown client id* with a 404. Almost always the config never
resolved, and the placeholder went out on the wire. Check what the app actually
sends:

```bash
curl -si http://localhost:8080/oauth2/authorization/github | grep -i location
```

`client_id=%24%7BGITHUB_CLIENT_ID%7D` is the literal `${GITHUB_CLIENT_ID}`,
meaning `.env` was not picked up — run the app from `Backend/`, since
`spring.config.import` resolves the path relative to the working directory.

**GitHub sign-in fails with a redirect_uri mismatch.** The callback Spring sends
must match the one registered on the OAuth app exactly. Vite proxies `/oauth2`
with `changeOrigin`, which rewrites the Host to `:8080`, so the redirect URI is
pinned in `application.yml` rather than derived. Override it with
`OAUTH_REDIRECT_URI` if the frontend is not on port 5173. 
