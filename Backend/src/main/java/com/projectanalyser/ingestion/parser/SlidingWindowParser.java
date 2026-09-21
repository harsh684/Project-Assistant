package com.projectanalyser.ingestion.parser;

import com.projectanalyser.ingestion.ScannedFile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Language-agnostic fallback: fixed line windows with overlap, no symbols.
 *
 * Retrieval quality from this is meaningfully worse than AST-aware chunking -
 * windows cut through the middle of functions - but it degrades rather than
 * fails, which is the right behaviour when the sidecar is unavailable or the
 * language has no grammar installed.
 */
@Component
public class SlidingWindowParser implements SourceParser {

    private static final int WINDOW_LINES = 60;
    private static final int OVERLAP_LINES = 10;

    @Override
    public ParsedFile parse(ScannedFile file) {
        String[] lines = file.content().split("\n", -1);
        List<ParsedChunk> chunks = new ArrayList<>();

        int step = WINDOW_LINES - OVERLAP_LINES;
        for (int start = 0; start < lines.length; start += step) {
            int end = Math.min(start + WINDOW_LINES, lines.length);
            String content = String.join("\n", List.of(lines).subList(start, end));
            if (!content.isBlank()) {
                chunks.add(new ParsedChunk(content, start + 1, end, null));
            }
            if (end == lines.length) {
                break;
            }
        }
        return new ParsedFile(List.of(), chunks, List.of());
    }
}
