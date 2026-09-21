package com.projectanalyser.analysis;

import com.projectanalyser.analysis.Finding.Category;
import com.projectanalyser.analysis.Finding.Severity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class HealthScoreTest {

    private static final int TEN_KLOC = 10_000;

    @Test
    @DisplayName("a clean repository scores 100 with every sub-score present")
    void cleanRepository() {
        HealthScore.Result result = HealthScore.compute(List.of(), TEN_KLOC);

        assertThat(result.score()).isEqualTo(100);
        // The composite is never offered alone: a bare number is not actionable.
        assertThat(result.subScores()).hasSize(Category.values().length);
        assertThat(result.subScores()).allSatisfy(sub -> assertThat(sub.value()).isEqualTo(100));
    }

    @Test
    @DisplayName("one critical outweighs a pile of low-severity findings")
    void severityIsSuperlinear() {
        // The property that stops the score being a finding counter. A committed
        // credential is a worse state of affairs than thirty long methods, and
        // any scheme that counts findings equally says the opposite.
        int critical = HealthScore.compute(
                List.of(finding(Severity.CRITICAL, Category.SECURITY)), TEN_KLOC).score();
        int manyLows = HealthScore.compute(
                findings(30, Severity.LOW, Category.SECURITY), TEN_KLOC).score();

        assertThat(critical).isLessThan(manyLows);
    }

    @Test
    @DisplayName("the same findings hurt a small repository more than a large one")
    void scoresOnDensityNotCount() {
        List<Finding> same = findings(20, Severity.MEDIUM, Category.MAINTAINABILITY);

        int small = HealthScore.compute(same, 2_000).score();
        int large = HealthScore.compute(same, 200_000).score();

        assertThat(small).isLessThan(large);
    }

    @Test
    @DisplayName("security weighs more than style in the composite")
    void securityIsWeightedHigher() {
        int security = HealthScore.compute(
                findings(10, Severity.HIGH, Category.SECURITY), TEN_KLOC).score();
        int style = HealthScore.compute(
                findings(10, Severity.HIGH, Category.STYLE), TEN_KLOC).score();

        assertThat(security).isLessThan(style);
    }

    @Test
    @DisplayName("the scale saturates rather than bottoming out")
    void saturates() {
        // 200 style nits and 400 are the same codebase from a decision-making
        // point of view. A linear scale would show 40 and 0, implying a
        // difference that is not there - and 0 leaves nowhere to fall when
        // something genuinely worse turns up.
        int twoHundred = HealthScore.compute(
                findings(200, Severity.MEDIUM, Category.STYLE), TEN_KLOC).score();
        int fourHundred = HealthScore.compute(
                findings(400, Severity.MEDIUM, Category.STYLE), TEN_KLOC).score();

        assertThat(twoHundred - fourHundred).isLessThan(15);
        assertThat(fourHundred).isGreaterThan(0);
    }

    @Test
    @DisplayName("sub-scores carry the count that produced them, so the number is auditable")
    void subScoresAreTraceable() {
        HealthScore.Result result = HealthScore.compute(
                findings(7, Severity.HIGH, Category.PERFORMANCE), TEN_KLOC);

        HealthScore.SubScore performance = result.subScores().stream()
                .filter(sub -> sub.category() == Category.PERFORMANCE)
                .findFirst()
                .orElseThrow();

        assertThat(performance.findingCount()).isEqualTo(7);
        assertThat(performance.value()).isLessThan(100);
    }

    @Test
    @DisplayName("a repository with no indexed lines is not scored as terrible")
    void handlesZeroLoc() {
        // 0 would read as a verdict. There is simply nothing to divide by.
        assertThat(HealthScore.compute(List.of(), 0).score()).isEqualTo(100);
    }

    @Test
    @DisplayName("info-level findings are recorded but do not move the score")
    void infoIsWeightless() {
        int withInfo = HealthScore.compute(
                findings(50, Severity.INFO, Category.STYLE), TEN_KLOC).score();

        assertThat(withInfo).isEqualTo(100);
    }

    private static List<Finding> findings(int count, Severity severity, Category category) {
        return IntStream.range(0, count)
                .mapToObj(i -> Finding.of("src/File" + i + ".java", i + 1, severity, category,
                        "test", "Finding " + i, "", ""))
                .toList();
    }

    private static Finding finding(Severity severity, Category category) {
        return Finding.of("src/File.java", 1, severity, category, "test", "Finding", "", "");
    }
}
