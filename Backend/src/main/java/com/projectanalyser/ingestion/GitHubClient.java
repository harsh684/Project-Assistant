package com.projectanalyser.ingestion;

import com.projectanalyser.common.error.ExternalServiceException;
import com.projectanalyser.common.error.NotFoundException;
import com.projectanalyser.repository.GitHubRepoRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class GitHubClient {

    private static final Logger log = LoggerFactory.getLogger(GitHubClient.class);

    /** Only the fields we use; the rest of GitHub's payload is ignored. */
    public record RepoMetadata(
            String description,
            String defaultBranch,
            boolean isPrivate,
            int sizeKb
    ) {}

    private record GitHubRepoPayload(
            String description,
            String default_branch,
            Boolean isPrivate,
            Integer size
    ) {}

    private final RestClient client;

    public GitHubClient(RestClient.Builder builder) {
        this.client = builder
                .baseUrl("https://api.github.com")
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .build();
    }

    /**
     * @param accessToken the user's GitHub token, or null for anonymous access.
     *                    Required for private repositories and raises the rate
     *                    limit from 60/hour to 5000/hour for public ones.
     */
    public RepoMetadata fetchMetadata(GitHubRepoRef ref, String accessToken) {
        try {
            GitHubRepoPayload payload = client.get()
                    .uri("/repos/{owner}/{name}", ref.owner(), ref.name())
                    .headers(headers -> {
                        if (accessToken != null && !accessToken.isBlank()) {
                            headers.setBearerAuth(accessToken);
                        }
                    })
                    .retrieve()
                    .onStatus(status -> status.value() == HttpStatus.NOT_FOUND.value(),
                            (request, response) -> {
                                // A private repository with no token is also a 404 from
                                // GitHub. Saying "not found or not accessible" is both
                                // accurate and avoids confirming existence.
                                throw new NotFoundException(
                                        ref.fullName() + " was not found, or is private and this account cannot see it.");
                            })
                    .onStatus(status -> status.value() == HttpStatus.FORBIDDEN.value(),
                            (request, response) -> {
                                throw new ExternalServiceException("github",
                                        "GitHub refused the request - the API rate limit may be exhausted.", null);
                            })
                    .body(GitHubRepoPayload.class);

            if (payload == null) {
                throw new ExternalServiceException("github", "GitHub returned an empty response.", null);
            }
            return new RepoMetadata(
                    payload.description(),
                    payload.default_branch() == null ? "main" : payload.default_branch(),
                    Boolean.TRUE.equals(payload.isPrivate()),
                    payload.size() == null ? 0 : payload.size());

        } catch (NotFoundException | ExternalServiceException ex) {
            throw ex;
        } catch (RestClientException ex) {
            log.warn("GitHub metadata lookup failed for {}", ref.fullName(), ex);
            throw new ExternalServiceException("github",
                    "Could not reach GitHub to look up " + ref.fullName() + ".", ex);
        }
    }
}
