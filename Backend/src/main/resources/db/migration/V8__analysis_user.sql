-- Phase 5: attribute analysis spend to the user who asked for it.
--
-- V5 modelled an analysis run without an owner, which looked harmless: an
-- analysis is about a repository, not a person. But the LLM pass spends money,
-- and the budget guard works by summing llm_usage for a user id - so rows
-- written with a null user were invisible to it. Analysis could run without
-- limit while chat, which was attributed correctly, was the only feature the
-- ceiling actually applied to.
--
-- Nullable rather than NOT NULL: existing rows have no owner to backfill with,
-- and inventing one would misattribute real spend to a real person.
--
-- ON DELETE SET NULL, matching test_runs: deleting a user should not erase the
-- record that the money was spent.

ALTER TABLE analysis_runs
    ADD COLUMN user_id BIGINT REFERENCES users (id) ON DELETE SET NULL;

CREATE INDEX idx_analysis_runs_user ON analysis_runs (user_id);
