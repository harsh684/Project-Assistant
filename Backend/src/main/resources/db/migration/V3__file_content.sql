-- Phase 2: file contents as a first-class column.
--
-- The ingestion job deletes its checkout when it finishes, so after indexing
-- there is no working tree left on disk. Phase 2 needs whole-file text for
-- three things the chunk table cannot serve: read_file with exact line
-- numbers, regex/identifier search over code a chunker may have split or
-- skipped, and the file viewer endpoint.
--
-- Postgres rather than a retained checkout: it keeps the app stateless, so any
-- node can answer for any repository, nothing is lost on restart, and deletion
-- of a repository stays a single cascading DELETE. Architecture.md S7 describes
-- lexical retrieval as ripgrep over the working tree; the tree is gone, so the
-- lexical retriever runs over this column and chunks.content_tsv instead. The
-- three-retriever RRF design is unchanged - only the lexical engine differs.
--
-- No trigram index here on purpose. Every search is scoped to one repository,
-- and idx_source_files_repo already narrows that to a few hundred rows; a GIN
-- trigram index over full file text is large and slow to build for a scan that
-- is already cheap. Add it when a measurement asks for it, not before.

ALTER TABLE source_files ADD COLUMN content TEXT NOT NULL DEFAULT '';
ALTER TABLE source_files ALTER COLUMN content DROP DEFAULT;
