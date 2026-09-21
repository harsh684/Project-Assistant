package com.projectanalyser.tools;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.RepoPath;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Walks the import graph in either direction.
 *
 * "What breaks if I change this" is an importers query, and it is the one
 * question no amount of similarity search answers, because the files that would
 * break do not resemble the file being changed - they resemble each other.
 *
 * The edges are heuristic (see IndexStore#saveImportEdges: resolution is by
 * filename suffix, not by module semantics), so the answer is stated as a lead
 * to verify rather than as a complete set. That honesty matters here more than
 * elsewhere: a confident "nothing imports this" is a much more expensive thing
 * to be wrong about than a confident "these three files do".
 */
@Component
public class GetDependenciesTool implements CodeTool {

    private static final int MAX_LISTED = 60;

    private final CodeQueryStore code;

    public GetDependenciesTool(CodeQueryStore code) {
        this.code = code;
    }

    @Override
    public String name() {
        return "get_dependencies";
    }

    @Override
    public String description() {
        return """
                List the files a file imports, or the files that import it.
                direction="imports" gives what it depends on; direction="importers" gives what
                depends on it, which is what to use for impact analysis.
                The graph is built from import statements resolved by filename, so it misses
                dynamic and aliased imports and - importantly for Java, C# and Go - it misses
                same-package references entirely, because those need no import. Treat an empty
                result as "no cross-package dependency found", not as "nothing uses this", and
                confirm with search_code before concluding anything depends on nothing.""";
    }

    @Override
    public Map<String, Object> properties() {
        return Map.of(
                "path", Map.of("type", "string",
                        "description", "Repository-relative path to the file."),
                "direction", Map.of("type", "string",
                        "enum", List.of("imports", "importers"),
                        "description", "Which way to walk the graph. Defaults to imports."));
    }

    @Override
    public List<String> required() {
        return List.of("path");
    }

    @Override
    public ToolOutput execute(ToolContext context, Map<String, Object> input) {
        ToolArgs args = new ToolArgs(input);
        RepoPath path = RepoPath.of(args.requireString("path"));
        String direction = args.enumeration("direction", "imports", "imports", "importers");

        if (code.readFile(context.repositoryId(), path).isEmpty()) {
            return PathResolution.suggest(code, context, path, "get_dependencies");
        }

        List<String> related = direction.equals("importers")
                ? code.importers(context.repositoryId(), path)
                : code.imports(context.repositoryId(), path);

        if (related.isEmpty()) {
            return ToolOutput.ok(direction.equals("importers")
                    ? ("No indexed file imports %s. This does not mean nothing uses it: classes in the "
                       + "same package need no import statement and so produce no edge, and dynamic or "
                       + "aliased imports are not resolved. Search for the symbol name with search_code "
                       + "before concluding that nothing depends on it.").formatted(path.value())
                    : ("%s imports nothing from elsewhere in this repository. Its dependencies are either "
                       + "external, or in the same package and therefore not imported.")
                            .formatted(path.value()));
        }

        StringBuilder out = new StringBuilder();
        out.append(related.size()).append(direction.equals("importers")
                        ? " file(s) importing " : " repository file(s) imported by ")
                .append(path.value()).append('\n');
        related.stream().limit(MAX_LISTED).forEach(other -> out.append("  ").append(other).append('\n'));
        if (related.size() > MAX_LISTED) {
            out.append("  ... ").append(related.size() - MAX_LISTED).append(" more\n");
        }
        return ToolOutput.ok(out.toString());
    }

    @Override
    public String summarise(Map<String, Object> input) {
        ToolArgs args = new ToolArgs(input);
        return args.optionalString("path", "")
                + " (" + args.enumeration("direction", "imports", "imports", "importers") + ")";
    }
}
