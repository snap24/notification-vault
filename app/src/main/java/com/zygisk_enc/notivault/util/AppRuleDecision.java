package com.zygisk_enc.notivault.util;

import java.util.regex.Pattern;

/**
 * Central decision logic for App Capture Rules.
 *
 * Kept free of Android/Room dependencies so every capture path can use the
 * exact same rules and the logic can be tested in isolation.
 */
public final class AppRuleDecision {

    private AppRuleDecision() {
    }

    /**
     * @return true when the app/content must not be captured.
     */
    public static boolean shouldSkip(boolean blockAll,
                                     boolean isRuleEnabled,
                                     String blockKeywords,
                                     String allowKeywords,
                                     String content) {
        // A switched-off app ("Recording Disabled") must never be captured,
        // regardless of the keyword-rule state. blockAll used to be nested in
        // an `else if (rule.isRuleEnabled)` branch, which made it unreachable
        // for apps disabled from the switch (they are saved with isRuleEnabled=true).
        if (blockAll) {
            return true;
        }

        if (!isRuleEnabled) {
            return false;
        }

        String body = content == null ? "" : content;
        if (matchesAny(body, blockKeywords)) {
            return true;
        }

        if (hasKeywords(allowKeywords)) {
            return !matchesAny(body, allowKeywords);
        }
        return false;
    }

    private static boolean hasKeywords(String keywords) {
        return keywords != null && !keywords.trim().isEmpty();
    }

    private static boolean matchesAny(String content, String keywords) {
        if (!hasKeywords(keywords)) {
            return false;
        }
        for (String word : keywords.split(",")) {
            if (containsWord(content, word)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsWord(String content, String keyword) {
        if (content == null || keyword == null) return false;
        String cleanKeyword = keyword.trim();
        if (cleanKeyword.isEmpty()) return false;
        try {
            String regex = "(?i)(^|[\\s\\p{Punct}])" + Pattern.quote(cleanKeyword) + "([\\s\\p{Punct}]|$)";
            Pattern pattern = Pattern.compile(regex, Pattern.UNICODE_CHARACTER_CLASS | Pattern.CASE_INSENSITIVE);
            return pattern.matcher(content).find();
        } catch (Exception e) {
            return content.toLowerCase().contains(cleanKeyword.toLowerCase());
        }
    }
}
