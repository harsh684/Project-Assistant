package com.projectanalyser.ingestion.parser;

import com.projectanalyser.ingestion.ScannedFile;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the failure mode that produced an index with chunks and no symbols.
 *
 * <p>Worth its own test because of how it fails. The parser is built to degrade
 * rather than break - an unreachable sidecar falls back to window chunking - so
 * when the sidecar was reachable but rejecting every request, indexing still
 * "succeeded". There was no failed job and no error in the UI; the only symptom
 * was {@code find_symbol} returning nothing, outlines coming back empty, and a
 * repository map with no signatures in it, which reads as the model being bad at
 * its job rather than as a bug.
 *
 * <p>The cause was HTTP/2. The JDK client behind RestClient defaults to it, and
 * over plaintext http:// that means an h2c upgrade attempt that uvicorn does not
 * support - losing the request body, not the connection. So this asserts on
 * symbols specifically: a version regression would still return chunks from the
 * fallback and pass any test that only checked for a non-empty response.
 *
 * <p>Skipped when the sidecar is not running: {@code docker compose up -d toolbox}.
 */
class ToolboxSourceParserIT {

    private static final String BASE_URL =
            System.getenv().getOrDefault("TOOLBOX_URL", "http://localhost:8000");

    @BeforeAll
    static void requireSidecar() {
        try {
            RestClient.create().get().uri(BASE_URL + "/docs").retrieve().toBodilessEntity();
        } catch (RuntimeException ex) {
            Assumptions.abort("Toolbox sidecar is not reachable at " + BASE_URL);
        }
    }

    @Test
    @DisplayName("parses through the sidecar and gets real symbols, not fallback chunks")
    void returnsSymbols() {
        ToolboxSourceParser parser = new ToolboxSourceParser(
                RestClient.builder(),
                new ToolboxProperties(BASE_URL, Duration.ofSeconds(20)),
                new SlidingWindowParser());

        ParsedFile parsed = parser.parse(javaFile("""
                package org.example;

                import java.util.List;

                class OwnerController {

                    List<Owner> processFindForm(String lastName) {
                        return repository.findByLastName(lastName);
                    }
                }
                """));

        assertThat(parsed.symbols())
                .withFailMessage("The sidecar returned no symbols, so every file is silently falling "
                        + "back to window chunking. Check that the RestClient is pinned to HTTP/1.1 - "
                        + "an h2c upgrade against uvicorn drops the request body and the sidecar "
                        + "answers 422 with nothing failing loudly.")
                .isNotEmpty();

        assertThat(parsed.symbols()).extracting(ParsedSymbol::name)
                .contains("OwnerController", "processFindForm");
        assertThat(parsed.imports()).isNotEmpty();
    }

    private static ScannedFile javaFile(String content) {
        return new ScannedFile(
                Path.of("OwnerController.java"),
                "src/main/java/org/example/OwnerController.java",
                "java",
                content,
                content.split("\n").length,
                content.length(),
                "sha",
                false);
    }
}
