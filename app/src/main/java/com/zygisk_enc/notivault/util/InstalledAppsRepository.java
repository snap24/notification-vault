package com.zygisk_enc.notivault.util;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Shared repository that caches the installed app catalog (Personal user, Personal system,
 * and Work Profile) in memory and in a lightweight disk index ({@code noBackupFilesDir/installed_apps_cache.json}).
 *
 * <p>Screens such as App Rules, Bundling Rules, Auto-Delete Rules, and filter dialogs reuse
 * this catalog instead of repeatedly running {@code PackageManager.getInstalledApplications(0)}
 * and {@code loadLabel()} across hundreds of packages on every visit.
 */
public class InstalledAppsRepository {

    private static final String CATALOG_FILE_NAME = "installed_apps_cache.json";
    private static final int CATALOG_SCHEMA_VERSION = 1;
    private static final long VERIFY_COOLDOWN_MS = 15_000L;

    public static final class InstalledAppEntry {
        public final String packageName;
        public final String appName;
        public final boolean isSystem;
        public final boolean isWorkProfile;
        public final int userId;
        public final String iconStamp;

        public InstalledAppEntry(@NonNull String packageName,
                                 @NonNull String appName,
                                 boolean isSystem,
                                 boolean isWorkProfile,
                                 int userId,
                                 @NonNull String iconStamp) {
            this.packageName = packageName;
            this.appName = appName;
            this.isSystem = isSystem;
            this.isWorkProfile = isWorkProfile;
            this.userId = userId;
            this.iconStamp = iconStamp;
        }
    }

    public static final class Snapshot {
        public final String localeTag;
        public final List<InstalledAppEntry> personalUserApps;
        public final List<InstalledAppEntry> personalSystemApps;
        public final List<InstalledAppEntry> workApps;
        public final List<InstalledAppEntry> allSortedApps;
        public final Map<String, String> iconStamps;

        Snapshot(@NonNull String localeTag,
                 @NonNull List<InstalledAppEntry> personalUserApps,
                 @NonNull List<InstalledAppEntry> personalSystemApps,
                 @NonNull List<InstalledAppEntry> workApps,
                 @NonNull List<InstalledAppEntry> allSortedApps,
                 @NonNull Map<String, String> iconStamps) {
            this.localeTag = localeTag;
            this.personalUserApps = Collections.unmodifiableList(personalUserApps);
            this.personalSystemApps = Collections.unmodifiableList(personalSystemApps);
            this.workApps = Collections.unmodifiableList(workApps);
            this.allSortedApps = Collections.unmodifiableList(allSortedApps);
            this.iconStamps = Collections.unmodifiableMap(iconStamps);
        }
    }

    public interface Callback {
        @MainThread
        void onLoaded(@NonNull Snapshot snapshot);
    }

    private static volatile InstalledAppsRepository instance;

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final File catalogFile;

    private final Object refreshLock = new Object();
    private final List<Callback> pendingCallbacks = new ArrayList<>();
    private boolean isRefreshing = false;

    private volatile Snapshot cachedSnapshot = null;
    private volatile boolean dirty = true;
    private volatile long lastVerifiedAtMs = 0L;
    private volatile boolean startupWarmupScheduled = false;

    private InstalledAppsRepository(Context context) {
        this.appContext = context.getApplicationContext();
        File baseDir = appContext.getNoBackupFilesDir();
        if (baseDir == null) {
            baseDir = appContext.getFilesDir();
        }
        this.catalogFile = new File(baseDir, CATALOG_FILE_NAME);
    }

    public static InstalledAppsRepository getInstance(Context context) {
        if (instance == null) {
            synchronized (InstalledAppsRepository.class) {
                if (instance == null) {
                    instance = new InstalledAppsRepository(context);
                }
            }
        }
        return instance;
    }

    public void invalidate() {
        dirty = true;
    }

    /**
     * Schedules a single low-priority warmup shortly after startup so rules/bundling screens
     * and icon disk files are ready without competing with initial feed loading.
     */
    public void scheduleStartupWarmup() {
        if (startupWarmupScheduled) return;
        startupWarmupScheduled = true;
        mainHandler.postDelayed(() -> {
            if (cachedSnapshot == null || dirty) {
                triggerBackgroundRefresh(null, cachedSnapshot);
            }
        }, 1800L);
    }

    /**
     * Delivers the cached catalog immediately if available, and triggers a lightweight
     * background diff when dirty or stale to pick up newly installed/updated/removed apps.
     */
    public void loadApps(@NonNull Callback callback) {
        loadApps(callback, false);
    }

    public void loadApps(@NonNull Callback callback, boolean forceVerify) {
        Snapshot mem = cachedSnapshot;
        String currentLocale = Locale.getDefault().toLanguageTag();
        if (mem != null && currentLocale.equals(mem.localeTag)) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                callback.onLoaded(mem);
            } else {
                mainHandler.post(() -> callback.onLoaded(mem));
            }
            boolean needsVerify = forceVerify
                    || dirty
                    || (System.currentTimeMillis() - lastVerifiedAtMs > VERIFY_COOLDOWN_MS);
            if (needsVerify) {
                triggerBackgroundRefresh(callback, mem);
            }
            return;
        }

        triggerBackgroundRefresh(callback, null);
    }

    private void triggerBackgroundRefresh(@Nullable Callback callerCallback, @Nullable Snapshot alreadyDelivered) {
        synchronized (refreshLock) {
            if (callerCallback != null && alreadyDelivered == null) {
                pendingCallbacks.add(callerCallback);
            }
            if (isRefreshing) {
                if (callerCallback != null && alreadyDelivered != null) {
                    pendingCallbacks.add(callerCallback);
                }
                return;
            }
            isRefreshing = true;
        }

        final Callback diffNotifyCallback = (alreadyDelivered != null) ? callerCallback : null;
        AppExecutor.execute(() -> ensureWarmInternal(new WarmListener() {
            @Override
            public void onDiskCatalogReady(@NonNull Snapshot diskSnapshot) {
                List<Callback> toNotify;
                synchronized (refreshLock) {
                    if (pendingCallbacks.isEmpty()) return;
                    toNotify = new ArrayList<>(pendingCallbacks);
                    pendingCallbacks.clear();
                }
                mainHandler.post(() -> {
                    for (Callback cb : toNotify) {
                        cb.onLoaded(diskSnapshot);
                    }
                });
            }

            @Override
            public void onLiveCatalogReady(@NonNull Snapshot liveSnapshot, boolean changed) {
                List<Callback> toNotify;
                synchronized (refreshLock) {
                    isRefreshing = false;
                    toNotify = new ArrayList<>(pendingCallbacks);
                    pendingCallbacks.clear();
                }
                if (diffNotifyCallback != null && changed && !toNotify.contains(diffNotifyCallback)) {
                    toNotify.add(diffNotifyCallback);
                }
                if (!toNotify.isEmpty()) {
                    mainHandler.post(() -> {
                        for (Callback cb : toNotify) {
                            cb.onLoaded(liveSnapshot);
                        }
                    });
                }
            }

            @Override
            public void onRefreshAborted(@NonNull Snapshot fallbackSnapshot) {
                List<Callback> toNotify;
                synchronized (refreshLock) {
                    isRefreshing = false;
                    toNotify = new ArrayList<>(pendingCallbacks);
                    pendingCallbacks.clear();
                }
                if (!toNotify.isEmpty()) {
                    mainHandler.post(() -> {
                        for (Callback cb : toNotify) {
                            cb.onLoaded(fallbackSnapshot);
                        }
                    });
                }
            }
        }));
    }

    private interface WarmListener {
        void onDiskCatalogReady(@NonNull Snapshot diskSnapshot);
        void onLiveCatalogReady(@NonNull Snapshot liveSnapshot, boolean changed);
        void onRefreshAborted(@NonNull Snapshot fallbackSnapshot);
    }

    private void ensureWarmInternal(@Nullable WarmListener listener) {
        String currentLocale = Locale.getDefault().toLanguageTag();
        AppIconLoader iconLoader = AppIconLoader.getInstance(appContext);
        Snapshot baseline = cachedSnapshot;
        boolean liveNotified = false;
        try {
            if (baseline == null || !currentLocale.equals(baseline.localeTag)) {
                Snapshot diskSnapshot = loadCatalogFromDisk(currentLocale, iconLoader.getIconSizePx());
                if (diskSnapshot != null) {
                    cachedSnapshot = diskSnapshot;
                    iconLoader.updateKnownStamps(diskSnapshot.iconStamps);
                    baseline = diskSnapshot;
                    if (listener != null) {
                        listener.onDiskCatalogReady(diskSnapshot);
                    }
                }
            }

            Snapshot liveSnapshot = scanLiveApps(currentLocale, baseline, iconLoader);
            boolean changed = (baseline == null) || !snapshotsMatch(baseline, liveSnapshot);

            cachedSnapshot = liveSnapshot;
            dirty = false;
            lastVerifiedAtMs = System.currentTimeMillis();
            iconLoader.updateKnownStamps(liveSnapshot.iconStamps);

            if (changed || !catalogFile.exists()) {
                saveCatalogToDisk(liveSnapshot);
            }

            if (listener != null) {
                listener.onLiveCatalogReady(liveSnapshot, changed);
                liveNotified = true;
            }

            iconLoader.prewarmMissingDiskIcons(liveSnapshot.allSortedApps);
        } finally {
            if (!liveNotified && listener != null) {
                Snapshot fallback = (cachedSnapshot != null) ? cachedSnapshot : baseline;
                if (fallback == null) {
                    fallback = new Snapshot(
                            currentLocale,
                            Collections.emptyList(),
                            Collections.emptyList(),
                            Collections.emptyList(),
                            Collections.emptyList(),
                            Collections.emptyMap());
                }
                listener.onRefreshAborted(fallback);
            }
        }
    }

    @NonNull
    private Snapshot scanLiveApps(@NonNull String currentLocale,
                                  @Nullable Snapshot previous,
                                  @NonNull AppIconLoader iconLoader) {
        Map<String, InstalledAppEntry> priorEntries = new HashMap<>();
        if (previous != null && currentLocale.equals(previous.localeTag)) {
            for (InstalledAppEntry e : previous.allSortedApps) {
                priorEntries.put(AppIconLoader.makeCacheKey(e.packageName, e.userId), e);
            }
        }

        PackageManager pm = appContext.getPackageManager();
        String selfPkg = appContext.getPackageName();

        List<InstalledAppEntry> userList = new ArrayList<>();
        List<InstalledAppEntry> systemList = new ArrayList<>();
        List<InstalledAppEntry> workList = new ArrayList<>();
        Map<String, String> stamps = new HashMap<>();
        Set<String> seenPersonal = new HashSet<>();

        List<PackageInfo> packages = pm.getInstalledPackages(0);
        if (packages != null) {
            for (PackageInfo pkgInfo : packages) {
                if (pkgInfo == null || pkgInfo.applicationInfo == null) continue;
                String pkg = pkgInfo.packageName;
                if (pkg == null || pkg.equals(selfPkg) || !seenPersonal.add(pkg)) continue;

                String stamp = iconLoader.buildPersonalStamp(pkgInfo);
                stamps.put(pkg, stamp);

                InstalledAppEntry reused = priorEntries.get(pkg);
                if (reused != null && stamp.equals(reused.iconStamp)) {
                    if (reused.isSystem) {
                        systemList.add(reused);
                    } else {
                        userList.add(reused);
                    }
                    continue;
                }

                ApplicationInfo info = pkgInfo.applicationInfo;
                boolean isSystem = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                        || (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                String label;
                try {
                    CharSequence cs = info.loadLabel(pm);
                    label = (cs != null && cs.length() > 0) ? cs.toString() : pkg;
                } catch (Exception e) {
                    label = pkg;
                }

                InstalledAppEntry entry = new InstalledAppEntry(pkg, label, isSystem, false, 0, stamp);
                if (isSystem) {
                    systemList.add(entry);
                } else {
                    userList.add(entry);
                }
            }
        }

        try {
            LauncherApps launcherApps = (LauncherApps) appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE);
            if (launcherApps != null) {
                List<UserHandle> profiles = ProfileUtil.getAllProfiles(appContext);
                Set<String> seenWorkKeys = new HashSet<>();
                for (UserHandle profile : profiles) {
                    int uid = ProfileUtil.getUserId(profile);
                    if (!ProfileUtil.isWorkProfile(appContext, uid)) continue;

                    List<LauncherActivityInfo> actList = launcherApps.getActivityList(null, profile);
                    if (actList == null) continue;

                    for (LauncherActivityInfo act : actList) {
                        ApplicationInfo workAppInfo = act.getApplicationInfo();
                        if (workAppInfo == null) continue;
                        String pkg = workAppInfo.packageName;
                        if (pkg == null || pkg.equals(selfPkg)) continue;

                        String cacheKey = AppIconLoader.makeCacheKey(pkg, uid);
                        if (!seenWorkKeys.add(cacheKey)) continue;

                        String stamp = iconLoader.buildWorkStamp(uid, workAppInfo);
                        stamps.put(cacheKey, stamp);

                        InstalledAppEntry reused = priorEntries.get(cacheKey);
                        if (reused != null && stamp.equals(reused.iconStamp)) {
                            workList.add(reused);
                            continue;
                        }

                        boolean isSystem = (workAppInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                                || (workAppInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                        CharSequence actLabel = act.getLabel();
                        String label = (actLabel != null && actLabel.length() > 0) ? actLabel.toString() : pkg;

                        workList.add(new InstalledAppEntry(pkg, label, isSystem, true, uid, stamp));
                    }
                }
            }
        } catch (Exception ignored) {}

        sortAlphabetically(userList);
        sortAlphabetically(systemList);
        sortAlphabetically(workList);

        List<InstalledAppEntry> allSorted = new ArrayList<>(userList.size() + systemList.size() + workList.size());
        allSorted.addAll(userList);
        allSorted.addAll(systemList);
        allSorted.addAll(workList);
        allSorted.sort((a, b) -> {
            int cmp = a.appName.compareToIgnoreCase(b.appName);
            if (cmp != 0) return cmp;
            return Boolean.compare(a.isWorkProfile, b.isWorkProfile);
        });

        return new Snapshot(currentLocale, userList, systemList, workList, allSorted, stamps);
    }

    private static void sortAlphabetically(@NonNull List<InstalledAppEntry> list) {
        list.sort((a, b) -> a.appName.compareToIgnoreCase(b.appName));
    }

    private static boolean snapshotsMatch(@NonNull Snapshot a, @NonNull Snapshot b) {
        if (!a.localeTag.equals(b.localeTag)) return false;
        if (a.allSortedApps.size() != b.allSortedApps.size()) return false;
        for (int i = 0, n = a.allSortedApps.size(); i < n; i++) {
            InstalledAppEntry x = a.allSortedApps.get(i);
            InstalledAppEntry y = b.allSortedApps.get(i);
            if (x.userId != y.userId
                    || x.isSystem != y.isSystem
                    || x.isWorkProfile != y.isWorkProfile
                    || !x.packageName.equals(y.packageName)
                    || !x.appName.equals(y.appName)
                    || !x.iconStamp.equals(y.iconStamp)) {
                return false;
            }
        }
        return true;
    }

    @Nullable
    private Snapshot loadCatalogFromDisk(@NonNull String expectedLocale, int expectedIconSizePx) {
        if (!catalogFile.exists()) return null;
        try {
            byte[] bytes;
            try (FileInputStream fis = new FileInputStream(catalogFile);
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int read;
                while ((read = fis.read(buf)) != -1) {
                    bos.write(buf, 0, read);
                }
                bytes = bos.toByteArray();
            }

            JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            if (root.optInt("v", -1) != CATALOG_SCHEMA_VERSION) return null;
            if (!expectedLocale.equals(root.optString("locale", ""))) return null;
            if (root.optInt("iconPx", -1) != expectedIconSizePx) return null;

            JSONArray arr = root.optJSONArray("apps");
            if (arr == null) return null;

            List<InstalledAppEntry> userList = new ArrayList<>();
            List<InstalledAppEntry> systemList = new ArrayList<>();
            List<InstalledAppEntry> workList = new ArrayList<>();
            List<InstalledAppEntry> allSorted = new ArrayList<>(arr.length());
            Map<String, String> stamps = new HashMap<>(arr.length());

            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String pkg = o.optString("pkg", "");
                String name = o.optString("name", pkg);
                String stamp = o.optString("stamp", "");
                if (pkg.isEmpty() || stamp.isEmpty()) continue;

                boolean isSystem = o.optBoolean("sys", false);
                boolean isWork = o.optBoolean("work", false);
                int uid = o.optInt("uid", 0);

                InstalledAppEntry entry = new InstalledAppEntry(pkg, name, isSystem, isWork, uid, stamp);
                stamps.put(AppIconLoader.makeCacheKey(pkg, uid), stamp);
                allSorted.add(entry);
                if (isWork) {
                    workList.add(entry);
                } else if (isSystem) {
                    systemList.add(entry);
                } else {
                    userList.add(entry);
                }
            }

            return new Snapshot(expectedLocale, userList, systemList, workList, allSorted, stamps);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void saveCatalogToDisk(@NonNull Snapshot snapshot) {
        try {
            File parent = catalogFile.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
                return;
            }
            JSONObject root = new JSONObject();
            root.put("v", CATALOG_SCHEMA_VERSION);
            root.put("locale", snapshot.localeTag);
            root.put("iconPx", AppIconLoader.getInstance(appContext).getIconSizePx());

            JSONArray arr = new JSONArray();
            for (InstalledAppEntry e : snapshot.allSortedApps) {
                JSONObject o = new JSONObject();
                o.put("pkg", e.packageName);
                o.put("name", e.appName);
                o.put("sys", e.isSystem);
                o.put("work", e.isWorkProfile);
                o.put("uid", e.userId);
                o.put("stamp", e.iconStamp);
                arr.put(o);
            }
            root.put("apps", arr);

            File tmp = new File(parent, CATALOG_FILE_NAME + ".tmp." + Thread.currentThread().getId());
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
                fos.flush();
            }
            if (catalogFile.exists()) {
                catalogFile.delete();
            }
            if (!tmp.renameTo(catalogFile)) {
                tmp.delete();
            }
        } catch (Exception ignored) {}
    }

    public void purgeAllData() {
        cachedSnapshot = null;
        dirty = true;
        lastVerifiedAtMs = 0L;
        try {
            if (catalogFile.exists()) {
                catalogFile.delete();
            }
        } catch (Exception ignored) {}
    }
}
