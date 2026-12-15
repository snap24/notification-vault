package com.zygisk_enc.notivault.util;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.widget.Toast;
import androidx.annotation.NonNull;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.adapter.NotificationAdapter;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.NotificationDao;
import com.zygisk_enc.notivault.viewmodel.NotificationViewModel;
import com.zygisk_enc.notivault.widget.WidgetHelper;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Shared helpers for resolving, formatting, wiping, and exporting encrypted notification media.
 */
public final class MediaStorageHelper {

    public static final String ORPHANED_PACKAGE_KEY = "__orphaned_media__";
    private static final String PUBLIC_PICTURES_SUBDIR = "Pictures/notivault image record";
    private static final String PUBLIC_FOLDER_NAME = "notivault image record";

    private MediaStorageHelper() {}

    public interface SaveCallback {
        void onComplete(int savedCount, int failedCount);
    }

    public static File resolveMediaFile(File filesDir, String pathOrName) {
        File direct = new File(pathOrName);
        if (direct.isAbsolute()) {
            return direct;
        }
        return new File(filesDir, pathOrName);
    }

    public static boolean isMediaFileName(String name) {
        return name != null && (name.startsWith("img_")
                || name.startsWith("notif_")
                || name.endsWith(".enc")
                || name.endsWith(".jpg"));
    }

    public static long measureMediaDiskBytes(@NonNull Context context) {
        long total = 0L;
        try {
            File filesDir = context.getApplicationContext().getFilesDir();
            if (filesDir != null && filesDir.exists()) {
                File[] files = filesDir.listFiles();
                if (files != null) {
                    for (File file : files) {
                        if (file != null && file.isFile() && isMediaFileName(file.getName())) {
                            total += file.length();
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return total;
    }

    public static Set<String> collectRemainingMediaPaths(NotificationDao dao, File filesDir) {
        Set<String> stillReferenced = new HashSet<>();
        List<String> rawList = dao.getAllDistinctImagePathsSync();
        if (rawList != null) {
            for (String raw : rawList) {
                if (raw == null || raw.trim().isEmpty()) continue;
                String[] tokens = raw.split("\\|");
                for (String token : tokens) {
                    if (token == null) continue;
                    String trimmed = token.trim();
                    if (trimmed.isEmpty()) continue;
                    stillReferenced.add(resolveMediaFile(filesDir, trimmed).getAbsolutePath());
                }
            }
        }
        return stillReferenced;
    }

    /**
     * Removes a set of media file paths from DB notification rows for the given app/user,
     * deletes unreferenced files on disk, vacuums DB WAL, and invalidates UI caches.
     *
     * @return array of [deletedFileCount, freedBytes]
     */
    public static long[] deleteSpecificMediaPaths(
            @NonNull Context context,
            @NonNull String packageName,
            int userId,
            boolean isOrphanedGroup,
            @NonNull Set<String> targetAbsPaths) {
        Context appCtx = context.getApplicationContext();
        AppDatabase db = AppDatabase.getInstance(appCtx);
        NotificationDao dao = db.notificationDao();
        File filesDir = appCtx.getFilesDir();

        if (!isOrphanedGroup) {
            db.runInTransaction(() -> {
                List<NotificationDao.NotificationMediaRow> rows =
                        dao.getMediaRowsForPackageAndUserSync(packageName, userId);
                if (rows == null) return;
                for (NotificationDao.NotificationMediaRow row : rows) {
                    if (row == null || row.imagePath == null || row.imagePath.trim().isEmpty()) {
                        continue;
                    }
                    String[] tokens = row.imagePath.split("\\|");
                    List<String> kept = new ArrayList<>();
                    boolean changed = false;
                    for (String token : tokens) {
                        if (token == null) continue;
                        String trimmed = token.trim();
                        if (trimmed.isEmpty()) continue;
                        String abs = resolveMediaFile(filesDir, trimmed).getAbsolutePath();
                        if (targetAbsPaths.contains(abs)) {
                            changed = true;
                        } else {
                            kept.add(trimmed);
                        }
                    }
                    if (changed) {
                        String nextPath = kept.isEmpty() ? null : String.join("|", kept);
                        dao.updateImagePathById(row.id, nextPath);
                    }
                }
            });
        }

        Set<String> stillReferenced = collectRemainingMediaPaths(dao, filesDir);
        long deletedCount = 0L;
        long freedBytes = 0L;
        for (String absPath : targetAbsPaths) {
            if (!stillReferenced.contains(absPath)) {
                File f = new File(absPath);
                if (f.exists() && f.isFile()) {
                    long len = f.length();
                    if (f.delete()) {
                        deletedCount++;
                        freedBytes += len;
                    }
                }
            }
        }

        finalizeMediaWipe(db, appCtx);
        return new long[]{deletedCount, freedBytes};
    }

    public static void finalizeMediaWipe(AppDatabase db, Context appCtx) {
        try {
            db.checkpointAndVacuum();
        } catch (Exception ignored) {}
        NotificationAdapter.clearImageCache();
        NotificationViewModel.clearDecryptedCache();
        try {
            WidgetHelper.updateAllWidgets(appCtx);
        } catch (Exception ignored) {}
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        } else if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        } else if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    public static void saveEncryptedImagesToGalleryAsync(
            @NonNull Context context,
            @NonNull List<String> encImagePaths,
            String appName,
            SaveCallback callback) {
        final Context appCtx = context.getApplicationContext();
        final String safeAppName = (appName != null && !appName.trim().isEmpty())
                ? appName.trim().replaceAll("[^A-Za-z0-9._-]+", "_")
                : "NotiVault";

        AppExecutor.execute(() -> {
            int saved = 0;
            int failed = 0;
            String lastError = null;
            for (int i = 0; i < encImagePaths.size(); i++) {
                String path = encImagePaths.get(i);
                try {
                    File file = new File(path);
                    byte[] decryptedBytes = EncryptionHelper.decryptFile(file);
                    if (decryptedBytes == null) {
                        failed++;
                        continue;
                    }
                    String filename = "img_" + safeAppName + "_" + System.currentTimeMillis() + "_" + i + ".jpg";
                    if (writePublicImage(appCtx, filename, decryptedBytes)) {
                        saved++;
                    } else {
                        failed++;
                    }
                } catch (Exception e) {
                    failed++;
                    lastError = e.getMessage();
                }
            }

            final int finalSaved = saved;
            final int finalFailed = failed;
            final String finalError = lastError;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (encImagePaths.size() == 1) {
                    if (finalSaved == 1) {
                        Toast.makeText(
                                appCtx,
                                appCtx.getString(R.string.toast_image_saved, PUBLIC_PICTURES_SUBDIR),
                                Toast.LENGTH_LONG).show();
                    } else if (finalError != null) {
                        Toast.makeText(
                                appCtx,
                                appCtx.getString(R.string.toast_error_saving_image, finalError),
                                Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(appCtx, R.string.toast_decrypt_image_failed, Toast.LENGTH_SHORT).show();
                    }
                } else {
                    if (finalSaved > 0) {
                        Toast.makeText(
                                appCtx,
                                appCtx.getString(R.string.toast_photos_saved_multi, finalSaved, PUBLIC_PICTURES_SUBDIR),
                                Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(appCtx, R.string.toast_save_image_failed, Toast.LENGTH_SHORT).show();
                    }
                }
                if (callback != null) {
                    callback.onComplete(finalSaved, finalFailed);
                }
            });
        });
    }

    private static boolean writePublicImage(Context appCtx, String filename, byte[] bytes) throws Exception {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, filename);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, PUBLIC_PICTURES_SUBDIR);
            values.put(MediaStore.Images.Media.IS_PENDING, 1);

            ContentResolver resolver = appCtx.getContentResolver();
            Uri collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            Uri imageUri = resolver.insert(collection, values);
            if (imageUri == null) {
                return false;
            }
            try (OutputStream os = resolver.openOutputStream(imageUri)) {
                if (os == null) return false;
                os.write(bytes);
            }
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            resolver.update(imageUri, values, null, null);
            return true;
        } else {
            File picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
            File targetDir = new File(picturesDir, PUBLIC_FOLDER_NAME);
            if (!targetDir.exists() && !targetDir.mkdirs()) {
                return false;
            }
            File targetFile = new File(targetDir, filename);
            try (FileOutputStream fos = new FileOutputStream(targetFile)) {
                fos.write(bytes);
            }
            MediaScannerConnection.scanFile(
                    appCtx,
                    new String[]{targetFile.getAbsolutePath()},
                    new String[]{"image/jpeg"},
                    null);
            return true;
        }
    }
}
