package com.zygisk_enc.notivault.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Central decision logic for App Capture Rules.
 *
 * Supports matching plain notification content keywords as well as structured
 * metadata filter tokens such as {@code channelId:}, {@code category:},
 * {@code priority:}, {@code visibility:}, {@code flag:}, {@code ongoing:},
 * {@code clearable:}, {@code groupSummary:}, {@code tag:}, {@code shortcutId:},
 * {@code groupKey:}, {@code key:}, {@code id:}, {@code action:},
 * {@code actionsCount:}, {@code userId:}, and {@code meta:}.
 *
 * Kept free of Android/Room dependencies so every capture path can use the
 * exact same rules and the logic can be tested in isolation.
 */
public final class AppRuleDecision {

    private AppRuleDecision() {
    }

    /**
     * Immutable snapshot of notification metadata used by rule evaluation.
     */
    public static final class RuleMetadata {
        public final String channelId;
        public final String category;
        public final String priority;
        public final Integer priorityRaw;
        public final String visibility;
        public final List<String> flags;
        public final Boolean isOngoing;
        public final Boolean isClearable;
        public final Boolean isGroupSummary;
        public final String tag;
        public final String shortcutId;
        public final String groupKey;
        public final String key;
        public final Integer notificationId;
        public final Integer actionsCount;
        public final List<String> actionTitles;
        public final Integer userId;

        private RuleMetadata(Builder builder) {
            this.channelId = builder.channelId;
            this.category = builder.category;
            this.priority = builder.priority;
            this.priorityRaw = builder.priorityRaw;
            this.visibility = builder.visibility;
            this.flags = builder.flags != null
                    ? Collections.unmodifiableList(new ArrayList<>(builder.flags))
                    : Collections.emptyList();
            this.isOngoing = builder.isOngoing;
            this.isClearable = builder.isClearable;
            this.isGroupSummary = builder.isGroupSummary;
            this.tag = builder.tag;
            this.shortcutId = builder.shortcutId;
            this.groupKey = builder.groupKey;
            this.key = builder.key;
            this.notificationId = builder.notificationId;
            this.actionsCount = builder.actionsCount;
            this.actionTitles = builder.actionTitles != null
                    ? Collections.unmodifiableList(new ArrayList<>(builder.actionTitles))
                    : Collections.emptyList();
            this.userId = builder.userId;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private String channelId;
            private String category;
            private String priority;
            private Integer priorityRaw;
            private String visibility;
            private List<String> flags;
            private Boolean isOngoing;
            private Boolean isClearable;
            private Boolean isGroupSummary;
            private String tag;
            private String shortcutId;
            private String groupKey;
            private String key;
            private Integer notificationId;
            private Integer actionsCount;
            private List<String> actionTitles;
            private Integer userId;

            public Builder channelId(String channelId) { this.channelId = channelId; return this; }
            public Builder category(String category) { this.category = category; return this; }
            public Builder priority(String priority) { this.priority = priority; return this; }
            public Builder priorityRaw(Integer priorityRaw) { this.priorityRaw = priorityRaw; return this; }
            public Builder visibility(String visibility) { this.visibility = visibility; return this; }
            public Builder flags(List<String> flags) { this.flags = flags; return this; }
            public Builder isOngoing(Boolean isOngoing) { this.isOngoing = isOngoing; return this; }
            public Builder isClearable(Boolean isClearable) { this.isClearable = isClearable; return this; }
            public Builder isGroupSummary(Boolean isGroupSummary) { this.isGroupSummary = isGroupSummary; return this; }
            public Builder tag(String tag) { this.tag = tag; return this; }
            public Builder shortcutId(String shortcutId) { this.shortcutId = shortcutId; return this; }
            public Builder groupKey(String groupKey) { this.groupKey = groupKey; return this; }
            public Builder key(String key) { this.key = key; return this; }
            public Builder notificationId(Integer notificationId) { this.notificationId = notificationId; return this; }
            public Builder actionsCount(Integer actionsCount) { this.actionsCount = actionsCount; return this; }
            public Builder actionTitles(List<String> actionTitles) { this.actionTitles = actionTitles; return this; }
            public Builder userId(Integer userId) { this.userId = userId; return this; }

            public RuleMetadata build() {
                return new RuleMetadata(this);
            }
        }
    }

    /**
     * @return true when the app/content must not be captured.
     */
    public static boolean shouldSkip(boolean blockAll,
                                     boolean isRuleEnabled,
                                     String blockKeywords,
                                     String allowKeywords,
                                     String content) {
        return shouldSkip(blockAll, isRuleEnabled, blockKeywords, allowKeywords, content, null);
    }

    /**
     * Evaluates capture rules against notification content and optional system metadata.
     *
     * @return true when the app/content/metadata must not be captured.
     */
    public static boolean shouldSkip(boolean blockAll,
                                     boolean isRuleEnabled,
                                     String blockKeywords,
                                     String allowKeywords,
                                     String content,
                                     RuleMetadata metadata) {
        // A switched-off app ("Recording Disabled") must never be captured,
        // regardless of the keyword-rule state.
        if (blockAll) {
            return true;
        }

        if (!isRuleEnabled) {
            return false;
        }

        String body = content == null ? "" : content;
        if (matchesAny(body, metadata, blockKeywords)) {
            return true;
        }

        if (hasKeywords(allowKeywords)) {
            return !matchesAny(body, metadata, allowKeywords);
        }
        return false;
    }

    /**
     * Checks quickly whether any comma-separated rule string contains a recognized
     * metadata filter prefix (e.g. {@code channelId:...}, {@code flag:...}).
     */
    public static boolean hasMetadataFilters(String... ruleStrings) {
        if (ruleStrings == null) return false;
        for (String keywords : ruleStrings) {
            if (!hasKeywords(keywords)) continue;
            for (String rawToken : keywords.split(",")) {
                if (parseMetadataField(rawToken) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Appends a rule token cleanly to a comma-separated rule list without producing
     * empty segments or stray commas.
     */
    public static String appendRuleToken(String existing, String token) {
        String cleanToken = token == null ? "" : token.trim();
        if (cleanToken.isEmpty()) {
            return existing == null ? "" : existing;
        }
        String current = existing == null ? "" : existing.trim();
        if (current.isEmpty()) {
            return cleanToken;
        }
        while (current.endsWith(",")) {
            current = current.substring(0, current.length() - 1).trim();
        }
        if (current.isEmpty()) {
            return cleanToken;
        }
        return current + ", " + cleanToken;
    }

    private static boolean hasKeywords(String keywords) {
        return keywords != null && !keywords.trim().isEmpty();
    }

    private static boolean matchesAny(String content, RuleMetadata metadata, String keywords) {
        if (!hasKeywords(keywords)) {
            return false;
        }
        for (String rawToken : keywords.split(",")) {
            if (matchesSingleToken(content, metadata, rawToken)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesSingleToken(String content, RuleMetadata metadata, String rawToken) {
        if (rawToken == null) return false;
        String clean = rawToken.trim();
        if (clean.isEmpty()) return false;

        String canonicalField = parseMetadataField(clean);
        if (canonicalField != null) {
            int colonIdx = clean.indexOf(':');
            String rawValue = colonIdx >= 0 ? clean.substring(colonIdx + 1).trim() : "";
            String cleanValue = stripMatchingQuotes(rawValue);
            return matchesMetadata(metadata, canonicalField, cleanValue);
        }

        return containsWord(content, clean);
    }

    private static String parseMetadataField(String rawToken) {
        if (rawToken == null) return null;
        String clean = rawToken.trim();
        int colonIdx = clean.indexOf(':');
        if (colonIdx <= 0) return null;

        String rawKey = clean.substring(0, colonIdx).trim().toLowerCase(Locale.ROOT);
        switch (rawKey) {
            case "channel":
            case "channelid":
                return "channelId";
            case "category":
            case "cat":
                return "category";
            case "priority":
            case "prio":
                return "priority";
            case "visibility":
            case "vis":
                return "visibility";
            case "flag":
            case "flags":
                return "flag";
            case "ongoing":
            case "isongoing":
                return "ongoing";
            case "clearable":
            case "isclearable":
                return "clearable";
            case "groupsummary":
            case "isgroupsummary":
            case "summary":
                return "groupSummary";
            case "tag":
                return "tag";
            case "shortcut":
            case "shortcutid":
                return "shortcutId";
            case "group":
            case "groupkey":
                return "groupKey";
            case "key":
            case "notifkey":
                return "key";
            case "id":
            case "notificationid":
            case "notifid":
                return "notificationId";
            case "action":
            case "actions":
            case "actiontitle":
                return "action";
            case "actionscount":
                return "actionsCount";
            case "userid":
            case "user":
            case "profile":
                return "userId";
            case "meta":
            case "metadata":
                return "meta";
            default:
                return null;
        }
    }

    private static String stripMatchingQuotes(String value) {
        if (value == null || value.length() < 2) return value;
        char first = value.charAt(0);
        char last = value.charAt(value.length() - 1);
        if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
            return value.substring(1, value.length() - 1).trim();
        }
        return value;
    }

    private static boolean matchesMetadata(RuleMetadata metadata, String field, String expected) {
        if (metadata == null || expected == null || expected.isEmpty()) {
            return false;
        }
        switch (field) {
            case "channelId":
                return matchesTextValue(metadata.channelId, expected);
            case "category":
                return matchesTextValue(metadata.category, expected);
            case "priority":
                return matchesPriority(metadata, expected);
            case "visibility":
                return matchesVisibility(metadata.visibility, expected);
            case "flag":
                return matchesFlags(metadata.flags, expected);
            case "ongoing":
                return matchesBoolean(resolveOngoing(metadata), expected);
            case "clearable":
                return matchesBoolean(metadata.isClearable, expected);
            case "groupSummary":
                return matchesBoolean(resolveGroupSummary(metadata), expected);
            case "tag":
                if (metadata.tag == null) {
                    return "none".equalsIgnoreCase(expected) || "null".equalsIgnoreCase(expected);
                }
                return matchesTextValue(metadata.tag, expected);
            case "shortcutId":
                return matchesTextValue(metadata.shortcutId, expected);
            case "groupKey":
                return matchesTextValue(metadata.groupKey, expected);
            case "key":
                return matchesTextValue(metadata.key, expected);
            case "notificationId":
                return metadata.notificationId != null
                        && matchesExactOrWildcard(String.valueOf(metadata.notificationId), expected);
            case "action":
                if (matchesList(metadata.actionTitles, expected)) {
                    return true;
                }
                return isIntegerString(expected)
                        && metadata.actionsCount != null
                        && String.valueOf(metadata.actionsCount).equals(expected.trim());
            case "actionsCount":
                return metadata.actionsCount != null
                        && matchesExactOrWildcard(String.valueOf(metadata.actionsCount), expected);
            case "userId":
                return matchesUserProfile(metadata.userId, expected);
            case "meta":
                return matchesAnyMetadataField(metadata, expected);
            default:
                return false;
        }
    }

    private static Boolean resolveOngoing(RuleMetadata metadata) {
        if (metadata.isOngoing != null) return metadata.isOngoing;
        return hasFlag(metadata.flags, "FLAG_ONGOING_EVENT");
    }

    private static Boolean resolveGroupSummary(RuleMetadata metadata) {
        if (metadata.isGroupSummary != null) return metadata.isGroupSummary;
        return hasFlag(metadata.flags, "FLAG_GROUP_SUMMARY");
    }

    private static boolean hasFlag(List<String> flags, String target) {
        if (flags == null || flags.isEmpty()) return false;
        for (String f : flags) {
            if (target.equalsIgnoreCase(f)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesFlags(List<String> flags, String expected) {
        if (flags == null || flags.isEmpty()) return false;
        for (String flag : flags) {
            if (flag == null) continue;
            if (matchesTextValue(flag, expected)) {
                return true;
            }
            if (flag.regionMatches(true, 0, "FLAG_", 0, 5)) {
                String shortFlag = flag.substring(5);
                if (matchesTextValue(shortFlag, expected)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesPriority(RuleMetadata metadata, String expected) {
        String cleanExpected = expected.trim();
        if (cleanExpected.isEmpty()) return false;

        if (metadata.priorityRaw != null) {
            String rawStr = String.valueOf(metadata.priorityRaw);
            String normalizedExpected = cleanExpected.startsWith("+")
                    ? cleanExpected.substring(1)
                    : cleanExpected;
            if (isIntegerString(normalizedExpected)) {
                return rawStr.equals(normalizedExpected);
            }
        }

        if (metadata.priority == null) return false;
        if (metadata.priority.equalsIgnoreCase(cleanExpected)) {
            return true;
        }
        if (hasWildcard(cleanExpected)) {
            return matchesWildcard(metadata.priority, cleanExpected);
        }
        // Match the priority name token (e.g. "low", "high", "max", "min", "default")
        // without matching bare digits inside parentheses such as "(-1)".
        String labelOnly = metadata.priority;
        int parenIdx = labelOnly.indexOf('(');
        if (parenIdx > 0) {
            labelOnly = labelOnly.substring(0, parenIdx).trim();
        }
        return labelOnly.equalsIgnoreCase(cleanExpected);
    }

    private static boolean matchesVisibility(String visibility, String expected) {
        if (visibility == null) return false;
        String cleanExpected = expected.trim();
        if ("1".equals(cleanExpected)) cleanExpected = "Public";
        else if ("0".equals(cleanExpected)) cleanExpected = "Private";
        else if ("-1".equals(cleanExpected)) cleanExpected = "Secret";
        return matchesTextValue(visibility, cleanExpected);
    }

    private static boolean matchesUserProfile(Integer userId, String expected) {
        if (userId == null) return false;
        String clean = expected.trim().toLowerCase(Locale.ROOT);
        if ("personal".equals(clean) || "owner".equals(clean)) {
            return userId == 0;
        }
        if ("work".equals(clean) || "managed".equals(clean)) {
            return userId != 0;
        }
        return matchesExactOrWildcard(String.valueOf(userId), expected);
    }

    private static boolean matchesBoolean(Boolean actual, String expected) {
        if (actual == null) return false;
        String norm = expected.trim().toLowerCase(Locale.ROOT);
        if ("true".equals(norm) || "yes".equals(norm) || "1".equals(norm)) {
            return Boolean.TRUE.equals(actual);
        }
        if ("false".equals(norm) || "no".equals(norm) || "0".equals(norm)) {
            return Boolean.FALSE.equals(actual);
        }
        return false;
    }

    private static boolean matchesAnyMetadataField(RuleMetadata metadata, String expected) {
        return matchesTextValue(metadata.channelId, expected)
                || matchesTextValue(metadata.category, expected)
                || matchesTextValue(metadata.priority, expected)
                || matchesTextValue(metadata.visibility, expected)
                || matchesFlags(metadata.flags, expected)
                || matchesTextValue(metadata.tag, expected)
                || matchesTextValue(metadata.shortcutId, expected)
                || matchesTextValue(metadata.groupKey, expected)
                || matchesTextValue(metadata.key, expected)
                || matchesList(metadata.actionTitles, expected);
    }

    private static boolean matchesList(List<String> values, String expected) {
        if (values == null || values.isEmpty()) return false;
        for (String val : values) {
            if (matchesTextValue(val, expected)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesTextValue(String actual, String expected) {
        if (actual == null || actual.trim().isEmpty() || expected == null || expected.trim().isEmpty()) {
            return false;
        }
        String cleanExpected = expected.trim();
        if (hasWildcard(cleanExpected)) {
            return matchesWildcard(actual, cleanExpected);
        }
        return actual.equalsIgnoreCase(cleanExpected) || containsWord(actual, cleanExpected);
    }

    private static boolean matchesExactOrWildcard(String actual, String expected) {
        if (actual == null || expected == null) return false;
        String cleanExpected = expected.trim();
        if (cleanExpected.isEmpty()) return false;
        if (hasWildcard(cleanExpected)) {
            return matchesWildcard(actual, cleanExpected);
        }
        return actual.equalsIgnoreCase(cleanExpected);
    }

    private static boolean hasWildcard(String value) {
        return value.indexOf('*') >= 0 || value.indexOf('?') >= 0;
    }

    private static boolean matchesWildcard(String actual, String wildcardPattern) {
        StringBuilder regex = new StringBuilder("^");
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < wildcardPattern.length(); i++) {
            char c = wildcardPattern.charAt(i);
            if (c == '*' || c == '?') {
                if (literal.length() > 0) {
                    regex.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                regex.append(c == '*' ? ".*" : ".");
            } else {
                literal.append(c);
            }
        }
        if (literal.length() > 0) {
            regex.append(Pattern.quote(literal.toString()));
        }
        regex.append('$');
        Pattern pattern = Pattern.compile(regex.toString(),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
        return pattern.matcher(actual).matches();
    }

    private static boolean isIntegerString(String value) {
        if (value == null || value.isEmpty()) return false;
        int start = (value.charAt(0) == '-') ? 1 : 0;
        if (start >= value.length()) return false;
        for (int i = start; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return false;
            }
        }
        return true;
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
            return content.toLowerCase(Locale.ROOT).contains(cleanKeyword.toLowerCase(Locale.ROOT));
        }
    }
}
