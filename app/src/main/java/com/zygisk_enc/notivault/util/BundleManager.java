package com.zygisk_enc.notivault.util;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.NotificationDao;
import com.zygisk_enc.notivault.database.NotificationDao.BundleScanItem;
import com.zygisk_enc.notivault.viewmodel.NotificationViewModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public final class BundleManager {

    public static final int BUNDLE_MIN_THRESHOLD = 10;
    private static final String PREF_IS_BUNDLING_COMPLETED = "is_db_bundling_completed";
    private static final String PREF_BUNDLING_ATTEMPT_COUNT = "db_bundling_attempt_count";
    private static final String PREF_LAST_WEEKLY_BUNDLING = "last_weekly_bundling_timestamp";
    private static final long WEEK_IN_MILLIS = 7L * 24 * 60 * 60 * 1000L;

    private static final ExecutorService BUNDLE_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final AtomicInteger pendingTasks = new AtomicInteger(0);

    private interface ThrowingTask {
        void run() throws Exception;
    }

    private BundleManager() {}

    public static boolean isBundlingInProgress() {
        return pendingTasks.get() > 0;
    }

    public interface BundlingCallback {
        void onProgress(int progress);
        void onComplete();
        void onError(Exception e);
    }

    /**
     * Trigger 1 & 4: App launch check (first 3 opens guard + weekly maintenance check).
     */
    public static void checkAndTriggerAppLaunchBundling(Context context) {
        if (context == null) return;
        Context appContext = context.getApplicationContext();

        AppExecutor.execute(() -> {
            if (!PreferenceUtil.isBundlingEnabled(appContext)) {
                return;
            }
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(appContext);
            boolean isCompleted = prefs.getBoolean(PREF_IS_BUNDLING_COMPLETED, false);
            int attemptCount = prefs.getInt(PREF_BUNDLING_ATTEMPT_COUNT, 0);
            long lastWeekly = prefs.getLong(PREF_LAST_WEEKLY_BUNDLING, 0L);
            long now = System.currentTimeMillis();

            if (!isCompleted && attemptCount < 3) {
                // Initial run (first 3 opens guard)
                prefs.edit().putInt(PREF_BUNDLING_ATTEMPT_COUNT, attemptCount + 1).apply();
                runFullDbBundling(appContext, new BundlingCallback() {
                    @Override public void onProgress(int progress) {}
                    @Override
                    public void onComplete() {
                        prefs.edit()
                                .putBoolean(PREF_IS_BUNDLING_COMPLETED, true)
                                .putLong(PREF_LAST_WEEKLY_BUNDLING, System.currentTimeMillis())
                                .apply();
                    }
                    @Override public void onError(Exception e) {}
                });
            } else if (isCompleted && (now - lastWeekly >= WEEK_IN_MILLIS || lastWeekly == 0L)) {
                // Weekly maintenance check
                runFullDbBundling(appContext, new BundlingCallback() {
                    @Override public void onProgress(int progress) {}
                    @Override
                    public void onComplete() {
                        prefs.edit().putLong(PREF_LAST_WEEKLY_BUNDLING, System.currentTimeMillis()).apply();
                    }
                    @Override public void onError(Exception e) {}
                });
            }
        });
    }

    /**
     * Trigger 2: Post-backup import bundling.
     */
    public static void triggerPostImportBundling(Context context, Runnable onFinished) {
        if (context == null) {
            if (onFinished != null) onFinished.run();
            return;
        }
        Context appContext = context.getApplicationContext();
        if (!PreferenceUtil.isBundlingEnabled(appContext)) {
            if (onFinished != null) onFinished.run();
            return;
        }
        runFullDbBundling(appContext, new BundlingCallback() {
            @Override public void onProgress(int progress) {}
            @Override
            public void onComplete() {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(appContext);
                prefs.edit()
                        .putBoolean(PREF_IS_BUNDLING_COMPLETED, true)
                        .putLong(PREF_LAST_WEEKLY_BUNDLING, System.currentTimeMillis())
                        .apply();
                if (onFinished != null) onFinished.run();
            }
            @Override
            public void onError(Exception e) {
                if (onFinished != null) onFinished.run();
            }
        });
    }

    /**
     * Trigger 3: Manual user bundling scan.
     */
    public static void triggerManualBundling(Context context, BundlingCallback callback) {
        if (context == null) return;
        Context appContext = context.getApplicationContext();
        runFullDbBundling(appContext, new BundlingCallback() {
            @Override
            public void onProgress(int progress) {
                if (callback != null) callback.onProgress(progress);
            }

            @Override
            public void onComplete() {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(appContext);
                prefs.edit()
                        .putBoolean(PREF_IS_BUNDLING_COMPLETED, true)
                        .putLong(PREF_LAST_WEEKLY_BUNDLING, System.currentTimeMillis())
                        .apply();
                if (callback != null) callback.onComplete();
            }

            @Override
            public void onError(Exception e) {
                if (callback != null) callback.onError(e);
            }
        });
    }

    /**
     * Toggles global notification bundling on or off.
     * Turning on scans and applies active per-app rules in SQLite; turning off stops active
     * bundling and immediately triggers UI re-render without destroying saved rules.
     */
    public static void setGlobalBundlingEnabled(Context context, boolean enabled, BundlingCallback callback) {
        if (context == null) return;
        Context appContext = context.getApplicationContext();
        PreferenceUtil.setBundlingEnabled(appContext, enabled);

        if (enabled) {
            triggerManualBundling(appContext, callback);
        } else {
            enqueueBundlingTask(appContext, callback, false, () -> {
                // Global toggle off preserves per-app rules and existing DB IDs until changed;
                // enqueueing serializes cleanly behind any in-flight scan before clearing cache.
            });
        }
    }

    /**
     * Enables bundling globally and resets all per-app rules to bundled, then scans DB.
     */
    public static void bundleAll(Context context, BundlingCallback callback) {
        if (context == null) return;
        Context appContext = context.getApplicationContext();
        PreferenceUtil.resetAllBundlingEnabled(appContext);
        triggerManualBundling(appContext, callback);
    }

    /**
     * Disables bundling for all apps (per-app rules set to unbundled) and clears all DB bundle IDs.
     */
    public static void debundleAll(Context context, BundlingCallback callback) {
        if (context == null) return;
        Context appContext = context.getApplicationContext();
        PreferenceUtil.setAllBundlingDisabledPerApp(appContext);
        enqueueBundlingTask(appContext, callback, true, () -> {
            NotificationDao dao = AppDatabase.getInstance(appContext).notificationDao();
            dao.clearAllBundleIds();
        });
    }

    /**
     * Enables bundling for a specific package and bundles eligible streaks in DB if global bundling is enabled.
     */
    public static void bundlePackage(Context context, String packageName, BundlingCallback callback) {
        if (context == null || packageName == null || packageName.isEmpty()) {
            if (callback != null) callback.onComplete();
            return;
        }
        Context appContext = context.getApplicationContext();
        PreferenceUtil.setAppBundlingEnabled(appContext, packageName, true);
        if (!PreferenceUtil.isBundlingEnabled(appContext)) {
            enqueueBundlingTask(appContext, callback, false, () -> {});
            return;
        }
        enqueueBundlingTask(appContext, callback, true, () -> runBundlingScanInternal(appContext, packageName, callback));
    }

    /**
     * Disables bundling for a specific package and clears its DB bundle IDs immediately.
     */
    public static void debundlePackage(Context context, String packageName, BundlingCallback callback) {
        if (context == null || packageName == null || packageName.isEmpty()) {
            if (callback != null) callback.onComplete();
            return;
        }
        Context appContext = context.getApplicationContext();
        PreferenceUtil.setAppBundlingEnabled(appContext, packageName, false);
        enqueueBundlingTask(appContext, callback, false, () -> {
            NotificationDao dao = AppDatabase.getInstance(appContext).notificationDao();
            dao.clearBundleIdsForPackage(packageName);
        });
    }

    /**
     * Core database bundling engine: Scans SQLite records and tags allowed streaks >= 10 with a unique bundleId,
     * while clearing bundleIds on streaks < 10 or disallowed packages.
     */
    public static void runFullDbBundling(Context context, BundlingCallback callback) {
        if (context == null) return;
        Context appContext = context.getApplicationContext();
        enqueueBundlingTask(appContext, callback, true, () -> {
            if (!PreferenceUtil.isBundlingEnabled(appContext)) {
                return;
            }
            runBundlingScanInternal(appContext, null, callback);
        });
    }

    private static void runBundlingScanInternal(Context appContext, String targetPackage, BundlingCallback callback) {
        NotificationDao dao = AppDatabase.getInstance(appContext).notificationDao();
        List<BundleScanItem> allItems = dao.getAllBundleScanItemsSync();

        if (allItems == null || allItems.isEmpty()) {
            return;
        }

        final boolean defaultAll = PreferenceUtil.isBundlingDefaultAll(appContext);
        final Set<String> excludedPackages = defaultAll
                ? PreferenceUtil.getBundlingExcludedPackages(appContext)
                : Collections.emptySet();
        final Set<String> includedPackages = !defaultAll
                ? PreferenceUtil.getBundlingIncludedPackages(appContext)
                : Collections.emptySet();

        final int totalItems = allItems.size();
        int processedCount = 0;
        int currentStreakStart = 0;
        final int BATCH_SIZE = 500;

        while (currentStreakStart < totalItems) {
            if ((processedCount & 63) == 0 && !PreferenceUtil.isBundlingEnabled(appContext)) {
                break;
            }

            BundleScanItem firstInStreak = allItems.get(currentStreakStart);
            String pkg = firstInStreak.packageName;
            String currentDateGroup = DateUtils.getDateGroupKey(firstInStreak.timestamp);
            int streakEnd = currentStreakStart + 1;

            while (streakEnd < totalItems) {
                BundleScanItem next = allItems.get(streakEnd);
                if (pkg != null && pkg.equals(next.packageName) &&
                        currentDateGroup.equals(DateUtils.getDateGroupKey(next.timestamp))) {
                    streakEnd++;
                } else {
                    break;
                }
            }

            int streakLength = streakEnd - currentStreakStart;
            boolean matchesTarget = (targetPackage == null) || targetPackage.equals(pkg);

            if (matchesTarget) {
                boolean appAllowed = pkg != null && (defaultAll
                        ? !excludedPackages.contains(pkg)
                        : includedPackages.contains(pkg));

                if (appAllowed && streakLength >= BUNDLE_MIN_THRESHOLD) {
                    BundleScanItem oldestInStreak = allItems.get(streakEnd - 1);
                    String targetBundleId = "bundle_" + pkg + "_" + oldestInStreak.timestamp + "_" + firstInStreak.id;

                    List<Long> idsToUpdate = new ArrayList<>();
                    for (int i = currentStreakStart; i < streakEnd; i++) {
                        BundleScanItem item = allItems.get(i);
                        if (item.bundleId == null || !targetBundleId.equals(item.bundleId)) {
                            idsToUpdate.add(item.id);
                        }
                    }

                    if (!idsToUpdate.isEmpty()) {
                        for (int b = 0; b < idsToUpdate.size(); b += BATCH_SIZE) {
                            int bEnd = Math.min(b + BATCH_SIZE, idsToUpdate.size());
                            dao.updateBundleIdForIds(idsToUpdate.subList(b, bEnd), targetBundleId);
                        }
                    }
                } else {
                    List<Long> idsToClear = new ArrayList<>();
                    for (int i = currentStreakStart; i < streakEnd; i++) {
                        BundleScanItem item = allItems.get(i);
                        if (item.bundleId != null) {
                            idsToClear.add(item.id);
                        }
                    }

                    if (!idsToClear.isEmpty()) {
                        for (int b = 0; b < idsToClear.size(); b += BATCH_SIZE) {
                            int bEnd = Math.min(b + BATCH_SIZE, idsToClear.size());
                            dao.updateBundleIdForIds(idsToClear.subList(b, bEnd), null);
                        }
                    }
                }
            }

            processedCount += streakLength;
            int progress = (processedCount * 100) / totalItems;
            if (processedCount % 50 == 0 || processedCount == totalItems) {
                NotificationViewModel.setGlobalOperationProgress(
                        NotificationViewModel.OperationProgress.TYPE_BUNDLING, progress);
                if (callback != null) callback.onProgress(progress);
            }

            currentStreakStart = streakEnd;
        }
    }

    private static void enqueueBundlingTask(Context appContext, BundlingCallback callback,
                                            boolean showProgressBar, ThrowingTask task) {
        pendingTasks.incrementAndGet();
        try {
            BUNDLE_EXECUTOR.execute(() -> {
                Exception error = null;
                try {
                    if (showProgressBar) {
                        NotificationViewModel.setGlobalOperationProgress(
                                NotificationViewModel.OperationProgress.TYPE_BUNDLING, 0);
                    }
                    if (callback != null) callback.onProgress(0);

                    task.run();
                    AppDatabase.getInstance(appContext).checkpointWal();

                    if (showProgressBar) {
                        NotificationViewModel.setGlobalOperationProgress(
                                NotificationViewModel.OperationProgress.TYPE_BUNDLING, 100);
                    }
                    if (callback != null) callback.onProgress(100);

                    if (showProgressBar) {
                        try {
                            Thread.sleep(250);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                    }
                } catch (Exception e) {
                    error = e;
                } finally {
                    PreferenceUtil.bumpBundlingConfigVersion(appContext);
                    int remaining = pendingTasks.decrementAndGet();
                    if (remaining <= 0) {
                        if (remaining < 0) pendingTasks.set(0);
                        NotificationViewModel.setGlobalOperationProgress(
                                NotificationViewModel.OperationProgress.TYPE_NONE, -1);
                        NotificationViewModel.clearDecryptedCache();
                    }
                }

                if (callback != null) {
                    if (error != null) {
                        callback.onError(error);
                    } else {
                        callback.onComplete();
                    }
                }
            });
        } catch (Throwable t) {
            int remaining = pendingTasks.decrementAndGet();
            if (remaining <= 0) {
                if (remaining < 0) pendingTasks.set(0);
                NotificationViewModel.setGlobalOperationProgress(
                        NotificationViewModel.OperationProgress.TYPE_NONE, -1);
            }
            if (callback != null) {
                callback.onError(t instanceof Exception ? (Exception) t : new RuntimeException(t));
            }
        }
    }
}
