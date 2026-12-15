package com.zygisk_enc.notivault.widget;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.LruCache;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.NotificationEntity;
import com.zygisk_enc.notivault.util.DateUtils;
import com.zygisk_enc.notivault.util.EncryptionHelper;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.util.ProfileUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public class NotificationFeedService extends RemoteViewsService {

    private static final AtomicLong globalCacheClearEpoch = new AtomicLong(0L);

    public static void invalidateWidgetDecryptedCaches() {
        globalCacheClearEpoch.incrementAndGet();
    }

    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        int appWidgetId = intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID
        );
        return new NotificationFeedViewsFactory(getApplicationContext(), appWidgetId);
    }

    static class NotificationFeedViewsFactory implements RemoteViewsFactory {

        private final Context context;
        private final int appWidgetId;
        private volatile List<FeedItem> feedItems = Collections.emptyList();
        private final LruCache<String, Bitmap> iconCache = new LruCache<String, Bitmap>(4096) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
        private final LruCache<Long, String[]> decryptedCache = new LruCache<>(200);
        private volatile long observedClearEpoch = globalCacheClearEpoch.get();
        private volatile int loadVersion = 0;
        private volatile int lastRedactionMode = com.zygisk_enc.notivault.util.RedactionHelper.MODE_OFF;

        NotificationFeedViewsFactory(Context context, int appWidgetId) {
            this.context = context;
            this.appWidgetId = appWidgetId;
        }

        private void syncCacheEpoch() {
            long currentEpoch = globalCacheClearEpoch.get();
            if (observedClearEpoch != currentEpoch) {
                observedClearEpoch = currentEpoch;
                decryptedCache.evictAll();
            }
        }

        @Override
        public void onCreate() {}

        @Override
        public void onDataSetChanged() {
            final int currentVersion = ++loadVersion;
            syncCacheEpoch();
            try {
                boolean hasWorkProfile = ProfileUtil.hasWorkProfile(context);
                int profileMode = hasWorkProfile ? PreferenceUtil.getActiveProfileMode(context) : -1;
                int redactionMode = PreferenceUtil.getContentRedactionMode(context);
                if (redactionMode != lastRedactionMode) {
                    lastRedactionMode = redactionMode;
                    decryptedCache.evictAll();
                }
                String filterPkg = PreferenceUtil.getWidgetFeedPackage(context, appWidgetId, profileMode);

                List<NotificationEntity> rawList;
                if (filterPkg != null && !"ALL".equals(filterPkg)) {
                    rawList = AppDatabase.getInstance(context)
                            .notificationDao()
                            .getRecentNotificationsByPackageSync(filterPkg, 100, profileMode);
                } else {
                    rawList = AppDatabase.getInstance(context)
                            .notificationDao()
                            .getRecentNotificationsSync(100, profileMode);
                }

                if (currentVersion != loadVersion) {
                    return; // Abort immediately if a newer profile switch request arrived
                }

                List<FeedItem> newItems = new ArrayList<>();
                if (rawList != null) {
                    for (NotificationEntity entity : rawList) {
                        if (currentVersion != loadVersion) {
                            return; // Fast cancellation abort loop
                        }

                        syncCacheEpoch();
                        String appName = ProfileUtil.getAppLabel(context, entity.packageName, entity.userId, entity.appName);
                        String title;
                        String text;
                        if (redactionMode != com.zygisk_enc.notivault.util.RedactionHelper.MODE_OFF) {
                            boolean hideTitle = com.zygisk_enc.notivault.util.RedactionHelper.shouldRedactTitle(redactionMode);
                            String rawTitle = hideTitle ? "" : EncryptionHelper.decrypt(entity.title);
                            if (!hideTitle && (rawTitle == null || rawTitle.trim().isEmpty())) {
                                rawTitle = context.getString(R.string.no_title);
                            }
                            title = com.zygisk_enc.notivault.util.RedactionHelper.getDisplayTitle(
                                    redactionMode,
                                    rawTitle,
                                    appName,
                                    context.getString(R.string.redacted_title_placeholder),
                                    false);
                            text = hideTitle ? null : context.getString(R.string.redacted_widget_placeholder);
                        } else {
                            String[] cached = decryptedCache.get(entity.id);
                            if (cached != null) {
                                title = cached[0];
                                text = cached[1];
                            } else {
                                title = EncryptionHelper.decrypt(entity.title);
                                text = EncryptionHelper.decrypt(entity.text);
                                if (title == null || title.trim().isEmpty()) {
                                    title = context.getString(R.string.no_title);
                                }
                                if (text == null) text = "";
                                decryptedCache.put(entity.id, new String[]{title, text});
                            }
                        }

                        String timeStr = DateUtils.getTimeString(context, entity.timestamp);

                        newItems.add(new FeedItem(
                                entity.id,
                                entity.packageName,
                                appName,
                                timeStr,
                                title,
                                text,
                                entity.userId
                        ));
                    }
                }

                if (currentVersion == loadVersion) {
                    feedItems = Collections.unmodifiableList(newItems);
                }
            } catch (Exception e) {
                if (currentVersion == loadVersion) {
                    feedItems = Collections.emptyList();
                }
            }
        }

        @Override
        public void onDestroy() {
            feedItems = Collections.emptyList();
            iconCache.evictAll();
            decryptedCache.evictAll();
        }

        @Override
        public int getCount() {
            return feedItems.size();
        }

        @Override
        public RemoteViews getViewAt(int position) {
            try {
                syncCacheEpoch();
                List<FeedItem> snapshot = feedItems;
                if (position < 0 || position >= snapshot.size()) {
                    return null;
                }

                FeedItem item = snapshot.get(position);
                RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.item_widget_notification);

                // App Name & Time
                views.setTextViewText(R.id.tv_item_app_name, item.appName);
                views.setTextViewText(R.id.tv_item_time, item.timeStr);

                // Pre-decrypted Title & Text
                views.setTextViewText(R.id.tv_item_title, item.title);
                if (item.text == null) {
                    views.setViewVisibility(R.id.tv_item_text, android.view.View.GONE);
                } else {
                    views.setViewVisibility(R.id.tv_item_text, android.view.View.VISIBLE);
                    views.setTextViewText(R.id.tv_item_text, item.text);
                }

                // Fast Cached App Icon
                Bitmap iconBitmap = getCachedAppIconBitmap(item.packageName, item.userId);
                if (iconBitmap != null && !iconBitmap.isRecycled()) {
                    views.setImageViewBitmap(R.id.iv_item_app_icon, iconBitmap);
                } else {
                    views.setImageViewResource(R.id.iv_item_app_icon, R.mipmap.ic_launcher);
                }

                // Fill-in Intent for item click
                Intent fillInIntent = new Intent();
                fillInIntent.putExtra("notification_id", item.id);
                fillInIntent.putExtra("package_name", item.packageName);
                views.setOnClickFillInIntent(R.id.item_widget_root, fillInIntent);

                return views;
            } catch (Exception e) {
                return null;
            }
        }

        private Bitmap getCachedAppIconBitmap(String packageName, int userId) {
            if (packageName == null) return null;
            String key = packageName + "_" + userId;
            Bitmap cached = iconCache.get(key);
            if (cached != null && !cached.isRecycled()) {
                return cached;
            }

            Bitmap bitmap = com.zygisk_enc.notivault.util.AppIconLoader
                    .getInstance(context)
                    .getOrLoadBitmapSync(packageName, userId, 64);
            if (bitmap != null) {
                iconCache.put(key, bitmap);
            }
            return bitmap;
        }

        @Override
        public RemoteViews getLoadingView() {
            return new RemoteViews(context.getPackageName(), R.layout.item_widget_notification);
        }

        @Override
        public int getViewTypeCount() {
            return 1;
        }

        @Override
        public long getItemId(int position) {
            List<FeedItem> snapshot = feedItems;
            if (position >= 0 && position < snapshot.size()) {
                return snapshot.get(position).id;
            }
            return position;
        }

        @Override
        public boolean hasStableIds() {
            return true;
        }
    }

    private static class FeedItem {
        final long id;
        final String packageName;
        final String appName;
        final String timeStr;
        final String title;
        final String text;
        final int userId;

        FeedItem(long id, String packageName, String appName, String timeStr, String title, String text, int userId) {
            this.id = id;
            this.packageName = packageName;
            this.appName = appName;
            this.timeStr = timeStr;
            this.title = title;
            this.text = text;
            this.userId = userId;
        }
    }
}
