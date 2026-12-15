package com.zygisk_enc.notivault;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.zygisk_enc.notivault.util.AppLockManager;

public class NotiVaultApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();

        try {
            System.loadLibrary("sqlcipher");
        } catch (Throwable t) {
            t.printStackTrace();
        }

        com.zygisk_enc.notivault.util.QuickAccessNotificationHelper.sync(this);

        // Open the encrypted DB on a worker right away so SQLCipher's key derivation and the
        // Keystore passphrase unwrap overlap with UI inflation instead of blocking the first
        // history query. Failures are left to the normal app path so a flaky Keystore cannot
        // crash the process from a background warm-up.
        com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
            try {
                com.zygisk_enc.notivault.database.AppDatabase
                        .getInstance(getApplicationContext())
                        .notificationDao().getMaxId();
            } catch (Throwable ignored) {
            }
        });

        // Immediately lock app and purge decrypted cache when the device screen turns off / power button is pressed
        android.content.IntentFilter screenOffFilter = new android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF);
        registerReceiver(new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context context, android.content.Intent intent) {
                if (android.content.Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                    AppLockManager.setUnlocked(false);
                    com.zygisk_enc.notivault.viewmodel.NotificationViewModel.clearDecryptedCache();
                }
            }
        }, screenOffFilter);

        // Keep installed-app catalog & icon update stamps fresh when apps are installed, updated, or removed
        android.content.IntentFilter pkgFilter = new android.content.IntentFilter();
        pkgFilter.addAction(android.content.Intent.ACTION_PACKAGE_ADDED);
        pkgFilter.addAction(android.content.Intent.ACTION_PACKAGE_CHANGED);
        pkgFilter.addAction(android.content.Intent.ACTION_PACKAGE_REPLACED);
        pkgFilter.addAction(android.content.Intent.ACTION_PACKAGE_REMOVED);
        pkgFilter.addAction(android.content.Intent.ACTION_PACKAGE_FULLY_REMOVED);
        pkgFilter.addDataScheme("package");
        androidx.core.content.ContextCompat.registerReceiver(this, new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context context, android.content.Intent intent) {
                if (intent == null) return;
                String pkg = intent.getData() != null ? intent.getData().getSchemeSpecificPart() : null;
                com.zygisk_enc.notivault.util.AppIconLoader.getInstance(context).onPackageChanged(pkg);
                com.zygisk_enc.notivault.util.InstalledAppsRepository.getInstance(context).invalidate();
            }
        }, pkgFilter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);

        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
                boolean isFlagSecure = androidx.preference.PreferenceManager.getDefaultSharedPreferences(activity)
                        .getBoolean("flag_secure", true);
                if (isFlagSecure) {
                    activity.getWindow().setFlags(
                            android.view.WindowManager.LayoutParams.FLAG_SECURE,
                            android.view.WindowManager.LayoutParams.FLAG_SECURE
                    );
                }
            }

            @Override
            public void onActivityStarted(@NonNull Activity activity) {
                if (!(activity instanceof com.zygisk_enc.notivault.util.AuthActionActivity) &&
                    !(activity instanceof com.zygisk_enc.notivault.widget.WidgetConfigAuthActivity)) {
                    AppLockManager.onActivityStarted(activity);
                }
            }

            @Override
            public void onActivityResumed(@NonNull Activity activity) {}

            @Override
            public void onActivityPaused(@NonNull Activity activity) {}

            @Override
            public void onActivityStopped(@NonNull Activity activity) {
                if (!(activity instanceof com.zygisk_enc.notivault.util.AuthActionActivity) &&
                    !(activity instanceof com.zygisk_enc.notivault.widget.WidgetConfigAuthActivity)) {
                    AppLockManager.onActivityStopped(activity);
                }
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {}

            @Override
            public void onActivityDestroyed(@NonNull Activity activity) {}
        });
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            if (level >= TRIM_MEMORY_BACKGROUND) {
                com.zygisk_enc.notivault.util.AppIconLoader.getInstance(this).clearCache();
            } else {
                com.zygisk_enc.notivault.util.AppIconLoader.getInstance(this).trimMemoryCache();
            }
            com.zygisk_enc.notivault.adapter.NotificationAdapter.clearImageCache();
            com.zygisk_enc.notivault.viewmodel.NotificationViewModel.clearDecryptedCache();
        }
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        com.zygisk_enc.notivault.util.AppIconLoader.getInstance(this).clearCache();
        com.zygisk_enc.notivault.adapter.NotificationAdapter.clearImageCache();
        com.zygisk_enc.notivault.viewmodel.NotificationViewModel.clearDecryptedCache();
    }
}
