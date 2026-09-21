-- Phase 3: code quality analysis.
--
-- Two passes write into one findings table, distinguished by the `source`
-- column: a deterministic pass (ruff, semgrep, lizard, and the built-in
-- heuristics) and an LLM pass. Keeping them together means the UI filters one
-- list, and keeping `source` means a reviewer can always tell which produced a
-- given finding - the plan calls for the LLM findings to be visibly different
-- in kind, and that is only checkable if they are labelled.

CREATE TABLE analysis_runs (
    id            BIGSERIAL PRIMARY KEY,
    repository_id BIGINT      NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    status        TEXT        NOT NULL DEFAULT 'RUNNING',
    health_score  SMALLINT,
    -- [{"label": "Security", "value": 82}, ...] - a bare composite score is not
    -- actionable, so the sub-scores are persisted alongside it rather than
    -- recomputed for display.
    sub_scores    JSONB,
    files_scanned INTEGER,
    duration_ms   INTEGER,
    llm_pass_ran  BOOLEAN     NOT NULL DEFAULT false,
    tools_run     TEXT,
    error_message TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at   TIMESTAMPTZ
);
CREATE INDEX idx_analysis_runs_repo ON analysis_runs (repository_id, created_at DESC);

CREATE TABLE findings (
    id              BIGSERIAL PRIMARY KEY,
    analysis_run_id BIGINT  NOT NULL REFERENCES analysis_runs (id) ON DELETE CASCADE,
    repository_id   BIGINT  NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    path            TEXT    NOT NULL,
    line            INTEGER NOT NULL DEFAULT 1,
    severity        TEXT    NOT NULL,
    category        TEXT    NOT NULL,
    source          TEXT    NOT NULL,
    title           TEXT    NOT NULL,
    description     TEXT,
    suggestion      TEXT,
    -- Several tools report the same issue. The fingerprint is path + line +
    -- normalised title; the unique index makes deduplication the database's
    -- job rather than a set the service has to remember to build.
    fingerprint     TEXT    NOT NULL,
    CONSTRAINT uq_findings_fingerprint UNIQUE (analysis_run_id, fingerprint)
);
CREATE INDEX idx_findings_run ON findings (analysis_run_id);
CREATE INDEX idx_findings_repo ON findings (repository_id);
