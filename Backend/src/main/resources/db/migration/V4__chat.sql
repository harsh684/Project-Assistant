-- Phase 2: conversations, and the accounting that keeps them affordable.
--
-- Chat is the only part of the system that spends money per interaction, so the
-- usage ledger lands in the same migration as the feature that creates it.
-- Retrofitting cost tracking after a surprise bill is a bad week (plan.md).

CREATE TABLE conversations (
    id            BIGSERIAL PRIMARY KEY,
    repository_id BIGINT      NOT NULL REFERENCES repositories (id) ON DELETE CASCADE,
    user_id       BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    title         TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_conversations_repo ON conversations (repository_id, updated_at DESC);

CREATE TABLE chat_messages (
    id              BIGSERIAL PRIMARY KEY,
    conversation_id BIGINT      NOT NULL REFERENCES conversations (id) ON DELETE CASCADE,
    role            TEXT        NOT NULL,
    content         TEXT        NOT NULL,
    -- The tool trace and citations are stored as JSON rather than child tables.
    -- They are written once, read whole, and never queried by their contents;
    -- two more tables and two more joins would buy nothing.
    tool_trace      JSONB,
    citations       JSONB,
    cost_usd        NUMERIC(12, 6),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_chat_messages_conversation ON chat_messages (conversation_id, id);

-- ---------------------------------------------------------------------------
-- The usage ledger
--
-- One row per Anthropic API call, written whether the call succeeded or not.
-- users.token_budget_usd is checked against the SUM of this table before every
-- call, which is what stops a runaway tool loop from spending a month's budget
-- in one afternoon.
-- ---------------------------------------------------------------------------
CREATE TABLE llm_usage (
    id                 BIGSERIAL PRIMARY KEY,
    user_id            BIGINT         REFERENCES users (id) ON DELETE CASCADE,
    repository_id      BIGINT         REFERENCES repositories (id) ON DELETE SET NULL,
    feature            TEXT           NOT NULL,
    model              TEXT           NOT NULL,
    input_tokens       INTEGER        NOT NULL DEFAULT 0,
    output_tokens      INTEGER        NOT NULL DEFAULT 0,
    cache_read_tokens  INTEGER        NOT NULL DEFAULT 0,
    cache_write_tokens INTEGER        NOT NULL DEFAULT 0,
    cost_usd           NUMERIC(12, 6) NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ    NOT NULL DEFAULT now()
);
CREATE INDEX idx_llm_usage_user ON llm_usage (user_id, created_at DESC);
