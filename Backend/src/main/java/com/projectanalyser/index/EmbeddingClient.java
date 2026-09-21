package com.projectanalyser.index;

import java.util.List;
import java.util.function.IntConsumer;

/**
 * An interface rather than a concrete Voyage client so the provider can be
 * swapped - for a locally hosted model, say - without touching the ingestion
 * pipeline. The dimension contract belongs to the schema, so implementations
 * must return vectors matching {@code embedding.dimensions}.
 */
public interface EmbeddingClient {

    default List<float[]> embedDocuments(List<String> texts) {
        return embedDocuments(texts, embedded -> {
        });
    }

    /**
     * @param onProgress called with the running count of embedded texts. Rate
     *                   limiting can stretch this call across minutes on a free
     *                   account, and a progress bar frozen at 60% is
     *                   indistinguishable from a hung job
     */
    List<float[]> embedDocuments(List<String> texts, IntConsumer onProgress);

    float[] embedQuery(String text);

    int dimensions();
}
