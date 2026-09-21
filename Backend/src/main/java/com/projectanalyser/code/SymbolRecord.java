package com.projectanalyser.code;

public record SymbolRecord(
        long id,
        String path,
        String kind,
        String name,
        String signature,
        int startLine,
        int endLine
) {}
