package com.projectanalyser.ingestion.parser;

public record ParsedSymbol(
        String kind,
        String name,
        String signature,
        int startLine,
        int endLine
) {}
