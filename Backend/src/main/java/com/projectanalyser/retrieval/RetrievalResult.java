package com.projectanalyser.retrieval;

import com.projectanalyser.code.ChunkHit;

import java.util.List;

/**
 * What retrieval returned, and how it got there.
 *
 * The per-retriever counts are part of the result rather than a log line because
 * they are how a bad answer gets diagnosed: "dense returned nothing" and "dense
 * returned the wrong thing" look identical from the outside and have completely
 * different fixes.
 *
 * @param degraded true when a retriever was unavailable - no embeddings for this
 *                 repository, or the embedding API refused - so the context is
 *                 thinner than it should be and the caller can say so
 */
public record RetrievalResult(
        List<ChunkHit> chunks,
        int denseCount,
        int lexicalCount,
        int symbolicCount,
        int fusedCount,
        int estimatedTokens,
        boolean degraded,
        String degradedReason
) {
    public static RetrievalResult empty() {
        return new RetrievalResult(List.of(), 0, 0, 0, 0, 0, false, null);
    }

    public boolean isEmpty() {
        return chunks.isEmpty();
    }
}
