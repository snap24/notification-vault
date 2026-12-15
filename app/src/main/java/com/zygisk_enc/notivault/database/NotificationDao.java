package com.zygisk_enc.notivault.database;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Delete;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import java.util.List;

@Dao
public interface NotificationDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    long insert(NotificationEntity notification);

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    List<Long> insertAll(List<NotificationEntity> notifications);

    @Delete
    void delete(NotificationEntity notification);

    @Query("DELETE FROM notifications WHERE id = :id")
    void deleteById(long id);

    @Query("DELETE FROM notifications WHERE isFavorite = 0")
    void deleteAll();

    @Query("SELECT MAX(id) FROM notifications")
    Long getMaxId();

    @Query("SELECT imagePath FROM notifications WHERE isFavorite = 0 AND id <= :maxId AND timestamp <= :cutOffTime AND imagePath IS NOT NULL")
    List<String> getDeletableImagePathsUpTo(long maxId, long cutOffTime);

    @Query("SELECT COUNT(*) FROM notifications WHERE isFavorite = 0 AND id <= :maxId AND timestamp <= :cutOffTime")
    int getCountUpTo(long maxId, long cutOffTime);

    @Query("DELETE FROM notifications WHERE id IN (SELECT id FROM notifications WHERE isFavorite = 0 AND id <= :maxId AND timestamp <= :cutOffTime LIMIT :limit)")
    int deleteBatchUpTo(long maxId, long cutOffTime, int limit);

    @Query("DELETE FROM notifications WHERE isFavorite = 0 AND id <= :maxId AND timestamp <= :cutOffTime")
    void deleteAllUpTo(long maxId, long cutOffTime);

    @Query("DELETE FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0")
    void deleteOlderThan(long timestamp);

    @Query("DELETE FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0 AND packageName NOT IN (:excludedPackages)")
    void deleteOlderThanExcludingPackages(long timestamp, List<String> excludedPackages);

    @Query("SELECT imagePath FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0 AND packageName NOT IN (:excludedPackages) AND imagePath IS NOT NULL")
    List<String> getOldImagePathsExcludingPackages(long timestamp, List<String> excludedPackages);

    @Query("DELETE FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0 AND packageName = :packageName")
    void deleteOlderThanForPackage(long timestamp, String packageName);

    @Query("SELECT imagePath FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0 AND packageName = :packageName AND imagePath IS NOT NULL")
    List<String> getOldImagePathsForPackage(long timestamp, String packageName);

    @Query("DELETE FROM notifications WHERE id IN (:ids)")
    void deleteByIds(List<Long> ids);

    public static class AutoDeleteCandidate {
        public long id;
        public String packageName;
        public int userId;
        public String imagePath;
    }

    @Query("SELECT id, packageName, userId, imagePath FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0")
    List<AutoDeleteCandidate> getAutoDeleteCandidatesSync(long timestamp);

    @Query("DELETE FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0 " +
           "AND (CASE WHEN userId = 0 THEN packageName ELSE (packageName || '#' || userId) END) NOT IN (:excludedRuleKeys)")
    void deleteOlderThanExcludingRuleKeys(long timestamp, List<String> excludedRuleKeys);

    @Query("SELECT imagePath FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0 AND imagePath IS NOT NULL " +
           "AND (CASE WHEN userId = 0 THEN packageName ELSE (packageName || '#' || userId) END) NOT IN (:excludedRuleKeys)")
    List<String> getOldImagePathsExcludingRuleKeys(long timestamp, List<String> excludedRuleKeys);

    @Query("DELETE FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0 AND packageName = :packageName AND userId = :userId")
    void deleteOlderThanForPackageAndUser(long timestamp, String packageName, int userId);

    @Query("SELECT imagePath FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0 AND packageName = :packageName AND userId = :userId AND imagePath IS NOT NULL")
    List<String> getOldImagePathsForPackageAndUser(long timestamp, String packageName, int userId);

    @Query("DELETE FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0 AND packageName IN (:packages)")
    void deleteOlderThanForPackages(long timestamp, List<String> packages);

    @Query("SELECT imagePath FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0 AND packageName IN (:packages) AND imagePath IS NOT NULL")
    List<String> getOldImagePathsForPackages(long timestamp, List<String> packages);

    @Query("SELECT imagePath FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0 AND imagePath IS NOT NULL")
    List<String> getOldImagePaths(long timestamp);

    @Query("SELECT imagePath FROM notifications WHERE isFavorite = 0 AND imagePath IS NOT NULL")
    List<String> getAllDeletableImagePaths();

    @Query("SELECT imagePath FROM notifications WHERE timestamp >= :startTime AND timestamp <= :endTime AND isFavorite = 0 AND imagePath IS NOT NULL")
    List<String> getImagePathsForDateRange(long startTime, long endTime);

    @Query("SELECT COUNT(*) FROM notifications WHERE packageName = :packageName AND userId = :userId AND id <= :maxId")
    int getCountForPackageAndUserUpTo(String packageName, int userId, long maxId);

    @Query("SELECT id FROM notifications WHERE packageName = :packageName AND userId = :userId AND id <= :maxId LIMIT :limit")
    List<Long> getIdsForPackageAndUserUpTo(String packageName, int userId, long maxId, int limit);

    @Query("SELECT COUNT(*) FROM notifications WHERE packageName IN (:packages) AND id <= :maxId")
    int getCountForPackagesUpTo(List<String> packages, long maxId);

    @Query("SELECT id FROM notifications WHERE packageName IN (:packages) AND id <= :maxId LIMIT :limit")
    List<Long> getIdsForPackagesUpTo(List<String> packages, long maxId, int limit);

    @Query("SELECT imagePath FROM notifications WHERE id IN (:ids) AND imagePath IS NOT NULL AND imagePath != ''")
    List<String> getImagePathsForIds(List<Long> ids);

    @Query("DELETE FROM notifications WHERE id IN (:ids)")
    int deleteByIdsCount(List<Long> ids);

    @androidx.room.Transaction
    default int deleteChunkByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return 0;
        return deleteByIdsCount(ids);
    }

    @Query("DELETE FROM notifications WHERE packageName = :packageName AND userId = :userId")
    void deleteByPackageAndUser(String packageName, int userId);

    @Query("SELECT imagePath FROM notifications WHERE packageName = :packageName AND userId = :userId AND imagePath IS NOT NULL")
    List<String> getImagePathsForPackageAndUser(String packageName, int userId);

    @Query("DELETE FROM notifications WHERE timestamp >= :startTime AND timestamp <= :endTime AND isFavorite = 0")
    void deleteByDateRange(long startTime, long endTime);

    @Query("DELETE FROM notifications WHERE packageName IN (:packages)")
    void deleteByPackages(List<String> packages);

    @Query("SELECT imagePath FROM notifications WHERE packageName IN (:packages) AND imagePath IS NOT NULL")
    List<String> getImagePathsForPackages(List<String> packages);

    @Query("SELECT * FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND (:dateStart IS NULL OR :dateEnd IS NULL OR (timestamp >= :dateStart AND timestamp <= :dateEnd)) " +
           "AND (:useDateList = 0 OR strftime('%Y-%m-%d', timestamp / 1000, 'unixepoch', 'localtime') IN (:selectedLocalDates)) " +
           "ORDER BY timestamp DESC, id DESC LIMIT :limit")
    LiveData<List<NotificationEntity>> getAllNotifications(
            int limit, Long dateStart, Long dateEnd, int profileMode, int useDateList, List<String> selectedLocalDates);

    @Query("SELECT * FROM notifications ORDER BY timestamp DESC, id DESC")
    List<NotificationEntity> getAllNotificationsSync();

    @Query("SELECT * FROM notifications " +
           "WHERE packageName = :packageName " +
           "AND ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND (:dateStart IS NULL OR :dateEnd IS NULL OR (timestamp >= :dateStart AND timestamp <= :dateEnd)) " +
           "AND (:useDateList = 0 OR strftime('%Y-%m-%d', timestamp / 1000, 'unixepoch', 'localtime') IN (:selectedLocalDates)) " +
           "ORDER BY timestamp DESC, id DESC LIMIT :limit")
    LiveData<List<NotificationEntity>> getNotificationsByPackage(
            String packageName, int limit, Long dateStart, Long dateEnd, int profileMode, int useDateList, List<String> selectedLocalDates);

    @Query("SELECT * FROM notifications WHERE (title LIKE '%' || :query || '%' OR text LIKE '%' || :query || '%' OR appName LIKE '%' || :query || '%') ORDER BY timestamp DESC, id DESC")
    LiveData<List<NotificationEntity>> searchNotifications(String query);

    @Query("SELECT * FROM notifications " +
           "WHERE id IN (SELECT docid FROM notifications_fts WHERE notifications_fts MATCH :ftsQuery) " +
           "AND (:packageName IS NULL OR packageName = :packageName) " +
           "AND (:isFavoriteOnly = 0 OR isFavorite = 1) " +
           "AND ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND (:dateStart IS NULL OR :dateEnd IS NULL OR (timestamp >= :dateStart AND timestamp <= :dateEnd)) " +
           "AND (:useDateList = 0 OR strftime('%Y-%m-%d', timestamp / 1000, 'unixepoch', 'localtime') IN (:selectedLocalDates)) " +
           "ORDER BY timestamp DESC, id DESC LIMIT :limit")
    LiveData<List<NotificationEntity>> searchByFts(
            String ftsQuery, String packageName, int isFavoriteOnly, int limit,
            Long dateStart, Long dateEnd, int profileMode, int useDateList, List<String> selectedLocalDates);

    @Query("SELECT packageName, appName, COUNT(*) as count, userId FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "GROUP BY packageName, userId ORDER BY count DESC")
    LiveData<List<AppSummary>> getAppSummaries(int profileMode);

    @Query("UPDATE notifications SET isRead = 1 WHERE id = :id")
    void markAsRead(long id);

    @Query("UPDATE notifications SET isFavorite = :isFavorite WHERE id = :id")
    void setFavorite(long id, boolean isFavorite);

    @Query("SELECT COUNT(*) FROM notifications " +
           "WHERE isRead = 0 " +
           "AND ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode))")
    LiveData<Integer> getUnreadCount(int profileMode);

    @Query("SELECT COUNT(*) FROM notifications")
    int getTotalCountSync();

    @Query("SELECT COUNT(*) FROM notifications WHERE timestamp >= :startTimestamp")
    LiveData<Integer> getCountSince(long startTimestamp);

    @Query("SELECT COUNT(*) FROM notifications WHERE timestamp >= :startTimestamp")
    int getCountSinceSync(long startTimestamp);

    @Query("SELECT COUNT(*) FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND timestamp >= :startTimestamp")
    int getCountSinceSync(long startTimestamp, int profileMode);

    @Query("SELECT COUNT(*) FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND timestamp >= :startTimestamp AND timestamp <= :endTimestamp")
    int getCountBetweenSync(long startTimestamp, long endTimestamp, int profileMode);

    @Query("SELECT COUNT(*) FROM notifications " +
           "WHERE isFavorite = 1 " +
           "AND ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND timestamp >= :startTimestamp AND timestamp <= :endTimestamp")
    int getFavoritesCountBetweenSync(long startTimestamp, long endTimestamp, int profileMode);

    @Query("SELECT * FROM notifications ORDER BY timestamp DESC, id DESC LIMIT :limit")
    List<NotificationEntity> getRecentNotificationsSync(int limit);

    @Query("SELECT * FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "ORDER BY timestamp DESC, id DESC LIMIT :limit")
    List<NotificationEntity> getRecentNotificationsSync(int limit, int profileMode);

    @Query("SELECT * FROM notifications WHERE packageName = :packageName ORDER BY timestamp DESC, id DESC LIMIT :limit")
    List<NotificationEntity> getRecentNotificationsByPackageSync(String packageName, int limit);

    @Query("SELECT * FROM notifications " +
           "WHERE packageName = :packageName " +
           "AND ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "ORDER BY timestamp DESC, id DESC LIMIT :limit")
    List<NotificationEntity> getRecentNotificationsByPackageSync(String packageName, int limit, int profileMode);

    @Query("SELECT packageName, appName, COUNT(*) as count, userId FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "GROUP BY packageName, userId ORDER BY count DESC")
    List<AppSummary> getAppSummariesSync(int profileMode);

    @Query("SELECT packageName, appName, COUNT(*) as count, userId FROM notifications GROUP BY packageName, userId ORDER BY count DESC")
    List<AppSummary> getAppSummariesSync();

    public static class StatsAggregate {
        public int totalCount;
        public int favoritesCount;
        public int unreadCount;
        public int duplicateMergedCount;
        public int mediaCount;
        public int personalCount;
        public int workCount;
        public Long minTimestamp;
    }

    public static class VaultHealthAggregate {
        public int totalRecords;
        public int totalMediaRows;
    }

    @Query("SELECT " +
           "COUNT(*) AS totalCount, " +
           "COALESCE(SUM(CASE WHEN isFavorite = 1 THEN 1 ELSE 0 END), 0) AS favoritesCount, " +
           "COALESCE(SUM(CASE WHEN isRead = 0 THEN 1 ELSE 0 END), 0) AS unreadCount, " +
           "COALESCE(SUM(CASE WHEN duplicateCount > 1 THEN duplicateCount - 1 ELSE 0 END), 0) AS duplicateMergedCount, " +
           "COALESCE(SUM(CASE WHEN imagePath IS NOT NULL AND imagePath != '' THEN 1 ELSE 0 END), 0) AS mediaCount, " +
           "COALESCE(SUM(CASE WHEN userId = 0 THEN 1 ELSE 0 END), 0) AS personalCount, " +
           "COALESCE(SUM(CASE WHEN userId != 0 THEN 1 ELSE 0 END), 0) AS workCount, " +
           "MIN(timestamp) AS minTimestamp " +
           "FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND timestamp >= :startTimestamp AND timestamp <= :endTimestamp " +
           "AND (:useDateList = 0 OR strftime('%Y-%m-%d', timestamp / 1000, 'unixepoch', 'localtime') IN (:selectedLocalDates))")
    StatsAggregate getStatsAggregateBetweenSync(
            long startTimestamp, long endTimestamp, int profileMode, int useDateList, List<String> selectedLocalDates);

    @Query("SELECT " +
           "COUNT(*) AS totalRecords, " +
           "COALESCE(SUM(CASE WHEN imagePath IS NOT NULL AND imagePath != '' THEN 1 ELSE 0 END), 0) AS totalMediaRows " +
           "FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode))")
    VaultHealthAggregate getVaultHealthSync(int profileMode);

    @Query("SELECT packageName, appName, COUNT(*) as count, userId FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND timestamp >= :startTimestamp AND timestamp <= :endTimestamp " +
           "GROUP BY packageName, userId ORDER BY count DESC LIMIT :limit")
    List<AppSummary> getTopAppsBetweenSync(long startTimestamp, long endTimestamp, int limit, int profileMode);

    @Query("SELECT packageName, appName, COUNT(*) as count, userId FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND timestamp >= :startTimestamp AND timestamp <= :endTimestamp " +
           "AND (:useDateList = 0 OR strftime('%Y-%m-%d', timestamp / 1000, 'unixepoch', 'localtime') IN (:selectedLocalDates)) " +
           "GROUP BY packageName, userId ORDER BY count DESC LIMIT :limit")
    List<AppSummary> getTopAppsBetweenFilteredSync(
            long startTimestamp, long endTimestamp, int limit, int profileMode, int useDateList, List<String> selectedLocalDates);

    @Query("SELECT timestamp FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND timestamp >= :startTimestamp AND timestamp <= :endTimestamp ORDER BY timestamp ASC")
    List<Long> getTimestampsBetweenSync(long startTimestamp, long endTimestamp, int profileMode);

    @Query("SELECT timestamp FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND timestamp >= :startTimestamp AND timestamp <= :endTimestamp " +
           "AND (:useDateList = 0 OR strftime('%Y-%m-%d', timestamp / 1000, 'unixepoch', 'localtime') IN (:selectedLocalDates)) " +
           "ORDER BY timestamp ASC")
    List<Long> getTimestampsBetweenFilteredSync(
            long startTimestamp, long endTimestamp, int profileMode, int useDateList, List<String> selectedLocalDates);

    @Query("SELECT DISTINCT strftime('%Y-%m-%d', timestamp / 1000, 'unixepoch', 'localtime') " +
           "FROM notifications WHERE timestamp >= :startTimestamp AND timestamp <= :endTimestamp")
    List<String> getLoggedLocalDatesBetweenSync(long startTimestamp, long endTimestamp);

    @Query("SELECT packageName, appName, COUNT(*) as count, userId FROM notifications " +
           "WHERE ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND timestamp >= :startTimestamp GROUP BY packageName, userId ORDER BY count DESC LIMIT :limit")
    LiveData<List<AppSummary>> getTopAppsSince(long startTimestamp, int limit, int profileMode);

    @Query("SELECT * FROM notifications " +
           "WHERE isFavorite = 1 " +
           "AND ((:profileMode = -1) OR (:profileMode = 0 AND userId = 0) OR (:profileMode = 1 AND userId != 0) OR (:profileMode > 1 AND userId = :profileMode)) " +
           "AND (:dateStart IS NULL OR :dateEnd IS NULL OR (timestamp >= :dateStart AND timestamp <= :dateEnd)) " +
           "AND (:useDateList = 0 OR strftime('%Y-%m-%d', timestamp / 1000, 'unixepoch', 'localtime') IN (:selectedLocalDates)) " +
           "ORDER BY timestamp DESC, id DESC LIMIT :limit")
    LiveData<List<NotificationEntity>> getFavorites(
            int limit, Long dateStart, Long dateEnd, int profileMode, int useDateList, List<String> selectedLocalDates);

    @Query("SELECT * FROM notifications WHERE timestamp >= :startTimestamp ORDER BY timestamp DESC, id DESC")
    LiveData<List<NotificationEntity>> getNotificationsSince(long startTimestamp);

    @Query("SELECT MIN(timestamp) FROM notifications")
    LiveData<Long> getOldestTimestamp();

    @Query("SELECT * FROM notifications WHERE id = :id LIMIT 1")
    NotificationEntity getNotificationByIdSync(long id);

    @Query("SELECT * FROM notifications WHERE timestamp < :timestamp AND isFavorite = 0")
    List<NotificationEntity> getNotificationsOlderThanSync(long timestamp);

    @Query("SELECT * FROM notifications WHERE packageName = :packageName AND userId = :userId ORDER BY timestamp DESC, id DESC LIMIT 1")
    NotificationEntity getLastNotificationForPackage(String packageName, int userId);

    @Query("SELECT * FROM notifications ORDER BY timestamp DESC, id DESC LIMIT 1")
    NotificationEntity getLatestNotificationSync();

    @Query("UPDATE notifications SET duplicateCount = :count, timestamp = :timestamp, isRead = 0 WHERE id = :id")
    void updateDuplicate(long id, int count, long timestamp);

    @Query("UPDATE notifications SET text = :text, bigText = :bigText, timestamp = :timestamp, imagePath = :imagePath, duplicateCount = :count, isRead = 0 WHERE id = :id")
    void updatePhotoSession(long id, String text, String bigText, long timestamp, String imagePath, int count);

    public static class BundleScanItem {
        public long id;
        public String packageName;
        public String bundleId;
        public long timestamp;
    }

    @Query("SELECT id, packageName, bundleId, timestamp FROM notifications ORDER BY timestamp DESC, id DESC")
    List<BundleScanItem> getAllBundleScanItemsSync();

    @Query("UPDATE notifications SET bundleId = :bundleId WHERE id IN (:ids)")
    void updateBundleIdForIds(List<Long> ids, String bundleId);

    @Query("UPDATE notifications SET bundleId = NULL WHERE bundleId IS NOT NULL")
    void clearAllBundleIds();

    @Query("UPDATE notifications SET bundleId = NULL WHERE packageName = :packageName AND bundleId IS NOT NULL")
    void clearBundleIdsForPackage(String packageName);

    @Query("SELECT * FROM notifications WHERE bundleId = :bundleId ORDER BY timestamp DESC, id DESC")
    List<NotificationEntity> getNotificationsByBundleIdSync(String bundleId);

    @androidx.room.Update
    void updateAll(List<NotificationEntity> notifications);

    @Query("SELECT * FROM notifications WHERE title LIKE '%:%' OR text LIKE '%:%' OR bigText LIKE '%:%'")
    List<NotificationEntity> getLegacyEncryptedNotificationsSync();

    @Query("SELECT COUNT(*) FROM notifications WHERE title LIKE '%:%' OR text LIKE '%:%' OR bigText LIKE '%:%'")
    int getLegacyEncryptedCountSync();

    @androidx.room.Delete
    void deleteAllEntities(List<NotificationEntity> notifications);

    public static class MediaRowItem {
        public String packageName;
        public String appName;
        public int userId;
        public String imagePath;
    }

    @Query("SELECT packageName, appName, userId, imagePath FROM notifications WHERE imagePath IS NOT NULL AND imagePath != ''")
    List<MediaRowItem> getAllMediaRowsSync();

    @Query("SELECT DISTINCT imagePath FROM notifications WHERE imagePath IS NOT NULL AND imagePath != ''")
    List<String> getAllDistinctImagePathsSync();

    @Query("UPDATE notifications SET imagePath = NULL WHERE imagePath IS NOT NULL")
    void clearAllImagePaths();

    @Query("UPDATE notifications SET imagePath = NULL WHERE packageName = :packageName AND userId = :userId AND imagePath IS NOT NULL")
    void clearImagePathsForPackageAndUser(String packageName, int userId);

    public static class NotificationMediaRow {
        public long id;
        public String imagePath;
        public long timestamp;
    }

    @Query("SELECT id, imagePath, timestamp FROM notifications WHERE packageName = :packageName AND userId = :userId AND imagePath IS NOT NULL AND imagePath != '' ORDER BY timestamp DESC, id DESC")
    List<NotificationMediaRow> getMediaRowsForPackageAndUserSync(String packageName, int userId);

    @Query("UPDATE notifications SET imagePath = :imagePath WHERE id = :id")
    void updateImagePathById(long id, String imagePath);
}
