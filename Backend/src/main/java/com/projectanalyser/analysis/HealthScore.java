package com.projectanalyser.analysis;

import com.projectanalyser.analysis.Finding.Category;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The composite score, and the sub-scores that make it mean something.
 *
 * <p>"Resist a bare score. 72/100 with no breakdown is not actionable and reads
 * as arbitrary, because it is." (plan.md) So the composite is never produced
 * alone: it is derived from per-category sub-scores that are always carried
 * with it, and every one of those is traceable back to the findings that moved
 * it.
 *
 * <h2>Why it is shaped like this</h2>
 *
 * <p><strong>Findings are weighted superlinearly by severity.</strong> One
 * hardcoded credential is a worse state of affairs than forty long methods, and
 * any scheme that counts findings equally says the opposite. A critical weighs
 * forty times a low.
 *
 * <p><strong>Density, not count.</strong> The penalty is per thousand lines, or
 * a large repository is punished for being large and a tiny one looks immaculate
 * for having little code to get wrong. Comparing a monolith to a utility library
 * is the main thing people want a score for.
 *
 * <p><strong>It saturates rather than bottoming out.</strong> Weight maps
 * through a curve that makes the first few findings in a category cost a lot
 * and the fiftieth cost almost nothing. A codebase with 200 style nits and one
 * with 400 are the same codebase from a decision-making point of view, and a
 * linear scale would show them as 40 and 0 - implying a difference that is not
 * there.
 */
public final class HealthScore {

    /**
     * @param value 0-100
     * @param findingCount how many findings fed this sub-score, so the number is auditable
     */
    public record SubScore(String label, int value, int findingCount, Category category) {}

    public record Result(int score, List<SubScore> subScores) {}

    /**
     * Weighted penalty per 1,000 lines at which a category reaches roughly half
     * marks. Tuned so that a handful of mediums in a small codebase is a dent
     * rather than a catastrophe.
     */
    private static final double HALF_PENALTY_PER_KLOC = 12.0;

    /**
     * Security counts double in the composite.
     *
     * Not because security findings are more numerous, but because the cost of
     * being wrong is asymmetric: shipping a slow method and shipping an
     * injection are not the same kind of mistake, and a single number that
     * treats them alike is misleading in the direction that matters most.
     */
    private static final Map<Category, Double> COMPOSITE_WEIGHTS = Map.of(
            Category.SECURITY, 2.0,
            Category.CORRECTNESS, 1.5,
            Category.MAINTAINABILITY, 1.0,
            Category.PERFORMANCE, 1.0,
            Category.STYLE, 0.5);

    private HealthScore() {
    }

    public static Result compute(List<Finding> findings, int totalLoc) {
        // A repository with no indexed lines cannot be scored, and returning 0
        // would read as "terrible" rather than "unknown".
        double kloc = Math.max(1.0, totalLoc / 1000.0);

        Map<Category, Integer> weightByCategory = new EnumMap<>(Category.class);
        Map<Category, Integer> countByCategory = new EnumMap<>(Category.class);
        for (Category category : Category.values()) {
            weightByCategory.put(category, 0);
            countByCategory.put(category, 0);
        }

        for (Finding finding : findings) {
            weightByCategory.merge(finding.category(), finding.severity().weight(), Integer::sum);
            countByCategory.merge(finding.category(), 1, Integer::sum);
        }

        List<SubScore> subScores = buildSubScores(weightByCategory, countByCategory, kloc);

        double weightedTotal = 0;
        double weightSum = 0;
        for (SubScore sub : subScores) {
            double weight = COMPOSITE_WEIGHTS.getOrDefault(sub.category(), 1.0);
            weightedTotal += sub.value() * weight;
            weightSum += weight;
        }
        int composite = weightSum == 0 ? 100 : (int) Math.round(weightedTotal / weightSum);
        return new Result(clamp(composite), subScores);
    }

    private static List<SubScore> buildSubScores(Map<Category, Integer> weightByCategory,
                                                 Map<Category, Integer> countByCategory,
                                                 double kloc) {
        return Arrays.stream(Category.values())
                .map(category -> {
                    double density = weightByCategory.get(category) / kloc;
                    // k / (x + k): 0 penalty -> 100, k penalty -> 50, and it
                    // approaches but never reaches 0 however bad things get.
                    double retained = HALF_PENALTY_PER_KLOC / (density + HALF_PENALTY_PER_KLOC);
                    return new SubScore(label(category), clamp((int) Math.round(retained * 100)),
                            countByCategory.get(category), category);
                })
                .toList();
    }

    private static String label(Category category) {
        String name = category.name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static int clamp(int value) {
        return Math.clamp(value, 0, 100);
    }
}
