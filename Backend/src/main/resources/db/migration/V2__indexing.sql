-- Phase 1: background jobs and the code index.

-- ---------------------------------------------------------------------------
-- Jobs
--
-- A Postgres-backed queue rather than a scheduler library. Claiming uses
-- FOR UPDATE SKIP LOCKED, which lets several workers pull disjoint rows without
-- blocking each other, and keeps job state in the same transactional store as
-- the data the job produces - so a crash can never leave a job marked done with
-- nothing written.
-- ---------------------------------------------------------------------------
CREATE TABLE jobs (
    id            BIGSERIAL PRIMARY KEY,
    type          TEXT        NOT NULL,
    repository_id BIGINT      REFERENCES repositories (id) ON DELETE CASCADE,
    status        TEXT        NOT NULL DEFAULT 'QUEUED',
    phase         TEXT,
    progress_pct  SMALLINT    NOT NULL DEFAULT 0,
    attempts      SMALLINT    NOT NULL DEFAULT 0,
    max_attempts  SMALLINT    NOT NULL DEFAULT 3,
    error_message TEXT,
    worker_id     TEXT,
    run_after     TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at    TIMESTAMPTZ,
    finished_at   TIMESTAMPTZ,
    CONSTRAINT jobs_progress_range CHECK (progress_pct BETWEEN 0 AND 100)
);

-- The claim query's covering index: only ever scans queued, due rows.
CREATE INDEX idx_jobs_claimable ON jobs (run_after, created_at) WHERE status = 'QUEUED';
CREATE INDEX idx_jobs_repository ON jobs (repository_id);

-- One active ingestion per repository. Enforced by the database rather than by
-- a service-layer check, which would race under concurrent requests.
CREATE UNIQUE INDEX uq_jobs_active_per_repo
    ON jobs (repository_id, type)
    WHERE status IN ('QUEUED', 'RUNNING');

-- ---------------------------------------------------------------------------
-- Repository metadata gathered at resolve time
-- ---------------------------------------------------------------------------
ALTER TABLE repositories
    ADD COLUMN description     TEXT,
    ADD COLUMN clone_url       TEXT,
    ADD COLUMN size_kb         INTEGER,
    ADD COLUMN skipped_summary TEXT,
    ADD COLUMN error_message   TEXT;

-- ---------------------------------------------------------------------------
-- The code index
-- ---------------------------------------------------------------------------
CREATE TABLE source_files (
    id            BIGSERIAL PRIMARY KEY,
    repository_id BIGINT  NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    path          TEXT    NOT NULL,
    language      TEXT,
    size_bytes    INTEGER NOT NULL,
    loc           INTEGER NOT NULL,
    blob_sha      TEXT    NOT NULL,
    is_test       BOOLEAN NOT NULL DEFAULT false,
    CONSTRAINT uq_source_files_path UNIQUE (repository_id, path)
);
CREATE INDEX idx_source_files_repo ON source_files (repository_id);

CREATE TABLE symbols (
    id             BIGSERIAL PRIMARY KEY,
    repository_id  BIGINT NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    source_file_id BIGINT NOT NULL REFERENCES source_files (id) ON DELETE CASCADE,
    kind           TEXT   NOT NULL,
    name           TEXT   NOT NULL,
    signature      TEXT,
    start_line     INTEGER NOT NULL,
    end_line       INTEGER NOT NULL
);
CREATE INDEX idx_symbols_lookup ON symbols (repository_id, name);
CREATE INDEX idx_symbols_file ON symbols (source_file_id);

CREATE TABLE file_edges (
    repository_id BIGINT NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    from_file_id  BIGINT NOT NULL REFERENCES source_files (id) ON DELETE CASCADE,
    to_file_id    BIGINT NOT NULL REFERENCES source_files (id) ON DELETE CASCADE,
    kind          TEXT   NOT NULL,
    PRIMARY KEY (from_file_id, to_file_id, kind)
);
CREATE INDEX idx_file_edges_to ON file_edges (to_file_id);

CREATE TABLE chunks (
    id             BIGSERIAL PRIMARY KEY,
    repository_id  BIGINT  NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    source_file_id BIGINT  NOT NULL REFERENCES source_files (id) ON DELETE CASCADE,
    symbol_id      BIGINT  REFERENCES symbols (id) ON DELETE SET NULL,
    content        TEXT    NOT NULL,
    start_line     INTEGER NOT NULL,
    end_line       INTEGER NOT NULL,
    token_count    INTEGER NOT NULL,
    embedding      vector(1024),
    content_tsv    tsvector GENERATED ALWAYS AS (to_tsvector('english', content)) STORED
);

-- HNSW rather than IVFFlat: no training step, and recall stays stable as rows
-- are added incrementally, which is what re-indexing on push does.
CREATE INDEX idx_chunks_embedding ON chunks USING hnsw (embedding vector_cosine_ops)
    WITH (m = 16, ef_construction = 64);
CREATE INDEX idx_chunks_tsv ON chunks USING gin (content_tsv);
CREATE INDEX idx_chunks_repo ON chunks (repository_id);
CREATE INDEX idx_chunks_file ON chunks (source_file_id);
