package com.projectanalyser.tools;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.RepoPath;

import java.util.List;

/**
 * Turns "no such file" into something the model can act on.
 *
 * The commonest tool failure by a wide margin is a path that is nearly right:
 * the model saw {@code OwnerController} in an import and asked for
 * {@code OwnerController.java} without the package directories. Answering that
 * with a bare "not found" wastes a turn and frequently makes the model give up
 * on a file it was right to want. Answering with the candidates lets it correct
 * itself on the next call, which it reliably does.
 */
final class PathResolution {

    private static final int MAX_SUGGESTIONS = 5;

    private PathResolution() {
    }

    static ToolOutput suggest(CodeQueryStore code, ToolContext context, RepoPath path, String tool) {
        String fileName = path.value().substring(path.value().lastIndexOf('/') + 1);
        List<String> candidates = code.resolvePath(context.repositoryId(), fileName, MAX_SUGGESTIONS);

        if (candidates.size() == 1) {
            return ToolOutput.failed(("No file at '%s'. The repository has exactly one file with that name: "
                    + "'%s'. Call %s again with that path.")
                    .formatted(path.value(), candidates.getFirst(), tool));
        }
        if (!candidates.isEmpty()) {
            return ToolOutput.failed(("No file at '%s'. Files with that name: %s. "
                    + "Call %s again with the full path of the one you meant.")
                    .formatted(path.value(), String.join(", ", candidates), tool));
        }
        return ToolOutput.failed(("No indexed file at '%s', and no file with that name exists in this "
                + "repository. Use list_directory or search_code to find the right path - do not guess "
                + "another one.").formatted(path.value()));
    }
}
