package com.zygisk_enc.notivault.widget;

import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Base64;
import com.zygisk_enc.notivault.R;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Calendar;

public class WidgetHelper {

    private static final String PREF_WIDGET_AUTH = "notivault_widget_auth_prefs";
    private static final String KEY_WIDGET_TOKEN = "widget_broadcast_token";
    private static final String EXTRA_WIDGET_TOKEN = "extra_widget_token";
    private static volatile String cachedWidgetToken = null;

    // Bursts of notifications should refresh the widgets once, not once per notification.
    private static final long CAPTURE_UPDATE_DEBOUNCE_MS = 1000L;

    private static volatile Handler debounceHandler;
    private static volatile WeakReference<Context> debounceContextRef;
    private static boolean updatePending; // guarded by WidgetHelper.class

    private static final Runnable DEBOUNCED_UPDATE = new Runnable() {
        @Override
        public void run() {
            synchronized (WidgetHelper.class) {
                updatePending = false;
            }
            WeakReference<Context> ref = debounceContextRef;
            Context context = ref != null ? ref.get() : null;
            if (context != null) {
                updateAllWidgets(context);
            }
        }
    };

    /**
     * Coalesces rapid widget refreshes (e.g. a notification burst) into a single update.
     * Safe to call from background threads.
     */
    public static void requestWidgetUpdate(Context context) {
        if (context == null) return;
        Context appContext = context.getApplicationContext();
        debounceContextRef = new WeakReference<>(appContext != null ? appContext : context);

        Handler handler = debounceHandler;
        if (handler == null) {
            synchronized (WidgetHelper.class) {
                handler = debounceHandler;
                if (handler == null) {
                    HandlerThread thread = new HandlerThread("NotiVault-WidgetUpdater");
                    thread.start();
                    handler = new Handler(thread.getLooper());
                    debounceHandler = handler;
                }
            }
        }

        synchronized (WidgetHelper.class) {
            if (updatePending) return; // An update is already scheduled within the debounce window.
            updatePending = true;
        }
        handler.postDelayed(DEBOUNCED_UPDATE, CAPTURE_UPDATE_DEBOUNCE_MS);
    }

    public static long getStartOfTodayMillis() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static void updateAllWidgets(Context context) {
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);

            // 1. Update Quick Capture Widgets
            ComponentName captureWidget = new ComponentName(context, CaptureWidgetProvider.class);
            int[] captureIds = manager.getAppWidgetIds(captureWidget);
            if (captureIds != null && captureIds.length > 0) {
                Intent intent = new Intent(context, CaptureWidgetProvider.class);
                intent.setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE);
                intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, captureIds);
                context.sendBroadcast(intent);
            }

            // 2. Update Notification Feed Widgets
            ComponentName feedWidget = new ComponentName(context, NotificationFeedWidgetProvider.class);
            int[] feedIds = manager.getAppWidgetIds(feedWidget);
            if (feedIds != null && feedIds.length > 0) {
                manager.notifyAppWidgetViewDataChanged(feedIds, R.id.lv_widget_notifications);
                Intent intent = new Intent(context, NotificationFeedWidgetProvider.class);
                intent.setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE);
                intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, feedIds);
                context.sendBroadcast(intent);
            }

            // 3. Update Vault Dashboard Widgets
            ComponentName dashboardWidget = new ComponentName(context, VaultDashboardWidgetProvider.class);
            int[] dashboardIds = manager.getAppWidgetIds(dashboardWidget);
            if (dashboardIds != null && dashboardIds.length > 0) {
                Intent intent = new Intent(context, VaultDashboardWidgetProvider.class);
                intent.setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE);
                intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, dashboardIds);
                context.sendBroadcast(intent);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static synchronized String getOrCreateWidgetToken(Context context) {
        if (cachedWidgetToken != null) {
            return cachedWidgetToken;
        }
        Context appCtx = context.getApplicationContext();
        Context target = appCtx != null ? appCtx : context;
        SharedPreferences prefs = target.getSharedPreferences(PREF_WIDGET_AUTH, Context.MODE_PRIVATE);
        String token = prefs.getString(KEY_WIDGET_TOKEN, null);
        if (token == null || token.isEmpty()) {
            byte[] randomBytes = new byte[32];
            new SecureRandom().nextBytes(randomBytes);
            token = Base64.encodeToString(randomBytes, Base64.NO_WRAP);
            prefs.edit().putString(KEY_WIDGET_TOKEN, token).apply();
        }
        cachedWidgetToken = token;
        return token;
    }

    /**
     * Attaches an app-private verification token to internal widget PendingIntent broadcasts
     * so external apps cannot spoof exported widget action receivers.
     */
    public static void attachWidgetToken(Context context, Intent intent) {
        if (context == null || intent == null) return;
        intent.putExtra(EXTRA_WIDGET_TOKEN, getOrCreateWidgetToken(context));
    }

    public static boolean hasValidWidgetToken(Context context, Intent intent) {
        if (context == null || intent == null) return false;
        String provided = intent.getStringExtra(EXTRA_WIDGET_TOKEN);
        if (provided == null || provided.isEmpty()) return false;
        String expected = getOrCreateWidgetToken(context);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8));
    }
}
