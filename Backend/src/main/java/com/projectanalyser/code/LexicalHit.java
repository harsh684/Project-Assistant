package com.projectanalyser.code;

/** One matching line from a regex or literal search over indexed file text. */
public record LexicalHit(String path, int line, String text) {}
