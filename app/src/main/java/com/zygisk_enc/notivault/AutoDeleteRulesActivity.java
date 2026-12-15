package com.zygisk_enc.notivault;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.textfield.TextInputEditText;
import com.zygisk_enc.notivault.util.AppExecutor;
import com.zygisk_enc.notivault.util.AutoDeleteDialogHelper;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class AutoDeleteRulesActivity extends BaseActivity {

    private MaterialToolbar toolbar;
    private AppBarLayout appBarAutoDelete;
    private MaterialButton btnChangeGlobalRule;
    private TextInputEditText etSearch;
    private TextView tvAppsCountBadge;
    private ChipGroup chipGroupFilters;
    private com.google.android.material.chip.Chip chipWork;
    private RecyclerView rvApps;
    private View layoutLoading;
    private View layoutEmptyState;

    private final List<AutoDeleteDialogHelper.AppItem> userAppItems = new ArrayList<>();
    private final List<AutoDeleteDialogHelper.AppItem> systemAppItems = new ArrayList<>();
    private final List<AutoDeleteDialogHelper.AppItem> workAppItems = new ArrayList<>();
    private final Map<String, Integer> appRules = new HashMap<>();
    private int globalDays = 0;
    private UnifiedAutoDeleteAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_auto_delete_rules);

        toolbar = findViewById(R.id.toolbar_auto_delete);
        toolbar.setNavigationOnClickListener(v -> finish());

        appBarAutoDelete = findViewById(R.id.app_bar_auto_delete);
        btnChangeGlobalRule = findViewById(R.id.btn_change_global_rule);
        etSearch = findViewById(R.id.et_search_apps);
        tvAppsCountBadge = findViewById(R.id.tv_apps_count_badge);
        chipGroupFilters = findViewById(R.id.chip_group_filters);
        chipWork = findViewById(R.id.chip_work);
        rvApps = findViewById(R.id.rv_apps_list);
        layoutLoading = findViewById(R.id.layout_loading);
        layoutEmptyState = findViewById(R.id.layout_empty_state);

        if (appBarAutoDelete != null) {
            appBarAutoDelete.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if ((b - t) != (ob - ot)) {
                    int headerHeight = Math.max(0, b - t);
                    if (layoutEmptyState != null) {
                        layoutEmptyState.setPadding(
                                layoutEmptyState.getPaddingLeft(),
                                layoutEmptyState.getPaddingTop(),
                                layoutEmptyState.getPaddingRight(),
                                headerHeight);
                    }
                    if (layoutLoading != null) {
                        layoutLoading.setPadding(
                                layoutLoading.getPaddingLeft(),
                                layoutLoading.getPaddingTop(),
                                layoutLoading.getPaddingRight(),
                                headerHeight);
                    }
                }
            });
        }

        if (btnChangeGlobalRule != null) {
            btnChangeGlobalRule.setOnClickListener(v -> showGlobalRetentionBottomSheet());
        }

        rvApps.setLayoutManager(new LinearLayoutManager(this));

        globalDays = PreferenceUtil.getGlobalAutoDeleteDays(this);
        appRules.putAll(PreferenceUtil.getAppAutoDeleteRules(this));

        updateGlobalRetentionButton(globalDays);

        adapter = new UnifiedAutoDeleteAdapter(this, userAppItems, systemAppItems, workAppItems, appRules, () -> globalDays);
        rvApps.setAdapter(adapter);

        chipGroupFilters.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (appBarAutoDelete != null) {
                appBarAutoDelete.setExpanded(true, true);
            }
            if (checkedIds.contains(R.id.chip_customized)) {
                adapter.setFilterMode(UnifiedAutoDeleteAdapter.MODE_CUSTOMIZED);
            } else if (checkedIds.contains(R.id.chip_system)) {
                adapter.setFilterMode(UnifiedAutoDeleteAdapter.MODE_SYSTEM);
            } else if (checkedIds.contains(R.id.chip_work)) {
                adapter.setFilterMode(UnifiedAutoDeleteAdapter.MODE_WORK);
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

        loadAppsData();
    }

    private void showGlobalRetentionBottomSheet() {
        AutoDeleteDialogHelper.showGlobalRetentionSheet(this, globalDays, days -> {
            globalDays = days;
            PreferenceUtil.setGlobalAutoDeleteDays(this, days);
            updateGlobalRetentionButton(days);
            adapter.notifyDataSetChanged();
        });
    }

    public void showAppRetentionBottomSheet(AutoDeleteDialogHelper.AppItem item) {
        String ruleKey = PreferenceUtil.makeAutoDeleteRuleKey(item.packageName, item.userId);
        String profileOrType = getString(item.isWorkProfile
                ? R.string.badge_work
                : (item.isSystem ? R.string.badge_system : R.string.filter_user_apps));
        String subtitle = item.packageName + " • " + profileOrType;
        AutoDeleteDialogHelper.showAppRetentionSheet(
                this,
                item.packageName,
                item.userId,
                item.appName,
                subtitle,
                globalDays,
                appRules.get(ruleKey),
                newRule -> {
                    if (newRule == null) {
                        appRules.remove(ruleKey);
                        PreferenceUtil.setAppAutoDeleteRule(this, item.packageName, item.userId, null);
                    } else {
                        appRules.put(ruleKey, newRule);
                        PreferenceUtil.setAppAutoDeleteRule(this, item.packageName, item.userId, newRule);
                    }
                    adapter.notifyDataSetChanged();
                    updateEmptyStateAndCount();
                }
        );
    }

    private void updateGlobalRetentionButton(int days) {
        if (btnChangeGlobalRule != null) {
            if (days == 0) {
                btnChangeGlobalRule.setText(R.string.auto_delete_global_pill_never);
            } else {
                btnChangeGlobalRule.setText(getString(R.string.auto_delete_global_pill_days, days));
            }
        }
    }

    public void updateEmptyStateAndCount() {
        int count = adapter != null ? adapter.getItemCount() : 0;
        if (tvAppsCountBadge != null) {
            tvAppsCountBadge.setText(count == 1 ? "1 app" : count + " apps");
        }
        if (layoutEmptyState != null && rvApps != null) {
            if (count == 0 && (layoutLoading == null || layoutLoading.getVisibility() != View.VISIBLE)) {
                layoutEmptyState.setVisibility(View.VISIBLE);
                rvApps.setVisibility(View.GONE);
            } else {
                layoutEmptyState.setVisibility(View.GONE);
                rvApps.setVisibility(View.VISIBLE);
            }
        }
    }

    private void loadAppsData() {
        com.zygisk_enc.notivault.util.InstalledAppsRepository.getInstance(this).loadApps(snapshot -> {
            if (isFinishing() || isDestroyed()) return;

            userAppItems.clear();
            for (com.zygisk_enc.notivault.util.InstalledAppsRepository.InstalledAppEntry entry : snapshot.personalUserApps) {
                AutoDeleteDialogHelper.AppItem item = new AutoDeleteDialogHelper.AppItem();
                item.packageName = entry.packageName;
                item.appName = entry.appName;
                item.isSystem = false;
                userAppItems.add(item);
            }

            systemAppItems.clear();
            for (com.zygisk_enc.notivault.util.InstalledAppsRepository.InstalledAppEntry entry : snapshot.personalSystemApps) {
                AutoDeleteDialogHelper.AppItem item = new AutoDeleteDialogHelper.AppItem();
                item.packageName = entry.packageName;
                item.appName = entry.appName;
                item.isSystem = true;
                systemAppItems.add(item);
            }

            workAppItems.clear();
            for (com.zygisk_enc.notivault.util.InstalledAppsRepository.InstalledAppEntry entry : snapshot.workApps) {
                AutoDeleteDialogHelper.AppItem item = new AutoDeleteDialogHelper.AppItem();
                item.packageName = entry.packageName;
                item.appName = entry.appName;
                item.isSystem = entry.isSystem;
                item.isWorkProfile = true;
                item.userId = entry.userId;
                workAppItems.add(item);
            }

            if (chipWork != null) {
                if (!workAppItems.isEmpty()) {
                    chipWork.setVisibility(View.VISIBLE);
                } else {
                    chipWork.setVisibility(View.GONE);
                    if (chipWork.isChecked()) {
                        chipGroupFilters.check(R.id.chip_user);
                    }
                }
            }

            if (layoutLoading != null) {
                layoutLoading.animate().cancel();
                layoutLoading.setVisibility(View.GONE);
            }
            adapter.refreshDisplayList();
            adapter.notifyDataSetChanged();
            updateEmptyStateAndCount();
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
    }

    static class UnifiedAutoDeleteAdapter extends RecyclerView.Adapter<UnifiedAutoDeleteAdapter.ViewHolder> {

        public static final int MODE_USER = 0;
        public static final int MODE_CUSTOMIZED = 1;
        public static final int MODE_SYSTEM = 2;
        public static final int MODE_ALL = 3;
        public static final int MODE_WORK = 4;

        private final Context context;
        private final List<AutoDeleteDialogHelper.AppItem> userApps;
        private final List<AutoDeleteDialogHelper.AppItem> systemApps;
        private final List<AutoDeleteDialogHelper.AppItem> workApps;
        private final Map<String, Integer> appRules;
        private final AutoDeleteDialogHelper.GlobalDaysProvider globalDaysProvider;
        private final List<AutoDeleteDialogHelper.AppItem> displayList = new ArrayList<>();
        private int filterMode = MODE_USER;
        private String searchQuery = "";

        UnifiedAutoDeleteAdapter(Context context, List<AutoDeleteDialogHelper.AppItem> userApps,
                                 List<AutoDeleteDialogHelper.AppItem> systemApps,
                                 List<AutoDeleteDialogHelper.AppItem> workApps,
                                 Map<String, Integer> appRules, AutoDeleteDialogHelper.GlobalDaysProvider globalDaysProvider) {
            this.context = context;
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
            if (context instanceof AutoDeleteRulesActivity) {
                ((AutoDeleteRulesActivity) context).updateEmptyStateAndCount();
            }
        }

        void setSearchQuery(String query) {
            this.searchQuery = query != null ? query.trim().toLowerCase(java.util.Locale.getDefault()) : "";
            refreshDisplayList();
            notifyDataSetChanged();
            if (context instanceof AutoDeleteRulesActivity) {
                ((AutoDeleteRulesActivity) context).updateEmptyStateAndCount();
            }
        }

        public void refreshDisplayList() {
            displayList.clear();
            List<AutoDeleteDialogHelper.AppItem> source = new ArrayList<>();
            if (filterMode == MODE_USER) {
                source.addAll(userApps);
            } else if (filterMode == MODE_CUSTOMIZED) {
                for (AutoDeleteDialogHelper.AppItem item : userApps) {
                    if (appRules.containsKey(PreferenceUtil.makeAutoDeleteRuleKey(item.packageName, item.userId))) {
                        source.add(item);
                    }
                }
                for (AutoDeleteDialogHelper.AppItem item : systemApps) {
                    if (appRules.containsKey(PreferenceUtil.makeAutoDeleteRuleKey(item.packageName, item.userId))) {
                        source.add(item);
                    }
                }
                for (AutoDeleteDialogHelper.AppItem item : workApps) {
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
            } else if (filterMode == MODE_WORK) {
                source.addAll(workApps);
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
                for (AutoDeleteDialogHelper.AppItem item : source) {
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
            AutoDeleteDialogHelper.AppItem item = displayList.get(position);
            holder.tvAppName.setText(item.appName);
            holder.tvSystemBadge.setVisibility(item.isSystem && !item.isWorkProfile && filterMode != MODE_SYSTEM ? View.VISIBLE : View.GONE);
            if (holder.tvWorkBadge != null) {
                holder.tvWorkBadge.setVisibility(item.isWorkProfile && filterMode != MODE_WORK ? View.VISIBLE : View.GONE);
            }

            String ruleKey = PreferenceUtil.makeAutoDeleteRuleKey(item.packageName, item.userId);
            Integer rule = appRules.get(ruleKey);
            AutoDeleteDialogHelper.bindRetentionBadge(
                    context, holder.cardRuleBadge, holder.tvRuleLabel, rule, globalDaysProvider.getGlobalDays());

            holder.itemView.setOnClickListener(v -> {
                if (context instanceof AutoDeleteRulesActivity) {
                    ((AutoDeleteRulesActivity) context).showAppRetentionBottomSheet(item);
                }
            });

            com.zygisk_enc.notivault.util.AppIconLoader.getInstance(context).loadInto(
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
}
