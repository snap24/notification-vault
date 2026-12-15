package com.zygisk_enc.notivault.util;

import android.app.Dialog;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.zygisk_enc.notivault.BaseActivity;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.database.AppDatabase;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class AutoDeleteDialogHelper {

    public static class AppItem {
        public String packageName;
        public String appName;
        public boolean isSystem;
        public boolean isWorkProfile;
        public int userId = 0;
    }

    public static void showUnifiedAutoDeleteDialog(Context context, Runnable onDismiss) {
        final List<AppItem> userList = new ArrayList<>();
        final List<AppItem> systemList = new ArrayList<>();
        final List<AppItem> workList = new ArrayList<>();
        final UnifiedAutoDeleteAdapter[] adapterHolder = new UnifiedAutoDeleteAdapter[1];
        final AlertDialog[] dialogHolder = new AlertDialog[1];

        InstalledAppsRepository.getInstance(context).loadApps(snapshot -> {
            userList.clear();
            for (InstalledAppsRepository.InstalledAppEntry entry : snapshot.personalUserApps) {
                AppItem item = new AppItem();
                item.packageName = entry.packageName;
                item.appName = entry.appName;
                item.isSystem = false;
                item.userId = entry.userId;
                userList.add(item);
            }
            systemList.clear();
            for (InstalledAppsRepository.InstalledAppEntry entry : snapshot.personalSystemApps) {
                AppItem item = new AppItem();
                item.packageName = entry.packageName;
                item.appName = entry.appName;
                item.isSystem = true;
                item.userId = entry.userId;
                systemList.add(item);
            }
            workList.clear();
            for (InstalledAppsRepository.InstalledAppEntry entry : snapshot.workApps) {
                AppItem item = new AppItem();
                item.packageName = entry.packageName;
                item.appName = entry.appName;
                item.isSystem = entry.isSystem;
                item.isWorkProfile = true;
                item.userId = entry.userId;
                workList.add(item);
            }

            if (dialogHolder[0] != null) {
                if (dialogHolder[0].isShowing() && adapterHolder[0] != null) {
                    adapterHolder[0].refreshDisplayList();
                    adapterHolder[0].notifyDataSetChanged();
                }
                return;
            }

            View dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_unified_auto_delete, null);

            TextView tvGlobalDesc = dialogView.findViewById(R.id.tv_global_status_desc);
            ChipGroup chipGroupGlobal = dialogView.findViewById(R.id.chip_group_global_days);
            TextInputEditText etSearch = dialogView.findViewById(R.id.et_search_apps);
            ChipGroup chipGroupFilters = dialogView.findViewById(R.id.chip_group_filters);
            RecyclerView rvApps = dialogView.findViewById(R.id.rv_apps_list);

            final int[] workingGlobalDays = new int[]{PreferenceUtil.getGlobalAutoDeleteDays(context)};
            final Map<String, Integer> workingAppRules = new HashMap<>(PreferenceUtil.getAppAutoDeleteRules(context));

            updateGlobalChips(dialogView, workingGlobalDays[0], tvGlobalDesc);

            rvApps.setLayoutManager(new LinearLayoutManager(context));
            UnifiedAutoDeleteAdapter adapter = new UnifiedAutoDeleteAdapter(
                    context, userList, systemList, workList, workingAppRules, () -> workingGlobalDays[0]);
            adapterHolder[0] = adapter;
            rvApps.setAdapter(adapter);

            chipGroupGlobal.setOnCheckedStateChangeListener((group, checkedIds) -> {
                if (checkedIds.isEmpty()) return;
                int checkedId = checkedIds.get(0);
                int newDays = workingGlobalDays[0];

                if (checkedId == R.id.chip_global_never) newDays = 0;
                else if (checkedId == R.id.chip_global_1d) newDays = 1;
                else if (checkedId == R.id.chip_global_2d) newDays = 2;
                else if (checkedId == R.id.chip_global_3d) newDays = 3;
                else if (checkedId == R.id.chip_global_7d) newDays = 7;
                else if (checkedId == R.id.chip_global_14d) newDays = 14;
                else if (checkedId == R.id.chip_global_30d) newDays = 30;
                else if (checkedId == R.id.chip_global_60d) newDays = 60;
                else if (checkedId == R.id.chip_global_90d) newDays = 90;
                else if (checkedId == R.id.chip_global_custom) {
                    showCustomDaysDialog(context, workingGlobalDays[0], days -> {
                        workingGlobalDays[0] = days;
                        updateGlobalChips(dialogView, days, tvGlobalDesc);
                        adapter.notifyDataSetChanged();
                    });
                    return;
                }

                workingGlobalDays[0] = newDays;
                updateGlobalDesc(context, newDays, tvGlobalDesc);
                adapter.notifyDataSetChanged();
            });

            chipGroupFilters.setOnCheckedStateChangeListener((group, checkedIds) -> {
                if (checkedIds.contains(R.id.chip_customized)) {
                    adapter.setFilterMode(UnifiedAutoDeleteAdapter.MODE_CUSTOMIZED);
                } else if (checkedIds.contains(R.id.chip_system)) {
                    adapter.setFilterMode(UnifiedAutoDeleteAdapter.MODE_SYSTEM);
                } else if (checkedIds.contains(R.id.chip_all)) {
                    adapter.setFilterMode(UnifiedAutoDeleteAdapter.MODE_ALL);
                } else {
                    adapter.setFilterMode(UnifiedAutoDeleteAdapter.MODE_USER);
                }
            });

            etSearch.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    adapter.setSearchQuery(s != null ? s.toString() : "");
                }
                @Override
                public void afterTextChanged(Editable s) {}
            });

            AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.dialog_unified_auto_delete_title)
                    .setView(dialogView)
                    .setPositiveButton(R.string.save, (d, which) -> {
                        PreferenceUtil.setGlobalAutoDeleteDays(context, workingGlobalDays[0]);
                        PreferenceUtil.setAppAutoDeleteRules(context, workingAppRules);
                        if (onDismiss != null) onDismiss.run();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .create();

            dialogHolder[0] = dialog;
            com.zygisk_enc.notivault.BaseActivity.showDialog(context, dialog);
        });
    }

    private static void updateGlobalChips(View root, int days, TextView tvDesc) {
        ChipGroup group = root.findViewById(R.id.chip_group_global_days);
        group.clearCheck();
        if (days == 0) group.check(R.id.chip_global_never);
        else if (days == 1) group.check(R.id.chip_global_1d);
        else if (days == 2) group.check(R.id.chip_global_2d);
        else if (days == 3) group.check(R.id.chip_global_3d);
        else if (days == 7) group.check(R.id.chip_global_7d);
        else if (days == 14) group.check(R.id.chip_global_14d);
        else if (days == 30) group.check(R.id.chip_global_30d);
        else if (days == 60) group.check(R.id.chip_global_60d);
        else if (days == 90) group.check(R.id.chip_global_90d);
        else {
            Chip customChip = root.findViewById(R.id.chip_global_custom);
            customChip.setText(days + "d");
            group.check(R.id.chip_global_custom);
        }
        updateGlobalDesc(root.getContext(), days, tvDesc);
    }

    private static void updateGlobalDesc(Context context, int days, TextView tvDesc) {
        if (tvDesc == null || context == null) return;
        if (days == 0) {
            tvDesc.setText(R.string.auto_delete_global_disabled);
        } else if (days == 1) {
            tvDesc.setText(R.string.auto_delete_default_1_day);
        } else {
            tvDesc.setText(context.getString(R.string.auto_delete_default_x_days, days));
        }
    }

    public static void showCustomDaysDialog(Context context, int currentVal, CustomDaysCallback callback) {
        final int[] workingDays = new int[]{Math.max(0, currentVal)};

        View dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_custom_auto_delete_days, null);
        TextInputEditText etDays = dialogView.findViewById(R.id.et_custom_days);
        View cardMinus = dialogView.findViewById(R.id.card_minus_days);
        View cardPlus = dialogView.findViewById(R.id.card_plus_days);
        TextView tvSummary = dialogView.findViewById(R.id.tv_retention_live_summary);
        View btnClose = dialogView.findViewById(R.id.btn_custom_days_close);
        View btnCancel = dialogView.findViewById(R.id.btn_custom_days_cancel);
        View btnSave = dialogView.findViewById(R.id.btn_custom_days_save);

        int[][] presetMappings = new int[][]{
                {R.id.chip_preset_never, 0},
                {R.id.chip_preset_1, 1},
                {R.id.chip_preset_3, 3},
                {R.id.chip_preset_7, 7},
                {R.id.chip_preset_14, 14},
                {R.id.chip_preset_30, 30},
                {R.id.chip_preset_90, 90},
                {R.id.chip_preset_180, 180},
                {R.id.chip_preset_365, 365}
        };

        int pillTonalBg = MaterialColors.getColor(context, R.attr.glassSurfaceTonal, Color.TRANSPARENT);
        int pillTonalStroke = MaterialColors.getColor(context, R.attr.glassStrokeTonal, Color.GRAY);
        int pillDefaultBg = MaterialColors.getColor(context, R.attr.glassPillFill, Color.TRANSPARENT);
        int pillDefaultStroke = MaterialColors.getColor(context, R.attr.glassStroke, Color.GRAY);
        int colorPrimary = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimary, Color.BLUE);
        int colorOnSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.BLACK);

        etDays.setText(String.valueOf(workingDays[0]));
        if (etDays.getText() != null) {
            etDays.setSelection(etDays.getText().length());
        }

        Runnable updateSummaryAndPresets = () -> {
            int val = parseDays(etDays.getText());
            if (tvSummary != null) {
                if (val == 0) {
                    tvSummary.setText(context.getString(R.string.retention_never_delete));
                } else if (val == 1) {
                    tvSummary.setText(context.getString(R.string.toast_auto_delete_set_1_day));
                } else {
                    tvSummary.setText(context.getString(R.string.toast_auto_delete_set_x_days, val));
                }
            }
            for (int[] mapping : presetMappings) {
                Chip presetChip = dialogView.findViewById(mapping[0]);
                if (presetChip != null) {
                    boolean active = val == mapping[1];
                    presetChip.setChipBackgroundColor(ColorStateList.valueOf(active ? pillTonalBg : pillDefaultBg));
                    presetChip.setChipStrokeColor(ColorStateList.valueOf(active ? pillTonalStroke : pillDefaultStroke));
                    presetChip.setTextColor(active ? colorPrimary : colorOnSurface);
                }
            }
        };

        updateSummaryAndPresets.run();

        etDays.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateSummaryAndPresets.run();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        View.OnClickListener minusListener = v -> {
            int val = parseDays(etDays.getText());
            if (val > 0) {
                val--;
                workingDays[0] = val;
                etDays.setText(String.valueOf(val));
                if (etDays.getText() != null) etDays.setSelection(etDays.getText().length());
            }
        };

        View.OnClickListener plusListener = v -> {
            int val = parseDays(etDays.getText());
            if (val < 9999) {
                val++;
                workingDays[0] = val;
                etDays.setText(String.valueOf(val));
                if (etDays.getText() != null) etDays.setSelection(etDays.getText().length());
            }
        };

        if (cardMinus != null) cardMinus.setOnClickListener(minusListener);
        View btnMinus = dialogView.findViewById(R.id.btn_minus_days);
        if (btnMinus != null) btnMinus.setOnClickListener(minusListener);

        if (cardPlus != null) cardPlus.setOnClickListener(plusListener);
        View btnPlus = dialogView.findViewById(R.id.btn_plus_days);
        if (btnPlus != null) btnPlus.setOnClickListener(plusListener);

        for (int[] mapping : presetMappings) {
            View chip = dialogView.findViewById(mapping[0]);
            if (chip != null) {
                final int daysVal = mapping[1];
                chip.setOnClickListener(v -> {
                    workingDays[0] = daysVal;
                    etDays.setText(String.valueOf(daysVal));
                    if (etDays.getText() != null) etDays.setSelection(etDays.getText().length());
                });
            }
        }

        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(dialogView);

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            dialog.getWindow().setDimAmount(0.48f);
            int width = (int) (context.getResources().getDisplayMetrics().widthPixels * 0.92f);
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                WindowManager.LayoutParams lp = dialog.getWindow().getAttributes();
                lp.setBlurBehindRadius(32);
                dialog.getWindow().setAttributes(lp);
            }
        }

        if (btnClose != null) btnClose.setOnClickListener(v -> dialog.dismiss());
        if (btnCancel != null) btnCancel.setOnClickListener(v -> dialog.dismiss());
        if (btnSave != null) {
            btnSave.setOnClickListener(v -> {
                int days = parseDays(etDays.getText());
                dialog.dismiss();
                if (callback != null) callback.onSelected(days);
            });
        }

        BaseActivity.showDialog(context, dialog);
    }

    public interface CustomDaysCallback {
        void onSelected(int days);
    }

    public interface AppRuleCallback {
        void onSelected(Integer ruleDays);
    }

    public static void showGlobalRetentionSheet(Context context, int globalDays, CustomDaysCallback onSelected) {
        List<RuleOptionItem> options = new ArrayList<>();
        options.add(new RuleOptionItem(0, context.getString(R.string.never), "Never delete notifications automatically", globalDays == 0));
        options.add(new RuleOptionItem(1, "1 Day", "Delete notifications older than 24 hours", globalDays == 1));
        options.add(new RuleOptionItem(3, "3 Days", "Delete notifications older than 3 days", globalDays == 3));
        options.add(new RuleOptionItem(7, "7 Days (Recommended)", "Delete notifications older than 1 week", globalDays == 7));
        options.add(new RuleOptionItem(14, "14 Days", "Delete notifications older than 2 weeks", globalDays == 14));
        options.add(new RuleOptionItem(30, "30 Days", "Delete notifications older than 1 month", globalDays == 30));
        options.add(new RuleOptionItem(90, "90 Days", "Delete notifications older than 3 months", globalDays == 90));
        boolean isCustom = globalDays > 0 && globalDays != 1 && globalDays != 3 && globalDays != 7
                && globalDays != 14 && globalDays != 30 && globalDays != 90;
        String customTitle = isCustom ? globalDays + " Days (Custom)" : context.getString(R.string.retention_custom_days);
        options.add(new RuleOptionItem(999, customTitle, "Specify custom retention duration in days", isCustom));

        showRetentionSheet(
                context,
                null,
                0,
                context.getString(R.string.global_auto_delete_section),
                context.getString(R.string.global_auto_delete_section_desc),
                options,
                selected -> {
                    if (selected.id == 999) {
                        showCustomDaysDialog(context, globalDays, onSelected);
                    } else if (onSelected != null) {
                        onSelected.onSelected(selected.id);
                    }
                }
        );
    }

    public static void showAppRetentionSheet(Context context, String packageName, String appName,
                                             String subtitle, int globalDays, Integer currentRule,
                                             AppRuleCallback onSelected) {
        showAppRetentionSheet(context, packageName, 0, appName, subtitle, globalDays, currentRule, onSelected);
    }

    public static void showAppRetentionSheet(Context context, String packageName, int userId, String appName,
                                             String subtitle, int globalDays, Integer currentRule,
                                             AppRuleCallback onSelected) {
        String globalLabel = globalDays == 0 ? context.getString(R.string.chip_rule_never_delete) : globalDays + "d";
        List<RuleOptionItem> options = new ArrayList<>();
        options.add(new RuleOptionItem(0, context.getString(R.string.retention_use_global_default, globalLabel), "Follows global system retention policy", currentRule == null));
        options.add(new RuleOptionItem(1, context.getString(R.string.retention_after_1_day_otp), "Delete daily, best for verification codes", currentRule != null && currentRule == 1));
        options.add(new RuleOptionItem(3, context.getString(R.string.retention_after_x_days, 3), "Delete notifications older than 3 days", currentRule != null && currentRule == 3));
        options.add(new RuleOptionItem(7, context.getString(R.string.retention_after_x_days, 7), "Delete notifications older than 1 week", currentRule != null && currentRule == 7));
        options.add(new RuleOptionItem(14, context.getString(R.string.retention_after_x_days, 14), "Delete notifications older than 2 weeks", currentRule != null && currentRule == 14));
        options.add(new RuleOptionItem(30, context.getString(R.string.retention_after_x_days, 30), "Delete notifications older than 1 month", currentRule != null && currentRule == 30));
        options.add(new RuleOptionItem(-1, context.getString(R.string.retention_never_delete), "Protect all notifications from auto-deletion", currentRule != null && currentRule == -1));
        boolean isCustom = currentRule != null && currentRule > 0 && currentRule != 1 && currentRule != 3
                && currentRule != 7 && currentRule != 14 && currentRule != 30;
        String customTitle = isCustom ? context.getString(R.string.retention_after_x_days, currentRule) + " (Custom)" : context.getString(R.string.retention_custom_days);
        options.add(new RuleOptionItem(999, customTitle, "Specify custom retention duration in days", isCustom));

        showRetentionSheet(
                context,
                packageName,
                userId,
                appName,
                subtitle,
                options,
                selected -> {
                    if (selected.id == 0) {
                        if (onSelected != null) onSelected.onSelected(null);
                    } else if (selected.id == 999) {
                        int currentCustom = (currentRule != null && currentRule > 0) ? currentRule : 7;
                        showCustomDaysDialog(context, currentCustom, days -> {
                            int saveVal = days <= 0 ? -1 : days;
                            if (onSelected != null) onSelected.onSelected(saveVal);
                        });
                    } else if (onSelected != null) {
                        onSelected.onSelected(selected.id);
                    }
                }
        );
    }

    private static void showRetentionSheet(Context context, String packageName, int userId, String title,
                                           String subtitle, List<RuleOptionItem> options,
                                           RuleOptionAdapter.OnOptionSelectedListener listener) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View sheetView = LayoutInflater.from(context).inflate(R.layout.bottom_sheet_app_rule_selector, null);
        dialog.setContentView(sheetView);

        ImageView ivIcon = sheetView.findViewById(R.id.bs_iv_app_icon);
        TextView tvName = sheetView.findViewById(R.id.bs_tv_app_name);
        TextView tvSubtitle = sheetView.findViewById(R.id.bs_tv_package_name);
        ImageButton btnClose = sheetView.findViewById(R.id.bs_btn_close);
        RecyclerView rvOptions = sheetView.findViewById(R.id.bs_rv_rule_options);

        tvName.setText(title);
        tvSubtitle.setText(subtitle);
        if (packageName != null && !packageName.isEmpty()) {
            ivIcon.setVisibility(View.VISIBLE);
            AppIconLoader.getInstance(context).loadInto(
                    ivIcon, packageName, userId, android.R.drawable.sym_def_app_icon);
        } else {
            ivIcon.setVisibility(View.GONE);
        }
        if (btnClose != null) {
            btnClose.setOnClickListener(v -> dialog.dismiss());
        }

        RuleOptionAdapter optionAdapter = new RuleOptionAdapter(options, selectedOption -> {
            dialog.dismiss();
            if (listener != null) listener.onSelected(selectedOption);
        });
        rvOptions.setLayoutManager(new LinearLayoutManager(context));
        rvOptions.setAdapter(optionAdapter);

        BaseActivity.applyGlassBottomSheetWindow(dialog);
        dialog.setOnShowListener(d -> {
            BaseActivity.styleShownBottomSheet(dialog);
            View sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) {
                BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(sheet);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setSkipCollapsed(true);
            }
        });
        BaseActivity.showDialog(context, dialog);
    }

    public static void bindRetentionBadge(Context context, MaterialCardView cardRuleBadge,
                                          TextView tvRuleLabel, Integer rule, int globalDays) {
        String globalLabel = globalDays == 0 ? context.getString(R.string.chip_rule_never_delete) : globalDays + "d";

        int badgeTonal = MaterialColors.getColor(context, R.attr.glassSurfaceTonal, Color.TRANSPARENT);
        int badgeTonalStroke = MaterialColors.getColor(context, R.attr.glassStrokeTonal, Color.GRAY);
        int primaryColor = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimary, Color.BLUE);
        int badgeDefault = MaterialColors.getColor(context, R.attr.glassPillFill, Color.TRANSPARENT);
        int badgeDefaultStroke = MaterialColors.getColor(context, R.attr.glassStroke, Color.GRAY);
        int onSurfaceVariant = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);

        if (rule == null) {
            tvRuleLabel.setText(context.getString(R.string.chip_rule_global_format, globalLabel));
            cardRuleBadge.setCardBackgroundColor(badgeDefault);
            cardRuleBadge.setStrokeColor(badgeDefaultStroke);
            tvRuleLabel.setTextColor(onSurfaceVariant);
        } else if (rule == -1) {
            tvRuleLabel.setText(R.string.chip_rule_never_delete);
            cardRuleBadge.setCardBackgroundColor(badgeTonal);
            cardRuleBadge.setStrokeColor(badgeTonalStroke);
            tvRuleLabel.setTextColor(primaryColor);
        } else {
            tvRuleLabel.setText(rule == 1 ? context.getString(R.string.retention_after_1_day) : context.getString(R.string.retention_after_x_days, rule));
            cardRuleBadge.setCardBackgroundColor(badgeTonal);
            cardRuleBadge.setStrokeColor(badgeTonalStroke);
            tvRuleLabel.setTextColor(primaryColor);
        }
    }

    private static int parseDays(CharSequence text) {
        if (text == null) return 0;
        try {
            return Math.max(0, Integer.parseInt(text.toString().trim()));
        } catch (Exception e) {
            return 0;
        }
    }

    public static void executeAutoDelete(Context context, AppDatabase db) {
        long now = System.currentTimeMillis();
        int globalDays = PreferenceUtil.getGlobalAutoDeleteDays(context);
        Map<String, Integer> appRules = PreferenceUtil.getAppAutoDeleteRules(context);

        // 1. Process specific per-app / per-profile overrides
        List<String> customizedRuleKeys = new ArrayList<>(appRules.keySet());
        for (Map.Entry<String, Integer> entry : appRules.entrySet()) {
            String ruleKey = entry.getKey();
            int days = entry.getValue();
            if (days > 0) {
                String pkg = PreferenceUtil.extractPackageFromRuleKey(ruleKey);
                int userId = PreferenceUtil.extractUserIdFromRuleKey(ruleKey);
                long cutoff = now - (days * 24L * 60L * 60L * 1000L);
                List<String> imagePaths = db.notificationDao().getOldImagePathsForPackageAndUser(cutoff, pkg, userId);
                if (imagePaths != null) {
                    for (String p : imagePaths) deleteFile(p);
                }
                db.notificationDao().deleteOlderThanForPackageAndUser(cutoff, pkg, userId);
            }
            // If days == -1 (Never), no deletion is performed for this package/profile!
        }

        // 2. Process global default for all non-customized apps/profiles
        if (globalDays > 0) {
            long globalCutoff = now - (globalDays * 24L * 60L * 60L * 1000L);
            if (!customizedRuleKeys.isEmpty()) {
                if (customizedRuleKeys.size() <= 900) {
                    List<String> imagePaths = db.notificationDao().getOldImagePathsExcludingRuleKeys(globalCutoff, customizedRuleKeys);
                    if (imagePaths != null) {
                        for (String p : imagePaths) deleteFile(p);
                    }
                    db.notificationDao().deleteOlderThanExcludingRuleKeys(globalCutoff, customizedRuleKeys);
                } else {
                    java.util.Set<String> excludedSet = new java.util.HashSet<>(customizedRuleKeys);
                    List<com.zygisk_enc.notivault.database.NotificationDao.AutoDeleteCandidate> candidates =
                            db.notificationDao().getAutoDeleteCandidatesSync(globalCutoff);
                    if (candidates != null && !candidates.isEmpty()) {
                        List<Long> idsToDelete = new ArrayList<>();
                        for (com.zygisk_enc.notivault.database.NotificationDao.AutoDeleteCandidate c : candidates) {
                            String ruleKey = PreferenceUtil.makeAutoDeleteRuleKey(
                                    c.packageName != null ? c.packageName : "", c.userId);
                            if (!excludedSet.contains(ruleKey)) {
                                if (c.imagePath != null) {
                                    deleteFile(c.imagePath);
                                }
                                idsToDelete.add(c.id);
                            }
                        }
                        for (int i = 0; i < idsToDelete.size(); i += 500) {
                            int end = Math.min(i + 500, idsToDelete.size());
                            db.notificationDao().deleteByIds(idsToDelete.subList(i, end));
                        }
                    }
                }
            } else {
                List<String> imagePaths = db.notificationDao().getOldImagePaths(globalCutoff);
                if (imagePaths != null) {
                    for (String p : imagePaths) deleteFile(p);
                }
                db.notificationDao().deleteOlderThan(globalCutoff);
            }
        }

        PreferenceUtil.setLastAutoDeleteTime(context, now);
    }

    private static void deleteFile(String imagePath) {
        if (imagePath != null && !imagePath.isEmpty()) {
            String[] paths = imagePath.split("\\|");
            for (String p : paths) {
                if (p != null && !p.trim().isEmpty()) {
                    File file = new File(p.trim());
                    if (file.exists()) file.delete();
                }
            }
        }
    }

    public interface GlobalDaysProvider {
        int getGlobalDays();
    }

    static class UnifiedAutoDeleteAdapter extends RecyclerView.Adapter<UnifiedAutoDeleteAdapter.ViewHolder> {

        public static final int MODE_USER = 0;
        public static final int MODE_CUSTOMIZED = 1;
        public static final int MODE_SYSTEM = 2;
        public static final int MODE_ALL = 3;

        private final Context context;
        private final PackageManager pm;
        private final List<AppItem> userApps;
        private final List<AppItem> systemApps;
        private final List<AppItem> workApps;
        private final Map<String, Integer> appRules;
        private final GlobalDaysProvider globalDaysProvider;
        private final List<AppItem> displayList = new ArrayList<>();
        private int filterMode = MODE_USER;
        private String searchQuery = "";

        UnifiedAutoDeleteAdapter(Context context, List<AppItem> userApps, List<AppItem> systemApps,
                                 List<AppItem> workApps, Map<String, Integer> appRules,
                                 GlobalDaysProvider globalDaysProvider) {
            this.context = context;
            this.pm = context.getPackageManager();
            this.userApps = userApps;
            this.systemApps = systemApps;
            this.workApps = workApps;
            this.appRules = appRules;
            this.globalDaysProvider = globalDaysProvider;
            refreshDisplayList();
        }

        void setFilterMode(int mode) {
            this.filterMode = mode;
            refreshDisplayList();
            notifyDataSetChanged();
        }

        void setSearchQuery(String query) {
            this.searchQuery = query != null ? query.trim().toLowerCase(java.util.Locale.getDefault()) : "";
            refreshDisplayList();
            notifyDataSetChanged();
        }

        private void refreshDisplayList() {
            displayList.clear();
            List<AppItem> source = new ArrayList<>();
            if (filterMode == MODE_USER) {
                source.addAll(userApps);
            } else if (filterMode == MODE_CUSTOMIZED) {
                for (AppItem item : userApps) {
                    if (appRules.containsKey(PreferenceUtil.makeAutoDeleteRuleKey(item.packageName, item.userId))) {
                        source.add(item);
                    }
                }
                for (AppItem item : systemApps) {
                    if (appRules.containsKey(PreferenceUtil.makeAutoDeleteRuleKey(item.packageName, item.userId))) {
                        source.add(item);
                    }
                }
                for (AppItem item : workApps) {
                    if (appRules.containsKey(PreferenceUtil.makeAutoDeleteRuleKey(item.packageName, item.userId))) {
                        source.add(item);
                    }
                }
                source.sort((a, b) -> {
                    int cmp = a.appName.compareToIgnoreCase(b.appName);
                    return cmp != 0 ? cmp : Boolean.compare(a.isWorkProfile, b.isWorkProfile);
                });
            } else if (filterMode == MODE_SYSTEM) {
                source.addAll(systemApps);
            } else {
                source.addAll(userApps);
                source.addAll(systemApps);
                source.addAll(workApps);
                source.sort((a, b) -> {
                    int cmp = a.appName.compareToIgnoreCase(b.appName);
                    return cmp != 0 ? cmp : Boolean.compare(a.isWorkProfile, b.isWorkProfile);
                });
            }

            if (searchQuery.isEmpty()) {
                displayList.addAll(source);
            } else {
                java.util.Locale locale = java.util.Locale.getDefault();
                for (AppItem item : source) {
                    if (item.appName.toLowerCase(locale).contains(searchQuery) || item.packageName.toLowerCase(locale).contains(searchQuery)) {
                        displayList.add(item);
                    }
                }
            }
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_unified_auto_delete_app, parent, false);
            return new ViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            AppItem item = displayList.get(position);
            holder.tvAppName.setText(item.appName);
            if (holder.tvWorkBadge != null) {
                holder.tvWorkBadge.setVisibility(item.isWorkProfile ? View.VISIBLE : View.GONE);
            }
            holder.tvSystemBadge.setVisibility(item.isSystem && !item.isWorkProfile && filterMode != MODE_SYSTEM ? View.VISIBLE : View.GONE);

            String ruleKey = PreferenceUtil.makeAutoDeleteRuleKey(item.packageName, item.userId);
            Integer rule = appRules.get(ruleKey);
            bindRetentionBadge(context, holder.cardRuleBadge, holder.tvRuleLabel, rule, globalDaysProvider.getGlobalDays());

            holder.itemView.setOnClickListener(v -> showAppRetentionSheet(
                    context,
                    item.packageName,
                    item.userId,
                    item.appName,
                    item.packageName + " • " + context.getString(
                            item.isWorkProfile ? R.string.badge_work : (item.isSystem ? R.string.badge_system : R.string.filter_user_apps)),
                    globalDaysProvider.getGlobalDays(),
                    appRules.get(ruleKey),
                    newRule -> {
                        if (newRule == null) {
                            appRules.remove(ruleKey);
                        } else {
                            appRules.put(ruleKey, newRule);
                        }
                        notifyDataSetChanged();
                    }
            ));

            AppIconLoader.getInstance(context).loadInto(
                    holder.ivAppIcon, item.packageName, item.userId, android.R.drawable.sym_def_app_icon);
        }

        @Override
        public int getItemCount() {
            return displayList.size();
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            final MaterialCardView cardAppItem;
            final ImageView ivAppIcon;
            final TextView tvAppName;
            final TextView tvWorkBadge;
            final TextView tvSystemBadge;
            final MaterialCardView cardRuleBadge;
            final TextView tvRuleLabel;

            ViewHolder(@NonNull View itemView) {
                super(itemView);
                cardAppItem = itemView.findViewById(R.id.card_app_item);
                ivAppIcon = itemView.findViewById(R.id.iv_app_icon);
                tvAppName = itemView.findViewById(R.id.tv_app_name);
                tvWorkBadge = itemView.findViewById(R.id.tv_work_badge);
                tvSystemBadge = itemView.findViewById(R.id.tv_system_badge);
                cardRuleBadge = itemView.findViewById(R.id.card_rule_badge);
                tvRuleLabel = itemView.findViewById(R.id.tv_rule_label);
            }
        }
    }

    public static class RuleOptionItem {
        public final int id;
        public final String title;
        public final String subtitle;
        public final boolean isSelected;

        public RuleOptionItem(int id, String title, String subtitle, boolean isSelected) {
            this.id = id;
            this.title = title;
            this.subtitle = subtitle;
            this.isSelected = isSelected;
        }
    }

    public static class RuleOptionAdapter extends RecyclerView.Adapter<RuleOptionAdapter.ViewHolder> {
        private final List<RuleOptionItem> items;
        private final OnOptionSelectedListener listener;

        public interface OnOptionSelectedListener {
            void onSelected(RuleOptionItem item);
        }

        public RuleOptionAdapter(List<RuleOptionItem> items, OnOptionSelectedListener listener) {
            this.items = items;
            this.listener = listener;
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_retention_rule_option, parent, false);
            return new ViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            RuleOptionItem item = items.get(position);
            holder.tvTitle.setText(item.title);
            holder.tvSubtitle.setText(item.subtitle);

            Context context = holder.itemView.getContext();
            float density = context.getResources().getDisplayMetrics().density;
            int colorPrimary = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimary, Color.BLUE);
            int colorOnSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.BLACK);

            if (item.isSelected) {
                holder.cardOption.setCardBackgroundColor(MaterialColors.getColor(context, R.attr.glassSurfaceTonal, Color.TRANSPARENT));
                holder.cardOption.setStrokeColor(MaterialColors.getColor(context, R.attr.glassStrokeTonal, Color.GRAY));
                holder.cardOption.setStrokeWidth(Math.round(1.5f * density));
                holder.tvTitle.setTextColor(colorPrimary);
                holder.tvSelectedBadge.setVisibility(View.VISIBLE);
            } else {
                holder.cardOption.setCardBackgroundColor(MaterialColors.getColor(context, R.attr.glassSurface, Color.TRANSPARENT));
                holder.cardOption.setStrokeColor(MaterialColors.getColor(context, R.attr.glassStroke, Color.GRAY));
                holder.cardOption.setStrokeWidth(Math.round(1f * density));
                holder.tvTitle.setTextColor(colorOnSurface);
                holder.tvSelectedBadge.setVisibility(View.GONE);
            }

            holder.itemView.setOnClickListener(v -> {
                if (listener != null) listener.onSelected(item);
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            final MaterialCardView cardOption;
            final TextView tvTitle;
            final TextView tvSubtitle;
            final TextView tvSelectedBadge;

            ViewHolder(@NonNull View itemView) {
                super(itemView);
                cardOption = itemView.findViewById(R.id.card_option);
                tvTitle = itemView.findViewById(R.id.tv_option_title);
                tvSubtitle = itemView.findViewById(R.id.tv_option_subtitle);
                tvSelectedBadge = itemView.findViewById(R.id.tv_selected_badge);
            }
        }
    }
}
