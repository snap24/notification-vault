package com.zygisk_enc.notivault.util;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import androidx.preference.PreferenceManager;

public class PreferenceUtil {

    private static final String KEY_AUTO_DELETE_DAYS = "auto_delete_days";
    private static final String KEY_AUTO_DELETE_MODE = "auto_delete_mode";
    private static final String KEY_AUTO_DELETE_PACKAGES = "auto_delete_packages";
    private static final String KEY_AUTO_DELETE_APP_RULES = "auto_delete_app_rules";
    private static final String KEY_CAPTURE_ENABLED = "capture_enabled";
    private static final String KEY_LAST_AUTO_DELETE = "last_auto_delete_time";
    public static final String KEY_ACTIVE_PROFILE_MODE = "active_profile_mode"; // -1 = All, 0 = Personal, 1 = Work (legacy), >1 = exact userId
    public static final String KEY_PROFILE_SWITCH_MODES = "profile_switch_enabled_modes";
    public static final String KEY_CAPTURE_EXTENDED_METADATA = "capture_extended_metadata";
    public static final String KEY_BUNDLING_ENABLED = "bundling_enabled";
    private static final String KEY_BUNDLING_DEFAULT_ALL = "bundling_default_all";
    private static final String KEY_BUNDLING_EXCLUDED_PACKAGES = "bundling_excluded_packages";
    private static final String KEY_BUNDLING_INCLUDED_PACKAGES = "bundling_included_packages";
    private static final String KEY_BUNDLING_CONFIG_VERSION = "bundling_config_version";
    private static final Object BUNDLING_PREF_LOCK = new Object();

    public static final String KEY_MEDIA_CAPTURE_ENABLED = "media_capture_enabled";
    public static final String KEY_MEDIA_CAPTURE_DEFAULT_ALL = "media_capture_default_all";
    public static final String KEY_MEDIA_CAPTURE_EXCLUDED_PACKAGES = "media_capture_excluded_packages";
    public static final String KEY_MEDIA_CAPTURE_INCLUDED_PACKAGES = "media_capture_included_packages";

    public static final String KEY_DUPLICATE_STACKING_ENABLED = "duplicate_stacking_enabled";
    public static final String KEY_DUPLICATE_STACKING_DEFAULT_ALL = "duplicate_stacking_default_all";
    public static final String KEY_DUPLICATE_STACKING_EXCLUDED_PACKAGES = "duplicate_stacking_excluded_packages";
    public static final String KEY_DUPLICATE_STACKING_INCLUDED_PACKAGES = "duplicate_stacking_included_packages";

    private static final class PackageRuleSpec {
        final String keyEnabled;
        final String keyDefaultAll;
        final String keyExcluded;
        final String keyIncluded;
        final Object lock = new Object();

        PackageRuleSpec(String keyEnabled, String keyDefaultAll, String keyExcluded, String keyIncluded) {
            this.keyEnabled = keyEnabled;
            this.keyDefaultAll = keyDefaultAll;
            this.keyExcluded = keyExcluded;
            this.keyIncluded = keyIncluded;
        }
    }

    private static final PackageRuleSpec MEDIA_CAPTURE_SPEC = new PackageRuleSpec(
            KEY_MEDIA_CAPTURE_ENABLED,
            KEY_MEDIA_CAPTURE_DEFAULT_ALL,
            KEY_MEDIA_CAPTURE_EXCLUDED_PACKAGES,
            KEY_MEDIA_CAPTURE_INCLUDED_PACKAGES
    );

    private static final PackageRuleSpec DUPLICATE_STACKING_SPEC = new PackageRuleSpec(
            KEY_DUPLICATE_STACKING_ENABLED,
            KEY_DUPLICATE_STACKING_DEFAULT_ALL,
            KEY_DUPLICATE_STACKING_EXCLUDED_PACKAGES,
            KEY_DUPLICATE_STACKING_INCLUDED_PACKAGES
    );

    // Encryption toggle key
    private static final String KEY_ENCRYPTION_ENABLED = "encryption_enabled";
    public static final String KEY_QUICK_ACCESS_NOTIFICATION = "quick_access_notification_enabled";
    public static final String KEY_REDACT_CONTENT = "redact_notification_content";
    public static final String KEY_REDACT_CONTENT_LEVEL = "redact_content_level";
    public static final String KEY_SHOW_REDACT_DOCK_BUTTON = "show_redact_dock_button";
    public static final String KEY_DOCK_ORB_FACE = "dock_orb_active_face";
    public static final int DOCK_ORB_FACE_PROFILE = 0;
    public static final int DOCK_ORB_FACE_REDACTION = 1;

    public static int getDockOrbActiveFace(Context context) {
        if (context == null) return DOCK_ORB_FACE_PROFILE;
        int face = PreferenceManager.getDefaultSharedPreferences(context)
                .getInt(KEY_DOCK_ORB_FACE, DOCK_ORB_FACE_PROFILE);
        return face == DOCK_ORB_FACE_REDACTION ? DOCK_ORB_FACE_REDACTION : DOCK_ORB_FACE_PROFILE;
    }

    public static void setDockOrbActiveFace(Context context, int face) {
        if (context == null) return;
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putInt(KEY_DOCK_ORB_FACE, face).apply();
    }

    public static boolean isContentRedactionEnabled(Context context) {
        if (context == null) return false;
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(KEY_REDACT_CONTENT, false);
    }

    public static void setContentRedactionEnabled(Context context, boolean enabled) {
        if (context == null) return;
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putBoolean(KEY_REDACT_CONTENT, enabled).apply();
    }

    public static boolean isShowRedactDockButtonEnabled(Context context) {
        if (context == null) return true;
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(KEY_SHOW_REDACT_DOCK_BUTTON, true);
    }

    public static String getContentRedactionLevel(Context context) {
        if (context == null) return RedactionHelper.LEVEL_ALL;
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getString(KEY_REDACT_CONTENT_LEVEL, RedactionHelper.LEVEL_ALL);
    }

    public static int getContentRedactionMode(Context context) {
        return RedactionHelper.resolveMode(
                isContentRedactionEnabled(context),
                getContentRedactionLevel(context));
    }

    public static boolean isQuickAccessNotificationEnabled(Context context) {
        if (context == null) return false;
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(KEY_QUICK_ACCESS_NOTIFICATION, false);
    }

    public static void setQuickAccessNotificationEnabled(Context context, boolean enabled) {
        if (context == null) return;
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putBoolean(KEY_QUICK_ACCESS_NOTIFICATION, enabled).apply();
    }

    public static boolean isExtendedMetadataEnabled(Context context) {
        if (context == null) return false;
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(KEY_CAPTURE_EXTENDED_METADATA, false);
    }

    public static void setExtendedMetadataEnabled(Context context, boolean enabled) {
        if (context == null) return;
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putBoolean(KEY_CAPTURE_EXTENDED_METADATA, enabled).apply();
    }

    public static int getActiveProfileMode(Context context) {
        if (context == null) return 0;
        int raw = PreferenceManager.getDefaultSharedPreferences(context)
                .getInt(KEY_ACTIVE_PROFILE_MODE, 0);
        int primaryWorkId = ProfileUtil.getPrimaryNonPersonalUserId(context);
        return normalizeProfileMode(raw, primaryWorkId);
    }

    public static void setActiveProfileMode(Context context, int mode) {
        if (context == null) return;
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putInt(KEY_ACTIVE_PROFILE_MODE, mode).commit();
    }

    public static int normalizeProfileMode(int rawMode, int primaryWorkUserId) {
        if (rawMode == ProfileUtil.MODE_WORK_LEGACY && primaryWorkUserId > 1) {
            return primaryWorkUserId;
        }
        return rawMode;
    }

    @androidx.annotation.NonNull
    public static java.util.List<Integer> parseProfileModesString(@androidx.annotation.Nullable String raw) {
        java.util.List<Integer> parsed = new java.util.ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return parsed;
        }
        String[] parts = raw.split(",");
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) continue;
            try {
                int val = Integer.parseInt(trimmed);
                if (!parsed.contains(val)) {
                    parsed.add(val);
                }
            } catch (NumberFormatException ignored) {}
        }
        return parsed;
    }

    @androidx.annotation.NonNull
    public static String formatProfileModesString(@androidx.annotation.Nullable java.util.List<Integer> modes) {
        if (modes == null || modes.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Integer mode : modes) {
            if (mode == null) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(mode);
        }
        return sb.toString();
    }

    @androidx.annotation.NonNull
    public static java.util.List<Integer> resolveEnabledProfileModes(
            @androidx.annotation.Nullable String rawPref,
            @androidx.annotation.NonNull java.util.List<Integer> availableModes,
            int primaryWorkUserId) {
        if (availableModes.isEmpty()) {
            return java.util.Collections.singletonList(ProfileUtil.MODE_PERSONAL);
        }
        if (rawPref == null) {
            return new java.util.ArrayList<>(availableModes);
        }
        java.util.Set<Integer> savedSet = new java.util.HashSet<>();
        for (Integer m : parseProfileModesString(rawPref)) {
            savedSet.add(normalizeProfileMode(m, primaryWorkUserId));
        }
        java.util.List<Integer> resolved = new java.util.ArrayList<>();
        for (Integer avail : availableModes) {
            if (savedSet.contains(avail)) {
                resolved.add(avail);
            }
        }
        if (resolved.isEmpty()) {
            return new java.util.ArrayList<>(availableModes);
        }
        return resolved;
    }

    public static int computeNextProfileMode(
            int currentMode,
            @androidx.annotation.NonNull java.util.List<Integer> enabledModes,
            int primaryWorkUserId) {
        if (enabledModes.isEmpty()) {
            return ProfileUtil.MODE_PERSONAL;
        }
        int normalizedCurrent = normalizeProfileMode(currentMode, primaryWorkUserId);
        int idx = enabledModes.indexOf(normalizedCurrent);
        if (idx < 0) {
            return enabledModes.get(0);
        }
        return enabledModes.get((idx + 1) % enabledModes.size());
    }

    @androidx.annotation.NonNull
    public static java.util.List<Integer> getEnabledProfileSwitchModes(Context context) {
        if (context == null) {
            return java.util.Collections.singletonList(ProfileUtil.MODE_PERSONAL);
        }
        java.util.List<ProfileUtil.ProfileOption> options = ProfileUtil.getSwitchableProfiles(context);
        java.util.List<Integer> availableModes = new java.util.ArrayList<>(options.size());
        for (ProfileUtil.ProfileOption opt : options) {
            availableModes.add(opt.mode);
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String raw = prefs.contains(KEY_PROFILE_SWITCH_MODES)
                ? prefs.getString(KEY_PROFILE_SWITCH_MODES, "")
                : null;
        int primaryWorkId = ProfileUtil.getPrimaryNonPersonalUserId(context);
        return resolveEnabledProfileModes(raw, availableModes, primaryWorkId);
    }

    public static void setEnabledProfileSwitchModes(Context context, @androidx.annotation.NonNull java.util.List<Integer> modes) {
        if (context == null || modes.isEmpty()) return;
        java.util.List<ProfileUtil.ProfileOption> options = ProfileUtil.getSwitchableProfiles(context);
        java.util.Set<Integer> requested = new java.util.HashSet<>(modes);
        java.util.List<Integer> canonical = new java.util.ArrayList<>();
        for (ProfileUtil.ProfileOption opt : options) {
            if (requested.contains(opt.mode)) {
                canonical.add(opt.mode);
            }
        }
        if (canonical.isEmpty() && !options.isEmpty()) {
            canonical.add(options.get(0).mode);
        }
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit()
                .putString(KEY_PROFILE_SWITCH_MODES, formatProfileModesString(canonical))
                .apply();
    }

    public static int getNextProfileMode(Context context) {
        if (context == null) return ProfileUtil.MODE_PERSONAL;
        java.util.List<Integer> enabledModes = getEnabledProfileSwitchModes(context);
        int current = getActiveProfileMode(context);
        int primaryWorkId = ProfileUtil.getPrimaryNonPersonalUserId(context);
        return computeNextProfileMode(current, enabledModes, primaryWorkId);
    }

    public static int getGlobalAutoDeleteDays(Context context) {
        return getAutoDeleteDays(context);
    }

    public static void setGlobalAutoDeleteDays(Context context, int days) {
        setAutoDeleteDays(context, days);
    }

    public static int getAutoDeleteDays(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String val = prefs.getString(KEY_AUTO_DELETE_DAYS, "0");
        try {
            return Integer.parseInt(val);
        } catch (Exception e) {
            return 0;
        }
    }

    public static void setAutoDeleteDays(Context context, int days) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putString(KEY_AUTO_DELETE_DAYS, String.valueOf(days)).apply();
    }

    public static java.util.Map<String, Integer> getAppAutoDeleteRules(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        java.util.Map<String, Integer> rules = new java.util.HashMap<>();
        String json = prefs.getString(KEY_AUTO_DELETE_APP_RULES, null);
        if (json != null && !json.trim().isEmpty()) {
            try {
                org.json.JSONObject obj = new org.json.JSONObject(json);
                java.util.Iterator<String> keys = obj.keys();
                while (keys.hasNext()) {
                    String pkg = keys.next();
                    rules.put(pkg, obj.getInt(pkg));
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return rules;
    }

    public static void setAppAutoDeleteRules(Context context, java.util.Map<String, Integer> rules) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        org.json.JSONObject obj = new org.json.JSONObject();
        if (rules != null) {
            for (java.util.Map.Entry<String, Integer> entry : rules.entrySet()) {
                try {
                    obj.put(entry.getKey(), entry.getValue());
                } catch (Exception ignored) {}
            }
        }
        prefs.edit().putString(KEY_AUTO_DELETE_APP_RULES, obj.toString()).apply();
    }

    @androidx.annotation.NonNull
    public static String makeAutoDeleteRuleKey(@androidx.annotation.NonNull String packageName, int userId) {
        return (userId != 0) ? (packageName + "#" + userId) : packageName;
    }

    @androidx.annotation.NonNull
    public static String extractPackageFromRuleKey(@androidx.annotation.NonNull String ruleKey) {
        int sep = ruleKey.indexOf('#');
        return (sep > 0) ? ruleKey.substring(0, sep) : ruleKey;
    }

    public static int extractUserIdFromRuleKey(@androidx.annotation.NonNull String ruleKey) {
        int sep = ruleKey.indexOf('#');
        if (sep <= 0 || sep + 1 >= ruleKey.length()) return 0;
        try {
            return Integer.parseInt(ruleKey.substring(sep + 1));
        } catch (Exception e) {
            return 0;
        }
    }

    public static void setAppAutoDeleteRule(Context context, String packageName, Integer days) {
        setAppAutoDeleteRule(context, packageName, 0, days);
    }

    public static void setAppAutoDeleteRule(Context context, String packageName, int userId, Integer days) {
        if (packageName == null || packageName.isEmpty()) return;
        java.util.Map<String, Integer> rules = getAppAutoDeleteRules(context);
        String key = makeAutoDeleteRuleKey(packageName, userId);
        if (days == null) {
            rules.remove(key);
        } else {
            rules.put(key, days);
        }
        setAppAutoDeleteRules(context, rules);
    }

    public static Integer getAppAutoDeleteRule(Context context, String packageName) {
        return getAppAutoDeleteRule(context, packageName, 0);
    }

    public static Integer getAppAutoDeleteRule(Context context, String packageName, int userId) {
        if (packageName == null || packageName.isEmpty()) return null;
        java.util.Map<String, Integer> rules = getAppAutoDeleteRules(context);
        return rules.get(makeAutoDeleteRuleKey(packageName, userId));
    }

    public static String getAutoDeleteMode(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getString(KEY_AUTO_DELETE_MODE, "all");
    }

    public static void setAutoDeleteMode(Context context, String mode) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putString(KEY_AUTO_DELETE_MODE, mode).apply();
    }

    public static java.util.Set<String> getAutoDeletePackages(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getStringSet(KEY_AUTO_DELETE_PACKAGES, new java.util.HashSet<>());
    }

    public static void setAutoDeletePackages(Context context, java.util.Set<String> packages) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putStringSet(KEY_AUTO_DELETE_PACKAGES, packages).apply();
    }

    private static final String KEY_SHOW_READ_UNREAD = "show_read_unread_status";

    public static boolean isShowReadUnreadEnabled(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(KEY_SHOW_READ_UNREAD, false);
    }

    public static void setShowReadUnreadEnabled(Context context, boolean enabled) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putBoolean(KEY_SHOW_READ_UNREAD, enabled).apply();
    }

    public static boolean isCaptureEnabled(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(KEY_CAPTURE_ENABLED, true);
    }

    public static void setCaptureEnabled(Context context, boolean enabled) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putBoolean(KEY_CAPTURE_ENABLED, enabled).apply();
    }

    public static void setTileServiceEnabled(Context context, boolean enabled) {
        ComponentName componentName = new ComponentName(context, "com.zygisk_enc.notivault.service.NotiVaultTileService");
        context.getPackageManager().setComponentEnabledSetting(
            componentName,
            enabled ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP
        );
    }

    public static long getLastAutoDeleteTime(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getLong(KEY_LAST_AUTO_DELETE, 0L);
    }

    public static void setLastAutoDeleteTime(Context context, long timestamp) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putLong(KEY_LAST_AUTO_DELETE, timestamp).apply();
    }

    // ── Cloud Backup Preferences ────────────────────────────────────────────

    public static String getCloudBackupUri(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getString("cloud_backup_uri", null);
    }

    public static void setCloudBackupUri(Context context, String uriString) {
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putString("cloud_backup_uri", uriString).apply();
    }

    public static String getCloudBackupPassword(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getString("cloud_backup_password", null);
    }

    public static void setCloudBackupPassword(Context context, String password) {
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putString("cloud_backup_password", password).apply();
    }

    /** Returns schedule interval in hours, or 0 if disabled. */
    public static int getCloudBackupIntervalHours(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getInt("cloud_backup_interval_hours", 0);
    }

    public static void setCloudBackupIntervalHours(Context context, int hours) {
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putInt("cloud_backup_interval_hours", hours).apply();
    }

    public static long getCloudBackupLastRun(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getLong("cloud_backup_last_run", 0L);
    }

    public static boolean getCloudBackupIncludeMedia(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean("cloud_backup_include_media", false);
    }

    public static void setCloudBackupIncludeMedia(Context context, boolean include) {
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putBoolean("cloud_backup_include_media", include).apply();
    }

    public static boolean isCloudBackupSingleFile(Context context) {
        if (context == null) return false;
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean("cloud_backup_single_file", false);
    }

    public static void setCloudBackupSingleFile(Context context, boolean singleFile) {
        if (context == null) return;
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putBoolean("cloud_backup_single_file", singleFile).apply();
    }

    // ── Widget Feed Filter Preferences ──────────────────────────────────────

    public static String getWidgetFeedPackage(Context context, int appWidgetId) {
        boolean hasWorkProfile = ProfileUtil.hasWorkProfile(context);
        int profileMode = hasWorkProfile ? getActiveProfileMode(context) : 0;
        return getWidgetFeedPackage(context, appWidgetId, profileMode);
    }

    public static String getWidgetFeedPackage(Context context, int appWidgetId, int profileMode) {
        if (context == null) return null;
        boolean hasWorkProfile = ProfileUtil.hasWorkProfile(context);
        int targetMode = (!hasWorkProfile && profileMode < 0) ? 0 : profileMode;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String key = "widget_feed_filter_pkg_" + targetMode + "_" + appWidgetId;
        String val = prefs.getString(key, null);
        if (val == null && targetMode > 1) {
            val = prefs.getString("widget_feed_filter_pkg_1_" + appWidgetId, null);
        }
        if (val == null && targetMode == 0) {
            val = prefs.getString("widget_feed_filter_pkg_" + appWidgetId, null);
            if (val == null && !hasWorkProfile) {
                val = prefs.getString("widget_feed_filter_pkg_-1_" + appWidgetId, null);
            }
        }
        return val;
    }

    public static void setWidgetFeedPackage(Context context, int appWidgetId, String packageName) {
        boolean hasWorkProfile = ProfileUtil.hasWorkProfile(context);
        int profileMode = hasWorkProfile ? getActiveProfileMode(context) : 0;
        setWidgetFeedPackage(context, appWidgetId, packageName, profileMode);
    }

    public static void setWidgetFeedPackage(Context context, int appWidgetId, String packageName, int profileMode) {
        if (context == null) return;
        boolean hasWorkProfile = ProfileUtil.hasWorkProfile(context);
        int targetMode = (!hasWorkProfile && profileMode < 0) ? 0 : profileMode;
        String key = "widget_feed_filter_pkg_" + targetMode + "_" + appWidgetId;
        PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putString(key, packageName).commit();
    }

    public static boolean isAccessibilityServiceEnabled(Context context) {
        if (context == null) return false;
        String expectedPackage = context.getPackageName();
        String expectedClass = "com.zygisk_enc.notivault.service.ToastRecorderService";

        String enabledServicesSetting = android.provider.Settings.Secure.getString(
                context.getContentResolver(), android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabledServicesSetting == null) return false;

        android.text.TextUtils.SimpleStringSplitter colonSplitter = new android.text.TextUtils.SimpleStringSplitter(':');
        colonSplitter.setString(enabledServicesSetting);
        while (colonSplitter.hasNext()) {
            String componentNameString = colonSplitter.next();
            ComponentName cn = ComponentName.unflattenFromString(componentNameString);
            if (cn != null && cn.getPackageName().equals(expectedPackage)
                    && cn.getClassName().equals(expectedClass)) {
                return true;
            }
        }
        return false;
    }

    public static void openAccessibilitySettings(Context context) {
        if (context == null) return;
        try {
            android.content.Intent intent = new android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Exception e) {
            try {
                android.content.Intent fallback = new android.content.Intent(android.provider.Settings.ACTION_SETTINGS);
                fallback.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(fallback);
            } catch (Exception ignored) {}
        }
    }

    // ── Notification Bundling Preferences ─────────────────────────────────────

    public static boolean isBundlingEnabled(Context context) {
        if (context == null) return true;
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(KEY_BUNDLING_ENABLED, true);
    }

    public static void setBundlingEnabled(Context context, boolean enabled) {
        if (context == null) return;
        synchronized (BUNDLING_PREF_LOCK) {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            long nextVersion = prefs.getLong(KEY_BUNDLING_CONFIG_VERSION, 0L) + 1L;
            prefs.edit()
                    .putBoolean(KEY_BUNDLING_ENABLED, enabled)
                    .putLong(KEY_BUNDLING_CONFIG_VERSION, nextVersion)
                    .apply();
        }
    }

    public static boolean isBundlingDefaultAll(Context context) {
        if (context == null) return true;
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(KEY_BUNDLING_DEFAULT_ALL, true);
    }

    public static java.util.Set<String> getBundlingExcludedPackages(Context context) {
        synchronized (BUNDLING_PREF_LOCK) {
            return readPackageSet(context, KEY_BUNDLING_EXCLUDED_PACKAGES);
        }
    }

    public static java.util.Set<String> getBundlingIncludedPackages(Context context) {
        synchronized (BUNDLING_PREF_LOCK) {
            return readPackageSet(context, KEY_BUNDLING_INCLUDED_PACKAGES);
        }
    }

    /**
     * Returns true when bundling is active globally and allowed for the given package.
     */
    public static boolean isBundlingEnabledForApp(Context context, String packageName) {
        if (context == null || packageName == null || packageName.isEmpty()) return false;
        synchronized (BUNDLING_PREF_LOCK) {
            if (!isBundlingEnabled(context)) return false;
            if (isBundlingDefaultAll(context)) {
                return !readPackageSet(context, KEY_BUNDLING_EXCLUDED_PACKAGES).contains(packageName);
            }
            return readPackageSet(context, KEY_BUNDLING_INCLUDED_PACKAGES).contains(packageName);
        }
    }

    /**
     * Returns the per-app bundling rule independent of the global master switch,
     * for displaying per-app toggle states in UI.
     */
    public static boolean isAppBundlingAllowedByRule(Context context, String packageName) {
        if (context == null || packageName == null || packageName.isEmpty()) return false;
        synchronized (BUNDLING_PREF_LOCK) {
            if (isBundlingDefaultAll(context)) {
                return !readPackageSet(context, KEY_BUNDLING_EXCLUDED_PACKAGES).contains(packageName);
            }
            return readPackageSet(context, KEY_BUNDLING_INCLUDED_PACKAGES).contains(packageName);
        }
    }

    public static void setAppBundlingEnabled(Context context, String packageName, boolean enabled) {
        if (context == null || packageName == null || packageName.isEmpty()) return;
        synchronized (BUNDLING_PREF_LOCK) {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            boolean defaultAll = prefs.getBoolean(KEY_BUNDLING_DEFAULT_ALL, true);
            long nextVersion = prefs.getLong(KEY_BUNDLING_CONFIG_VERSION, 0L) + 1L;
            if (defaultAll) {
                java.util.Set<String> excluded = readPackageSet(context, KEY_BUNDLING_EXCLUDED_PACKAGES);
                if (enabled) {
                    excluded.remove(packageName);
                } else {
                    excluded.add(packageName);
                }
                prefs.edit()
                        .putString(KEY_BUNDLING_EXCLUDED_PACKAGES, serializePackageSet(excluded))
                        .putLong(KEY_BUNDLING_CONFIG_VERSION, nextVersion)
                        .apply();
            } else {
                java.util.Set<String> included = readPackageSet(context, KEY_BUNDLING_INCLUDED_PACKAGES);
                if (enabled) {
                    included.add(packageName);
                } else {
                    included.remove(packageName);
                }
                prefs.edit()
                        .putString(KEY_BUNDLING_INCLUDED_PACKAGES, serializePackageSet(included))
                        .putLong(KEY_BUNDLING_CONFIG_VERSION, nextVersion)
                        .apply();
            }
        }
    }

    public static void resetAllBundlingEnabled(Context context) {
        if (context == null) return;
        synchronized (BUNDLING_PREF_LOCK) {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            long nextVersion = prefs.getLong(KEY_BUNDLING_CONFIG_VERSION, 0L) + 1L;
            prefs.edit()
                    .putBoolean(KEY_BUNDLING_ENABLED, true)
                    .putBoolean(KEY_BUNDLING_DEFAULT_ALL, true)
                    .putString(KEY_BUNDLING_EXCLUDED_PACKAGES, "[]")
                    .putString(KEY_BUNDLING_INCLUDED_PACKAGES, "[]")
                    .putLong(KEY_BUNDLING_CONFIG_VERSION, nextVersion)
                    .apply();
        }
    }

    public static void setAllBundlingDisabledPerApp(Context context) {
        if (context == null) return;
        synchronized (BUNDLING_PREF_LOCK) {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            long nextVersion = prefs.getLong(KEY_BUNDLING_CONFIG_VERSION, 0L) + 1L;
            prefs.edit()
                    .putBoolean(KEY_BUNDLING_DEFAULT_ALL, false)
                    .putString(KEY_BUNDLING_EXCLUDED_PACKAGES, "[]")
                    .putString(KEY_BUNDLING_INCLUDED_PACKAGES, "[]")
                    .putLong(KEY_BUNDLING_CONFIG_VERSION, nextVersion)
                    .apply();
        }
    }

    public static long getBundlingConfigVersion(Context context) {
        if (context == null) return 0L;
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getLong(KEY_BUNDLING_CONFIG_VERSION, 0L);
    }

    public static void bumpBundlingConfigVersion(Context context) {
        if (context == null) return;
        synchronized (BUNDLING_PREF_LOCK) {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            long nextVersion = prefs.getLong(KEY_BUNDLING_CONFIG_VERSION, 0L) + 1L;
            prefs.edit().putLong(KEY_BUNDLING_CONFIG_VERSION, nextVersion).apply();
        }
    }

    /**
     * Pure evaluation helper for global + default-all/exclude/include package rules.
     */
    public static boolean isPackageAllowedByRule(boolean globalEnabled, boolean defaultAll,
                                                 java.util.Set<String> excludedPackages,
                                                 java.util.Set<String> includedPackages,
                                                 String packageName) {
        if (!globalEnabled || packageName == null || packageName.isEmpty()) return false;
        return isPackageAllowedByPerAppRule(defaultAll, excludedPackages, includedPackages, packageName);
    }

    /**
     * Pure evaluation helper for per-app rule membership independent of the global master switch.
     */
    public static boolean isPackageAllowedByPerAppRule(boolean defaultAll,
                                                       java.util.Set<String> excludedPackages,
                                                       java.util.Set<String> includedPackages,
                                                       String packageName) {
        if (packageName == null || packageName.isEmpty()) return false;
        if (defaultAll) {
            return excludedPackages == null || !excludedPackages.contains(packageName);
        }
        return includedPackages != null && includedPackages.contains(packageName);
    }

    private static boolean isRuleEnabled(Context context, PackageRuleSpec spec) {
        if (context == null) return true;
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(spec.keyEnabled, true);
    }

    private static void setRuleEnabled(Context context, PackageRuleSpec spec, boolean enabled) {
        if (context == null) return;
        synchronized (spec.lock) {
            PreferenceManager.getDefaultSharedPreferences(context)
                    .edit()
                    .putBoolean(spec.keyEnabled, enabled)
                    .apply();
        }
    }

    private static boolean isRuleDefaultAll(Context context, PackageRuleSpec spec) {
        if (context == null) return true;
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(spec.keyDefaultAll, true);
    }

    private static java.util.Set<String> getRuleExcludedPackages(Context context, PackageRuleSpec spec) {
        synchronized (spec.lock) {
            return readPackageSet(context, spec.keyExcluded);
        }
    }

    private static java.util.Set<String> getRuleIncludedPackages(Context context, PackageRuleSpec spec) {
        synchronized (spec.lock) {
            return readPackageSet(context, spec.keyIncluded);
        }
    }

    private static boolean isRuleEnabledForApp(Context context, PackageRuleSpec spec, String packageName) {
        if (context == null || packageName == null || packageName.isEmpty()) return false;
        synchronized (spec.lock) {
            boolean globalEnabled = isRuleEnabled(context, spec);
            if (!globalEnabled) return false;
            boolean defaultAll = isRuleDefaultAll(context, spec);
            return isPackageAllowedByPerAppRule(
                    defaultAll,
                    defaultAll ? readPackageSet(context, spec.keyExcluded) : null,
                    !defaultAll ? readPackageSet(context, spec.keyIncluded) : null,
                    packageName
            );
        }
    }

    private static boolean isAppRuleAllowedByRule(Context context, PackageRuleSpec spec, String packageName) {
        if (context == null || packageName == null || packageName.isEmpty()) return false;
        synchronized (spec.lock) {
            boolean defaultAll = isRuleDefaultAll(context, spec);
            return isPackageAllowedByPerAppRule(
                    defaultAll,
                    defaultAll ? readPackageSet(context, spec.keyExcluded) : null,
                    !defaultAll ? readPackageSet(context, spec.keyIncluded) : null,
                    packageName
            );
        }
    }

    private static void setAppRuleEnabled(Context context, PackageRuleSpec spec, String packageName, boolean enabled) {
        if (context == null || packageName == null || packageName.isEmpty()) return;
        synchronized (spec.lock) {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            boolean defaultAll = prefs.getBoolean(spec.keyDefaultAll, true);
            if (defaultAll) {
                java.util.Set<String> excluded = readPackageSet(context, spec.keyExcluded);
                if (enabled) {
                    excluded.remove(packageName);
                } else {
                    excluded.add(packageName);
                }
                prefs.edit()
                        .putString(spec.keyExcluded, serializePackageSet(excluded))
                        .apply();
            } else {
                java.util.Set<String> included = readPackageSet(context, spec.keyIncluded);
                if (enabled) {
                    included.add(packageName);
                } else {
                    included.remove(packageName);
                }
                prefs.edit()
                        .putString(spec.keyIncluded, serializePackageSet(included))
                        .apply();
            }
        }
    }

    private static void resetAllRuleEnabled(Context context, PackageRuleSpec spec) {
        if (context == null) return;
        synchronized (spec.lock) {
            PreferenceManager.getDefaultSharedPreferences(context)
                    .edit()
                    .putBoolean(spec.keyEnabled, true)
                    .putBoolean(spec.keyDefaultAll, true)
                    .putString(spec.keyExcluded, "[]")
                    .putString(spec.keyIncluded, "[]")
                    .apply();
        }
    }

    private static void setAllRuleDisabledPerApp(Context context, PackageRuleSpec spec) {
        if (context == null) return;
        synchronized (spec.lock) {
            PreferenceManager.getDefaultSharedPreferences(context)
                    .edit()
                    .putBoolean(spec.keyDefaultAll, false)
                    .putString(spec.keyExcluded, "[]")
                    .putString(spec.keyIncluded, "[]")
                    .apply();
        }
    }

    public static boolean isMediaCaptureEnabled(Context context) {
        return isRuleEnabled(context, MEDIA_CAPTURE_SPEC);
    }

    public static void setMediaCaptureEnabled(Context context, boolean enabled) {
        setRuleEnabled(context, MEDIA_CAPTURE_SPEC, enabled);
    }

    public static boolean isMediaCaptureDefaultAll(Context context) {
        return isRuleDefaultAll(context, MEDIA_CAPTURE_SPEC);
    }

    public static java.util.Set<String> getMediaCaptureExcludedPackages(Context context) {
        return getRuleExcludedPackages(context, MEDIA_CAPTURE_SPEC);
    }

    public static java.util.Set<String> getMediaCaptureIncludedPackages(Context context) {
        return getRuleIncludedPackages(context, MEDIA_CAPTURE_SPEC);
    }

    /**
     * Returns true when media capture is enabled globally and allowed for the given package.
     */
    public static boolean isMediaCaptureEnabledForApp(Context context, String packageName) {
        return isRuleEnabledForApp(context, MEDIA_CAPTURE_SPEC, packageName);
    }

    /**
     * Returns the per-app media capture rule independent of the global master toggle.
     */
    public static boolean isAppMediaCaptureAllowedByRule(Context context, String packageName) {
        return isAppRuleAllowedByRule(context, MEDIA_CAPTURE_SPEC, packageName);
    }

    public static void setAppMediaCaptureEnabled(Context context, String packageName, boolean enabled) {
        setAppRuleEnabled(context, MEDIA_CAPTURE_SPEC, packageName, enabled);
    }

    public static void resetAllMediaCaptureEnabled(Context context) {
        resetAllRuleEnabled(context, MEDIA_CAPTURE_SPEC);
    }

    public static void setAllMediaCaptureDisabledPerApp(Context context) {
        setAllRuleDisabledPerApp(context, MEDIA_CAPTURE_SPEC);
    }

    public static boolean isDuplicateStackingEnabled(Context context) {
        return isRuleEnabled(context, DUPLICATE_STACKING_SPEC);
    }

    public static void setDuplicateStackingEnabled(Context context, boolean enabled) {
        setRuleEnabled(context, DUPLICATE_STACKING_SPEC, enabled);
    }

    public static boolean isDuplicateStackingDefaultAll(Context context) {
        return isRuleDefaultAll(context, DUPLICATE_STACKING_SPEC);
    }

    public static java.util.Set<String> getDuplicateStackingExcludedPackages(Context context) {
        return getRuleExcludedPackages(context, DUPLICATE_STACKING_SPEC);
    }

    public static java.util.Set<String> getDuplicateStackingIncludedPackages(Context context) {
        return getRuleIncludedPackages(context, DUPLICATE_STACKING_SPEC);
    }

    /**
     * Returns true when duplicate counter stacking (x2, x3) is enabled globally and allowed for the package.
     */
    public static boolean isDuplicateStackingEnabledForApp(Context context, String packageName) {
        return isRuleEnabledForApp(context, DUPLICATE_STACKING_SPEC, packageName);
    }

    /**
     * Returns the per-app duplicate stacking rule independent of the global master toggle.
     */
    public static boolean isAppDuplicateStackingAllowedByRule(Context context, String packageName) {
        return isAppRuleAllowedByRule(context, DUPLICATE_STACKING_SPEC, packageName);
    }

    public static void setAppDuplicateStackingEnabled(Context context, String packageName, boolean enabled) {
        setAppRuleEnabled(context, DUPLICATE_STACKING_SPEC, packageName, enabled);
    }

    public static void resetAllDuplicateStackingEnabled(Context context) {
        resetAllRuleEnabled(context, DUPLICATE_STACKING_SPEC);
    }

    public static void setAllDuplicateStackingDisabledPerApp(Context context) {
        setAllRuleDisabledPerApp(context, DUPLICATE_STACKING_SPEC);
    }

    private static java.util.Set<String> readPackageSet(Context context, String key) {
        java.util.Set<String> result = new java.util.HashSet<>();
        if (context == null) return result;
        String json = PreferenceManager.getDefaultSharedPreferences(context).getString(key, null);
        if (json != null && !json.trim().isEmpty()) {
            try {
                org.json.JSONArray arr = new org.json.JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    String pkg = arr.optString(i, null);
                    if (pkg != null && !pkg.isEmpty()) {
                        result.add(pkg);
                    }
                }
            } catch (Exception ignored) {}
        }
        return result;
    }

    private static String serializePackageSet(java.util.Set<String> packages) {
        org.json.JSONArray arr = new org.json.JSONArray();
        if (packages != null) {
            for (String pkg : packages) {
                if (pkg != null && !pkg.isEmpty()) {
                    arr.put(pkg);
                }
            }
        }
        return arr.toString();
    }
}
