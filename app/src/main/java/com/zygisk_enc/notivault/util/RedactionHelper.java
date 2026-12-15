package com.zygisk_enc.notivault.util;

/**
 * Pure formatting and decision logic for Notification Content Redaction (#17).
 *
 * Kept free of Android/Room dependencies so display-masking rules can be
 * shared consistently across feeds, detail views, widgets, and unit tests.
 */
public final class RedactionHelper {

    public static final int MODE_OFF = 0;
    public static final int MODE_BODY_AND_MEDIA = 1;
    public static final int MODE_ALL = 2;

    public static final String LEVEL_BODY_AND_MEDIA = "body_and_media";
    public static final String LEVEL_ALL = "all";

    private RedactionHelper() {
    }

    /**
     * Maps the user preference toggle and redaction level string into an
     * active redaction mode constant.
     */
    public static int resolveMode(boolean enabled, String level) {
        if (!enabled) {
            return MODE_OFF;
        }
        if (LEVEL_BODY_AND_MEDIA.equalsIgnoreCase(level)) {
            return MODE_BODY_AND_MEDIA;
        }
        return MODE_ALL;
    }

    public static boolean shouldRedactTitle(int mode) {
        return mode == MODE_ALL;
    }

    public static boolean shouldRedactBodyOrMedia(int mode) {
        return mode == MODE_BODY_AND_MEDIA || mode == MODE_ALL;
    }

    public static String getDisplayTitle(
            int mode,
            String actualTitle,
            String appName,
            String redactedTitleLabel,
            boolean fallbackToAppName) {
        if (shouldRedactTitle(mode)) {
            return redactedTitleLabel != null ? redactedTitleLabel : "";
        }
        if (actualTitle != null && !actualTitle.isEmpty()) {
            return actualTitle;
        }
        if (fallbackToAppName && appName != null) {
            return appName;
        }
        return "";
    }

    public static String getDisplayBody(
            int mode,
            String actualText,
            String actualBigText,
            String redactedBodyLabel,
            String redactedMediaLabel,
            boolean hasImages) {
        if (shouldRedactBodyOrMedia(mode)) {
            if (hasImages && redactedMediaLabel != null && !redactedMediaLabel.isEmpty()) {
                return redactedMediaLabel;
            }
            return redactedBodyLabel != null ? redactedBodyLabel : "";
        }
        if (actualBigText != null && !actualBigText.isEmpty()) {
            return actualBigText;
        }
        return actualText != null ? actualText : "";
    }
}
