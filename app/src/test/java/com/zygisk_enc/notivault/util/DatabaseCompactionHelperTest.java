package com.zygisk_enc.notivault.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DatabaseCompactionHelperTest {

    @Test
    public void computeSavedBytes_handlesSavingsGrowthAndInvalidInputs() {
        long before = 250L * 1024L * 1024L;
        long after = 30L * 1024L * 1024L;
        assertEquals(220L * 1024L * 1024L, DatabaseCompactionHelper.computeSavedBytes(before, after));

        // Never returns negative savings if an empty DB grew slightly after FTS4 setup
        assertEquals(0L, DatabaseCompactionHelper.computeSavedBytes(1024L, 4096L));
        assertEquals(0L, DatabaseCompactionHelper.computeSavedBytes(0L, 1024L));
        assertEquals(0L, DatabaseCompactionHelper.computeSavedBytes(-10L, 500L));
    }

    @Test
    public void formatByteSize_formatsBytesKilobytesMegabytesAndGigabytes() {
        assertEquals("0 B", DatabaseCompactionHelper.formatByteSize(-5L));
        assertEquals("512 B", DatabaseCompactionHelper.formatByteSize(512L));
        assertEquals("1.5 KB", DatabaseCompactionHelper.formatByteSize(1536L));
        assertEquals("30.00 MB", DatabaseCompactionHelper.formatByteSize(30L * 1024L * 1024L));
        assertEquals("1.50 GB", DatabaseCompactionHelper.formatByteSize(1536L * 1024L * 1024L));
    }

    @Test
    public void snapshot_clampsNegativeSizesAndComputesSavedBytes() {
        DatabaseCompactionHelper.CompactionSnapshot snapshot =
                new DatabaseCompactionHelper.CompactionSnapshot(
                        DatabaseCompactionHelper.STATE_AWAITING_OK,
                        250L * 1024L * 1024L,
                        30L * 1024L * 1024L);
        assertEquals(220L * 1024L * 1024L, snapshot.getSavedBytes());

        DatabaseCompactionHelper.CompactionSnapshot clamped =
                new DatabaseCompactionHelper.CompactionSnapshot(
                        DatabaseCompactionHelper.STATE_NONE, -100L, -50L);
        assertEquals(0L, clamped.beforeBytes);
        assertEquals(0L, clamped.afterBytes);
        assertEquals(0L, clamped.getSavedBytes());
    }
}
