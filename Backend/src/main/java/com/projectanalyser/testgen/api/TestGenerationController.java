package com.projectanalyser.testgen.api;

import com.projectanalyser.repository.api.JobResponse;
import com.projectanalyser.testgen.TestGenerationService;
import com.projectanalyser.testgen.TestRun;
import com.projectanalyser.user.CurrentUser;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/repos/{repositoryId}")
public class TestGenerationController {

    private final TestGenerationService tests;
    private final CurrentUser currentUser;

    public TestGenerationController(TestGenerationService tests, CurrentUser currentUser) {
        this.tests = tests;
        this.currentUser = currentUser;
    }

    public record GenerateRequest(
            @NotEmpty(message = "Select at least one file.")
            List<String> targetPaths
    ) {}

    /**
     * @param executed false is a first-class outcome, not a failure. Generation
     *                 works everywhere; execution needs a Docker daemon and a
     *                 prebuilt runner image per language, and where those are
     *                 absent the suite is still produced and says so
     * @param notes    why a file was not worth testing, what the generator had
     *                 to assume, and what the framework detection concluded
     */
    public record SuiteResponse(
            String targetPath,
            String framework,
            String testPath,
            String code,
            List<TestRun.TestCase> cases,
            boolean executed,
            boolean passed,
            String output,
            int repairAttempts,
            String notes
    ) {
        static SuiteResponse from(TestRun.GeneratedSuite suite) {
            return new SuiteResponse(
                    suite.targetPath(), suite.framework(), suite.testPath(), suite.code(),
                    suite.cases(), suite.executed(), suite.passed(), suite.output(),
                    suite.repairAttempts(), suite.notes());
        }
    }

    public record TestRunResponse(
            long id,
            String status,
            List<String> targetPaths,
            List<SuiteResponse> suites,
            String errorMessage,
            OffsetDateTime createdAt,
            OffsetDateTime finishedAt
    ) {}

    @PostMapping("/tests")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public JobResponse generate(@AuthenticationPrincipal OAuth2User principal,
                                @PathVariable Long repositoryId,
                                @Valid @RequestBody GenerateRequest request) {
        return JobResponse.from(tests.start(
                currentUser.requireId(principal), repositoryId, request.targetPaths()));
    }

    /** 204 when nothing has been generated yet, so "never run" needs no inspection. */
    @GetMapping("/tests")
    public ResponseEntity<TestRunResponse> latest(@AuthenticationPrincipal OAuth2User principal,
                                                  @PathVariable Long repositoryId) {
        return tests.latest(currentUser.requireId(principal), repositoryId)
                .map(run -> ResponseEntity.ok(new TestRunResponse(
                        run.id(),
                        run.status().name(),
                        run.targetPaths(),
                        run.generated().stream().map(SuiteResponse::from).toList(),
                        run.errorMessage(),
                        run.createdAt(),
                        run.finishedAt())))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }
}
