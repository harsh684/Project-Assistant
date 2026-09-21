package com.projectanalyser.retrieval;

import com.projectanalyser.code.ChunkHit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The default: keep the fusion's own ordering.
 *
 * Not a placeholder. Reciprocal Rank Fusion over three retrievers that fail in
 * different ways is already a good ordering, and shipping it as the default
 * means a question costs one metered API call rather than two. The Voyage
 * reranker exists behind a flag for when the evaluation set shows the second
 * call buying enough recall to be worth its price.
 */
@Component
@ConditionalOnProperty(prefix = "retrieval.rerank", name = "enabled",
        havingValue = "false", matchIfMissing = true)
public class RrfOrderReranker implements Reranker {

    @Override
    public List<ChunkHit> rerank(String query, List<ChunkHit> candidates, int topK) {
        return candidates.stream().limit(topK).toList();
    }
}
