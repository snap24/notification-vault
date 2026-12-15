package com.zygisk_enc.notivault.util;

import com.zygisk_enc.notivault.database.NotificationEntity;
import com.zygisk_enc.notivault.repository.NotificationRepository;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MediaAndBackupHelpersTest {

    @Test
    public void mediaFileNameDetection_identifiesVaultMediaExtensionsAndPrefixes() {
        assertTrue(MediaStorageHelper.isMediaFileName("img_com.app_123.jpg"));
        assertTrue(MediaStorageHelper.isMediaFileName("notif_icon.dat"));
        assertTrue(MediaStorageHelper.isMediaFileName("attachment.enc"));
        assertTrue(MediaStorageHelper.isMediaFileName("photo.jpg"));

        assertFalse(MediaStorageHelper.isMediaFileName(null));
        assertFalse(MediaStorageHelper.isMediaFileName("backup_data.json"));
        assertFalse(MediaStorageHelper.isMediaFileName("notivault.db"));
    }

    @Test
    public void resolveMediaFile_preservesAbsoluteAndResolvesRelative() {
        File filesDir = new File("/data/user/0/com.zygisk_enc.notivault/files");
        File rel = MediaStorageHelper.resolveMediaFile(filesDir, "img_test.jpg");
        assertEquals(new File(filesDir, "img_test.jpg").getPath(), rel.getPath());

        File abs = MediaStorageHelper.resolveMediaFile(filesDir, "/custom/path/img_test.jpg");
        assertEquals("/custom/path/img_test.jpg", abs.getPath());
    }

    @Test
    public void formatBytes_formatsAllUnitsCorrectly() {
        assertEquals("0 B", MediaStorageHelper.formatBytes(0L));
        assertEquals("512 B", MediaStorageHelper.formatBytes(512L));
        assertEquals("1.5 KB", MediaStorageHelper.formatBytes(1536L));
        assertEquals("2.00 MB", MediaStorageHelper.formatBytes(2L * 1024L * 1024L));
        assertEquals("1.50 GB", MediaStorageHelper.formatBytes(3L * 512L * 1024L * 1024L));
    }

    @Test
    public void isPlaintextBackup_detectsZipJsonBomAndRejectsCiphertext() {
        assertFalse(BackupUtil.isPlaintextBackup(null));
        assertFalse(BackupUtil.isPlaintextBackup(new byte[]{1, 2, 3}));

        // ZIP local file header PK\x03\x04
        assertTrue(BackupUtil.isPlaintextBackup(new byte[]{0x50, 0x4B, 0x03, 0x04, 0x00}));
        // Plain JSON with leading whitespace
        assertTrue(BackupUtil.isPlaintextBackup("  \n\t{\"version\":2}".getBytes(StandardCharsets.UTF_8)));
        // UTF-8 BOM + JSON
        byte[] bomJson = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, ' ', '{', '"', 'v', '"', ':', '2', '}'};
        assertTrue(BackupUtil.isPlaintextBackup(bomJson));
        // Random encrypted salt/IV bytes
        assertFalse(BackupUtil.isPlaintextBackup(new byte[]{0x12, 0x34, 0x56, 0x78, (byte) 0x9A}));
    }

    @Test
    public void dateUtils_formatsTodayYesterdayOlderAndGroupKey() {
        Calendar cal = Calendar.getInstance();
        long now = cal.getTimeInMillis();
        assertEquals("Today", DateUtils.getRelativeTimeLabel(now));
        assertEquals(new SimpleDateFormat("yyyyMMdd", Locale.US).format(cal.getTime()),
                DateUtils.getDateGroupKey(now));

        cal.add(Calendar.DAY_OF_YEAR, -1);
        assertEquals("Yesterday", DateUtils.getRelativeTimeLabel(cal.getTimeInMillis()));

        cal.set(2024, Calendar.JANUARY, 15, 10, 30, 0);
        String expectedOlder = new SimpleDateFormat("MMMM d, yyyy", Locale.getDefault()).format(cal.getTime());
        assertEquals(expectedOlder, DateUtils.getRelativeTimeLabel(cal.getTimeInMillis()));
        assertEquals("20240115", DateUtils.getDateGroupKey(cal.getTimeInMillis()));
    }

    @Test
    public void notificationEntity_initializesSafeDefaults() {
        NotificationEntity entity = new NotificationEntity("com.app", "App", null, null, null, 1000L);
        assertEquals("", entity.title);
        assertEquals("", entity.text);
        assertNull(entity.bigText);
        assertEquals(1, entity.duplicateCount);
        assertEquals(0, entity.userId);
        assertFalse(entity.isRead);
        assertFalse(entity.isFavorite);
    }

    @Test
    public void buildCloudBackupFilename_supportsTimestampedAndStagingSingleFileModes() {
        assertEquals("notivault_backup_20261215_023000.vault",
                BackupUtil.buildCloudBackupFilename(false, "20261215_023000"));
        assertEquals("notivault_backup_tmp_20261215_023000.vault",
                BackupUtil.buildCloudBackupFilename(true, "20261215_023000"));
    }

    @Test
    public void repositorySliceList_chunksLargeListsWithoutDroppingElements() {
        java.util.List<String> items = new java.util.ArrayList<>();
        for (int i = 0; i < 1205; i++) {
            items.add("pkg." + i);
        }
        java.util.List<java.util.List<String>> slices =
                NotificationRepository.sliceList(items, NotificationRepository.SQLITE_IN_CLAUSE_CHUNK_SIZE);
        assertEquals(3, slices.size());
        assertEquals(500, slices.get(0).size());
        assertEquals(500, slices.get(1).size());
        assertEquals(205, slices.get(2).size());
        assertTrue(NotificationRepository.sliceList(null, 500).isEmpty());
    }
}
