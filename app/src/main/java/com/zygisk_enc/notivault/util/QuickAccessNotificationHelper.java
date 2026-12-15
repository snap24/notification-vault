package com.zygisk_enc.notivault.util;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import com.zygisk_enc.notivault.MainActivity;
import com.zygisk_enc.notivault.R;

/**
 * Manages the optional silent persistent status-bar shortcut notification (#19),
 * giving quick access to open NotiVault or pause/resume capture from the notification shade.
 */
public final class QuickAccessNotificationHelper {

    public static final String CHANNEL_ID = "notivault_quick_access_channel";
    public static final int NOTIFICATION_ID = 3001;

    private static final int REQUEST_CODE_OPEN = 4101;
    private static final int REQUEST_CODE_TOGGLE = 4102;

    private QuickAccessNotificationHelper() {}

    public static boolean hasPostNotificationPermission(@NonNull Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true;
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static void sync(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        if (appCtx == null) appCtx = context;

        NotificationManager nm = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (!PreferenceUtil.isQuickAccessNotificationEnabled(appCtx)
                || !hasPostNotificationPermission(appCtx)) {
            nm.cancel(NOTIFICATION_ID);
            return;
        }

        ensureChannel(appCtx, nm);

        Intent openIntent = new Intent(appCtx, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                appCtx,
                REQUEST_CODE_OPEN,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent toggleIntent = new Intent(appCtx, AuthActionActivity.class);
        toggleIntent.putExtra(AuthActionActivity.EXTRA_ACTION, AuthActionActivity.ACTION_TOGGLE_CAPTURE);
        toggleIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent togglePending = PendingIntent.getActivity(
                appCtx,
                REQUEST_CODE_TOGGLE,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        boolean captureEnabled = PreferenceUtil.isCaptureEnabled(appCtx);
        String statusText = appCtx.getString(
                captureEnabled ? R.string.status_recording_active : R.string.status_recording_paused);
        String contentText = statusText + " · " + appCtx.getString(R.string.quick_access_tap_to_open);
        String toggleLabel = appCtx.getString(
                captureEnabled ? R.string.quick_access_action_pause : R.string.quick_access_action_resume);
        int toggleIcon = captureEnabled ? R.drawable.ic_pause : R.drawable.ic_play_arrow;

        NotificationCompat.Builder builder = new NotificationCompat.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(appCtx.getString(R.string.app_name))
                .setContentText(contentText)
                .setContentIntent(openPending)
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(toggleIcon, toggleLabel, togglePending);

        nm.notify(NOTIFICATION_ID, builder.build());
    }

    public static void cancel(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        if (appCtx == null) appCtx = context;
        NotificationManager nm = (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.cancel(NOTIFICATION_ID);
        }
    }

    private static void ensureChannel(@NonNull Context context, @NonNull NotificationManager nm) {
        NotificationChannel existing = nm.getNotificationChannel(CHANNEL_ID);
        if (existing == null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.quick_access_channel_name),
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription(context.getString(R.string.quick_access_channel_desc));
            channel.setSound(null, null);
            channel.enableVibration(false);
            channel.setShowBadge(false);
            channel.enableLights(false);
            nm.createNotificationChannel(channel);
        }
    }
}
