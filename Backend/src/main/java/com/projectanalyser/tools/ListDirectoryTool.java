package com.projectanalyser.tools;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.RepoPath;
import com.projectanalyser.code.SourceFileSummary;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Lists what is under a directory, to a bounded depth.
 *
 * The repository map in the system prompt already names every file, so this is
 * not how the model discovers the project - it is how it checks a hunch about a
 * directory without spending a read on each file, and how it recovers when the
 * map was truncated on a large repository.
 */
@Component
public class ListDirectoryTool implements CodeTool {

    private static final int MAX_ENTRIES = 300;

    private final CodeQueryStore code;

    public ListDirectoryTool(CodeQueryStore code) {
        this.code = code;
    }

    @Override
    public String name() {
        return "list_directory";
    }

    @Override
    public String description() {
        return """
                List the indexed files and subdirectories under a directory.
                Pass an empty path for the repository root. depth=1 shows immediate children
                only; higher values descend further. Only indexed source files appear -
                binaries, vendored code and generated output were excluded at index time.""";
    }

    @Override
    public Map<String, Object> properties() {
        return Map.of(
                "path", Map.of("type", "string",
                        "description", "Directory path relative to the repository root. Empty for the root."),
                "depth", Map.of("type", "integer",
                        "description", "How many levels to descend. Default 1, maximum 4."));
    }

    @Override
    public List<String> required() {
        return List.of();
    }

    @Override
    public ToolOutput execute(ToolContext context, Map<String, Object> input) {
        ToolArgs args = new ToolArgs(input);
        String prefix = RepoPath.directory(args.optionalString("path", ""));
        int depth = args.intOr("depth", 1, 1, 4);

        List<SourceFileSummary> all = code.listFiles(context.repositoryId());

        // Directories are derived from paths rather than stored: source_files has
        // no directory rows, and inferring them costs one pass over a list that is
        // already in memory.
        TreeSet<String> directories = new TreeSet<>();
        TreeMap<String, SourceFileSummary> files = new TreeMap<>();

        for (SourceFileSummary file : all) {
            if (!file.path().startsWith(prefix)) {
                continue;
            }
            String relative = file.path().substring(prefix.length());
            String[] segments = relative.split("/");

            if (segments.length <= depth) {
                files.put(relative, file);
            } else {
                directories.add(String.join("/", List.of(segments).subList(0, depth)) + "/");
            }
        }

        if (directories.isEmpty() && files.isEmpty()) {
            return ToolOutput.failed(("Nothing indexed under '%s'. Check the path with list_directory on its "
                    + "parent, or use search_code to find the area you want.")
                    .formatted(prefix.isEmpty() ? "/" : prefix));
        }

        StringBuilder out = new StringBuilder();
        out.append(prefix.isEmpty() ? "repository root" : prefix).append('\n');

        int printed = 0;
        for (String directory : directories) {
            if (printed++ >= MAX_ENTRIES) {
                break;
            }
            out.append("  ").append(directory).append('\n');
        }
        for (Map.Entry<String, SourceFileSummary> entry : files.entrySet()) {
            if (printed++ >= MAX_ENTRIES) {
                break;
            }
            SourceFileSummary file = entry.getValue();
            out.append("  ").append(entry.getKey())
                    .append("  (").append(file.loc()).append(" lines")
                    .append(file.isTest() ? ", test" : "").append(")\n");
        }
        int total = directories.size() + files.size();
        if (total > MAX_ENTRIES) {
            out.append("  ... ").append(total - MAX_ENTRIES)
                    .append(" more - narrow the path or lower the depth\n");
        }
        return ToolOutput.ok(out.toString());
    }

    @Override
    public String summarise(Map<String, Object> input) {
        String path = new ToolArgs(input).optionalString("path", "");
        return path.isEmpty() ? "repository root" : path;
    }
}
