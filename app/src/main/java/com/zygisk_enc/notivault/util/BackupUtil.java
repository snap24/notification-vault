package com.zygisk_enc.notivault.util;

import android.content.Context;
import android.net.Uri;
import android.util.JsonReader;
import android.util.JsonToken;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.NotificationEntity;
import com.zygisk_enc.notivault.database.ToastEntity;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

public class BackupUtil {

    public static final String SINGLE_CLOUD_BACKUP_FILENAME = "notivault_backup.vault";
    private static final String STAGING_CLOUD_BACKUP_PREFIX = "notivault_backup_tmp_";
    private static final int ITERATIONS = 10000;
    private static final int KEY_LENGTH = 256;

    public interface BackupCallback {
        void onSuccess();
        void onFailure(Exception e);
    }

    public interface BackupProgressListener extends BackupCallback {
        void onProgress(int progress);
    }

    private static class RawNotificationItem {
        String packageName = "unknown";
        String appName = "Unknown App";
        String title = "";
        String text = "";
        String bigText = null;
        long timestamp = System.currentTimeMillis();
        boolean isRead = false;
        boolean isFavorite = false;
        int duplicateCount = 1;
        String bundleId = null;
        String imagePath = null;
        int userId = 0;
        String metadata = null;
    }

    private static class RawToastItem {
        String packageName = "unknown";
        String appName = "Unknown App";
        String text = "";
        long timestamp = System.currentTimeMillis();
        int userId = 0;
    }

    private static SecretKey deriveKey(String password, byte[] salt) throws Exception {
        SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        KeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_LENGTH);
        SecretKey tmp = factory.generateSecret(spec);
        return new SecretKeySpec(tmp.getEncoded(), "AES");
    }

    private static byte[] encryptBytes(byte[] rawBytes, String password) throws Exception {
        byte[] salt = new byte[16];
        SecureRandom random = new SecureRandom();
        random.nextBytes(salt);
        
        SecretKey key = deriveKey(password, salt);
        
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        byte[] iv = new byte[12];
        random.nextBytes(iv);
        GCMParameterSpec parameterSpec = new GCMParameterSpec(128, iv);
        cipher.init(Cipher.ENCRYPT_MODE, key, parameterSpec);
        
        byte[] ciphertext = cipher.doFinal(rawBytes);
        
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        bos.write(salt);
        bos.write(iv);
        bos.write(ciphertext);
        return bos.toByteArray();
    }

    private static byte[] decryptBytes(byte[] encryptedBytes, String password) throws Exception {
        if (encryptedBytes.length < 28) {
            throw new Exception("Invalid encrypted file length");
        }
        
        byte[] salt = new byte[16];
        System.arraycopy(encryptedBytes, 0, salt, 0, 16);
        
        byte[] iv = new byte[12];
        System.arraycopy(encryptedBytes, 16, iv, 0, 12);
        
        SecretKey key = deriveKey(password, salt);
        
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        GCMParameterSpec parameterSpec = new GCMParameterSpec(128, iv);
        cipher.init(Cipher.DECRYPT_MODE, key, parameterSpec);
        
        return cipher.doFinal(encryptedBytes, 28, encryptedBytes.length - 28);
    }

    private static boolean isZip(byte[] bytes) {
        if (bytes == null || bytes.length < 4) return false;
        return bytes[0] == 0x50 && bytes[1] == 0x4B && bytes[2] == 0x03 && bytes[3] == 0x04;
    }

    public static boolean isPlaintextBackup(byte[] bytes) {
        if (bytes == null || bytes.length < 4) return false;
        if (isZip(bytes)) return true;
        // Check if JSON: skip UTF-8 BOM if present, skip whitespace, check '{'
        int offset = 0;
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            offset = 3;
        }
        while (offset < bytes.length && (bytes[offset] == ' ' || bytes[offset] == '\t' || bytes[offset] == '\r' || bytes[offset] == '\n')) {
            offset++;
        }
        return offset < bytes.length && bytes[offset] == '{';
    }

    public static boolean isBackupEncrypted(Context context, Uri fileUri) {
        if (context == null || fileUri == null) return false;
        try (InputStream is = context.getContentResolver().openInputStream(fileUri)) {
            if (is == null) return false;
            byte[] header = new byte[64];
            int read = is.read(header);
            if (read < 4) return false;
            byte[] actual = new byte[read];
            System.arraycopy(header, 0, actual, 0, read);
            return !isPlaintextBackup(actual);
        } catch (Exception e) {
            return false;
        }
    }

    public static void exportBackup(Context context, Uri fileUri, String password, boolean includeMedia, BackupCallback callback) {
        AppExecutor.execute(() -> {
            int cores = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors()));
            ExecutorService threadPool = Executors.newFixedThreadPool(cores, r -> new Thread(() -> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_FOREGROUND);
                r.run();
            }, "NotiVault-ExportWorker"));

            try {
                List<NotificationEntity> notifications = AppDatabase.getInstance(context)
                        .notificationDao().getAllNotificationsSync();
                List<ToastEntity> toasts = AppDatabase.getInstance(context)
                        .toastDao().getAllToastsSync();

                final int notifTotal = notifications.size();
                final int toastTotal = toasts.size();
                final int totalItems = notifTotal + toastTotal;
                final AtomicInteger processedCounter = new AtomicInteger(0);
                final AtomicInteger lastReportedPercent = new AtomicInteger(-1);

                final JSONObject[] exportNotifs = new JSONObject[notifTotal];
                final Map<String, byte[]> mediaFiles = new ConcurrentHashMap<>();
                List<Future<?>> tasks = new ArrayList<>();

                int notifChunkSize = Math.max(50, (notifTotal + cores - 1) / cores);
                for (int i = 0; i < notifTotal; i += notifChunkSize) {
                    final int start = i;
                    final int end = Math.min(i + notifChunkSize, notifTotal);
                    tasks.add(threadPool.submit(() -> {
                        for (int j = start; j < end; j++) {
                            NotificationEntity notif = notifications.get(j);
                            JSONObject obj = new JSONObject();
                            try {
                                obj.put("packageName", notif.packageName);
                                obj.put("appName", notif.appName);

                                String decryptedTitle = EncryptionHelper.decrypt(notif.title);
                                String decryptedText = EncryptionHelper.decrypt(notif.text);
                                String decryptedBigText = notif.bigText != null ? EncryptionHelper.decrypt(notif.bigText) : null;

                                obj.put("title", decryptedTitle);
                                obj.put("text", decryptedText);
                                obj.put("bigText", decryptedBigText != null ? decryptedBigText : JSONObject.NULL);

                                obj.put("timestamp", notif.timestamp);
                                obj.put("isRead", notif.isRead ? 1 : 0);
                                obj.put("isFavorite", notif.isFavorite ? 1 : 0);
                                obj.put("duplicateCount", Math.max(1, notif.duplicateCount));
                                obj.put("bundleId", notif.bundleId != null ? notif.bundleId : JSONObject.NULL);
                                obj.put("userId", notif.userId);
                                obj.put("metadata", notif.metadata != null ? notif.metadata : JSONObject.NULL);

                                if (includeMedia && notif.imagePath != null && !notif.imagePath.isEmpty()) {
                                    String[] paths = notif.imagePath.split("\\|");
                                    StringBuilder savedFileNames = new StringBuilder();
                                    for (String path : paths) {
                                        File imgFile = MediaStorageHelper.resolveMediaFile(context.getFilesDir(), path.trim());
                                        if (imgFile.exists()) {
                                            byte[] decBytes = EncryptionHelper.decryptFile(imgFile);
                                            if (decBytes != null) {
                                                String fileName = imgFile.getName();
                                                mediaFiles.put(fileName, decBytes);
                                                if (savedFileNames.length() > 0) savedFileNames.append("|");
                                                savedFileNames.append(fileName);
                                            }
                                        }
                                    }
                                    if (savedFileNames.length() > 0) {
                                        obj.put("imagePath", savedFileNames.toString());
                                    } else {
                                        obj.put("imagePath", JSONObject.NULL);
                                    }
                                } else {
                                    obj.put("imagePath", JSONObject.NULL);
                                }
                            } catch (Exception e) {
                                e.printStackTrace();
                            }

                            exportNotifs[j] = obj;
                            int count = processedCounter.incrementAndGet();
                            if (callback instanceof BackupProgressListener && totalItems > 0) {
                                int progress = (count * 90) / totalItems;
                                int last = lastReportedPercent.get();
                                if (progress != last && lastReportedPercent.compareAndSet(last, progress)) {
                                    ((BackupProgressListener) callback).onProgress(progress);
                                }
                            }
                        }
                    }));
                }

                final JSONObject[] exportToasts = new JSONObject[toastTotal];
                int toastChunkSize = Math.max(50, (toastTotal + cores - 1) / cores);
                for (int i = 0; i < toastTotal; i += toastChunkSize) {
                    final int start = i;
                    final int end = Math.min(i + toastChunkSize, toastTotal);
                    tasks.add(threadPool.submit(() -> {
                        for (int j = start; j < end; j++) {
                            ToastEntity toast = toasts.get(j);
                            JSONObject obj = new JSONObject();
                            try {
                                obj.put("packageName", toast.packageName);
                                obj.put("appName", toast.appName);
                                obj.put("text", EncryptionHelper.decrypt(toast.text));
                                obj.put("timestamp", toast.timestamp);
                                obj.put("userId", toast.userId);
                            } catch (Exception e) {
                                e.printStackTrace();
                            }

                            exportToasts[j] = obj;
                            int count = processedCounter.incrementAndGet();
                            if (callback instanceof BackupProgressListener && totalItems > 0) {
                                int progress = (count * 90) / totalItems;
                                int last = lastReportedPercent.get();
                                if (progress != last && lastReportedPercent.compareAndSet(last, progress)) {
                                    ((BackupProgressListener) callback).onProgress(progress);
                                }
                            }
                        }
                    }));
                }

                for (Future<?> task : tasks) {
                    task.get();
                }

                JSONArray jsonArray = new JSONArray();
                for (JSONObject obj : exportNotifs) {
                    if (obj != null) jsonArray.put(obj);
                }

                JSONArray toastsArray = new JSONArray();
                for (JSONObject obj : exportToasts) {
                    if (obj != null) toastsArray.put(obj);
                }

                JSONObject rootJson = new JSONObject();
                rootJson.put("version", 2);
                rootJson.put("notifications", jsonArray);
                rootJson.put("toasts", toastsArray);

                String jsonString = rootJson.toString(2);
                byte[] jsonBytes = jsonString.getBytes(StandardCharsets.UTF_8);
                jsonString = null;
                byte[] finalBytesToEncrypt;

                if (includeMedia && !mediaFiles.isEmpty()) {
                    try (ByteArrayOutputStream zipBos = new ByteArrayOutputStream()) {
                        try (ZipOutputStream zos = new ZipOutputStream(zipBos)) {
                            ZipEntry jsonEntry = new ZipEntry("backup_data.json");
                            zos.putNextEntry(jsonEntry);
                            zos.write(jsonBytes);
                            zos.closeEntry();
                            jsonBytes = null;

                            for (Map.Entry<String, byte[]> entry : mediaFiles.entrySet()) {
                                ZipEntry mediaEntry = new ZipEntry("media/" + entry.getKey());
                                zos.putNextEntry(mediaEntry);
                                zos.write(entry.getValue());
                                zos.closeEntry();
                            }
                        }
                        mediaFiles.clear();
                        finalBytesToEncrypt = zipBos.toByteArray();
                    }
                } else {
                    mediaFiles.clear();
                    finalBytesToEncrypt = jsonBytes;
                    jsonBytes = null;
                }

                byte[] dataToWrite;
                if (password != null && !password.trim().isEmpty()) {
                    dataToWrite = encryptBytes(finalBytesToEncrypt, password.trim());
                    finalBytesToEncrypt = null;
                } else {
                    dataToWrite = finalBytesToEncrypt;
                }

                try (OutputStream os = context.getContentResolver().openOutputStream(fileUri)) {
                    if (os != null) {
                        os.write(dataToWrite);
                        if (callback instanceof BackupProgressListener) {
                            ((BackupProgressListener) callback).onProgress(100);
                        }
                        callback.onSuccess();
                    } else {
                        callback.onFailure(new Exception("Output stream is null"));
                    }
                }
            } catch (Exception e) {
                callback.onFailure(e);
            } finally {
                threadPool.shutdown();
            }
        });
    }

    public static void importBackup(Context context, Uri fileUri, String password, BackupCallback callback) {
        AppExecutor.execute(() -> {
            int cores = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors()));
            ExecutorService threadPool = Executors.newFixedThreadPool(cores, r -> new Thread(() -> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_FOREGROUND);
                r.run();
            }, "NotiVault-ImportWorker"));
            File tempJsonFile = null;
            try {
                byte[] fileBytes;
                try (InputStream is = context.getContentResolver().openInputStream(fileUri)) {
                    if (is == null) {
                        callback.onFailure(new Exception("Input stream is null"));
                        return;
                    }
                    try (ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[4096];
                        int len;
                        while ((len = is.read(buffer)) > 0) {
                            bos.write(buffer, 0, len);
                        }
                        fileBytes = bos.toByteArray();
                    }
                }

                // Decrypt using user password IF encrypted, or load directly if plaintext
                byte[] decrypted;
                if (isPlaintextBackup(fileBytes)) {
                    decrypted = fileBytes;
                } else {
                    if (password == null || password.trim().isEmpty()) {
                        callback.onFailure(new Exception("This backup file is encrypted. Please enter the password."));
                        return;
                    }
                    try {
                        decrypted = decryptBytes(fileBytes, password.trim());
                    } catch (Exception e) {
                        callback.onFailure(new Exception("Incorrect password or corrupted backup file."));
                        return;
                    }
                }
                fileBytes = null;

                final boolean backupIsZip = isZip(decrypted);
                if (backupIsZip) {
                    try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(decrypted))) {
                        ZipEntry entry;
                        byte[] buffer = new byte[8192];
                        while ((entry = zis.getNextEntry()) != null) {
                            if (!entry.isDirectory() && "backup_data.json".equals(entry.getName())) {
                                tempJsonFile = new File(context.getCacheDir(), "import_temp_backup_data.json");
                                try (FileOutputStream fos = new FileOutputStream(tempJsonFile)) {
                                    int len;
                                    while ((len = zis.read(buffer)) > 0) {
                                        fos.write(buffer, 0, len);
                                    }
                                }
                                zis.closeEntry();
                                break;
                            }
                            zis.closeEntry();
                        }
                    }
                    if (tempJsonFile == null || !tempJsonFile.exists()) {
                        decrypted = null;
                        callback.onFailure(new Exception("Backup JSON data not found in Zip."));
                        return;
                    }
                } else {
                    tempJsonFile = new File(context.getCacheDir(), "import_temp_backup_data.json");
                    try (FileOutputStream fos = new FileOutputStream(tempJsonFile)) {
                        fos.write(decrypted);
                    }
                }

                // Parse JSON first so we know which entries are genuinely new vs already present in DB
                List<RawNotificationItem> rawNotifs = new ArrayList<>();
                List<RawToastItem> rawToasts = new ArrayList<>();
                try (FileInputStream jsonStream = new FileInputStream(tempJsonFile)) {
                    parseJsonStreaming(jsonStream, rawNotifs, rawToasts);
                } finally {
                    if (tempJsonFile != null && tempJsonFile.exists()) {
                        tempJsonFile.delete();
                    }
                }

                // Load existing DB keys cleanly to prevent duplicating rows on re-import
                AppDatabase db = AppDatabase.getInstance(context);
                java.util.Set<String> existingNotifKeys = new java.util.HashSet<>();
                List<NotificationEntity> existingNotifs = db.notificationDao().getAllNotificationsSync();
                if (existingNotifs != null) {
                    for (NotificationEntity existing : existingNotifs) {
                        String plainTitle = EncryptionHelper.isEncrypted(existing.title)
                                ? EncryptionHelper.decrypt(existing.title) : existing.title;
                        String plainText = EncryptionHelper.isEncrypted(existing.text)
                                ? EncryptionHelper.decrypt(existing.text) : existing.text;
                        existingNotifKeys.add(makeNotifDedupeKey(
                                existing.packageName, existing.userId, existing.timestamp, plainTitle, plainText));
                    }
                }
                java.util.Set<String> existingToastKeys = new java.util.HashSet<>();
                List<ToastEntity> existingToasts = db.toastDao().getAllToastsSync();
                if (existingToasts != null) {
                    for (ToastEntity existing : existingToasts) {
                        String plainText = EncryptionHelper.isEncrypted(existing.text)
                                ? EncryptionHelper.decrypt(existing.text) : existing.text;
                        existingToastKeys.add(makeToastDedupeKey(
                                existing.packageName, existing.userId, existing.timestamp, plainText));
                    }
                }

                List<RawNotificationItem> filteredRawNotifs = new ArrayList<>(rawNotifs.size());
                java.util.Set<String> neededMediaNames = new java.util.HashSet<>();
                for (RawNotificationItem raw : rawNotifs) {
                    String key = makeNotifDedupeKey(raw.packageName, raw.userId, raw.timestamp, raw.title, raw.text);
                    if (existingNotifKeys.add(key)) {
                        filteredRawNotifs.add(raw);
                        if (raw.imagePath != null && !raw.imagePath.trim().isEmpty()) {
                            for (String part : raw.imagePath.split("\\|")) {
                                String trimmed = part.trim();
                                if (!trimmed.isEmpty()) {
                                    neededMediaNames.add(trimmed);
                                }
                            }
                        }
                    }
                }

                List<RawToastItem> filteredRawToasts = new ArrayList<>(rawToasts.size());
                for (RawToastItem raw : rawToasts) {
                    String key = makeToastDedupeKey(raw.packageName, raw.userId, raw.timestamp, raw.text);
                    if (existingToastKeys.add(key)) {
                        filteredRawToasts.add(raw);
                    }
                }

                // Extract and encrypt only media needed for newly imported rows, avoiding filename collisions
                Map<String, String> mediaPathMap = new ConcurrentHashMap<>();
                if (isZip(decrypted) && !neededMediaNames.isEmpty()) {
                    try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(decrypted))) {
                        ZipEntry entry;
                        byte[] buffer = new byte[8192];
                        while ((entry = zis.getNextEntry()) != null) {
                            String entryName = entry.getName();
                            if (!entry.isDirectory() && entryName.startsWith("media/")) {
                                String fileName = new File(entryName).getName();
                                if (!fileName.isEmpty() && !"media".equals(fileName) && neededMediaNames.contains(fileName)) {
                                    File targetFile = new File(context.getFilesDir(), fileName);
                                    if (targetFile.exists()) {
                                        targetFile = new File(context.getFilesDir(),
                                                "imp_" + System.currentTimeMillis() + "_" + System.nanoTime() + "_" + fileName);
                                    }
                                    try (ByteArrayOutputStream entryBos = new ByteArrayOutputStream()) {
                                        int len;
                                        while ((len = zis.read(buffer)) > 0) {
                                            entryBos.write(buffer, 0, len);
                                        }
                                        byte[] entryBytes = entryBos.toByteArray();
                                        boolean success = EncryptionHelper.encryptFile(entryBytes, targetFile);
                                        if (success) {
                                            mediaPathMap.put(fileName, targetFile.getAbsolutePath());
                                        }
                                    }
                                }
                            }
                            zis.closeEntry();
                        }
                    }
                }

                // Immediately release large memory buffers
                decrypted = null;

                int totalItems = filteredRawNotifs.size() + filteredRawToasts.size();
                AtomicInteger processedCounter = new AtomicInteger(0);
                AtomicInteger lastImportProgress = new AtomicInteger(-1);

                // Multi-Core Parallel Chunk Conversion
                NotificationEntity[] encryptedNotifs = new NotificationEntity[filteredRawNotifs.size()];
                int notifChunkSize = Math.max(50, (filteredRawNotifs.size() + cores - 1) / cores);
                List<Future<?>> encryptTasks = new ArrayList<>();

                for (int i = 0; i < filteredRawNotifs.size(); i += notifChunkSize) {
                    final int start = i;
                    final int end = Math.min(i + notifChunkSize, filteredRawNotifs.size());
                    encryptTasks.add(threadPool.submit(() -> {
                        for (int j = start; j < end; j++) {
                            RawNotificationItem raw = filteredRawNotifs.get(j);

                            NotificationEntity notif = new NotificationEntity(
                                    raw.packageName, raw.appName, raw.title, raw.text, raw.bigText, raw.timestamp);
                            notif.isRead = raw.isRead;
                            notif.isFavorite = raw.isFavorite;
                            notif.duplicateCount = Math.max(1, raw.duplicateCount);
                            notif.bundleId = raw.bundleId;
                            notif.userId = raw.userId;
                            notif.metadata = raw.metadata;

                            if (raw.imagePath != null) {
                                String[] parts = raw.imagePath.split("\\|");
                                StringBuilder restoredPaths = new StringBuilder();
                                for (String part : parts) {
                                    String localPath = mediaPathMap.get(part.trim());
                                    if (localPath != null) {
                                        if (restoredPaths.length() > 0) restoredPaths.append("|");
                                        restoredPaths.append(localPath);
                                    }
                                }
                                notif.imagePath = restoredPaths.length() > 0 ? restoredPaths.toString() : null;
                            }

                            encryptedNotifs[j] = notif;
                            int count = processedCounter.incrementAndGet();
                            if (callback instanceof BackupProgressListener && totalItems > 0) {
                                int progress = (count * 65) / totalItems;
                                int last = lastImportProgress.get();
                                if (progress != last && lastImportProgress.compareAndSet(last, progress)) {
                                    ((BackupProgressListener) callback).onProgress(progress);
                                }
                            }
                        }
                    }));
                }

                ToastEntity[] encryptedToasts = new ToastEntity[filteredRawToasts.size()];
                int toastChunkSize = Math.max(50, (filteredRawToasts.size() + cores - 1) / cores);
                for (int i = 0; i < filteredRawToasts.size(); i += toastChunkSize) {
                    final int start = i;
                    final int end = Math.min(i + toastChunkSize, filteredRawToasts.size());
                    encryptTasks.add(threadPool.submit(() -> {
                        for (int j = start; j < end; j++) {
                            RawToastItem raw = filteredRawToasts.get(j);
                            ToastEntity toast = new ToastEntity(
                                    raw.packageName, raw.appName, raw.text, raw.timestamp);
                            toast.userId = raw.userId;
                            encryptedToasts[j] = toast;
                            int count = processedCounter.incrementAndGet();
                            if (callback instanceof BackupProgressListener && totalItems > 0) {
                                int progress = (count * 65) / totalItems;
                                int last = lastImportProgress.get();
                                if (progress != last && lastImportProgress.compareAndSet(last, progress)) {
                                    ((BackupProgressListener) callback).onProgress(progress);
                                }
                            }
                        }
                    }));
                }

                for (Future<?> task : encryptTasks) {
                    task.get();
                }

                // Batch insert into database in one single atomic transaction with chunking
                List<NotificationEntity> notifList = Arrays.asList(encryptedNotifs);
                List<ToastEntity> toastList = Arrays.asList(encryptedToasts);

                final int DB_CHUNK = 500;
                db.runInTransaction(() -> {
                    for (int i = 0; i < notifList.size(); i += DB_CHUNK) {
                        int end = Math.min(i + DB_CHUNK, notifList.size());
                        db.notificationDao().insertAll(notifList.subList(i, end));
                    }
                    for (int i = 0; i < toastList.size(); i += DB_CHUNK) {
                        int end = Math.min(i + DB_CHUNK, toastList.size());
                        db.toastDao().insertAll(toastList.subList(i, end));
                    }
                });
                db.checkpointWal();

                if (callback instanceof BackupProgressListener) {
                    ((BackupProgressListener) callback).onProgress(100);
                }

                androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
                        .edit()
                        .putInt("last_import_notif_count", notifList.size())
                        .putInt("last_import_toast_count", toastList.size())
                        .apply();

                callback.onSuccess();
            } catch (Exception e) {
                callback.onFailure(e);
            } finally {
                if (tempJsonFile != null && tempJsonFile.exists()) {
                    tempJsonFile.delete();
                }
                threadPool.shutdown();
            }
        });
    }

    private static void parseJsonStreaming(InputStream is, List<RawNotificationItem> notifs, List<RawToastItem> toasts) throws Exception {
        try (JsonReader reader = new JsonReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            JsonToken rootToken = reader.peek();
            if (rootToken == JsonToken.BEGIN_ARRAY) {
                // Legacy format: root is an array of notifications
                reader.beginArray();
                while (reader.hasNext()) {
                    notifs.add(readSingleNotification(reader));
                }
                reader.endArray();
            } else if (rootToken == JsonToken.BEGIN_OBJECT) {
                // Modern format: root is an object with notifications & toasts
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if ("notifications".equals(name) && reader.peek() == JsonToken.BEGIN_ARRAY) {
                        reader.beginArray();
                        while (reader.hasNext()) {
                            notifs.add(readSingleNotification(reader));
                        }
                        reader.endArray();
                    } else if ("toasts".equals(name) && reader.peek() == JsonToken.BEGIN_ARRAY) {
                        reader.beginArray();
                        while (reader.hasNext()) {
                            toasts.add(readSingleToast(reader));
                        }
                        reader.endArray();
                    } else {
                        reader.skipValue();
                    }
                }
                reader.endObject();
            }
        }
    }

    private static RawNotificationItem readSingleNotification(JsonReader reader) throws Exception {
        RawNotificationItem item = new RawNotificationItem();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (reader.peek() == JsonToken.NULL) {
                reader.nextNull();
                continue;
            }
            switch (name) {
                case "packageName": item.packageName = reader.nextString(); break;
                case "appName": item.appName = reader.nextString(); break;
                case "title": item.title = reader.nextString(); break;
                case "text": item.text = reader.nextString(); break;
                case "bigText": item.bigText = reader.nextString(); break;
                case "timestamp": item.timestamp = reader.nextLong(); break;
                case "isRead": item.isRead = reader.nextInt() == 1; break;
                case "isFavorite": item.isFavorite = reader.nextInt() == 1; break;
                case "duplicateCount": item.duplicateCount = Math.max(1, reader.nextInt()); break;
                case "bundleId": item.bundleId = reader.nextString(); break;
                case "imagePath": item.imagePath = reader.nextString(); break;
                case "userId": item.userId = reader.nextInt(); break;
                case "metadata": item.metadata = reader.nextString(); break;
                default: reader.skipValue(); break;
            }
        }
        reader.endObject();
        return item;
    }

    private static RawToastItem readSingleToast(JsonReader reader) throws Exception {
        RawToastItem item = new RawToastItem();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (reader.peek() == JsonToken.NULL) {
                reader.nextNull();
                continue;
            }
            switch (name) {
                case "packageName": item.packageName = reader.nextString(); break;
                case "appName": item.appName = reader.nextString(); break;
                case "text": item.text = reader.nextString(); break;
                case "timestamp": item.timestamp = reader.nextLong(); break;
                case "userId": item.userId = reader.nextInt(); break;
                default: reader.skipValue(); break;
            }
        }
        reader.endObject();
        return item;
    }

    private static String makeNotifDedupeKey(String packageName, int userId, long timestamp, String title, String text) {
        return (packageName != null ? packageName : "")
                + "\0" + userId
                + "\0" + timestamp
                + "\0" + (title != null ? title : "")
                + "\0" + (text != null ? text : "");
    }

    private static String makeToastDedupeKey(String packageName, int userId, long timestamp, String text) {
        return (packageName != null ? packageName : "")
                + "\0" + userId
                + "\0" + timestamp
                + "\0" + (text != null ? text : "");
    }

    /**
     * Returns the initial target filename for a cloud/folder backup export.
     * In single-file mode, exports first stage into a temporary filename so an
     * existing {@code notivault_backup.vault} is never corrupted on failure.
     */
    public static String buildCloudBackupFilename(boolean singleFileMode, String timestamp) {
        String cleanTs = timestamp != null ? timestamp.trim() : "";
        if (singleFileMode) {
            return STAGING_CLOUD_BACKUP_PREFIX + cleanTs + ".vault";
        }
        return "notivault_backup_" + cleanTs + ".vault";
    }

    public static androidx.documentfile.provider.DocumentFile createCloudBackupTargetFile(
            androidx.documentfile.provider.DocumentFile folder,
            boolean singleFileMode) {
        if (folder == null) return null;
        String timestamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                .format(new java.util.Date());
        String filename = buildCloudBackupFilename(singleFileMode, timestamp);
        return folder.createFile("application/octet-stream", filename);
    }

    /**
     * Promotes a completed temporary staging file to {@link #SINGLE_CLOUD_BACKUP_FILENAME}
     * after removing any older copy, preserving the staging file if replacement fails.
     */
    public static void finalizeSingleCloudBackupFile(
            Context context,
            Uri folderUri,
            Uri writtenFileUri,
            boolean singleFileMode) {
        if (!singleFileMode || context == null || folderUri == null || writtenFileUri == null) {
            return;
        }
        try {
            androidx.documentfile.provider.DocumentFile folder =
                    androidx.documentfile.provider.DocumentFile.fromTreeUri(context, folderUri);
            if (folder == null || !folder.exists() || !folder.canWrite()) {
                return;
            }

            androidx.documentfile.provider.DocumentFile writtenDoc = null;
            List<androidx.documentfile.provider.DocumentFile> existingTargets = new ArrayList<>();
            for (androidx.documentfile.provider.DocumentFile child : folder.listFiles()) {
                if (child == null || !child.isFile()) continue;
                if (writtenFileUri.equals(child.getUri())) {
                    writtenDoc = child;
                } else if (SINGLE_CLOUD_BACKUP_FILENAME.equals(child.getName())) {
                    existingTargets.add(child);
                }
            }

            for (androidx.documentfile.provider.DocumentFile oldTarget : existingTargets) {
                try {
                    oldTarget.delete();
                } catch (Exception ignored) {}
            }

            if (writtenDoc != null && SINGLE_CLOUD_BACKUP_FILENAME.equals(writtenDoc.getName())) {
                return;
            }

            boolean renamed = writtenDoc != null && writtenDoc.renameTo(SINGLE_CLOUD_BACKUP_FILENAME);
            if (!renamed) {
                androidx.documentfile.provider.DocumentFile copiedTarget =
                        folder.createFile("application/octet-stream", SINGLE_CLOUD_BACKUP_FILENAME);
                if (copiedTarget != null) {
                    boolean copyOk = false;
                    try (InputStream in = context.getContentResolver().openInputStream(writtenFileUri);
                         OutputStream out = context.getContentResolver().openOutputStream(copiedTarget.getUri())) {
                        if (in != null && out != null) {
                            byte[] buf = new byte[8192];
                            int len;
                            while ((len = in.read(buf)) > 0) {
                                out.write(buf, 0, len);
                            }
                            out.flush();
                            copyOk = true;
                        }
                    } catch (Exception ignored) {
                        copyOk = false;
                    }
                    if (copyOk) {
                        try {
                            if (writtenDoc != null) {
                                writtenDoc.delete();
                            } else {
                                context.getContentResolver().delete(writtenFileUri, null, null);
                            }
                        } catch (Exception ignored) {}
                    } else {
                        try { copiedTarget.delete(); } catch (Exception ignored) {}
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
