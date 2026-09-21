package com.projectanalyser.tools;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.RepoPath;
import com.projectanalyser.code.SourceFileContent;
import com.projectanalyser.code.SymbolRecord;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Signatures without bodies.
 *
 * The cheap way to decide whether a file is worth reading. A 900-line service
 * class costs several thousand tokens to read and about eighty to outline, and
 * the outline is usually enough to tell the model which forty lines it actually
 * wanted - which it can then request by range.
 */
@Component
public class GetFileOutlineTool implements CodeTool {

    private final CodeQueryStore code;

    public GetFileOutlineTool(CodeQueryStore code) {
        this.code = code;
    }

    @Override
    public String name() {
        return "get_file_outline";
    }

    @Override
    public String description() {
        return """
                List the declarations in a file with their signatures and line ranges, without
                any bodies. Much cheaper than read_file; use it first on a large file to decide
                which lines to read.""";
    }

    @Override
    public Map<String, Object> properties() {
        return Map.of("path", Map.of("type", "string",
                "description", "Repository-relative path to the file."));
    }

    @Override
    public List<String> required() {
        return List.of("path");
    }

    @Override
    public ToolOutput execute(ToolContext context, Map<String, Object> input) {
        RepoPath path = RepoPath.of(new ToolArgs(input).requireString("path"));

        Optional<SourceFileContent> file = code.readFile(context.repositoryId(), path);
        if (file.isEmpty()) {
            return PathResolution.suggest(code, context, path, "get_file_outline");
        }
        List<SymbolRecord> symbols = code.outline(context.repositoryId(), path);

        if (symbols.isEmpty()) {
            // Not a failure. Config, markup and languages without an installed
            // grammar all legitimately have no symbols, and saying so plainly
            // stops the model retrying the same call with a different spelling.
            return ToolOutput.ok(("%s has no indexed declarations - it is %s, %d lines. "
                    + "Use read_file to see its contents.")
                    .formatted(file.get().path(),
                            file.get().language() == null ? "an unparsed file" : file.get().language(),
                            file.get().loc()));
        }

        StringBuilder out = new StringBuilder();
        out.append(file.get().path()).append("  (").append(file.get().loc()).append(" lines, ")
                .append(symbols.size()).append(" declarations)\n");
        for (SymbolRecord symbol : symbols) {
            out.append("  ").append(symbol.startLine()).append('-').append(symbol.endLine())
                    .append("  ").append(symbol.kind()).append(' ')
                    .append(symbol.signature() == null || symbol.signature().isBlank()
                            ? symbol.name()
                            : symbol.signature())
                    .append('\n');
        }
        return ToolOutput.ok(out.toString(), List.of(file.get().path() + ":1-" + file.get().loc()));
    }
}
