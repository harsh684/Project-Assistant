package com.projectanalyser.code;

/**
 * One retrieved chunk, carrying enough context to be cited without a second query.
 *
 * @param score  retriever-local score. Comparable within one retriever's result
 *               list and meaningless across retrievers, which is exactly why
 *               fusion is done on rank rather than on this number.
 */
public record ChunkHit(
        long chunkId,
        long sourceFileId,
        String path,
        String language,
        int startLine,
        int endLine,
        String content,
        String symbolName,
        double score
) {
    public ChunkHit withScore(double newScore) {
        return new ChunkHit(chunkId, sourceFileId, path, language,
                startLine, endLine, content, symbolName, newScore);
    }

    /** What a citation looks like in an answer, and what the UI turns into a link. */
    public String citation() {
        return path + ":" + startLine + "-" + endLine;
    }
}
