-- Phase 4: generated tests.
--
-- A run fans out to one suite per target file, because framework detection and
-- the style exemplar are chosen per file - a controller and a React module do
-- not share a test shape.

CREATE TABLE test_runs (
    id            BIGSERIAL PRIMARY KEY,
    repository_id BIGINT      NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    user_id       BIGINT      REFERENCES users (id) ON DELETE SET NULL,
    status        TEXT        NOT NULL DEFAULT 'RUNNING',
    target_paths  JSONB       NOT NULL,
    error_message TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at   TIMESTAMPTZ
);
CREATE INDEX idx_test_runs_repo ON test_runs (repository_id, created_at DESC);

CREATE TABLE generated_tests (
    id              BIGSERIAL PRIMARY KEY,
    test_run_id     BIGINT   NOT NULL REFERENCES test_runs (id) ON DELETE CASCADE,
    repository_id   BIGINT   NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    target_path     TEXT     NOT NULL,
    framework       TEXT     NOT NULL,
    test_path       TEXT     NOT NULL,
    code            TEXT     NOT NULL,
    cases           JSONB,
    -- executed=false is a first-class outcome, not a failure. Execution needs a
    -- Docker daemon and prebuilt runner images; where those are absent the
    -- suite is still generated and the UI says plainly that it was not run.
    executed        BOOLEAN  NOT NULL DEFAULT false,
    passed          BOOLEAN  NOT NULL DEFAULT false,
    output          TEXT,
    repair_attempts SMALLINT NOT NULL DEFAULT 0
);
CREATE INDEX idx_generated_tests_run ON generated_tests (test_run_id);
