package com.projectanalyser.ingestion.parser;

import java.util.List;

/**
 * @param imports module specifiers as written in the source. Resolving them to
 *                files happens later, once every path in the repository is known.
 */
public record ParsedFile(
        List<ParsedSymbol> symbols,
        List<ParsedChunk> chunks,
        List<String> imports
) {
    public static ParsedFile empty() {
        return new ParsedFile(List.of(), List.of(), List.of());
    }
}
