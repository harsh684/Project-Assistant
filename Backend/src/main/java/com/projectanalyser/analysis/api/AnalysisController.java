package com.projectanalyser.analysis.api;

import com.projectanalyser.analysis.AnalysisRun;
import com.projectanalyser.analysis.AnalysisService;
import com.projectanalyser.analysis.Finding;
import com.projectanalyser.analysis.HealthScore.SubScore;
import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.SourceFileSummary;
import com.projectanalyser.repository.api.JobResponse;
import com.projectanalyser.user.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/repos/{repositoryId}")
public class AnalysisController {

    private final AnalysisService analysis;
    private final CodeQueryStore code;
    private final CurrentUser currentUser;

    public AnalysisController(AnalysisService analysis, CodeQueryStore code, CurrentUser currentUser) {
        this.analysis = analysis;
        this.code = code;
        this.currentUser = currentUser;
    }

    /**
     * @param subScores always present alongside the composite. A bare score is
     *                  not actionable, so the API does not offer one
     * @param toolsRun  which tools contributed, so a reader can tell "the
     *                  security scanner found nothing" from "the security
     *                  scanner did not run"
     */
    public record AnalysisSummaryResponse(
            long id,
            String status,
            Integer healthScore,
            List<SubScore> subScores,
            Map<String, Integer> counts,
            Integer filesScanned,
            Integer durationMs,
            boolean llmPassRan,
            List<String> toolsRun,
            String errorMessage,
            OffsetDateTime createdAt,
            OffsetDateTime finishedAt
    ) {}

    /**
     * @param openable whether the file viewer can open this path.
     *                 False for findings against files the ingestion filter
     *                 excluded - dependency manifests, most often - which are
     *                 still worth reporting but have nothing to open. Offering a
     *                 link that 404s is worse than offering none, because it
     *                 looks like evidence until it is clicked.
     */
    public record FindingResponse(
            String id,
            String path,
            int line,
            String severity,
            String category,
            String source,
            String title,
            String description,
            String suggestion,
            boolean openable
    ) {
        static FindingResponse from(Finding finding, boolean openable) {
            return new FindingResponse(
                    finding.fingerprint(),
                    finding.path(),
                    finding.line(),
                    finding.severity().name().toLowerCase(Locale.ROOT),
                    finding.category().name().toLowerCase(Locale.ROOT),
                    finding.source(),
                    finding.title(),
                    finding.description(),
                    finding.suggestion(),
                    openable);
        }
    }

    @PostMapping("/analysis")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public JobResponse start(@AuthenticationPrincipal OAuth2User principal,
                             @PathVariable Long repositoryId) {
        return JobResponse.from(analysis.start(currentUser.requireId(principal), repositoryId));
    }

    /**
     * 204 when nothing has been analysed yet, rather than an empty object that
     * a client would have to inspect to discover means "never run".
     */
    @GetMapping("/analysis")
    public ResponseEntity<AnalysisSummaryResponse> latest(@AuthenticationPrincipal OAuth2User principal,
                                                          @PathVariable Long repositoryId) {
        Long userId = currentUser.requireId(principal);
        return analysis.latest(userId, repositoryId)
                .map(run -> ResponseEntity.ok(toSummary(run, analysis.findings(userId, repositoryId))))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/findings")
    public List<FindingResponse> findings(@AuthenticationPrincipal OAuth2User principal,
                                          @PathVariable Long repositoryId) {
        List<Finding> findings = analysis.findings(currentUser.requireId(principal), repositoryId);
        if (findings.isEmpty()) {
            return List.of();
        }
        // One query for the whole page rather than one per finding.
        Set<String> indexed = code.listFiles(repositoryId).stream()
                .map(SourceFileSummary::path)
                .collect(Collectors.toSet());

        return findings.stream()
                .map(finding -> FindingResponse.from(finding, indexed.contains(finding.path())))
                .toList();
    }

    private static AnalysisSummaryResponse toSummary(AnalysisRun run, List<Finding> findings) {
        return new AnalysisSummaryResponse(
                run.id(),
                run.status().name(),
                run.healthScore(),
                run.subScores(),
                countsBySeverity(findings),
                run.filesScanned(),
                run.durationMs(),
                run.llmPassRan(),
                run.toolsRun() == null || run.toolsRun().isBlank()
                        ? List.of()
                        : List.of(run.toolsRun().split(",")),
                run.errorMessage(),
                run.createdAt(),
                run.finishedAt());
    }

    /** Every severity is present, including the zeros - a missing key reads as unknown, not none. */
    private static Map<String, Integer> countsBySeverity(List<Finding> findings) {
        Map<Finding.Severity, Integer> counts = new EnumMap<>(Finding.Severity.class);
        for (Finding.Severity severity : Finding.Severity.values()) {
            counts.put(severity, 0);
        }
        findings.forEach(finding -> counts.merge(finding.severity(), 1, Integer::sum));

        Map<String, Integer> byName = new java.util.LinkedHashMap<>();
        counts.forEach((severity, count) -> byName.put(severity.name().toLowerCase(Locale.ROOT), count));
        return byName;
    }
}
