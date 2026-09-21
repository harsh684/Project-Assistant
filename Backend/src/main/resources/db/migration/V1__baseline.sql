-- Phase 0 baseline.
--
-- pgvector is enabled here rather than in Phase 1 so that the extension is
-- present from the first migration; adding it later means every existing
-- environment needs a superuser step at an awkward moment.

CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE users (
    id                BIGSERIAL PRIMARY KEY,
    github_id         BIGINT       NOT NULL UNIQUE,
    login             TEXT         NOT NULL,
    name              TEXT,
    avatar_url        TEXT,
    access_token_enc  BYTEA,
    token_budget_usd  NUMERIC(10, 4) NOT NULL DEFAULT 5.00,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE repositories (
    id               BIGSERIAL PRIMARY KEY,
    owner_id         BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    full_name        TEXT         NOT NULL,
    default_branch   TEXT,
    is_private       BOOLEAN      NOT NULL DEFAULT false,
    indexed_sha      TEXT,
    status           TEXT         NOT NULL DEFAULT 'PENDING',
    file_count       INTEGER,
    total_loc        INTEGER,
    repo_map         TEXT,
    repo_map_tokens  INTEGER,
    last_indexed_at  TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_repositories_owner_name UNIQUE (owner_id, full_name)
);

CREATE INDEX idx_repositories_owner ON repositories (owner_id);
CREATE INDEX idx_repositories_status ON repositories (status);
