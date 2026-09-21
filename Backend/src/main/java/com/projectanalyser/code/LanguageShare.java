package com.projectanalyser.code;

/**
 * One language's share of a repository, as a whole percentage of its lines.
 *
 * Rounded rather than exact: this drives a label on a card, and a reader who
 * needs three decimal places of "what is this written in" is not being served
 * by this number at all.
 */
public record LanguageShare(String name, long pct) {}
