package com.projectanalyser.chat;

/**
 * A file:line range mentioned in an answer, already checked against the index.
 *
 * Citation-to-source is what makes this trustworthy rather than merely fluent
 * (Architecture.md S9.1) - and a citation that opens the wrong file is worse
 * than no citation, because it looks like evidence. So nothing becomes a
 * Citation until its path has been matched against a real indexed file.
 */
public record Citation(String path, int startLine, int endLine) {

    public static Citation of(String path, int startLine, Integer endLine) {
        int start = Math.max(1, startLine);
        int end = endLine == null ? start : Math.max(start, endLine);
        return new Citation(path, start, end);
    }

    public String label() {
        return startLine == endLine ? path + ":" + startLine : path + ":" + startLine + "-" + endLine;
    }
}
