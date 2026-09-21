package com.projectanalyser.code;

import com.projectanalyser.common.error.BadRequestException;

import java.util.regex.Pattern;

/**
 * Translates the small glob subset the tools accept into a regex.
 *
 * Hand-rolled rather than {@code FileSystems.getDefault().getPathMatcher("glob:")}
 * because that matcher is platform-dependent: on Windows it treats {@code \} as a
 * separator and folds case, so the same tool call would match different files
 * depending on where the server happens to run. Indexed paths are always
 * forward-slashed, and matching must be too.
 */
public final class Globs {

    private static final int MAX_LENGTH = 200;

    private Globs() {
    }

    /** @return null when there is no filter, which callers read as "match everything" */
    public static Pattern compile(String glob) {
        if (glob == null || glob.isBlank()) {
            return null;
        }
        if (glob.length() > MAX_LENGTH) {
            throw new BadRequestException("That path filter is implausibly long.");
        }
        String normalised = glob.trim().replace('\\', '/');
        StringBuilder regex = new StringBuilder(normalised.length() * 2).append('^');

        for (int i = 0; i < normalised.length(); i++) {
            char c = normalised.charAt(i);
            switch (c) {
                case '*' -> {
                    boolean doubled = i + 1 < normalised.length() && normalised.charAt(i + 1) == '*';
                    if (doubled) {
                        // "**" spans separators; "**/" must also match zero directories,
                        // so that src/**/*.java finds src/Main.java as well.
                        i++;
                        if (i + 1 < normalised.length() && normalised.charAt(i + 1) == '/') {
                            i++;
                            regex.append("(?:.*/)?");
                        } else {
                            regex.append(".*");
                        }
                    } else {
                        regex.append("[^/]*");
                    }
                }
                case '?' -> regex.append("[^/]");
                case '.', '(', ')', '+', '|', '^', '$', '@', '%', '{', '}', '[', ']' ->
                        regex.append('\\').append(c);
                default -> regex.append(c);
            }
        }
        return Pattern.compile(regex.append('$').toString());
    }

    public static boolean matches(Pattern compiled, String path) {
        return compiled == null || compiled.matcher(path).matches();
    }
}
