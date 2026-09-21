package com.projectanalyser.analysis;

import com.projectanalyser.analysis.ChurnService.Churn;
import com.projectanalyser.analysis.HotFileSelector.HotFile;
import com.projectanalyser.analysis.ToolboxAnalysisClient.AnalyseFile;
import com.projectanalyser.analysis.ToolboxAnalysisClient.AnalyseResponse;
import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.SourceFileContent;
import com.projectanalyser.code.SourceFileSummary;
import com.projectanalyser.common.error.NotFoundException;
import com.projectanalyser.ingestion.GitCloneService;
import com.projectanalyser.jobs.JobContext;
import com.projectanalyser.jobs.JobHandler;
import com.projectanalyser.jobs.JobType;
import com.projectanalyser.llm.UsageLedger;
import com.projectanalyser.repository.GitHubRepoRef;
import com.projectanalyser.repository.SourceRepository;
import com.projectanalyser.repository.SourceRepositoryStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Runs a quality analysis: deterministic tools first, then a model over what
 * they could not see.
 *
 * <pre>
 *   clone (best effort)  ->  churn + dependency manifests
 *   deterministic pass   ->  semgrep, lizard, ruff, gitleaks, osv-scanner
 *   hot-file selection   ->  complexity x churn
 *   LLM pass             ->  judgement the tools cannot reach
 *   score + persist
 * </pre>
 *
 * <p>Every stage degrades rather than fails. The clone is optional - without it
 * there is no churn and no manifest scanning, but the whole deterministic pass
 * still runs from indexed content. The LLM pass is optional. A tool failing
 * costs its own findings. What survives is recorded on the run, so a thin
 * report is visibly thin rather than quietly wrong.
 */
@Component
public class AnalysisHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(AnalysisHandler.class);

    /**
     * Dependency manifests are excluded by the ingestion filter (they are not
     * source), so they are not in the index - but osv-scanner needs exactly
     * these, so they are read from the checkout and added to the payload.
     */
    private static final List<String> MANIFESTS = List.of(
            "pom.xml", "build.gradle", "build.gradle.kts", "package.json", "package-lock.json",
            "yarn.lock", "requirements.txt", "go.mod", "go.sum", "Cargo.toml", "Gemfile.lock");

    private final SourceRepositoryStore repositories;
    private final CodeQueryStore code;
    private final GitCloneService git;
    private final ChurnService churnService;
    private final HotFileSelector hotFileSelector;
    private final ToolboxAnalysisClient toolbox;
    private final LlmReviewer reviewer;
    private final AnalysisStore store;
    private final UsageLedger ledger;
    private final AnalysisProperties properties;

    public AnalysisHandler(SourceRepositoryStore repositories,
                           CodeQueryStore code,
                           GitCloneService git,
                           ChurnService churnService,
                           HotFileSelector hotFileSelector,
                           ToolboxAnalysisClient toolbox,
                           LlmReviewer reviewer,
                           AnalysisStore store,
                           UsageLedger ledger,
                           AnalysisProperties properties) {
        this.repositories = repositories;
        this.code = code;
        this.git = git;
        this.churnService = churnService;
        this.hotFileSelector = hotFileSelector;
        this.toolbox = toolbox;
        this.reviewer = reviewer;
        this.store = store;
        this.ledger = ledger;
        this.properties = properties;
    }

    @Override
    public JobType type() {
        return JobType.ANALYSE_REPOSITORY;
    }

    @Override
    public void handle(JobContext context) throws Exception {
        long repositoryId = requireRepositoryId(context);
        SourceRepository repository = repositories.findById(repositoryId)
                .orElseThrow(() -> NotFoundException.repository(repositoryId));

        // The owner comes off the run row, so a job that survives a restart still
        // knows whose budget it is spending.
        AnalysisRun run = store.latestRunning(repositoryId)
                .orElseGet(() -> store.start(repositoryId, null));

        long startedNanos = System.nanoTime();
        Path checkout = null;

        try {
            List<SourceFileContent> files = code.allFileContents(repositoryId, properties.maxFiles());
            if (files.isEmpty()) {
                throw new IllegalStateException(
                        "Nothing is indexed for this repository, so there is nothing to analyse.");
            }

            // --- clone, best effort ------------------------------------------
            context.progress("fetching history", 8);
            Map<String, Churn> churn = Map.of();
            List<AnalyseFile> manifests = List.of();
            try {
                GitHubRepoRef ref = GitHubRepoRef.parse(repository.getFullName());
                GitCloneService.Checkout cloned = git.cloneWithHistory(
                        ref, repository.getDefaultBranch(), null, repositoryId, properties.historyDepth());
                checkout = cloned.path();
                churn = churnService.forCheckout(checkout, properties.historyDepth());
                manifests = readManifests(checkout);
            } catch (Exception ex) {
                // Churn and dependency scanning are lost; everything else stands.
                log.warn("Could not clone {} for analysis - continuing without churn or manifests",
                        repository.getFullName(), ex);
            }

            // --- deterministic pass -------------------------------------------
            context.progress("running static analysis", 25);
            List<AnalyseFile> payload = new ArrayList<>(files.size() + manifests.size());
            files.forEach(file -> payload.add(
                    new AnalyseFile(file.path(), file.language(), file.content())));
            payload.addAll(manifests);

            AnalyseResponse response = toolbox.analyse(payload);
            List<Finding> findings = new ArrayList<>(toFindings(response));

            // --- hot files -----------------------------------------------------
            context.progress("ranking hot files", 60);
            List<SourceFileSummary> summaries = code.listFiles(repositoryId);
            List<HotFile> hotFiles = hotFileSelector.select(
                    summaries, response.complexity(), churn, properties.hotFiles());

            // --- LLM pass --------------------------------------------------------
            boolean llmPassRan = false;
            if (properties.llmPassEnabled() && !hotFiles.isEmpty()) {
                // Checked immediately before the only step here that costs money.
                // The deterministic pass is free and has already produced a
                // complete report, so an exhausted budget should cost the depth
                // of the review rather than the whole run.
                ledger.requireBudget(run.userId());
                context.progress("reviewing %d hot files".formatted(hotFiles.size()), 70);
                Map<String, SourceFileContent> byPath = files.stream()
                        .collect(Collectors.toMap(SourceFileContent::path, Function.identity(),
                                (a, b) -> a, LinkedHashMap::new));

                LlmReviewer.Review review = reviewer.review(
                        repositoryId, run.userId(), repository.getFullName(), hotFiles, byPath,
                        findings, properties.llmMaxFileLines());

                findings.addAll(review.findings());
                llmPassRan = !review.findings().isEmpty() || review.usage().totalTokens() > 0;
            }

            // --- score and persist ------------------------------------------------
            context.progress("scoring", 92);
            int totalLoc = repository.getTotalLoc() == null
                    ? files.stream().mapToInt(SourceFileContent::loc).sum()
                    : repository.getTotalLoc();

            HealthScore.Result score = HealthScore.compute(findings, totalLoc);
            int written = store.saveFindings(run.id(), repositoryId, findings);
            int durationMs = (int) ((System.nanoTime() - startedNanos) / 1_000_000);

            store.complete(run.id(), score, files.size(), durationMs, llmPassRan,
                    toolsRun(response, llmPassRan));
            context.progress("done", 100);

            log.info("Analysed {}: {} findings ({} after deduplication), health {} in {} ms",
                    repository.getFullName(), findings.size(), written, score.score(), durationMs);

        } catch (Exception ex) {
            store.fail(run.id(), describe(ex));
            throw ex;
        } finally {
            if (checkout != null) {
                git.cleanUp(checkout);
            }
        }
    }

    /* ----------------------------------------------------------------- guts */

    /**
     * Normalises the sidecar's output into findings.
     *
     * Findings against files that are not in the index are kept, not dropped.
     * Dependency vulnerabilities are reported against {@code pom.xml}, which the
     * ingestion filter excludes for being a manifest rather than source - and a
     * known CVE in a shipped dependency is one of the more valuable things here.
     * The API marks such findings as not openable instead, so the UI can omit a
     * link rather than offer one that 404s.
     */
    private List<Finding> toFindings(AnalyseResponse response) {
        return response.findings().stream()
                .map(raw -> Finding.of(
                        raw.path(),
                        raw.line(),
                        Finding.Severity.parse(raw.severity()),
                        Finding.Category.parse(raw.category()),
                        raw.tool(),
                        raw.title(),
                        raw.description(),
                        raw.suggestion()))
                .toList();
    }

    private static List<String> toolsRun(AnalyseResponse response, boolean llmPassRan) {
        List<String> tools = new ArrayList<>(response.toolsRun());
        if (llmPassRan) {
            tools.add("claude");
        }
        return tools;
    }

    /**
     * Reads dependency manifests from the checkout.
     *
     * Capped in size: a lockfile can be megabytes, and osv-scanner only needs to
     * parse it, not be handed an unbounded payload over HTTP.
     */
    private static List<AnalyseFile> readManifests(Path checkout) {
        List<AnalyseFile> manifests = new ArrayList<>();
        try (var paths = Files.walk(checkout, 4)) {
            paths.filter(Files::isRegularFile)
                    .filter(path -> MANIFESTS.contains(path.getFileName().toString()))
                    .forEach(path -> {
                        try {
                            if (Files.size(path) > 2_000_000) {
                                return;
                            }
                            String relative = checkout.relativize(path).toString().replace('\\', '/');
                            manifests.add(new AnalyseFile(relative, "manifest", Files.readString(path)));
                        } catch (Exception ignored) {
                            // A manifest that will not read is one fewer input, not a failure.
                        }
                    });
        } catch (Exception ex) {
            log.debug("Could not walk {} for manifests", checkout, ex);
        }
        return manifests;
    }

    private static long requireRepositoryId(JobContext context) {
        Long id = context.repositoryId();
        if (id == null) {
            throw new IllegalStateException("Analysis job " + context.jobId() + " has no repository");
        }
        return id;
    }

    private static String describe(Exception ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank()
                ? ex.getClass().getSimpleName()
                : ex.getClass().getSimpleName() + ": " + message;
    }
}
