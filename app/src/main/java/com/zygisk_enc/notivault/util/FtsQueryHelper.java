package com.zygisk_enc.notivault.util;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sanitizes free-text user queries into safe SQLite FTS4 MATCH prefix expressions.
 */
public final class FtsQueryHelper {

    // Match contiguous Unicode letter/digit runs (mirrors FTS4 unicode61 tokenization)
    private static final Pattern WORD_PATTERN = Pattern.compile("[\\p{L}\\p{N}_]+");

    private FtsQueryHelper() {}

    /**
     * Converts a raw user search string into a safe FTS4 prefix query such as
     * {@code "payment"* "alert"*} or returns {@code null} when no searchable token exists.
     */
    public static String buildPrefixMatchQuery(String rawQuery) {
        if (rawQuery == null) return null;
        String trimmed = rawQuery.trim();
        if (trimmed.isEmpty()) return null;

        Set<String> uniqueTokens = new LinkedHashSet<>();
        Matcher matcher = WORD_PATTERN.matcher(trimmed.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String token = matcher.group();
            if (!token.isEmpty()) {
                uniqueTokens.add(token);
            }
        }
        if (uniqueTokens.isEmpty()) {
            return null;
        }

        List<String> clauses = new ArrayList<>(uniqueTokens.size());
        for (String token : uniqueTokens) {
            // Double-quoting prevents reserved FTS keywords (AND/OR/NOT/NEAR) from acting as operators
            clauses.add("\"" + token + "\"*");
        }
        return String.join(" ", clauses);
    }
}
