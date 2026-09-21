package com.projectanalyser.code.api;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.RepoPath;
import com.projectanalyser.code.SourceFileContent;
import com.projectanalyser.code.SourceFileSummary;
import com.projectanalyser.code.SymbolRecord;
import com.projectanalyser.common.error.NotFoundException;
import com.projectanalyser.repository.RepositoryService;
import com.projectanalyser.user.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Browsing the index.
 *
 * This is what makes a citation clickable: an answer says
 * {@code OwnerController.java:41-58}, the UI turns it into a link, and the link
 * comes here for the file to open at that range. Without this endpoint the
 * citations are decoration.
 *
 * Ownership is enforced by resolving the repository through
 * {@link RepositoryService#require} first, which treats someone else's
 * repository and a non-existent one identically.
 */
@RestController
@RequestMapping("/api/repos/{repositoryId}")
public class FileController {

    private final RepositoryService repositories;
    private final CodeQueryStore code;
    private final CurrentUser currentUser;

    public FileController(RepositoryService repositories,
                          CodeQueryStore code,
                          CurrentUser currentUser) {
        this.repositories = repositories;
        this.code = code;
        this.currentUser = currentUser;
    }

    public record FileSummaryResponse(
            long id, String path, String language, int loc, int sizeBytes, boolean isTest) {

        static FileSummaryResponse from(SourceFileSummary file) {
            return new FileSummaryResponse(file.id(), file.path(), file.language(),
                    file.loc(), file.sizeBytes(), file.isTest());
        }
    }

    public record FileContentResponse(
            String path, String language, int loc, boolean isTest,
            String content, List<OutlineEntry> outline) {}

    /** The symbol outline travels with the file so the viewer needs one round trip. */
    public record OutlineEntry(String kind, String name, String signature, int startLine, int endLine) {

        static OutlineEntry from(SymbolRecord symbol) {
            return new OutlineEntry(symbol.kind(), symbol.name(), symbol.signature(),
                    symbol.startLine(), symbol.endLine());
        }
    }

    @GetMapping("/tree")
    public List<FileSummaryResponse> tree(@AuthenticationPrincipal OAuth2User principal,
                                          @PathVariable Long repositoryId) {
        repositories.require(currentUser.requireId(principal), repositoryId);
        return code.listFiles(repositoryId).stream()
                .map(FileSummaryResponse::from)
                .toList();
    }

    @GetMapping("/file")
    public FileContentResponse file(@AuthenticationPrincipal OAuth2User principal,
                                    @PathVariable Long repositoryId,
                                    @RequestParam String path) {
        repositories.require(currentUser.requireId(principal), repositoryId);
        RepoPath repoPath = RepoPath.of(path);

        SourceFileContent file = code.readFile(repositoryId, repoPath)
                .orElseThrow(() -> new NotFoundException("No indexed file at " + repoPath.value()));

        return new FileContentResponse(
                file.path(), file.language(), file.loc(), file.isTest(), file.content(),
                code.outline(repositoryId, repoPath).stream().map(OutlineEntry::from).toList());
    }
}
