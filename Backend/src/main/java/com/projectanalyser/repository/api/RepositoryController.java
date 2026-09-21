package com.projectanalyser.repository.api;

import com.projectanalyser.code.LanguageShare;
import com.projectanalyser.code.LanguageStatsStore;
import com.projectanalyser.jobs.JobProgressBroker;
import com.projectanalyser.jobs.JobService;
import com.projectanalyser.repository.RepositoryService;
import com.projectanalyser.repository.SourceRepository;
import com.projectanalyser.user.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/repos")
public class RepositoryController {

    private final RepositoryService repositories;
    private final JobService jobs;
    private final JobProgressBroker broker;
    private final CurrentUser currentUser;
    private final LanguageStatsStore languageStats;

    public RepositoryController(RepositoryService repositories,
                                JobService jobs,
                                JobProgressBroker broker,
                                CurrentUser currentUser,
                                LanguageStatsStore languageStats) {
        this.repositories = repositories;
        this.jobs = jobs;
        this.broker = broker;
        this.currentUser = currentUser;
        this.languageStats = languageStats;
    }

    @PostMapping
    public ResponseEntity<RepositoryResponse> add(@AuthenticationPrincipal OAuth2User principal,
                                                  @Valid @RequestBody AddRepositoryRequest request,
                                                  UriComponentsBuilder uriBuilder) {
        SourceRepository created = repositories.add(currentUser.requireId(principal), request.url());
        return ResponseEntity
                .created(uriBuilder.path("/api/repos/{id}").build(created.getId()))
                .body(RepositoryResponse.from(created));
    }

    @GetMapping
    public List<RepositoryResponse> list(@AuthenticationPrincipal OAuth2User principal) {
        List<SourceRepository> owned = repositories.list(currentUser.requireId(principal));

        // One grouped query for the whole page rather than one per card.
        Map<Long, List<LanguageShare>> languages = languageStats.forRepositories(
                owned.stream().map(SourceRepository::getId).toList());

        return owned.stream()
                .map(repository -> RepositoryResponse.from(
                        repository, languages.getOrDefault(repository.getId(), List.of())))
                .toList();
    }

    @GetMapping("/{id}")
    public RepositoryResponse get(@AuthenticationPrincipal OAuth2User principal,
                                  @PathVariable Long id) {
        SourceRepository repository = repositories.require(currentUser.requireId(principal), id);
        return RepositoryResponse.from(repository,
                languageStats.forRepositories(List.of(id)).getOrDefault(id, List.of()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal OAuth2User principal, @PathVariable Long id) {
        repositories.delete(currentUser.requireId(principal), id);
    }

    @PostMapping("/{id}/reindex")
    public JobResponse reindex(@AuthenticationPrincipal OAuth2User principal, @PathVariable Long id) {
        return JobResponse.from(repositories.reindex(currentUser.requireId(principal), id));
    }

    @GetMapping("/{id}/jobs")
    public List<JobResponse> jobsFor(@AuthenticationPrincipal OAuth2User principal,
                                     @PathVariable Long id) {
        repositories.require(currentUser.requireId(principal), id);
        return jobs.forRepository(id).stream().map(JobResponse::from).toList();
    }

    /**
     * Live indexing progress.
     *
     * Ownership is checked before subscribing, so the stream cannot be used to
     * observe someone else's repository.
     */
    @GetMapping(value = "/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@AuthenticationPrincipal OAuth2User principal, @PathVariable Long id) {
        repositories.require(currentUser.requireId(principal), id);
        return broker.subscribe(id);
    }
}
