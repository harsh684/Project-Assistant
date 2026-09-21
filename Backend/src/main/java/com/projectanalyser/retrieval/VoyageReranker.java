package com.projectanalyser.retrieval;

import com.projectanalyser.code.ChunkHit;
import com.projectanalyser.index.EmbeddingProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Comparator;
import java.util.List;

/**
 * Cross-encoder reranking through Voyage.
 *
 * Off unless {@code retrieval.rerank.enabled} is true. When it is on and the
 * call fails, the fused order is returned unchanged rather than an error: a
 * reranker is a quality improvement on an ordering that already works, so its
 * outage must never be able to fail a question.
 */
@Component
@ConditionalOnProperty(prefix = "retrieval.rerank", name = "enabled", havingValue = "true")
public class VoyageReranker implements Reranker {

    private static final Logger log = LoggerFactory.getLogger(VoyageReranker.class);

    /** Long chunks are truncated before sending: the head carries the signature. */
    private static final int MAX_DOCUMENT_CHARS = 4000;

    record RerankRequest(String query, List<String> documents, String model, int top_k) {}

    record RerankDatum(int index, double relevance_score) {}

    record RerankResponse(List<RerankDatum> data) {}

    private final RestClient client;
    private final RetrievalProperties properties;

    public VoyageReranker(RestClient.Builder builder,
                          RetrievalProperties properties,
                          EmbeddingProperties embedding) {
        this.properties = properties;
        this.client = builder
                .baseUrl(properties.rerank().baseUrl())
                .defaultHeader("Authorization", "Bearer " + embedding.apiKey())
                .build();
        log.info("Voyage reranking enabled with model {} - this is a second metered call per question",
                properties.rerank().model());
    }

    @Override
    public List<ChunkHit> rerank(String query, List<ChunkHit> candidates, int topK) {
        if (candidates.size() <= 1) {
            return candidates;
        }
        List<String> documents = candidates.stream()
                .map(hit -> hit.content().length() > MAX_DOCUMENT_CHARS
                        ? hit.content().substring(0, MAX_DOCUMENT_CHARS)
                        : hit.content())
                .toList();
        try {
            RerankResponse response = client.post()
                    .uri("/rerank")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new RerankRequest(query, documents,
                            properties.rerank().model(), Math.min(topK, candidates.size())))
                    .retrieve()
                    .body(RerankResponse.class);

            if (response == null || response.data() == null || response.data().isEmpty()) {
                return fallback(candidates, topK);
            }
            return response.data().stream()
                    .sorted(Comparator.comparingDouble(RerankDatum::relevance_score).reversed())
                    .filter(datum -> datum.index() >= 0 && datum.index() < candidates.size())
                    .map(datum -> candidates.get(datum.index()).withScore(datum.relevance_score()))
                    .limit(topK)
                    .toList();

        } catch (RestClientException ex) {
            log.warn("Reranking failed; falling back to fusion order", ex);
            return fallback(candidates, topK);
        }
    }

    private static List<ChunkHit> fallback(List<ChunkHit> candidates, int topK) {
        return candidates.stream().limit(topK).toList();
    }
}
