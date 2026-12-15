package com.zygisk_enc.notivault.fragment;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceManager;
import androidx.preference.SwitchPreferenceCompat;
import androidx.lifecycle.ViewModelProvider;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.zygisk_enc.notivault.BaseActivity;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.util.AppLockManager;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.viewmodel.NotificationViewModel;
import java.util.concurrent.Executor;

public class SettingsFragment extends PreferenceFragmentCompat implements SharedPreferences.OnSharedPreferenceChangeListener {

    private final ActivityResultLauncher<String> exportBackupLauncher = registerForActivityResult(
            new ActivityResultContracts.CreateDocument("application/octet-stream"),
            uri -> {
                AppLockManager.setExpectingActivityResult(false);
                if (uri != null) {
                    showExportOptionsDialog(uri);
                }
            }
    );

    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final ActivityResultLauncher<String[]> importBackupLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(),
            uri -> {
                AppLockManager.setExpectingActivityResult(false);
                if (uri != null) {
                    android.content.Context ctx = getContext();
                    if (ctx == null) return;
                    final android.content.Context appCtx = ctx.getApplicationContext();
                    final java.lang.ref.WeakReference<SettingsFragment> selfRef = new java.lang.ref.WeakReference<>(this);
                    com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
                        boolean encrypted = com.zygisk_enc.notivault.util.BackupUtil.isBackupEncrypted(appCtx, uri);
                        mainHandler.post(() -> {
                            SettingsFragment f = selfRef.get();
                            if (f == null || !f.isAdded() || f.getActivity() == null || f.getActivity().isFinishing()) {
                                return;
                            }
                            if (encrypted) {
                                f.showImportPasswordDialog(uri);
                            } else {
                                f.startImportService(uri, "");
                            }
                        });
                    });
                }
            }
    );

    private void startImportService(Uri uri, String password) {
        Intent intent = new Intent(requireContext(), com.zygisk_enc.notivault.service.BackupService.class);
        intent.setAction(com.zygisk_enc.notivault.service.BackupService.ACTION_IMPORT);
        intent.putExtra("uri", uri.toString());
        intent.putExtra("password", password != null ? password : "");
        androidx.core.content.ContextCompat.startForegroundService(requireContext(), intent);

        Toast.makeText(requireContext(), 
                R.string.toast_import_started, 
                Toast.LENGTH_LONG).show();
    }

    private void showExportOptionsDialog(Uri uri) {
        View view = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_export_backup, null);
        View tilPassword = view.findViewById(R.id.til_export_password);
        TextInputEditText tietPassword = view.findViewById(R.id.tiet_export_password);
        MaterialSwitch switchIncludeMedia = view.findViewById(R.id.switch_include_media);
        View btnClose = view.findViewById(R.id.btn_export_close);
        View btnCancel = view.findViewById(R.id.btn_export_cancel);
        View btnConfirm = view.findViewById(R.id.btn_export_confirm);

        final boolean[] exportCompleted = new boolean[]{false};

        android.app.Dialog dialog = BaseActivity.showFrostedCardDialog(
                requireContext(),
                view,
                0.90f,
                true,
                () -> {
                    if (!exportCompleted[0] && getContext() != null) {
                        try {
                            requireContext().getContentResolver().delete(uri, null, null);
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                    }
                });

        if (btnClose != null) btnClose.setOnClickListener(v -> dialog.dismiss());
        if (btnCancel != null) btnCancel.setOnClickListener(v -> dialog.dismiss());
        if (btnConfirm != null) {
            btnConfirm.setOnClickListener(v -> {
                String password = tietPassword.getText() != null ? tietPassword.getText().toString().trim() : "";
                boolean includeMedia = switchIncludeMedia.isChecked();

                android.content.Intent intent = new android.content.Intent(requireContext(), com.zygisk_enc.notivault.service.BackupService.class);
                intent.putExtra("uri", uri.toString());
                intent.putExtra("password", password);
                intent.putExtra("includeMedia", includeMedia);
                androidx.core.content.ContextCompat.startForegroundService(requireContext(), intent);

                exportCompleted[0] = true;
                Toast.makeText(requireContext(),
                        R.string.toast_export_started,
                        Toast.LENGTH_LONG).show();
                dialog.dismiss();
            });
        }
        BaseActivity.ensureDialogInputVisibleAboveKeyboard(dialog, tilPassword, tietPassword);
    }

    private void showImportPasswordDialog(Uri uri) {
        View view = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_import_backup, null);
        View tilPassword = view.findViewById(R.id.til_import_password);
        TextInputEditText tietPassword = view.findViewById(R.id.tiet_import_password);
        View btnClose = view.findViewById(R.id.btn_import_close);
        View btnCancel = view.findViewById(R.id.btn_import_cancel);
        View btnConfirm = view.findViewById(R.id.btn_import_confirm);

        android.app.Dialog dialog = BaseActivity.showFrostedCardDialog(
                requireContext(), view, 0.90f, true, null);

        if (btnClose != null) btnClose.setOnClickListener(v -> dialog.dismiss());
        if (btnCancel != null) btnCancel.setOnClickListener(v -> dialog.dismiss());
        if (btnConfirm != null) {
            btnConfirm.setOnClickListener(v -> {
                String password = tietPassword.getText() != null ? tietPassword.getText().toString().trim() : "";
                startImportService(uri, password);
                dialog.dismiss();
            });
        }
        BaseActivity.ensureDialogInputVisibleAboveKeyboard(dialog, tilPassword, tietPassword);
    }

    @Override
    public void onViewCreated(@NonNull android.view.View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        androidx.recyclerview.widget.RecyclerView rv = getListView();
        if (rv != null) {
            float density = getResources().getDisplayMetrics().density;
            rv.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            rv.setOverScrollMode(android.view.View.OVER_SCROLL_NEVER);
            rv.setPadding(
                    rv.getPaddingLeft(),
                    rv.getPaddingTop(),
                    rv.getPaddingRight(),
                    rv.getPaddingBottom() + (int) (120 * density));
            rv.setClipToPadding(false);
        }
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.preferences, rootKey);

        // Database & Encryption page preference
        Preference encryptionPagePref = findPreference("encryption_page");
        if (encryptionPagePref != null) {
            encryptionPagePref.setOnPreferenceClickListener(pref -> {
                startActivity(new Intent(requireContext(), com.zygisk_enc.notivault.EncryptionSettingsActivity.class));
                return true;
            });
        }

        // Notification Access preference (kept on main Settings)
        Preference notifAccessPref = findPreference("notification_access");
        if (notifAccessPref != null) {
            notifAccessPref.setOnPreferenceClickListener(pref -> {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                return true;
            });
        }

        // Capture sub-page hub
        Preference captureHubPref = findPreference("settings_capture_hub");
        if (captureHubPref != null) {
            captureHubPref.setOnPreferenceClickListener(pref -> {
                com.zygisk_enc.notivault.SettingsSubPageActivity.launch(
                        requireContext(),
                        com.zygisk_enc.notivault.SettingsSubPageActivity.PAGE_CAPTURE);
                return true;
            });
        }
        SettingsSummaryHelper.updateCaptureHubSummary(this);

        // Rules sub-page hub
        Preference rulesHubPref = findPreference("settings_rules_hub");
        if (rulesHubPref != null) {
            rulesHubPref.setOnPreferenceClickListener(pref -> {
                com.zygisk_enc.notivault.SettingsSubPageActivity.launch(
                        requireContext(),
                        com.zygisk_enc.notivault.SettingsSubPageActivity.PAGE_RULES);
                return true;
            });
        }
        SettingsSummaryHelper.updateRulesHubSummary(this);

        // App language preference
        ListPreference languagePref = findPreference("app_language");
        if (languagePref != null) {
            LocaleListCompat currentLocales = AppCompatDelegate.getApplicationLocales();
            if (currentLocales.isEmpty()) {
                languagePref.setValue("system");
            } else {
                String tag = currentLocales.get(0).toLanguageTag();
                if (tag.startsWith("de")) languagePref.setValue("de");
                else if (tag.startsWith("es")) languagePref.setValue("es");
                else if (tag.startsWith("fr")) languagePref.setValue("fr");
                else if (tag.startsWith("ru")) languagePref.setValue("ru");
                else if (tag.startsWith("pt")) languagePref.setValue("pt-BR");
                else if (tag.startsWith("zh")) languagePref.setValue("zh-CN");
                else if (tag.startsWith("it")) languagePref.setValue("it");
                else if (tag.startsWith("ja")) languagePref.setValue("ja");
                else if (tag.startsWith("ko")) languagePref.setValue("ko");
                else if (tag.startsWith("tr")) languagePref.setValue("tr");
                else if (tag.startsWith("ar")) languagePref.setValue("ar");
                else if (tag.startsWith("pl")) languagePref.setValue("pl");
                else if (tag.startsWith("in") || tag.startsWith("id")) languagePref.setValue("in");
                else if (tag.startsWith("en")) languagePref.setValue("en");
                else languagePref.setValue("system");
            }

            languagePref.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
            languagePref.setOnPreferenceChangeListener((preference, newValue) -> {
                String langTag = (String) newValue;
                if ("system".equals(langTag)) {
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList());
                } else {
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(langTag));
                }
                return true;
            });
        }

        // Theme color preference summary
        ListPreference themeColorPref = findPreference("theme_color");
        if (themeColorPref != null) {
            themeColorPref.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
        }

        // Biometric Switch lock verification before turning off
        Preference biometricPref = findPreference("biometric_lock");
        Preference widgetFilterAuthPref = findPreference("widget_filter_auth");

        if (widgetFilterAuthPref != null) {
            boolean isBiometricEnabled = PreferenceManager.getDefaultSharedPreferences(requireContext())
                    .getBoolean("biometric_lock", false);
            widgetFilterAuthPref.setEnabled(isBiometricEnabled);
        }

        if (biometricPref != null) {
            biometricPref.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean isEnabling = (boolean) newValue;
                if (!isEnabling) {
                    // Require identity verification before disabling master security lock or widget auth
                    verifyBiometricsToProceed(() -> {
                        if (preference instanceof SwitchPreferenceCompat) {
                            ((SwitchPreferenceCompat) preference).setChecked(false);
                        }
                        if (widgetFilterAuthPref != null) {
                            widgetFilterAuthPref.setEnabled(false);
                        }
                    }, getString(R.string.auth_disable_lock));
                    return false; // Intercept: don't toggle until authentication succeeds
                }
                if (widgetFilterAuthPref != null) {
                    widgetFilterAuthPref.setEnabled(true);
                }
                return true; // Let enabling proceed directly
            });
        }

        // FLAG_SECURE switch live listener (Block screenshots & screen recording)
        Preference flagSecurePref = findPreference("flag_secure");
        if (flagSecurePref != null) {
            flagSecurePref.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean enabled = (boolean) newValue;
                if (getActivity() != null) {
                    if (enabled) {
                        getActivity().getWindow().setFlags(
                                android.view.WindowManager.LayoutParams.FLAG_SECURE,
                                android.view.WindowManager.LayoutParams.FLAG_SECURE
                        );
                    } else {
                        getActivity().getWindow().clearFlags(
                                android.view.WindowManager.LayoutParams.FLAG_SECURE
                        );
                    }
                }
                return true;
            });
        }

        // Export backup click
        Preference exportPref = findPreference("export_backup");
        if (exportPref != null) {
            exportPref.setOnPreferenceClickListener(pref -> {
                boolean isBiometricEnabled = PreferenceManager.getDefaultSharedPreferences(requireContext())
                        .getBoolean("biometric_lock", false);
                Runnable proceed = () -> {
                    AppLockManager.setExpectingActivityResult(true);
                    exportBackupLauncher.launch("notivault_backup_" + System.currentTimeMillis() + ".vault");
                };
                if (isBiometricEnabled) {
                    verifyBiometricsToProceed(proceed, getString(R.string.auth_export_backup));
                } else {
                    proceed.run();
                }
                return true;
            });
        }

        // Import backup click
        Preference importPref = findPreference("import_backup");
        if (importPref != null) {
            importPref.setOnPreferenceClickListener(pref -> {
                AppLockManager.setExpectingActivityResult(true);
                importBackupLauncher.launch(new String[]{"application/json", "application/octet-stream", "*/*"});
                return true;
            });
        }

        Preference profileSwitcherPref = findPreference("profile_switcher_modes");
        if (profileSwitcherPref != null) {
            profileSwitcherPref.setOnPreferenceClickListener(pref -> {
                if (!isAdded()) return true;
                NotificationViewModel vm = new ViewModelProvider(requireActivity()).get(NotificationViewModel.class);
                com.zygisk_enc.notivault.util.ProfileSwitcherDialogHelper.show(
                        requireContext(),
                        vm,
                        this::updateProfileSwitcherSummary);
                return true;
            });
        }
        updateProfileSwitcherSummary();

        // Favorites click listener
        Preference favoritesPref = findPreference("favorites_list");
        if (favoritesPref != null) {
            favoritesPref.setOnPreferenceClickListener(pref -> {
                NotificationViewModel viewModel = new ViewModelProvider(requireActivity()).get(NotificationViewModel.class);
                viewModel.setFilterPackage(null);
                viewModel.setFilterFavorites(true);
                if (getActivity() instanceof com.zygisk_enc.notivault.MainActivity) {
                    ((com.zygisk_enc.notivault.MainActivity) getActivity())
                            .navigateToTab(com.zygisk_enc.notivault.MainActivity.TAB_HISTORY, true);
                }
                return true;
            });
        }

        // Home screen shortcuts click listener
        Preference pinShortcutsPref = findPreference("pin_shortcuts");
        if (pinShortcutsPref != null) {
            pinShortcutsPref.setOnPreferenceClickListener(pref -> {
                com.zygisk_enc.notivault.util.ShortcutHelper.showPinShortcutsDialog(requireContext());
                return true;
            });
        }

        // Wipe Media click listener
        Preference wipeMediaPref = findPreference("wipe_media");
        if (wipeMediaPref != null) {
            wipeMediaPref.setOnPreferenceClickListener(pref -> {
                if (!isAdded()) return true;
                startActivity(new Intent(requireContext(), com.zygisk_enc.notivault.MediaCleanupActivity.class));
                return true;
            });
        }

        // About preference click listener to open About Notification Vault dialog
        Preference aboutPref = findPreference("about");
        if (aboutPref != null) {
            aboutPref.setOnPreferenceClickListener(pref -> {
                showAboutDialog();
                return true;
            });
        }
    }

    private void showAboutDialog() {
        if (getContext() == null) return;
        String versionName = "3.1.1";
        try {
            versionName = requireContext().getPackageManager().getPackageInfo(requireContext().getPackageName(), 0).versionName;
        } catch (Exception ignored) {}

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                .setIcon(R.mipmap.ic_launcher)
                .setTitle(R.string.pref_about_title)
                .setMessage("Notification Vault v" + versionName + "\n\nEncrypted, private local notification log manager.\n\n• Material 3 Glass UI & Flowing Navigation\n• Media Grid, Swipe Viewer & Selective Media Capture\n• Local AES-256 KeyStore Encryption\n• Work & Personal Profile Isolation\n• Instant Fast Search & Smart Bundling\n\nOpen-source project under GNU General Public License v3.0 (GPLv3).")
                .setPositiveButton("GitHub", (dialog, which) -> {
                    try {
                        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/snap24/notification-vault"));
                        startActivity(intent);
                    } catch (Exception e) {
                        Toast.makeText(requireContext(), R.string.toast_failed_to_open_link, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(R.string.close, null);
        BaseActivity.showDialog(requireContext(), builder);
    }

    private void verifyBiometricsToProceed(Runnable onSuccess, String subtitle) {
        Executor executor = ContextCompat.getMainExecutor(requireContext());
        BiometricPrompt biometricPrompt = new BiometricPrompt(this,
                executor, new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                super.onAuthenticationError(errorCode, errString);
            }

            @Override
            public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                super.onAuthenticationSucceeded(result);
                if (onSuccess != null) {
                    onSuccess.run();
                }
            }

            @Override
            public void onAuthenticationFailed() {
                super.onAuthenticationFailed();
            }
        });

        BiometricPrompt.PromptInfo promptInfo = new BiometricPrompt.PromptInfo.Builder()
                .setTitle(getString(R.string.verify_identity))
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG | 
                                          BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build();

        biometricPrompt.authenticate(promptInfo);
    }

    @Override
    public void onDisplayPreferenceDialog(@NonNull Preference preference) {
        super.onDisplayPreferenceDialog(preference);
    }

    @Override
    public void onResume() {
        super.onResume();
        PreferenceManager.getDefaultSharedPreferences(requireContext())
                .registerOnSharedPreferenceChangeListener(this);
        SettingsSummaryHelper.updateCaptureHubSummary(this);
        SettingsSummaryHelper.updateRulesHubSummary(this);
        updateProfileSwitcherSummary();
    }

    @Override
    public void onPause() {
        super.onPause();
        PreferenceManager.getDefaultSharedPreferences(requireContext())
                .unregisterOnSharedPreferenceChangeListener(this);
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        if ("theme_color".equals(key) || "pitch_black".equals(key) || "biometric_lock".equals(key)) {
            if (getActivity() != null) {
                getActivity().recreate();
            }
        } else if ("capture_enabled".equals(key)
                || PreferenceUtil.KEY_MEDIA_CAPTURE_ENABLED.equals(key)
                || "capture_extended_metadata".equals(key)) {
            if ("capture_enabled".equals(key)) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                    android.service.quicksettings.TileService.requestListeningState(
                            requireContext(),
                            new android.content.ComponentName(requireContext(), com.zygisk_enc.notivault.service.NotiVaultTileService.class));
                }
                com.zygisk_enc.notivault.util.QuickAccessNotificationHelper.sync(requireContext());
            }
            SettingsSummaryHelper.updateCaptureHubSummary(this);
        } else if ("bundling_enabled".equals(key)
                || PreferenceUtil.KEY_DUPLICATE_STACKING_ENABLED.equals(key)
                || "auto_delete_days".equals(key)) {
            SettingsSummaryHelper.updateRulesHubSummary(this);
        } else if (PreferenceUtil.KEY_PROFILE_SWITCH_MODES.equals(key)
                || PreferenceUtil.KEY_ACTIVE_PROFILE_MODE.equals(key)
                || "force_show_work_profile".equals(key)) {
            updateProfileSwitcherSummary();
        } else if (PreferenceUtil.KEY_REDACT_CONTENT.equals(key)
                || PreferenceUtil.KEY_REDACT_CONTENT_LEVEL.equals(key)) {
            if (PreferenceUtil.KEY_REDACT_CONTENT.equals(key)) {
                SwitchPreferenceCompat redactPref = findPreference(PreferenceUtil.KEY_REDACT_CONTENT);
                boolean isRedacted = PreferenceUtil.isContentRedactionEnabled(requireContext());
                if (redactPref != null && redactPref.isChecked() != isRedacted) {
                    redactPref.setChecked(isRedacted);
                }
            }
            com.zygisk_enc.notivault.widget.NotificationFeedService.invalidateWidgetDecryptedCaches();
            com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(requireContext());
        }
    }

    private void updateProfileSwitcherSummary() {
        if (getContext() == null) return;
        Preference pref = findPreference("profile_switcher_modes");
        if (pref == null) return;
        boolean hasMultiProfile = com.zygisk_enc.notivault.util.ProfileUtil.hasWorkProfile(requireContext());
        pref.setVisible(hasMultiProfile);
        if (!hasMultiProfile) return;

        java.util.List<Integer> enabled = PreferenceUtil.getEnabledProfileSwitchModes(requireContext());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < enabled.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(com.zygisk_enc.notivault.util.ProfileUtil.getProfileModeCompactTag(
                    requireContext(), enabled.get(i)));
        }
        pref.setSummary(sb.toString());
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
