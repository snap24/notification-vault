package com.zygisk_enc.notivault;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.AppRuleEntity;
import com.zygisk_enc.notivault.util.AppExecutor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AppRulesActivity extends BaseActivity {

    private RecyclerView rvApps;
    private TextInputEditText etSearch;
    private MaterialSwitch switchToggleAll;
    private ChipGroup chipGroup;
    private Chip chipUser;
    private Chip chipSystem;
    private Chip chipCustomRules;
    private Chip chipWork;
    private View layoutToggleAll;
    private TextView tvEmptyRules;
    private com.google.android.material.appbar.AppBarLayout appBarRules;

    private List<AppInfoItem> userAppItems = new ArrayList<>();
    private List<AppInfoItem> systemAppItems = new ArrayList<>();
    private List<AppInfoItem> customRuleItems = new ArrayList<>();
    private List<AppInfoItem> workAppItems = new ArrayList<>();
    private List<AppInfoItem> currentList = new ArrayList<>();
    private RulesAdapter adapter;
    private int appsLoadGeneration = 0;
    private int toggleAllGeneration = 0;
    private boolean suppressMasterSwitchListener = false;

    private final ActivityResultLauncher<Intent> editRuleLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == RESULT_OK) {
                    loadAppsData();
                }
            }
    );

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_app_rules);

        MaterialToolbar toolbar = findViewById(R.id.toolbar_rules);
        toolbar.setNavigationOnClickListener(v -> finish());

        rvApps = findViewById(R.id.rv_apps_list);
        rvApps.setLayoutManager(new LinearLayoutManager(this));

        etSearch = findViewById(R.id.et_search_apps);
        switchToggleAll = findViewById(R.id.switch_toggle_all);
        chipGroup = findViewById(R.id.chip_group_filters);
        chipUser = findViewById(R.id.chip_user);
        chipSystem = findViewById(R.id.chip_system);
        chipCustomRules = findViewById(R.id.chip_custom_rules);
        chipWork = findViewById(R.id.chip_work);
        layoutToggleAll = findViewById(R.id.layout_toolbar_capture_all);
        tvEmptyRules = findViewById(R.id.tv_empty_rules);
        appBarRules = findViewById(R.id.app_bar_rules);
        if (appBarRules != null) {
            appBarRules.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if ((b - t) != (ob - ot) && tvEmptyRules != null) {
                    tvEmptyRules.setPadding(
                            tvEmptyRules.getPaddingLeft(),
                            tvEmptyRules.getPaddingTop(),
                            tvEmptyRules.getPaddingRight(),
                            Math.max(0, b - t));
                }
            });
        }

        adapter = new RulesAdapter(this, currentList, item -> {
            Intent intent = new Intent(this, AppRuleEditActivity.class);
            intent.putExtra(AppRuleEditActivity.EXTRA_PACKAGE_NAME, item.packageName);
            intent.putExtra(AppRuleEditActivity.EXTRA_APP_NAME, item.appName);
            intent.putExtra(AppRuleEditActivity.EXTRA_USER_ID, item.userId);
            editRuleLauncher.launch(intent);
        }, this::handleRuleItemStateChanged);

        rvApps.setAdapter(adapter);

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.filter(s != null ? s.toString() : "");
                updateEmptyStateVisibility();
            }
            @Override
            public void afterTextChanged(Editable s) {}
        });

        chipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (appBarRules != null) {
                appBarRules.setExpanded(true, true);
            }
            applySelectedFilterChip(true);
        });

        switchToggleAll.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (suppressMasterSwitchListener) return;
            handleToggleAll(isChecked);
        });

        loadAppsData();
    }

    private void loadAppsData() {
        final int loadGen = ++appsLoadGeneration;
        com.zygisk_enc.notivault.util.InstalledAppsRepository.getInstance(this).loadApps(snapshot -> {
            if (isFinishing() || isDestroyed() || loadGen != appsLoadGeneration) return;

            AppExecutor.execute(() -> {
                AppDatabase db = AppDatabase.getInstance(this);
                List<AppRuleEntity> rules = db.appRuleDao().getAllRulesSync();

                Map<String, AppRuleEntity> ruleMap = new HashMap<>();
                if (rules != null) {
                    for (AppRuleEntity r : rules) {
                        ruleMap.put(r.packageName, r);
                    }
                }

                List<AppInfoItem> userItems = new ArrayList<>(snapshot.personalUserApps.size());
                for (com.zygisk_enc.notivault.util.InstalledAppsRepository.InstalledAppEntry entry : snapshot.personalUserApps) {
                    userItems.add(toAppInfoItem(entry, ruleMap.get(entry.packageName)));
                }

                List<AppInfoItem> systemItems = new ArrayList<>(snapshot.personalSystemApps.size());
                for (com.zygisk_enc.notivault.util.InstalledAppsRepository.InstalledAppEntry entry : snapshot.personalSystemApps) {
                    systemItems.add(toAppInfoItem(entry, ruleMap.get(entry.packageName)));
                }

                List<AppInfoItem> workItems = new ArrayList<>(snapshot.workApps.size());
                for (com.zygisk_enc.notivault.util.InstalledAppsRepository.InstalledAppEntry entry : snapshot.workApps) {
                    workItems.add(toAppInfoItem(entry, ruleMap.get(entry.packageName)));
                }

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || loadGen != appsLoadGeneration) return;
                    userAppItems = userItems;
                    systemAppItems = systemItems;
                    workAppItems = workItems;

                    if (!workAppItems.isEmpty()) {
                        chipWork.setVisibility(View.VISIBLE);
                    } else {
                        chipWork.setVisibility(View.GONE);
                        if (chipWork.isChecked()) {
                            chipUser.setChecked(true);
                        }
                    }

                    applySelectedFilterChip(false);
                });
            });
        });
    }

    private static AppInfoItem toAppInfoItem(
            com.zygisk_enc.notivault.util.InstalledAppsRepository.InstalledAppEntry entry,
            AppRuleEntity rule) {
        AppInfoItem item = new AppInfoItem();
        item.packageName = entry.packageName;
        item.appName = entry.appName;
        item.isSystemApp = entry.isSystem;
        item.isWorkProfile = entry.isWorkProfile;
        item.userId = entry.userId;
        item.rule = rule;
        item.isCaptureEnabled = (rule == null) || !rule.blockAll;
        return item;
    }

    private void handleToggleAll(boolean isChecked) {
        final int expectedLoadGen = appsLoadGeneration;
        final int toggleGen = ++toggleAllGeneration;
        List<AppInfoItem> snapshot = new ArrayList<>(currentList);
        if (snapshot.isEmpty()) {
            updateMasterToggleState();
            return;
        }

        final List<String> packages = new ArrayList<>(snapshot.size());
        final Map<String, String> appNamesByPackage = new HashMap<>(snapshot.size());
        for (AppInfoItem item : snapshot) {
            if (item == null || item.packageName == null) continue;
            if (!appNamesByPackage.containsKey(item.packageName)) {
                packages.add(item.packageName);
                appNamesByPackage.put(item.packageName, item.appName);
            }
        }

        AppExecutor.execute(() -> {
            AppDatabase db = AppDatabase.getInstance(this);
            Map<String, AppRuleEntity> resultingRules = new HashMap<>(packages.size());
            db.runInTransaction(() -> {
                for (String pkg : packages) {
                    AppRuleEntity existing = db.appRuleDao().getRuleSync(pkg);
                    if (isChecked) {
                        if (existing != null) {
                            boolean emptyBlock = existing.blockKeywords == null || existing.blockKeywords.trim().isEmpty();
                            boolean emptyAllow = existing.allowKeywords == null || existing.allowKeywords.trim().isEmpty();
                            if (emptyBlock && emptyAllow) {
                                db.appRuleDao().deleteByPackage(pkg);
                                resultingRules.put(pkg, null);
                            } else {
                                existing.blockAll = false;
                                db.appRuleDao().insert(existing);
                                resultingRules.put(pkg, existing);
                            }
                        } else {
                            resultingRules.put(pkg, null);
                        }
                    } else {
                        if (existing == null) {
                            existing = new AppRuleEntity(pkg, appNamesByPackage.get(pkg), true, "", "", true);
                        } else {
                            existing.blockAll = true;
                        }
                        db.appRuleDao().insert(existing);
                        resultingRules.put(pkg, existing);
                    }
                }
            });

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()
                        || expectedLoadGen != appsLoadGeneration
                        || toggleGen != toggleAllGeneration) {
                    return;
                }
                List<List<AppInfoItem>> buckets = java.util.Arrays.asList(
                        userAppItems, systemAppItems, workAppItems, customRuleItems);
                for (List<AppInfoItem> bucket : buckets) {
                    for (AppInfoItem item : bucket) {
                        if (item == null || !resultingRules.containsKey(item.packageName)) continue;
                        AppRuleEntity updatedRule = resultingRules.get(item.packageName);
                        item.rule = updatedRule;
                        item.isCaptureEnabled = isChecked;
                    }
                }
                adapter.notifyDataSetChanged();
                updateMasterToggleState();
            });
        });
    }

    private static boolean hasActiveCustomFilter(AppInfoItem item) {
        if (item == null || item.rule == null || !item.isCaptureEnabled || !item.rule.isRuleEnabled) {
            return false;
        }
        boolean hasBlock = item.rule.blockKeywords != null && !item.rule.blockKeywords.trim().isEmpty();
        boolean hasAllow = item.rule.allowKeywords != null && !item.rule.allowKeywords.trim().isEmpty();
        return hasBlock || hasAllow;
    }

    private List<AppInfoItem> buildCustomRuleItems() {
        List<AppInfoItem> customActive = new ArrayList<>();
        List<AppInfoItem> disabled = new ArrayList<>();
        Set<String> seenPackages = new HashSet<>();

        List<List<AppInfoItem>> buckets = java.util.Arrays.asList(userAppItems, systemAppItems, workAppItems);
        for (List<AppInfoItem> bucket : buckets) {
            for (AppInfoItem item : bucket) {
                if (item == null || !seenPackages.add(item.packageName)) continue;
                if (!item.isCaptureEnabled) {
                    disabled.add(item);
                } else if (hasActiveCustomFilter(item)) {
                    customActive.add(item);
                }
            }
        }
        customActive.sort((a, b) -> a.appName.compareToIgnoreCase(b.appName));
        disabled.sort((a, b) -> a.appName.compareToIgnoreCase(b.appName));

        List<AppInfoItem> combined = new ArrayList<>(customActive.size() + disabled.size());
        combined.addAll(customActive);
        combined.addAll(disabled);
        return combined;
    }

    private void applySelectedFilterChip(boolean clearSearch) {
        if (chipCustomRules.isChecked()) {
            customRuleItems = buildCustomRuleItems();
            currentList = customRuleItems;
            layoutToggleAll.setVisibility(View.GONE);
        } else if (chipSystem.isChecked()) {
            currentList = systemAppItems;
            layoutToggleAll.setVisibility(View.VISIBLE);
        } else if (chipWork.isChecked()) {
            currentList = workAppItems;
            layoutToggleAll.setVisibility(View.VISIBLE);
        } else {
            currentList = userAppItems;
            layoutToggleAll.setVisibility(View.VISIBLE);
        }

        if (clearSearch && etSearch.getText() != null && etSearch.getText().length() > 0) {
            etSearch.setText("");
        }
        adapter.setList(currentList);
        String query = etSearch.getText() != null ? etSearch.getText().toString() : "";
        if (!query.isEmpty()) {
            adapter.filter(query);
        }
        updateMasterToggleState();
        updateEmptyStateVisibility();
    }

    private void handleRuleItemStateChanged(AppInfoItem changed) {
        if (changed != null) {
            List<List<AppInfoItem>> buckets = java.util.Arrays.asList(userAppItems, systemAppItems, workAppItems);
            for (List<AppInfoItem> bucket : buckets) {
                for (AppInfoItem other : bucket) {
                    if (other != changed && other.packageName.equals(changed.packageName)) {
                        other.isCaptureEnabled = changed.isCaptureEnabled;
                        other.rule = changed.rule;
                    }
                }
            }
        }
        updateMasterToggleState();
    }

    private void updateEmptyStateVisibility() {
        if (tvEmptyRules == null || adapter == null) return;
        boolean empty = adapter.getItemCount() == 0;
        if (!empty) {
            tvEmptyRules.setVisibility(View.GONE);
            return;
        }
        String query = etSearch.getText() != null ? etSearch.getText().toString().trim() : "";
        if (!query.isEmpty()) {
            tvEmptyRules.setText(R.string.empty_search_apps);
        } else if (chipCustomRules.isChecked()) {
            tvEmptyRules.setText(R.string.empty_custom_rules);
        } else {
            tvEmptyRules.setText(R.string.empty_search_apps);
        }
        tvEmptyRules.setVisibility(View.VISIBLE);
    }

    private void updateMasterToggleState() {
        if (chipCustomRules != null && chipCustomRules.isChecked()) {
            return;
        }
        boolean allEnabled = true;
        for (AppInfoItem item : currentList) {
            if (!item.isCaptureEnabled) {
                allEnabled = false;
                break;
            }
        }
        suppressMasterSwitchListener = true;
        try {
            switchToggleAll.setChecked(allEnabled);
        } finally {
            suppressMasterSwitchListener = false;
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
    }

    static class AppInfoItem {
        String packageName;
        String appName;
        boolean isCaptureEnabled;
        boolean isSystemApp;
        boolean isWorkProfile;
        int userId = 0;
        AppRuleEntity rule;
    }

    static class RulesAdapter extends RecyclerView.Adapter<RulesAdapter.ViewHolder> {

        private final List<AppInfoItem> fullList;
        private final List<AppInfoItem> filteredList;
        private final AppCompatActivity activity;
        private final OnRuleEditListener listener;
        private final OnItemStateChangedListener onStateChanged;

        interface OnRuleEditListener {
            void onEdit(AppInfoItem item);
        }

        interface OnItemStateChangedListener {
            void onStateChanged(AppInfoItem item);
        }

        RulesAdapter(AppCompatActivity activity, List<AppInfoItem> list, OnRuleEditListener listener, OnItemStateChangedListener onStateChanged) {
            this.activity = activity;
            this.fullList = new ArrayList<>(list);
            this.filteredList = new ArrayList<>(list);
            this.listener = listener;
            this.onStateChanged = onStateChanged;
        }

        void setList(List<AppInfoItem> list) {
            fullList.clear();
            fullList.addAll(list);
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

            com.zygisk_enc.notivault.util.AppIconLoader.getInstance(activity).loadInto(
                    holder.ivIcon, item.packageName, item.userId, R.drawable.ic_code);

            int statusColorAttr;
            int cardColorAttr;
            int strokeColorAttr;
            String statusText;

            if (!item.isCaptureEnabled) {
                statusText = activity.getString(R.string.status_recording_disabled);
                statusColorAttr = com.google.android.material.R.attr.colorOnSurfaceVariant;
                cardColorAttr = R.attr.glassSurfaceLow;
                strokeColorAttr = R.attr.glassStroke;
            } else if (hasActiveCustomFilter(item)) {
                statusText = activity.getString(R.string.status_filters_active);
                statusColorAttr = com.google.android.material.R.attr.colorPrimary;
                cardColorAttr = R.attr.glassSurfaceTonal;
                strokeColorAttr = R.attr.glassStrokeTonal;
            } else {
                statusText = activity.getString(R.string.status_recording_active);
                statusColorAttr = com.google.android.material.R.attr.colorOnSurfaceVariant;
                cardColorAttr = R.attr.glassSurface;
                strokeColorAttr = R.attr.glassStroke;
            }

            int textColor = com.google.android.material.color.MaterialColors.getColor(activity, statusColorAttr, android.graphics.Color.GRAY);
            int cardColor = com.google.android.material.color.MaterialColors.getColor(activity, cardColorAttr, android.graphics.Color.TRANSPARENT);
            int strokeColor = com.google.android.material.color.MaterialColors.getColor(activity, strokeColorAttr, android.graphics.Color.GRAY);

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
                int adapterPos = holder.getBindingAdapterPosition();
                if (adapterPos == RecyclerView.NO_POSITION || adapterPos >= filteredList.size()) return;
                AppInfoItem boundItem = filteredList.get(adapterPos);
                boundItem.isCaptureEnabled = isChecked;
                AppExecutor.execute(() -> {
                    AppDatabase db = AppDatabase.getInstance(activity);
                    AppRuleEntity updatedRule = boundItem.rule;
                    if (isChecked) {
                        if (updatedRule != null) {
                            boolean emptyBlock = updatedRule.blockKeywords == null || updatedRule.blockKeywords.trim().isEmpty();
                            boolean emptyAllow = updatedRule.allowKeywords == null || updatedRule.allowKeywords.trim().isEmpty();
                            if (emptyBlock && emptyAllow) {
                                db.appRuleDao().deleteByPackage(boundItem.packageName);
                                updatedRule = null;
                            } else {
                                updatedRule.blockAll = false;
                                db.appRuleDao().insert(updatedRule);
                            }
                        }
                    } else {
                        if (updatedRule == null) {
                            updatedRule = new AppRuleEntity(boundItem.packageName, boundItem.appName, true, "", "", true);
                        } else {
                            updatedRule.blockAll = true;
                        }
                        db.appRuleDao().insert(updatedRule);
                    }
                    final AppRuleEntity finalRule = updatedRule;
                    activity.runOnUiThread(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        boundItem.rule = finalRule;
                        int pos = holder.getBindingAdapterPosition();
                        if (pos != RecyclerView.NO_POSITION) {
                            notifyItemChanged(pos);
                        } else {
                            notifyDataSetChanged();
                        }
                        if (onStateChanged != null) {
                            onStateChanged.onStateChanged(boundItem);
                        }
                    });
                });
            });

            if (holder.tvTapGuide != null) {
                holder.tvTapGuide.setVisibility(position == 0 ? View.VISIBLE : View.GONE);
            }

            View.OnClickListener editClick = v -> listener.onEdit(item);
            holder.itemView.setOnClickListener(editClick);
        }

        @Override
        public int getItemCount() {
            return filteredList.size();
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            ImageView ivIcon;
            TextView tvName;
            View tvTapGuide;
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
