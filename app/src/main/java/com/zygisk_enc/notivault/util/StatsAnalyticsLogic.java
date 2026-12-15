package com.zygisk_enc.notivault.util;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.DateFormatSymbols;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure analytics computation helpers for the Stats dashboard (velocity rates, calendar-aligned
 * daily/monthly/weekday buckets, and period-over-period delta percentages), isolated from Android
 * Views for thorough JVM unit testing.
 */
public final class StatsAnalyticsLogic {

    public static final class BucketPoint {
        @NonNull
        public final String axisLabel;
        @NonNull
        public final String inspectorLabel;
        public final int count;
        public final boolean isPeak;

        public BucketPoint(
                @NonNull String axisLabel,
                @NonNull String inspectorLabel,
                int count,
                boolean isPeak) {
            this.axisLabel = axisLabel;
            this.inspectorLabel = inspectorLabel;
            this.count = count;
            this.isPeak = isPeak;
        }
    }

    private static final long DAY_MS = 24L * 60L * 60L * 1000L;
    private static final long HOUR_MS = 60L * 60L * 1000L;

    private StatsAnalyticsLogic() {}

    /**
     * Computes a human-readable rate string (`X.X / hr` or `X.X / day`), using
     * `effectiveStartMs` (the oldest matching log timestamp for ALL-TIME rather than 1970 epoch `0L`).
     */
    @NonNull
    public static String computeVelocityRate(
            int totalCount,
            boolean isHourlyWindow,
            long effectiveStartMs,
            long endMs,
            @NonNull Locale locale) {
        long durationMs = Math.max(HOUR_MS, endMs - effectiveStartMs);
        if (isHourlyWindow) {
            float hours = Math.max(1f, durationMs / (float) HOUR_MS);
            return String.format(locale, "%.1f / hr", totalCount / hours);
        }
        float days = Math.max(1f, durationMs / (float) DAY_MS);
        return String.format(locale, "%.1f / day", totalCount / days);
    }

    /**
     * Returns rounded integer percentage change from `previousTotal` to `currentTotal`,
     * or `null` when baseline comparison isn't meaningful (`previousTotal <= 0`).
     */
    @Nullable
    public static Integer computePeriodDeltaPercent(int currentTotal, int previousTotal) {
        if (previousTotal <= 0) {
            return null;
        }
        return (int) Math.round(((currentTotal - previousTotal) * 100.0) / previousTotal);
    }

    /**
     * Buckets timestamps cleanly across local calendar days `[endDate - (dayCount - 1) .. endDate]`
     * without 24-hour rolling drift across midnight boundaries.
     */
    @NonNull
    public static List<BucketPoint> buildDailyTrendBuckets(
            @Nullable List<Long> timestamps,
            long startMs,
            long endMs,
            int maxDaysToPlot,
            boolean useWeekdayShortAxis,
            @NonNull Locale locale) {
        Calendar startCal = Calendar.getInstance();
        startCal.setTimeInMillis(startMs);
        truncateToLocalMidnight(startCal);

        Calendar endCal = Calendar.getInstance();
        endCal.setTimeInMillis(endMs);
        truncateToLocalMidnight(endCal);

        List<Calendar> days = new ArrayList<>();
        Calendar cursor = (Calendar) startCal.clone();
        while (!cursor.after(endCal) && days.size() < 400) {
            days.add((Calendar) cursor.clone());
            cursor.add(Calendar.DAY_OF_YEAR, 1);
        }
        if (days.isEmpty()) {
            days.add((Calendar) endCal.clone());
        }
        if (days.size() > maxDaysToPlot) {
            days = days.subList(days.size() - maxDaysToPlot, days.size());
        }

        Map<String, Integer> countsByDateKey = new HashMap<>();
        if (timestamps != null) {
            Calendar tsCal = Calendar.getInstance();
            for (Long ts : timestamps) {
                if (ts == null) continue;
                tsCal.setTimeInMillis(ts);
                String key = MultiDateCalendarLogic.toLocalDateKey(
                        tsCal.get(Calendar.YEAR),
                        tsCal.get(Calendar.MONTH),
                        tsCal.get(Calendar.DAY_OF_MONTH));
                Integer prev = countsByDateKey.get(key);
                countsByDateKey.put(key, (prev != null ? prev : 0) + 1);
            }
        }

        SimpleDateFormat weekdayFmt = new SimpleDateFormat("EEE", locale);
        SimpleDateFormat dayNumFmt = new SimpleDateFormat("d", locale);
        SimpleDateFormat fullDayFmt = new SimpleDateFormat("MMM d", locale);

        int[] counts = new int[days.size()];
        int maxCount = 0;
        int peakIdx = -1;
        for (int i = 0; i < days.size(); i++) {
            Calendar d = days.get(i);
            String key = MultiDateCalendarLogic.toLocalDateKey(
                    d.get(Calendar.YEAR),
                    d.get(Calendar.MONTH),
                    d.get(Calendar.DAY_OF_MONTH));
            Integer c = countsByDateKey.get(key);
            counts[i] = c != null ? c : 0;
            if (counts[i] > maxCount) {
                maxCount = counts[i];
                peakIdx = i;
            }
        }

        List<BucketPoint> result = new ArrayList<>(days.size());
        for (int i = 0; i < days.size(); i++) {
            Calendar d = days.get(i);
            String axis = useWeekdayShortAxis
                    ? weekdayFmt.format(d.getTime())
                    : dayNumFmt.format(d.getTime());
            String inspector = fullDayFmt.format(d.getTime());
            boolean isPeak = (i == peakIdx && maxCount > 0);
            result.add(new BucketPoint(axis, inspector, counts[i], isPeak));
        }
        return result;
    }

    /**
     * Buckets timestamps into local calendar months (up to the most recent 12 active months) for All Time trend.
     */
    @NonNull
    public static List<BucketPoint> buildMonthlyTrendBuckets(
            @Nullable List<Long> timestamps,
            long endMs,
            @NonNull Locale locale) {
        if (timestamps == null || timestamps.isEmpty()) {
            return Collections.emptyList();
        }
        long minTs = Long.MAX_VALUE;
        Map<String, Integer> countsByYm = new HashMap<>();
        Calendar tsCal = Calendar.getInstance();
        for (Long ts : timestamps) {
            if (ts == null) continue;
            if (ts < minTs) minTs = ts;
            tsCal.setTimeInMillis(ts);
            String ym = String.format(Locale.US, "%04d-%02d",
                    tsCal.get(Calendar.YEAR), tsCal.get(Calendar.MONTH) + 1);
            Integer prev = countsByYm.get(ym);
            countsByYm.put(ym, (prev != null ? prev : 0) + 1);
        }
        if (minTs == Long.MAX_VALUE) {
            return Collections.emptyList();
        }

        Calendar startCal = Calendar.getInstance();
        startCal.setTimeInMillis(minTs);
        startCal.set(Calendar.DAY_OF_MONTH, 1);
        truncateToLocalMidnight(startCal);

        Calendar endCal = Calendar.getInstance();
        endCal.setTimeInMillis(endMs);
        endCal.set(Calendar.DAY_OF_MONTH, 1);
        truncateToLocalMidnight(endCal);

        List<Calendar> months = new ArrayList<>();
        Calendar cursor = (Calendar) startCal.clone();
        while (!cursor.after(endCal) && months.size() < 120) {
            months.add((Calendar) cursor.clone());
            cursor.add(Calendar.MONTH, 1);
        }
        if (months.size() > 12) {
            months = months.subList(months.size() - 12, months.size());
        }

        SimpleDateFormat shortMonthFmt = new SimpleDateFormat("MMM", locale);
        SimpleDateFormat fullMonthFmt = new SimpleDateFormat("MMM yyyy", locale);

        int[] counts = new int[months.size()];
        int maxCount = 0;
        int peakIdx = -1;
        for (int i = 0; i < months.size(); i++) {
            Calendar m = months.get(i);
            String ym = String.format(Locale.US, "%04d-%02d",
                    m.get(Calendar.YEAR), m.get(Calendar.MONTH) + 1);
            Integer c = countsByYm.get(ym);
            counts[i] = c != null ? c : 0;
            if (counts[i] > maxCount) {
                maxCount = counts[i];
                peakIdx = i;
            }
        }

        List<BucketPoint> result = new ArrayList<>(months.size());
        for (int i = 0; i < months.size(); i++) {
            Calendar m = months.get(i);
            boolean isPeak = (i == peakIdx && maxCount > 0);
            result.add(new BucketPoint(
                    shortMonthFmt.format(m.getTime()),
                    fullMonthFmt.format(m.getTime()),
                    counts[i],
                    isPeak));
        }
        return result;
    }

    /**
     * Computes 7-bar Day-of-Week distribution ordered by the user's locale `firstDayOfWeek`.
     */
    @NonNull
    public static List<BucketPoint> buildWeekdayDistribution(
            @Nullable List<Long> timestamps,
            @NonNull Locale locale) {
        int[] dowCounts = new int[8]; // 1 = Calendar.SUNDAY .. 7 = Calendar.SATURDAY
        if (timestamps != null) {
            Calendar cal = Calendar.getInstance();
            for (Long ts : timestamps) {
                if (ts == null) continue;
                cal.setTimeInMillis(ts);
                int dow = cal.get(Calendar.DAY_OF_WEEK);
                if (dow >= Calendar.SUNDAY && dow <= Calendar.SATURDAY) {
                    dowCounts[dow]++;
                }
            }
        }

        Calendar localeCal = Calendar.getInstance(locale);
        int firstDow = localeCal.getFirstDayOfWeek();
        DateFormatSymbols symbols = DateFormatSymbols.getInstance(locale);
        String[] shortNames = symbols.getShortWeekdays();
        String[] longNames = symbols.getWeekdays();

        int maxCount = 0;
        int peakCol = -1;
        for (int col = 0; col < 7; col++) {
            int dow = ((firstDow - 1 + col) % 7) + 1;
            if (dowCounts[dow] > maxCount) {
                maxCount = dowCounts[dow];
                peakCol = col;
            }
        }

        List<BucketPoint> bars = new ArrayList<>(7);
        for (int col = 0; col < 7; col++) {
            int dow = ((firstDow - 1 + col) % 7) + 1;
            String shortLabel = shortNames[dow];
            if (shortLabel.length() > 3) {
                shortLabel = shortLabel.substring(0, 3);
            }
            String fullLabel = longNames[dow];
            bars.add(new BucketPoint(shortLabel, fullLabel, dowCounts[dow], col == peakCol && maxCount > 0));
        }
        return bars;
    }

    private static void truncateToLocalMidnight(@NonNull Calendar cal) {
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
    }
}
