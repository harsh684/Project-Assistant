package com.projectanalyser.retrieval;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pulls the identifier-shaped words out of a question.
 *
 * This is what feeds the symbolic retriever. It is deliberately a heuristic and
 * not a model call: the signal wanted here - "does this question name a thing
 * that exists in the code" - is answered far better by looking the candidates up
 * in the symbols table than by asking an LLM to guess, and looking them up is
 * free and instant. A word that is not a symbol simply returns no rows.
 */
public final class QueryTerms {

    /** Backticked or quoted spans are an explicit signal the user meant a literal. */
    private static final Pattern QUOTED = Pattern.compile("[`\"']([A-Za-z_][A-Za-z0-9_.]{1,80})[`\"']");

    private static final Pattern WORD = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{2,60}");

    /** camelCase, PascalCase, snake_case and SCREAMING_CASE all look like code. */
    private static final Pattern CODE_SHAPED =
            Pattern.compile("(?:[a-z0-9]+[A-Z]|[A-Z][a-z]+[A-Z]|[A-Z]{2,}|\\w+_\\w+)\\w*");

    /**
     * Prose that happens to be code-shaped often enough to pollute the candidate
     * list. Short, because over-filtering costs a real retrieval and the symbols
     * lookup discards non-matches for free anyway.
     */
    private static final Set<String> NOISE = Set.of(
            "the", "and", "for", "how", "does", "what", "where", "when", "why", "who",
            "this", "that", "with", "from", "into", "end", "work", "works", "working",
            "code", "file", "files", "function", "method", "class", "classes", "used",
            "use", "uses", "using", "there", "here", "which", "would", "could", "should",
            "about", "between", "across", "repository", "repo", "project", "explain");

    private QueryTerms() {
    }

    /**
     * @return candidate symbol names, most explicit first, capped so a rambling
     *         question cannot turn into a hundred-name IN clause
     */
    public static List<String> identifiers(String question, int limit) {
        Set<String> found = new LinkedHashSet<>();

        Matcher quoted = QUOTED.matcher(question);
        while (quoted.find()) {
            // A quoted "Owner.findByLastName" names the member, not the qualifier.
            String value = quoted.group(1);
            int dot = value.lastIndexOf('.');
            found.add(dot < 0 ? value : value.substring(dot + 1));
        }

        Matcher word = WORD.matcher(question);
        while (word.find()) {
            String value = word.group();
            if (NOISE.contains(value.toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (CODE_SHAPED.matcher(value).matches()) {
                found.add(value);
            }
        }
        return found.stream().limit(limit).toList();
    }

    /**
     * The longest literal that every match of a regex must contain, used to
     * narrow a lexical scan in the database before it reaches Java.
     *
     * <p><strong>Soundness is the whole point.</strong> The caller uses this to
     * exclude files from the scan, so a literal that is not genuinely required
     * does not make the search slower - it makes it wrong, dropping real matches
     * with nothing to indicate any were missed. Everything below therefore errs
     * towards returning null:
     *
     * <ul>
     *   <li>a top-level alternation requires nothing at all - {@code a|b} matches
     *       text containing neither {@code a} nor {@code b} as a whole - so it
     *       abandons narrowing entirely;</li>
     *   <li>{@code ?}, {@code *} and {@code {n,m}} can make the preceding
     *       character optional, so it is dropped from the run;</li>
     *   <li>literals inside a group are ignored. {@code (abc)} does require
     *       "abc", but {@code (abc|xyz)} and {@code (abc)?} do not, and telling
     *       those apart needs a real parser for a case that buys little.</li>
     * </ul>
     *
     * @return a substring every match must contain, or null to scan unnarrowed
     */
    public static String longestLiteral(String regex) {
        StringBuilder current = new StringBuilder();
        String best = "";
        int groupDepth = 0;
        boolean inCharacterClass = false;

        for (int i = 0; i < regex.length(); i++) {
            char c = regex.charAt(i);

            if (inCharacterClass) {
                if (c == '\\') {
                    i++;
                } else if (c == ']') {
                    inCharacterClass = false;
                }
                continue;
            }

            switch (c) {
                // An escaped character is a literal, but decoding each escape is
                // not worth it for a hint; end the run and move on.
                case '\\' -> {
                    i++;
                    best = flush(best, current);
                }
                case '[' -> {
                    inCharacterClass = true;
                    best = flush(best, current);
                }
                case '(' -> {
                    groupDepth++;
                    best = flush(best, current);
                }
                case ')' -> {
                    groupDepth = Math.max(0, groupDepth - 1);
                    best = flush(best, current);
                }
                case '|' -> {
                    if (groupDepth == 0) {
                        return null;
                    }
                    best = flush(best, current);
                }
                // '+' keeps its character - a+ still requires one a - while '?',
                // '*' and '{' can all reduce it to zero occurrences.
                case '?', '*', '{' -> {
                    dropLast(current);
                    best = flush(best, current);
                }
                case '+', '.', '^', '$', '}' -> best = flush(best, current);
                default -> {
                    if (groupDepth == 0) {
                        current.append(c);
                    } else {
                        best = flush(best, current);
                    }
                }
            }
        }
        best = flush(best, current);

        // One or two characters exclude nothing and still cost a full-column scan.
        return best.length() >= 3 ? best : null;
    }

    private static void dropLast(StringBuilder current) {
        if (!current.isEmpty()) {
            current.setLength(current.length() - 1);
        }
    }

    private static String flush(String best, StringBuilder candidate) {
        String result = candidate.length() > best.length() ? candidate.toString() : best;
        candidate.setLength(0);
        return result;
    }
}
