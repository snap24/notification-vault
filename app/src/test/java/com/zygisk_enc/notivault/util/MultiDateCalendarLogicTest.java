package com.zygisk_enc.notivault.util;

import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MultiDateCalendarLogicTest {

    @Test
    public void dateKeysAndUtcMidnightRoundTrip() {
        long utcMs = MultiDateCalendarLogic.toUtcMidnightMillis(2026, Calendar.DECEMBER, 5);
        assertEquals("2026-12-05", MultiDateCalendarLogic.toLocalDateKey(2026, Calendar.DECEMBER, 5));
        assertEquals("2026-12-05", MultiDateCalendarLogic.utcMidnightToLocalDateKey(utcMs));
    }

    @Test
    public void isDaySelectable_locksOutsideBoundsAndEmptyDays() {
        Set<String> logged = new HashSet<>(Arrays.asList("2026-11-30", "2026-12-02", "2026-12-10", "2026-12-20"));

        // Inside [Dec 1 .. Dec 15] and logged -> selectable
        assertTrue(MultiDateCalendarLogic.isDaySelectable(
                2026, Calendar.DECEMBER, 2, 2026, Calendar.DECEMBER, 1, 2026, Calendar.DECEMBER, 15, logged));
        assertTrue(MultiDateCalendarLogic.isDaySelectable(
                2026, Calendar.DECEMBER, 10, 2026, Calendar.DECEMBER, 1, 2026, Calendar.DECEMBER, 15, logged));

        // Inside [Dec 1 .. Dec 15] but 0 logs -> locked
        assertFalse(MultiDateCalendarLogic.isDaySelectable(
                2026, Calendar.DECEMBER, 3, 2026, Calendar.DECEMBER, 1, 2026, Calendar.DECEMBER, 15, logged));

        // Before min or after max even if in set -> locked
        assertFalse(MultiDateCalendarLogic.isDaySelectable(
                2026, Calendar.NOVEMBER, 30, 2026, Calendar.DECEMBER, 1, 2026, Calendar.DECEMBER, 15, logged));
        assertFalse(MultiDateCalendarLogic.isDaySelectable(
                2026, Calendar.DECEMBER, 20, 2026, Calendar.DECEMBER, 1, 2026, Calendar.DECEMBER, 15, logged));
        assertFalse(MultiDateCalendarLogic.isDaySelectable(
                2026, Calendar.DECEMBER, 2, 2026, Calendar.DECEMBER, 1, 2026, Calendar.DECEMBER, 15, Collections.emptySet()));
    }

    @Test
    public void collectSelectableLoggedDaysInRange_skipsEmptyDaysAndHandlesReverseOrder() {
        Set<String> logged = new HashSet<>(Arrays.asList("2026-12-01", "2026-12-04", "2026-12-09"));
        long d1 = MultiDateCalendarLogic.toUtcMidnightMillis(2026, Calendar.DECEMBER, 1);
        long d4 = MultiDateCalendarLogic.toUtcMidnightMillis(2026, Calendar.DECEMBER, 4);
        long d9 = MultiDateCalendarLogic.toUtcMidnightMillis(2026, Calendar.DECEMBER, 9);

        List<Long> forward = MultiDateCalendarLogic.collectSelectableLoggedDaysInRange(
                d1, d9, 2026, Calendar.DECEMBER, 1, 2026, Calendar.DECEMBER, 15, logged);
        List<Long> reverse = MultiDateCalendarLogic.collectSelectableLoggedDaysInRange(
                d9, d1, 2026, Calendar.DECEMBER, 1, 2026, Calendar.DECEMBER, 15, logged);

        assertEquals(Arrays.asList(d1, d4, d9), forward);
        assertEquals(forward, reverse);
    }

    @Test
    public void formatSelectedDatesSummary_formatsSingleMultipleAndOverflowCleanly() {
        long d1 = MultiDateCalendarLogic.toUtcMidnightMillis(2026, Calendar.DECEMBER, 1);
        long d4 = MultiDateCalendarLogic.toUtcMidnightMillis(2026, Calendar.DECEMBER, 4);
        long d9 = MultiDateCalendarLogic.toUtcMidnightMillis(2026, Calendar.DECEMBER, 9);
        long d12 = MultiDateCalendarLogic.toUtcMidnightMillis(2026, Calendar.DECEMBER, 12);

        assertEquals("December 1, 2026", MultiDateCalendarLogic.formatSelectedDatesSummary(Collections.singletonList(d1), Locale.US));
        assertEquals("Dec 1, Dec 4, Dec 9", MultiDateCalendarLogic.formatSelectedDatesSummary(Arrays.asList(d9, d1, d4), Locale.US));
        assertEquals("Dec 1, Dec 4, Dec 9 +1", MultiDateCalendarLogic.formatSelectedDatesSummary(Arrays.asList(d12, d9, d1, d4), Locale.US));
    }

    @Test
    public void clampMonthToBounds_clampsOutOfBoundsYearJumpsCleanly() {
        int[] belowMin = MultiDateCalendarLogic.clampMonthToBounds(
                2025, Calendar.MARCH, 2025, Calendar.JUNE, 2026, Calendar.DECEMBER);
        assertEquals(2025, belowMin[0]);
        assertEquals(Calendar.JUNE, belowMin[1]);

        int[] aboveMax = MultiDateCalendarLogic.clampMonthToBounds(
                2026, Calendar.DECEMBER, 2025, Calendar.JUNE, 2026, Calendar.OCTOBER);
        assertEquals(2026, aboveMax[0]);
        assertEquals(Calendar.OCTOBER, aboveMax[1]);

        int[] inside = MultiDateCalendarLogic.clampMonthToBounds(
                2026, Calendar.MARCH, 2025, Calendar.JUNE, 2026, Calendar.OCTOBER);
        assertEquals(2026, inside[0]);
        assertEquals(Calendar.MARCH, inside[1]);
    }

    @Test
    public void isContiguousAndDateKeyList_distinguishesContinuousSpansFromGaps() {
        long d1 = MultiDateCalendarLogic.toUtcMidnightMillis(2026, Calendar.DECEMBER, 1);
        long d2 = MultiDateCalendarLogic.toUtcMidnightMillis(2026, Calendar.DECEMBER, 2);
        long d3 = MultiDateCalendarLogic.toUtcMidnightMillis(2026, Calendar.DECEMBER, 3);
        long d5 = MultiDateCalendarLogic.toUtcMidnightMillis(2026, Calendar.DECEMBER, 5);

        assertTrue(MultiDateCalendarLogic.isContiguousCalendarSpan(Collections.singletonList(d1)));
        assertTrue(MultiDateCalendarLogic.isContiguousCalendarSpan(Arrays.asList(d3, d1, d2)));
        assertFalse(MultiDateCalendarLogic.isContiguousCalendarSpan(Arrays.asList(d1, d3, d5)));

        assertEquals(Arrays.asList("2026-12-01", "2026-12-05"),
                MultiDateCalendarLogic.toLocalDateKeyList(Arrays.asList(d1, d5)));

        long[] outer = MultiDateCalendarLogic.getOuterLocalBounds(Arrays.asList(d5, d1));
        long[] b1 = MultiDateCalendarLogic.utcDayToLocalBounds(d1);
        long[] b5 = MultiDateCalendarLogic.utcDayToLocalBounds(d5);
        assertEquals(b1[0], outer[0]);
        assertEquals(b5[1], outer[1]);
    }
}
