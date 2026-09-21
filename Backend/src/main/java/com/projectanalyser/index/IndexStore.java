package com.projectanalyser.index;

import com.projectanalyser.ingestion.ScannedFile;
import com.projectanalyser.ingestion.parser.ParsedChunk;
import com.projectanalyser.ingestion.parser.ParsedFile;
import com.projectanalyser.ingestion.parser.ParsedSymbol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Bulk persistence for the code index.
 *
 * JdbcTemplate.batchUpdate rather than JPA: indexing a mid-sized repository
 * writes tens of thousands of chunk rows, and per-entity persistence context
 * management would dominate the runtime for no benefit - none of these rows are
 * ever mutated individually.
 */
@Repository
public class IndexStore {

    private static final Logger log = LoggerFactory.getLogger(IndexStore.class);
    private static final int BATCH_SIZE = 500;

    private final JdbcTemplate jdbcTemplate;
    private final JdbcClient jdbc;

    public IndexStore(JdbcTemplate jdbcTemplate, JdbcClient jdbc) {
        this.jdbcTemplate = jdbcTemplate;
        this.jdbc = jdbc;
    }

    /**
     * Clears any existing index for the repository.
     *
     * Called at the start of every ingestion, which is what makes the job safe to
     * retry: a second attempt starts from a known-empty state rather than
     * doubling every row.
     */
    @Transactional
    public void clear(long repositoryId) {
        // chunks, symbols and file_edges all cascade from source_files.
        int removed = jdbc.sql("DELETE FROM source_files WHERE repository_id = :repoId")
                .param("repoId", repositoryId)
                .update();
        if (removed > 0) {
            log.info("Cleared {} previously indexed files for repository {}", removed, repositoryId);
        }
    }

    /** @return path to generated id, for linking symbols and chunks afterwards */
    @Transactional
    public Map<String, Long> saveFiles(long repositoryId, List<ScannedFile> files) {
        jdbcTemplate.batchUpdate("""
                        INSERT INTO source_files
                            (repository_id, path, language, size_bytes, loc, blob_sha, is_test, content)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                files.stream().map(file -> new Object[]{
                        repositoryId, file.relativePath(), file.language(),
                        file.sizeBytes(), file.loc(), file.contentSha(), file.isTest(), file.content()
                }).toList());

        Map<String, Long> idsByPath = new HashMap<>();
        jdbc.sql("SELECT id, path FROM source_files WHERE repository_id = :repoId")
                .param("repoId", repositoryId)
                .query((rs, rowNum) -> idsByPath.put(rs.getString("path"), rs.getLong("id")))
                .list();
        return idsByPath;
    }

    @Transactional
    public void saveSymbols(long repositoryId, long sourceFileId, List<ParsedSymbol> symbols) {
        if (symbols.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate("""
                        INSERT INTO symbols
                            (repository_id, source_file_id, kind, name, signature, start_line, end_line)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                symbols.stream().map(symbol -> new Object[]{
                        repositoryId, sourceFileId, symbol.kind(), symbol.name(),
                        symbol.signature(), symbol.startLine(), symbol.endLine()
                }).toList());
    }

    /**
     * Inserts chunks without embeddings; vectors are filled in afterwards by
     * {@link #attachEmbeddings}. Splitting the two means a failure partway
     * through embedding leaves the text index usable rather than nothing at all.
     *
     * @return the generated chunk ids, in the order given
     */
    @Transactional
    public List<Long> saveChunks(long repositoryId, long sourceFileId, List<ParsedChunk> chunks) {
        List<Long> ids = new ArrayList<>(chunks.size());
        for (ParsedChunk chunk : chunks) {
            Long id = jdbc.sql("""
                            INSERT INTO chunks
                                (repository_id, source_file_id, content, start_line, end_line, token_count)
                            VALUES (:repoId, :fileId, :content, :start, :end, :tokens)
                            RETURNING id
                            """)
                    .param("repoId", repositoryId)
                    .param("fileId", sourceFileId)
                    .param("content", chunk.content())
                    .param("start", chunk.startLine())
                    .param("end", chunk.endLine())
                    .param("tokens", chunk.estimatedTokens())
                    .query(Long.class)
                    .single();
            ids.add(id);
        }
        return ids;
    }

    /**
     * Writes vectors in bulk.
     *
     * The value is bound as a string and cast with ::vector. pgvector accepts its
     * own text literal format, so this needs no driver extension and no extra
     * dependency.
     */
    @Transactional
    public void attachEmbeddings(List<Long> chunkIds, List<float[]> embeddings) {
        if (chunkIds.size() != embeddings.size()) {
            throw new IllegalArgumentException(
                    "Got " + embeddings.size() + " embeddings for " + chunkIds.size() + " chunks");
        }
        List<Object[]> args = new ArrayList<>(chunkIds.size());
        for (int i = 0; i < chunkIds.size(); i++) {
            args.add(new Object[]{toVectorLiteral(embeddings.get(i)), chunkIds.get(i)});
        }
        for (int from = 0; from < args.size(); from += BATCH_SIZE) {
            jdbcTemplate.batchUpdate("UPDATE chunks SET embedding = ?::vector WHERE id = ?",
                    args.subList(from, Math.min(from + BATCH_SIZE, args.size())));
        }
    }

    /**
     * Links each chunk to the tightest symbol that encloses it.
     *
     * Done as one set-based statement after both tables are populated, rather
     * than tracking symbol ids through the insert loop. DISTINCT ON with the
     * narrowest span wins, so a method inside a class links to the method.
     */
    @Transactional
    public int linkChunksToSymbols(long repositoryId) {
        return jdbc.sql("""
                        UPDATE chunks c
                        SET symbol_id = best.symbol_id
                        FROM (
                            SELECT DISTINCT ON (candidate.id)
                                   candidate.id AS chunk_id,
                                   s.id         AS symbol_id
                            FROM chunks candidate
                            JOIN symbols s
                              ON s.source_file_id = candidate.source_file_id
                             AND candidate.start_line >= s.start_line
                             AND candidate.end_line   <= s.end_line
                            WHERE candidate.repository_id = :repoId
                            ORDER BY candidate.id, (s.end_line - s.start_line) ASC
                        ) best
                        WHERE c.id = best.chunk_id
                        """)
                .param("repoId", repositoryId)
                .update();
    }

    /**
     * Resolves import specifiers to files by filename.
     *
     * Deliberately heuristic. Correct resolution needs per-language module
     * semantics - classpath rules for Java, tsconfig paths for TypeScript - and
     * this graph is used to widen retrieval and answer "what depends on this",
     * where a wrong edge costs one extra candidate and a resolver per language
     * costs a great deal more than that.
     *
     * The files are indexed by stem first rather than scanned per specifier:
     * the naive form is O(imports x files), which on a twenty-thousand-file
     * repository with a few imports each is billions of comparisons.
     */
    @Transactional
    public int saveImportEdges(long repositoryId, Map<String, Long> fileIdsByPath,
                               Map<String, List<String>> importsByPath) {

        Map<String, List<Long>> idsByStem = new HashMap<>();
        fileIdsByPath.forEach((path, id) ->
                idsByStem.computeIfAbsent(stemOf(path), key -> new ArrayList<>()).add(id));

        List<Object[]> edges = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : importsByPath.entrySet()) {
            Long fromId = fileIdsByPath.get(entry.getKey());
            if (fromId == null) {
                continue;
            }
            for (String specifier : entry.getValue()) {
                for (String needle : candidateNames(specifier)) {
                    for (Long toId : idsByStem.getOrDefault(needle, List.of())) {
                        if (!toId.equals(fromId)) {
                            edges.add(new Object[]{repositoryId, fromId, toId, "import"});
                        }
                    }
                }
            }
        }
        if (edges.isEmpty()) {
            return 0;
        }
        jdbcTemplate.batchUpdate("""
                INSERT INTO file_edges (repository_id, from_file_id, to_file_id, kind)
                VALUES (?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, edges);
        return edges.size();
    }

    /**
     * The filename(s) an import specifier might name.
     *
     * Two shapes arrive here and they need opposite treatment around a dot.
     * A path specifier - {@code ./owner/OwnerService.js} - has a file extension
     * to strip. A dotted module specifier - {@code org.example.owner.Owner},
     * {@code app.models.user} - has no extension, and its <em>last</em> segment
     * is the name; stripping after the last dot yields the package instead, and
     * a package never matches a filename, so every Java and Python import
     * resolves to nothing.
     *
     * Telling them apart is not reliably possible - {@code utils.helpers} could
     * be either - so both readings are returned and either may match. That fits
     * the tradeoff this graph already makes: an extra edge widens retrieval
     * slightly, a missing one loses the answer to "what depends on this".
     */
    static List<String> candidateNames(String specifier) {
        if (specifier == null || specifier.isBlank()) {
            return List.of();
        }
        String cleaned = specifier.trim().replace('\\', '/');
        int slash = cleaned.lastIndexOf('/');
        String segment = slash < 0 ? cleaned : cleaned.substring(slash + 1);

        int dot = segment.lastIndexOf('.');
        if (dot < 0) {
            return segment.isBlank() ? List.of() : List.of(segment);
        }

        List<String> candidates = new ArrayList<>(2);
        // "OwnerService.js" -> OwnerService; also covers "Owner" in "a.b.Owner"
        // being reached from the other reading below.
        String withoutLast = segment.substring(0, dot);
        String afterLast = segment.substring(dot + 1);

        // A wildcard or empty tail names a package, not a file.
        if (!afterLast.isBlank() && !afterLast.equals("*")) {
            candidates.add(afterLast);
        }
        if (!withoutLast.isBlank() && !withoutLast.contains(".")) {
            // Only when what remains is a single name. "org.example" is a
            // package and matching a file called example.java on it would be
            // noise, not a lead.
            candidates.add(withoutLast);
        }
        return candidates;
    }

    private static String stemOf(String path) {
        int slash = path.lastIndexOf('/');
        String fileName = slash < 0 ? path : path.substring(slash + 1);
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? fileName : fileName.substring(0, dot);
    }

    private static String toVectorLiteral(float[] values) {
        StringBuilder builder = new StringBuilder(values.length * 8 + 2);
        builder.append('[');
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(values[i]);
        }
        return builder.append(']').toString();
    }
}
