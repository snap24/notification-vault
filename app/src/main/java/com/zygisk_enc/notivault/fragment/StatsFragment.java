package com.zygisk_enc.notivault.fragment;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.preference.PreferenceManager;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.zygisk_enc.notivault.AppRulesActivity;
import com.zygisk_enc.notivault.BaseActivity;
import com.zygisk_enc.notivault.EncryptionSettingsActivity;
import com.zygisk_enc.notivault.MainActivity;
import com.zygisk_enc.notivault.MediaCleanupActivity;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.ToastHistoryActivity;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.AppSummary;
import com.zygisk_enc.notivault.database.NotificationDao;
import com.zygisk_enc.notivault.databinding.FragmentStatsBinding;
import com.zygisk_enc.notivault.dialog.MultiDateDeleteDialog;
import com.zygisk_enc.notivault.util.AppExecutor;
import com.zygisk_enc.notivault.util.AppIconLoader;
import com.zygisk_enc.notivault.util.DatabaseCompactionHelper;
import com.zygisk_enc.notivault.util.MediaStorageHelper;
import com.zygisk_enc.notivault.util.MultiDateCalendarLogic;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.util.ProfileUtil;
import com.zygisk_enc.notivault.util.StatsAnalyticsLogic;
import com.zygisk_enc.notivault.view.AnalyticsDistributionChartView;
import com.zygisk_enc.notivault.viewmodel.NotificationViewModel;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

public class StatsFragment extends Fragment {

    private enum Period {
        TODAY, YESTERDAY, DAYS_7, DAYS_30, ALL, CUSTOM
    }

    private FragmentStatsBinding binding;
    private NotificationViewModel notifViewModel;
    private Period currentPeriod = Period.TODAY;
    private int lastPresetChipId = R.id.chip_period_today;
    private boolean isShowAllApps = false;
    private boolean isChartTrendMode = true;
    private AnalyticsData lastCalculatedData = null;
    private final AtomicLong analyticsGeneration = new AtomicLong(0L);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private long lastAnalyticsLoadTimestamp = 0L;

    @Nullable
    private List<Long> customSelectedDaysUtc = null;
    @Nullable
    private Long oldestNotificationTimestamp = null;
    @Nullable
    private Dialog activeStatsDialog = null;

    private static final String PREF_STATS_PERIOD = "stats_selected_period";
    private static final String PREF_STATS_SHOW_ALL = "stats_show_all_apps";
    private static final String PREF_STATS_CHART_TREND = "stats_chart_trend_mode";

    private static class AnalyticsData {
        Period period;
        int profileMode;
        int totalCount;
        int favoritesCount;
        int unreadCount;
        int duplicateMergedCount;
        int toastsCount;
        int personalCount;
        int workCount;
        int vaultTotalRecords;
        int vaultMediaCount;
        long vaultMediaBytes;
        long vaultDbBytes;
        @Nullable
        Integer deltaPercent;
        String velocityRate;
        String peakHourString;
        int morning;
        int afternoon;
        int evening;
        int night;
        boolean supportsTrendToggle;
        List<AnalyticsDistributionChartView.BarItem> clockBars;
        List<AnalyticsDistributionChartView.BarItem> trendBars;
        List<AnalyticsDistributionChartView.BarItem> weekdayBars;
        String weekdayPeakLabel;
        String clockSubtitle;
        String trendSubtitle;
        List<AppSummary> topApps;
        String insight;
        @Nullable
        AppSummary loudestAppTarget;
        boolean insightHighNight;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentStatsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        notifViewModel = new ViewModelProvider(requireActivity()).get(NotificationViewModel.class);
        notifViewModel.getOldestTimestamp().observe(getViewLifecycleOwner(), ts -> oldestNotificationTimestamp = ts);

        setupSwipeRefresh();
        setupPeriodChips();
        setupChartModeToggle();
        setupChartInspectors();
        setupMetricClickTargets();
        setupMoreAppsButton();

        notifViewModel.getProfileMode().observe(getViewLifecycleOwner(), mode -> loadAnalytics());
        notifViewModel.getCacheInvalidationEvent().observe(getViewLifecycleOwner(), token -> {
            if (token != null && token > 0L) {
                loadAnalytics();
            }
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        if (System.currentTimeMillis() - lastAnalyticsLoadTimestamp > 3000L) {
            loadAnalytics();
        }
    }

    private void setupSwipeRefresh() {
        int colorPrimary = MaterialColors.getColor(
                requireContext(), com.google.android.material.R.attr.colorPrimary, 0xFF6750A4);
        binding.swipeRefreshStats.setColorSchemeColors(colorPrimary);
        binding.swipeRefreshStats.setOnRefreshListener(this::loadAnalytics);
    }

    private void setupMetricClickTargets() {
        binding.layoutMetricToasts.setOnClickListener(v -> {
            if (getActivity() != null) {
                startActivity(new Intent(requireContext(), ToastHistoryActivity.class));
            }
        });

        binding.layoutMetricFavorites.setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity && notifViewModel != null) {
                notifViewModel.resetAllFilters();
                notifViewModel.setFilterFavorites(true);
                ((MainActivity) getActivity()).navigateToTab(MainActivity.TAB_HISTORY, true);
            }
        });

        binding.layoutStatMedia.setOnClickListener(v -> {
            if (getActivity() != null) {
                startActivity(new Intent(requireContext(), MediaCleanupActivity.class));
            }
        });

        binding.layoutStatDb.setOnClickListener(v -> {
            if (getActivity() != null) {
                startActivity(new Intent(requireContext(), EncryptionSettingsActivity.class));
            }
        });
    }

    private void setupPeriodChips() {
        if (getContext() != null) {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(requireContext());
            String savedPeriodName = prefs.getString(PREF_STATS_PERIOD, Period.TODAY.name());
            try {
                currentPeriod = Period.valueOf(savedPeriodName);
            } catch (Exception e) {
                currentPeriod = Period.TODAY;
            }
            if (currentPeriod == Period.CUSTOM && (customSelectedDaysUtc == null || customSelectedDaysUtc.isEmpty())) {
                currentPeriod = Period.TODAY;
            }
        }

        int targetChipId = chipIdForPeriod(currentPeriod);
        lastPresetChipId = targetChipId;
        updateHeroPeriodLabel(currentPeriod);
        binding.chipGroupPeriods.check(targetChipId);

        binding.chipGroupPeriods.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            int checkedId = checkedIds.get(0);

            if (checkedId == R.id.chip_period_custom) {
                if (customSelectedDaysUtc == null || customSelectedDaysUtc.isEmpty()) {
                    return; // Custom calendar click handler handles initial pick & rollback on cancel
                }
                currentPeriod = Period.CUSTOM;
                updateHeroPeriodLabel(currentPeriod);
                loadAnalytics();
                return;
            }

            if (checkedId == R.id.chip_period_today) {
                currentPeriod = Period.TODAY;
            } else if (checkedId == R.id.chip_period_yesterday) {
                currentPeriod = Period.YESTERDAY;
            } else if (checkedId == R.id.chip_period_7days) {
                currentPeriod = Period.DAYS_7;
            } else if (checkedId == R.id.chip_period_30days) {
                currentPeriod = Period.DAYS_30;
            } else if (checkedId == R.id.chip_period_all) {
                currentPeriod = Period.ALL;
            }
            lastPresetChipId = checkedId;
            updateHeroPeriodLabel(currentPeriod);

            if (getContext() != null) {
                PreferenceManager.getDefaultSharedPreferences(requireContext())
                        .edit()
                        .putString(PREF_STATS_PERIOD, currentPeriod.name())
                        .apply();
            }
            loadAnalytics();
        });

        binding.chipPeriodCustom.setOnClickListener(v -> openCustomStatsDatePicker());
    }

    private void openCustomStatsDatePicker() {
        if (!isAdded() || getContext() == null || notifViewModel == null) return;
        dismissActiveStatsDialog();

        final int rollbackChipId = currentPeriod == Period.CUSTOM ? R.id.chip_period_custom : lastPresetChipId;
        activeStatsDialog = MultiDateDeleteDialog.showForFilter(
                requireContext(),
                notifViewModel,
                oldestNotificationTimestamp,
                customSelectedDaysUtc,
                new MultiDateDeleteDialog.Callbacks() {
                    @Override
                    public void onDeleteSelectedDays(@NonNull List<Long> selectedDaysUtc) {
                        activeStatsDialog = null;
                        if (!isAdded() || binding == null || selectedDaysUtc.isEmpty()) return;
                        customSelectedDaysUtc = new ArrayList<>(selectedDaysUtc);
                        currentPeriod = Period.CUSTOM;
                        String summary = MultiDateCalendarLogic.formatSelectedDatesSummary(
                                selectedDaysUtc, Locale.getDefault());
                        binding.chipPeriodCustom.setText(summary);
                        binding.chipGroupPeriods.check(R.id.chip_period_custom);
                        updateHeroPeriodLabel(Period.CUSTOM);
                        loadAnalytics();
                    }

                    @Override
                    public void onClearAllRequested() {
                        activeStatsDialog = null;
                        if (!isAdded() || binding == null) return;
                        customSelectedDaysUtc = null;
                        binding.chipPeriodCustom.setText(R.string.stats_custom_range);
                        binding.chipGroupPeriods.check(lastPresetChipId);
                    }
                });

        // Restore previous chip visually if the user taps Cancel before any custom dates were picked
        if (customSelectedDaysUtc == null || customSelectedDaysUtc.isEmpty()) {
            binding.chipGroupPeriods.check(rollbackChipId);
        }
    }

    private int chipIdForPeriod(Period p) {
        switch (p) {
            case YESTERDAY: return R.id.chip_period_yesterday;
            case DAYS_7: return R.id.chip_period_7days;
            case DAYS_30: return R.id.chip_period_30days;
            case ALL: return R.id.chip_period_all;
            case CUSTOM: return R.id.chip_period_custom;
            case TODAY:
            default: return R.id.chip_period_today;
        }
    }

    private void updateHeroPeriodLabel(Period p) {
        if (binding == null) return;
        switch (p) {
            case YESTERDAY:
                binding.tvHeroPeriodLabel.setText(R.string.stats_logged_yesterday);
                break;
            case DAYS_7:
                binding.tvHeroPeriodLabel.setText(R.string.stats_captured_last_7_days);
                break;
            case DAYS_30:
                binding.tvHeroPeriodLabel.setText(R.string.stats_captured_last_30_days);
                break;
            case ALL:
                binding.tvHeroPeriodLabel.setText(R.string.stats_captured_all_time);
                break;
            case CUSTOM:
                binding.tvHeroPeriodLabel.setText(R.string.stats_captured_custom);
                break;
            case TODAY:
            default:
                binding.tvHeroPeriodLabel.setText(R.string.stats_captured_today);
                break;
        }
    }

    private void setupChartModeToggle() {
        if (getContext() != null) {
            isChartTrendMode = PreferenceManager.getDefaultSharedPreferences(requireContext())
                    .getBoolean(PREF_STATS_CHART_TREND, true);
        }
        binding.chipGroupChartMode.check(isChartTrendMode ? R.id.chip_chart_trend : R.id.chip_chart_clock);
        binding.chipGroupChartMode.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            isChartTrendMode = (checkedIds.get(0) == R.id.chip_chart_trend);
            if (getContext() != null) {
                PreferenceManager.getDefaultSharedPreferences(requireContext())
                        .edit()
                        .putBoolean(PREF_STATS_CHART_TREND, isChartTrendMode)
                        .apply();
            }
            if (lastCalculatedData != null) {
                renderMainDistributionChart(lastCalculatedData);
            }
        });
    }

    private void setupChartInspectors() {
        binding.chartDistribution.setOnBarSelectedListener((index, item) -> {
            if (item != null && binding != null) {
                String labelText = item.inspectorLabel != null ? item.inspectorLabel : item.label;
                binding.tvChartInspector.setText(getString(R.string.chart_inspector_format, labelText, item.count));
            }
        });
        binding.chartWeekdayPattern.setOnBarSelectedListener((index, item) -> {
            if (item != null && binding != null) {
                String labelText = item.inspectorLabel != null ? item.inspectorLabel : item.label;
                binding.tvWeekdayInspector.setText(getString(R.string.chart_inspector_format, labelText, item.count));
            }
        });
    }

    private void setupMoreAppsButton() {
        if (getContext() != null) {
            isShowAllApps = PreferenceManager.getDefaultSharedPreferences(requireContext())
                    .getBoolean(PREF_STATS_SHOW_ALL, false);
        }
        binding.btnToggleMoreApps.setText(isShowAllApps ? R.string.stats_show_top_5_only : R.string.stats_show_all_apps);

        binding.btnToggleMoreApps.setOnClickListener(v -> {
            isShowAllApps = !isShowAllApps;
            if (getContext() != null) {
                PreferenceManager.getDefaultSharedPreferences(requireContext())
                        .edit()
                        .putBoolean(PREF_STATS_SHOW_ALL, isShowAllApps)
                        .apply();
            }
            binding.btnToggleMoreApps.setText(isShowAllApps ? R.string.stats_show_top_5_only : R.string.stats_show_all_apps);
            if (lastCalculatedData != null) {
                renderTopApps(lastCalculatedData.topApps, lastCalculatedData.totalCount);
            }
        });
    }

    private void loadAnalytics() {
        Context context = getContext();
        if (context == null) return;
        final Context appCtx = context.getApplicationContext();
        final WeakReference<StatsFragment> selfRef = new WeakReference<>(this);
        final Period snapshotPeriod = currentPeriod;
        final List<Long> customDaysSnapshot = customSelectedDaysUtc != null
                ? new ArrayList<>(customSelectedDaysUtc)
                : null;
        final long requestGen = analyticsGeneration.incrementAndGet();
        lastAnalyticsLoadTimestamp = System.currentTimeMillis();

        AppExecutor.execute(() -> {
            long now = System.currentTimeMillis();
            long startTime;
            long endTime = now;
            Long prevStart = null;
            Long prevEnd = null;
            int useDateList = 0;
            List<String> dateKeyList = Collections.singletonList("");

            Calendar cal = Calendar.getInstance();
            switch (snapshotPeriod) {
                case TODAY: {
                    truncateToLocalMidnight(cal);
                    startTime = cal.getTimeInMillis();
                    Calendar prevCal = (Calendar) cal.clone();
                    prevCal.add(Calendar.DAY_OF_YEAR, -1);
                    prevStart = prevCal.getTimeInMillis();
                    prevEnd = startTime - 1L;
                    break;
                }
                case YESTERDAY: {
                    cal.add(Calendar.DAY_OF_YEAR, -1);
                    truncateToLocalMidnight(cal);
                    startTime = cal.getTimeInMillis();
                    cal.add(Calendar.DAY_OF_YEAR, 1);
                    endTime = cal.getTimeInMillis() - 1L;

                    Calendar prevCal = Calendar.getInstance();
                    prevCal.setTimeInMillis(startTime);
                    prevCal.add(Calendar.DAY_OF_YEAR, -1);
                    prevStart = prevCal.getTimeInMillis();
                    prevEnd = startTime - 1L;
                    break;
                }
                case DAYS_7: {
                    truncateToLocalMidnight(cal);
                    cal.add(Calendar.DAY_OF_YEAR, -6);
                    startTime = cal.getTimeInMillis();
                    prevEnd = startTime - 1L;
                    Calendar prevCal = Calendar.getInstance();
                    prevCal.setTimeInMillis(startTime);
                    prevCal.add(Calendar.DAY_OF_YEAR, -7);
                    prevStart = prevCal.getTimeInMillis();
                    break;
                }
                case DAYS_30: {
                    truncateToLocalMidnight(cal);
                    cal.add(Calendar.DAY_OF_YEAR, -29);
                    startTime = cal.getTimeInMillis();
                    prevEnd = startTime - 1L;
                    Calendar prevCal = Calendar.getInstance();
                    prevCal.setTimeInMillis(startTime);
                    prevCal.add(Calendar.DAY_OF_YEAR, -30);
                    prevStart = prevCal.getTimeInMillis();
                    break;
                }
                case CUSTOM: {
                    long[] outer = MultiDateCalendarLogic.getOuterLocalBounds(customDaysSnapshot);
                    if (outer != null) {
                        startTime = outer[0];
                        endTime = Math.min(now, outer[1]);
                        if (customDaysSnapshot != null
                                && customDaysSnapshot.size() > 1
                                && customDaysSnapshot.size() <= 900
                                && !MultiDateCalendarLogic.isContiguousCalendarSpan(customDaysSnapshot)) {
                            useDateList = 1;
                            dateKeyList = MultiDateCalendarLogic.toLocalDateKeyList(customDaysSnapshot);
                        }
                    } else {
                        truncateToLocalMidnight(cal);
                        startTime = cal.getTimeInMillis();
                    }
                    break;
                }
                case ALL:
                default:
                    startTime = 0L;
                    break;
            }

            int profileMode = PreferenceUtil.getActiveProfileMode(appCtx);
            AppDatabase db = AppDatabase.getInstance(appCtx);
            NotificationDao dao = db.notificationDao();

            NotificationDao.StatsAggregate agg = dao.getStatsAggregateBetweenSync(
                    startTime, endTime, profileMode, useDateList, dateKeyList);
            int toasts = db.toastDao().getToastCountBetweenSync(startTime, endTime);
            List<AppSummary> topApps = dao.getTopAppsBetweenFilteredSync(
                    startTime, endTime, 100, profileMode, useDateList, dateKeyList);
            List<Long> timestamps = dao.getTimestampsBetweenFilteredSync(
                    startTime, endTime, profileMode, useDateList, dateKeyList);
            NotificationDao.VaultHealthAggregate vaultHealth = dao.getVaultHealthSync(profileMode);

            Integer deltaPercent = null;
            if (prevStart != null && prevEnd != null && agg != null) {
                int prevTotal = dao.getCountBetweenSync(prevStart, prevEnd, profileMode);
                deltaPercent = StatsAnalyticsLogic.computePeriodDeltaPercent(agg.totalCount, prevTotal);
            }

            long mediaBytes = MediaStorageHelper.measureMediaDiskBytes(appCtx);
            long dbBytes = DatabaseCompactionHelper.measureDatabaseDiskBytes(appCtx);

            AnalyticsData data = computeAnalytics(
                    appCtx, snapshotPeriod, profileMode, startTime, endTime,
                    customDaysSnapshot, agg, toasts, vaultHealth,
                    mediaBytes, dbBytes, deltaPercent, topApps, timestamps);

            mainHandler.post(() -> {
                StatsFragment f = selfRef.get();
                if (f == null || !f.isAdded() || f.binding == null) return;
                if (requestGen != f.analyticsGeneration.get()) return;
                f.binding.swipeRefreshStats.setRefreshing(false);
                f.lastCalculatedData = data;
                f.renderUI(data);
            });
        });
    }

    private AnalyticsData computeAnalytics(
            Context context,
            Period period,
            int profileMode,
            long startTime,
            long endTime,
            @Nullable List<Long> customDays,
            @Nullable NotificationDao.StatsAggregate agg,
            int toasts,
            @Nullable NotificationDao.VaultHealthAggregate vaultHealth,
            long mediaBytes,
            long dbBytes,
            @Nullable Integer deltaPercent,
            @Nullable List<AppSummary> topApps,
            @Nullable List<Long> timestamps) {
        AnalyticsData data = new AnalyticsData();
        data.period = period;
        data.profileMode = profileMode;
        data.totalCount = agg != null ? agg.totalCount : 0;
        data.favoritesCount = agg != null ? agg.favoritesCount : 0;
        data.unreadCount = agg != null ? agg.unreadCount : 0;
        data.duplicateMergedCount = agg != null ? agg.duplicateMergedCount : 0;
        data.personalCount = agg != null ? agg.personalCount : 0;
        data.workCount = agg != null ? agg.workCount : 0;
        data.toastsCount = toasts;
        data.vaultTotalRecords = vaultHealth != null ? vaultHealth.totalRecords : 0;
        data.vaultMediaCount = vaultHealth != null ? vaultHealth.totalMediaRows : 0;
        data.vaultMediaBytes = mediaBytes;
        data.vaultDbBytes = dbBytes;
        data.deltaPercent = deltaPercent;
        data.topApps = topApps != null ? topApps : new ArrayList<>();

        List<Long> safeTimestamps = timestamps != null ? timestamps : Collections.emptyList();
        Locale locale = Locale.getDefault();

        // 1. Velocity Rate (fixes ALL_TIME using actual oldest timestamp instead of 1970 epoch 0L)
        long effectiveStart = startTime;
        if (period == Period.ALL) {
            effectiveStart = (agg != null && agg.minTimestamp != null && agg.minTimestamp > 0L)
                    ? agg.minTimestamp
                    : endTime;
        }
        boolean isSingleDayWindow = (period == Period.TODAY || period == Period.YESTERDAY)
                || (period == Period.CUSTOM && customDays != null && customDays.size() <= 1);
        data.velocityRate = StatsAnalyticsLogic.computeVelocityRate(
                data.totalCount, isSingleDayWindow, effectiveStart, endTime, locale);

        // 2. Daypart Breakdown & Hourly distribution
        int[] hourBuckets = new int[24];
        int morning = 0;
        int afternoon = 0;
        int evening = 0;
        int night = 0;

        Calendar c = Calendar.getInstance();
        for (Long ts : safeTimestamps) {
            if (ts == null) continue;
            c.setTimeInMillis(ts);
            int hour = c.get(Calendar.HOUR_OF_DAY);
            if (hour >= 0 && hour < 24) {
                hourBuckets[hour]++;
            }
            if (hour >= 6 && hour < 12) morning++;
            else if (hour >= 12 && hour < 18) afternoon++;
            else if (hour >= 18 && hour < 24) evening++;
            else night++;
        }
        data.morning = morning;
        data.afternoon = afternoon;
        data.evening = evening;
        data.night = night;

        boolean is24Hour = android.text.format.DateFormat.is24HourFormat(context);
        int maxHourCount = 0;
        int peakHour = -1;
        for (int h = 0; h < 24; h++) {
            if (hourBuckets[h] > maxHourCount) {
                maxHourCount = hourBuckets[h];
                peakHour = h;
            }
        }
        if (peakHour >= 0 && maxHourCount > 0) {
            data.peakHourString = formatHourLabel(peakHour, is24Hour, false);
        } else {
            data.peakHourString = context.getString(R.string.meta_none);
        }

        // 3. Build 24h Clock bars
        List<AnalyticsDistributionChartView.BarItem> clockBars = new ArrayList<>(24);
        for (int h = 0; h < 24; h++) {
            String axisLabel = formatHourLabel(h, is24Hour, true);
            String inspectorLabel = formatHourLabel(h, is24Hour, false);
            clockBars.add(new AnalyticsDistributionChartView.BarItem(
                    axisLabel, inspectorLabel, hourBuckets[h], h == peakHour && maxHourCount > 0));
        }
        data.clockBars = clockBars;
        data.clockSubtitle = isSingleDayWindow
                ? context.getString(R.string.stats_chart_subtitle_24h)
                : context.getString(R.string.stats_chart_subtitle_aggregate);

        // 4. Build Trend bars for multi-day horizons (Calendar-aligned 7d, 30d, Custom, Monthly All-Time)
        data.supportsTrendToggle = !isSingleDayWindow;
        if (period == Period.DAYS_7) {
            data.trendSubtitle = context.getString(R.string.stats_chart_subtitle_7d);
            data.trendBars = toBarItems(StatsAnalyticsLogic.buildDailyTrendBuckets(
                    safeTimestamps, startTime, endTime, 7, true, locale));
        } else if (period == Period.DAYS_30) {
            data.trendSubtitle = context.getString(R.string.stats_chart_subtitle_30d);
            data.trendBars = toBarItems(StatsAnalyticsLogic.buildDailyTrendBuckets(
                    safeTimestamps, startTime, endTime, 30, false, locale));
        } else if (period == Period.ALL) {
            data.trendSubtitle = context.getString(R.string.stats_chart_subtitle_all_monthly);
            data.trendBars = toBarItems(StatsAnalyticsLogic.buildMonthlyTrendBuckets(
                    safeTimestamps, endTime, locale));
        } else if (period == Period.CUSTOM && !isSingleDayWindow) {
            long spanDays = Math.max(1L, (endTime - startTime) / (24L * 60L * 60L * 1000L));
            if (spanDays <= 45L) {
                data.trendSubtitle = context.getString(R.string.stats_chart_subtitle_custom_daily);
                data.trendBars = toBarItems(StatsAnalyticsLogic.buildDailyTrendBuckets(
                        safeTimestamps, startTime, endTime, 31, spanDays <= 7L, locale));
            } else {
                data.trendSubtitle = context.getString(R.string.stats_chart_subtitle_all_monthly);
                data.trendBars = toBarItems(StatsAnalyticsLogic.buildMonthlyTrendBuckets(
                        safeTimestamps, endTime, locale));
            }
        } else {
            data.trendSubtitle = data.clockSubtitle;
            data.trendBars = clockBars;
        }

        // 5. Day-of-Week Breakdown
        List<StatsAnalyticsLogic.BucketPoint> weekdayPoints =
                StatsAnalyticsLogic.buildWeekdayDistribution(safeTimestamps, locale);
        data.weekdayBars = toBarItems(weekdayPoints);
        String peakDay = null;
        int peakDayCount = 0;
        for (StatsAnalyticsLogic.BucketPoint p : weekdayPoints) {
            if (p.count > peakDayCount) {
                peakDayCount = p.count;
                peakDay = p.axisLabel;
            }
        }
        data.weekdayPeakLabel = (peakDay != null && peakDayCount > 0)
                ? context.getString(R.string.stats_weekday_peak_format, peakDay)
                : null;

        // 6. Actionable Smart Insight Generator
        if (data.totalCount == 0) {
            data.insight = context.getString(R.string.stats_insight_no_notifications);
        } else if (!data.topApps.isEmpty() && data.topApps.get(0).count > (data.totalCount * 0.40)) {
            AppSummary loudest = data.topApps.get(0);
            data.loudestAppTarget = loudest;
            String name = loudest.appName != null ? loudest.appName : loudest.packageName;
            int percent = (int) (((float) loudest.count / data.totalCount) * 100);
            data.insight = context.getString(R.string.stats_insight_loudest_app, name, percent);
        } else if (night > 0 && night > (data.totalCount * 0.35)) {
            data.insightHighNight = true;
            data.insight = context.getString(R.string.stats_insight_high_night_disturbance, night);
        } else if (night == 0) {
            data.insight = is24Hour
                    ? context.getString(R.string.stats_insight_zero_sleep_disturbance_24h)
                    : context.getString(R.string.stats_insight_zero_sleep_disturbance_12h);
        } else if (data.peakHourString != null && !data.peakHourString.equals(context.getString(R.string.meta_none))) {
            data.insight = context.getString(R.string.stats_insight_peak_spike, data.peakHourString);
        } else {
            data.insight = context.getString(R.string.stats_insight_balanced);
        }

        return data;
    }

    private void renderUI(@NonNull AnalyticsData data) {
        if (binding == null) return;

        // Hero Card
        binding.tvTotalCount.setText(String.valueOf(data.totalCount));
        if (data.deltaPercent != null) {
            binding.tvPeriodDelta.setVisibility(View.VISIBLE);
            int abs = Math.abs(data.deltaPercent);
            if (data.deltaPercent > 0) {
                binding.tvPeriodDelta.setText(getString(R.string.stats_delta_up, abs));
                binding.tvPeriodDelta.setTextColor(MaterialColors.getColor(
                        requireContext(), com.google.android.material.R.attr.colorError, 0xFFB3261E));
            } else if (data.deltaPercent < 0) {
                binding.tvPeriodDelta.setText(getString(R.string.stats_delta_down, abs));
                binding.tvPeriodDelta.setTextColor(MaterialColors.getColor(
                        requireContext(), com.google.android.material.R.attr.colorPrimary, 0xFF2E7D32));
            } else {
                binding.tvPeriodDelta.setText(getString(R.string.stats_delta_flat));
                binding.tvPeriodDelta.setTextColor(MaterialColors.getColor(
                        requireContext(), com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF666666));
            }
        } else {
            binding.tvPeriodDelta.setVisibility(View.GONE);
        }

        binding.tvMetricRate.setText(data.velocityRate);
        binding.tvMetricPeak.setText(data.peakHourString);
        binding.tvMetricToasts.setText(String.valueOf(data.toastsCount));
        binding.tvMetricFavorites.setText(String.valueOf(data.favoritesCount));
        binding.tvMetricDuplicates.setText(String.valueOf(data.duplicateMergedCount));
        binding.tvMetricUnread.setText(String.valueOf(data.unreadCount));

        // Main Distribution Chart + Mode Toggle
        binding.chipGroupChartMode.setVisibility(data.supportsTrendToggle ? View.VISIBLE : View.GONE);
        renderMainDistributionChart(data);

        // Weekday Pattern Chart
        binding.chartWeekdayPattern.setData(data.weekdayBars);
        binding.tvWeekdayInspector.setText(R.string.stats_tap_bar_to_inspect);
        if (data.weekdayPeakLabel != null) {
            binding.tvWeekdayPeakBadge.setVisibility(View.VISIBLE);
            binding.tvWeekdayPeakBadge.setText(data.weekdayPeakLabel);
        } else {
            binding.tvWeekdayPeakBadge.setVisibility(View.GONE);
        }

        // Daypart Breakdown
        int maxDaypart = Math.max(data.morning, Math.max(data.afternoon, Math.max(data.evening, data.night)));
        binding.tvCountMorning.setText(String.valueOf(data.morning));
        binding.tvCountAfternoon.setText(String.valueOf(data.afternoon));
        binding.tvCountEvening.setText(String.valueOf(data.evening));
        binding.tvCountNight.setText(String.valueOf(data.night));

        binding.progressMorning.setProgress(maxDaypart > 0 ? (int) (((float) data.morning / maxDaypart) * 100) : 0);
        binding.progressAfternoon.setProgress(maxDaypart > 0 ? (int) (((float) data.afternoon / maxDaypart) * 100) : 0);
        binding.progressEvening.setProgress(maxDaypart > 0 ? (int) (((float) data.evening / maxDaypart) * 100) : 0);
        binding.progressNight.setProgress(maxDaypart > 0 ? (int) (((float) data.night / maxDaypart) * 100) : 0);

        // Personal vs Work Split Card
        boolean showSplit = data.profileMode == ProfileUtil.MODE_ALL
                && ProfileUtil.hasWorkProfile(requireContext())
                && (data.personalCount + data.workCount) > 0;
        if (showSplit) {
            int sum = data.personalCount + data.workCount;
            int personalPct = Math.round((data.personalCount * 100f) / sum);
            int workPct = 100 - personalPct;
            binding.cardProfileSplit.setVisibility(View.VISIBLE);
            binding.tvSplitPersonal.setText(getString(R.string.stats_profile_split_personal, personalPct, data.personalCount));
            binding.tvSplitWork.setText(getString(R.string.stats_profile_split_work, workPct, data.workCount));
            binding.progressProfileSplit.setProgress(personalPct);
        } else {
            binding.cardProfileSplit.setVisibility(View.GONE);
        }

        // Vault Health & Media Card
        int readCount = Math.max(0, data.totalCount - data.unreadCount);
        int readPct = data.totalCount > 0 ? Math.round((readCount * 100f) / data.totalCount) : 100;
        binding.tvReadRatioLabel.setText(getString(R.string.stats_read_rate_format, readPct, data.unreadCount));
        binding.progressReadRatio.setProgress(readPct);

        String mediaSizeStr = DatabaseCompactionHelper.formatByteSize(data.vaultMediaBytes);
        String dbSizeStr = DatabaseCompactionHelper.formatByteSize(data.vaultDbBytes);
        binding.tvVaultMediaValue.setText(getString(R.string.stats_media_value_format, data.vaultMediaCount, mediaSizeStr));
        binding.tvVaultDbValue.setText(getString(R.string.stats_vault_db_value_format, dbSizeStr, data.vaultTotalRecords));

        // Top Loudest Apps Leaderboard
        renderTopApps(data.topApps, data.totalCount);

        // Actionable Smart Insights
        binding.tvInsightText.setText(data.insight);
        if (data.loudestAppTarget != null) {
            final AppSummary target = data.loudestAppTarget;
            binding.btnInsightAction.setVisibility(View.VISIBLE);
            binding.btnInsightAction.setText(R.string.stats_action_quiet_app);
            binding.btnInsightAction.setOnClickListener(v -> showAppQuickActionsDialog(target, data.totalCount));
        } else if (data.insightHighNight) {
            binding.btnInsightAction.setVisibility(View.VISIBLE);
            binding.btnInsightAction.setText(R.string.stats_action_open_rules);
            binding.btnInsightAction.setOnClickListener(v -> startActivity(new Intent(requireContext(), AppRulesActivity.class)));
        } else {
            binding.btnInsightAction.setVisibility(View.GONE);
            binding.btnInsightAction.setOnClickListener(null);
        }
    }

    private void renderMainDistributionChart(@NonNull AnalyticsData data) {
        if (binding == null) return;
        boolean useTrend = data.supportsTrendToggle && isChartTrendMode && data.trendBars != null && !data.trendBars.isEmpty();
        binding.tvChartSubtitle.setText(useTrend ? data.trendSubtitle : data.clockSubtitle);
        binding.tvChartInspector.setText(R.string.stats_tap_bar_to_inspect);
        binding.chartDistribution.setData(useTrend ? data.trendBars : data.clockBars);
    }

    private void renderTopApps(List<AppSummary> apps, int totalCount) {
        if (apps == null || apps.isEmpty()) {
            binding.layoutTopAppsContainer.removeAllViews();
            binding.tvNoAppsStats.setVisibility(View.VISIBLE);
            binding.btnToggleMoreApps.setVisibility(View.GONE);
            return;
        }

        binding.tvNoAppsStats.setVisibility(View.GONE);

        int displayLimit = isShowAllApps ? apps.size() : Math.min(5, apps.size());
        if (apps.size() > 5) {
            binding.btnToggleMoreApps.setVisibility(View.VISIBLE);
            binding.btnToggleMoreApps.setText(isShowAllApps
                    ? getString(R.string.stats_show_top_5_only)
                    : (getString(R.string.stats_show_all_apps) + " (" + apps.size() + ")"));
        } else {
            binding.btnToggleMoreApps.setVisibility(View.GONE);
        }

        int maxAppCount = apps.get(0).count;
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        int existingChildCount = binding.layoutTopAppsContainer.getChildCount();

        for (int i = 0; i < displayLimit; i++) {
            final AppSummary app = apps.get(i);
            View row;
            if (i < existingChildCount) {
                row = binding.layoutTopAppsContainer.getChildAt(i);
                row.setVisibility(View.VISIBLE);
            } else {
                row = inflater.inflate(R.layout.item_app_stat_row, binding.layoutTopAppsContainer, false);
                binding.layoutTopAppsContainer.addView(row);
            }

            TextView tvRank = row.findViewById(R.id.tv_app_rank);
            ImageView ivIcon = row.findViewById(R.id.iv_app_icon);
            TextView tvName = row.findViewById(R.id.tv_app_name);
            TextView tvCount = row.findViewById(R.id.tv_app_count);
            TextView tvPercentage = row.findViewById(R.id.tv_app_percentage);
            LinearProgressIndicator progress = row.findViewById(R.id.progress_percentage);

            tvRank.setText("#" + (i + 1));
            tvName.setText(app.appName != null ? app.appName : app.packageName);
            tvCount.setText(String.valueOf(app.count));

            int percentOfTotal = totalCount > 0 ? (int) Math.round(((double) app.count / totalCount) * 100.0) : 0;
            tvPercentage.setText(getString(R.string.percent_of_total_format, percentOfTotal));
            int progressPercent = maxAppCount > 0 ? (int) (((float) app.count / maxAppCount) * 100) : 0;
            progress.setProgress(progressPercent);

            AppIconLoader.getInstance(requireContext()).loadInto(
                    ivIcon, app.packageName, app.userId, android.R.drawable.sym_def_app_icon);

            row.setOnClickListener(v -> showAppQuickActionsDialog(app, totalCount));
        }

        for (int i = displayLimit; i < binding.layoutTopAppsContainer.getChildCount(); i++) {
            binding.layoutTopAppsContainer.getChildAt(i).setVisibility(View.GONE);
        }
    }

    private void showAppQuickActionsDialog(@NonNull AppSummary app, int totalCount) {
        if (!isAdded() || getContext() == null) return;
        dismissActiveStatsDialog();

        View view = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_stats_app_actions, null);
        ImageView ivIcon = view.findViewById(R.id.iv_stat_action_icon);
        TextView tvName = view.findViewById(R.id.tv_stat_action_app_name);
        TextView tvMeta = view.findViewById(R.id.tv_stat_action_app_meta);
        View btnClose = view.findViewById(R.id.btn_stat_action_close);
        MaterialButton btnViewLogs = view.findViewById(R.id.btn_stat_action_view_logs);
        MaterialButton btnCaptureRules = view.findViewById(R.id.btn_stat_action_capture_rules);
        MaterialButton btnToggleBundling = view.findViewById(R.id.btn_stat_action_toggle_bundling);
        MaterialButton btnToggleDup = view.findViewById(R.id.btn_stat_action_toggle_dup);

        String displayName = (app.appName != null && !app.appName.isEmpty()) ? app.appName : app.packageName;
        int pct = totalCount > 0 ? (int) Math.round(((double) app.count / totalCount) * 100.0) : 0;
        tvName.setText(displayName);
        tvMeta.setText(getString(R.string.stats_app_sheet_subtitle, app.count, pct));
        AppIconLoader.getInstance(requireContext()).loadInto(
                ivIcon, app.packageName, app.userId, android.R.drawable.sym_def_app_icon);

        refreshQuickToggleLabels(app.packageName, btnToggleBundling, btnToggleDup);

        Dialog dialog = BaseActivity.showFrostedCardDialog(requireContext(), view, 0.90f);
        activeStatsDialog = dialog;

        btnClose.setOnClickListener(v -> dialog.dismiss());

        btnViewLogs.setOnClickListener(v -> {
            dialog.dismiss();
            if (getActivity() instanceof MainActivity && notifViewModel != null) {
                notifViewModel.showAppLogs(app.packageName);
                ((MainActivity) getActivity()).navigateToTab(MainActivity.TAB_HISTORY, true);
            }
        });

        btnCaptureRules.setOnClickListener(v -> {
            dialog.dismiss();
            startActivity(new Intent(requireContext(), AppRulesActivity.class));
        });

        btnToggleBundling.setOnClickListener(v -> {
            boolean next = !PreferenceUtil.isAppBundlingAllowedByRule(requireContext(), app.packageName);
            PreferenceUtil.setAppBundlingEnabled(requireContext(), app.packageName, next);
            refreshQuickToggleLabels(app.packageName, btnToggleBundling, btnToggleDup);
            Toast.makeText(requireContext(),
                    next ? R.string.toast_bundling_enabled : R.string.toast_bundling_disabled,
                    Toast.LENGTH_SHORT).show();
        });

        btnToggleDup.setOnClickListener(v -> {
            boolean next = !PreferenceUtil.isAppDuplicateStackingAllowedByRule(requireContext(), app.packageName);
            PreferenceUtil.setAppDuplicateStackingEnabled(requireContext(), app.packageName, next);
            refreshQuickToggleLabels(app.packageName, btnToggleBundling, btnToggleDup);
            Toast.makeText(requireContext(),
                    next ? R.string.toast_duplicate_stacking_enabled : R.string.toast_duplicate_stacking_disabled,
                    Toast.LENGTH_SHORT).show();
        });
    }

    private void refreshQuickToggleLabels(
            @NonNull String packageName,
            @NonNull MaterialButton btnBundling,
            @NonNull MaterialButton btnDup) {
        if (!isAdded() || getContext() == null) return;
        boolean bundlingOn = PreferenceUtil.isAppBundlingAllowedByRule(requireContext(), packageName);
        boolean dupOn = PreferenceUtil.isAppDuplicateStackingAllowedByRule(requireContext(), packageName);
        btnBundling.setText(bundlingOn
                ? R.string.stats_app_action_bundling_on
                : R.string.stats_app_action_bundling_off);
        btnDup.setText(dupOn
                ? R.string.stats_app_action_dup_on
                : R.string.stats_app_action_dup_off);
    }

    private static List<AnalyticsDistributionChartView.BarItem> toBarItems(List<StatsAnalyticsLogic.BucketPoint> points) {
        List<AnalyticsDistributionChartView.BarItem> list = new ArrayList<>(points.size());
        for (StatsAnalyticsLogic.BucketPoint p : points) {
            list.add(new AnalyticsDistributionChartView.BarItem(p.axisLabel, p.inspectorLabel, p.count, p.isPeak));
        }
        return list;
    }

    private static String formatHourLabel(int hour, boolean is24Hour, boolean compactAxis) {
        if (is24Hour) {
            return compactAxis
                    ? String.format(Locale.getDefault(), "%02d", hour)
                    : String.format(Locale.getDefault(), "%02d:00", hour);
        }
        int displayH = hour % 12 == 0 ? 12 : hour % 12;
        if (compactAxis) {
            return displayH + (hour < 12 ? "a" : "p");
        }
        return displayH + ":00 " + (hour < 12 ? "AM" : "PM");
    }

    private static void truncateToLocalMidnight(@NonNull Calendar cal) {
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
    }

    private void dismissActiveStatsDialog() {
        if (activeStatsDialog != null) {
            try {
                if (activeStatsDialog.isShowing()) {
                    activeStatsDialog.dismiss();
                }
            } catch (Exception ignored) {}
            activeStatsDialog = null;
        }
    }

    @Override
    public void onDestroyView() {
        dismissActiveStatsDialog();
        mainHandler.removeCallbacksAndMessages(null);
        if (binding != null) {
            binding.swipeRefreshStats.setOnRefreshListener(null);
            binding.chartDistribution.setOnBarSelectedListener(null);
            binding.chartWeekdayPattern.setOnBarSelectedListener(null);
        }
        super.onDestroyView();
        binding = null;
    }
}
