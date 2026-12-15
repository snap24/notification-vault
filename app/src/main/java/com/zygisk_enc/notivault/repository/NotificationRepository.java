package com.zygisk_enc.notivault.repository;

import android.app.Application;
import androidx.lifecycle.LiveData;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.AppSummary;
import com.zygisk_enc.notivault.database.NotificationDao;
import com.zygisk_enc.notivault.database.NotificationEntity;
import com.zygisk_enc.notivault.database.AppRuleDao;
import com.zygisk_enc.notivault.database.AppRuleEntity;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class NotificationRepository {

    private static final ExecutorService DB_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "NotiVault-RepoDB");
        return thread;
    });

    private final Application application;
    private final NotificationDao dao;
    private final AppRuleDao ruleDao;
    private final ExecutorService executor;

    public NotificationRepository(Application application) {
        this.application = application;
        AppDatabase db = AppDatabase.getInstance(application);
        dao = db.notificationDao();
        ruleDao = db.appRuleDao();
        this.executor = DB_EXECUTOR;
    }

    public static boolean isClearingAllActive() {
        return com.zygisk_enc.notivault.service.ClearAllService.isClearingInProgress();
    }

    public void insert(NotificationEntity entity) {
        executor.execute(() -> {
            dao.insert(entity);
            com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(application);
        });
    }

    public void delete(NotificationEntity entity) {
        executor.execute(() -> {
            deleteNotificationImage(entity.imagePath);
            dao.delete(entity);
            com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(application);
        });
    }

    public void deleteById(long id) {
        executor.execute(() -> {
            NotificationEntity entity = dao.getNotificationByIdSync(id);
            if (entity != null) {
                deleteNotificationImage(entity.imagePath);
                dao.delete(entity);
                com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(application);
            }
        });
    }

    public static final int DELETE_BATCH_SIZE = 500;
    public static final int SQLITE_IN_CLAUSE_CHUNK_SIZE = 500;

    public interface ProgressCallback {
        void onProgress(int progress);
        void onComplete();
        default void onError(@androidx.annotation.NonNull Throwable error) {}
    }

    public void deleteAll() {
        deleteAll(null);
    }

    public void deleteAll(ProgressCallback callback) {
        executor.execute(() -> {
            android.os.PowerManager pm = (android.os.PowerManager) application.getSystemService(android.content.Context.POWER_SERVICE);
            android.os.PowerManager.WakeLock wakeLock = null;
            if (pm != null) {
                try {
                    wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "NotiVault:DeletionWakeLock");
                    wakeLock.acquire(180 * 1000L); // Hold for up to 3 minutes
                } catch (Exception ignored) {}
            }

            try {
                if (callback != null) callback.onProgress(0);
                Long maxIdObj = dao.getMaxId();
                if (maxIdObj == null || maxIdObj <= 0) {
                    if (callback != null) {
                        callback.onProgress(100);
                        callback.onComplete();
                    }
                    return;
                }
                final long maxId = maxIdObj;
                final long cutOffTime = System.currentTimeMillis();

                int totalCount = dao.getCountUpTo(maxId, cutOffTime);
                if (totalCount <= 0) {
                    if (callback != null) {
                        callback.onProgress(100);
                        callback.onComplete();
                    }
                    return;
                }

                // 0% -> 10%: Clean media attachments
                if (callback != null) callback.onProgress(5);
                List<String> imagePaths = dao.getDeletableImagePathsUpTo(maxId, cutOffTime);
                deleteNotificationImagesParallel(imagePaths);
                if (callback != null) callback.onProgress(10);

                // 10% -> 75%: Delete records in measured batches with calculated accurate progress
                AppDatabase db = AppDatabase.getInstance(application);
                final int BATCH_SIZE = 500;
                int deletedSoFar = 0;
                int lastReportedProgress = 10;

                while (deletedSoFar < totalCount) {
                    int deleted = dao.deleteBatchUpTo(maxId, cutOffTime, BATCH_SIZE);
                    if (deleted <= 0) {
                        break;
                    }
                    deletedSoFar += deleted;
                    int progress = 10 + (int) (((long) deletedSoFar * 65) / totalCount);
                    if (progress > lastReportedProgress) {
                        lastReportedProgress = Math.min(75, progress);
                        if (callback != null) callback.onProgress(lastReportedProgress);
                    }
                }

                // Sweep any remaining records
                dao.deleteAllUpTo(maxId, cutOffTime);
                if (callback != null) callback.onProgress(75);

                // 75% -> 80%: Prepare checkpoint
                if (callback != null) callback.onProgress(80);

                // 80% -> 100%: SQLite VACUUM and WAL truncate
                db.checkpointAndVacuum();

                if (callback != null) callback.onProgress(100);
                com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(application);
            } catch (Throwable t) {
                t.printStackTrace();
                if (callback != null) callback.onError(t);
            } finally {
                if (wakeLock != null && wakeLock.isHeld()) {
                    try {
                        wakeLock.release();
                    } catch (Exception ignored) {}
                }
                if (callback != null) callback.onComplete();
            }
        });
    }

    public void deleteOlderThan(long timestamp) {
        executor.execute(() -> {
            List<NotificationEntity> list = dao.getNotificationsOlderThanSync(timestamp);
            if (list != null) {
                List<String> paths = new java.util.ArrayList<>();
                for (NotificationEntity entity : list) {
                    if (entity.imagePath != null) paths.add(entity.imagePath);
                }
                deleteNotificationImagesParallel(paths);
            }
            dao.deleteOlderThan(timestamp);
            AppDatabase.getInstance(application).checkpointAndVacuum();
            com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(application);
        });
    }

    public void deleteOlderThanForPackages(long timestamp, List<String> packages) {
        executor.execute(() -> {
            if (packages == null || packages.isEmpty()) return;
            List<String> imagePaths = dao.getOldImagePathsForPackages(timestamp, packages);
            deleteNotificationImagesParallel(imagePaths);
            dao.deleteOlderThanForPackages(timestamp, packages);
            AppDatabase.getInstance(application).checkpointAndVacuum();
            com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(application);
        });
    }

    public void deleteByDateRange(long startTime, long endTime) {
        deleteByDateRange(startTime, endTime, null);
    }

    public void deleteByDateRange(long startTime, long endTime, ProgressCallback callback) {
        executor.execute(() -> {
            try {
                if (callback != null) callback.onProgress(15);
                List<String> imagePaths = dao.getImagePathsForDateRange(startTime, endTime);
                deleteNotificationImagesParallel(imagePaths);
                if (callback != null) callback.onProgress(45);

                AppDatabase db = AppDatabase.getInstance(application);
                db.runInTransaction(() -> {
                    dao.deleteByDateRange(startTime, endTime);
                });
                if (callback != null) callback.onProgress(75);

                db.checkpointAndVacuum();

                if (callback != null) callback.onProgress(100);
                com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(application);
            } catch (Throwable t) {
                t.printStackTrace();
                if (callback != null) callback.onError(t);
            } finally {
                if (callback != null) callback.onComplete();
            }
        });
    }

    public void deleteByDays(java.util.Collection<Long> daysUtc) {
        deleteByDays(daysUtc, null);
    }

    public void deleteByDays(java.util.Collection<Long> daysUtc, ProgressCallback callback) {
        executor.execute(() -> {
            try {
                if (daysUtc == null || daysUtc.isEmpty()) return;
                if (callback != null) callback.onProgress(15);

                java.util.List<String> candidateImagePaths = new java.util.ArrayList<>();
                java.util.List<long[]> ranges = new java.util.ArrayList<>(daysUtc.size());
                for (Long dayUtc : daysUtc) {
                    if (dayUtc == null) continue;
                    java.util.Calendar utc = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
                    utc.setTimeInMillis(dayUtc);
                    java.util.Calendar local = java.util.Calendar.getInstance();
                    local.set(utc.get(java.util.Calendar.YEAR), utc.get(java.util.Calendar.MONTH), utc.get(java.util.Calendar.DAY_OF_MONTH), 0, 0, 0);
                    local.set(java.util.Calendar.MILLISECOND, 0);
                    long start = local.getTimeInMillis();
                    local.add(java.util.Calendar.DAY_OF_YEAR, 1);
                    long end = local.getTimeInMillis() - 1;
                    ranges.add(new long[]{start, end});
                    java.util.List<String> dayImages = dao.getImagePathsForDateRange(start, end);
                    if (dayImages != null) {
                        candidateImagePaths.addAll(dayImages);
                    }
                }

                AppDatabase db = AppDatabase.getInstance(application);
                db.runInTransaction(() -> {
                    for (long[] range : ranges) {
                        dao.deleteByDateRange(range[0], range[1]);
                    }
                });
                if (callback != null) callback.onProgress(45);

                if (!candidateImagePaths.isEmpty()) {
                    java.io.File filesDir = application.getFilesDir();
                    java.util.Set<String> stillReferenced = com.zygisk_enc.notivault.util.MediaStorageHelper
                            .collectRemainingMediaPaths(dao, filesDir);
                    java.util.Set<String> unreferencedAbs = new java.util.HashSet<>();
                    for (String raw : candidateImagePaths) {
                        if (raw == null || raw.trim().isEmpty()) continue;
                        for (String token : raw.split("\\|")) {
                            String trimmed = token.trim();
                            if (trimmed.isEmpty()) continue;
                            String abs = com.zygisk_enc.notivault.util.MediaStorageHelper
                                    .resolveMediaFile(filesDir, trimmed).getAbsolutePath();
                            if (!stillReferenced.contains(abs)) {
                                unreferencedAbs.add(abs);
                            }
                        }
                    }
                    if (!unreferencedAbs.isEmpty()) {
                        deleteNotificationImagesParallel(new java.util.ArrayList<>(unreferencedAbs));
                    }
                }
                if (callback != null) callback.onProgress(75);

                db.checkpointAndVacuum();
                if (callback != null) callback.onProgress(100);
                com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(application);
            } catch (Throwable t) {
                t.printStackTrace();
                if (callback != null) callback.onError(t);
            } finally {
                if (callback != null) callback.onComplete();
            }
        });
    }

    public interface LoggedDatesCallback {
        void onDatesLoaded(java.util.Set<String> loggedDates);
    }

    public void getLoggedLocalDatesBetweenAsync(long startTimestamp, long endTimestamp, LoggedDatesCallback callback) {
        executor.execute(() -> {
            java.util.Set<String> dates = getLoggedLocalDatesBetweenSync(startTimestamp, endTimestamp);
            if (callback != null) {
                callback.onDatesLoaded(dates);
            }
        });
    }

    public java.util.Set<String> getLoggedLocalDatesBetweenSync(long startTimestamp, long endTimestamp) {
        java.util.Set<String> result = new java.util.HashSet<>();
        try {
            List<String> raw = dao.getLoggedLocalDatesBetweenSync(startTimestamp, endTimestamp);
            if (raw != null) {
                result.addAll(raw);
            }
        } catch (Exception ignored) {}
        return result;
    }

    private void deleteNotificationImagesParallel(List<String> imagePaths) {
        if (imagePaths == null || imagePaths.isEmpty()) return;
        int cores = com.zygisk_enc.notivault.util.AppExecutor.getCpuCores();
        int total = imagePaths.size();
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(cores);
        int chunkSize = Math.max(10, (total + cores - 1) / cores);

        for (int c = 0; c < cores; c++) {
            final int startIdx = c * chunkSize;
            final int endIdx = Math.min(startIdx + chunkSize, total);
            if (startIdx >= total) {
                latch.countDown();
                continue;
            }

            com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
                try {
                    for (int i = startIdx; i < endIdx; i++) {
                        deleteNotificationImage(imagePaths.get(i));
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        try {
            latch.await();
        } catch (InterruptedException ignored) {}
    }

    private void deleteNotificationImage(String imagePath) {
        if (imagePath != null && !imagePath.isEmpty()) {
            String[] paths = imagePath.split("\\|");
            for (String path : paths) {
                String trimmed = path.trim();
                if (!trimmed.isEmpty()) {
                    try {
                        java.io.File file = new java.io.File(trimmed);
                        if (file.exists()) {
                            file.delete();
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }
            }
        }
    }

    public void deleteByPackages(java.util.List<String> packages) {
        deleteByPackages(packages, null);
    }

    public void deleteByPackages(java.util.List<String> packages, ProgressCallback callback) {
        executor.execute(() -> {
            if (packages == null || packages.isEmpty()) {
                if (callback != null) callback.onComplete();
                return;
            }
            java.util.List<java.util.List<String>> slices = sliceList(packages, SQLITE_IN_CLAUSE_CHUNK_SIZE);
            runChunkedDeletion(callback, new ChunkedDeleteTarget() {
                @Override
                public int countRowsUpTo(long maxId) {
                    int sum = 0;
                    for (java.util.List<String> slice : slices) {
                        sum += dao.getCountForPackagesUpTo(slice, maxId);
                    }
                    return sum;
                }

                @Override
                public void deleteAllSlices(long maxId, int totalRows, ProgressCallback cb) {
                    int deletedSoFar = 0;
                    int lastReported = 5;
                    for (java.util.List<String> slice : slices) {
                        while (true) {
                            java.util.List<Long> batchIds = dao.getIdsForPackagesUpTo(slice, maxId, DELETE_BATCH_SIZE);
                            if (batchIds == null || batchIds.isEmpty()) break;
                            int deleted = deleteBatchAndImages(batchIds);
                            if (deleted <= 0) break;
                            deletedSoFar += deleted;
                            lastReported = publishBatchProgress(cb, deletedSoFar, totalRows, lastReported);
                        }
                    }
                }
            });
        });
    }

    public void deleteByAppSummaries(java.util.List<com.zygisk_enc.notivault.database.AppSummary> apps) {
        deleteByAppSummaries(apps, null);
    }

    public void deleteByAppSummaries(java.util.List<com.zygisk_enc.notivault.database.AppSummary> apps, ProgressCallback callback) {
        executor.execute(() -> {
            if (apps == null || apps.isEmpty()) {
                if (callback != null) callback.onComplete();
                return;
            }
            runChunkedDeletion(callback, new ChunkedDeleteTarget() {
                @Override
                public int countRowsUpTo(long maxId) {
                    int sum = 0;
                    for (com.zygisk_enc.notivault.database.AppSummary app : apps) {
                        if (app == null || app.packageName == null) continue;
                        sum += dao.getCountForPackageAndUserUpTo(app.packageName, app.userId, maxId);
                    }
                    return sum;
                }

                @Override
                public void deleteAllSlices(long maxId, int totalRows, ProgressCallback cb) {
                    int deletedSoFar = 0;
                    int lastReported = 5;
                    for (com.zygisk_enc.notivault.database.AppSummary app : apps) {
                        if (app == null || app.packageName == null) continue;
                        while (true) {
                            java.util.List<Long> batchIds = dao.getIdsForPackageAndUserUpTo(
                                    app.packageName, app.userId, maxId, DELETE_BATCH_SIZE);
                            if (batchIds == null || batchIds.isEmpty()) break;
                            int deleted = deleteBatchAndImages(batchIds);
                            if (deleted <= 0) break;
                            deletedSoFar += deleted;
                            lastReported = publishBatchProgress(cb, deletedSoFar, totalRows, lastReported);
                        }
                    }
                }
            });
        });
    }

    private interface ChunkedDeleteTarget {
        int countRowsUpTo(long maxId);
        void deleteAllSlices(long maxId, int totalRows, ProgressCallback callback);
    }

    private void runChunkedDeletion(ProgressCallback callback, ChunkedDeleteTarget target) {
        android.os.PowerManager pm = (android.os.PowerManager) application.getSystemService(android.content.Context.POWER_SERVICE);
        android.os.PowerManager.WakeLock wakeLock = null;
        if (pm != null) {
            try {
                wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "NotiVault:AppDeletionWakeLock");
                wakeLock.acquire(180 * 1000L);
            } catch (Exception ignored) {}
        }

        try {
            if (callback != null) callback.onProgress(5);
            Long maxIdObj = dao.getMaxId();
            if (maxIdObj == null || maxIdObj <= 0) {
                if (callback != null) callback.onProgress(100);
                return;
            }
            long maxId = maxIdObj;
            int totalRows = target.countRowsUpTo(maxId);
            if (totalRows <= 0) {
                if (callback != null) callback.onProgress(100);
                return;
            }

            target.deleteAllSlices(maxId, totalRows, callback);
            if (callback != null) callback.onProgress(85);

            AppDatabase.getInstance(application).checkpointAndVacuum();
            if (callback != null) callback.onProgress(100);
            com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(application);
        } catch (Throwable t) {
            t.printStackTrace();
            if (callback != null) callback.onError(t);
        } finally {
            if (wakeLock != null && wakeLock.isHeld()) {
                try {
                    wakeLock.release();
                } catch (Exception ignored) {}
            }
            if (callback != null) callback.onComplete();
        }
    }

    private int deleteBatchAndImages(java.util.List<Long> batchIds) {
        java.util.List<String> batchPaths = dao.getImagePathsForIds(batchIds);
        int deleted = dao.deleteChunkByIds(batchIds);
        if (batchPaths != null && !batchPaths.isEmpty()) {
            deleteNotificationImagesParallel(batchPaths);
        }
        return deleted;
    }

    private static int publishBatchProgress(ProgressCallback callback, int deletedSoFar, int totalRows, int lastReported) {
        if (callback == null || totalRows <= 0) return lastReported;
        int progress = 5 + (int) (((long) Math.min(deletedSoFar, totalRows) * 80L) / totalRows);
        progress = Math.min(85, Math.max(lastReported, progress));
        if (progress > lastReported) {
            callback.onProgress(progress);
            return progress;
        }
        return lastReported;
    }

    public static <T> java.util.List<java.util.List<T>> sliceList(java.util.List<T> items, int chunkSize) {
        java.util.List<java.util.List<T>> slices = new java.util.ArrayList<>();
        if (items == null || items.isEmpty()) return slices;
        int size = Math.max(1, chunkSize);
        for (int i = 0; i < items.size(); i += size) {
            slices.add(items.subList(i, Math.min(i + size, items.size())));
        }
        return slices;
    }

    public void markAsRead(long id) {
        executor.execute(() -> dao.markAsRead(id));
    }

    public void setFavorite(long id, boolean isFavorite) {
        executor.execute(() -> dao.setFavorite(id, isFavorite));
    }

    private static List<String> normalizeDateList(List<String> dates) {
        return (dates == null || dates.isEmpty()) ? java.util.Collections.singletonList("") : dates;
    }

    public LiveData<List<NotificationEntity>> getAllNotifications(
            int limit, Long dateStart, Long dateEnd, int profileMode, int useDateList, List<String> selectedLocalDates) {
        return dao.getAllNotifications(limit, dateStart, dateEnd, profileMode, useDateList, normalizeDateList(selectedLocalDates));
    }

    public LiveData<List<NotificationEntity>> getAllNotifications(int limit, Long dateStart, Long dateEnd, int profileMode) {
        return getAllNotifications(limit, dateStart, dateEnd, profileMode, 0, null);
    }

    public LiveData<List<NotificationEntity>> getAllNotifications(int limit, Long dateStart, Long dateEnd) {
        return getAllNotifications(limit, dateStart, dateEnd, -1, 0, null);
    }

    public LiveData<List<NotificationEntity>> getNotificationsByPackage(
            String packageName, int limit, Long dateStart, Long dateEnd, int profileMode, int useDateList, List<String> selectedLocalDates) {
        return dao.getNotificationsByPackage(packageName, limit, dateStart, dateEnd, profileMode, useDateList, normalizeDateList(selectedLocalDates));
    }

    public LiveData<List<NotificationEntity>> getNotificationsByPackage(String packageName, int limit, Long dateStart, Long dateEnd, int profileMode) {
        return getNotificationsByPackage(packageName, limit, dateStart, dateEnd, profileMode, 0, null);
    }

    public LiveData<List<NotificationEntity>> getNotificationsByPackage(String packageName, int limit, Long dateStart, Long dateEnd) {
        return getNotificationsByPackage(packageName, limit, dateStart, dateEnd, -1, 0, null);
    }

    public LiveData<List<NotificationEntity>> searchNotifications(String query) {
        return dao.searchNotifications(query);
    }

    public LiveData<List<NotificationEntity>> searchByFts(
            String ftsQuery, String packageName, int isFavoriteOnly, int limit,
            Long dateStart, Long dateEnd, int profileMode, int useDateList, List<String> selectedLocalDates) {
        return dao.searchByFts(ftsQuery, packageName, isFavoriteOnly, limit, dateStart, dateEnd, profileMode, useDateList, normalizeDateList(selectedLocalDates));
    }

    public LiveData<List<NotificationEntity>> searchByFts(String ftsQuery, String packageName, int isFavoriteOnly, int limit, Long dateStart, Long dateEnd, int profileMode) {
        return searchByFts(ftsQuery, packageName, isFavoriteOnly, limit, dateStart, dateEnd, profileMode, 0, null);
    }

    public LiveData<List<AppSummary>> getAppSummaries(int profileMode) {
        return dao.getAppSummaries(profileMode);
    }

    public LiveData<List<AppSummary>> getAppSummaries() {
        return dao.getAppSummaries(-1);
    }

    public List<AppSummary> getAppSummariesSync(int profileMode) {
        return dao.getAppSummariesSync(profileMode);
    }

    public List<AppSummary> getAppSummariesSync() {
        return dao.getAppSummariesSync(-1);
    }

    public LiveData<Integer> getUnreadCount(int profileMode) {
        return dao.getUnreadCount(profileMode);
    }

    public LiveData<Integer> getUnreadCount() {
        return dao.getUnreadCount(-1);
    }

    public LiveData<Integer> getCountSince(long startTimestamp) {
        return dao.getCountSince(startTimestamp);
    }

    public LiveData<List<AppSummary>> getTopAppsSince(long startTimestamp, int limit, int profileMode) {
        return dao.getTopAppsSince(startTimestamp, limit, profileMode);
    }

    public LiveData<List<AppSummary>> getTopAppsSince(long startTimestamp, int limit) {
        return dao.getTopAppsSince(startTimestamp, limit, -1);
    }

    public LiveData<List<NotificationEntity>> getFavorites(
            int limit, Long dateStart, Long dateEnd, int profileMode, int useDateList, List<String> selectedLocalDates) {
        return dao.getFavorites(limit, dateStart, dateEnd, profileMode, useDateList, normalizeDateList(selectedLocalDates));
    }

    public LiveData<List<NotificationEntity>> getFavorites(int limit, Long dateStart, Long dateEnd, int profileMode) {
        return getFavorites(limit, dateStart, dateEnd, profileMode, 0, null);
    }

    public LiveData<List<NotificationEntity>> getFavorites(int limit, Long dateStart, Long dateEnd) {
        return getFavorites(limit, dateStart, dateEnd, -1, 0, null);
    }

    public LiveData<List<NotificationEntity>> getNotificationsSince(long startTimestamp) {
        return dao.getNotificationsSince(startTimestamp);
    }

    public LiveData<Long> getOldestTimestamp() {
        return dao.getOldestTimestamp();
    }

    // App Rules Operations
    public void insertRule(AppRuleEntity rule) {
        executor.execute(() -> ruleDao.insert(rule));
    }

    public void deleteRule(AppRuleEntity rule) {
        executor.execute(() -> ruleDao.delete(rule));
    }

    public void deleteRuleByPackage(String packageName) {
        executor.execute(() -> ruleDao.deleteByPackage(packageName));
    }

    public LiveData<AppRuleEntity> getRule(String packageName) {
        return ruleDao.getRule(packageName);
    }

    public LiveData<List<AppRuleEntity>> getAllRules() {
        return ruleDao.getAllRules();
    }
}
