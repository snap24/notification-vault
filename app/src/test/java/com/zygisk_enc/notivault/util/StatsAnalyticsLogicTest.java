package com.zygisk_enc.notivault.util;

import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class StatsAnalyticsLogicTest {

    @Test
    public void computeVelocityRate_usesEffectiveStartForAllTimeAndHoursForSingleDay() {
        long dayMs = 24L * 60L * 60L * 1000L;
        long end = 1_700_000_000_000L + 10L * dayMs;
        long oldest = 1_700_000_000_000L;

        // 100 notifications over 10 days -> 10.0 / day (not ~0.0 / day from 1970 epoch)
        assertEquals("10.0 / day",
                StatsAnalyticsLogic.computeVelocityRate(100, false, oldest, end, Locale.US));

        // 24 notifications over 12 hours -> 2.0 / hr
        long twelveHoursAgo = end - 12L * 60L * 60L * 1000L;
        assertEquals("2.0 / hr",
                StatsAnalyticsLogic.computeVelocityRate(24, true, twelveHoursAgo, end, Locale.US));
    }

    @Test
    public void computePeriodDeltaPercent_handlesIncreaseDecreaseAndZeroBaseline() {
        assertNull(StatsAnalyticsLogic.computePeriodDeltaPercent(15, 0));
        assertEquals(Integer.valueOf(50), StatsAnalyticsLogic.computePeriodDeltaPercent(150, 100));
        assertEquals(Integer.valueOf(-25), StatsAnalyticsLogic.computePeriodDeltaPercent(75, 100));
        assertEquals(Integer.valueOf(0), StatsAnalyticsLogic.computePeriodDeltaPercent(100, 100));
    }

    @Test
    public void buildDailyTrendBuckets_usesCalendarMidnightsAcrossMidnightBoundaries() {
        Calendar cal = Calendar.getInstance();
        cal.set(2026, Calendar.DECEMBER, 10, 23, 50, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long lateNightDec10 = cal.getTimeInMillis();

        cal.set(2026, Calendar.DECEMBER, 11, 0, 10, 0);
        long earlyMorningDec11 = cal.getTimeInMillis();

        cal.set(2026, Calendar.DECEMBER, 10, 0, 0, 0);
        long start = cal.getTimeInMillis();

        cal.set(2026, Calendar.DECEMBER, 12, 18, 0, 0);
        long end = cal.getTimeInMillis();

        List<StatsAnalyticsLogic.BucketPoint> bars = StatsAnalyticsLogic.buildDailyTrendBuckets(
                Arrays.asList(lateNightDec10, lateNightDec10, earlyMorningDec11),
                start, end, 7, false, Locale.US);

        assertEquals(3, bars.size());
        assertEquals("10", bars.get(0).axisLabel);
        assertEquals(2, bars.get(0).count);
        assertTrue(bars.get(0).isPeak);
        assertEquals("11", bars.get(1).axisLabel);
        assertEquals(1, bars.get(1).count);
        assertEquals("12", bars.get(2).axisLabel);
        assertEquals(0, bars.get(2).count);
    }

    @Test
    public void buildMonthlyAndWeekdayBuckets_aggregateCorrectly() {
        Calendar cal = Calendar.getInstance();
        cal.set(2026, Calendar.OCTOBER, 5, 10, 0, 0); // Monday
        long oct = cal.getTimeInMillis();
        cal.set(2026, Calendar.DECEMBER, 7, 15, 0, 0); // Monday
        long dec1 = cal.getTimeInMillis();
        cal.set(2026, Calendar.DECEMBER, 8, 15, 0, 0); // Tuesday
        long dec2 = cal.getTimeInMillis();

        List<StatsAnalyticsLogic.BucketPoint> months = StatsAnalyticsLogic.buildMonthlyTrendBuckets(
                Arrays.asList(oct, dec1, dec2), dec2, Locale.US);
        assertEquals(3, months.size());
        assertEquals("Oct", months.get(0).axisLabel);
        assertEquals(1, months.get(0).count);
        assertEquals("Nov", months.get(1).axisLabel);
        assertEquals(0, months.get(1).count);
        assertEquals("Dec", months.get(2).axisLabel);
        assertEquals(2, months.get(2).count);
        assertTrue(months.get(2).isPeak);

        List<StatsAnalyticsLogic.BucketPoint> weekdays = StatsAnalyticsLogic.buildWeekdayDistribution(
                Arrays.asList(oct, dec1, dec2), Locale.US);
        assertEquals(7, weekdays.size());
        // Locale.US starts on Sunday -> Monday is index 1, Tuesday is index 2
        assertEquals(2, weekdays.get(1).count);
        assertTrue(weekdays.get(1).isPeak);
        assertEquals(1, weekdays.get(2).count);
    }
}
