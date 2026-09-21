package com.projectanalyser.tools;

import com.projectanalyser.code.CodeQueryStore;
import com.projectanalyser.code.SymbolRecord;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Finds where something is declared.
 *
 * The declaration of a symbol is the one place similarity search is worst at
 * reaching: a method name appears once in its own signature and thirty times at
 * call sites, and every one of those call sites looks like a better embedding
 * match because it sits next to more context. A table lookup gets it right every
 * time for a fraction of the cost.
 */
@Component
public class FindSymbolTool implements CodeTool {

    private static final int MAX_RESULTS = 25;

    private final CodeQueryStore code;

    public FindSymbolTool(CodeQueryStore code) {
        this.code = code;
    }

    @Override
    public String name() {
        return "find_symbol";
    }

    @Override
    public String description() {
        return """
                Find where a class, function, method or interface is declared.
                Returns the file and line of each declaration with its signature. Matches the
                exact name first, then names containing it. Use this rather than search_code
                when you know what something is called and want its definition.""";
    }

    @Override
    public Map<String, Object> properties() {
        return Map.of(
                "name", Map.of("type", "string",
                        "description", "The symbol name, e.g. OwnerController or findByLastName."),
                "kind", Map.of("type", "string",
                        "description", "Optional filter such as class, interface, function, method."));
    }

    @Override
    public List<String> required() {
        return List.of("name");
    }

    @Override
    public ToolOutput execute(ToolContext context, Map<String, Object> input) {
        ToolArgs args = new ToolArgs(input);
        String symbolName = args.requireString("name");
        String kind = args.optionalString("kind", null);

        List<SymbolRecord> matches = code.findSymbols(context.repositoryId(), symbolName, kind, MAX_RESULTS);

        if (matches.isEmpty() && kind != null) {
            // A wrong kind filter is far likelier than a missing symbol: the model
            // guesses "function" for what tree-sitter called "method". Retry once
            // without the filter before reporting nothing.
            matches = code.findSymbols(context.repositoryId(), symbolName, null, MAX_RESULTS);
            if (!matches.isEmpty()) {
                return ToolOutput.ok(render(symbolName, matches,
                        "no '" + kind + "' declarations; showing all kinds"), citations(matches));
            }
        }
        if (matches.isEmpty()) {
            return ToolOutput.failed(("No declaration of '%s' is indexed. It may come from a dependency "
                    + "rather than this repository, or the file may be in a language without a parser. "
                    + "Try search_code with mode=\"regex\" to find where the name is used.")
                    .formatted(symbolName));
        }
        return ToolOutput.ok(render(symbolName, matches, null), citations(matches));
    }

    private static String render(String symbolName, List<SymbolRecord> matches, String note) {
        StringBuilder out = new StringBuilder();
        out.append(matches.size()).append(" declaration(s) of '").append(symbolName).append('\'');
        if (note != null) {
            out.append(" - ").append(note);
        }
        out.append('\n');

        for (SymbolRecord symbol : matches) {
            out.append("  ").append(symbol.path()).append(':').append(symbol.startLine())
                    .append('-').append(symbol.endLine())
                    .append("  ").append(symbol.kind()).append(' ')
                    .append(symbol.signature() == null || symbol.signature().isBlank()
                            ? symbol.name()
                            : symbol.signature())
                    .append('\n');
        }
        return out.toString();
    }

    private static List<String> citations(List<SymbolRecord> matches) {
        return matches.stream()
                .map(symbol -> symbol.path() + ":" + symbol.startLine() + "-" + symbol.endLine())
                .toList();
    }

    @Override
    public String summarise(Map<String, Object> input) {
        return new ToolArgs(input).optionalString("name", "");
    }
}
