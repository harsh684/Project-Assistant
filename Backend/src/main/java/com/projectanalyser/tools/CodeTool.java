package com.projectanalyser.tools;

import java.util.List;
import java.util.Map;

/**
 * One capability exposed to Claude.
 *
 * The six implementations mirror Architecture.md S8. They are the reason this is
 * an agent rather than a retrieval-augmented prompt: similarity search returns
 * what looks like the answer, while a tool loop lets the model follow an import
 * to the file that actually contains it.
 *
 * Contract for implementations:
 * <ul>
 *   <li>validate the path through {@link com.projectanalyser.code.RepoPath} before
 *       it reaches a query;</li>
 *   <li>scope every query by {@code context.repositoryId()};</li>
 *   <li>return {@link ToolOutput#failed} for anything the model could fix, and
 *       throw only for a genuine server fault.</li>
 * </ul>
 */
public interface CodeTool {

    /** Must match the name in the tool schema sent to the API. */
    String name();

    /**
     * Written for the model. This is prompt text, and it is inside the cached
     * prefix, so it must be worth its tokens and must not change per request.
     */
    String description();

    /** JSON Schema {@code properties}, one entry per argument. */
    Map<String, Object> properties();

    List<String> required();

    ToolOutput execute(ToolContext context, Map<String, Object> input);

    /**
     * A short human phrase for the live tool trace in the UI - "owner search",
     * "OwnerController.java". Showing what the agent is doing while it does it is
     * the cheapest trust-building feature available; users believe an answer they
     * watched being derived.
     */
    default String summarise(Map<String, Object> input) {
        ToolArgs args = new ToolArgs(input);
        String path = args.optionalString("path", null);
        if (path != null) {
            return path;
        }
        String query = args.optionalString("query", null);
        if (query != null) {
            return query;
        }
        return args.optionalString("name", "");
    }
}
