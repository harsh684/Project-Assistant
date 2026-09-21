package com.projectanalyser.analysis;

import com.projectanalyser.common.error.ExternalServiceException;
import com.projectanalyser.ingestion.parser.ToolboxProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Runs the static analysis tools, which live in the sidecar.
 *
 * The tools are CLIs with their own runtimes (Architecture.md ADR-4), so they
 * are in the container and the file contents come to them. The contents are
 * already in Postgres, so nothing is read from disk here.
 */
@Component
public class ToolboxAnalysisClient {

    private static final Logger log = LoggerFactory.getLogger(ToolboxAnalysisClient.class);

    /** One file as the sidecar wants it. */
    public record AnalyseFile(String path, String language, String content) {}

    record AnalyseRequest(List<AnalyseFile> files, int timeoutSeconds) {}

    /**
     * @param complexity highest cyclomatic complexity per path, which feeds
     *                   hot-file selection as well as the maintainability score
     * @param toolsFailed tool name to reason. Surfaced rather than logged: a
     *                    report missing its security scanner is a different
     *                    artefact from one where the scanner found nothing, and
     *                    a reader cannot tell those apart unless told
     */
    public record AnalyseResponse(
            List<RawFinding> findings,
            Map<String, Integer> complexity,
            List<String> toolsRun,
            Map<String, String> toolsFailed,
            long durationMs,
            boolean truncated
    ) {
        public static AnalyseResponse empty() {
            return new AnalyseResponse(List.of(), Map.of(), List.of(), Map.of(), 0, false);
        }
    }

    public record RawFinding(
            String tool,
            String path,
            int line,
            String severity,
            String category,
            String title,
            String description,
            String suggestion
    ) {}

    private final RestClient client;
    private final AnalysisProperties properties;

    public ToolboxAnalysisClient(RestClient.Builder builder,
                                 ToolboxProperties toolbox,
                                 AnalysisProperties properties) {
        this.properties = properties;
        this.client = builder
                .baseUrl(toolbox.baseUrl())
                // HTTP/1.1, for the same reason the parser client pins it: the
                // JDK client defaults to HTTP/2, and over plaintext that means
                // an h2c upgrade uvicorn does not support, which loses the
                // request body rather than the connection.
                .requestFactory(requestFactory())
                .build();
    }

    /**
     * @return the findings, or an empty result when the sidecar is unreachable.
     *         Analysis degrades to whatever the other passes produced rather
     *         than failing outright - but the caller is told, so the run can say
     *         its deterministic pass did not happen.
     */
    public AnalyseResponse analyse(List<AnalyseFile> files) {
        if (files.isEmpty()) {
            return AnalyseResponse.empty();
        }
        long startedNanos = System.nanoTime();
        try {
            AnalyseResponse response = client.post()
                    .uri("/analyse")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new AnalyseRequest(files, (int) properties.toolTimeout().toSeconds()))
                    .retrieve()
                    .body(AnalyseResponse.class);

            if (response == null) {
                throw new ExternalServiceException("toolbox", "Empty response from /analyse", null);
            }
            log.info("Static analysis: {} findings from {} in {} ms{}",
                    response.findings().size(), response.toolsRun(), response.durationMs(),
                    response.toolsFailed().isEmpty() ? "" : " (failed: " + response.toolsFailed() + ")");
            return response;

        } catch (RestClientException ex) {
            log.warn("Toolbox /analyse failed after {} ms - continuing without the deterministic pass",
                    (System.nanoTime() - startedNanos) / 1_000_000, ex);
            return new AnalyseResponse(List.of(), Map.of(), List.of(),
                    Map.of("toolbox", describe(ex)), 0, false);
        }
    }

    private JdkClientHttpRequestFactory requestFactory() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build());
        // Analysis is minutes of subprocess work, not the seconds a parse takes,
        // so the parser's timeout would cut every run short.
        factory.setReadTimeout(properties.requestTimeout());
        return factory;
    }

    private static String describe(Exception ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }

    /** Exposed for the health endpoint and diagnostics. */
    public Duration requestTimeout() {
        return properties.requestTimeout();
    }
}
