package com.projectanalyser.retrieval;

import com.projectanalyser.code.ChunkHit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ReciprocalRankFusionTest {

    private static final int K = 60;

    @Test
    @DisplayName("agreement between retrievers beats a lone top hit")
    void agreementWins() {
        // This is the property the whole design rests on. A chunk two retrievers
        // both ranked fifth is a better bet than one a single retriever ranked
        // first, because independent agreement is evidence and one high score is
        // frequently an artefact of that retriever's blind spot.
        ChunkHit agreedOn = hit(1);
        ChunkHit loneFirst = hit(2);

        List<ChunkHit> dense = List.of(loneFirst, hit(3), hit(4), hit(5), agreedOn);
        List<ChunkHit> lexical = List.of(hit(6), hit(7), hit(8), hit(9), agreedOn);

        List<ChunkHit> fused = ReciprocalRankFusion.fuse(K, List.of(dense, lexical));

        assertThat(fused.getFirst().chunkId()).isEqualTo(agreedOn.chunkId());
    }

    @Test
    @DisplayName("scores sum across the lists a chunk appears in")
    void scoresSum() {
        ChunkHit both = hit(1);
        List<ChunkHit> fused = ReciprocalRankFusion.fuse(K, List.of(List.of(both), List.of(both)));

        assertThat(fused).hasSize(1);
        assertThat(fused.getFirst().score()).isEqualTo(2.0 / (K + 1));
    }

    @Test
    @DisplayName("the richer duplicate is kept when two retrievers return the same chunk")
    void keepsFirstSeenRow() {
        ChunkHit withSymbol = new ChunkHit(1, 10, "A.java", "java", 1, 5, "body", "doThing", 0.9);
        ChunkHit withoutSymbol = new ChunkHit(1, 10, "A.java", "java", 1, 5, "body", null, 0.1);

        List<ChunkHit> fused = ReciprocalRankFusion.fuse(
                K, List.of(List.of(withSymbol), List.of(withoutSymbol)));

        assertThat(fused.getFirst().symbolName()).isEqualTo("doThing");
    }

    @Test
    @DisplayName("ordering is deterministic, so an evaluation measures retrieval and not map iteration")
    void deterministicTieBreak() {
        List<ChunkHit> a = List.of(hit(9), hit(3), hit(7));
        List<ChunkHit> b = List.of(hit(4), hit(1), hit(6));

        List<Long> first = ids(ReciprocalRankFusion.fuse(K, List.of(a, b)));
        for (int run = 0; run < 20; run++) {
            assertThat(ids(ReciprocalRankFusion.fuse(K, List.of(a, b)))).isEqualTo(first);
        }
    }

    @Test
    void emptyInputsProduceEmptyOutput() {
        assertThat(ReciprocalRankFusion.fuse(K, List.of(List.of(), List.of()))).isEmpty();
    }

    @Test
    @DisplayName("a retriever returning nothing does not disturb the others")
    void toleratesAnAbsentRetriever() {
        List<ChunkHit> lexical = List.of(hit(1), hit(2));
        List<ChunkHit> fused = ReciprocalRankFusion.fuse(K, List.of(List.of(), lexical, List.of()));

        assertThat(ids(fused)).containsExactly(1L, 2L);
    }

    private static List<Long> ids(List<ChunkHit> hits) {
        return hits.stream().map(ChunkHit::chunkId).toList();
    }

    private static ChunkHit hit(long id) {
        return new ChunkHit(id, id, "File" + id + ".java", "java", 1, 10, "content " + id, null, 0.5);
    }
}
