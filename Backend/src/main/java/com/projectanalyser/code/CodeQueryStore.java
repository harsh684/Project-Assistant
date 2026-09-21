package com.projectanalyser.code;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * Every read of the code index.
 *
 * Counterpart to {@link com.projectanalyser.index.IndexStore}, which only
 * writes. Splitting them keeps the ingestion path - batched, bulk, write-only -
 * away from the query path, which is latency-sensitive and called once per tool
 * invocation inside a live conversation.
 *
 * <strong>Every method takes a repository id and every statement filters on it.</strong>
 * That is the containment boundary described in {@link RepoPath}: a tool cannot
 * read across repositories even when handed a path belonging to another one,
 * because there is no query here that does not scope by owner.
 */
@Repository
public class CodeQueryStore {

    private final JdbcClient jdbc;

    public CodeQueryStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /* ---------------------------------------------------------------- files */

    @Transactional(readOnly = true)
    public List<SourceFileSummary> listFiles(long repositoryId) {
        return jdbc.sql("""
                        SELECT id, path, language, loc, size_bytes, is_test
                          FROM source_files
                         WHERE repository_id = :repoId
                         ORDER BY path
                        """)
                .param("repoId", repositoryId)
                .query(CodeQueryStore::mapSummary)
                .list();
    }

    @Transactional(readOnly = true)
    public Optional<SourceFileContent> readFile(long repositoryId, RepoPath path) {
        return jdbc.sql("""
                        SELECT id, path, language, loc, is_test, content
                          FROM source_files
                         WHERE repository_id = :repoId AND path = :path
                        """)
                .param("repoId", repositoryId)
                .param("path", path.value())
                .query(CodeQueryStore::mapContent)
                .optional();
    }

    /**
     * Case-insensitive exact-or-suffix match on a path.
     *
     * The model names files the way the source it just read named them - a bare
     * {@code OwnerController.java} rather than the full path - so a tool that
     * only accepted exact paths would fail constantly on correct intent. This
     * resolves the short form when it is unambiguous and reports the candidates
     * when it is not.
     */
    @Transactional(readOnly = true)
    public List<String> resolvePath(long repositoryId, String fragment, int limit) {
        return jdbc.sql("""
                        SELECT path FROM source_files
                         WHERE repository_id = :repoId
                           AND (lower(path) = lower(:fragment) OR lower(path) LIKE lower(:suffix))
                         ORDER BY length(path), path
                         LIMIT :max
                        """)
                .param("repoId", repositoryId)
                .param("fragment", fragment)
                .param("suffix", "%/" + fragment)
                .param("max", limit)
                .query(String.class)
                .list();
    }

    /* -------------------------------------------------------------- symbols */

    @Transactional(readOnly = true)
    public List<SymbolRecord> findSymbols(long repositoryId, String name, String kind, int limit) {
        return jdbc.sql("""
                        SELECT s.id, f.path, s.kind, s.name, s.signature, s.start_line, s.end_line
                          FROM symbols s
                          JOIN source_files f ON f.id = s.source_file_id
                         WHERE s.repository_id = :repoId
                           AND (lower(s.name) = lower(:name) OR s.name ILIKE :like)
                           AND (:kind IS NULL OR lower(s.kind) = lower(:kind))
                         ORDER BY (lower(s.name) = lower(:name)) DESC, length(s.name), f.path
                         LIMIT :max
                        """)
                .param("repoId", repositoryId)
                .param("name", name)
                .param("like", "%" + name + "%")
                .param("kind", kind)
                .param("max", limit)
                .query(CodeQueryStore::mapSymbol)
                .list();
    }

    @Transactional(readOnly = true)
    public List<SymbolRecord> outline(long repositoryId, RepoPath path) {
        return jdbc.sql("""
                        SELECT s.id, f.path, s.kind, s.name, s.signature, s.start_line, s.end_line
                          FROM symbols s
                          JOIN source_files f ON f.id = s.source_file_id
                         WHERE s.repository_id = :repoId AND f.path = :path
                         ORDER BY s.start_line
                        """)
                .param("repoId", repositoryId)
                .param("path", path.value())
                .query(CodeQueryStore::mapSymbol)
                .list();
    }

    /* --------------------------------------------------------- dependencies */

    /** Files this one imports. */
    @Transactional(readOnly = true)
    public List<String> imports(long repositoryId, RepoPath path) {
        return jdbc.sql("""
                        SELECT DISTINCT target.path
                          FROM file_edges e
                          JOIN source_files origin ON origin.id = e.from_file_id
                          JOIN source_files target ON target.id = e.to_file_id
                         WHERE e.repository_id = :repoId AND origin.path = :path
                         ORDER BY target.path
                        """)
                .param("repoId", repositoryId)
                .param("path", path.value())
                .query(String.class)
                .list();
    }

    /** Files that import this one. */
    @Transactional(readOnly = true)
    public List<String> importers(long repositoryId, RepoPath path) {
        return jdbc.sql("""
                        SELECT DISTINCT origin.path
                          FROM file_edges e
                          JOIN source_files origin ON origin.id = e.from_file_id
                          JOIN source_files target ON target.id = e.to_file_id
                         WHERE e.repository_id = :repoId AND target.path = :path
                         ORDER BY origin.path
                        """)
                .param("repoId", repositoryId)
                .param("path", path.value())
                .query(String.class)
                .list();
    }

    /* ------------------------------------------------------------ retrieval */

    /**
     * Dense retrieval over the HNSW index.
     *
     * {@code <=>} is pgvector's cosine distance, so lower is nearer; the score is
     * flipped to a similarity here so that every retriever in the fusion agrees
     * that higher means better.
     *
     * Rows with a NULL embedding are excluded explicitly. They exist whenever an
     * ingestion failed partway through embedding, and without this filter pgvector
     * orders them as maximally distant rather than omitting them - which silently
     * pads the candidate list with the worst possible matches.
     */
    @Transactional(readOnly = true)
    public List<ChunkHit> searchDense(long repositoryId, float[] query, int limit) {
        return jdbc.sql("""
                        SELECT c.id, c.source_file_id, f.path, f.language,
                               c.start_line, c.end_line, c.content, s.name AS symbol_name,
                               1 - (c.embedding <=> CAST(:query AS vector)) AS score
                          FROM chunks c
                          JOIN source_files f ON f.id = c.source_file_id
                          LEFT JOIN symbols s ON s.id = c.symbol_id
                         WHERE c.repository_id = :repoId AND c.embedding IS NOT NULL
                         ORDER BY c.embedding <=> CAST(:query AS vector)
                         LIMIT :max
                        """)
                .param("repoId", repositoryId)
                .param("query", toVectorLiteral(query))
                .param("max", limit)
                .query(CodeQueryStore::mapChunk)
                .list();
    }

    /**
     * Full-text retrieval over the generated {@code content_tsv} column.
     *
     * <p>websearch_to_tsquery rather than plainto_tsquery: it never raises on
     * user input, and it understands quoted phrases, which matters for questions
     * that name an exact error string.
     *
     * <p><strong>Its conjunctions are then relaxed to disjunctions.</strong>
     * websearch_to_tsquery ANDs every term, so "how does the owner search work
     * end to end" becomes {@code 'owner' & 'search' & 'work' & 'end'} and
     * requires all four in one chunk - which essentially never happens, and
     * silently reduces a three-retriever design to a one-retriever design for
     * every question phrased as a sentence. With OR, {@code ts_rank} still ranks
     * a chunk matching four terms above one matching two, which is the behaviour
     * wanted: more overlap is better, not mandatory.
     *
     * <p>The rewrite goes through the parsed tsquery's text rather than being
     * assembled in Java, so quoting, stemming, stop words and escaping stay
     * Postgres's job. Phrase operators ({@code <->}) contain no ampersand and
     * survive untouched, so a quoted phrase is still matched as a phrase.
     */
    @Transactional(readOnly = true)
    public List<ChunkHit> searchFullText(long repositoryId, String query, int limit) {
        return jdbc.sql("""
                        WITH q AS (
                            SELECT CAST(
                                NULLIF(replace(
                                    CAST(websearch_to_tsquery('english', :query) AS text),
                                    '&', '|'), '') AS tsquery) AS query
                        )
                        SELECT c.id, c.source_file_id, f.path, f.language,
                               c.start_line, c.end_line, c.content, s.name AS symbol_name,
                               ts_rank(c.content_tsv, q.query) AS score
                          FROM chunks c
                          JOIN source_files f ON f.id = c.source_file_id
                          LEFT JOIN symbols s ON s.id = c.symbol_id
                          CROSS JOIN q
                         WHERE c.repository_id = :repoId
                           AND q.query IS NOT NULL
                           AND c.content_tsv @@ q.query
                         ORDER BY score DESC, c.id
                         LIMIT :max
                        """)
                .param("repoId", repositoryId)
                .param("query", query)
                .param("max", limit)
                .query(CodeQueryStore::mapChunk)
                .list();
    }

    /**
     * Symbolic retrieval: the chunks that make up the named declarations.
     *
     * This is the retriever that answers "where is X defined", which neither
     * embeddings nor full text reliably get right - an identifier appears at
     * dozens of call sites and in exactly one declaration, and similarity has no
     * way to prefer the declaration.
     */
    @Transactional(readOnly = true)
    public List<ChunkHit> searchBySymbolNames(long repositoryId, List<String> names, int limit) {
        if (names.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT c.id, c.source_file_id, f.path, f.language,
                               c.start_line, c.end_line, c.content, s.name AS symbol_name,
                               1.0 AS score
                          FROM symbols s
                          JOIN source_files f ON f.id = s.source_file_id
                          JOIN chunks c ON c.source_file_id = s.source_file_id
                                       AND c.start_line >= s.start_line
                                       AND c.start_line <= s.end_line
                         WHERE s.repository_id = :repoId
                           AND lower(s.name) IN (:names)
                         ORDER BY (s.end_line - s.start_line), c.start_line
                         LIMIT :max
                        """)
                .param("repoId", repositoryId)
                .param("names", names.stream().map(String::toLowerCase).distinct().toList())
                .param("max", limit)
                .query(CodeQueryStore::mapChunk)
                .list();
    }

    /**
     * Neighbour expansion: the chunks immediately either side of a selected one.
     *
     * Architecture.md S7 - a function body retrieved without what surrounds it is
     * frequently unanswerable, because the thing that explains it is the line
     * above.
     */
    @Transactional(readOnly = true)
    public List<ChunkHit> neighbours(long repositoryId, long sourceFileId, int startLine, int endLine) {
        return jdbc.sql("""
                        SELECT c.id, c.source_file_id, f.path, f.language,
                               c.start_line, c.end_line, c.content, s.name AS symbol_name,
                               0.0 AS score
                          FROM chunks c
                          JOIN source_files f ON f.id = c.source_file_id
                          LEFT JOIN symbols s ON s.id = c.symbol_id
                         WHERE c.repository_id = :repoId
                           AND c.source_file_id = :fileId
                           AND c.end_line   >= :from
                           AND c.start_line <= :to
                         ORDER BY c.start_line
                        """)
                .param("repoId", repositoryId)
                .param("fileId", sourceFileId)
                .param("from", startLine - 1)
                .param("to", endLine + 1)
                .query(CodeQueryStore::mapChunk)
                .list();
    }

    /* -------------------------------------------------------- lexical search */

    /**
     * Narrows a regex search to the files that contain a literal the pattern requires.
     *
     * Architecture.md S7 specifies ripgrep over the working tree. There is no
     * working tree after ingestion (V3__file_content.sql), so the scan runs in
     * Java over this column instead - but pulling every file's text to scan it
     * would move megabytes per tool call. When the pattern contains a literal
     * run, that run must appear in any match, so a LIKE narrows the candidate set
     * in the database first. Patterns with no literal fall back to a capped scan.
     *
     * @param literal a substring every match must contain, or null for no narrowing
     */
    @Transactional(readOnly = true)
    public List<SourceFileContent> filesContaining(long repositoryId, String literal, int limit) {
        return jdbc.sql("""
                        SELECT id, path, language, loc, is_test, content
                          FROM source_files
                         WHERE repository_id = :repoId
                           AND (CAST(:literal AS text) IS NULL OR content ILIKE :like ESCAPE '\\')
                         ORDER BY path
                         LIMIT :max
                        """)
                .param("repoId", repositoryId)
                .param("literal", literal)
                .param("like", literal == null ? null : "%" + escapeLike(literal) + "%")
                .param("max", limit)
                .query(CodeQueryStore::mapContent)
                .list();
    }

    /**
     * Every indexed file with its text, for a whole-repository pass.
     *
     * Bounded by {@code limit} because the caller ships this over HTTP to the
     * analysis sidecar: the payload is the repository's entire source, and the
     * ceiling is what stops a large repository turning one request into hundreds
     * of megabytes.
     *
     * Ordered by path so a truncated scan covers a coherent prefix of the tree
     * rather than an arbitrary slice, and so two runs over an unchanged index
     * scan the same files.
     */
    @Transactional(readOnly = true)
    public List<SourceFileContent> allFileContents(long repositoryId, int limit) {
        return jdbc.sql("""
                        SELECT id, path, language, loc, is_test, content
                          FROM source_files
                         WHERE repository_id = :repoId
                         ORDER BY path
                         LIMIT :max
                        """)
                .param("repoId", repositoryId)
                .param("max", limit)
                .query(CodeQueryStore::mapContent)
                .list();
    }

    /* ---------------------------------------------------------------- stats */

    @Transactional(readOnly = true)
    public long countChunks(long repositoryId) {
        return jdbc.sql("SELECT COUNT(*) FROM chunks WHERE repository_id = :repoId")
                .param("repoId", repositoryId)
                .query(Long.class)
                .single();
    }

    @Transactional(readOnly = true)
    public long countEmbeddedChunks(long repositoryId) {
        return jdbc.sql("SELECT COUNT(*) FROM chunks WHERE repository_id = :repoId AND embedding IS NOT NULL")
                .param("repoId", repositoryId)
                .query(Long.class)
                .single();
    }

    /* -------------------------------------------------------------- mapping */

    private static SourceFileSummary mapSummary(ResultSet rs, int rowNum) throws SQLException {
        return new SourceFileSummary(
                rs.getLong("id"),
                rs.getString("path"),
                rs.getString("language"),
                rs.getInt("loc"),
                rs.getInt("size_bytes"),
                rs.getBoolean("is_test"));
    }

    private static SourceFileContent mapContent(ResultSet rs, int rowNum) throws SQLException {
        return new SourceFileContent(
                rs.getLong("id"),
                rs.getString("path"),
                rs.getString("language"),
                rs.getInt("loc"),
                rs.getBoolean("is_test"),
                rs.getString("content"));
    }

    private static SymbolRecord mapSymbol(ResultSet rs, int rowNum) throws SQLException {
        return new SymbolRecord(
                rs.getLong("id"),
                rs.getString("path"),
                rs.getString("kind"),
                rs.getString("name"),
                rs.getString("signature"),
                rs.getInt("start_line"),
                rs.getInt("end_line"));
    }

    private static ChunkHit mapChunk(ResultSet rs, int rowNum) throws SQLException {
        return new ChunkHit(
                rs.getLong("id"),
                rs.getLong("source_file_id"),
                rs.getString("path"),
                rs.getString("language"),
                rs.getInt("start_line"),
                rs.getInt("end_line"),
                rs.getString("content"),
                rs.getString("symbol_name"),
                rs.getDouble("score"));
    }

    /** LIKE treats % and _ as wildcards; a literal lifted out of a regex must not. */
    private static String escapeLike(String literal) {
        return literal.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String toVectorLiteral(float[] values) {
        StringBuilder builder = new StringBuilder(values.length * 8 + 2).append('[');
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(values[i]);
        }
        return builder.append(']').toString();
    }
}
