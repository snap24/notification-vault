package com.zygisk_enc.notivault.fragment;

import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.TileService;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceManager;
import androidx.preference.SwitchPreferenceCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.zygisk_enc.notivault.AppRulesActivity;
import com.zygisk_enc.notivault.AutoDeleteRulesActivity;
import com.zygisk_enc.notivault.BundlingRulesActivity;
import com.zygisk_enc.notivault.DuplicateStackingRulesActivity;
import com.zygisk_enc.notivault.MediaCaptureRulesActivity;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.SettingsSubPageActivity;
import com.zygisk_enc.notivault.service.NotiVaultTileService;
import com.zygisk_enc.notivault.util.AppLockManager;
import com.zygisk_enc.notivault.util.BundleManager;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.util.QuickAccessNotificationHelper;

import java.lang.ref.WeakReference;

/**
 * Displays either the Capture sub-page or the Rules sub-page preferences inside
 * {@link SettingsSubPageActivity}.
 */
public class SubSettingsFragment extends PreferenceFragmentCompat
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static final String ARG_PAGE_TYPE = "arg_page_type";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private int pageType = SettingsSubPageActivity.PAGE_CAPTURE;

    private final ActivityResultLauncher<String> quickAccessNotifPermissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestPermission(),
                    isGranted -> {
                        AppLockManager.setExpectingActivityResult(false);
                        if (!isAdded()) return;
                        SwitchPreferenceCompat pref =
                                findPreference(PreferenceUtil.KEY_QUICK_ACCESS_NOTIFICATION);
                        if (isGranted) {
                            PreferenceUtil.setQuickAccessNotificationEnabled(requireContext(), true);
                            if (pref != null) {
                                pref.setChecked(true);
                            }
                            QuickAccessNotificationHelper.sync(requireContext());
                        } else {
                            PreferenceUtil.setQuickAccessNotificationEnabled(requireContext(), false);
                            if (pref != null) {
                                pref.setChecked(false);
                            }
                            QuickAccessNotificationHelper.cancel(requireContext());
                            Toast.makeText(requireContext(),
                                    R.string.toast_notification_permission_needed,
                                    Toast.LENGTH_SHORT).show();
                        }
                    });

    public static SubSettingsFragment newInstance(int pageType) {
        SubSettingsFragment fragment = new SubSettingsFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_PAGE_TYPE, pageType);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        Bundle args = getArguments();
        pageType = args != null
                ? args.getInt(ARG_PAGE_TYPE, SettingsSubPageActivity.PAGE_CAPTURE)
                : SettingsSubPageActivity.PAGE_CAPTURE;

        if (pageType == SettingsSubPageActivity.PAGE_RULES) {
            setPreferencesFromResource(R.xml.preferences_rules, rootKey);
            setupRulesPreferences();
        } else {
            setPreferencesFromResource(R.xml.preferences_capture, rootKey);
            setupCapturePreferences();
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        RecyclerView rv = getListView();
        if (rv != null) {
            float density = getResources().getDisplayMetrics().density;
            rv.setBackgroundColor(Color.TRANSPARENT);
            rv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            rv.setPadding(
                    rv.getPaddingLeft(),
                    rv.getPaddingTop(),
                    rv.getPaddingRight(),
                    rv.getPaddingBottom() + (int) (24 * density));
            rv.setClipToPadding(false);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        PreferenceManager.getDefaultSharedPreferences(requireContext())
                .registerOnSharedPreferenceChangeListener(this);
        if (pageType == SettingsSubPageActivity.PAGE_RULES) {
            SettingsSummaryHelper.updateAutoDeleteSummary(this);
            SettingsSummaryHelper.updateMediaCaptureRuleSummary(this);
            SettingsSummaryHelper.updateBundlingSummaries(this);
            SettingsSummaryHelper.updateDuplicateStackingSummaries(this);
        } else {
            SettingsSummaryHelper.syncCaptureMasterUi(this);
            SettingsSummaryHelper.syncQuickAccessToggleUi(this);
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        PreferenceManager.getDefaultSharedPreferences(requireContext())
                .unregisterOnSharedPreferenceChangeListener(this);
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void setupCapturePreferences() {
        SwitchPreferenceCompat mediaCapturePref =
                findPreference(PreferenceUtil.KEY_MEDIA_CAPTURE_ENABLED);
        if (mediaCapturePref != null) {
            mediaCapturePref.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean enabled = (boolean) newValue;
                PreferenceUtil.setMediaCaptureEnabled(requireContext(), enabled);
                mediaCapturePref.setSummary(enabled
                        ? R.string.pref_media_capture_enabled_summary_on
                        : R.string.pref_media_capture_enabled_summary_off);
                Toast.makeText(
                        requireContext(),
                        enabled ? R.string.toast_media_capture_enabled
                                : R.string.toast_media_capture_disabled,
                        Toast.LENGTH_SHORT
                ).show();
                return true;
            });
        }

        Preference metadataCapturePref = findPreference("capture_extended_metadata");
        if (metadataCapturePref != null) {
            metadataCapturePref.setOnPreferenceChangeListener((preference, newValue) -> {
                PreferenceUtil.setExtendedMetadataEnabled(requireContext(), (boolean) newValue);
                return true;
            });
        }

        SwitchPreferenceCompat quickAccessPref =
                findPreference(PreferenceUtil.KEY_QUICK_ACCESS_NOTIFICATION);
        if (quickAccessPref != null) {
            quickAccessPref.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean enabling = (boolean) newValue;
                if (!enabling) {
                    QuickAccessNotificationHelper.cancel(requireContext());
                    return true;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        && !QuickAccessNotificationHelper.hasPostNotificationPermission(requireContext())) {
                    AppLockManager.setExpectingActivityResult(true);
                    quickAccessNotifPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS);
                    return false;
                }
                mainHandler.post(() -> {
                    if (isAdded() && getContext() != null) {
                        QuickAccessNotificationHelper.sync(requireContext());
                    }
                });
                return true;
            });
        }

        SettingsSummaryHelper.syncCaptureMasterUi(this);
        SettingsSummaryHelper.syncQuickAccessToggleUi(this);
    }

    private void setupRulesPreferences() {
        bindClick("app_rules", () -> startActivity(new Intent(requireContext(), AppRulesActivity.class)));
        bindClick("media_capture_rules", () -> startActivity(new Intent(requireContext(), MediaCaptureRulesActivity.class)));
        bindClick("bundling_rules", () -> startActivity(new Intent(requireContext(), BundlingRulesActivity.class)));
        bindClick("duplicate_stacking_rules", () -> startActivity(new Intent(requireContext(), DuplicateStackingRulesActivity.class)));
        bindClick("auto_delete_history", () -> startActivity(new Intent(requireContext(), AutoDeleteRulesActivity.class)));

        SwitchPreferenceCompat bundlingEnabledPref = findPreference("bundling_enabled");
        if (bundlingEnabledPref != null) {
            bundlingEnabledPref.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean enabled = (boolean) newValue;
                bundlingEnabledPref.setSummary(enabled
                        ? R.string.pref_bundling_enabled_summary_on
                        : R.string.pref_bundling_enabled_summary_off);
                Toast.makeText(requireContext(),
                        enabled ? R.string.toast_bundling_started : R.string.toast_bundling_disabled,
                        Toast.LENGTH_SHORT).show();
                BundleManager.setGlobalBundlingEnabled(
                        requireContext(),
                        enabled,
                        new BundleManager.BundlingCallback() {
                            final WeakReference<SubSettingsFragment> selfRef =
                                    new WeakReference<>(SubSettingsFragment.this);

                            @Override public void onProgress(int progress) {}

                            @Override
                            public void onComplete() {
                                if (enabled) {
                                    mainHandler.post(() -> {
                                        SubSettingsFragment f = selfRef.get();
                                        if (f != null && f.isAdded() && f.getContext() != null) {
                                            Toast.makeText(f.getContext(),
                                                    R.string.toast_bundling_complete,
                                                    Toast.LENGTH_SHORT).show();
                                        }
                                    });
                                }
                            }

                            @Override public void onError(Exception e) {}
                        });
                return true;
            });
        }

        SwitchPreferenceCompat duplicateStackingPref =
                findPreference(PreferenceUtil.KEY_DUPLICATE_STACKING_ENABLED);
        if (duplicateStackingPref != null) {
            duplicateStackingPref.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean enabled = (boolean) newValue;
                PreferenceUtil.setDuplicateStackingEnabled(requireContext(), enabled);
                duplicateStackingPref.setSummary(enabled
                        ? R.string.pref_duplicate_stacking_enabled_summary_on
                        : R.string.pref_duplicate_stacking_enabled_summary_off);
                Toast.makeText(
                        requireContext(),
                        enabled ? R.string.toast_duplicate_stacking_enabled
                                : R.string.toast_duplicate_stacking_disabled,
                        Toast.LENGTH_SHORT
                ).show();
                return true;
            });
        }

        SettingsSummaryHelper.updateAutoDeleteSummary(this);
        SettingsSummaryHelper.updateMediaCaptureRuleSummary(this);
        SettingsSummaryHelper.updateBundlingSummaries(this);
        SettingsSummaryHelper.updateDuplicateStackingSummaries(this);
    }

    private void bindClick(String key, Runnable action) {
        Preference pref = findPreference(key);
        if (pref != null) {
            pref.setOnPreferenceClickListener(p -> {
                if (isAdded()) {
                    action.run();
                }
                return true;
            });
        }
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        if (!isAdded() || getContext() == null) return;
        if (pageType == SettingsSubPageActivity.PAGE_CAPTURE) {
            if ("capture_enabled".equals(key)) {
                TileService.requestListeningState(
                        requireContext(),
                        new ComponentName(requireContext(), NotiVaultTileService.class));
                QuickAccessNotificationHelper.sync(requireContext());
                SettingsSummaryHelper.syncCaptureMasterUi(this);
            } else if (PreferenceUtil.KEY_QUICK_ACCESS_NOTIFICATION.equals(key)) {
                QuickAccessNotificationHelper.sync(requireContext());
            } else if ("qs_tile_enabled".equals(key)) {
                boolean tileEnabled = sharedPreferences.getBoolean("qs_tile_enabled", false);
                PreferenceUtil.setTileServiceEnabled(requireContext(), tileEnabled);
            } else if (PreferenceUtil.KEY_MEDIA_CAPTURE_ENABLED.equals(key)
                    || "capture_extended_metadata".equals(key)) {
                SettingsSummaryHelper.syncCaptureMasterUi(this);
            }
        } else {
            if ("auto_delete_days".equals(key) || "auto_delete_app_rules".equals(key)) {
                SettingsSummaryHelper.updateAutoDeleteSummary(this);
            } else if ("bundling_enabled".equals(key) || "bundling_default_all".equals(key)
                    || "bundling_excluded_packages".equals(key) || "bundling_included_packages".equals(key)) {
                SettingsSummaryHelper.updateBundlingSummaries(this);
            } else if (PreferenceUtil.KEY_DUPLICATE_STACKING_ENABLED.equals(key)
                    || PreferenceUtil.KEY_DUPLICATE_STACKING_DEFAULT_ALL.equals(key)
                    || PreferenceUtil.KEY_DUPLICATE_STACKING_EXCLUDED_PACKAGES.equals(key)
                    || PreferenceUtil.KEY_DUPLICATE_STACKING_INCLUDED_PACKAGES.equals(key)) {
                SettingsSummaryHelper.updateDuplicateStackingSummaries(this);
            } else if (PreferenceUtil.KEY_MEDIA_CAPTURE_DEFAULT_ALL.equals(key)
                    || PreferenceUtil.KEY_MEDIA_CAPTURE_EXCLUDED_PACKAGES.equals(key)
                    || PreferenceUtil.KEY_MEDIA_CAPTURE_INCLUDED_PACKAGES.equals(key)) {
                SettingsSummaryHelper.updateMediaCaptureRuleSummary(this);
            }
        }
    }
}
