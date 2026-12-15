package com.zygisk_enc.notivault.util;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.ImageButton;
import android.widget.CompoundButton;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.LifecycleOwner;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.database.AppRuleEntity;
import com.zygisk_enc.notivault.viewmodel.NotificationViewModel;
import java.util.List;

public class RuleDialogHelper {

    public interface RuleSaveCallback {
        void onSaved(AppRuleEntity newRule);
    }

    /**
     * Binds the shared quick-insert metadata chips so tapping a chip inserts
     * the corresponding {@code field:value} token into the focused rule input.
     */
    public static void bindMetadataFilterChips(
            @NonNull View root,
            @NonNull TextInputEditText tietBlockKeywords,
            @NonNull TextInputEditText tietAllowKeywords) {
        ViewGroup chipGroup = root.findViewById(R.id.chip_group_metadata_tokens);
        if (chipGroup == null) return;
        for (int i = 0; i < chipGroup.getChildCount(); i++) {
            View child = chipGroup.getChildAt(i);
            Object tagObj = child.getTag();
            if (!(tagObj instanceof String)) continue;
            final String token = (String) tagObj;
            child.setOnClickListener(v -> {
                TextInputEditText target = tietAllowKeywords.hasFocus()
                        ? tietAllowKeywords
                        : tietBlockKeywords;
                if (!target.isEnabled()) return;
                String current = target.getText() != null ? target.getText().toString() : "";
                String updated = AppRuleDecision.appendRuleToken(current, token);
                target.setText(updated);
                target.requestFocus();
                if (target.getText() != null) {
                    target.setSelection(target.getText().length());
                }
            });
        }
    }

    /**
     * Enables or disables all quick-insert metadata filter chips in unison.
     */
    public static void setMetadataFilterChipsEnabled(@NonNull View root, boolean enabled) {
        View container = root.findViewById(R.id.layout_metadata_chips);
        if (container != null) {
            container.setAlpha(enabled ? 1f : 0.45f);
        }
        ViewGroup chipGroup = root.findViewById(R.id.chip_group_metadata_tokens);
        if (chipGroup == null) return;
        for (int i = 0; i < chipGroup.getChildCount(); i++) {
            chipGroup.getChildAt(i).setEnabled(enabled);
        }
    }

    public static void showRuleDialog(Context context, LifecycleOwner lifecycleOwner, String packageName, String appName, NotificationViewModel viewModel, RuleSaveCallback callback) {
        AppExecutor.execute(() -> {
            com.zygisk_enc.notivault.database.AppDatabase db = com.zygisk_enc.notivault.database.AppDatabase.getInstance(context);
            AppRuleEntity existingRule = db.appRuleDao().getRuleSync(packageName);
            
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                View view = LayoutInflater.from(context).inflate(R.layout.dialog_app_rule, null);
                MaterialSwitch switchBlockAll = view.findViewById(R.id.switch_block_all);
                TextInputLayout tilBlockKeywords = view.findViewById(R.id.til_block_keywords);
                TextInputEditText tietBlockKeywords = view.findViewById(R.id.tiet_block_keywords);
                TextInputLayout tilAllowKeywords = view.findViewById(R.id.til_allow_keywords);
                TextInputEditText tietAllowKeywords = view.findViewById(R.id.tiet_allow_keywords);

                if (existingRule != null) {
                    switchBlockAll.setChecked(existingRule.isRuleEnabled);
                    tietBlockKeywords.setText(existingRule.blockKeywords);
                    tietAllowKeywords.setText(existingRule.allowKeywords);
                    
                    tilBlockKeywords.setEnabled(existingRule.isRuleEnabled);
                    tietBlockKeywords.setEnabled(existingRule.isRuleEnabled);
                    tilAllowKeywords.setEnabled(existingRule.isRuleEnabled);
                    tietAllowKeywords.setEnabled(existingRule.isRuleEnabled);
                    setMetadataFilterChipsEnabled(view, existingRule.isRuleEnabled);
                } else {
                    switchBlockAll.setChecked(false);
                    tilBlockKeywords.setEnabled(false);
                    tietBlockKeywords.setEnabled(false);
                    tilAllowKeywords.setEnabled(false);
                    tietAllowKeywords.setEnabled(false);
                    setMetadataFilterChipsEnabled(view, false);
                }

                bindMetadataFilterChips(view, tietBlockKeywords, tietAllowKeywords);

                switchBlockAll.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    tilBlockKeywords.setEnabled(isChecked);
                    tietBlockKeywords.setEnabled(isChecked);
                    tilAllowKeywords.setEnabled(isChecked);
                    tietAllowKeywords.setEnabled(isChecked);
                    setMetadataFilterChipsEnabled(view, isChecked);
                });

                AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                        .setTitle(context.getString(R.string.dialog_rule_title, appName))
                        .setView(view)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.dialog_rule_save, null)
                        .setNeutralButton(R.string.dialog_rule_delete, null)
                        .create();

                dialog.setOnShowListener(d -> {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                        boolean isRuleEnabled = switchBlockAll.isChecked();
                        String blockKeywords = tietBlockKeywords.getText() != null ? tietBlockKeywords.getText().toString().trim() : "";
                        String allowKeywords = tietAllowKeywords.getText() != null ? tietAllowKeywords.getText().toString().trim() : "";

                        boolean preserveBlockAll = existingRule != null && existingRule.blockAll;
                        AppRuleEntity newRule = new AppRuleEntity(packageName, appName, preserveBlockAll, blockKeywords, allowKeywords, isRuleEnabled);
                        viewModel.insertRule(newRule);
                        Toast.makeText(context, R.string.rule_saved, Toast.LENGTH_SHORT).show();
                        if (callback != null) callback.onSaved(newRule);
                        dialog.dismiss();
                    });

                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                        viewModel.deleteRuleByPackage(packageName);
                        Toast.makeText(context, R.string.rule_deleted, Toast.LENGTH_SHORT).show();
                        if (callback != null) callback.onSaved(null);
                        dialog.dismiss();
                    });
                });

                com.zygisk_enc.notivault.BaseActivity.showDialog(context, dialog);
            });
        });
    }

    public static void showRulesListDialog(Context context, LifecycleOwner lifecycleOwner, NotificationViewModel viewModel) {
        final boolean[] dialogShown = {false};
        InstalledAppsRepository.getInstance(context).loadApps(snapshot -> {
            if (dialogShown[0]) return;
            dialogShown[0] = true;

            AppExecutor.execute(() -> {
                com.zygisk_enc.notivault.database.AppDatabase db = com.zygisk_enc.notivault.database.AppDatabase.getInstance(context);
                List<AppRuleEntity> rules = db.appRuleDao().getAllRulesSync();

                java.util.Map<String, AppRuleEntity> ruleMap = new java.util.HashMap<>();
                if (rules != null) {
                    for (AppRuleEntity r : rules) {
                        ruleMap.put(r.packageName, r);
                    }
                }

                List<AppInfoItem> userAppItems = new java.util.ArrayList<>(snapshot.personalUserApps.size());
                for (InstalledAppsRepository.InstalledAppEntry entry : snapshot.personalUserApps) {
                    userAppItems.add(buildRuleDialogItem(entry, ruleMap.get(entry.packageName)));
                }

                List<AppInfoItem> systemAppItems = new java.util.ArrayList<>(snapshot.personalSystemApps.size());
                for (InstalledAppsRepository.InstalledAppEntry entry : snapshot.personalSystemApps) {
                    systemAppItems.add(buildRuleDialogItem(entry, ruleMap.get(entry.packageName)));
                }

                new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                        showRulesManagerDialog(context, lifecycleOwner, userAppItems, systemAppItems, viewModel));
            });
        });
    }

    private static AppInfoItem buildRuleDialogItem(InstalledAppsRepository.InstalledAppEntry entry, AppRuleEntity rule) {
        AppInfoItem item = new AppInfoItem();
        item.packageName = entry.packageName;
        item.appName = entry.appName;
        item.isSystemApp = entry.isSystem;
        item.rule = rule;
        item.isCaptureEnabled = (rule == null) || !rule.blockAll;
        return item;
    }

    private static void showRulesManagerDialog(Context context, LifecycleOwner lifecycleOwner, 
                                               List<AppInfoItem> userAppItems, 
                                               List<AppInfoItem> systemAppItems, 
                                               NotificationViewModel viewModel) {
        View view = LayoutInflater.from(context).inflate(R.layout.dialog_rules_manager, null);
        RecyclerView rv = view.findViewById(R.id.rv_apps_list);
        TextInputEditText etSearch = view.findViewById(R.id.et_search_apps);
        MaterialSwitch switchToggleAll = view.findViewById(R.id.switch_toggle_all);
        TextView tvToggleAllTitle = view.findViewById(R.id.tv_toggle_all_title);
        TextView tvToggleAllDesc = view.findViewById(R.id.tv_toggle_all_desc);
        
        final boolean[] isShowingSystem = {false};
        final List<AppInfoItem>[] currentListHolder = new List[]{userAppItems};

        CompoundButton.OnCheckedChangeListener toggleAllListener = (btn, isChecked) -> {
            List<AppInfoItem> currentList = currentListHolder[0];
            AppExecutor.execute(() -> {
                com.zygisk_enc.notivault.database.AppDatabase db = com.zygisk_enc.notivault.database.AppDatabase.getInstance(context);
                if (isChecked) {
                    // Enable capture for all apps in current view -> delete block rules
                    for (AppInfoItem item : currentList) {
                        item.isCaptureEnabled = true;
                        if (item.rule != null) {
                            if (item.rule.blockKeywords.isEmpty() && item.rule.allowKeywords.isEmpty()) {
                                db.appRuleDao().deleteByPackage(item.packageName);
                                item.rule = null;
                            } else {
                                item.rule.blockAll = false;
                                db.appRuleDao().insert(item.rule);
                            }
                        }
                    }
                } else {
                    // Disable capture for all apps in current view -> block all
                    for (AppInfoItem item : currentList) {
                        item.isCaptureEnabled = false;
                        if (item.rule == null) {
                            item.rule = new AppRuleEntity(item.packageName, item.appName, true, "", "", true);
                        } else {
                            item.rule.blockAll = true;
                        }
                        db.appRuleDao().insert(item.rule);
                    }
                }
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    RecyclerView.Adapter<?> adapter = rv.getAdapter();
                    if (adapter != null) {
                        adapter.notifyDataSetChanged();
                    }
                });
            });
        };

        RulesAdapter adapter = new RulesAdapter(context, lifecycleOwner, userAppItems, viewModel, () -> {
            updateToggleAllState(switchToggleAll, currentListHolder[0], toggleAllListener);
        });
        
        rv.setLayoutManager(new LinearLayoutManager(context));
        rv.setAdapter(adapter);
        
        etSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.filter(s != null ? s.toString() : "");
            }
            @Override
            public void afterTextChanged(android.text.Editable s) {}
        });

        // Set initial toggle all state
        updateToggleAllState(switchToggleAll, userAppItems, toggleAllListener);

        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.dialog_rules_list_title)
                .setView(view)
                .setNegativeButton(R.string.close, null)
                .setNeutralButton(R.string.filter_system_apps, null)
                .create();

        dialog.setOnShowListener(d -> {
            android.widget.Button neutralBtn = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL);
            if (neutralBtn != null) {
                neutralBtn.setOnClickListener(v -> {
                    isShowingSystem[0] = !isShowingSystem[0];
                    if (isShowingSystem[0]) {
                        currentListHolder[0] = systemAppItems;
                        neutralBtn.setText(R.string.filter_user_apps);
                        dialog.setTitle(R.string.dialog_system_rules_title);
                        if (tvToggleAllTitle != null) tvToggleAllTitle.setText(R.string.capture_all_system_apps);
                        if (tvToggleAllDesc != null) tvToggleAllDesc.setText(R.string.capture_all_system_desc);
                    } else {
                        currentListHolder[0] = userAppItems;
                        neutralBtn.setText(R.string.filter_system_apps);
                        dialog.setTitle(R.string.dialog_rules_list_title);
                        if (tvToggleAllTitle != null) tvToggleAllTitle.setText(R.string.capture_all_user_apps);
                        if (tvToggleAllDesc != null) tvToggleAllDesc.setText(R.string.capture_all_user_desc);
                    }
                    etSearch.setText("");
                    adapter.setList(currentListHolder[0]);
                    updateToggleAllState(switchToggleAll, currentListHolder[0], toggleAllListener);
                });
            }
        });

        com.zygisk_enc.notivault.BaseActivity.showDialog(context, dialog);
    }

    private static void updateToggleAllState(MaterialSwitch switchToggleAll, List<AppInfoItem> appItems, CompoundButton.OnCheckedChangeListener listener) {
        switchToggleAll.setOnCheckedChangeListener(null);
        boolean allEnabled = true;
        for (AppInfoItem item : appItems) {
            if (!item.isCaptureEnabled) {
                allEnabled = false;
                break;
            }
        }
        switchToggleAll.setChecked(allEnabled);
        switchToggleAll.setOnCheckedChangeListener(listener);
    }

    static class AppInfoItem {
        String packageName;
        String appName;
        boolean isCaptureEnabled;
        boolean isSystemApp;
        AppRuleEntity rule;
    }

    static class RulesAdapter extends RecyclerView.Adapter<RulesAdapter.ViewHolder> {

        private final List<AppInfoItem> fullList;
        private List<AppInfoItem> filteredList;
        private final NotificationViewModel viewModel;
        private final LifecycleOwner lifecycleOwner;
        private final Context context;
        private final Runnable onStateChanged;

        RulesAdapter(Context context, LifecycleOwner lifecycleOwner, List<AppInfoItem> list, NotificationViewModel viewModel, Runnable onStateChanged) {
            this.context = context;
            this.lifecycleOwner = lifecycleOwner;
            this.fullList = new java.util.ArrayList<>(list);
            this.filteredList = new java.util.ArrayList<>(list);
            this.viewModel = viewModel;
            this.onStateChanged = onStateChanged;
        }

        void setList(List<AppInfoItem> list) {
            this.fullList.clear();
            this.fullList.addAll(list);
            filter("");
        }

        void filter(String query) {
            filteredList.clear();
            if (query == null || query.trim().isEmpty()) {
                filteredList.addAll(fullList);
            } else {
                java.util.Locale locale = java.util.Locale.getDefault();
                String lower = query.toLowerCase(locale).trim();
                for (AppInfoItem item : fullList) {
                    if (item.appName.toLowerCase(locale).contains(lower) || item.packageName.toLowerCase(locale).contains(lower)) {
                        filteredList.add(item);
                    }
                }
            }
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_rule_app, parent, false);
            return new ViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            AppInfoItem item = filteredList.get(position);
            holder.tvName.setText(item.appName);

            // Asynchronously load and cache icon using memory-safe AppIconLoader
            AppIconLoader.getInstance(context).loadInto(holder.ivIcon, item.packageName, R.drawable.ic_code);
            
            // Determine status text and background color dynamically
            int statusColorAttr;
            int cardColorAttr;
            int strokeColorAttr;
            String statusText;

            if (!item.isCaptureEnabled) {
                statusText = context.getString(R.string.status_recording_disabled);
                statusColorAttr = com.google.android.material.R.attr.colorOnSurfaceVariant;
                cardColorAttr = R.attr.glassSurfaceLow;
                strokeColorAttr = R.attr.glassStroke;
            } else if (item.rule != null && item.rule.isRuleEnabled && 
                       ((item.rule.blockKeywords != null && !item.rule.blockKeywords.isEmpty()) || 
                        (item.rule.allowKeywords != null && !item.rule.allowKeywords.isEmpty()))) {
                statusText = context.getString(R.string.status_filters_active);
                statusColorAttr = com.google.android.material.R.attr.colorPrimary;
                cardColorAttr = R.attr.glassSurfaceTonal;
                strokeColorAttr = R.attr.glassStrokeTonal;
            } else {
                statusText = context.getString(R.string.status_recording_active);
                statusColorAttr = com.google.android.material.R.attr.colorOnSurfaceVariant;
                cardColorAttr = R.attr.glassSurface;
                strokeColorAttr = R.attr.glassStroke;
            }

            int textColor = com.google.android.material.color.MaterialColors.getColor(context, statusColorAttr, android.graphics.Color.GRAY);
            int cardColor = com.google.android.material.color.MaterialColors.getColor(context, cardColorAttr, android.graphics.Color.TRANSPARENT);
            int strokeColor = com.google.android.material.color.MaterialColors.getColor(context, strokeColorAttr, android.graphics.Color.GRAY);

            holder.tvStatus.setText(statusText);
            holder.tvStatus.setTextColor(textColor);
            holder.ivIcon.setAlpha(item.isCaptureEnabled ? 1f : 0.65f);
            holder.tvName.setAlpha(item.isCaptureEnabled ? 1f : 0.72f);
            holder.tvStatus.setAlpha(item.isCaptureEnabled ? 1f : 0.78f);
            holder.card.setCardBackgroundColor(android.content.res.ColorStateList.valueOf(cardColor));
            holder.card.setStrokeColor(android.content.res.ColorStateList.valueOf(strokeColor));

            holder.switchCapture.setOnCheckedChangeListener(null);
            holder.switchCapture.setChecked(item.isCaptureEnabled);
            
            holder.switchCapture.setOnCheckedChangeListener((btn, isChecked) -> {
                item.isCaptureEnabled = isChecked;
                AppExecutor.execute(() -> {
                    com.zygisk_enc.notivault.database.AppDatabase db = com.zygisk_enc.notivault.database.AppDatabase.getInstance(context);
                    if (isChecked) {
                        if (item.rule != null) {
                            if (item.rule.blockKeywords.isEmpty() && item.rule.allowKeywords.isEmpty()) {
                                db.appRuleDao().deleteByPackage(item.packageName);
                                item.rule = null;
                            } else {
                                item.rule.blockAll = false;
                                db.appRuleDao().insert(item.rule);
                            }
                        }
                    } else {
                        if (item.rule == null) {
                            item.rule = new AppRuleEntity(item.packageName, item.appName, true, "", "", true);
                        } else {
                            item.rule.blockAll = true;
                        }
                        db.appRuleDao().insert(item.rule);
                    }
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                        notifyItemChanged(holder.getAdapterPosition());
                        if (onStateChanged != null) {
                            onStateChanged.run();
                        }
                    });
                });
            });

            if (holder.tvTapGuide != null) {
                holder.tvTapGuide.setVisibility(position == 0 ? View.VISIBLE : View.GONE);
            }

            holder.itemView.setOnClickListener(v -> {
                showRuleDialog(context, lifecycleOwner, item.packageName, item.appName, viewModel, (newRule) -> {
                    item.rule = newRule;
                    item.isCaptureEnabled = (newRule == null) || !newRule.blockAll;
                    notifyItemChanged(holder.getAdapterPosition());
                    if (onStateChanged != null) {
                        onStateChanged.run();
                    }
                });
            });
        }

        @Override
        public int getItemCount() {
            return filteredList.size();
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            ImageView ivIcon;
            TextView tvName;
            TextView tvTapGuide;
            MaterialSwitch switchCapture;
            com.google.android.material.card.MaterialCardView card;
            TextView tvStatus;

            ViewHolder(@NonNull View itemView) {
                super(itemView);
                ivIcon = itemView.findViewById(R.id.iv_app_icon);
                tvName = itemView.findViewById(R.id.tv_app_name);
                tvTapGuide = itemView.findViewById(R.id.tv_tap_guide);
                switchCapture = itemView.findViewById(R.id.switch_capture);
                card = itemView.findViewById(R.id.card_app_rule);
                tvStatus = itemView.findViewById(R.id.tv_rule_status);
            }
        }
    }
}
