package com.zygisk_enc.notivault.service;

import android.app.Notification;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.NotificationEntity;
import com.zygisk_enc.notivault.database.AppRuleEntity;
import com.zygisk_enc.notivault.util.AppLockManager;
import com.zygisk_enc.notivault.util.AppRuleDecision;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.util.EncryptionHelper;
import com.zygisk_enc.notivault.util.MetadataHelper;
import java.io.ByteArrayOutputStream;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Parcelable;
import android.util.Log;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.List;
import java.util.ArrayList;

public class NotiVaultService extends NotificationListenerService {

    private static final String[] EXCLUDED_PACKAGES = {
            "com.zygisk_enc.notivault",
            "android"
    };

    private static final int JPEG_QUALITY = 90;
    private static final long AUTO_DELETE_INTERVAL_MS = 24 * 60 * 60 * 1000L;

    // Auto-delete is a DB-heavy sweep; keep it off the capture queue at low priority.
    private static final ExecutorService MAINTENANCE_EXECUTOR =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "NotiVault-Maintenance");
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            });

    private ExecutorService executor;
    private volatile boolean autoDeleteRunning = false;

    @Override
    public void onCreate() {
        super.onCreate();
        executor = Executors.newSingleThreadExecutor();
        com.zygisk_enc.notivault.util.QuickAccessNotificationHelper.sync(this);
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        com.zygisk_enc.notivault.util.QuickAccessNotificationHelper.sync(this);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        if (!PreferenceUtil.isCaptureEnabled(this)) return;

        String packageName = sbn.getPackageName();
        if (isExcluded(packageName)) return;

        Notification notification = sbn.getNotification();
        if (notification == null) return;

        // Ignore synthetic Android OS group summary containers (e.g. "WhatsApp", "2 new messages")
        if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
            return;
        }

        Bundle extras = notification.extras;
        if (extras == null) return;

        CharSequence titleCS = extras.getCharSequence(Notification.EXTRA_TITLE);
        if (titleCS == null) {
            titleCS = extras.getCharSequence(Notification.EXTRA_TITLE_BIG);
        }
        CharSequence textCS = extras.getCharSequence(Notification.EXTRA_TEXT);
        CharSequence bigTextCS = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        CharSequence subTextCS = extras.getCharSequence(Notification.EXTRA_SUB_TEXT);
        CharSequence infoTextCS = extras.getCharSequence(Notification.EXTRA_INFO_TEXT);
        CharSequence summaryTextCS = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT);

        String title = titleCS != null ? titleCS.toString().trim() : "";
        String text = textCS != null ? textCS.toString().trim() : "";
        String bigText = bigTextCS != null ? bigTextCS.toString().trim() : null;

        // Fallback for primary text from secondary text fields if text is empty
        if (text.isEmpty()) {
            if (subTextCS != null && !subTextCS.toString().trim().isEmpty()) {
                text = subTextCS.toString().trim();
            } else if (infoTextCS != null && !infoTextCS.toString().trim().isEmpty()) {
                text = infoTextCS.toString().trim();
            } else if (summaryTextCS != null && !summaryTextCS.toString().trim().isEmpty()) {
                text = summaryTextCS.toString().trim();
            }
        }

        long messageTime = sbn.getPostTime();

        // Extract latest message for messaging apps (Discord, Telegram, WhatsApp, Messenger, etc.)
        Parcelable[] messages = (Parcelable[]) extras.get("android.messages");
        if (messages != null && messages.length > 0) {
            Parcelable lastMsgParcel = messages[messages.length - 1];
            if (lastMsgParcel instanceof Bundle) {
                Bundle msgBundle = (Bundle) lastMsgParcel;
                CharSequence sender = msgBundle.getCharSequence("sender");
                CharSequence textVal = msgBundle.getCharSequence("text");
                if (textVal == null || textVal.toString().trim().isEmpty()) {
                    String mimeType = msgBundle.getString("type");
                    if (mimeType != null && mimeType.startsWith("image/")) {
                        textVal = "📷 Photo";
                    }
                }
                
                if (textVal != null && !textVal.toString().trim().isEmpty()) {
                    text = textVal.toString().trim();
                    if (sender != null && !sender.toString().trim().isEmpty()) {
                        bigText = sender.toString().trim() + ": " + text;
                    } else {
                        bigText = text;
                    }
                }

                long msgTime = msgBundle.getLong("time");
                if (msgTime > 0) {
                    messageTime = msgTime;
                }
            }
        }

        // Fallback to text lines (e.g. Gmail, group summaries, batched Discord/Facebook alerts)
        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null && lines.length > 0 && (messages == null || messages.length == 0)) {
            CharSequence lastLine = lines[lines.length - 1];
            if (lastLine != null && !lastLine.toString().trim().isEmpty()) {
                text = lastLine.toString().trim();
                if (bigText == null || bigText.isEmpty()) {
                    bigText = text;
                }
            }
        }

        // Extract picture attachments (if any)
        List<Uri> imageUris = new ArrayList<>();
        Bitmap mainPicture = null;
        Icon mainPictureIcon = null;

        // For MessagingStyle (e.g. WhatsApp, Telegram, Signal, Discord):
        if (messages != null && messages.length > 0) {
            long latestMsgTime = messageTime;
            for (Parcelable p : messages) {
                if (p instanceof Bundle) {
                    long t = ((Bundle) p).getLong("time");
                    if (t > latestMsgTime) {
                        latestMsgTime = t;
                    }
                }
            }

            for (Parcelable p : messages) {
                if (p instanceof Bundle) {
                    Bundle msgBundle = (Bundle) p;
                    long msgTime = msgBundle.getLong("time");
                    // Only extract photos belonging to the current burst (within 10s of latest message)
                    if (latestMsgTime > 0 && msgTime > 0 && (latestMsgTime - msgTime) > 10 * 1000L) {
                        continue; // Skip old unread backlog photos
                    }
                    String mimeType = msgBundle.getString("type");
                    if (mimeType != null && (mimeType.startsWith("image/") || mimeType.startsWith("sticker/"))) {
                        Uri uri = msgBundle.getParcelable("uri");
                        if (uri != null && !imageUris.contains(uri)) {
                            imageUris.add(uri);
                        }
                    }
                }
            }
        }
        
        // Also extract EXTRA_PICTURE / android.pictureIcon as fallback when MessagingStyle
        // content:// URIs fail to open (e.g. across Work/Personal profile boundaries).
        if (extras.containsKey(Notification.EXTRA_PICTURE)) {
            Object picture = extras.get(Notification.EXTRA_PICTURE);
            if (picture instanceof Bitmap) {
                mainPicture = (Bitmap) picture;
            } else if (picture instanceof Icon) {
                // Icon -> Bitmap decode is deferred to the worker thread.
                mainPictureIcon = (Icon) picture;
            }
        }
        if (mainPicture == null && mainPictureIcon == null && extras.containsKey("android.pictureIcon")) {
            Object pictureIconObj = extras.get("android.pictureIcon");
            if (pictureIconObj instanceof Icon) {
                mainPictureIcon = (Icon) pictureIconObj;
            }
        }

        // Skip truly empty notifications (no text, no bigText, no subText, and no image)
        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(text) && TextUtils.isEmpty(bigText)
                && mainPicture == null && mainPictureIcon == null && imageUris.isEmpty()) {
            return;
        }

        int userId = sbn.getUser() != null ? sbn.getUser().hashCode() : 0;
        long timestamp = messageTime;

        // App label resolution (PackageManager/LauncherApps binders) happens on the worker thread.
        NotificationEntity entity = new NotificationEntity(
                packageName, null, title != null ? title : "", text != null ? text : "", bigText, timestamp);
        entity.userId = userId;

        final String finalTitle = title;
        final String finalText = text;
        final String finalBigText = bigText;
        final String finalPackageName = packageName;
        final int finalUserId = userId;

        final List<Uri> finalImageUris = imageUris;
        final Bitmap finalMainPicture = mainPicture;
        final Icon finalMainPictureIcon = mainPictureIcon;

        ExecutorService exec = this.executor;
        if (exec == null || exec.isShutdown()) {
            return;
        }
        try {
            exec.execute(() -> {
            // Extended metadata JSON is relatively costly, keep it off the listener's main thread.
            if (PreferenceUtil.isExtendedMetadataEnabled(this)) {
                entity.metadata = MetadataHelper.extractJson(sbn, notification, this);
            }
            AppDatabase db = AppDatabase.getInstance(this);
            
            // Check App Rules before inserting (using original plain-text values + metadata)
            AppRuleEntity rule = db.appRuleDao().getRuleSync(entity.packageName);
            if (rule != null) {
                String content = (finalTitle + " " + finalText + " " + (finalBigText != null ? finalBigText : "")).trim();
                AppRuleDecision.RuleMetadata ruleMeta = null;
                if (!rule.blockAll && rule.isRuleEnabled
                        && AppRuleDecision.hasMetadataFilters(rule.blockKeywords, rule.allowKeywords)) {
                    ruleMeta = MetadataHelper.extractForRule(sbn, notification, finalUserId);
                }
                if (AppRuleDecision.shouldSkip(rule.blockAll, rule.isRuleEnabled,
                        rule.blockKeywords, rule.allowKeywords, content, ruleMeta)) {
                    return; // App switched off or content/metadata filtered by rule
                }
            }

            // Check for duplicate consecutive notifications against the last notification for this package + user profile
            NotificationEntity lastNotif = db.notificationDao().getLastNotificationForPackage(entity.packageName, entity.userId);
            boolean pkgMatches = lastNotif != null
                    && entity.packageName != null
                    && entity.packageName.equals(lastNotif.packageName)
                    && lastNotif.userId == entity.userId;
            
            final boolean captureMediaForApp =
                    PreferenceUtil.isMediaCaptureEnabledForApp(this, finalPackageName);

            // Background thread image extraction (skipped cleanly when media capture is disabled)
            List<byte[]> incomingPlainByteList = new ArrayList<>();
            List<byte[]> newImagesToSave = new ArrayList<>();
            if (captureMediaForApp) {
                if (finalImageUris != null && !finalImageUris.isEmpty()) {
                    for (Uri u : finalImageUris) {
                        Bitmap bmp = getBitmapFromUri(u);
                        byte[] encoded = encodeBitmapToJpeg(bmp);
                        if (bmp != null && !bmp.isRecycled()) {
                            bmp.recycle();
                        }
                        if (encoded != null) {
                            incomingPlainByteList.add(encoded);
                        }
                    }
                }
                if (incomingPlainByteList.isEmpty()) {
                    boolean decodedFromIcon = (finalMainPicture == null && finalMainPictureIcon != null);
                    Bitmap resolvedMainPicture = finalMainPicture != null
                            ? finalMainPicture : getBitmapFromIcon(finalMainPictureIcon);
                    byte[] encoded = encodeBitmapToJpeg(resolvedMainPicture);
                    if (decodedFromIcon && resolvedMainPicture != null && !resolvedMainPicture.isRecycled()) {
                        resolvedMainPicture.recycle();
                    }
                    if (encoded != null) {
                        incomingPlainByteList.add(encoded);
                    }
                }

                // Suppress images that are already saved in lastNotif's imagePath
                for (byte[] b : incomingPlainByteList) {
                    if (lastNotif != null && pkgMatches && lastNotif.imagePath != null && isDuplicateImage(b, lastNotif.imagePath)) {
                        continue; // Already saved in this album
                    }
                    newImagesToSave.add(b);
                }
            }

            boolean isDuplicate = false;
            boolean isPhotoSessionCoalesced = false;
            boolean isIncomingImage = !incomingPlainByteList.isEmpty();
            boolean lastIsImage = (lastNotif != null && pkgMatches && lastNotif.imagePath != null && !lastNotif.imagePath.isEmpty());
            boolean isMediaEvent = isIncomingImage || isPhotoMessageText(finalText) || isPhotoMessageText(finalBigText);

            if (lastNotif != null && pkgMatches) {
                // Decrypt last recorded values to compare plain texts
                String lastTitle = EncryptionHelper.decrypt(lastNotif.title);
                String lastText = EncryptionHelper.decrypt(lastNotif.text);
                
                boolean titleMatches = (finalTitle == null && lastTitle == null) || (finalTitle != null && finalTitle.equals(lastTitle));
                boolean textMatches = (finalText == null && lastText == null) || (finalText != null && finalText.equals(lastText));
                boolean photoTimeMatches = Math.abs(entity.timestamp - lastNotif.timestamp) <= 15 * 1000L;
                boolean lastIsPhotoPlaceholder = (lastNotif.imagePath == null || lastNotif.imagePath.isEmpty()) && isPhotoMessageText(lastText);

                // 1. IMAGE SESSION COALESCING: Group/upgrade if previous is an active image card or photo placeholder within 15s
                if (captureMediaForApp && (lastIsImage || lastIsPhotoPlaceholder) && titleMatches && photoTimeMatches && (isIncomingImage || isMediaEvent)) {
                    String updatedImagePath = lastNotif.imagePath;
                    for (byte[] newBytes : newImagesToSave) {
                        String savedPath = saveEncryptedBytesToFile(newBytes, entity.packageName);
                        if (savedPath != null) {
                            if (updatedImagePath == null || updatedImagePath.isEmpty()) {
                                updatedImagePath = savedPath;
                            } else if (!updatedImagePath.contains(savedPath)) {
                                updatedImagePath = updatedImagePath + "|" + savedPath;
                            }
                        }
                    }
                    int newCount = (updatedImagePath != null && !updatedImagePath.isEmpty())
                            ? updatedImagePath.split("\\|").length : 1;

                    // Format text to show the aggregate count: "📷 X photos" (or preserve user caption if present)
                    String displayText;
                    if (finalBigText != null && !isGenericPhotoText(finalBigText)) {
                        displayText = finalBigText;
                    } else if (finalText != null && !isGenericPhotoText(finalText)) {
                        displayText = finalText;
                    } else {
                        displayText = (newCount > 1 ? "📷 " + newCount + " photos" : "📷 Photo");
                    }

                    db.notificationDao().updatePhotoSession(
                            lastNotif.id, displayText, displayText, entity.timestamp, updatedImagePath, newCount);
                    isPhotoSessionCoalesced = true;

                // 2. TEXT DUPLICATE MERGING: Group consecutive identical text messages
                } else if (!isIncomingImage && !lastIsImage && !isMediaEvent && titleMatches && textMatches) {
                    if (Math.abs(entity.timestamp - lastNotif.timestamp) <= 1500L) {
                        // OS redraw / system update of the same notification within 1.5s -> ignore
                        return;
                    }
                    if (PreferenceUtil.isDuplicateStackingEnabledForApp(this, entity.packageName)) {
                        isDuplicate = true;
                        db.notificationDao().updateDuplicate(lastNotif.id, lastNotif.duplicateCount + 1, entity.timestamp);
                    }
                }
            }

            if (!isDuplicate && !isPhotoSessionCoalesced) {
                // Save bitmaps to files in background (which will encrypt them)
                if (!newImagesToSave.isEmpty()) {
                    StringBuilder imagePathsBuilder = new StringBuilder();
                    for (byte[] b : newImagesToSave) {
                        String savedPath = saveEncryptedBytesToFile(b, entity.packageName);
                        if (savedPath != null) {
                            if (imagePathsBuilder.length() > 0) imagePathsBuilder.append("|");
                            imagePathsBuilder.append(savedPath);
                        }
                    }
                    if (imagePathsBuilder.length() > 0) {
                        entity.imagePath = imagePathsBuilder.toString();
                        int photoCount = entity.imagePath.split("\\|").length;
                        if (photoCount > 1) {
                            entity.duplicateCount = photoCount;
                        }
                        if (isGenericPhotoText(finalText) && (finalBigText == null || isGenericPhotoText(finalBigText))) {
                            String caption = (photoCount > 1 ? "📷 " + photoCount + " photos" : "📷 Photo");
                            entity.text = caption;
                            entity.bigText = caption;
                        }
                    }
                }
                // Resolve the app label on the worker right before inserting; dedupe/coalesce
                // paths above can skip the PackageManager round-trip entirely.
                entity.appName = getAppName(finalPackageName, finalUserId);
                db.notificationDao().insert(entity);
            }
            
            // Throttled auto-deletion (runs at most once every 24 hours). Keep the sweep off
            // the capture queue so the next notification is not delayed behind it.
            long lastDelete = PreferenceUtil.getLastAutoDeleteTime(this);
            long now = System.currentTimeMillis();
            if (now - lastDelete >= AUTO_DELETE_INTERVAL_MS && !autoDeleteRunning) {
                autoDeleteRunning = true;
                MAINTENANCE_EXECUTOR.execute(() -> {
                    try {
                        com.zygisk_enc.notivault.util.AutoDeleteDialogHelper.executeAutoDelete(getApplicationContext(), db);
                    } catch (Exception e) {
                        Log.w("NotiVaultService", "Auto-delete failed", e);
                    } finally {
                        autoDeleteRunning = false;
                    }
                });
            }

            com.zygisk_enc.notivault.util.AppIconLoader.getInstance(getApplicationContext())
                    .ensurePersistedAsync(finalPackageName, finalUserId);
            com.zygisk_enc.notivault.widget.WidgetHelper.requestWidgetUpdate(NotiVaultService.this);
        });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {}
    }

    private void deleteEncryptedFile(String imagePath) {
        if (imagePath != null && !imagePath.isEmpty()) {
            String[] paths = imagePath.split("\\|");
            for (String p : paths) {
                if (p != null && !p.trim().isEmpty()) {
                    try {
                        java.io.File f = new java.io.File(p.trim());
                        if (f.exists()) f.delete();
                    } catch (Exception ignored) {}
                }
            }
        }
    }

    private String getAppName(String packageName, int userId) {
        return com.zygisk_enc.notivault.util.ProfileUtil.getAppLabel(this, packageName, userId, null);
    }

    private boolean isExcluded(String packageName) {
        if (getPackageName().equals(packageName)) return true;
        for (String pkg : EXCLUDED_PACKAGES) {
            if (pkg.equals(packageName)) return true;
        }
        return false;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (executor != null) executor.shutdown();
    }

    private Bitmap getBitmapFromIcon(Icon icon) {
        if (icon == null) return null;
        try {
            Drawable drawable = icon.loadDrawable(this);
            if (drawable != null) {
                int width = drawable.getIntrinsicWidth();
                int height = drawable.getIntrinsicHeight();
                if (width <= 0) width = 128;
                if (height <= 0) height = 128;
                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bitmap);
                drawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
                drawable.draw(canvas);
                return bitmap;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    private String saveEncryptedBytesToFile(byte[] plainBytes, String packageName) {
        if (plainBytes == null || plainBytes.length == 0) return null;
        try {
            String filename = "img_" + packageName + "_" + System.currentTimeMillis() + "_" + System.nanoTime() + ".jpg";
            java.io.File file = new java.io.File(getFilesDir(), filename);
            boolean success = EncryptionHelper.encryptFile(plainBytes, file);
            if (success) {
                return file.getAbsolutePath();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    private String saveBitmapToFile(Bitmap bitmap, String packageName) {
        if (bitmap == null) return null;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, baos);
            byte[] plainBytes = baos.toByteArray();
            return saveEncryptedBytesToFile(plainBytes, packageName);
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    private Bitmap getBitmapFromUri(Uri uri) {
        if (uri == null) return null;
        try {
            BitmapFactory.Options boundsOpts = new BitmapFactory.Options();
            boundsOpts.inJustDecodeBounds = true;
            try (java.io.InputStream boundsStream = getContentResolver().openInputStream(uri)) {
                if (boundsStream == null) return null;
                BitmapFactory.decodeStream(boundsStream, null, boundsOpts);
            }

            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
                try (java.io.InputStream fallbackStream = getContentResolver().openInputStream(uri)) {
                    return fallbackStream != null ? BitmapFactory.decodeStream(fallbackStream) : null;
                }
            }

            final int maxDimPx = 1600;
            int inSampleSize = 1;
            while ((boundsOpts.outWidth / inSampleSize) > maxDimPx
                    || (boundsOpts.outHeight / inSampleSize) > maxDimPx) {
                inSampleSize *= 2;
            }

            BitmapFactory.Options decodeOpts = new BitmapFactory.Options();
            decodeOpts.inSampleSize = inSampleSize;
            try (java.io.InputStream decodeStream = getContentResolver().openInputStream(uri)) {
                return decodeStream != null ? BitmapFactory.decodeStream(decodeStream, null, decodeOpts) : null;
            }
        } catch (Exception e) {
            // Ignore security or permission exceptions for content URIs
        }
        return null;
    }

    private byte[] encodeBitmapToJpeg(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) return null;
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            if (bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)) {
                return baos.toByteArray();
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return null;
    }

    private boolean isGenericPhotoText(String text) {
        if (text == null || text.trim().isEmpty()) return true;
        String t = text.trim().toLowerCase(java.util.Locale.ROOT);
        return t.equals("📷 photo") || t.equals("photo") || t.equals("📷 photos") 
                || t.equals("photos") || t.equals("📷 image") || t.equals("image")
                || t.equals("📷 sticker") || t.equals("sticker") || t.equals("📷 video")
                || t.equals("video") || t.matches(".*\\d+\\s*(new\\s*)?(photos?|images?|videos?).*")
                || t.matches("📷\\s*\\d+\\s*(photos?|images?|videos?).*")
                || t.matches(".*\\d+\\s*new\\s*messages?.*");
    }

    private boolean isPhotoMessageText(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(java.util.Locale.ROOT);
        return t.startsWith("📷") || t.contains("photo") || t.contains("photos") 
                || t.contains("image") || t.contains("images") || t.contains("sticker") 
                || t.contains("stickers") || t.contains("gif") || t.contains("media") 
                || t.contains("picture") || t.contains("video");
    }

    private static String computeSha256(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            char[] hex = "0123456789abcdef".toCharArray();
            char[] out = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                out[i * 2] = hex[v >>> 4];
                out[i * 2 + 1] = hex[v & 0x0F];
            }
            return new String(out);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Encrypted blob layout: 1 byte IV length + IV + ciphertext (+16-byte GCM tag).
     * Reading the header lets us compare plaintext sizes without decrypting or hashing.
     */
    private static long readEncryptedPlaintextLength(java.io.File file) {
        try (java.io.FileInputStream fis = new java.io.FileInputStream(file)) {
            int ivLength = fis.read();
            if (ivLength < 0) return -1L;
            return file.length() - 1L - ivLength - 16L;
        } catch (Exception e) {
            return -1L;
        }
    }

    private boolean isDuplicateImage(byte[] incomingBytes, String existingImagePaths) {
        if (incomingBytes == null || existingImagePaths == null || existingImagePaths.isEmpty()) return false;
        try {
            String incomingHash = computeSha256(incomingBytes);
            if (incomingHash == null) return false;

            String[] paths = existingImagePaths.split("\\|");
            for (String p : paths) {
                if (p == null || p.trim().isEmpty()) continue;
                java.io.File file = new java.io.File(p.trim());
                if (!file.exists()) continue;

                // Step 1: compare plaintext sizes from the encrypted header (no decrypt/CPU).
                if (readEncryptedPlaintextLength(file) != incomingBytes.length) {
                    continue;
                }

                byte[] decryptedBytes = EncryptionHelper.decryptFile(file);
                if (decryptedBytes == null || decryptedBytes.length != incomingBytes.length) {
                    continue;
                }

                // Step 2: Fast SHA-256 hash matching
                if (incomingHash.equals(computeSha256(decryptedBytes))) {
                    return true; // 100% Identical duplicate image!
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return false;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        AppLockManager.reset();
    }
}
