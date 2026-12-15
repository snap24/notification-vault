package com.zygisk_enc.notivault.util;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Pure calendar arithmetic and logged-day filtering helpers for multi-date log deletion.
 * Kept free of Android UI classes so it can be thoroughly verified with JVM unit tests.
 */
public final class MultiDateCalendarLogic {

    private MultiDateCalendarLogic() {}

    @NonNull
    public static String toLocalDateKey(int year, int monthZeroBased, int dayOfMonth) {
        return String.format(Locale.US, "%04d-%02d-%02d", year, monthZeroBased + 1, dayOfMonth);
    }

    public static long toUtcMidnightMillis(int year, int monthZeroBased, int dayOfMonth) {
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        utc.clear();
        utc.set(year, monthZeroBased, dayOfMonth, 0, 0, 0);
        return utc.getTimeInMillis();
    }

    @NonNull
    public static String utcMidnightToLocalDateKey(long utcMidnightMillis) {
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        utc.setTimeInMillis(utcMidnightMillis);
        return toLocalDateKey(
                utc.get(Calendar.YEAR),
                utc.get(Calendar.MONTH),
                utc.get(Calendar.DAY_OF_MONTH));
    }

    /**
     * Returns `[startLocalMs, endLocalMs]` spanning the full local calendar month.
     */
    @NonNull
    public static long[] getLocalMonthBounds(int year, int monthZeroBased) {
        Calendar cal = Calendar.getInstance();
        cal.set(year, monthZeroBased, 1, 0, 0, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long start = cal.getTimeInMillis();
        cal.add(Calendar.MONTH, 1);
        long end = cal.getTimeInMillis() - 1L;
        return new long[]{start, end};
    }

    /**
     * Converts a UTC midnight day timestamp to local start/end milliseconds (`[00:00:00.000, 23:59:59.999]`).
     */
    @NonNull
    public static long[] utcDayToLocalBounds(long utcMidnightMillis) {
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        utc.setTimeInMillis(utcMidnightMillis);
        Calendar local = Calendar.getInstance();
        local.set(
                utc.get(Calendar.YEAR),
                utc.get(Calendar.MONTH),
                utc.get(Calendar.DAY_OF_MONTH),
                0, 0, 0);
        local.set(Calendar.MILLISECOND, 0);
        long start = local.getTimeInMillis();
        local.add(Calendar.DAY_OF_YEAR, 1);
        long end = local.getTimeInMillis() - 1L;
        return new long[]{start, end};
    }

    public static int compareYmd(int y1, int m1, int d1, int y2, int m2, int d2) {
        if (y1 != y2) return Integer.compare(y1, y2);
        if (m1 != m2) return Integer.compare(m1, m2);
        return Integer.compare(d1, d2);
    }

    public static int compareYearMonth(int y1, int m1, int y2, int m2) {
        if (y1 != y2) return Integer.compare(y1, y2);
        return Integer.compare(m1, m2);
    }

    /**
     * Clamps `(year, monthZeroBased)` inside `[minYear..maxYear, minMonth..maxMonth]` when switching years.
     */
    @NonNull
    public static int[] clampMonthToBounds(
            int year, int monthZeroBased,
            int minY, int minM,
            int maxY, int maxM) {
        if (compareYearMonth(year, monthZeroBased, minY, minM) < 0) {
            return new int[]{minY, minM};
        }
        if (compareYearMonth(year, monthZeroBased, maxY, maxM) > 0) {
            return new int[]{maxY, maxM};
        }
        return new int[]{year, monthZeroBased};
    }

    public static boolean isWithinBounds(
            int year, int monthZeroBased, int dayOfMonth,
            int minY, int minM, int minD,
            int maxY, int maxM, int maxD) {
        return compareYmd(year, monthZeroBased, dayOfMonth, minY, minM, minD) >= 0
                && compareYmd(year, monthZeroBased, dayOfMonth, maxY, maxM, maxD) <= 0;
    }

    /**
     * Only allows selecting days within `[min .. max]` that actually have at least one logged entry.
     */
    public static boolean isDaySelectable(
            int year, int monthZeroBased, int dayOfMonth,
            int minY, int minM, int minD,
            int maxY, int maxM, int maxD,
            @Nullable Set<String> loggedDateKeys) {
        if (!isWithinBounds(year, monthZeroBased, dayOfMonth, minY, minM, minD, maxY, maxM, maxD)) {
            return false;
        }
        if (loggedDateKeys == null || loggedDateKeys.isEmpty()) {
            return false;
        }
        return loggedDateKeys.contains(toLocalDateKey(year, monthZeroBased, dayOfMonth));
    }

    /**
     * Collects canonical UTC-midnight timestamps for all selectable logged days between
     * `anchorUtc` and `targetUtc` (inclusive, in either tap order).
     */
    @NonNull
    public static List<Long> collectSelectableLoggedDaysInRange(
            long anchorUtc,
            long targetUtc,
            int minY, int minM, int minD,
            int maxY, int maxM, int maxD,
            @Nullable Set<String> loggedDateKeys) {
        if (loggedDateKeys == null || loggedDateKeys.isEmpty()) {
            return Collections.emptyList();
        }
        long startUtc = Math.min(anchorUtc, targetUtc);
        long endUtc = Math.max(anchorUtc, targetUtc);

        List<Long> result = new ArrayList<>();
        Calendar cursor = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        cursor.setTimeInMillis(startUtc);

        while (cursor.getTimeInMillis() <= endUtc) {
            int y = cursor.get(Calendar.YEAR);
            int m = cursor.get(Calendar.MONTH);
            int d = cursor.get(Calendar.DAY_OF_MONTH);
            if (isDaySelectable(y, m, d, minY, minM, minD, maxY, maxM, maxD, loggedDateKeys)) {
                result.add(toUtcMidnightMillis(y, m, d));
            }
            cursor.add(Calendar.DAY_OF_MONTH, 1);
        }
        return result;
    }

    @NonNull
    public static String formatSelectedDatesSummary(@NonNull Collection<Long> daysUtc, @NonNull Locale locale) {
        if (daysUtc.isEmpty()) return "";
        List<Long> sorted = new ArrayList<>(daysUtc);
        Collections.sort(sorted);

        SimpleDateFormat singleFmt = new SimpleDateFormat("MMMM d, yyyy", locale);
        singleFmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        if (sorted.size() == 1) {
            return singleFmt.format(new Date(sorted.get(0)));
        }

        SimpleDateFormat shortFmt = new SimpleDateFormat("MMM d", locale);
        shortFmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        int maxShown = Math.min(3, sorted.size());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < maxShown; i++) {
            if (i > 0) sb.append(", ");
            sb.append(shortFmt.format(new Date(sorted.get(i))));
        }
        if (sorted.size() > 3) {
            sb.append(" +").append(sorted.size() - 3);
        }
        return sb.toString();
    }

    /**
     * Returns true when sorted UTC-midnight days form one continuous day-by-day span
     * (so SQLite can scan the `timestamp` B-tree index directly without `strftime` per-row).
     */
    public static boolean isContiguousCalendarSpan(@Nullable Collection<Long> daysUtc) {
        if (daysUtc == null || daysUtc.size() <= 1) {
            return true;
        }
        List<Long> sorted = new ArrayList<>(daysUtc);
        Collections.sort(sorted);
        Calendar cursor = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        for (int i = 1; i < sorted.size(); i++) {
            long prev = sorted.get(i - 1);
            long cur = sorted.get(i);
            if (cur == prev) continue;
            cursor.setTimeInMillis(prev);
            cursor.add(Calendar.DAY_OF_MONTH, 1);
            if (cursor.getTimeInMillis() != cur) {
                return false;
            }
        }
        return true;
    }

    /**
     * Computes the outer local `[minStartMs, maxEndMs]` span covering all chosen UTC-midnight days.
     */
    @Nullable
    public static long[] getOuterLocalBounds(@Nullable Collection<Long> daysUtc) {
        if (daysUtc == null || daysUtc.isEmpty()) return null;
        long minUtc = Long.MAX_VALUE;
        long maxUtc = Long.MIN_VALUE;
        for (Long d : daysUtc) {
            if (d == null) continue;
            if (d < minUtc) minUtc = d;
            if (d > maxUtc) maxUtc = d;
        }
        if (minUtc == Long.MAX_VALUE) return null;
        long[] startBounds = utcDayToLocalBounds(minUtc);
        long[] endBounds = utcDayToLocalBounds(maxUtc);
        return new long[]{startBounds[0], endBounds[1]};
    }

    @NonNull
    public static List<String> toLocalDateKeyList(@Nullable Collection<Long> daysUtc) {
        if (daysUtc == null || daysUtc.isEmpty()) {
            return Collections.singletonList("");
        }
        List<String> keys = new ArrayList<>(daysUtc.size());
        for (Long dayUtc : daysUtc) {
            if (dayUtc != null) {
                keys.add(utcMidnightToLocalDateKey(dayUtc));
            }
        }
        return keys.isEmpty() ? Collections.singletonList("") : keys;
    }
}
