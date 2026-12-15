package com.zygisk_enc.notivault.util;

import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.LauncherUserInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.zygisk_enc.notivault.R;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Utility helper for Android Multi-User & Work Profile (Managed Profile) detection,
 * badged icon rendering, and cross-profile application resolution.
 */
public final class ProfileUtil {

    public static final int MODE_ALL = -1;
    public static final int MODE_PERSONAL = 0;
    public static final int MODE_WORK_LEGACY = 1;

    public enum ProfileType {
        ALL, PERSONAL, WORK, CLONE, PRIVATE, OTHER
    }

    public static final class ProfileOption {
        public final int mode;
        public final int userId;
        @NonNull
        public final String label;
        @NonNull
        public final ProfileType type;

        public ProfileOption(int mode, int userId, @NonNull String label, @NonNull ProfileType type) {
            this.mode = mode;
            this.userId = userId;
            this.label = label;
            this.type = type;
        }
    }

    private static volatile Map<Integer, Boolean> workProfileCache = new ConcurrentHashMap<>();
    private static volatile Map<Integer, ProfileType> profileTypeCache = new ConcurrentHashMap<>();
    private static volatile Map<Integer, UserHandle> userHandleCache = new ConcurrentHashMap<>();
    private static volatile long lastProfileCacheUpdate = 0;
    private static final long CACHE_TTL_MS = 60_000L; // 1 minute

    private ProfileUtil() {}

    /**
     * Checks if a given userId belongs to an Android Managed Profile (Work Profile).
     */
    public static boolean isWorkProfile(@NonNull Context context, int userId) {
        if (userId == 0) return false;
        refreshCacheIfNeeded(context);
        Boolean isWork = workProfileCache.get(userId);
        if (isWork != null) {
            return isWork;
        }

        UserHandle handle = getUserHandle(context, userId);
        if (handle != null) {
            UserManager um = (UserManager) context.getSystemService(Context.USER_SERVICE);
            if (um != null) {
                boolean result = isManagedProfile(um, handle);
                workProfileCache.put(userId, result);
                return result;
            }
        }
        return false;
    }

    public static void invalidateCache() {
        synchronized (ProfileUtil.class) {
            lastProfileCacheUpdate = 0;
            workProfileCache = new ConcurrentHashMap<>();
            profileTypeCache = new ConcurrentHashMap<>();
            userHandleCache = new ConcurrentHashMap<>();
        }
    }

    /**
     * Returns true if the device has at least one active Work Profile.
     */
    public static boolean hasWorkProfile(@NonNull Context context) {
        refreshCacheIfNeeded(context);
        boolean detected = false;
        for (Boolean isWork : workProfileCache.values()) {
            if (Boolean.TRUE.equals(isWork)) {
                detected = true;
                break;
            }
        }
        android.content.SharedPreferences prefs =
                androidx.preference.PreferenceManager.getDefaultSharedPreferences(context);
        if (detected) {
            if (!prefs.contains("force_show_work_profile")) {
                prefs.edit().putBoolean("force_show_work_profile", true).apply();
            }
            return true;
        }
        return prefs.getBoolean("force_show_work_profile", false);
    }

    /**
     * Returns the integer userId of the first active Work/non-personal Profile found, or 10 as default.
     */
    public static int getWorkProfileUserId(@NonNull Context context) {
        int primary = getPrimaryNonPersonalUserId(context);
        return primary > 0 ? primary : 10;
    }

    /**
     * Returns the lowest real non-zero profile userId on the device, or -1 if none is active.
     */
    public static int getPrimaryNonPersonalUserId(@NonNull Context context) {
        refreshCacheIfNeeded(context);
        int bestWork = Integer.MAX_VALUE;
        int bestAny = Integer.MAX_VALUE;
        for (Map.Entry<Integer, Boolean> entry : workProfileCache.entrySet()) {
            int uid = entry.getKey();
            if (uid != 0 && Boolean.TRUE.equals(entry.getValue())) {
                if (profileTypeCache.get(uid) == ProfileType.WORK && uid < bestWork) {
                    bestWork = uid;
                }
                if (uid < bestAny) {
                    bestAny = uid;
                }
            }
        }
        if (bestWork != Integer.MAX_VALUE) return bestWork;
        return bestAny != Integer.MAX_VALUE ? bestAny : -1;
    }

    /**
     * Returns a short badge label for the given profile userId ("Personal", "Work", "Clone", "Private", or "Profile N").
     */
    @NonNull
    public static String getProfileBadgeLabel(@NonNull Context context, int userId) {
        if (userId == 0) {
            return context.getString(R.string.badge_personal);
        }
        refreshCacheIfNeeded(context);
        ProfileType type = profileTypeCache.get(userId);
        if (type == null) {
            UserHandle handle = getUserHandle(context, userId);
            UserManager um = (UserManager) context.getSystemService(Context.USER_SERVICE);
            if (handle != null && um != null) {
                type = classifyProfile(context, um, handle);
                profileTypeCache.put(userId, type);
            } else if (userId == 999 || userId == 95) {
                type = ProfileType.CLONE;
            } else {
                type = ProfileType.WORK;
            }
        }
        return labelForType(context, type, userId);
    }

    @NonNull
    private static String labelForType(@NonNull Context context, @NonNull ProfileType type, int userId) {
        switch (type) {
            case ALL:
                return context.getString(R.string.profile_all_label);
            case PERSONAL:
                return context.getString(R.string.badge_personal);
            case CLONE:
                return context.getString(R.string.profile_clone_label);
            case PRIVATE:
                return context.getString(R.string.profile_private_label);
            case OTHER:
                return context.getString(R.string.profile_other_format, userId);
            case WORK:
            default:
                return context.getString(R.string.badge_work);
        }
    }

    @NonNull
    public static String getProfileModeDisplayLabel(@NonNull Context context, int profileMode) {
        if (profileMode == MODE_ALL) {
            return context.getString(R.string.profile_all_label);
        }
        if (profileMode == MODE_PERSONAL) {
            return context.getString(R.string.badge_personal);
        }
        if (profileMode == MODE_WORK_LEGACY) {
            return context.getString(R.string.badge_work);
        }
        return getProfileBadgeLabel(context, profileMode);
    }

    @NonNull
    public static String getProfileModeCompactTag(@NonNull Context context, int profileMode) {
        if (profileMode == MODE_ALL) {
            return context.getString(R.string.profile_badge_all);
        }
        if (profileMode == MODE_PERSONAL) {
            return context.getString(R.string.badge_personal);
        }
        if (profileMode == MODE_WORK_LEGACY) {
            return context.getString(R.string.badge_work);
        }
        return getProfileBadgeLabel(context, profileMode);
    }

    /**
     * Returns all profile options available to switch between on this device
     * (Personal, each active non-personal profile sorted by userId, and All Profiles).
     */
    @NonNull
    public static List<ProfileOption> getSwitchableProfiles(@NonNull Context context) {
        refreshCacheIfNeeded(context);
        List<ProfileOption> options = new ArrayList<>();
        options.add(new ProfileOption(MODE_PERSONAL, 0, context.getString(R.string.badge_personal), ProfileType.PERSONAL));

        List<Integer> nonZeroIds = new ArrayList<>();
        for (Map.Entry<Integer, Boolean> entry : workProfileCache.entrySet()) {
            int uid = entry.getKey();
            if (uid > 1 && Boolean.TRUE.equals(entry.getValue())) {
                nonZeroIds.add(uid);
            }
        }
        Collections.sort(nonZeroIds);

        if (!nonZeroIds.isEmpty()) {
            Map<String, Integer> labelCounts = new HashMap<>();
            List<String> baseLabels = new ArrayList<>(nonZeroIds.size());
            List<ProfileType> types = new ArrayList<>(nonZeroIds.size());
            for (int uid : nonZeroIds) {
                ProfileType type = profileTypeCache.get(uid);
                if (type == null) type = ProfileType.OTHER;
                String baseLabel = labelForType(context, type, uid);
                types.add(type);
                baseLabels.add(baseLabel);
                labelCounts.put(baseLabel, labelCounts.getOrDefault(baseLabel, 0) + 1);
            }
            for (int i = 0; i < nonZeroIds.size(); i++) {
                int uid = nonZeroIds.get(i);
                String label = baseLabels.get(i);
                if (labelCounts.getOrDefault(label, 0) > 1 && types.get(i) != ProfileType.OTHER) {
                    label = label + " (" + uid + ")";
                }
                options.add(new ProfileOption(uid, uid, label, types.get(i)));
            }
        } else {
            android.content.SharedPreferences prefs =
                    androidx.preference.PreferenceManager.getDefaultSharedPreferences(context);
            if (prefs.getBoolean("force_show_work_profile", false)) {
                options.add(new ProfileOption(MODE_WORK_LEGACY, 0, context.getString(R.string.badge_work), ProfileType.WORK));
            }
        }

        if (options.size() > 1) {
            options.add(new ProfileOption(MODE_ALL, 0, context.getString(R.string.profile_all_label), ProfileType.ALL));
        }
        return options;
    }

    /**
     * Returns all user profiles on the device (Personal + Work Profile + Clone/Secondary).
     */
    @NonNull
    public static List<UserHandle> getAllProfiles(@NonNull Context context) {
        try {
            UserManager um = (UserManager) context.getSystemService(Context.USER_SERVICE);
            if (um != null) {
                List<UserHandle> profiles = um.getUserProfiles();
                if (profiles != null) return profiles;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return Collections.singletonList(Process.myUserHandle());
    }

    /**
     * Finds the UserHandle corresponding to a given integer userId.
     */
    @Nullable
    public static UserHandle getUserHandle(@NonNull Context context, int userId) {
        if (userId == 0) {
            return Process.myUserHandle();
        }
        refreshCacheIfNeeded(context);
        UserHandle cached = userHandleCache.get(userId);
        if (cached != null) {
            return cached;
        }

        List<UserHandle> profiles = getAllProfiles(context);
        for (UserHandle profile : profiles) {
            if (getUserId(profile) == userId) {
                userHandleCache.put(userId, profile);
                return profile;
            }
        }
        return null;
    }

    /**
     * Extracts integer user ID from UserHandle across Android versions.
     */
    public static int getUserId(@NonNull UserHandle userHandle) {
        return userHandle.hashCode();
    }

    /**
     * Resolves the app label for a specific package and profile.
     */
    @NonNull
    public static String getAppLabel(@NonNull Context context, @NonNull String packageName, int userId, @Nullable String fallback) {
        try {
            UserHandle handle = getUserHandle(context, userId);
            if (handle != null && userId != 0) {
                LauncherApps launcherApps = (LauncherApps) context.getSystemService(Context.LAUNCHER_APPS_SERVICE);
                if (launcherApps != null) {
                    List<LauncherActivityInfo> activities = launcherApps.getActivityList(packageName, handle);
                    if (activities != null && !activities.isEmpty()) {
                        CharSequence label = activities.get(0).getLabel();
                        if (label != null && label.length() > 0) {
                            return label.toString();
                        }
                    }
                }
            }

            PackageManager pm = context.getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0));
            if (label != null && label.length() > 0) {
                return label.toString();
            }
        } catch (Exception ignored) {}

        return (fallback != null && !fallback.isEmpty()) ? fallback : packageName;
    }

    /**
     * Loads a badged icon for the given package and user profile.
     */
    @Nullable
    public static Drawable getBadgedAppIcon(@NonNull Context context, @NonNull String packageName, int userId) {
        try {
            UserHandle handle = getUserHandle(context, userId);
            PackageManager pm = context.getPackageManager();

            if (handle != null && userId != 0) {
                LauncherApps launcherApps = (LauncherApps) context.getSystemService(Context.LAUNCHER_APPS_SERVICE);
                if (launcherApps != null) {
                    List<LauncherActivityInfo> activities = launcherApps.getActivityList(packageName, handle);
                    if (activities != null && !activities.isEmpty()) {
                        int density = context.getResources().getDisplayMetrics().densityDpi;
                        Drawable badged = activities.get(0).getBadgedIcon(density);
                        if (badged != null) return badged;
                    }
                }

                // Fallback: get raw icon and badge it
                Drawable rawIcon = pm.getApplicationIcon(packageName);
                return pm.getUserBadgedIcon(rawIcon, handle);
            }

            return pm.getApplicationIcon(packageName);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void refreshCacheIfNeeded(@NonNull Context context) {
        long now = System.currentTimeMillis();
        if (now - lastProfileCacheUpdate > CACHE_TTL_MS || workProfileCache.isEmpty()) {
            synchronized (ProfileUtil.class) {
                if (now - lastProfileCacheUpdate > CACHE_TTL_MS || workProfileCache.isEmpty()) {
                    try {
                        UserManager um = (UserManager) context.getSystemService(Context.USER_SERVICE);
                        if (um != null) {
                            List<UserHandle> profiles = um.getUserProfiles();
                            Map<Integer, UserHandle> nextUserHandles = new ConcurrentHashMap<>();
                            Map<Integer, Boolean> nextWorkProfiles = new ConcurrentHashMap<>();
                            Map<Integer, ProfileType> nextProfileTypes = new ConcurrentHashMap<>();
                            if (profiles != null) {
                                for (UserHandle p : profiles) {
                                    int uid = getUserId(p);
                                    nextUserHandles.put(uid, p);
                                    nextWorkProfiles.put(uid, isManagedProfile(um, p));
                                    nextProfileTypes.put(uid, classifyProfile(context, um, p));
                                }
                            }
                            userHandleCache = nextUserHandles;
                            workProfileCache = nextWorkProfiles;
                            profileTypeCache = nextProfileTypes;
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                    lastProfileCacheUpdate = now;
                }
            }
        }
    }

    @NonNull
    private static ProfileType classifyProfile(@NonNull Context context, @NonNull UserManager um, @NonNull UserHandle userHandle) {
        int uid = getUserId(userHandle);
        if (uid == 0) {
            return ProfileType.PERSONAL;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            try {
                LauncherApps la = (LauncherApps) context.getSystemService(Context.LAUNCHER_APPS_SERVICE);
                if (la != null) {
                    LauncherUserInfo info = la.getLauncherUserInfo(userHandle);
                    if (info != null) {
                        String userType = info.getUserType();
                        if (UserManager.USER_TYPE_PROFILE_CLONE.equals(userType)) {
                            return ProfileType.CLONE;
                        }
                        if (UserManager.USER_TYPE_PROFILE_PRIVATE.equals(userType)) {
                            return ProfileType.PRIVATE;
                        }
                        if (UserManager.USER_TYPE_PROFILE_MANAGED.equals(userType)) {
                            return ProfileType.WORK;
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (isStrictlyManagedProfile(um, userHandle)) {
            return ProfileType.WORK;
        }
        if (uid == 999 || uid == 95) {
            return ProfileType.CLONE;
        }
        return ProfileType.OTHER;
    }

    private static boolean isStrictlyManagedProfile(@NonNull UserManager um, @NonNull UserHandle userHandle) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && userHandle.equals(Process.myUserHandle())) {
            try {
                return um.isManagedProfile();
            } catch (Throwable ignored) {}
        }
        try {
            java.lang.reflect.Method method = UserManager.class.getMethod("isManagedProfile", int.class);
            Object result = method.invoke(um, userHandle.hashCode());
            if (result instanceof Boolean) return (Boolean) result;
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean isManagedProfile(@NonNull UserManager um, @NonNull UserHandle userHandle) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R
                && userHandle.equals(Process.myUserHandle())) {
            try {
                return um.isManagedProfile();
            } catch (Throwable ignored) {}
        }
        try {
            java.lang.reflect.Method method = UserManager.class.getMethod("isManagedProfile", int.class);
            Object result = method.invoke(um, userHandle.hashCode());
            if (result instanceof Boolean) return (Boolean) result;
        } catch (Throwable ignored) {}
        try {
            java.lang.reflect.Method method = UserManager.class.getMethod("isProfile", UserHandle.class);
            Object result = method.invoke(um, userHandle);
            if (result instanceof Boolean) return (Boolean) result;
        } catch (Throwable ignored) {}
        return userHandle.hashCode() != 0 && !userHandle.equals(Process.myUserHandle());
    }
}
