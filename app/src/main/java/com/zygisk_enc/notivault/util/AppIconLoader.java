package com.zygisk_enc.notivault.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.util.DisplayMetrics;
import android.util.LruCache;
import android.widget.ImageView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.pm.PackageInfoCompat;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Two-tier app icon loader backed by a bounded in-memory {@link LruCache} and
 * persistent app-private disk files in {@code noBackupFilesDir/app_icons}.
 *
 * <p>Saved icons survive OS cache clearing and uninstalls so historical logs for
 * deleted apps retain their icons, while still-installed apps are re-rendered
 * only when their version/update timestamp changes.
 */
public class AppIconLoader {

    private static final String ICON_DIR_NAME = "app_icons";
    private static final String PREF_ICON_STAMPS = "notivault_icon_stamps";
    private static final String MISSING_STAMP = "__MISSING__";

    private static volatile AppIconLoader instance;

    private final Context appContext;
    private final int iconSizePx;
    private final int maxCacheSizeKb;
    private final LruCache<String, Bitmap> iconCache;
    private final File iconDir;
    private final SharedPreferences stampPrefs;

    private final ExecutorService loadExecutor = Executors.newFixedThreadPool(3);
    private final ExecutorService prewarmExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "NotiVault-IconPrewarm");
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final ConcurrentHashMap<String, String> knownLiveStamps = new ConcurrentHashMap<>();
    private final Set<String> verifiedFreshKeys = ConcurrentHashMap.newKeySet();
    private final Set<String> queuedPrewarmKeys = ConcurrentHashMap.newKeySet();

    private final Object inFlightLock = new Object();
    private final Map<String, List<WeakReference<ImageView>>> inFlightTargets = new ConcurrentHashMap<>();
    private final WeakHashMap<ImageView, String> pendingViewKeys = new WeakHashMap<>();

    private AppIconLoader(Context context) {
        appContext = context.getApplicationContext();
        int maxMemory = (int) (Runtime.getRuntime().maxMemory() / 1024); // in KB
        maxCacheSizeKb = Math.min(maxMemory / 16, 16 * 1024); // max 16MB or 1/16th RAM

        iconCache = new LruCache<String, Bitmap>(maxCacheSizeKb) {
            @Override
            protected int sizeOf(String key, Bitmap bitmap) {
                return bitmap.getByteCount() / 1024;
            }
        };

        DisplayMetrics dm = appContext.getResources().getDisplayMetrics();
        iconSizePx = Math.max((int) (48 * dm.density), 48);

        File baseDir = appContext.getNoBackupFilesDir();
        if (baseDir == null) {
            baseDir = appContext.getFilesDir();
        }
        iconDir = new File(baseDir, ICON_DIR_NAME);
        stampPrefs = appContext.getSharedPreferences(PREF_ICON_STAMPS, Context.MODE_PRIVATE);
    }

    public static AppIconLoader getInstance(Context context) {
        if (instance == null) {
            synchronized (AppIconLoader.class) {
                if (instance == null) {
                    instance = new AppIconLoader(context);
                }
            }
        }
        return instance;
    }

    public int getIconSizePx() {
        return iconSizePx;
    }

    @NonNull
    public static String makeCacheKey(@NonNull String packageName, int userId) {
        return (userId != 0) ? (packageName + "#" + userId) : packageName;
    }

    @Nullable
    public Bitmap getCachedBitmap(String packageName) {
        return getCachedBitmap(packageName, 0);
    }

    @Nullable
    public Bitmap getCachedBitmap(String packageName, int userId) {
        if (packageName == null) return null;
        return iconCache.get(makeCacheKey(packageName, userId));
    }

    public void loadInto(@NonNull ImageView imageView, @Nullable String packageName, int placeholderResId) {
        loadInto(imageView, packageName, 0, placeholderResId);
    }

    public void loadInto(@NonNull ImageView imageView, @Nullable String packageName, int userId, int placeholderResId) {
        if (packageName == null || packageName.isEmpty()) {
            synchronized (pendingViewKeys) {
                pendingViewKeys.remove(imageView);
            }
            imageView.setTag(null);
            imageView.setImageResource(placeholderResId);
            return;
        }

        String cacheKey = makeCacheKey(packageName, userId);
        imageView.setTag(cacheKey);
        Bitmap cached = iconCache.get(cacheKey);
        if (cached != null && !cached.isRecycled()) {
            synchronized (pendingViewKeys) {
                pendingViewKeys.remove(imageView);
            }
            imageView.setImageBitmap(cached);
            return;
        }

        synchronized (pendingViewKeys) {
            pendingViewKeys.put(imageView, cacheKey);
        }
        imageView.setImageResource(placeholderResId);

        final boolean shouldSubmit;
        synchronized (inFlightLock) {
            List<WeakReference<ImageView>> targets = inFlightTargets.get(cacheKey);
            if (targets != null) {
                targets.add(new WeakReference<>(imageView));
                shouldSubmit = false;
            } else {
                targets = new ArrayList<>(2);
                targets.add(new WeakReference<>(imageView));
                inFlightTargets.put(cacheKey, targets);
                shouldSubmit = true;
            }
        }

        if (!shouldSubmit) {
            return;
        }

        loadExecutor.execute(() -> {
            if (!hasActiveTarget(cacheKey)) {
                synchronized (inFlightLock) {
                    inFlightTargets.remove(cacheKey);
                }
                return;
            }

            Bitmap bitmap = resolveBitmap(cacheKey, packageName, userId, true);
            List<WeakReference<ImageView>> targetsToNotify;
            synchronized (inFlightLock) {
                if (bitmap != null && !bitmap.isRecycled()) {
                    iconCache.put(cacheKey, bitmap);
                }
                targetsToNotify = inFlightTargets.remove(cacheKey);
            }

            if (bitmap != null && !bitmap.isRecycled() && targetsToNotify != null && !targetsToNotify.isEmpty()) {
                mainHandler.post(() -> {
                    for (WeakReference<ImageView> ref : targetsToNotify) {
                        ImageView target = ref.get();
                        if (target == null) continue;
                        boolean matchesPending;
                        synchronized (pendingViewKeys) {
                            matchesPending = cacheKey.equals(pendingViewKeys.get(target));
                            if (matchesPending) {
                                pendingViewKeys.remove(target);
                            }
                        }
                        if (matchesPending && cacheKey.equals(target.getTag())) {
                            target.setImageBitmap(bitmap);
                        }
                    }
                });
            } else if (targetsToNotify != null) {
                synchronized (pendingViewKeys) {
                    for (WeakReference<ImageView> ref : targetsToNotify) {
                        ImageView target = ref.get();
                        if (target != null && cacheKey.equals(pendingViewKeys.get(target))) {
                            pendingViewKeys.remove(target);
                        }
                    }
                }
            }
        });
    }

    /**
     * Loads and returns the icon synchronously on a background thread (or from cache),
     * preserving saved icons even after uninstall. Optionally scales to {@code targetSizePx}.
     */
    @Nullable
    public Bitmap getOrLoadBitmapSync(@Nullable String packageName, int userId, int targetSizePx) {
        if (packageName == null || packageName.isEmpty()) return null;
        String cacheKey = makeCacheKey(packageName, userId);
        Bitmap base = iconCache.get(cacheKey);
        if (base == null || base.isRecycled()) {
            base = resolveBitmap(cacheKey, packageName, userId, true);
        }
        if (base == null || base.isRecycled()) return null;
        if (targetSizePx > 0 && (base.getWidth() != targetSizePx || base.getHeight() != targetSizePx)) {
            return Bitmap.createScaledBitmap(base, targetSizePx, targetSizePx, true);
        }
        return base;
    }

    /**
     * Warms an icon into both RAM and disk caches off the main thread for upcoming rows.
     */
    public void prefetch(@Nullable String packageName, int userId) {
        if (packageName == null || packageName.isEmpty()) {
            return;
        }
        String cacheKey = makeCacheKey(packageName, userId);
        Bitmap cached = iconCache.get(cacheKey);
        if (cached != null && !cached.isRecycled() && verifiedFreshKeys.contains(cacheKey)) {
            return;
        }
        loadExecutor.execute(() -> resolveBitmap(cacheKey, packageName, userId, true));
    }

    /**
     * Lightweight capture-time safety net: ensures the icon for a logged app is saved on
     * persistent disk storage without touching RAM LRU eviction or blocking capture workers.
     */
    public void ensurePersistedAsync(@Nullable String packageName, int userId) {
        if (packageName == null || packageName.isEmpty()) return;
        String cacheKey = makeCacheKey(packageName, userId);
        if (verifiedFreshKeys.contains(cacheKey)) {
            return;
        }
        if (!queuedPrewarmKeys.add(cacheKey)) {
            return;
        }
        prewarmExecutor.execute(() -> {
            try {
                resolveBitmap(cacheKey, packageName, userId, false);
            } finally {
                queuedPrewarmKeys.remove(cacheKey);
            }
        });
    }

    /**
     * Feeds known package update stamps in bulk so subsequent loads avoid per-row
     * PackageManager Binder IPC queries.
     */
    public void updateKnownStamps(@NonNull Map<String, String> stamps) {
        knownLiveStamps.putAll(stamps);
    }

    /**
     * Sequentially persists missing or updated icons to disk on a low-priority background
     * thread without filling RAM cache.
     */
    public void prewarmMissingDiskIcons(@NonNull List<InstalledAppsRepository.InstalledAppEntry> entries) {
        if (entries.isEmpty()) return;
        final List<InstalledAppsRepository.InstalledAppEntry> snapshot = new ArrayList<>(entries);
        prewarmExecutor.execute(() -> {
            for (InstalledAppsRepository.InstalledAppEntry entry : snapshot) {
                if (entry == null || entry.packageName == null) continue;
                String cacheKey = makeCacheKey(entry.packageName, entry.userId);
                if (verifiedFreshKeys.contains(cacheKey)) continue;

                String savedStamp = stampPrefs.getString(cacheKey, null);
                File iconFile = getIconFile(cacheKey);
                if (entry.iconStamp != null && entry.iconStamp.equals(savedStamp) && iconFile.exists()) {
                    verifiedFreshKeys.add(cacheKey);
                    continue;
                }
                resolveBitmap(cacheKey, entry.packageName, entry.userId, false);
            }
        });
    }

    /**
     * Invalidates in-memory state for a package when installed/updated/uninstalled.
     * Deliberately preserves disk icon files so uninstalled apps remain visible in history.
     */
    public void onPackageChanged(@Nullable String packageName) {
        if (packageName == null || packageName.isEmpty()) return;
        String prefix = packageName + "#";
        for (String key : new ArrayList<>(verifiedFreshKeys)) {
            if (key.equals(packageName) || key.startsWith(prefix)) {
                verifiedFreshKeys.remove(key);
            }
        }
        for (String key : new ArrayList<>(knownLiveStamps.keySet())) {
            if (key.equals(packageName) || key.startsWith(prefix)) {
                knownLiveStamps.remove(key);
            }
        }
        for (String key : new ArrayList<>(iconCache.snapshot().keySet())) {
            if (key.equals(packageName) || key.startsWith(prefix)) {
                iconCache.remove(key);
            }
        }
    }

    private boolean hasActiveTarget(String cacheKey) {
        List<WeakReference<ImageView>> targets;
        synchronized (inFlightLock) {
            targets = inFlightTargets.get(cacheKey);
            if (targets == null || targets.isEmpty()) return false;
            targets = new ArrayList<>(targets);
        }
        synchronized (pendingViewKeys) {
            for (WeakReference<ImageView> ref : targets) {
                ImageView iv = ref.get();
                if (iv != null && cacheKey.equals(pendingViewKeys.get(iv))) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    private Bitmap resolveBitmap(String cacheKey, String packageName, int userId, boolean storeInMemoryCache) {
        Bitmap mem = iconCache.get(cacheKey);
        if (mem != null && !mem.isRecycled()) {
            return mem;
        }

        File iconFile = getIconFile(cacheKey);
        boolean fileExists = iconFile.exists();
        String savedStamp = stampPrefs.getString(cacheKey, null);

        if (fileExists && verifiedFreshKeys.contains(cacheKey)) {
            Bitmap decoded = decodeDiskIcon(iconFile);
            if (decoded != null) {
                if (storeInMemoryCache) {
                    iconCache.put(cacheKey, decoded);
                }
                return decoded;
            }
            fileExists = false;
        }

        String liveStamp = queryLiveAppStamp(packageName, userId);

        if (fileExists) {
            if (liveStamp == null || liveStamp.equals(savedStamp)) {
                // Either uninstalled (liveStamp == null) or unchanged version -> reuse saved icon.
                Bitmap decoded = decodeDiskIcon(iconFile);
                if (decoded != null) {
                    verifiedFreshKeys.add(cacheKey);
                    if (storeInMemoryCache) {
                        iconCache.put(cacheKey, decoded);
                    }
                    return decoded;
                }
                // Corrupted disk file: delete so we re-render below if app is still installed.
                iconFile.delete();
                fileExists = false;
            }
        }

        if (liveStamp == null && userId == 0 && !fileExists) {
            // App is not installed and has never been cached on disk.
            return null;
        }

        Bitmap rendered = renderAppIcon(appContext, packageName, userId);
        if (rendered != null) {
            saveIconToDisk(iconFile, rendered);
            String stampToSave = liveStamp != null ? liveStamp : ("cached:" + iconSizePx);
            stampPrefs.edit().putString(cacheKey, stampToSave).apply();
            verifiedFreshKeys.add(cacheKey);
            if (storeInMemoryCache) {
                iconCache.put(cacheKey, rendered);
            }
            return rendered;
        }

        if (fileExists) {
            Bitmap fallback = decodeDiskIcon(iconFile);
            if (fallback != null && storeInMemoryCache) {
                iconCache.put(cacheKey, fallback);
            }
            return fallback;
        }
        return null;
    }

    @Nullable
    public String queryLiveAppStamp(@NonNull String packageName, int userId) {
        String cacheKey = makeCacheKey(packageName, userId);
        String cached = knownLiveStamps.get(cacheKey);
        if (cached != null) {
            return MISSING_STAMP.equals(cached) ? null : cached;
        }

        String stamp = queryOsAppStamp(packageName, userId);
        knownLiveStamps.put(cacheKey, stamp != null ? stamp : MISSING_STAMP);
        return stamp;
    }

    @Nullable
    private String queryOsAppStamp(@NonNull String packageName, int userId) {
        if (userId != 0) {
            try {
                UserHandle handle = ProfileUtil.getUserHandle(appContext, userId);
                if (handle != null) {
                    LauncherApps la = (LauncherApps) appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE);
                    if (la != null) {
                        ApplicationInfo info = la.getApplicationInfo(packageName, 0, handle);
                        if (info != null) {
                            return buildWorkStamp(userId, info);
                        }
                    }
                }
            } catch (Exception ignored) {
                return null;
            }
            return null;
        }

        try {
            PackageManager pm = appContext.getPackageManager();
            PackageInfo pkgInfo = pm.getPackageInfo(packageName, 0);
            return buildPersonalStamp(pkgInfo);
        } catch (PackageManager.NameNotFoundException ignored) {
            return null;
        } catch (Exception ignored) {
            return null;
        }
    }

    @NonNull
    public String buildPersonalStamp(@NonNull PackageInfo pkgInfo) {
        long versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo);
        return pkgInfo.lastUpdateTime + ":" + versionCode + ":" + iconSizePx;
    }

    @NonNull
    public String buildWorkStamp(int userId, @Nullable ApplicationInfo info) {
        long mtime = 0L;
        int uid = 0;
        if (info != null) {
            uid = info.uid;
            if (info.sourceDir != null) {
                try {
                    mtime = new File(info.sourceDir).lastModified();
                } catch (Exception ignored) {}
            }
        }
        return "w:" + userId + ":" + mtime + ":" + uid + ":" + iconSizePx;
    }

    @Nullable
    private Bitmap decodeDiskIcon(@NonNull File iconFile) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeFile(iconFile.getAbsolutePath(), opts);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void saveIconToDisk(@NonNull File iconFile, @NonNull Bitmap bitmap) {
        try {
            if (!iconDir.exists() && !iconDir.mkdirs() && !iconDir.exists()) {
                return;
            }
            File tmpFile = new File(iconDir, iconFile.getName() + ".tmp." + Thread.currentThread().getId());
            try (FileOutputStream fos = new FileOutputStream(tmpFile)) {
                Bitmap.CompressFormat format;
                int quality;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    format = Bitmap.CompressFormat.WEBP_LOSSLESS;
                    quality = 80;
                } else {
                    @SuppressWarnings("deprecation")
                    Bitmap.CompressFormat legacyWebp = Bitmap.CompressFormat.WEBP;
                    format = legacyWebp;
                    quality = 95;
                }
                if (!bitmap.compress(format, quality, fos)) {
                    tmpFile.delete();
                    return;
                }
                fos.flush();
            }
            if (iconFile.exists()) {
                iconFile.delete();
            }
            if (!tmpFile.renameTo(iconFile)) {
                tmpFile.delete();
            }
        } catch (Exception ignored) {}
    }

    @NonNull
    private File getIconFile(@NonNull String cacheKey) {
        return new File(iconDir, sha256Hex(cacheKey) + ".webp");
    }

    @NonNull
    private static String sha256Hex(@NonNull String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(input.hashCode());
        }
    }

    @Nullable
    private Bitmap renderAppIcon(Context context, String packageName, int userId) {
        try {
            Drawable drawable = ProfileUtil.getBadgedAppIcon(context, packageName, userId);
            if (drawable != null) {
                return drawableToBitmap(drawable, iconSizePx);
            }
            PackageManager pm = context.getPackageManager();
            Drawable defaultDrawable = pm.getApplicationIcon(packageName);
            return drawableToBitmap(defaultDrawable, iconSizePx);
        } catch (Exception ignored) {
            return null;
        }
    }

    @NonNull
    public static Bitmap drawableToBitmap(Drawable drawable, int size) {
        if (drawable instanceof BitmapDrawable) {
            Bitmap bitmap = ((BitmapDrawable) drawable).getBitmap();
            if (bitmap != null && bitmap.getWidth() == size && bitmap.getHeight() == size) {
                return bitmap;
            }
            if (bitmap != null && !bitmap.isRecycled()) {
                return Bitmap.createScaledBitmap(bitmap, size, size, true);
            }
        }

        int targetWidth = size > 0 ? size : Math.max(drawable.getIntrinsicWidth(), 48);
        int targetHeight = size > 0 ? size : Math.max(drawable.getIntrinsicHeight(), 48);

        Bitmap bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        drawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
        drawable.draw(canvas);
        return bitmap;
    }

    /** Trims RAM icon cache gently without evicting everything or touching disk icons. */
    public void trimMemoryCache() {
        iconCache.trimToSize(Math.max(1, maxCacheSizeKb / 2));
    }

    /** Clears only the in-memory LRU cache; persistent disk icons are preserved. */
    public void clearCache() {
        iconCache.evictAll();
    }

    /** Completely removes all memory and persistent disk icon data (for Master Wipe). */
    public void purgeAllData() {
        iconCache.evictAll();
        verifiedFreshKeys.clear();
        knownLiveStamps.clear();
        queuedPrewarmKeys.clear();
        stampPrefs.edit().clear().apply();
        try {
            if (iconDir.exists()) {
                File[] files = iconDir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        f.delete();
                    }
                }
                iconDir.delete();
            }
        } catch (Exception ignored) {}
    }
}
