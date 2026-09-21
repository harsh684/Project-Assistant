package com.projectanalyser.retrieval;

import com.projectanalyser.code.ChunkHit;

import java.util.List;

/**
 * Reorders fused candidates by how well each one answers the question.
 *
 * A cross-encoder sees the query and the passage together, which a bi-encoder
 * embedding cannot - so it can tell "this chunk mentions authentication" from
 * "this chunk implements the thing being asked about". That is the last real
 * quality lever in retrieval, and also a second metered API call per question,
 * which is why it is an interface with a free default rather than a hard
 * dependency.
 */
public interface Reranker {

    /**
     * @param candidates fused candidates, already in RRF order
     * @param topK       how many to keep
     * @return the kept candidates, best first. Implementations must degrade to
     *         the incoming order rather than throw: a reranker outage should cost
     *         answer quality, never the answer.
     */
    List<ChunkHit> rerank(String query, List<ChunkHit> candidates, int topK);
}
