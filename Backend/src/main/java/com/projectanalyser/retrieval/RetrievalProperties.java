package com.projectanalyser.retrieval;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param perRetriever  candidates each retriever contributes before fusion
 * @param fusionPool    how many fused candidates survive to the rerank stage
 * @param topK          what finally reaches the model
 * @param rrfK          the constant in {@code 1 / (k + rank)}. 60 is the value from
 *                      the original RRF paper and needs no tuning - which is the
 *                      whole reason the design picks fusion over weighted scores
 * @param expandNeighbours whether a selected chunk also pulls what surrounds it
 * @param maxContextTokens ceiling on the seeded context, so a broad question
 *                         cannot quietly send 100k tokens of repository at Claude
 */
@ConfigurationProperties(prefix = "retrieval")
public record RetrievalProperties(
        int perRetriever,
        int fusionPool,
        int topK,
        int rrfK,
        boolean expandNeighbours,
        int maxContextTokens,
        Rerank rerank
) {

    /**
     * @param enabled Voyage reranking is off by default. It is a second paid API
     *                per question, and RRF over three retrievers is already a
     *                strong ordering; turn it on when a measurement on the
     *                evaluation set says the extra call earns its cost.
     */
    public record Rerank(boolean enabled, String model, String baseUrl) {}

    public RetrievalProperties {
        if (topK < 1) {
            throw new IllegalArgumentException("retrieval.top-k must be at least 1");
        }
        if (fusionPool < topK) {
            throw new IllegalArgumentException("retrieval.fusion-pool must be at least retrieval.top-k");
        }
    }
}
