package com.zygisk_enc.notivault;

import com.zygisk_enc.notivault.util.PreferenceUtil;

import java.util.Set;

/**
 * Manages global duplicate counter stacking (x2, x3) toggle and per-app duplicate stacking rules
 * across personal, system, and work profiles.
 */
public class DuplicateStackingRulesActivity extends BasePackageToggleRulesActivity {

    @Override protected int getScreenTitleRes() { return R.string.duplicate_stacking_rules_title; }
    @Override protected int getPausedBannerDescRes() { return R.string.duplicate_stacking_master_toggle_desc_off; }
    @Override protected int getToastGlobalEnabledRes() { return R.string.toast_duplicate_stacking_enabled; }
    @Override protected int getToastGlobalDisabledRes() { return R.string.toast_duplicate_stacking_disabled; }
    @Override protected int getEnableAllDialogTitleRes() { return R.string.duplicate_stacking_dialog_enable_all_title; }
    @Override protected int getEnableAllDialogMessageRes() { return R.string.duplicate_stacking_dialog_enable_all_message; }
    @Override protected int getToastAllEnabledRes() { return R.string.toast_duplicate_stacking_all_enabled; }
    @Override protected int getDisableAllDialogTitleRes() { return R.string.duplicate_stacking_dialog_disable_all_title; }
    @Override protected int getDisableAllDialogMessageRes() { return R.string.duplicate_stacking_dialog_disable_all_message; }
    @Override protected int getToastAllDisabledRes() { return R.string.toast_duplicate_stacking_all_disabled; }
    @Override protected int getStatusEnabledRes() { return R.string.duplicate_stacking_status_enabled; }
    @Override protected int getStatusDisabledRes() { return R.string.duplicate_stacking_status_disabled; }
    @Override protected int getStatusPausedRes() { return R.string.duplicate_stacking_status_paused; }

    @Override protected boolean isGlobalRuleEnabled() { return PreferenceUtil.isDuplicateStackingEnabled(this); }
    @Override protected void setGlobalRuleEnabled(boolean enabled) { PreferenceUtil.setDuplicateStackingEnabled(this, enabled); }
    @Override protected boolean isRuleDefaultAll() { return PreferenceUtil.isDuplicateStackingDefaultAll(this); }
    @Override protected Set<String> getRuleExcludedPackages() { return PreferenceUtil.getDuplicateStackingExcludedPackages(this); }
    @Override protected Set<String> getRuleIncludedPackages() { return PreferenceUtil.getDuplicateStackingIncludedPackages(this); }
    @Override protected boolean isAppAllowedByRule(String pkg) { return PreferenceUtil.isAppDuplicateStackingAllowedByRule(this, pkg); }
    @Override protected void setAppRuleEnabled(String pkg, boolean enabled) { PreferenceUtil.setAppDuplicateStackingEnabled(this, pkg, enabled); }
    @Override protected void resetAllRuleEnabled() { PreferenceUtil.resetAllDuplicateStackingEnabled(this); }
    @Override protected void setAllRuleDisabledPerApp() { PreferenceUtil.setAllDuplicateStackingDisabledPerApp(this); }
}
