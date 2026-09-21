package com.projectanalyser.chat;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.SourceFileSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CitationExtractorTest {

    private static final long REPO = 1L;

    private CodeQueryStore code;
    private CitationExtractor extractor;

    @BeforeEach
    void setUp() {
        code = mock(CodeQueryStore.class);
        extractor = new CitationExtractor(code);
        when(code.listFiles(anyLong())).thenReturn(List.of(
                file(10, "src/main/java/org/example/owner/OwnerController.java", 200),
                file(11, "src/main/java/org/example/owner/OwnerRepository.java", 60),
                file(12, "src/main/java/org/example/vet/VetController.java", 90),
                file(13, "src/test/java/org/example/owner/OwnerControllerTests.java", 120),
                // Deliberately duplicated filename: index.ts appears twice, so a
                // bare mention of it must not resolve to either one.
                file(14, "web/app/index.ts", 40),
                file(15, "web/admin/index.ts", 45)));
    }

    @Test
    @DisplayName("extracts a full path with a line range")
    void fullPathRange() {
        List<Citation> citations = extractor.extract(REPO,
                "The handler is in src/main/java/org/example/owner/OwnerController.java:41-58.",
                List.of());

        assertThat(citations).containsExactly(
                new Citation("src/main/java/org/example/owner/OwnerController.java", 41, 58));
    }

    @Test
    @DisplayName("resolves a bare filename when it is unique in the repository")
    void bareFilename() {
        List<Citation> citations = extractor.extract(REPO,
                "See OwnerRepository.java:21 for the query.", List.of());

        assertThat(citations).containsExactly(
                new Citation("src/main/java/org/example/owner/OwnerRepository.java", 21, 21));
    }

    @Test
    @DisplayName("refuses to guess when a filename is ambiguous")
    void ambiguousFilenameIsDropped() {
        // Two files named index.ts. Picking one at random would produce a link
        // that opens the wrong file while looking exactly like evidence.
        assertThat(extractor.extract(REPO, "Wired up in index.ts:12.", List.of())).isEmpty();
    }

    @Test
    @DisplayName("drops a citation to a file that is not in this repository")
    void fabricatedPathIsDropped() {
        assertThat(extractor.extract(REPO,
                "Configured in src/main/java/org/example/NotReal.java:10-20.", List.of()))
                .isEmpty();
    }

    @Test
    @DisplayName("clamps a line number past the end of the file instead of dropping it")
    void clampsOverrunningLines() {
        // OwnerRepository.java is 60 lines. A citation to line 400 is a miscount,
        // not a fabrication - opening near the end beats a dead link.
        List<Citation> citations = extractor.extract(REPO,
                "OwnerRepository.java:400-420 does the lookup.", List.of());

        assertThat(citations).containsExactly(
                new Citation("src/main/java/org/example/owner/OwnerRepository.java", 60, 60));
    }

    @Test
    @DisplayName("ordinary prose containing a colon and a number is not a citation")
    void ignoresProse() {
        assertThat(extractor.extract(REPO, "Step 2: 45 owners are loaded eagerly.", List.of()))
                .isEmpty();
    }

    @Test
    @DisplayName("tool ranges keep an answer linkable when the model forgot to cite")
    void fallsBackToToolCitations() {
        List<Citation> citations = extractor.extract(REPO,
                "The controller delegates straight to the repository.",
                List.of("src/main/java/org/example/owner/OwnerController.java:1-200"));

        assertThat(citations).hasSize(1);
        assertThat(citations.getFirst().path())
                .isEqualTo("src/main/java/org/example/owner/OwnerController.java");
    }

    @Test
    @DisplayName("an explicit citation wins over the tool range for the same file")
    void proseTakesPrecedence() {
        List<Citation> citations = extractor.extract(REPO,
                "The query is at OwnerRepository.java:21-28.",
                List.of("src/main/java/org/example/owner/OwnerRepository.java:1-60"));

        assertThat(citations.getFirst().startLine()).isEqualTo(21);
    }

    @Test
    void deduplicatesRepeatedReferences() {
        List<Citation> citations = extractor.extract(REPO,
                "VetController.java:12 calls it, and VetController.java:12 again later.", List.of());

        assertThat(citations).hasSize(1);
    }

    private static SourceFileSummary file(long id, String path, int loc) {
        return new SourceFileSummary(id, path, "java", loc, loc * 40, path.contains("/test/"));
    }
}
