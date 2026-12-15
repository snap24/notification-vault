package com.zygisk_enc.notivault.viewmodel;

import android.app.Application;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.MediatorLiveData;
import com.zygisk_enc.notivault.database.AppSummary;
import com.zygisk_enc.notivault.database.NotificationEntity;
import com.zygisk_enc.notivault.database.AppRuleEntity;
import com.zygisk_enc.notivault.repository.NotificationRepository;
import com.zygisk_enc.notivault.util.EncryptionHelper;
import java.util.List;

public class NotificationViewModel extends AndroidViewModel {

    private final NotificationRepository repository;
    private final MutableLiveData<String> searchQuery = new MutableLiveData<>("");
    private final MutableLiveData<String> filterPackage = new MutableLiveData<>(null);
    private final MutableLiveData<Boolean> filterFavorites = new MutableLiveData<>(false);
    private final MutableLiveData<Long> filterDateStart = new MutableLiveData<>(null);
    private final MutableLiveData<Long> filterDateEnd = new MutableLiveData<>(null);
    private final MutableLiveData<List<Long>> filterSelectedDaysUtc = new MutableLiveData<>(null);
    private final MutableLiveData<Integer> filterProfileMode = new MutableLiveData<>(0);
    private final MutableLiveData<Boolean> scrollToTopEvent = new MutableLiveData<>(false);
    private final MutableLiveData<Boolean> openSearchEvent = new MutableLiveData<>(false);
    private final MediatorLiveData<List<NotificationEntity>> notifications = new MediatorLiveData<>();
    private LiveData<List<NotificationEntity>> currentSource = null;
    private final MediatorLiveData<List<AppSummary>> appSummaries = new MediatorLiveData<>();
    private final LiveData<Integer> unreadCount;
    private final java.util.concurrent.atomic.AtomicBoolean isClearingAll = new java.util.concurrent.atomic.AtomicBoolean(false);
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile boolean isCleared = false;
    private final androidx.lifecycle.Observer<Integer> clearAllObserver;

    public boolean isClearingAll() {
        return isClearingAll.get();
    }

    public static class DecryptedText {
        public final String title;
        public final String text;
        public final String bigText;
        public DecryptedText(String title, String text, String bigText) {
            this.title = title;
            this.text = text;
            this.bigText = bigText;
        }
    }
    private static final android.util.LruCache<Long, DecryptedText> decryptedCache = new android.util.LruCache<>(25000);
    private static final MutableLiveData<Long> cacheInvalidationEvent = new MutableLiveData<>(0L);

    public static void clearDecryptedCache() {
        decryptedCache.evictAll();
        com.zygisk_enc.notivault.widget.NotificationFeedService.invalidateWidgetDecryptedCaches();
        cacheInvalidationEvent.postValue(System.currentTimeMillis());
    }

    public LiveData<Long> getCacheInvalidationEvent() {
        return cacheInvalidationEvent;
    }

    public static class OperationProgress {
        public static final int TYPE_NONE = 0;
        public static final int TYPE_DECRYPTING = 1;
        public static final int TYPE_DELETING = 2;
        public static final int TYPE_IMPORTING = 3;
        public static final int TYPE_BUNDLING = 4;

        public final int type;
        public final int progress;

        public OperationProgress(int type, int progress) {
            this.type = type;
            this.progress = progress;
        }
    }

    private static final MutableLiveData<OperationProgress> globalOperationProgress =
            new MutableLiveData<>(new OperationProgress(OperationProgress.TYPE_NONE, -1));

    public static void setGlobalOperationProgress(int type, int progress) {
        globalOperationProgress.postValue(new OperationProgress(type, progress));
    }

    private static final MutableLiveData<Boolean> postImportVerificationTrigger =
            new MutableLiveData<>(null);

    public static void triggerPostImportVerification() {
        postImportVerificationTrigger.postValue(true);
    }

    public LiveData<Boolean> getPostImportVerificationTrigger() {
        return postImportVerificationTrigger;
    }

    public void clearPostImportVerificationTrigger() {
        postImportVerificationTrigger.postValue(null);
    }

    public static final int PAGE_SIZE = 3000;
    private static final java.util.concurrent.ExecutorService COORDINATOR_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "NotiVault-VMCoordinator"));
    private final MutableLiveData<Integer> loadProgress = new MutableLiveData<>(-1);
    private final MutableLiveData<OperationProgress> operationProgress = globalOperationProgress;
    private final java.util.concurrent.atomic.AtomicLong currentRunToken = new java.util.concurrent.atomic.AtomicLong(0L);
    private volatile List<NotificationEntity> lastRawList = null;
    private final MutableLiveData<Integer> filterLimit = new MutableLiveData<>(PAGE_SIZE);

    public LiveData<Integer> getLoadProgress() {
        return loadProgress;
    }

    public LiveData<OperationProgress> getOperationProgress() {
        return operationProgress;
    }

    private boolean isBatchingUpdates = false;

    private LiveData<List<AppSummary>> currentAppSummariesSource = null;

    public NotificationViewModel(Application application) {
        super(application);
        repository = new NotificationRepository(application);
        int initialProfileMode = com.zygisk_enc.notivault.util.ProfileUtil.hasWorkProfile(application)
                ? com.zygisk_enc.notivault.util.PreferenceUtil.getActiveProfileMode(application)
                : com.zygisk_enc.notivault.util.ProfileUtil.MODE_PERSONAL;
        filterProfileMode.setValue(initialProfileMode);

        updateAppSummariesSource();
        unreadCount = repository.getUnreadCount();

        notifications.addSource(searchQuery, query -> {
            if (!isBatchingUpdates) {
                resetLimit();
                updateSource();
            }
        });
        notifications.addSource(filterPackage, pkg -> { if (!isBatchingUpdates) { resetLimit(); updateSource(); } });
        notifications.addSource(filterFavorites, favs -> { if (!isBatchingUpdates) { resetLimit(); updateSource(); } });
        notifications.addSource(filterDateStart, date -> { if (!isBatchingUpdates) { resetLimit(); updateSource(); } });
        notifications.addSource(filterDateEnd, date -> { if (!isBatchingUpdates) { resetLimit(); updateSource(); } });
        notifications.addSource(filterSelectedDaysUtc, days -> { if (!isBatchingUpdates) { resetLimit(); updateSource(); } });
        notifications.addSource(filterProfileMode, mode -> {
            if (!isBatchingUpdates) {
                resetLimit();
                updateAppSummariesSource();
                updateSource();
            }
        });
        notifications.addSource(filterLimit, limit -> {
            if (!isBatchingUpdates && !isResettingLimit) {
                updateSource();
            }
        });
        notifications.addSource(cacheInvalidationEvent, token -> {
            if (token != null && token > 0) {
                lastRawList = null;
                updateSource();
            }
        });

        // Connect to ClearAllService in case deletion was running in background
        if (com.zygisk_enc.notivault.service.ClearAllService.isClearingInProgress()) {
            isClearingAll.set(true);
            java.util.List<NotificationEntity> empty = new java.util.ArrayList<>();
            authoritativeSnapshot = empty;
            notifications.setValue(empty);
            appSummaries.setValue(new java.util.ArrayList<>());
            int curProg = com.zygisk_enc.notivault.service.ClearAllService.getCurrentProgress();
            operationProgress.setValue(new OperationProgress(OperationProgress.TYPE_DELETING, Math.max(0, curProg)));
        }

        clearAllObserver = progress -> {
            if (isCleared) return;
            if (progress != null && progress >= 0) {
                isClearingAll.set(true);
                java.util.List<NotificationEntity> empty = new java.util.ArrayList<>();
                authoritativeSnapshot = empty;
                notifications.postValue(empty);
                appSummaries.postValue(new java.util.ArrayList<>());
                operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_DELETING, progress));
            } else if (isClearingAll.get()) {
                isClearingAll.set(false);
                operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_NONE, -1));
                mainHandler.post(() -> {
                    if (isCleared) return;
                    updateSource();
                    refreshAppSummaries();
                });
            }
        };
        com.zygisk_enc.notivault.service.ClearAllService.getProgressLiveData().observeForever(clearAllObserver);
    }

    @Override
    protected void onCleared() {
        isCleared = true;
        com.zygisk_enc.notivault.service.ClearAllService.getProgressLiveData().removeObserver(clearAllObserver);
        mainHandler.removeCallbacksAndMessages(null);
        super.onCleared();
    }

    private void updateAppSummariesSource() {
        if (currentAppSummariesSource != null) {
            appSummaries.removeSource(currentAppSummariesSource);
        }
        int mode = filterProfileMode.getValue() != null ? filterProfileMode.getValue() : 0;
        currentAppSummariesSource = repository.getAppSummaries(mode);
        appSummaries.addSource(currentAppSummariesSource, list -> {
            if (isClearingAll.get()) {
                appSummaries.setValue(new java.util.ArrayList<>());
                return;
            }
            appSummaries.setValue(list != null ? list : new java.util.ArrayList<>());
        });
    }

    private void postDecryptionProgress(long runToken, int progress) {
        if (runToken != currentRunToken.get()) return;
        OperationProgress currentOp = operationProgress.getValue();
        if (currentOp != null && (currentOp.type == OperationProgress.TYPE_DELETING || currentOp.type == OperationProgress.TYPE_IMPORTING || currentOp.type == OperationProgress.TYPE_BUNDLING) && currentOp.progress >= 0) {
            return;
        }
        int clampedProgress = Math.min(100, Math.max(0, progress));
        loadProgress.postValue(clampedProgress);
        operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_DECRYPTING, clampedProgress));
    }

    private void clearOperationProgress(long runToken) {
        if (runToken != currentRunToken.get()) return;
        OperationProgress currentOp = operationProgress.getValue();
        if (currentOp != null && (currentOp.type == OperationProgress.TYPE_DELETING || currentOp.type == OperationProgress.TYPE_IMPORTING || currentOp.type == OperationProgress.TYPE_BUNDLING) && currentOp.progress >= 0) {
            return;
        }
        loadProgress.postValue(-1);
        operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_NONE, -1));
    }

    private boolean isResettingLimit = false;

    // The notifications value that is known to reflect the current filters. Used so a newly
    // opened screen can tell a fresh snapshot from a stale one and avoid rendering wrong data.
    private volatile List<NotificationEntity> authoritativeSnapshot = null;

    public boolean isSnapshotCurrent(List<NotificationEntity> snapshot) {
        return snapshot != null && snapshot == authoritativeSnapshot;
    }

    private void resetLimit() {
        if (filterLimit.getValue() != null && filterLimit.getValue() == PAGE_SIZE) {
            return;
        }
        isResettingLimit = true;
        filterLimit.setValue(PAGE_SIZE);
        isResettingLimit = false;
    }

    private void updateSource() {
        if (currentSource != null) {
            notifications.removeSource(currentSource);
        }

        lastRawList = null;
        authoritativeSnapshot = null;
        currentRunToken.incrementAndGet();

        String rawQuery = searchQuery.getValue();
        boolean isSearching = rawQuery != null && !rawQuery.trim().isEmpty();
        int limit = filterLimit.getValue() != null ? filterLimit.getValue() : PAGE_SIZE;
        Long dateStart = filterDateStart.getValue();
        Long dateEnd = filterDateEnd.getValue();
        List<Long> selectedDays = filterSelectedDaysUtc.getValue();
        boolean nonContiguous = selectedDays != null
                && selectedDays.size() > 1
                && selectedDays.size() <= 900
                && !com.zygisk_enc.notivault.util.MultiDateCalendarLogic.isContiguousCalendarSpan(selectedDays);
        int useDateList = nonContiguous ? 1 : 0;
        List<String> dateKeyList = nonContiguous
                ? com.zygisk_enc.notivault.util.MultiDateCalendarLogic.toLocalDateKeyList(selectedDays)
                : java.util.Collections.singletonList("");
        int profileMode = filterProfileMode.getValue() != null ? filterProfileMode.getValue() : 0;

        Boolean favs = filterFavorites.getValue();
        int favsOnly = (favs != null && favs) ? 1 : 0;
        String pkg = filterPackage.getValue();
        if (pkg != null && pkg.isEmpty()) pkg = null;

        if (isSearching) {
            String ftsQuery = com.zygisk_enc.notivault.util.FtsQueryHelper.buildPrefixMatchQuery(rawQuery);
            if (ftsQuery == null) {
                if (favsOnly == 1) {
                    currentSource = repository.getFavorites(limit, dateStart, dateEnd, profileMode, useDateList, dateKeyList);
                } else if (pkg != null) {
                    currentSource = repository.getNotificationsByPackage(pkg, limit, dateStart, dateEnd, profileMode, useDateList, dateKeyList);
                } else {
                    currentSource = repository.getAllNotifications(limit, dateStart, dateEnd, profileMode, useDateList, dateKeyList);
                }
            } else {
                currentSource = repository.searchByFts(ftsQuery, pkg, favsOnly, limit, dateStart, dateEnd, profileMode, useDateList, dateKeyList);
            }
        } else if (favsOnly == 1) {
            currentSource = repository.getFavorites(limit, dateStart, dateEnd, profileMode, useDateList, dateKeyList);
        } else if (pkg != null) {
            currentSource = repository.getNotificationsByPackage(pkg, limit, dateStart, dateEnd, profileMode, useDateList, dateKeyList);
        } else {
            currentSource = repository.getAllNotifications(limit, dateStart, dateEnd, profileMode, useDateList, dateKeyList);
        }

        notifications.addSource(currentSource, list -> {
            if (isClearingAll.get()) {
                notifications.setValue(new java.util.ArrayList<>());
                return;
            }
            final long runToken = currentRunToken.incrementAndGet();

            if (list == null) {
                notifications.setValue(null);
                lastRawList = null;
                return;
            }

            List<NotificationEntity> previousList = lastRawList;
            if (isListIdentical(list, previousList)) {
                return;
            }
            final int previousCount = previousList != null ? previousList.size() : 0;
            lastRawList = list;

            COORDINATOR_EXECUTOR.execute(() -> {
                try {
                    while (com.zygisk_enc.notivault.util.BundleManager.isBundlingInProgress()) {
                        if (runToken != currentRunToken.get() || isClearingAll.get()) return;
                        try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                    }
                    if (runToken != currentRunToken.get() || isClearingAll.get()) return;

                    final int total = list.size();
                    if (total == 0) {
                        if (runToken == currentRunToken.get()) {
                            loadProgress.postValue(-1);
                            OperationProgress currentOp = operationProgress.getValue();
                            if (currentOp == null || currentOp.type == OperationProgress.TYPE_DECRYPTING || currentOp.type == OperationProgress.TYPE_NONE) {
                                operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_NONE, -1));
                            }
                            java.util.List<NotificationEntity> empty = new java.util.ArrayList<>();
                            authoritativeSnapshot = empty;
                            notifications.postValue(empty);
                        }
                        return;
                    }

                    // Only surface decryption progress when this pass actually has to run
                    // AES/GCM. On re-entry or a filter change the text is already in the
                    // LruCache, so posting 0..100 here would just make the progress ring
                    // flash for a couple of frames.
                    final boolean showProgress = anyNeedsDecryption(list);
                    if (showProgress) {
                        postDecryptionProgress(runToken, 0);
                    }

                    final boolean isAppendedBatch = (total > previousCount && previousCount > 0);
                    final int batchStartIndex = isAppendedBatch ? previousCount : 0;
                    final int batchSize = isAppendedBatch ? (total - previousCount) : total;

                    String query = searchQuery.getValue();
                    final String lowerQuery = query != null ? query.toLowerCase(java.util.Locale.getDefault()).trim() : "";
                    final boolean searchingMode = !lowerQuery.isEmpty();

                    final int cores = com.zygisk_enc.notivault.util.AppExecutor.getCpuCores();
                    final java.util.concurrent.atomic.AtomicInteger processedInBatch = new java.util.concurrent.atomic.AtomicInteger(0);
                    final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(cores);

                    final int chunkSize = Math.max(25, (total + cores - 1) / cores);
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
                                    if (runToken != currentRunToken.get()) return;
                                    NotificationEntity entity = list.get(i);
                                    decryptEntity(entity);
                                    if (showProgress && i >= batchStartIndex) {
                                        int done = processedInBatch.incrementAndGet();
                                        if (done % 25 == 0 || done == batchSize) {
                                            int progress = Math.min(99, (done * 100) / batchSize);
                                            postDecryptionProgress(runToken, progress);
                                        }
                                    }
                                }
                            } finally {
                                latch.countDown();
                            }
                        });
                    }

                    latch.await();
                    if (runToken != currentRunToken.get()) return;

                    java.util.List<NotificationEntity> filteredList = new java.util.ArrayList<>(total);
                    for (int i = 0; i < total; i++) {
                        NotificationEntity entity = list.get(i);
                        if (matchesQuery(entity, searchingMode, lowerQuery)) {
                            filteredList.add(entity);
                        }
                    }

                    if (runToken == currentRunToken.get()) {
                        prefetchFeedIcons(filteredList);
                        authoritativeSnapshot = filteredList;
                        notifications.postValue(filteredList);
                        if (showProgress) {
                            postDecryptionProgress(runToken, 100);
                        }
                        clearOperationProgress(runToken);
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                    clearOperationProgress(runToken);
                }
            });
        });
    }

    public LiveData<List<NotificationEntity>> getNotifications() {
        return notifications;
    }

    public LiveData<Integer> getFilterLimit() {
        return filterLimit;
    }

    public void loadNextPage() {
        Integer current = filterLimit.getValue();
        if (current != null) {
            filterLimit.setValue(current + PAGE_SIZE);
        }
    }

    public LiveData<Boolean> getFilterFavorites() {
        return filterFavorites;
    }

    public void setFilterFavorites(boolean favoritesOnly) {
        Boolean current = filterFavorites.getValue();
        if (current != null && current == favoritesOnly) {
            return;
        }
        // Going from "all" to "favorites only" is a strict narrowing, so apply it to the
        // already-decrypted snapshot immediately. Otherwise the Logs screen would render
        // the previous (unfiltered) list for a few frames while the DB query runs.
        List<NotificationEntity> narrowed = null;
        if (favoritesOnly && (current == null || !current)) {
            narrowed = narrowCachedSnapshot(entity -> entity.isFavorite);
        }
        filterFavorites.setValue(favoritesOnly);
        if (narrowed != null) {
            authoritativeSnapshot = narrowed;
        }
    }

    public LiveData<List<AppSummary>> getAppSummaries() {
        return appSummaries;
    }

    public LiveData<Integer> getProfileMode() {
        return filterProfileMode;
    }

    public void setProfileMode(int mode) {
        Integer current = filterProfileMode.getValue();
        if (current != null && current == mode) {
            return;
        }
        com.zygisk_enc.notivault.util.PreferenceUtil.setActiveProfileMode(getApplication(), mode);
        filterProfileMode.setValue(mode);
    }

    public void toggleProfileMode() {
        int next = com.zygisk_enc.notivault.util.PreferenceUtil.getNextProfileMode(getApplication());
        setProfileMode(next);
    }

    public void refreshAppSummaries() {
        com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
            if (isClearingAll.get()) {
                appSummaries.postValue(new java.util.ArrayList<>());
                return;
            }
            int mode = filterProfileMode.getValue() != null ? filterProfileMode.getValue() : 0;
            List<AppSummary> list = repository.getAppSummariesSync(mode);
            appSummaries.postValue(list != null ? list : new java.util.ArrayList<>());
        });
    }

    public LiveData<Integer> getUnreadCount() {
        return unreadCount;
    }

    public LiveData<String> getSearchQuery() {
        return searchQuery;
    }

    public void setSearchQuery(String query) {
        String current = searchQuery.getValue();
        if ((query == null && current == null) || (query != null && query.equals(current))) {
            return;
        }
        if (query != null && query.trim().isEmpty()) {
            if (current != null && !current.isEmpty()) {
                searchQuery.setValue(null);
            }
            return;
        }
        searchQuery.setValue(query);
    }

    public void setDateFilter(Long start, Long end) {
        Long currentStart = filterDateStart.getValue();
        Long currentEnd = filterDateEnd.getValue();
        List<Long> currentDays = filterSelectedDaysUtc.getValue();
        boolean startSame = (start == null && currentStart == null) || (start != null && start.equals(currentStart));
        boolean endSame = (end == null && currentEnd == null) || (end != null && end.equals(currentEnd));
        boolean daysAlreadyNull = (start == null && end == null) ? (currentDays == null) : true;
        if (startSame && endSame && daysAlreadyNull) {
            return;
        }
        isBatchingUpdates = true;
        try {
            filterSelectedDaysUtc.setValue(null);
            filterDateStart.setValue(start);
            filterDateEnd.setValue(end);
        } finally {
            isBatchingUpdates = false;
        }
        resetLimit();
        updateSource();
    }

    public void setMultiDateFilter(java.util.Collection<Long> daysUtc) {
        if (daysUtc == null || daysUtc.isEmpty()) {
            setDateFilter(null, null);
            return;
        }
        java.util.TreeSet<Long> uniqueSorted = new java.util.TreeSet<>();
        for (Long day : daysUtc) {
            if (day != null) uniqueSorted.add(day);
        }
        if (uniqueSorted.isEmpty()) {
            setDateFilter(null, null);
            return;
        }
        long[] bounds = com.zygisk_enc.notivault.util.MultiDateCalendarLogic.getOuterLocalBounds(uniqueSorted);
        if (bounds == null) {
            setDateFilter(null, null);
            return;
        }
        List<Long> newList = new java.util.ArrayList<>(uniqueSorted);
        List<Long> currentList = filterSelectedDaysUtc.getValue();
        if (newList.equals(currentList)) {
            return;
        }
        isBatchingUpdates = true;
        try {
            filterDateStart.setValue(bounds[0]);
            filterDateEnd.setValue(bounds[1]);
            filterSelectedDaysUtc.setValue(newList);
        } finally {
            isBatchingUpdates = false;
        }
        resetLimit();
        updateSource();
    }

    public LiveData<Long> getFilterDateStart() {
        return filterDateStart;
    }

    public LiveData<List<Long>> getFilterSelectedDaysUtc() {
        return filterSelectedDaysUtc;
    }

    public void setFilterPackage(String packageName) {
        String current = filterPackage.getValue();
        if ((packageName == null && current == null) || (packageName != null && packageName.equals(current))) {
            return;
        }
        resetLimit();
        lastRawList = null;
        currentRunToken.incrementAndGet();
        // Narrowing from "all apps" to a single app is a strict subset, so apply it to the
        // already-decrypted snapshot immediately. The Logs screen can then render the
        // correct filtered list on its first frame instead of flashing every other app.
        boolean narrowingToApp = (current == null || current.isEmpty())
                && packageName != null && !packageName.isEmpty();
        List<NotificationEntity> narrowed = null;
        if (narrowingToApp) {
            narrowed = narrowCachedSnapshot(entity -> packageName.equals(entity.packageName));
        }
        filterPackage.setValue(packageName);
        if (narrowed != null) {
            authoritativeSnapshot = narrowed;
        }
    }

    /**
     * Synchronously filters the currently displayed (already decrypted) notifications with the
     * given predicate and publishes the result, so an incoming screen can render it immediately.
     * The authoritative Room query still runs afterwards and replaces this optimistic snapshot.
     *
     * @return the published narrowed list, or null when no optimistic snapshot was applied.
     */
    private List<NotificationEntity> narrowCachedSnapshot(java.util.function.Predicate<NotificationEntity> predicate) {
        if (!isSnapshotCurrent(notifications.getValue()) || isClearingAll.get()) return null;
        List<NotificationEntity> snapshot = notifications.getValue();
        if (snapshot == null || snapshot.isEmpty()) return null;
        List<NotificationEntity> narrowed = new java.util.ArrayList<>(snapshot.size());
        for (NotificationEntity entity : snapshot) {
            if (predicate.test(entity)) {
                narrowed.add(entity);
            }
        }
        // If nothing matches in the loaded window, let the real query decide: the database
        // may still contain matching rows older than the currently loaded page.
        if (narrowed.isEmpty()) return null;
        notifications.setValue(narrowed);
        return narrowed;
    }

    /**
     * Switches to the notification feed for a single package, clearing any conflicting
     * favorites, date range, or search filters and scrolling to the top.
     */
    public void showAppLogs(String packageName) {
        if (packageName == null || packageName.isEmpty()) return;
        if (Boolean.TRUE.equals(filterFavorites.getValue())
                || filterDateStart.getValue() != null
                || filterDateEnd.getValue() != null
                || (filterSelectedDaysUtc.getValue() != null && !filterSelectedDaysUtc.getValue().isEmpty())
                || (searchQuery.getValue() != null && !searchQuery.getValue().isEmpty())) {
            isBatchingUpdates = true;
            try {
                searchQuery.setValue(null);
                filterFavorites.setValue(false);
                filterDateStart.setValue(null);
                filterDateEnd.setValue(null);
                filterSelectedDaysUtc.setValue(null);
                filterPackage.setValue(packageName);
            } finally {
                isBatchingUpdates = false;
            }
            resetLimit();
            updateSource();
        } else {
            setFilterPackage(packageName);
        }
        requestScrollToTop();
    }

    /**
     * Returns true when the Logs feed currently has a non-search filter applied
     * (specific app, favorites-only, or date range).
     */
    public boolean hasActiveFeedFilters() {
        String pkg = filterPackage.getValue();
        Boolean favs = filterFavorites.getValue();
        return (pkg != null && !pkg.isEmpty())
                || Boolean.TRUE.equals(favs)
                || filterDateStart.getValue() != null
                || filterDateEnd.getValue() != null
                || (filterSelectedDaysUtc.getValue() != null && !filterSelectedDaysUtc.getValue().isEmpty());
    }

    public void resetAllFilters() {
        boolean changed = false;
        isBatchingUpdates = true;
        try {
            if (searchQuery.getValue() != null && !searchQuery.getValue().isEmpty()) {
                searchQuery.setValue(null);
                changed = true;
            }
            if (filterPackage.getValue() != null && !filterPackage.getValue().isEmpty()) {
                filterPackage.setValue(null);
                changed = true;
            }
            if (filterFavorites.getValue() != null && filterFavorites.getValue()) {
                filterFavorites.setValue(false);
                changed = true;
            }
            if (filterDateStart.getValue() != null || filterDateEnd.getValue() != null || filterSelectedDaysUtc.getValue() != null) {
                filterDateStart.setValue(null);
                filterDateEnd.setValue(null);
                filterSelectedDaysUtc.setValue(null);
                changed = true;
            }
        } finally {
            isBatchingUpdates = false;
        }
        if (changed) {
            resetLimit();
            updateSource();
        }
    }

    /**
     * Unconditionally resets feed filters/page window, clears cached decrypted state,
     * and forces Room + Stats + Apps summaries to reload immediately (e.g. after backup import).
     */
    public void forceRefreshAfterImport() {
        isBatchingUpdates = true;
        try {
            searchQuery.setValue(null);
            filterPackage.setValue(null);
            filterFavorites.setValue(false);
            filterDateStart.setValue(null);
            filterDateEnd.setValue(null);
            filterSelectedDaysUtc.setValue(null);
        } finally {
            isBatchingUpdates = false;
        }
        decryptedCache.evictAll();
        com.zygisk_enc.notivault.adapter.NotificationAdapter.clearImageCache();
        resetLimit();
        authoritativeSnapshot = null;
        updateAppSummariesSource();
        refreshAppSummaries();
        cacheInvalidationEvent.setValue(System.currentTimeMillis());
    }

    public LiveData<Boolean> getScrollToTopEvent() {
        return scrollToTopEvent;
    }

    public void requestScrollToTop() {
        scrollToTopEvent.setValue(true);
    }
    
    public void clearScrollToTopEvent() {
        scrollToTopEvent.setValue(false);
    }

    public LiveData<Boolean> getOpenSearchEvent() {
        return openSearchEvent;
    }

    public void requestOpenSearch() {
        openSearchEvent.setValue(true);
    }

    public void clearOpenSearchEvent() {
        openSearchEvent.setValue(false);
    }

    public void markAsRead(long id) {
        repository.markAsRead(id);
    }

    public void delete(NotificationEntity entity) {
        repository.delete(entity);
    }

    public void deleteById(long id) {
        repository.deleteById(id);
    }

    public void insert(NotificationEntity entity) {
        repository.insert(entity);
    }

    public void deleteAll() {
        if (!isClearingAll.compareAndSet(false, true)) {
            return;
        }

        final long runToken = currentRunToken.incrementAndGet();
        decryptedCache.evictAll();
        lastRawList = null;

        java.util.List<NotificationEntity> empty = new java.util.ArrayList<>();
        authoritativeSnapshot = empty;
        notifications.postValue(empty);
        appSummaries.postValue(new java.util.ArrayList<>());
        searchQuery.postValue(null);
        loadProgress.postValue(-1);
        operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_DELETING, 0));

        com.zygisk_enc.notivault.service.ClearAllService.start(getApplication());
    }

    public void deleteByDateRange(long startTime, long endTime) {
        prepareDeletionState();
        repository.deleteByDateRange(startTime, endTime, createDeletionProgressCallback());
    }

    public void deleteByDays(java.util.Collection<Long> daysUtc) {
        if (daysUtc == null || daysUtc.isEmpty()) return;
        prepareDeletionState();
        repository.deleteByDays(daysUtc, createDeletionProgressCallback());
    }

    private void prepareDeletionState() {
        currentRunToken.incrementAndGet();
        decryptedCache.evictAll();
        lastRawList = null;
        loadProgress.postValue(-1);
        operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_DELETING, 0));
    }

    private NotificationRepository.ProgressCallback createDeletionProgressCallback() {
        return new NotificationRepository.ProgressCallback() {
            @Override
            public void onProgress(int progress) {
                operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_DELETING, progress));
            }

            @Override
            public void onComplete() {
                currentRunToken.incrementAndGet();
                decryptedCache.evictAll();
                lastRawList = null;

                operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_DELETING, 100));
                try { Thread.sleep(100); } catch (InterruptedException ignored) {}
                loadProgress.postValue(-1);
                operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_NONE, -1));

                refreshAppSummaries();
            }
        };
    }

    public void deleteOlderThan(long timestamp) {
        repository.deleteOlderThan(timestamp);
    }

    public void setFavorite(long id, boolean isFavorite) {
        repository.setFavorite(id, isFavorite);
    }

    public LiveData<Integer> getCountSince(long startTimestamp) {
        return repository.getCountSince(startTimestamp);
    }

    public LiveData<List<AppSummary>> getTopAppsSince(long startTimestamp, int limit) {
        return repository.getTopAppsSince(startTimestamp, limit);
    }

    public LiveData<List<NotificationEntity>> getFavorites() {
        int limit = filterLimit.getValue() != null ? filterLimit.getValue() : PAGE_SIZE;
        Long dateStart = filterDateStart.getValue();
        Long dateEnd = filterDateEnd.getValue();
        return repository.getFavorites(limit, dateStart, dateEnd);
    }

    public NotificationRepository getRepository() {
        return repository;
    }

    public LiveData<List<NotificationEntity>> getNotificationsSince(long startTimestamp) {
        return repository.getNotificationsSince(startTimestamp);
    }

    public void getLoggedLocalDatesBetween(
            long startTimestamp,
            long endTimestamp,
            NotificationRepository.LoggedDatesCallback callback) {
        repository.getLoggedLocalDatesBetweenAsync(startTimestamp, endTimestamp, callback);
    }

    public LiveData<Long> getOldestTimestamp() {
        return repository.getOldestTimestamp();
    }

    private final MutableLiveData<String> batchDeleteResultMessage = new MutableLiveData<>();

    public LiveData<String> getBatchDeleteResultMessage() {
        return batchDeleteResultMessage;
    }

    public void clearBatchDeleteResultMessage() {
        batchDeleteResultMessage.setValue(null);
    }

    public void deleteByPackages(List<String> packages) {
        prepareBatchDeletion();
        repository.deleteByPackages(packages, createBatchDeleteCallback(null));
    }

    public void deleteByAppSummaries(List<com.zygisk_enc.notivault.database.AppSummary> apps) {
        deleteByAppSummaries(apps, null);
    }

    public void deleteByAppSummaries(List<com.zygisk_enc.notivault.database.AppSummary> apps, String successMessage) {
        prepareBatchDeletion();
        repository.deleteByAppSummaries(apps, createBatchDeleteCallback(successMessage));
    }

    private void prepareBatchDeletion() {
        currentRunToken.incrementAndGet();
        decryptedCache.evictAll();
        lastRawList = null;
        loadProgress.postValue(-1);
        operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_DELETING, 0));
    }

    private NotificationRepository.ProgressCallback createBatchDeleteCallback(final String successMessage) {
        final java.util.concurrent.atomic.AtomicBoolean hadError = new java.util.concurrent.atomic.AtomicBoolean(false);
        return new NotificationRepository.ProgressCallback() {
            @Override
            public void onProgress(int progress) {
                operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_DELETING, progress));
            }

            @Override
            public void onError(@androidx.annotation.NonNull Throwable error) {
                hadError.set(true);
            }

            @Override
            public void onComplete() {
                currentRunToken.incrementAndGet();
                decryptedCache.evictAll();
                lastRawList = null;

                operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_DELETING, 100));
                try { Thread.sleep(100); } catch (InterruptedException ignored) {}
                loadProgress.postValue(-1);
                operationProgress.postValue(new OperationProgress(OperationProgress.TYPE_NONE, -1));

                refreshAppSummaries();
                if (hadError.get()) {
                    batchDeleteResultMessage.postValue(getApplication().getString(com.zygisk_enc.notivault.R.string.toast_delete_failed));
                } else if (successMessage != null && !successMessage.isEmpty()) {
                    batchDeleteResultMessage.postValue(successMessage);
                }
            }
        };
    }

    public void deleteOlderThanForPackages(long timestamp, List<String> packages) {
        repository.deleteOlderThanForPackages(timestamp, packages);
    }

    public void insertRule(AppRuleEntity rule) {
        repository.insertRule(rule);
    }

    public void deleteRule(AppRuleEntity rule) {
        repository.deleteRule(rule);
    }

    public void deleteRuleByPackage(String packageName) {
        repository.deleteRuleByPackage(packageName);
    }

    public LiveData<AppRuleEntity> getRule(String packageName) {
        return repository.getRule(packageName);
    }

    public LiveData<String> getFilterPackage() {
        return filterPackage;
    }

    public LiveData<List<AppRuleEntity>> getAllRules() {
        return repository.getAllRules();
    }

    public void ensureEntityDecrypted(NotificationEntity entity) {
        if (entity != null) {
            decryptEntity(entity);
        }
    }

    private void decryptEntity(NotificationEntity entity) {
        if (!EncryptionHelper.isEncrypted(entity.title) && 
            !EncryptionHelper.isEncrypted(entity.text) && 
            !EncryptionHelper.isEncrypted(entity.bigText)) {
            entity.decryptedTitle = entity.title;
            entity.decryptedText = entity.text;
            entity.decryptedBigText = entity.bigText;
            return;
        }
        DecryptedText cached = decryptedCache.get(entity.id);
        if (cached != null) {
            entity.decryptedTitle = cached.title;
            entity.decryptedText = cached.text;
            entity.decryptedBigText = cached.bigText;
        } else {
            if (entity.decryptedTitle == null) {
                entity.decryptedTitle = EncryptionHelper.decrypt(entity.title);
            }
            if (entity.decryptedText == null) {
                entity.decryptedText = EncryptionHelper.decrypt(entity.text);
            }
            if (entity.decryptedBigText == null) {
                entity.decryptedBigText = EncryptionHelper.decrypt(entity.bigText);
            }
            decryptedCache.put(entity.id, new DecryptedText(
                    entity.decryptedTitle, entity.decryptedText, entity.decryptedBigText));
        }
    }

    /** Warms the app icons for the rows the feed is about to bind. */
    private void prefetchFeedIcons(List<NotificationEntity> list) {
        if (list == null || list.isEmpty()) return;
        com.zygisk_enc.notivault.util.AppIconLoader loader =
                com.zygisk_enc.notivault.util.AppIconLoader.getInstance(getApplication());
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (int i = 0, n = Math.min(list.size(), 20); i < n; i++) {
            NotificationEntity entity = list.get(i);
            if (seen.add(entity.packageName + "#" + entity.userId)) {
                loader.prefetch(entity.packageName, entity.userId);
            }
        }
    }

    /** True when at least one entity in the batch would have to run real AES/GCM decryption. */
    private static boolean anyNeedsDecryption(List<NotificationEntity> list) {
        for (int i = 0, n = list.size(); i < n; i++) {
            if (needsDecryption(list.get(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean needsDecryption(NotificationEntity entity) {
        // A cache entry covers all three text fields at once.
        if (decryptedCache.get(entity.id) != null) {
            return false;
        }
        if (entity.decryptedTitle == null && EncryptionHelper.isEncrypted(entity.title)) {
            return true;
        }
        if (entity.decryptedText == null && EncryptionHelper.isEncrypted(entity.text)) {
            return true;
        }
        return entity.decryptedBigText == null && EncryptionHelper.isEncrypted(entity.bigText);
    }

    private boolean matchesQuery(NotificationEntity entity, boolean searchingMode, String lowerQuery) {
        int mode = filterProfileMode.getValue() != null ? filterProfileMode.getValue() : 0;
        if (mode == 0 && entity.userId != 0) return false;
        if (mode == 1 && entity.userId == 0) return false;
        if (mode > 1 && entity.userId != mode) return false;
        if (!searchingMode) return true;
        boolean appNameMatches = entity.appName != null && entity.appName.toLowerCase(java.util.Locale.getDefault()).contains(lowerQuery);
        boolean titleMatches = entity.decryptedTitle != null && entity.decryptedTitle.toLowerCase(java.util.Locale.getDefault()).contains(lowerQuery);
        boolean textMatches = entity.decryptedText != null && entity.decryptedText.toLowerCase(java.util.Locale.getDefault()).contains(lowerQuery);
        boolean bigTextMatches = entity.decryptedBigText != null && entity.decryptedBigText.toLowerCase(java.util.Locale.getDefault()).contains(lowerQuery);
        return appNameMatches || titleMatches || textMatches || bigTextMatches;
    }

    private boolean isListIdentical(List<NotificationEntity> list1, List<NotificationEntity> list2) {
        if (list1 == list2) return true;
        if (list1 == null || list2 == null) return false;
        if (list1.size() != list2.size()) return false;
        for (int i = 0; i < list1.size(); i++) {
            NotificationEntity e1 = list1.get(i);
            NotificationEntity e2 = list2.get(i);
            if (e1.id != e2.id ||
                e1.isRead != e2.isRead ||
                e1.isFavorite != e2.isFavorite ||
                e1.duplicateCount != e2.duplicateCount ||
                e1.timestamp != e2.timestamp ||
                !equalsNullable(e1.bundleId, e2.bundleId) ||
                !equalsNullable(e1.imagePath, e2.imagePath)) {
                return false;
            }
        }
        return true;
    }

    private boolean equalsNullable(Object a, Object b) {
        return (a == b) || (a != null && a.equals(b));
    }
}
