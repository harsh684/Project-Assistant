package com.projectanalyser.ingestion;

import com.projectanalyser.ingestion.parser.ParsedFile;
import com.projectanalyser.ingestion.parser.ParsedSymbol;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Builds the structural summary that goes into Claude's system prompt.
 *
 * This is the single most important artefact the indexer produces. It lets the
 * model see the whole project's shape - every file, every declaration - for a
 * few thousand tokens, so it can decide what to open rather than guessing from
 * whatever similarity search happened to return.
 *
 * It is also the block that gets prompt-cached, so it must be byte-stable across
 * turns: files are emitted in sorted order, never in filesystem order.
 */
@Component
public class RepoMapBuilder {

    public record RepoMap(String text, int estimatedTokens, boolean truncated) {}

    private final IngestionProperties properties;

    public RepoMapBuilder(IngestionProperties properties) {
        this.properties = properties;
    }

    public RepoMap build(String fullName, Map<String, ParsedFile> parsedByPath) {
        StringBuilder out = new StringBuilder(64 * 1024);
        out.append("# Repository map: ").append(fullName).append('\n')
                .append("# Signatures only - use read_file to see bodies.\n\n");

        List<String> paths = parsedByPath.keySet().stream().sorted().toList();
        int budgetChars = properties.repoMapTokenBudget() * 4;
        boolean truncated = false;

        for (String path : paths) {
            ParsedFile parsed = parsedByPath.get(path);
            StringBuilder entry = new StringBuilder();
            entry.append(path).append('\n');

            List<ParsedSymbol> symbols = parsed.symbols().stream()
                    .sorted(Comparator.comparingInt(ParsedSymbol::startLine))
                    .toList();
            for (ParsedSymbol symbol : symbols) {
                entry.append("    ").append(symbol.kind()).append(' ')
                        .append(symbol.signature() == null || symbol.signature().isBlank()
                                ? symbol.name()
                                : symbol.signature())
                        .append("  :").append(symbol.startLine()).append('\n');
            }

            if (out.length() + entry.length() > budgetChars) {
                // Past budget: keep listing paths so the model still knows the file
                // exists and can open it, but drop the signatures.
                truncated = true;
                out.append(path).append('\n');
                continue;
            }
            out.append(entry);
        }

        String text = out.toString();
        return new RepoMap(text, text.length() / 4, truncated);
    }
}
