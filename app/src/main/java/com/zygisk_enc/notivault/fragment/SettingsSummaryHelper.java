package com.zygisk_enc.notivault.fragment;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.SwitchPreferenceCompat;

import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.util.QuickAccessNotificationHelper;

import java.util.Map;

/**
 * Shared preference summary and switch synchronization helpers used by both main SettingsFragment
 * and Settings sub-pages so UI summaries stay consistent without duplicate logic.
 */
final class SettingsSummaryHelper {

    private SettingsSummaryHelper() {}

    static void updateCaptureHubSummary(@NonNull PreferenceFragmentCompat fragment) {
        Context ctx = fragment.getContext();
        if (ctx == null) return;
        Preference pref = fragment.findPreference("settings_capture_hub");
        if (pref == null) return;

        String captureState = PreferenceUtil.isCaptureEnabled(ctx)
                ? ctx.getString(R.string.settings_state_active)
                : ctx.getString(R.string.settings_state_paused);
        String mediaState = PreferenceUtil.isMediaCaptureEnabled(ctx)
                ? ctx.getString(R.string.settings_state_on)
                : ctx.getString(R.string.settings_state_off);
        String metaState = PreferenceUtil.isExtendedMetadataEnabled(ctx)
                ? ctx.getString(R.string.settings_state_on)
                : ctx.getString(R.string.settings_state_off);
        pref.setSummary(ctx.getString(R.string.settings_capture_summary_format, captureState, mediaState, metaState));
    }

    static void updateRulesHubSummary(@NonNull PreferenceFragmentCompat fragment) {
        Context ctx = fragment.getContext();
        if (ctx == null) return;
        Preference pref = fragment.findPreference("settings_rules_hub");
        if (pref == null) return;

        String bundlingState = PreferenceUtil.isBundlingEnabled(ctx)
                ? ctx.getString(R.string.settings_state_on)
                : ctx.getString(R.string.settings_state_off);
        String stackingState = PreferenceUtil.isDuplicateStackingEnabled(ctx)
                ? ctx.getString(R.string.settings_state_on)
                : ctx.getString(R.string.settings_state_off);
        String autoDeleteLabel = formatAutoDeleteGlobalLabel(ctx, PreferenceUtil.getGlobalAutoDeleteDays(ctx));
        pref.setSummary(ctx.getString(R.string.settings_rules_summary_format, bundlingState, stackingState, autoDeleteLabel));
    }

    static void syncQuickAccessToggleUi(@NonNull PreferenceFragmentCompat fragment) {
        Context ctx = fragment.getContext();
        if (ctx == null) return;
        SwitchPreferenceCompat pref = fragment.findPreference(PreferenceUtil.KEY_QUICK_ACCESS_NOTIFICATION);
        if (pref == null) return;
        boolean enabled = PreferenceUtil.isQuickAccessNotificationEnabled(ctx);
        boolean hasPerm = QuickAccessNotificationHelper.hasPostNotificationPermission(ctx);
        if (enabled && !hasPerm) {
            PreferenceUtil.setQuickAccessNotificationEnabled(ctx, false);
            pref.setChecked(false);
            QuickAccessNotificationHelper.cancel(ctx);
        } else if (pref.isChecked() != enabled) {
            pref.setChecked(enabled);
        }
    }

    static void syncCaptureMasterUi(@NonNull PreferenceFragmentCompat fragment) {
        Context ctx = fragment.getContext();
        if (ctx == null) return;
        SwitchPreferenceCompat capturePref = fragment.findPreference("capture_enabled");
        if (capturePref != null) {
            boolean enabled = PreferenceUtil.isCaptureEnabled(ctx);
            if (capturePref.isChecked() != enabled) {
                capturePref.setChecked(enabled);
            }
        }
        SwitchPreferenceCompat mediaPref = fragment.findPreference(PreferenceUtil.KEY_MEDIA_CAPTURE_ENABLED);
        if (mediaPref != null) {
            boolean enabled = PreferenceUtil.isMediaCaptureEnabled(ctx);
            if (mediaPref.isChecked() != enabled) {
                mediaPref.setChecked(enabled);
            }
            mediaPref.setSummary(enabled
                    ? R.string.pref_media_capture_enabled_summary_on
                    : R.string.pref_media_capture_enabled_summary_off);
        }
        SwitchPreferenceCompat metaPref = fragment.findPreference("capture_extended_metadata");
        if (metaPref != null) {
            boolean enabled = PreferenceUtil.isExtendedMetadataEnabled(ctx);
            if (metaPref.isChecked() != enabled) {
                metaPref.setChecked(enabled);
            }
        }
    }

    static void updateMediaCaptureRuleSummary(@NonNull PreferenceFragmentCompat fragment) {
        Context ctx = fragment.getContext();
        if (ctx == null) return;
        boolean defaultAll = PreferenceUtil.isMediaCaptureDefaultAll(ctx);
        updateRuleSummary(
                fragment,
                "media_capture_rules",
                defaultAll,
                defaultAll ? PreferenceUtil.getMediaCaptureExcludedPackages(ctx).size() : 0,
                R.string.pref_media_capture_rules_summary_excluded,
                R.string.pref_media_capture_rules_summary_all,
                !defaultAll ? PreferenceUtil.getMediaCaptureIncludedPackages(ctx).size() : 0,
                R.string.pref_media_capture_rules_summary_included,
                R.string.pref_media_capture_rules_summary_none
        );
    }

    static void updateDuplicateStackingSummaries(@NonNull PreferenceFragmentCompat fragment) {
        Context ctx = fragment.getContext();
        if (ctx == null) return;
        updateSwitchSummary(
                fragment,
                PreferenceUtil.KEY_DUPLICATE_STACKING_ENABLED,
                PreferenceUtil.isDuplicateStackingEnabled(ctx),
                R.string.pref_duplicate_stacking_enabled_summary_on,
                R.string.pref_duplicate_stacking_enabled_summary_off
        );
        boolean defaultAll = PreferenceUtil.isDuplicateStackingDefaultAll(ctx);
        updateRuleSummary(
                fragment,
                "duplicate_stacking_rules",
                defaultAll,
                defaultAll ? PreferenceUtil.getDuplicateStackingExcludedPackages(ctx).size() : 0,
                R.string.pref_duplicate_stacking_rules_summary_excluded,
                R.string.pref_duplicate_stacking_rules_summary_all,
                !defaultAll ? PreferenceUtil.getDuplicateStackingIncludedPackages(ctx).size() : 0,
                R.string.pref_duplicate_stacking_rules_summary_included,
                R.string.pref_duplicate_stacking_rules_summary_none
        );
    }

    static void updateBundlingSummaries(@NonNull PreferenceFragmentCompat fragment) {
        Context ctx = fragment.getContext();
        if (ctx == null) return;
        updateSwitchSummary(
                fragment,
                "bundling_enabled",
                PreferenceUtil.isBundlingEnabled(ctx),
                R.string.pref_bundling_enabled_summary_on,
                R.string.pref_bundling_enabled_summary_off
        );
        boolean defaultAll = PreferenceUtil.isBundlingDefaultAll(ctx);
        updateRuleSummary(
                fragment,
                "bundling_rules",
                defaultAll,
                defaultAll ? PreferenceUtil.getBundlingExcludedPackages(ctx).size() : 0,
                R.string.pref_bundling_rules_summary_excluded,
                R.string.pref_bundling_rules_summary_all,
                !defaultAll ? PreferenceUtil.getBundlingIncludedPackages(ctx).size() : 0,
                R.string.pref_bundling_rules_summary_included,
                R.string.pref_bundling_rules_summary_none
        );
    }

    static void updateAutoDeleteSummary(@NonNull PreferenceFragmentCompat fragment) {
        Context ctx = fragment.getContext();
        Preference pref = fragment.findPreference("auto_delete_history");
        if (ctx == null || pref == null) return;

        int globalDays = PreferenceUtil.getGlobalAutoDeleteDays(ctx);
        Map<String, Integer> appRules = PreferenceUtil.getAppAutoDeleteRules(ctx);
        int customCount = appRules.size();
        String globalLabel = formatAutoDeleteGlobalLabel(ctx, globalDays);

        if (customCount > 0) {
            pref.setSummary(ctx.getString(R.string.auto_delete_summary_format, globalLabel, customCount));
        } else {
            pref.setSummary(ctx.getString(R.string.auto_delete_summary_simple, globalLabel));
        }
    }

    private static String formatAutoDeleteGlobalLabel(Context ctx, int globalDays) {
        return globalDays == 0 ? ctx.getString(R.string.never)
                : globalDays == 1 ? ctx.getString(R.string.after_1_day)
                : ctx.getString(R.string.after_x_days, globalDays);
    }

    private static void updateSwitchSummary(
            PreferenceFragmentCompat fragment,
            String key,
            boolean checked,
            int summaryOnRes,
            int summaryOffRes) {
        Preference pref = fragment.findPreference(key);
        if (pref instanceof SwitchPreferenceCompat) {
            SwitchPreferenceCompat sw = (SwitchPreferenceCompat) pref;
            if (sw.isChecked() != checked) {
                sw.setChecked(checked);
            }
            sw.setSummary(checked ? summaryOnRes : summaryOffRes);
        }
    }

    private static void updateRuleSummary(
            PreferenceFragmentCompat fragment,
            String rulesKey,
            boolean defaultAll,
            int excludedCount,
            int excludedFmtRes,
            int allRes,
            int includedCount,
            int includedFmtRes,
            int noneRes) {
        Context ctx = fragment.getContext();
        if (ctx == null) return;
        Preference rulesPref = fragment.findPreference(rulesKey);
        if (rulesPref == null) return;
        if (defaultAll) {
            rulesPref.setSummary(excludedCount > 0
                    ? ctx.getString(excludedFmtRes, excludedCount)
                    : ctx.getString(allRes));
        } else {
            rulesPref.setSummary(includedCount > 0
                    ? ctx.getString(includedFmtRes, includedCount)
                    : ctx.getString(noneRes));
        }
    }
}
