package com.projectanalyser.tools;

import com.projectanalyser.common.error.BadRequestException;

import java.util.Locale;
import java.util.Map;

/**
 * Typed reads out of a tool input map.
 *
 * Tool arguments arrive as whatever JSON the model produced. Even with a schema
 * attached, a number can arrive as a string, an optional field can arrive as
 * null rather than absent, and an enum can arrive in the wrong case - so every
 * access coerces and clamps rather than casting. A ClassCastException here would
 * surface to the user as a failed conversation; a coerced value surfaces as an
 * answer.
 */
final class ToolArgs {

    private final Map<String, Object> raw;

    ToolArgs(Map<String, Object> raw) {
        this.raw = raw == null ? Map.of() : raw;
    }

    String requireString(String key) {
        String value = optionalString(key, null);
        if (value == null || value.isBlank()) {
            throw new BadRequestException("Missing required argument '" + key + "'.");
        }
        return value;
    }

    String optionalString(String key, String fallback) {
        Object value = raw.get(key);
        if (value == null) {
            return fallback;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() || text.equals("null") ? fallback : text;
    }

    /** Lower-cased and checked against the allowed set, falling back rather than failing. */
    String enumeration(String key, String fallback, String... allowed) {
        String value = optionalString(key, fallback);
        String normalised = value == null ? null : value.toLowerCase(Locale.ROOT);
        for (String candidate : allowed) {
            if (candidate.equals(normalised)) {
                return candidate;
            }
        }
        return fallback;
    }

    Integer optionalInt(String key) {
        Object value = raw.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    int intOr(String key, int fallback, int min, int max) {
        Integer value = optionalInt(key);
        return value == null ? fallback : Math.clamp(value, min, max);
    }
}
