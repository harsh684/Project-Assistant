package com.projectanalyser.retrieval;

import com.projectanalyser.code.ChunkHit;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Fuses several ranked lists into one.
 *
 * <pre>score(d) = SUM over retrievers of 1 / (k + rank(d))</pre>
 *
 * The point of doing this on rank rather than on score is that the three
 * retrievers produce numbers that are not comparable: cosine similarity sits
 * around 0.6-0.9 for everything, {@code ts_rank} is a small positive number
 * whose scale depends on document length, and the symbolic retriever has no
 * meaningful score at all. Normalising those onto a common scale means inventing
 * weights, and weights invite endless tuning against intuition. Rank is already
 * common currency, and k = 60 is the constant from the original paper, which
 * works well enough out of the box that there is nothing to tune.
 *
 * A document found by two retrievers at rank 5 beats one found by a single
 * retriever at rank 1 - which is the behaviour wanted here, because agreement
 * between a semantic and a lexical match is a strong signal and a lone top hit
 * from one retriever frequently is not.
 */
public final class ReciprocalRankFusion {

    private ReciprocalRankFusion() {
    }

    /**
     * @param rankedLists one list per retriever, each already in its own best-first order
     * @param k           the RRF constant; larger flattens the contribution of top ranks
     */
    @SafeVarargs
    public static List<ChunkHit> fuse(int k, List<ChunkHit>... rankedLists) {
        return fuse(k, List.of(rankedLists));
    }

    public static List<ChunkHit> fuse(int k, List<List<ChunkHit>> rankedLists) {
        Map<Long, Double> scores = new LinkedHashMap<>();
        Map<Long, ChunkHit> byId = new LinkedHashMap<>();

        for (List<ChunkHit> list : rankedLists) {
            int rank = 1;
            for (ChunkHit hit : list) {
                scores.merge(hit.chunkId(), 1.0 / (k + rank), Double::sum);
                // First writer wins, so the richest row - the one that carries a
                // resolved symbol name - is kept when two retrievers return the
                // same chunk shaped differently.
                byId.putIfAbsent(hit.chunkId(), hit);
                rank++;
            }
        }

        return scores.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed()
                        // Ties are broken by chunk id so that the same question over
                        // the same index always produces the same context - otherwise
                        // an evaluation run measures HashMap iteration order.
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(entry -> byId.get(entry.getKey()).withScore(entry.getValue()))
                .toList();
    }

    /** Exposed for the evaluation harness, which reports where each hit came from. */
    public static Comparator<ChunkHit> byScoreDescending() {
        return Comparator.comparingDouble(ChunkHit::score).reversed()
                .thenComparingLong(ChunkHit::chunkId);
    }
}
