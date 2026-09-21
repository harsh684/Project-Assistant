package com.projectanalyser.analysis;

import com.projectanalyser.analysis.ChurnService.Churn;
import com.projectanalyser.analysis.HotFileSelector.HotFile;
import com.projectanalyser.code.SourceFileSummary;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class HotFileSelectorTest {

    private final HotFileSelector selector = new HotFileSelector();

    @Test
    @DisplayName("complex and frequently changed beats complex alone")
    void churnBreaksTheTie() {
        // The whole point of multiplying. Complexity alone picks the parser that
        // is intricate for good reasons and has not been touched in three years;
        // it is the actively-changing complex file that is worth a review.
        List<SourceFileSummary> files = List.of(
                file("src/Stable.java", 400),
                file("src/Churning.java", 400));

        List<HotFile> hot = selector.select(
                files,
                Map.of("src/Stable.java", 30, "src/Churning.java", 30),
                Map.of("src/Churning.java", new Churn(800, 25)),
                2);

        assertThat(hot.getFirst().path()).isEqualTo("src/Churning.java");
    }

    @Test
    @DisplayName("a file that churns but is trivial loses to one that is complex")
    void complexityStillCounts() {
        List<SourceFileSummary> files = List.of(
                file("src/Config.java", 40),
                file("src/Engine.java", 600));

        List<HotFile> hot = selector.select(
                files,
                Map.of("src/Config.java", 1, "src/Engine.java", 45),
                Map.of("src/Config.java", new Churn(300, 40)),
                2);

        assertThat(hot.getFirst().path()).isEqualTo("src/Engine.java");
    }

    @Test
    @DisplayName("with no history at all, complexity still ranks the list")
    void degradesToComplexityWithoutChurn() {
        // A shallow clone, a one-commit repository, or a failed git invocation.
        // Zero-annihilation would make every file rank equally here, which throws
        // away the signal that is actually present.
        List<SourceFileSummary> files = List.of(
                file("src/Simple.java", 100),
                file("src/Tangled.java", 100));

        List<HotFile> hot = selector.select(
                files,
                Map.of("src/Simple.java", 2, "src/Tangled.java", 40),
                Map.of(),
                2);

        assertThat(hot).hasSize(2);
        assertThat(hot.getFirst().path()).isEqualTo("src/Tangled.java");
        assertThat(hot.getFirst().reason()).contains("complexity 40");
    }

    @Test
    @DisplayName("test files are never selected for review")
    void excludesTests() {
        List<SourceFileSummary> files = List.of(
                testFile("src/test/BigTest.java", 900),
                file("src/main/Small.java", 50));

        List<HotFile> hot = selector.select(
                files,
                Map.of("src/test/BigTest.java", 60, "src/main/Small.java", 5),
                Map.of(),
                5);

        assertThat(hot).extracting(HotFile::path).doesNotContain("src/test/BigTest.java");
    }

    @Test
    @DisplayName("a file with neither signal is not hot, it is just present")
    void skipsFilesWithNoSignal() {
        List<HotFile> hot = selector.select(
                List.of(file("src/Plain.java", 20)), Map.of(), Map.of(), 5);

        assertThat(hot).isEmpty();
    }

    @Test
    @DisplayName("the limit is respected, because it is the cost ceiling")
    void respectsTheLimit() {
        List<SourceFileSummary> files = List.of(
                file("a.java", 100), file("b.java", 100), file("c.java", 100),
                file("d.java", 100), file("e.java", 100));

        List<HotFile> hot = selector.select(
                files,
                Map.of("a.java", 10, "b.java", 20, "c.java", 30, "d.java", 40, "e.java", 50),
                Map.of(),
                3);

        assertThat(hot).hasSize(3);
        assertThat(hot).extracting(HotFile::path).containsExactly("e.java", "d.java", "c.java");
    }

    private static SourceFileSummary file(String path, int loc) {
        return new SourceFileSummary(path.hashCode(), path, "java", loc, loc * 40, false);
    }

    private static SourceFileSummary testFile(String path, int loc) {
        return new SourceFileSummary(path.hashCode(), path, "java", loc, loc * 40, true);
    }
}
