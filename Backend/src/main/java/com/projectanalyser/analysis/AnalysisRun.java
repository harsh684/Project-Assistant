package com.projectanalyser.analysis;

import com.projectanalyser.analysis.HealthScore.SubScore;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * One completed (or running) analysis.
 *
 * @param subScores carried with the composite rather than recomputed for
 *                  display, so what the UI shows is what was actually measured
 *                  at the time - a score recomputed later against changed
 *                  findings would silently disagree with the number beside it
 * @param toolsRun  which tools contributed. A report is a different artefact
 *                  depending on whether the security scanner ran and found
 *                  nothing, or never ran at all
 * @param llmPassRan whether the model reviewed the hot files, so a reader can
 *                   tell a two-pass report from a linter dump
 */
public record AnalysisRun(
        long id,
        long repositoryId,
        Long userId,
        Status status,
        Integer healthScore,
        List<SubScore> subScores,
        Integer filesScanned,
        Integer durationMs,
        boolean llmPassRan,
        String toolsRun,
        String errorMessage,
        OffsetDateTime createdAt,
        OffsetDateTime finishedAt
) {
    public enum Status { RUNNING, COMPLETE, FAILED }
}
