package com.projectanalyser.ingestion.parser;

import com.projectanalyser.ingestion.ScannedFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Parses through the tree-sitter sidecar, falling back to line windows.
 *
 * The sidecar exists because tree-sitter's JVM bindings are immature while the
 * platform must parse many languages; see Architecture.md ADR-4. It is a pure
 * function of its input and holds no state, so it can be restarted or scaled
 * freely.
 */
@Component
@Primary
public class ToolboxSourceParser implements SourceParser {

    private static final Logger log = LoggerFactory.getLogger(ToolboxSourceParser.class);

    record ParseRequest(String language, String path, String content) {}

    record ParseResponse(
            List<ParsedSymbol> symbols,
            List<ParsedChunk> chunks,
            List<String> imports
    ) {}

    private final RestClient client;
    private final SlidingWindowParser fallback;
    /** Logged once, not once per file, so a sidecar outage does not flood the log. */
    private final AtomicBoolean degraded = new AtomicBoolean(false);

    public ToolboxSourceParser(RestClient.Builder builder,
                               ToolboxProperties properties,
                               SlidingWindowParser fallback) {
        this.client = builder
                .baseUrl(properties.baseUrl())
                // HTTP/1.1, pinned deliberately.
                //
                // The JDK HttpClient behind RestClient defaults to HTTP/2, which
                // over plaintext http:// means attempting an h2c upgrade. uvicorn
                // does not support h2c, and the request body is lost in the failed
                // negotiation: the sidecar replies 422 "field required: body" and
                // every file silently falls back to window chunking. The symptom
                // is an index with plenty of chunks and zero symbols - no error,
                // no failed job, just find_symbol and every outline coming back
                // empty for reasons nothing reports.
                //
                // It does not show up against Voyage or Anthropic because those
                // are HTTPS, where ALPN negotiates the version properly before any
                // body is written.
                .requestFactory(new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()))
                .build();
        this.fallback = fallback;
    }

    @Override
    public ParsedFile parse(ScannedFile file) {
        try {
            ParseResponse response = client.post()
                    .uri("/parse")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ParseRequest(file.language(), file.relativePath(), file.content()))
                    .retrieve()
                    .body(ParseResponse.class);

            if (response == null || response.chunks() == null || response.chunks().isEmpty()) {
                // The grammar is not installed, or the file produced nothing
                // useful. Windows are better than no chunks at all.
                return fallback.parse(file);
            }
            if (degraded.compareAndSet(true, false)) {
                log.info("Toolbox sidecar is responding again; resuming AST-aware parsing");
            }
            return new ParsedFile(
                    response.symbols() == null ? List.of() : response.symbols(),
                    response.chunks(),
                    response.imports() == null ? List.of() : response.imports());

        } catch (RestClientException ex) {
            if (degraded.compareAndSet(false, true)) {
                log.warn("Toolbox sidecar unavailable - falling back to window chunking. "
                        + "Retrieval quality will be reduced until it returns.", ex);
            }
            return fallback.parse(file);
        } catch (RuntimeException ex) {
            log.warn("Parsing {} failed; falling back to window chunking", file.relativePath(), ex);
            return fallback.parse(file);
        }
    }
}
