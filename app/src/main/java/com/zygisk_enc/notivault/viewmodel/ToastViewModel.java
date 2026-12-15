package com.zygisk_enc.notivault.viewmodel;

import android.app.Application;
import android.util.LruCache;
import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.MediatorLiveData;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.AppSummary;
import com.zygisk_enc.notivault.database.ToastEntity;
import com.zygisk_enc.notivault.repository.NotificationRepository;
import com.zygisk_enc.notivault.util.EncryptionHelper;
import com.zygisk_enc.notivault.util.MultiDateCalendarLogic;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.ArrayList;
import java.util.Set;
import java.util.TreeSet;

public class ToastViewModel extends AndroidViewModel {

    private final AppDatabase database;
    public static final int PAGE_SIZE = 3000;
    private final MutableLiveData<Long> filterDateStart = new MutableLiveData<>(null);
    private final MutableLiveData<Long> filterDateEnd = new MutableLiveData<>(null);
    private final MutableLiveData<List<Long>> filterSelectedDaysUtc = new MutableLiveData<>(null);
    private final MutableLiveData<String> filterPackage = new MutableLiveData<>(null);
    private final MutableLiveData<Integer> filterLimit = new MutableLiveData<>(PAGE_SIZE);
    private final MediatorLiveData<List<ToastEntity>> toasts = new MediatorLiveData<>();
    private LiveData<List<ToastEntity>> currentSource = null;
    private final LiveData<List<AppSummary>> appSummaries;
    private final MutableLiveData<Integer> loadProgress = new MutableLiveData<>(-1);
    private final MutableLiveData<Boolean> isLoading = new MutableLiveData<>(true);
    private final MutableLiveData<Boolean> scrollToTopEvent = new MutableLiveData<>(false);

    private volatile long currentRunToken = 0;
    private long activeFilterGeneration = 0L;
    private volatile long completedResultGeneration = 0L;
    private boolean isUpdatingFilters = false;

    public ToastViewModel(@NonNull Application application) {
        super(application);
        database = AppDatabase.getInstance(application);
        appSummaries = database.toastDao().getToastAppSummaries();

        toasts.addSource(filterDateStart, date -> {
            if (!isUpdatingFilters) {
                bumpFilterGeneration();
                updateSource();
            }
        });
        toasts.addSource(filterDateEnd, date -> {
            if (!isUpdatingFilters) {
                bumpFilterGeneration();
                updateSource();
            }
        });
        toasts.addSource(filterSelectedDaysUtc, days -> {
            if (!isUpdatingFilters) {
                bumpFilterGeneration();
                updateSource();
            }
        });
        toasts.addSource(filterPackage, pkg -> {
            if (!isUpdatingFilters) {
                bumpFilterGeneration();
                updateSource();
            }
        });
        toasts.addSource(filterLimit, limit -> {
            if (!isResettingLimit) {
                updateSource();
            }
        });
    }

    private void bumpFilterGeneration() {
        activeFilterGeneration++;
        lastRawList = null;
        resetLimit();
    }

    public boolean isCurrentResultReady() {
        return completedResultGeneration >= activeFilterGeneration;
    }

    private boolean isResettingLimit = false;

    private void resetLimit() {
        if (filterLimit.getValue() != null && filterLimit.getValue() == PAGE_SIZE) {
            return;
        }
        isResettingLimit = true;
        filterLimit.setValue(PAGE_SIZE);
        isResettingLimit = false;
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

    private void updateSource() {
        if (currentSource != null) {
            toasts.removeSource(currentSource);
        }

        int limit = filterLimit.getValue() != null ? filterLimit.getValue() : PAGE_SIZE;
        Long dateStart = filterDateStart.getValue();
        Long dateEnd = filterDateEnd.getValue();
        List<Long> selectedDays = filterSelectedDaysUtc.getValue();
        boolean nonContiguous = selectedDays != null
                && selectedDays.size() > 1
                && selectedDays.size() <= 900
                && !MultiDateCalendarLogic.isContiguousCalendarSpan(selectedDays);
        int useDateList = nonContiguous ? 1 : 0;
        List<String> dateKeyList = nonContiguous
                ? MultiDateCalendarLogic.toLocalDateKeyList(selectedDays)
                : Collections.singletonList("");
        String pkg = filterPackage.getValue();
        if (pkg != null && pkg.isEmpty()) pkg = null;

        currentSource = database.toastDao().getFilteredToasts(limit, dateStart, dateEnd, useDateList, dateKeyList, pkg);
        toasts.addSource(currentSource, list -> filterAndDecrypt(list));
    }

    public LiveData<List<ToastEntity>> getToasts() {
        return toasts;
    }

    public LiveData<Integer> getLoadProgress() {
        return loadProgress;
    }

    public LiveData<Boolean> getIsLoading() {
        return isLoading;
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

    public void setDateFilter(Long start, Long end) {
        isUpdatingFilters = true;
        filterSelectedDaysUtc.setValue(null);
        filterDateStart.setValue(start);
        filterDateEnd.setValue(end);
        isUpdatingFilters = false;
        bumpFilterGeneration();
        updateSource();
        requestScrollToTop();
    }

    public void setMultiDateFilter(Collection<Long> daysUtc) {
        if (daysUtc == null || daysUtc.isEmpty()) {
            setDateFilter(null, null);
            return;
        }
        TreeSet<Long> uniqueSorted = new TreeSet<>();
        for (Long day : daysUtc) {
            if (day != null) uniqueSorted.add(day);
        }
        if (uniqueSorted.isEmpty()) {
            setDateFilter(null, null);
            return;
        }
        long[] bounds = MultiDateCalendarLogic.getOuterLocalBounds(uniqueSorted);
        if (bounds == null) {
            setDateFilter(null, null);
            return;
        }
        List<Long> newList = new ArrayList<>(uniqueSorted);
        isUpdatingFilters = true;
        filterDateStart.setValue(bounds[0]);
        filterDateEnd.setValue(bounds[1]);
        filterSelectedDaysUtc.setValue(newList);
        isUpdatingFilters = false;
        bumpFilterGeneration();
        updateSource();
        requestScrollToTop();
    }

    public LiveData<List<Long>> getFilterSelectedDaysUtc() {
        return filterSelectedDaysUtc;
    }

    public LiveData<Long> getFilterDateStart() {
        return filterDateStart;
    }

    public void setFilterPackage(String packageName) {
        isUpdatingFilters = true;
        filterPackage.setValue(packageName);
        isUpdatingFilters = false;
        bumpFilterGeneration();
        updateSource();
        requestScrollToTop();
    }

    public LiveData<String> getFilterPackage() {
        return filterPackage;
    }

    public LiveData<List<AppSummary>> getAppSummaries() {
        return appSummaries;
    }

    public void resetAllFilters() {
        isUpdatingFilters = true;
        filterDateStart.setValue(null);
        filterDateEnd.setValue(null);
        filterSelectedDaysUtc.setValue(null);
        filterPackage.setValue(null);
        isUpdatingFilters = false;
        bumpFilterGeneration();
        updateSource();
        requestScrollToTop();
    }

    private List<ToastEntity> lastRawList = null;

    private void filterAndDecrypt(List<ToastEntity> list) {
        final long runToken = ++currentRunToken;
        final long runGeneration = activeFilterGeneration;

        if (list == null) {
            completedResultGeneration = runGeneration;
            toasts.setValue(null);
            lastRawList = null;
            loadProgress.setValue(-1);
            isLoading.setValue(false);
            return;
        }

        final int previousCount = lastRawList != null ? lastRawList.size() : 0;
        lastRawList = list;

        isLoading.setValue(true);

        com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
            if (runToken != currentRunToken) return;

            final int total = list.size();
            if (total == 0) {
                if (runToken == currentRunToken) {
                    completedResultGeneration = runGeneration;
                    toasts.postValue(new ArrayList<>());
                    loadProgress.postValue(-1);
                    isLoading.postValue(false);
                }
                return;
            }

            loadProgress.postValue(0);

            final boolean isAppendedBatch = (total > previousCount && previousCount > 0);
            final int batchStartIndex = isAppendedBatch ? previousCount : 0;
            final int batchSize = isAppendedBatch ? (total - previousCount) : total;

            List<ToastEntity> result = new ArrayList<>(total);

            for (int i = 0; i < total; i++) {
                if (runToken != currentRunToken) return;
                ToastEntity entity = list.get(i);

                if (!EncryptionHelper.isEncrypted(entity.text)) {
                    entity.decryptedText = entity.text;
                } else if (entity.decryptedText == null) {
                    entity.decryptedText = EncryptionHelper.decrypt(entity.text);
                }
                result.add(entity);

                if (i >= batchStartIndex) {
                    int processedInBatch = (i - batchStartIndex) + 1;
                    if (processedInBatch % 25 == 0 || i == total - 1) {
                        int progress = Math.min(99, (processedInBatch * 100) / batchSize);
                        loadProgress.postValue(progress);
                    }
                }
            }

            if (runToken == currentRunToken) {
                completedResultGeneration = runGeneration;
                toasts.postValue(result);
                loadProgress.postValue(100);
                loadProgress.postValue(-1);
                isLoading.postValue(false);
            }
        });
    }

    public void clearAllToasts() {
        final long runToken = ++currentRunToken;
        toasts.postValue(new ArrayList<>());
        loadProgress.postValue(-1);
        isLoading.postValue(false);
        com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
            database.toastDao().deleteAll();
            database.checkpointAndVacuum();
        });
    }

    public void deleteByDays(Collection<Long> daysUtc) {
        if (daysUtc == null || daysUtc.isEmpty()) return;
        final List<long[]> ranges = new ArrayList<>(daysUtc.size());
        for (Long dayUtc : daysUtc) {
            if (dayUtc == null) continue;
            ranges.add(MultiDateCalendarLogic.utcDayToLocalBounds(dayUtc));
        }
        if (ranges.isEmpty()) return;

        ++currentRunToken;
        lastRawList = null;
        loadProgress.postValue(0);
        com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
            try {
                loadProgress.postValue(25);
                database.runInTransaction(() -> {
                    for (long[] range : ranges) {
                        database.toastDao().deleteByDateRange(range[0], range[1]);
                    }
                });
                loadProgress.postValue(75);
                database.checkpointAndVacuum();
                loadProgress.postValue(100);
            } finally {
                loadProgress.postValue(-1);
            }
        });
    }

    public void getLoggedLocalDatesBetween(
            long startTimestamp,
            long endTimestamp,
            NotificationRepository.LoggedDatesCallback callback) {
        com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
            Set<String> result = new HashSet<>();
            try {
                List<String> raw = database.toastDao().getLoggedLocalDatesBetweenSync(startTimestamp, endTimestamp);
                if (raw != null) {
                    result.addAll(raw);
                }
            } catch (Exception ignored) {}
            if (callback != null) {
                callback.onDatesLoaded(result);
            }
        });
    }

    public LiveData<Long> getOldestTimestamp() {
        return database.toastDao().getOldestTimestamp();
    }
}
