# Build Plan — Project Analyser & Assistant

Companion to [Architecture.md](./Architecture.md). That document says *what*
the system is; this one says *what to build, in what order, and how to know
each part is done.*

---

## Guiding principles

1. **Vertical slices, not horizontal layers.** Ship one feature end-to-end
   (browser → API → Claude → browser) before starting the next. A backend
   with no UI proves nothing and demos nothing.
2. **The chatbot first.** It exercises ingestion, parsing, embedding,
   retrieval, the tool loop and streaming — every subsystem the other two
   features reuse. Build it first and the rest is assembly.
3. **Instrument from day one.** Token counts and cost on every LLM call,
   from the first one. Retrofitting this after a surprise bill is a bad
   week.
4. **Demoable at the end of every phase.** If a phase ends without something
   you could show a person, the phase was scoped wrong.

---

## Phase 0 — Skeleton (~1 week)

**Goal:** every moving part connected and saying hello, with nothing in them.

- [x] Spring Boot 4.1, Java 21, Gradle. `spring.threads.virtual.enabled=true`
- [x] Docker Compose: Postgres 16 + pgvector, Redis 7
- [x] Flyway baseline: `CREATE EXTENSION vector`, `users`, `repositories`
- [x] Spring Security + OAuth2 Client → GitHub login, session, `/api/me`
      — the frontend went on using its fixture login until Phase 2; the
      backend half had never actually been exercised by a browser
- [x] Vite + React 19 + TS + Tailwind; login flow, empty shell
- [x] `ClaudeClient` façade — one hardcoded call, streamed to a debug page
      (the debug controller is deleted; Phase 2 replaced it)
- [x] Micrometer + `/actuator`
- [ ] CI: GitHub Actions — build, test, Testcontainers Postgres
      — still outstanding. The unit suite runs green locally with no Docker or
      API key, so it is ready to be wired up

**Done when:** you log in with GitHub, land on an empty dashboard, click a
debug button, and watch Claude's tokens stream into the page.

---

## Phase 1 — Ingestion & the repo map (~2 weeks)

**Goal:** paste a GitHub URL, get a fully indexed repository.

- [x] Toolbox container: tree-sitter + `POST /parse` returning symbols,
      import edges, chunk boundaries. Start with 5 languages —
      Java, TypeScript, JavaScript, Python, Go
      — fixed in Phase 2: the client defaulted to HTTP/2, and the h2c upgrade
      against uvicorn silently dropped every request body. The parser degraded
      to window chunking exactly as designed, so indexing "succeeded" with
      zero symbols and nothing reported it. `ToolboxSourceParserIT` guards it
- [x] Postgres-backed job queue (not JobRunr — `FOR UPDATE SKIP LOCKED`, so
      job state lives in the same transactional store as what jobs produce)
- [x] Ingestion job chain: RESOLVE → CLONE → FILTER → PARSE → MAP → EMBED → READY
- [x] Shallow clone into an ephemeral working directory
- [x] Filter: `.gitignore`, binary magic-byte sniff, vendor dirs, size caps.
      **Keep the skipped-file manifest and show it** — users distrust a tool
      that silently ignores half their code
- [x] Flyway: `source_files`, `symbols`, `file_edges`, `chunks` + HNSW and GIN indexes
- [x] Voyage client — `voyage-code-4`, and batched by *token estimate* rather
      than a fixed count. A free account is capped at ~10k tokens/minute, and a
      128- or even 32-input batch of dense source exceeds that in one request,
      which no amount of backoff can rescue. Paced through a shared
      sliding-window limiter, with 429 retry kept as the safety net
- [x] Repo map builder + token budget
      — truncates to signatures-then-paths rather than summarising with Haiku;
      a summarisation pass per peripheral file is a real cost on every index,
      and the budget has not yet been the binding constraint
- [x] SSE progress endpoint; frontend shows live phase + percentage
      — including per-batch progress through the embedding step, which is
      minutes long on a free account and otherwise looks hung
- [x] Repo list, repo detail, file tree, file viewer
      — line-numbered with range highlighting and scroll-to, built on the
      existing `CodeBlock` rather than CodeMirror
- [x] Import graph — fixed in Phase 2: specifiers were reduced by stripping
      everything *after* the last dot, which turns `org.example.Owner` into a
      package name and matches no file, so Java and Python produced no edges
      at all

**Done when:** you paste `spring-projects/spring-petclinic`, watch progress
stream, and browse its indexed tree with symbol outlines.

**Watch out for:**
- Repo size — enforce the 500 MB / 20k file caps *before* cloning, from the
  GitHub API metadata, not after.
- Embedding cost — a large repo is real money. Test on small repos; put a
  hard chunk-count ceiling in configuration.
- Rate limits — GitHub 5000 req/hr authenticated; Voyage has its own. Both
  need backoff, and the job must be resumable from where it stopped.

---

## Phase 2 — Chatbot (~2 weeks)

**Goal:** the core feature, and the foundation for the other two.

- [x] Retrieval service: dense + lexical + symbolic, fused
      with RRF, reranked, neighbour-expanded
      — lexical runs over `source_files.content`, not ripgrep: ingestion
      deletes the checkout, so there is no working tree left to search.
      Reranking is a `Reranker` interface; Voyage sits behind
      `retrieval.rerank.enabled`, off by default because it is a second
      metered call on top of an ordering that already works
- [x] Tool implementations: `read_file`, `search_code`, `find_symbol`,
      `get_file_outline`, `get_dependencies`, `list_directory`
- [x] **Path validation on every one** — `RepoPath` rejects absolute, UNC,
      drive-letter, `..` and NUL forms; every query is scoped by
      `repository_id`, which is the containment that actually holds
- [x] Tool loop: max 12 iterations, token ceiling, graceful overrun handling
      — on overrun the tools are withdrawn (`tool_choice: none`) so the model
      writes an answer from what it found, and the answer says it was cut short
- [x] Prompt caching on the repo map system block — verify
      `cache_read_input_tokens` is actually non-zero on turn 2
      — `PromptCachingIT`, plus a server-side warning when a multi-turn loop
      never hits, plus the figure under every answer in the UI
- [x] `SseEmitter` streaming: `text_delta`, `tool_use`, `done`
      (and `tool_result`, `error`)
- [x] `conversations` / `messages` persistence with full tool trace and cost
- [x] Chat UI: streaming, **live tool-call display**, clickable `file:line`
      citations that open the file at that range
      — the existing `CodeBlock` gained range highlighting and scroll-to
      rather than pulling in CodeMirror and Shiki; syntax highlighting is the
      only part of that line item not done, and it is cosmetic
- [x] Prompt-injection fencing: repo content clearly delimited as untrusted
      data in the prompt — `UntrustedContent`, and the content cannot close
      its own fence

**Done when:** you ask *"how does the owner search work end to end?"* of
petclinic and get an answer that names the right controller, service and
repository, with citations that open the right lines.

**Watch out for:**
- **Verify prompt caching works.** It is the single largest cost lever and
  it fails silently — if the cached block changes by one byte, you pay full
  price and nothing warns you. Assert on the response's cache metrics.
- Tool-loop runaway. Cap iterations *and* cumulative tokens.
- Streaming through a proxy — disable buffering (`X-Accel-Buffering: no`)
  or SSE arrives in one lump at the end.

---

## Phase 3 — Code quality analysis (~1.5 weeks)

**Goal:** the deterministic layer alone is shippable; the LLM layer makes it good.

- [x] Toolbox: semgrep, ruff, lizard, gitleaks, osv-scanner
      — eslint and jscpd deferred: both need Node in the image and per-project
      config to say anything useful, and neither contributes on a JVM codebase.
      Add them when a JS-heavy repository is the fixture
- [x] `POST /analyse` running them in parallel, normalising to one schema
      — a tool that fails costs its own findings and nothing else, and every
      failure is named in the response so a thin report is visibly thin
- [x] Flyway: `analysis_runs`, `findings`
- [x] Pass 2 — Claude over hot files + Pass-1 findings, structured output via
      tool schema. The prompt is given the tool findings and told not to repeat
      them, which is what keeps the two passes saying different kinds of thing
- [x] Hot-file selection: complexity × git churn (`git log --numstat`)
      — needed a second, deeper clone: the ingestion clone is `--depth 1`, so
      `git log` sees one commit and churn comes out empty. Both factors are
      shifted by one before multiplying, or a missing churn figure annihilates
      the complexity signal that is actually present
- [x] Composite health score **with visible sub-scores**
      — density per KLOC rather than a count, superlinear in severity, and
      saturating so 200 style nits and 400 do not read as a 40-point difference
- [x] Dashboard: severity/category breakdown, findings list, inline
      highlighting in the file viewer, filters

**Done when:** analysing a repo with known issues surfaces them, each
finding opens at the right line, and the LLM findings are visibly *different
in kind* from the linter findings rather than duplicating them.

Met on petclinic: 6 dependency CVEs from osv-scanner against 3 findings from
the model — a validation guard that only applies to new entities, a mismatch
check that runs after binding has already happened, and a `@ModelAttribute`
method mutating state as a side effect. No overlap between the two passes.

**Watch out for:**
- Semgrep `--config=auto` is noisy. Curate rulesets per language.
- Deduplicate — several tools will report the same issue.
- Resist a bare score. `72/100` with no breakdown is not actionable and
  reads as arbitrary, because it is.

---

## Phase 4 — Test generator (~2 weeks)

**Goal:** the hardest phase, deliberately last.

- [x] Framework detection from manifests, confirmed against existing tests
      — a catalogue of ~25 rules covering Spring Boot, Quarkus, React, Next.js,
      React Native, Angular, Vue, Svelte, NestJS, Express, Django, FastAPI,
      Flask, ASP.NET Core, Laravel, Symfony, Rails and Go. The test *runner* is
      detected separately from the framework, because a React project may be on
      vitest or jest and guessing produces a file that will not run
- [x] Context assembly: targets + direct imports + **one existing test as a
      style exemplar** + test config
- [x] Generation with structured output via tool schema
- [x] Enforce the ≤2 file limit in the service layer
- [ ] Testcontainers sandbox: `--network none`, read-only rootfs, non-root,
      512 MB, 0.5 CPU, pids limit, all caps dropped, 120s wall clock
- [ ] Prebuilt per-language runner images with dependencies warm
- [ ] Repair loop: feed stderr back, max 2 attempts, then report honestly
- [ ] Diff view, download, and "open a PR" via the GitHub API

**Generate-only, deliberately** - this phase's own advice was "ship generate-only
first", and across eighteen frameworks execution means a prebuilt runner image
per ecosystem with dependencies already warm. `executed = false` was a
first-class outcome in V6 from the start, and the UI says plainly that a suite
was generated but not run rather than implying it passed.

**Done when:** you select two files, and get tests that were actually
executed — with the run output shown, pass or fail.

Half met: generation works and is verified on petclinic. Two files produced
`PetValidatorTests` (8 cases, no Spring context - correct for a plain
validator) and `OwnerControllerTests` (12 cases, `@WebMvcTest` with MockMvc),
both matching the project's license header, tab indentation, AssertJ style and
plural `Tests` suffix - all learned from its existing tests. Execution is what
remains.

**Watch out for:**
- Dependency installation inside a network-less container. Bake deps into
  the image; if a repo needs something unusual, degrade to generate-only
  and say so rather than hanging.
- Testcontainers needs Docker socket access in production — check your host
  supports it before you depend on it (Fly.io and ECS both need setup).
- Ship generate-only first. Add execution once the rest is stable.

---

## Phase 5 — Hardening & polish (~1.5 weeks)

- [ ] Incremental re-index on push webhook — `git diff` → re-parse changed
      files only. Full re-index of a large repo is expensive; this is what
      makes the platform usable more than once
- [ ] **Re-enable authentication.** `app.auth-mode` is `none` for development:
      every request is served as one local account and CSRF is off. Set it to
      `github` and confirm the startup warning banner is gone
- [ ] Token budgets per user, enforced before each call
- [ ] Bucket4j rate limiting + global Anthropic concurrency semaphore
- [ ] Langfuse LLM tracing; Sentry
- [ ] GitHub token encryption at rest (AES-GCM), verified not logged
- [ ] Empty states, error states, loading skeletons, mobile layout
- [ ] Deploy: frontend to Vercel, backend to Fly.io, Postgres on Neon
- [ ] README with architecture diagram, a 60-second demo GIF, and live link

**Done when:** a stranger can use it on a repo you have never seen without
you standing next to them.

---

## Timeline

| Phase | Focus | Estimate |
|---|---|---|
| 0 | Skeleton | 1 week |
| 1 | Ingestion & repo map | 2 weeks |
| 2 | Chatbot | 2 weeks |
| 3 | Quality analysis | 1.5 weeks |
| 4 | Test generator | 2 weeks |
| 5 | Hardening & deploy | 1.5 weeks |
| | **Total** | **~10 weeks part-time** |

Phases 3 and 4 are independent of each other — either order works. Both
depend on Phases 1–2.

---

## Risk register

| Risk | Likelihood | Mitigation |
|---|---|---|
| **Embedding/LLM cost overruns** | High | Hard caps on chunk count and tokens; Haiku for volume; caching verified in Phase 2; budgets in Phase 5. Test on small repos |
| **Prompt caching silently not applying** | High | Assert `cache_read_input_tokens > 0` in an integration test. Keep the cached block byte-stable |
| **Retrieval quality is mediocre** | Medium | Build a fixed evaluation set of ~30 question/expected-file pairs in Phase 2. Measure before tuning — otherwise you are guessing |
| **Sandbox escape or resource exhaustion** | Medium | Defence in depth (Phase 4 checklist). Consider E2B if self-hosting Docker proves painful |
| **Repo map exceeds context on large repos** | Medium | Token budget with Haiku summarisation of peripheral files; hard file-count cap |
| **Prompt injection from repo contents** | Medium | Fence repo content as untrusted data; never let tool output alter system instructions; gitleaks before content reaches the model |
| **Toolbox sidecar becomes a bottleneck** | Low | Stateless — scale horizontally, or scale to zero between jobs |
| **Scope creep into "a worse Cursor"** | High | The out-of-scope list in Architecture.md §14 is a commitment, not a wish list |

---

## Evaluation

Build this in Phase 2 and keep it current. Without it, "did that change help?"
is unanswerable and every prompt tweak is superstition.

- [x] **Retrieval:** ~30 questions against 2–3 fixture repos, each with the
  file(s) that *must* appear in context. Track recall@10.
  — `Backend/src/test/resources/eval/retrieval-questions.json`, run by
  `RetrievalEvaluationIT`. Two suites: petclinic, and this project indexed
  against itself so there is always a fixture available. It reports the
  per-question misses, not just the mean — a mean says something changed and
  never says what.
- **Chat:** the same questions, answers graded against a rubric —
  correctness, citation accuracy, no fabricated symbols. Grade with Claude,
  spot-check by hand.
- **Tests:** across ~20 fixture files — does it compile, does it pass, what
  is the coverage delta.
- **Quality:** inject known issues into a fixture repo; measure detection
  rate and false-positive rate.
- **Cost:** p50 and p95 dollars per question, per analysis, per test run.

---

## Notes on the Java choice

You asked how this reads on a CV. Two things worth being straight about.

**What the Java stack genuinely demonstrates.** This is not a thin wrapper
around an API. It is concurrent job orchestration, a non-trivial relational
and vector data model, hybrid information retrieval, sandboxed untrusted
code execution, streaming over SSE, OAuth integration, and cost engineering
against a metered external service. Doing that in Spring Boot on virtual
threads shows *depth in the stack you already work in*, and it is a
substantially better story than a Python project that says "I also did the
tutorial framework." Depth in one stack beats breadth across two, especially
in enterprise hiring where Java is the currency.

**Where the Java choice actually costs you.** Multi-language parsing is
genuinely easier in Python — tree-sitter's JVM bindings are weak, which is
why Architecture.md §ADR-4 puts parsing in a sidecar. That sidecar is a real
piece of complexity you would not need in a Python backend. It is a
reasonable trade, not a free one, and the honest framing is that the static
analysis tools are CLIs regardless, so the container existed either way.

**On the previous suggestion to use Python.** It was not wrong — Python is
the conventional pick here and nobody would question it. It is simply not
the better pick *for you*, given where your existing depth is. Both are
defensible; this plan takes the one that compounds what you already have.

**For the README**, lead with the engineering, not the AI:

> Codebase intelligence platform. Spring Boot 3 on Java 21 virtual threads,
> PostgreSQL with pgvector for hybrid semantic and lexical code retrieval,
> JobRunr for distributed indexing, Testcontainers-isolated sandbox for
> untrusted test execution, and Claude via agentic tool-use over a
> tree-sitter-derived repository map.

Anyone can call an LLM API. The retrieval architecture, the sandbox, and the
cost engineering are the parts that are hard, and they are the parts worth
putting first.

---

## Immediate next steps

1. `spring init` with web, security, oauth2-client, data-jpa, flyway, actuator
2. Docker Compose with `pgvector/pgvector:pg16` and `redis:7`
3. GitHub OAuth App registered, callback wired, login working end to end
4. One streamed Claude call rendering into a React page

That is Phase 0. Everything after it has somewhere to attach.
