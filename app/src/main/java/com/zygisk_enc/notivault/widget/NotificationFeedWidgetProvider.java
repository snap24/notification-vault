package com.zygisk_enc.notivault.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.widget.RemoteViews;
import android.widget.Toast;
import com.zygisk_enc.notivault.MainActivity;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.util.ProfileUtil;

public class NotificationFeedWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_REFRESH_FEED = "com.zygisk_enc.notivault.widget.ACTION_REFRESH_FEED";
    public static final String ACTION_SWITCH_PROFILE_FEED = "com.zygisk_enc.notivault.widget.ACTION_SWITCH_PROFILE_FEED";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            updateWidget(context, appWidgetManager, id);
        }
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager appWidgetManager, int appWidgetId, Bundle newOptions) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions);
        updateWidget(context, appWidgetManager, appWidgetId);
    }

    public static void updateWidget(Context context, AppWidgetManager appWidgetManager, int id) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_notification_feed);

        // Profile Switch & Work Badge
        boolean hasWorkProfile = ProfileUtil.hasWorkProfile(context);
        int profileMode = hasWorkProfile ? PreferenceUtil.getActiveProfileMode(context) : -1;

        if (hasWorkProfile) {
            views.setViewVisibility(R.id.btn_feed_switch_profile, android.view.View.VISIBLE);
            views.setImageViewResource(R.id.btn_feed_switch_profile, R.drawable.ic_profile_switch);
            views.setContentDescription(R.id.btn_feed_switch_profile,
                    context.getString(R.string.nav_switch) + ": " + ProfileUtil.getProfileModeDisplayLabel(context, profileMode));

            Intent switchIntent = new Intent(context, NotificationFeedWidgetProvider.class);
            switchIntent.setAction(ACTION_SWITCH_PROFILE_FEED);
            WidgetHelper.attachWidgetToken(context, switchIntent);
            PendingIntent switchPending = PendingIntent.getBroadcast(
                    context, 20000 + id, switchIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            views.setOnClickPendingIntent(R.id.btn_feed_switch_profile, switchPending);

            boolean showBadge = profileMode != 0;
            views.setViewVisibility(R.id.tv_feed_work_badge, showBadge ? android.view.View.VISIBLE : android.view.View.GONE);
            if (showBadge) {
                views.setTextViewText(R.id.tv_feed_work_badge, ProfileUtil.getProfileModeCompactTag(context, profileMode));
            }
        } else {
            views.setViewVisibility(R.id.btn_feed_switch_profile, android.view.View.GONE);
            views.setViewVisibility(R.id.tv_feed_work_badge, android.view.View.GONE);
        }

        // Bind RemoteViewsService adapter
        Intent serviceIntent = new Intent(context, NotificationFeedService.class);
        serviceIntent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        serviceIntent.setData(Uri.parse(serviceIntent.toUri(Intent.URI_INTENT_SCHEME)));
        views.setRemoteAdapter(R.id.lv_widget_notifications, serviceIntent);
        views.setEmptyView(R.id.lv_widget_notifications, R.id.tv_widget_feed_empty);

        // Check dynamic title and app icon based on selected app filter
        String filterPkg = PreferenceUtil.getWidgetFeedPackage(context, id, profileMode);
        if (filterPkg != null && !"ALL".equals(filterPkg)) {
            views.setTextViewText(R.id.tv_feed_title, "");
            views.setViewVisibility(R.id.iv_feed_app_icon, android.view.View.VISIBLE);
            int targetUserId = (profileMode > 1)
                    ? profileMode
                    : (profileMode == 1 ? ProfileUtil.getWorkProfileUserId(context) : 0);
            android.graphics.Bitmap bitmap = com.zygisk_enc.notivault.util.AppIconLoader
                    .getInstance(context)
                    .getOrLoadBitmapSync(filterPkg, targetUserId, 64);
            if (bitmap != null) {
                views.setImageViewBitmap(R.id.iv_feed_app_icon, bitmap);
            } else {
                views.setImageViewResource(R.id.iv_feed_app_icon, R.mipmap.ic_launcher);
            }
        } else {
            views.setViewVisibility(R.id.iv_feed_app_icon, android.view.View.GONE);
            views.setTextViewText(R.id.tv_feed_title, context.getString(R.string.filter_all));
        }

        // Item click pending intent template
        Intent itemClickIntent = new Intent(context, MainActivity.class);
        itemClickIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent itemPending = PendingIntent.getActivity(
                context, 200, itemClickIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
        views.setPendingIntentTemplate(R.id.lv_widget_notifications, itemPending);

        // Refresh button
        Intent refreshIntent = new Intent(context, NotificationFeedWidgetProvider.class);
        refreshIntent.setAction(ACTION_REFRESH_FEED);
        WidgetHelper.attachWidgetToken(context, refreshIntent);
        PendingIntent refreshPending = PendingIntent.getBroadcast(
                context, 201, refreshIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.btn_feed_refresh, refreshPending);

        // App Filter Selection Button (Bell icon)
        Intent filterIntent = new Intent(context, WidgetFilterActivity.class);
        filterIntent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        filterIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent filterPending = PendingIntent.getActivity(
                context, 30000 + id, filterIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.btn_feed_open_app, filterPending);

        appWidgetManager.updateAppWidget(id, views);
        appWidgetManager.notifyAppWidgetViewDataChanged(id, R.id.lv_widget_notifications);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (ACTION_REFRESH_FEED.equals(intent.getAction())) {
            if (!WidgetHelper.hasValidWidgetToken(context, intent)) {
                return;
            }
            WidgetHelper.updateAllWidgets(context);
            resetScrollToTop(context);
            Toast.makeText(context, R.string.toast_feed_refreshed, Toast.LENGTH_SHORT).show();
        } else if (ACTION_SWITCH_PROFILE_FEED.equals(intent.getAction())) {
            if (!WidgetHelper.hasValidWidgetToken(context, intent)) {
                return;
            }
            if (ProfileUtil.hasWorkProfile(context)) {
                int next = PreferenceUtil.getNextProfileMode(context);
                PreferenceUtil.setActiveProfileMode(context, next);
                Toast.makeText(context, ProfileUtil.getProfileModeDisplayLabel(context, next), Toast.LENGTH_SHORT).show();
                WidgetHelper.updateAllWidgets(context);
            }
        }
    }

    private static void resetScrollToTop(Context context) {
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            android.content.ComponentName feedWidget = new android.content.ComponentName(context, NotificationFeedWidgetProvider.class);
            int[] ids = manager.getAppWidgetIds(feedWidget);
            if (ids != null && ids.length > 0) {
                for (int id : ids) {
                    RemoteViews resetViews = new RemoteViews(context.getPackageName(), R.layout.widget_notification_feed);
                    Intent serviceIntent = new Intent(context, NotificationFeedService.class);
                    serviceIntent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
                    serviceIntent.setData(Uri.parse(serviceIntent.toUri(Intent.URI_INTENT_SCHEME) + "?reset=" + System.currentTimeMillis()));
                    resetViews.setRemoteAdapter(R.id.lv_widget_notifications, serviceIntent);
                    manager.partiallyUpdateAppWidget(id, resetViews);
                    manager.notifyAppWidgetViewDataChanged(id, R.id.lv_widget_notifications);
                }
            }
        } catch (Exception ignored) {}
    }
}
