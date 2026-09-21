package com.projectanalyser.code;

public record SourceFileContent(
        long id,
        String path,
        String language,
        int loc,
        boolean isTest,
        String content
) {}
