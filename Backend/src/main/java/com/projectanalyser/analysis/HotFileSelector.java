package com.projectanalyser.analysis;

import com.projectanalyser.analysis.ChurnService.Churn;
import com.projectanalyser.code.SourceFileSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Picks the files worth spending a model on.
 *
 * <p>The LLM pass is the expensive part of this phase, so what it reads decides
 * both the cost and most of the value. Complexity multiplied by churn
 * (plan.md) is the selector, and the multiplication is the point:
 *
 * <ul>
 *   <li>complexity alone finds the parser or state machine that is intricate
 *       for good reasons and has not been touched in three years;</li>
 *   <li>churn alone finds the configuration file everyone edits and nobody
 *       misunderstands;</li>
 *   <li>together they find code that is both hard to follow and actively being
 *       changed, which is where defects actually collect.</li>
 * </ul>
 *
 * <p>Churn is frequently unavailable - a shallow clone, a repository with one
 * commit, a git invocation that failed. That degrades to ranking on complexity,
 * which is a worse selector but a perfectly usable one, and it is reported so a
 * reader knows which they are looking at.
 */
@Component
public class HotFileSelector {

    private static final Logger log = LoggerFactory.getLogger(HotFileSelector.class);

    /**
     * @param reason why this file was picked, carried into the prompt so the
     *               model knows whether it is looking at something intricate,
     *               something volatile, or both
     */
    public record HotFile(String path, int complexity, int churnScore, double rank, String reason) {}

    /**
     * @param complexity highest cyclomatic complexity per path, from lizard
     * @param churn      lines and commits per path, from git history
     */
    public List<HotFile> select(List<SourceFileSummary> files,
                                Map<String, Integer> complexity,
                                Map<String, Churn> churn,
                                int limit) {

        boolean churnAvailable = !churn.isEmpty();
        if (!churnAvailable) {
            log.info("No git history available; ranking hot files on complexity alone");
        }

        List<HotFile> ranked = files.stream()
                .filter(file -> !file.isTest())
                .map(file -> {
                    int ccn = complexity.getOrDefault(file.path(), 0);
                    int churnScore = churn.containsKey(file.path())
                            ? churn.get(file.path()).score()
                            : 0;
                    return new HotFile(file.path(), ccn, churnScore,
                            rank(ccn, churnScore, file.loc(), churnAvailable),
                            reason(ccn, churnScore, churnAvailable));
                })
                // A file with neither signal is not hot, it is just present.
                .filter(hot -> hot.rank() > 0)
                .sorted(Comparator.comparingDouble(HotFile::rank).reversed()
                        .thenComparing(HotFile::path))
                .limit(limit)
                .toList();

        log.debug("Selected {} hot files from {} candidates", ranked.size(), files.size());
        return ranked;
    }

    /**
     * Both factors are shifted by one before multiplying.
     *
     * Without the shift, a zero on either side annihilates the product, so a
     * file with complexity 40 and no recorded churn ranks equal to an empty
     * one - and since churn is missing entirely for most files in a shallow
     * history, that would throw away the signal that is actually present.
     *
     * Size is a weak third factor rather than a strong one: big files are more
     * likely to hide something, but "large" on its own is not a defect, and
     * letting length dominate just selects the longest files in the repository.
     */
    private static double rank(int complexity, int churnScore, int loc, boolean churnAvailable) {
        if (complexity == 0 && churnScore == 0) {
            return 0;
        }
        double complexityFactor = 1 + complexity;
        double churnFactor = churnAvailable ? 1 + Math.log1p(churnScore) : 1;
        double sizeFactor = 1 + Math.log1p(Math.max(0, loc)) / 10;
        return complexityFactor * churnFactor * sizeFactor;
    }

    private static String reason(int complexity, int churnScore, boolean churnAvailable) {
        if (!churnAvailable) {
            return "cyclomatic complexity " + complexity;
        }
        if (complexity > 0 && churnScore > 0) {
            return "complexity " + complexity + ", changed recently (churn " + churnScore + ")";
        }
        if (churnScore > 0) {
            return "changed recently (churn " + churnScore + ")";
        }
        return "cyclomatic complexity " + complexity;
    }
}
