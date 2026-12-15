package com.zygisk_enc.notivault;

import com.zygisk_enc.notivault.util.PreferenceUtil;

import java.util.Set;

/**
 * Manages global media capture toggle, bulk Enable All / Disable All presets (for allowlisting
 * specific apps), and per-app media capture rules across personal, system, and work profiles.
 */
public class MediaCaptureRulesActivity extends BasePackageToggleRulesActivity {

    @Override protected int getScreenTitleRes() { return R.string.media_capture_rules_title; }
    @Override protected int getPausedBannerDescRes() { return R.string.media_capture_master_toggle_desc_off; }
    @Override protected int getToastGlobalEnabledRes() { return R.string.toast_media_capture_enabled; }
    @Override protected int getToastGlobalDisabledRes() { return R.string.toast_media_capture_disabled; }
    @Override protected int getEnableAllDialogTitleRes() { return R.string.media_capture_dialog_enable_all_title; }
    @Override protected int getEnableAllDialogMessageRes() { return R.string.media_capture_dialog_enable_all_message; }
    @Override protected int getToastAllEnabledRes() { return R.string.toast_media_capture_all_enabled; }
    @Override protected int getDisableAllDialogTitleRes() { return R.string.media_capture_dialog_disable_all_title; }
    @Override protected int getDisableAllDialogMessageRes() { return R.string.media_capture_dialog_disable_all_message; }
    @Override protected int getToastAllDisabledRes() { return R.string.toast_media_capture_all_disabled; }
    @Override protected int getStatusEnabledRes() { return R.string.media_capture_status_enabled; }
    @Override protected int getStatusDisabledRes() { return R.string.media_capture_status_disabled; }
    @Override protected int getStatusPausedRes() { return R.string.media_capture_status_paused; }

    @Override protected boolean isGlobalRuleEnabled() { return PreferenceUtil.isMediaCaptureEnabled(this); }
    @Override protected void setGlobalRuleEnabled(boolean enabled) { PreferenceUtil.setMediaCaptureEnabled(this, enabled); }
    @Override protected boolean isRuleDefaultAll() { return PreferenceUtil.isMediaCaptureDefaultAll(this); }
    @Override protected Set<String> getRuleExcludedPackages() { return PreferenceUtil.getMediaCaptureExcludedPackages(this); }
    @Override protected Set<String> getRuleIncludedPackages() { return PreferenceUtil.getMediaCaptureIncludedPackages(this); }
    @Override protected boolean isAppAllowedByRule(String pkg) { return PreferenceUtil.isAppMediaCaptureAllowedByRule(this, pkg); }
    @Override protected void setAppRuleEnabled(String pkg, boolean enabled) { PreferenceUtil.setAppMediaCaptureEnabled(this, pkg, enabled); }
    @Override protected void resetAllRuleEnabled() { PreferenceUtil.resetAllMediaCaptureEnabled(this); }
    @Override protected void setAllRuleDisabledPerApp() { PreferenceUtil.setAllMediaCaptureDisabledPerApp(this); }
}
