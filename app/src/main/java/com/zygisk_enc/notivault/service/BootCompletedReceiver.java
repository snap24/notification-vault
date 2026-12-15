package com.zygisk_enc.notivault.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import com.zygisk_enc.notivault.util.QuickAccessNotificationHelper;

/**
 * Restores the optional persistent quick-access notification after reboot or app upgrade.
 */
public class BootCompletedReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            QuickAccessNotificationHelper.sync(context);
        }
    }
}
