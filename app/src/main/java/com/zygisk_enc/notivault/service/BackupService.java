package com.zygisk_enc.notivault.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.util.BackupUtil;
import java.util.concurrent.atomic.AtomicBoolean;

public class BackupService extends Service {

    public static final String ACTION_EXPORT = "com.zygisk_enc.notivault.action.EXPORT_BACKUP";
    public static final String ACTION_IMPORT = "com.zygisk_enc.notivault.action.IMPORT_BACKUP";

    private static final String CHANNEL_ID = "backup_tasks_channel";
    private static final int NOTIFICATION_ID = 2002;
    private static final AtomicBoolean isTaskRunning = new AtomicBoolean(false);
    private final Object notificationLock = new Object();
    private NotificationManager notificationManager;
    private NotificationCompat.Builder notificationBuilder;

    @Override
    public void onCreate() {
        super.onCreate();
        notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            if (!isTaskRunning.get()) stopSelf();
            return START_NOT_STICKY;
        }

        String action = intent.getAction();
        String uriStr = intent.getStringExtra("uri");
        String password = intent.getStringExtra("password");

        if (uriStr == null) {
            if (!isTaskRunning.get()) stopSelf();
            return START_NOT_STICKY;
        }
        if (password == null) {
            password = "";
        }

        if (!isTaskRunning.compareAndSet(false, true)) {
            return START_NOT_STICKY;
        }

        Uri uri = Uri.parse(uriStr);

        if (ACTION_IMPORT.equals(action)) {
            handleImport(uri, password);
        } else {
            boolean includeMedia = intent.getBooleanExtra("includeMedia", false);
            boolean isCloudBackup = intent.getBooleanExtra("isCloudBackup", false);
            String cloudFolderUriStr = intent.getStringExtra("cloudFolderUri");
            Uri cloudFolderUri = (cloudFolderUriStr != null && !cloudFolderUriStr.isEmpty())
                    ? Uri.parse(cloudFolderUriStr) : null;
            boolean singleFileMode = intent.getBooleanExtra("singleFileMode", false);
            handleExport(uri, password, includeMedia, isCloudBackup, cloudFolderUri, singleFileMode);
        }

        return START_NOT_STICKY;
    }

    private void handleExport(
            Uri uri,
            String password,
            boolean includeMedia,
            boolean isCloudBackup,
            @Nullable Uri cloudFolderUri,
            boolean singleFileMode) {
        String title = isCloudBackup ? getString(R.string.notification_cloud_backup_running) : "Exporting Backup";
        String initialText = "Preparing data...";

        Notification initialNotification;
        synchronized (notificationLock) {
            notificationBuilder = new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setContentTitle(title)
                    .setContentText(initialText)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setProgress(100, 0, false)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE);
            initialNotification = notificationBuilder.build();
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, initialNotification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, initialNotification);
        }

        final long[] lastExportNotificationUpdate = {0};
        BackupUtil.exportBackup(this, uri, password, includeMedia, new BackupUtil.BackupProgressListener() {
            @Override
            public void onProgress(int progress) {
                Notification progressNotification = null;
                synchronized (notificationLock) {
                    long now = System.currentTimeMillis();
                    if (notificationBuilder != null && (now - lastExportNotificationUpdate[0] >= 300 || progress == 0 || progress == 100)) {
                        lastExportNotificationUpdate[0] = now;
                        notificationBuilder.setContentText((isCloudBackup ? getString(R.string.notification_cloud_backup_running) : "Exporting") + "... " + progress + "%")
                                .setProgress(100, progress, false);
                        progressNotification = notificationBuilder.build();
                    }
                }
                if (progressNotification != null && notificationManager != null) {
                    notificationManager.notify(NOTIFICATION_ID, progressNotification);
                }
            }

            @Override
            public void onSuccess() {
                if (isCloudBackup && singleFileMode && cloudFolderUri != null) {
                    BackupUtil.finalizeSingleCloudBackupFile(BackupService.this, cloudFolderUri, uri, true);
                }
                if (isCloudBackup) {
                    androidx.preference.PreferenceManager.getDefaultSharedPreferences(BackupService.this)
                            .edit().putLong("cloud_backup_last_run", System.currentTimeMillis()).apply();
                }

                String successTitle = isCloudBackup ? getString(R.string.notification_cloud_backup_success) : "Backup Export Successful";
                String successText = isCloudBackup ? getString(R.string.notification_cloud_backup_success_desc) : "Your encrypted backup was saved successfully.";

                Notification successNotification = new NotificationCompat.Builder(BackupService.this, CHANNEL_ID)
                        .setContentTitle(successTitle)
                        .setContentText(successText)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setProgress(0, 0, false)
                        .setOngoing(false)
                        .build();

                if (notificationManager != null) {
                    notificationManager.notify(NOTIFICATION_ID, successNotification);
                }
                isTaskRunning.set(false);
                stopForeground(STOP_FOREGROUND_DETACH);
                stopSelf();
            }

            @Override
            public void onFailure(Exception e) {
                try {
                    getContentResolver().delete(uri, null, null);
                } catch (Exception ex) {
                    ex.printStackTrace();
                }

                String failureTitle = isCloudBackup ? getString(R.string.notification_cloud_backup_failed) : "Backup Export Failed";

                Notification failureNotification = new NotificationCompat.Builder(BackupService.this, CHANNEL_ID)
                        .setContentTitle(failureTitle)
                        .setContentText("Error: " + e.getMessage())
                        .setSmallIcon(R.drawable.ic_notification)
                        .setProgress(0, 0, false)
                        .setOngoing(false)
                        .build();

                if (notificationManager != null) {
                    notificationManager.notify(NOTIFICATION_ID, failureNotification);
                }
                isTaskRunning.set(false);
                stopForeground(STOP_FOREGROUND_DETACH);
                stopSelf();
            }
        });
    }

    private void handleImport(Uri uri, String password) {
        Notification initialNotification;
        synchronized (notificationLock) {
            notificationBuilder = new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setContentTitle(getString(R.string.importing_backup_title))
                    .setContentText(getString(R.string.importing_backup_message))
                    .setSmallIcon(R.drawable.ic_notification)
                    .setProgress(100, 0, false)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE);
            initialNotification = notificationBuilder.build();
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, initialNotification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, initialNotification);
        }

        com.zygisk_enc.notivault.viewmodel.NotificationViewModel.setGlobalOperationProgress(
                com.zygisk_enc.notivault.viewmodel.NotificationViewModel.OperationProgress.TYPE_IMPORTING, 0);

        final long[] lastImportNotificationUpdate = {0};
        BackupUtil.importBackup(this, uri, password, new BackupUtil.BackupProgressListener() {
            @Override
            public void onProgress(int progress) {
                Notification progressNotification = null;
                synchronized (notificationLock) {
                    long now = System.currentTimeMillis();
                    if (notificationBuilder != null && (now - lastImportNotificationUpdate[0] >= 300 || progress == 0 || progress == 100)) {
                        lastImportNotificationUpdate[0] = now;
                        notificationBuilder.setContentText(getString(R.string.importing_backup_title) + "... " + progress + "%")
                                .setProgress(100, progress, false);
                        progressNotification = notificationBuilder.build();
                    }
                }
                if (progressNotification != null && notificationManager != null) {
                    notificationManager.notify(NOTIFICATION_ID, progressNotification);
                }
                com.zygisk_enc.notivault.viewmodel.NotificationViewModel.setGlobalOperationProgress(
                        com.zygisk_enc.notivault.viewmodel.NotificationViewModel.OperationProgress.TYPE_IMPORTING, progress);
            }

            @Override
            public void onSuccess() {
                com.zygisk_enc.notivault.viewmodel.NotificationViewModel.setGlobalOperationProgress(
                        com.zygisk_enc.notivault.viewmodel.NotificationViewModel.OperationProgress.TYPE_IMPORTING, 100);

                com.zygisk_enc.notivault.util.BundleManager.triggerPostImportBundling(BackupService.this, () -> {
                    // Clear image and text decryption caches unconditionally (even when bundling is disabled)
                    com.zygisk_enc.notivault.adapter.NotificationAdapter.clearImageCache();
                    com.zygisk_enc.notivault.viewmodel.NotificationViewModel.clearDecryptedCache();

                    // Clear operation progress cleanly before notifying foreground UI
                    com.zygisk_enc.notivault.viewmodel.NotificationViewModel.setGlobalOperationProgress(
                            com.zygisk_enc.notivault.viewmodel.NotificationViewModel.OperationProgress.TYPE_NONE, -1);

                    // Refresh all home-screen widgets
                    try {
                        com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(BackupService.this);
                    } catch (Exception ignored) {}

                    // Mark pending post-import completion in SharedPreferences and notify foreground UI
                    androidx.preference.PreferenceManager.getDefaultSharedPreferences(BackupService.this)
                            .edit().putBoolean("pending_post_import_verify", true).apply();
                    com.zygisk_enc.notivault.viewmodel.NotificationViewModel.triggerPostImportVerification();

                    Intent launchIntent = new Intent(BackupService.this, com.zygisk_enc.notivault.MainActivity.class);
                    launchIntent.setAction(Intent.ACTION_MAIN);
                    launchIntent.addCategory(Intent.CATEGORY_LAUNCHER);
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    launchIntent.putExtra("trigger_verify_integrity", true);

                    android.app.PendingIntent pendingIntent = android.app.PendingIntent.getActivity(
                            BackupService.this,
                            2003,
                            launchIntent,
                            android.app.PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? android.app.PendingIntent.FLAG_IMMUTABLE : 0)
                    );

                    Notification successNotification = new NotificationCompat.Builder(BackupService.this, CHANNEL_ID)
                            .setContentTitle(getString(R.string.importing_backup_title))
                            .setContentText(getString(R.string.backup_import_success))
                            .setSmallIcon(R.drawable.ic_notification)
                            .setContentIntent(pendingIntent)
                            .setAutoCancel(true)
                            .setProgress(0, 0, false)
                            .setOngoing(false)
                            .build();

                    if (notificationManager != null) {
                        notificationManager.notify(NOTIFICATION_ID, successNotification);
                    }
                    isTaskRunning.set(false);
                    stopForeground(STOP_FOREGROUND_DETACH);
                    stopSelf();
                });
            }

            @Override
            public void onFailure(Exception e) {
                com.zygisk_enc.notivault.viewmodel.NotificationViewModel.setGlobalOperationProgress(
                        com.zygisk_enc.notivault.viewmodel.NotificationViewModel.OperationProgress.TYPE_NONE, -1);

                Notification failureNotification = new NotificationCompat.Builder(BackupService.this, CHANNEL_ID)
                        .setContentTitle(getString(R.string.importing_backup_title))
                        .setContentText(getString(R.string.backup_import_failed, e.getMessage()))
                        .setSmallIcon(R.drawable.ic_notification)
                        .setProgress(0, 0, false)
                        .setOngoing(false)
                        .build();

                if (notificationManager != null) {
                    notificationManager.notify(NOTIFICATION_ID, failureNotification);
                }
                isTaskRunning.set(false);
                stopForeground(STOP_FOREGROUND_DETACH);
                stopSelf();
            }
        });
    }

    @Override
    public void onDestroy() {
        isTaskRunning.set(false);
        super.onDestroy();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Backup & Restore Tasks",
                    NotificationManager.IMPORTANCE_DEFAULT
            );
            channel.setDescription("Progress notifications for database backups and restores");
            channel.setShowBadge(false);
            channel.setSound(null, null);
            channel.enableVibration(false);
            notificationManager.createNotificationChannel(channel);
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
