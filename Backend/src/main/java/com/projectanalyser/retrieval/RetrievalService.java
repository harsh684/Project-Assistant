package com.projectanalyser.retrieval;

import com.projectanalyser.code.ChunkHit;
import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.index.EmbeddingClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Hybrid retrieval: dense, lexical and symbolic, fused with RRF, reranked, then
 * neighbour-expanded.
 *
 * Three retrievers because each one fails at something the others handle
 * (Architecture.md S7). Embeddings answer paraphrased and conceptual questions
 * and are hopeless at exact identifiers. Full text finds the exact identifier
 * and cannot connect "how do users sign in" to a file that never says "sign in".
 * The symbols table answers "where is this declared", which neither of the other
 * two reliably gets right because a declaration looks statistically like every
 * call site of it.
 *
 * Running all three and fusing costs one extra database query each and removes
 * the single largest source of confidently wrong answers.
 */
@Service
public class RetrievalService {

    private static final Logger log = LoggerFactory.getLogger(RetrievalService.class);

    /** Above this, a question is treated as naming things rather than describing them. */
    private static final int MAX_IDENTIFIERS = 8;

    private final CodeQueryStore code;
    private final EmbeddingClient embeddings;
    private final Reranker reranker;
    private final RetrievalProperties properties;

    public RetrievalService(CodeQueryStore code,
                            EmbeddingClient embeddings,
                            Reranker reranker,
                            RetrievalProperties properties) {
        this.code = code;
        this.embeddings = embeddings;
        this.reranker = reranker;
        this.properties = properties;
    }

    public RetrievalResult retrieve(long repositoryId, String question) {
        return retrieve(repositoryId, question, properties.topK());
    }

    public RetrievalResult retrieve(long repositoryId, String question, int topK) {
        if (question == null || question.isBlank()) {
            return RetrievalResult.empty();
        }
        long startedNanos = System.nanoTime();
        int perRetriever = properties.perRetriever();

        // --- dense ----------------------------------------------------------
        List<ChunkHit> dense = List.of();
        String degradedReason = null;
        try {
            float[] queryVector = embeddings.embedQuery(question);
            dense = code.searchDense(repositoryId, queryVector, perRetriever);
            if (dense.isEmpty() && code.countEmbeddedChunks(repositoryId) == 0) {
                degradedReason = "This repository has no embeddings, so semantic search is unavailable. "
                        + "Re-index it to restore conceptual retrieval.";
            }
        } catch (RuntimeException ex) {
            // An embeddings outage must not fail the question: lexical and
            // symbolic retrieval still answer a large share of them, and a
            // thinner answer beats no answer.
            degradedReason = "Semantic search was unavailable for this question; "
                    + "results come from text and symbol search only.";
            log.warn("Dense retrieval unavailable for repository {}", repositoryId, ex);
        }

        // --- lexical --------------------------------------------------------
        List<ChunkHit> lexical = code.searchFullText(repositoryId, question, perRetriever);

        // --- symbolic -------------------------------------------------------
        List<String> identifiers = QueryTerms.identifiers(question, MAX_IDENTIFIERS);
        List<ChunkHit> symbolic = identifiers.isEmpty()
                ? List.of()
                : code.searchBySymbolNames(repositoryId, identifiers, perRetriever);

        // --- fuse, rerank ---------------------------------------------------
        List<ChunkHit> fused = ReciprocalRankFusion.fuse(
                properties.rrfK(), List.of(dense, lexical, symbolic));
        if (fused.isEmpty()) {
            return new RetrievalResult(List.of(), dense.size(), lexical.size(), symbolic.size(),
                    0, 0, degradedReason != null, degradedReason);
        }

        List<ChunkHit> pool = fused.stream().limit(properties.fusionPool()).toList();
        List<ChunkHit> ranked = reranker.rerank(question, pool, topK);

        // --- neighbour expansion, then the token ceiling ---------------------
        List<ChunkHit> expanded = properties.expandNeighbours()
                ? expand(repositoryId, ranked)
                : ranked;
        List<ChunkHit> kept = withinTokenBudget(expanded);

        log.debug("Retrieval for repository {}: dense={} lexical={} symbolic={} fused={} kept={} in {} ms",
                repositoryId, dense.size(), lexical.size(), symbolic.size(), fused.size(), kept.size(),
                (System.nanoTime() - startedNanos) / 1_000_000);

        return new RetrievalResult(kept, dense.size(), lexical.size(), symbolic.size(),
                fused.size(), estimateTokens(kept), degradedReason != null, degradedReason);
    }

    /**
     * Pulls the chunks adjacent to each selected one.
     *
     * Insertion order is preserved and neighbours are appended rather than
     * interleaved, so the ranking the reranker produced still determines what
     * survives the token ceiling - expansion adds context to good hits, it does
     * not get to promote a neighbour above the hit that found it.
     */
    private List<ChunkHit> expand(long repositoryId, List<ChunkHit> selected) {
        Map<Long, ChunkHit> byId = new LinkedHashMap<>();
        selected.forEach(hit -> byId.put(hit.chunkId(), hit));

        List<ChunkHit> additions = new ArrayList<>();
        for (ChunkHit hit : selected) {
            for (ChunkHit neighbour : code.neighbours(
                    repositoryId, hit.sourceFileId(), hit.startLine(), hit.endLine())) {
                if (!byId.containsKey(neighbour.chunkId())) {
                    byId.put(neighbour.chunkId(), neighbour);
                    additions.add(neighbour);
                }
            }
        }
        if (!additions.isEmpty()) {
            log.debug("Neighbour expansion added {} chunks to {} selected", additions.size(), selected.size());
        }
        List<ChunkHit> result = new ArrayList<>(selected);
        result.addAll(additions);
        return result;
    }

    /**
     * Truncates the context at the configured token ceiling.
     *
     * Dropping whole chunks rather than cutting one in half: half a function is
     * worse than no function, because the model cannot tell that it is looking at
     * a fragment and will reason about the missing half as though it were absent
     * from the code.
     */
    private List<ChunkHit> withinTokenBudget(List<ChunkHit> hits) {
        List<ChunkHit> kept = new ArrayList<>(hits.size());
        int used = 0;
        for (ChunkHit hit : hits) {
            int tokens = tokensOf(hit);
            if (!kept.isEmpty() && used + tokens > properties.maxContextTokens()) {
                continue;
            }
            kept.add(hit);
            used += tokens;
        }
        if (kept.size() < hits.size()) {
            log.debug("Context ceiling dropped {} of {} chunks", hits.size() - kept.size(), hits.size());
        }
        return kept;
    }

    private static int estimateTokens(List<ChunkHit> hits) {
        return hits.stream().mapToInt(RetrievalService::tokensOf).sum();
    }

    /** Four characters per token, the same estimate the chunker uses. */
    private static int tokensOf(ChunkHit hit) {
        return Math.max(1, hit.content().length() / 4);
    }
}
