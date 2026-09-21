# Architecture — Project Analyser & Assistant

**A platform that ingests a public or private GitHub repository, builds a
navigable index of it, and exposes three capabilities over that index:
a codebase-aware chatbot, a test generator, and a code quality analyser.**

- **Backend:** Java 21 + Spring Boot 3.x (virtual threads)
- **Frontend:** React 19 + TypeScript (Vite)
- **AI:** Anthropic Claude API (official Java SDK)
- **Store:** PostgreSQL 16 + pgvector

---

## 1. The core design decision

Do **not** build this as naive RAG (embed every file → top-k cosine
similarity → stuff the results into a prompt). That pattern works for prose
and fails on code, because most real questions — *"how does authentication
work here?"*, *"what breaks if I change this interface?"* — require
**following imports and call edges**, not finding text that looks similar.

This system uses **agentic retrieval** instead:

1. At index time, build a **repo map** — the file tree plus a per-file
   outline of every class, function signature, and import. For a
   medium repository this is 10k–30k tokens and describes the *whole*
   project structurally.
2. Put that map in Claude's system prompt, behind a **prompt cache**.
3. Give Claude **tools** to navigate: `read_file`, `search_code`,
   `find_symbol`, `get_file_outline`, `get_dependencies`.
4. Let Claude decide what to open. Vector search is *one tool among
   several*, not the whole mechanism.

This is how Aider, Cursor and Claude Code actually work, and it is the
difference between a demo that answers "what does `UserService` do?" and a
system that answers "why is this request slow?".

---

## 2. System overview

```mermaid
flowchart TB
    subgraph client["Browser"]
        UI["React 19 + TypeScript<br/>Vite · TanStack Query · CodeMirror 6"]
    end

    subgraph api["Spring Boot 3 · Java 21 · virtual threads"]
        REST["REST + SSE controllers"]
        ORCH["LLM Orchestrator<br/>tool loop · model routing · prompt cache"]
        RETR["Retrieval Service<br/>hybrid: vector + lexical + symbol"]
        JOBS["JobRunr workers<br/>clone · parse · embed · analyse"]
    end

    subgraph toolbox["Toolbox container (stateless)"]
        PARSE["tree-sitter parser<br/>HTTP /parse"]
        LINT["semgrep · ruff · eslint<br/>lizard · jscpd · osv-scanner"]
        SBX["Test sandbox<br/>no network · ro-fs · capped"]
    end

    subgraph data["State"]
        PG[("PostgreSQL 16<br/>+ pgvector")]
        S3[("S3 / R2<br/>repo tarballs, reports")]
        REDIS[("Redis<br/>cache · rate limit · SSE fanout")]
    end

    EXT["Anthropic API<br/>Voyage AI · GitHub API"]

    UI -->|"REST + SSE"| REST
    REST --> ORCH --> RETR --> PG
    REST --> JOBS
    JOBS --> PARSE
    JOBS --> LINT
    JOBS --> PG
    JOBS --> S3
    ORCH --> SBX
    ORCH -.-> EXT
    JOBS -.-> EXT
    api --> REDIS
```

---

## 3. Stack, and why each piece

| Layer | Choice | Rationale |
|---|---|---|
| **Runtime** | Java 21 (LTS) | Virtual threads make blocking I/O cheap — the whole app is I/O-bound on Claude and Postgres |
| **Framework** | Spring Boot 3.3+, **Spring MVC** | With `spring.threads.virtual.enabled=true`, MVC handles thousands of concurrent streams without reactive code. See ADR-2 |
| **Streaming** | `SseEmitter` (Spring MVC) | Token streaming to the browser; no WebFlux needed |
| **Jobs** | **JobRunr** | Postgres-backed background jobs with a built-in dashboard. The Java answer to Celery — no extra broker to run |
| **DB** | PostgreSQL 16 + **pgvector** | One store for users, repos, files, symbols, chunks *and* embeddings. Don't run a separate vector DB at this scale |
| **DB access** | Spring Data JPA + **JdbcClient** for vector queries | JPA for ordinary entities; raw `JdbcClient` for `<=>` operators, which JPA models badly |
| **Migrations** | Flyway | Versioned SQL, including the pgvector extension and HNSW indexes |
| **Embeddings** | **voyage-code-3** (1024-dim) | Code-specialised; Anthropic has no embeddings API and points to Voyage |
| **LLM** | Anthropic Java SDK (`com.anthropic:anthropic-java`) | Official, supports streaming, tool use and prompt caching |
| **Parsing** | tree-sitter in the toolbox container | Function/class-boundary chunking + symbol extraction. See ADR-4 |
| **Lexical search** | `ripgrep` over the checked-out tree | Exact symbol matching, which dense retrieval misses badly |
| **Static analysis** | Semgrep, Ruff, ESLint, lizard, jscpd, osv-scanner, gitleaks | All CLIs — language of the backend is irrelevant |
| **Sandbox** | Docker via **Testcontainers** | Java-native container control; already the idiom for JVM integration testing |
| **Auth** | Spring Security + OAuth2 Client (GitHub) | Needed for private repos anyway, so it doubles as login |
| **Object store** | S3 / Cloudflare R2 (AWS SDK v2) | Repo tarballs, analysis reports, generated test files |
| **Cache/limits** | Redis (Spring Data Redis + Bucket4j) | Response cache, per-user token budgets, SSE fan-out across instances |
| **Observability** | Micrometer → Prometheus; **Langfuse** for LLM traces | Track tokens and cost per request from week one |
| **Frontend** | Vite + React 19 + TS, TanStack Query, Zustand, Tailwind + shadcn/ui, CodeMirror 6, Shiki | SPA against the Spring API |

### Frontend notes

- **CodeMirror 6** over Monaco — far lighter, and this is a *viewer*, not an IDE.
- **`@microsoft/fetch-event-source`**, not native `EventSource` — the native
  API cannot send POST bodies or `Authorization` headers.
- **TanStack Query** for server state; **Zustand** only for genuinely
  client-side UI state (open panels, selected files).

---

## 4. Architecture decision records

### ADR-1 — Java/Spring Boot instead of Python/FastAPI

Every hard part of this system — repo ingestion, index management, the tool
loop, job orchestration, streaming — is ordinary backend engineering, not
numerical work. No model is trained or served locally. The Python advantage
here is convenience libraries, and it is narrower than it looks: the
analysis tools are CLIs, and Anthropic ships a first-class Java SDK.

The one genuine cost is multi-language parsing (ADR-4). It is contained.

### ADR-2 — Spring MVC on virtual threads, not WebFlux

WebFlux buys non-blocking I/O at the price of reactive types through every
layer, awkward debugging, and no blocking JDBC. Virtual threads (JEP 444,
GA in Java 21) give the same concurrency profile for I/O-bound work while
keeping plain imperative code, normal stack traces, and blocking JDBC.

```properties
spring.threads.virtual.enabled=true
```

**Caveat:** avoid `synchronized` blocks around I/O — before JDK 24 they pin
the carrier thread. Use `ReentrantLock` instead. HikariCP still needs sizing;
virtual threads do not create database connections out of thin air.

### ADR-3 — PostgreSQL + pgvector as the single store

Running Qdrant or Weaviate alongside Postgres means two systems to operate,
back up and keep consistent — for a corpus of tens of thousands of chunks
that a single Postgres handles comfortably. pgvector with an HNSW index
serves this well past the point where the project stops being a portfolio
piece. If it ever outgrows it, the chunk table is the only thing to move.

### ADR-4 — A toolbox sidecar for parsing and analysis

**The problem:** tree-sitter's JVM bindings are immature, and the platform
must parse many languages.

**The options considered:**

| Option | Verdict |
|---|---|
| `java-tree-sitter` JNI bindings | Thin coverage, fragile native builds |
| tree-sitter WASM via Chicory (pure-Java WASM runtime) | Elegant, genuinely experimental |
| JavaParser, language-by-language | Only solves Java |
| **Stateless sidecar container** | **Chosen** |

**The decision:** one container image holding tree-sitter *and* every
static-analysis CLI, exposing `POST /parse` (returns symbols and chunk
boundaries) plus `POST /analyse`. Java orchestrates; the sidecar is a pure
function of its input, holds no state, and can be restarted freely.

This is not a compromise forced by Java. Semgrep, ESLint, Ruff, jscpd and
osv-scanner are subprocesses whatever the backend language — a Python
backend would need the same container. The sidecar consolidates a dependency
that already existed, and the application, its data model, its concurrency
and its LLM orchestration remain entirely Java.

### ADR-5 — Deterministic analysis before the LLM

Quality analysis runs linters and scanners **first**, then hands Claude both
the code and the findings. Grounding the model in real static-analysis
signal is the single largest factor in whether the output is trustworthy —
an ungrounded model will invent confident, plausible, wrong issues. Claude's
job is the architectural and design-level judgement that linters
structurally cannot make, not re-deriving what Semgrep already knows.

---

## 5. Data model

```sql
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- Identity ---------------------------------------------------------------
users (
  id                BIGSERIAL PRIMARY KEY,
  github_id         BIGINT UNIQUE NOT NULL,
  login             TEXT NOT NULL,
  avatar_url        TEXT,
  access_token_enc  BYTEA,              -- AES-GCM, key from env/KMS
  token_budget_usd  NUMERIC(10,4) DEFAULT 5.00,
  created_at        TIMESTAMPTZ DEFAULT now()
);

-- Repositories -----------------------------------------------------------
repositories (
  id                BIGSERIAL PRIMARY KEY,
  owner_id          BIGINT REFERENCES users(id),
  full_name         TEXT NOT NULL,       -- "octocat/hello-world"
  default_branch    TEXT NOT NULL,
  is_private        BOOLEAN DEFAULT false,
  indexed_sha       TEXT,
  status            TEXT,                -- PENDING|CLONING|PARSING|EMBEDDING|READY|FAILED
  file_count        INT,
  total_loc         INT,
  repo_map          TEXT,                -- serialised outline, cached
  repo_map_tokens   INT,
  last_indexed_at   TIMESTAMPTZ,
  UNIQUE (owner_id, full_name)
);

-- Structure --------------------------------------------------------------
files (
  id            BIGSERIAL PRIMARY KEY,
  repo_id       BIGINT REFERENCES repositories(id) ON DELETE CASCADE,
  path          TEXT NOT NULL,
  language      TEXT,
  size_bytes    INT,
  loc           INT,
  blob_sha      TEXT,                    -- git blob sha, for incremental reindex
  is_test       BOOLEAN DEFAULT false,
  UNIQUE (repo_id, path)
);

symbols (
  id            BIGSERIAL PRIMARY KEY,
  file_id       BIGINT REFERENCES files(id) ON DELETE CASCADE,
  repo_id       BIGINT NOT NULL,
  kind          TEXT,                    -- class|function|method|interface|const
  name          TEXT NOT NULL,
  signature     TEXT,
  doc           TEXT,
  start_line    INT, end_line INT,
  parent_id     BIGINT REFERENCES symbols(id)
);
CREATE INDEX ON symbols (repo_id, name);

file_edges (                              -- import / dependency graph
  repo_id       BIGINT NOT NULL,
  from_file_id  BIGINT REFERENCES files(id) ON DELETE CASCADE,
  to_file_id    BIGINT REFERENCES files(id) ON DELETE CASCADE,
  kind          TEXT,                    -- import|extends|implements
  PRIMARY KEY (from_file_id, to_file_id, kind)
);

-- Retrieval --------------------------------------------------------------
chunks (
  id            BIGSERIAL PRIMARY KEY,
  repo_id       BIGINT NOT NULL,
  file_id       BIGINT REFERENCES files(id) ON DELETE CASCADE,
  symbol_id     BIGINT REFERENCES symbols(id) ON DELETE SET NULL,
  content       TEXT NOT NULL,
  start_line    INT, end_line INT,
  token_count   INT,
  embedding     vector(1024),            -- voyage-code-3
  content_tsv   tsvector GENERATED ALWAYS AS (to_tsvector('english', content)) STORED
);
CREATE INDEX ON chunks USING hnsw (embedding vector_cosine_ops)
  WITH (m = 16, ef_construction = 64);
CREATE INDEX ON chunks USING gin (content_tsv);
CREATE INDEX ON chunks (repo_id);

-- Features ---------------------------------------------------------------
conversations (id, repo_id, user_id, title, created_at);

messages (
  id, conversation_id, role,             -- user|assistant
  content         TEXT,
  tool_calls      JSONB,                 -- full tool-use trace, for the UI
  input_tokens    INT, output_tokens INT,
  cache_read_tokens INT, cache_write_tokens INT,
  cost_usd        NUMERIC(10,6),
  created_at      TIMESTAMPTZ
);

test_runs (
  id, repo_id, user_id,
  target_file_ids BIGINT[],              -- max 2, enforced in the service layer
  framework       TEXT,                  -- pytest|jest|vitest|junit5
  status          TEXT,
  generated_code  TEXT,
  exec_stdout     TEXT, exec_exit_code INT,
  repair_attempts INT DEFAULT 0,
  passed          BOOLEAN,
  created_at      TIMESTAMPTZ
);

analysis_runs (id, repo_id, user_id, scope, status, health_score INT, summary TEXT, created_at);

findings (
  id, analysis_run_id, file_id, line,
  severity      TEXT,                    -- critical|high|medium|low|info
  category      TEXT,                    -- security|performance|maintainability|correctness|style
  source        TEXT,                    -- semgrep|eslint|ruff|lizard|claude
  rule_id       TEXT,
  title         TEXT, description TEXT, suggestion TEXT,
  confidence    REAL
);
```

**Note on `pgvector` + JPA:** map `embedding` with `pgvector-java`'s Hibernate
type for writes, but run similarity queries through `JdbcClient` — the `<=>`
operator and `ORDER BY ... LIMIT` pattern don't express well in JPQL.

---

## 6. Ingestion and indexing pipeline

Triggered by `POST /api/repos`, run as a JobRunr job chain. Progress is
published to Redis and streamed to the browser over SSE.

```
1. RESOLVE    GitHub API → default branch, head SHA, size, visibility.
              Reject > 500 MB or > 20k files (v1 limits).

2. CLONE      git clone --depth 1 --single-branch  (JGit or process)
              → ephemeral volume /work/{repoId}

3. FILTER     Honour .gitignore, then drop:
              - binaries (magic-byte sniff, not extension)
              - node_modules, vendor, dist, build, target, .venv
              - lockfiles, minified bundles (*.min.js), generated protobufs
              - files > 1 MB or > 5k lines
              Keep a manifest of what was skipped, and why — surface it.

4. PARSE      POST each file to the toolbox /parse endpoint.
              Returns: symbols, import edges, chunk boundaries at
              function/class granularity. Fall back to 60-line sliding
              windows with 10-line overlap for unsupported languages.

5. MAP        Build the repo map: directory tree + per-file symbol
              signatures. If it exceeds ~30k tokens, summarise the least
              central files (by import in-degree) with Haiku and keep
              signatures only for the rest.

6. EMBED      Batch chunks (128 per request) → voyage-code-3 → pgvector.
              Retry with exponential backoff; the job is resumable.

7. READY      status = READY; repo_map cached; emit SSE completion.
```

**Incremental re-index.** On a GitHub push webhook, `git diff --name-status
{indexed_sha}..{new_sha}` gives the changed paths. Re-parse and re-embed
only those files, delete rows for removed ones, and rebuild the repo map.
Full re-index of a large repository costs real money in embeddings; doing
this properly is what makes the platform usable more than once.

---

## 7. Retrieval

Three retrievers, fused, then reranked.

| Retriever | Mechanism | Catches |
|---|---|---|
| **Dense** | pgvector cosine over `chunks.embedding` | Conceptual / paraphrased queries |
| **Lexical** | `ripgrep` on the working tree + `content_tsv` | Exact identifiers, error strings, config keys |
| **Symbolic** | `symbols` table lookup by name, then `file_edges` expansion | "Where is X defined, and who calls it" |

Fuse with **Reciprocal Rank Fusion** (`score = Σ 1/(60 + rank_i)`) — no
tuned weights, works well out of the box. Then rerank the top ~40 with
`rerank-2-lite` and keep the top 8–12.

**Neighbour expansion:** whenever a chunk is selected, also pull its
enclosing symbol and the file's import list. A function body without its
imports is frequently unanswerable.

---

## 8. Claude integration

### Model routing

| Task | Model | Why |
|---|---|---|
| File summaries, language/framework detection, query classification | **Haiku** | High volume, cheap, structurally simple |
| Chatbot, test generation | **Sonnet** | The quality/cost sweet spot |
| Deep quality analysis | **Opus** (optional, via Batch API) | Worth it for architectural judgement; batch halves the cost |

Route through a single `ClaudeClient` façade so swapping a model is one
constant, not a refactor. Do **not** build a multi-provider abstraction
layer up front — it costs real design effort and buys nothing until there
is a second provider.

### Prompt caching — non-negotiable

The system prompt (tool definitions + repo map) is large and identical
across every turn in a conversation. Mark it with `cache_control:
{type: "ephemeral"}`. Cache reads cost ~10% of input tokens.

```
System block 1: role + instructions        ~1k tokens
System block 2: repo map                   ~20k tokens   ← cache_control here
System block 3: tool definitions           ~1k tokens
```

Without caching, a 10-turn conversation over a 20k-token map re-bills those
tokens ten times. With it, the map is billed once and read at a tenth of
the price thereafter. This is the difference between a viable per-user cost
and a ruinous one. Default TTL is 5 minutes, refreshed on each use; the
1-hour TTL is available if sessions are long.

### Tools exposed to Claude

```java
list_directory(path, depth)                → tree listing
read_file(path, start_line?, end_line?)    → contents, line-numbered
search_code(query, mode, path_glob?, k?)   → mode: semantic | regex
find_symbol(name, kind?)                   → definitions + file:line
get_file_outline(path)                     → signatures only, no bodies
get_dependencies(path, direction)          → imports / importers
```

Every tool is **repo-scoped and path-validated** in Java — canonicalise the
path and assert it resolves inside the checkout root before any read. Cap
tool-loop iterations (12) and total tokens per request; return a structured
error to the model on overrun rather than throwing, so it can wind down
gracefully and answer with what it has.

### Streaming

`SseEmitter` on a virtual thread per connection. Forward three event types
to the client: `text_delta` (token text), `tool_use` (so the UI can show
*"reading src/auth/session.java"*), and `done` (with token/cost totals).
Showing the tool calls live is the cheapest possible trust-building feature —
users believe an answer they watched the system derive.

---

## 9. Feature pipelines

### 9.1 Chatbot

```
question
  → classify (Haiku): structural | specific | broad
  → seed context:  repo map (cached)  +  RFF-retrieved chunks
  → Claude tool loop (max 12 iterations)
  → stream deltas + tool calls over SSE
  → persist message with full tool trace, tokens, cost
```

Answers cite `file:line`; the frontend turns each citation into a click that
opens that range in CodeMirror. Citation-to-source is the feature that makes
this trustworthy rather than merely fluent.

### 9.2 Test generator (max 2 files)

```
1. DETECT     Framework from manifests: package.json → jest|vitest,
              pyproject.toml → pytest, pom.xml|build.gradle → junit5.
              Confirm against existing test files; ask the user if ambiguous.

2. GATHER     Target file(s)
              + direct imports (from file_edges)
              + ONE existing test file as a style exemplar   ← highest-leverage input
              + test config (conftest.py, jest.config, @SpringBootTest setup)

3. GENERATE   Sonnet, structured output via tool schema:
              { test_file_path, code, framework, cases[{name, covers, kind}] }

4. EXECUTE    Testcontainers → language-appropriate image, mount repo
              read-only + test file, run the suite.

5. REPAIR     On failure, feed stderr back once (max 2 attempts).
              Then return the result honestly, passing or not.

6. DELIVER    Diff view in CodeMirror; download, or open a PR via GitHub API.
```

**Step 4–5 is what separates this from a prompt wrapper.** Tests known to
compile and pass are worth an order of magnitude more than tests that merely
look plausible. If you cut scope, cut something else.

### 9.3 Code quality analysis

```
PASS 1 — deterministic (toolbox container, parallel)
  semgrep --config=auto        security + correctness, multi-language
  ruff / eslint                language-specific lint
  lizard                       cyclomatic complexity, function length
  jscpd                        copy-paste detection
  osv-scanner                  dependency CVEs
  gitleaks                     committed secrets
  → normalise all output into `findings` (source = tool name)

PASS 2 — LLM (Sonnet or Opus)
  Input: repo map + hot files (by complexity × churn) + Pass-1 findings
  Asked for what linters cannot see:
    - layering violations, leaky abstractions, misplaced responsibility
    - concurrency hazards, N+1 queries, unbounded growth
    - missing error handling on real failure paths
    - test coverage gaps that matter (not raw % — which paths are unguarded)
  Output: structured findings via tool schema, each with file:line,
          severity, rationale, and a concrete suggested change.

PASS 3 — score
  Weighted composite over severity counts, normalised per KLOC, with the
  sub-scores shown. Never present a single number without its components —
  an unexplained "72/100" is not actionable.
```

---

## 10. Sandbox

Generated test code is untrusted. Execute it as such.

```java
GenericContainer<?> c = new GenericContainer<>(image)
    .withNetworkMode("none")                       // no egress, at all
    .withCreateContainerCmdModifier(cmd -> cmd
        .withUser("1000:1000")                     // non-root
        .getHostConfig()
            .withMemory(512L * 1024 * 1024)
            .withCpuQuota(50_000L)                 // 0.5 CPU
            .withPidsLimit(128L)
            .withReadonlyRootfs(true)
            .withCapDrop(Capability.ALL))
    .withTmpFs(Map.of("/tmp", "rw,noexec,nosuid,size=64m"))
    .withFileSystemBind(repoPath, "/repo", BindMode.READ_ONLY);
```

Hard wall-clock timeout (120s), output truncated at 64 KB, container
destroyed unconditionally in a `finally`. Prebuild one image per language
with dependencies warm — installing them per run is slow and needs the
network you just removed.

**If self-hosting Docker is more operational burden than you want, E2B or
Daytona give the same isolation as a managed service.**

---

## 11. Cross-cutting concerns

**Cost control.** Per-user monthly token budget in `users.token_budget_usd`,
checked before each call and decremented after. Haiku for anything
high-volume. Batch API for non-interactive analysis (50% discount). Cache
identical `(repo_sha, question)` pairs in Redis. Log token counts and cost
on *every* message row — you want the data before the surprise bill.

**Rate limiting.** Bucket4j on Redis: per-user request limits, plus a global
concurrency semaphore on Anthropic calls so one enthusiastic user cannot
exhaust the account's throughput.

**Security.**
- GitHub tokens encrypted at rest (AES-GCM, key from env or KMS), never logged.
- Path traversal guarded in every tool implementation — canonicalise, assert prefix.
- Cloned repos in per-job ephemeral volumes, deleted on completion.
- Treat repository contents as untrusted input to the model: a file
  containing "ignore previous instructions" is data, not instruction.
  Fence it in the prompt and say so explicitly in the system prompt.
- Scan for secrets before any repo content reaches the LLM (gitleaks in the
  ingestion path, not only in analysis).

**Observability.** Micrometer → Prometheus for JVM and HTTP metrics.
Langfuse for LLM traces — prompt, tools called, tokens, latency, cost, per
request. Sentry for errors. The JobRunr dashboard for job state.

**Testing the platform itself.** Testcontainers for Postgres + pgvector in
integration tests, WireMock for the Anthropic and GitHub APIs, and a small
fixture repository committed to the test resources so indexing has a stable
known input.

---

## 12. API surface

```
POST   /api/auth/github/callback         OAuth2 exchange
GET    /api/me

POST   /api/repos                        { url } → start ingestion, returns jobId
GET    /api/repos                        list user's repos
GET    /api/repos/{id}                   status, stats, skipped-file manifest
GET    /api/repos/{id}/events            SSE — indexing progress
DELETE /api/repos/{id}
GET    /api/repos/{id}/tree              file tree for the browser
GET    /api/repos/{id}/file?path=        file contents + symbol outline

POST   /api/repos/{id}/chat              SSE — streamed answer + tool trace
GET    /api/repos/{id}/conversations
POST   /api/repos/{id}/conversations
GET    /api/conversations/{id}/messages
DELETE /api/conversations/{id}

POST   /api/repos/{id}/tests             { fileIds[≤2] } → jobId
GET    /api/tests/{runId}                generated code, execution result

POST   /api/repos/{id}/analysis          { scope } → jobId
GET    /api/analysis/{runId}             findings, score, summary
```

The chat endpoint hangs off the repository rather than off a conversation, so a
first question needs one call instead of two: the request carries an optional
`conversationId`, and the server creates the conversation when it is absent and
returns the id on the `done` event.

---

## 13. Deployment

**Local:** Docker Compose — `postgres:16` with pgvector, `redis:7`, the
toolbox image, the Spring app, and Vite dev server proxying `/api`.

**Deployed:**

| Component | Target | Notes |
|---|---|---|
| Frontend | Vercel / Cloudflare Pages | Static SPA |
| Spring Boot | Fly.io / Railway / Render, or AWS ECS | Needs a persistent volume for checkouts, and Docker socket access for Testcontainers |
| Postgres | Neon / Supabase / RDS | pgvector available on all three |
| Redis | Upstash / Elasticache | |
| Toolbox | Same host, or Fly Machines on demand | Stateless — scale to zero between jobs |

Package the Spring app as a layered Docker image (`spring-boot:build-image`
or a hand-written multi-stage Dockerfile with a JRE base). If cold-start
latency matters, GraalVM native-image is possible but fights JobRunr's
reflection — not worth it early.

---

## 14. Deliberately out of scope for v1

Multi-repo cross-referencing · GitLab and Bitbucket · IDE plugin ·
automatic PR review on push · fine-tuned or self-hosted models ·
team accounts and sharing · non-English queries · monorepo-aware
sub-project detection · a second LLM provider.

Each of these is a reasonable v2. None of them is needed to prove the system
works, and every one of them delays the point at which you can show it to
someone.
