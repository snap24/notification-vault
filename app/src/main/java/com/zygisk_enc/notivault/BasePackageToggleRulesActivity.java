package com.zygisk_enc.notivault;

import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.zygisk_enc.notivault.databinding.ActivityMediaCaptureRulesBinding;
import com.zygisk_enc.notivault.databinding.ItemMediaCaptureAppBinding;
import com.zygisk_enc.notivault.util.AppIconLoader;
import com.zygisk_enc.notivault.util.InstalledAppsRepository;
import com.zygisk_enc.notivault.util.PreferenceUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Shared base screen for global + per-app allow/exclude toggle rules across installed apps
 * (personal, system, and work profiles).
 */
public abstract class BasePackageToggleRulesActivity extends BaseActivity {

    private static final int FILTER_USER = 0;
    private static final int FILTER_ALLOWED = 1;
    private static final int FILTER_DISABLED = 2;
    private static final int FILTER_SYSTEM = 3;
    private static final int FILTER_WORK = 4;

    private ActivityMediaCaptureRulesBinding binding;
    private final List<AppRuleItem> allApps = new ArrayList<>();
    private final List<AppRuleItem> filteredApps = new ArrayList<>();
    private AppRuleAdapter adapter;

    private int currentFilter = FILTER_USER;
    private String currentQuery = "";
    private boolean suppressMasterListener = false;

    static class AppRuleItem {
        final String packageName;
        final String appName;
        final boolean isSystemApp;
        final boolean isWorkProfile;
        final int userId;

        AppRuleItem(String packageName, String appName, boolean isSystemApp, boolean isWorkProfile, int userId) {
            this.packageName = packageName;
            this.appName = appName;
            this.isSystemApp = isSystemApp;
            this.isWorkProfile = isWorkProfile;
            this.userId = userId;
        }
    }

    @StringRes protected abstract int getScreenTitleRes();
    @StringRes protected abstract int getPausedBannerDescRes();
    @StringRes protected abstract int getToastGlobalEnabledRes();
    @StringRes protected abstract int getToastGlobalDisabledRes();
    @StringRes protected abstract int getEnableAllDialogTitleRes();
    @StringRes protected abstract int getEnableAllDialogMessageRes();
    @StringRes protected abstract int getToastAllEnabledRes();
    @StringRes protected abstract int getDisableAllDialogTitleRes();
    @StringRes protected abstract int getDisableAllDialogMessageRes();
    @StringRes protected abstract int getToastAllDisabledRes();
    @StringRes protected abstract int getStatusEnabledRes();
    @StringRes protected abstract int getStatusDisabledRes();
    @StringRes protected abstract int getStatusPausedRes();

    protected abstract boolean isGlobalRuleEnabled();
    protected abstract void setGlobalRuleEnabled(boolean enabled);
    protected abstract boolean isRuleDefaultAll();
    protected abstract Set<String> getRuleExcludedPackages();
    protected abstract Set<String> getRuleIncludedPackages();
    protected abstract boolean isAppAllowedByRule(String packageName);
    protected abstract void setAppRuleEnabled(String packageName, boolean enabled);
    protected abstract void resetAllRuleEnabled();
    protected abstract void setAllRuleDisabledPerApp();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMediaCaptureRulesBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.tvToolbarMediaCaptureTitle.setText(getScreenTitleRes());
        binding.tvMasterDesc.setText(getPausedBannerDescRes());

        binding.appBarMediaCapture.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (binding == null) return;
            if ((b - t) != (ob - ot)) {
                int headerHeight = Math.max(0, b - t);
                binding.layoutEmpty.setPadding(
                        binding.layoutEmpty.getPaddingLeft(),
                        binding.layoutEmpty.getPaddingTop(),
                        binding.layoutEmpty.getPaddingRight(),
                        headerHeight);
                binding.layoutLoading.setPadding(
                        binding.layoutLoading.getPaddingLeft(),
                        binding.layoutLoading.getPaddingTop(),
                        binding.layoutLoading.getPaddingRight(),
                        headerHeight);
            }
        });

        adapter = new AppRuleAdapter();
        binding.recyclerMediaCaptureApps.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerMediaCaptureApps.setAdapter(adapter);

        setupMasterControls();
        setupSearchAndChips();
        loadInstalledApps();
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncMasterUi();
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    @Override
    protected void onDestroy() {
        if (binding != null) {
            binding.recyclerMediaCaptureApps.setAdapter(null);
            binding = null;
        }
        super.onDestroy();
    }

    private void setupMasterControls() {
        syncMasterUi();

        binding.switchGlobalMediaCapture.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (suppressMasterListener) return;
            setGlobalRuleEnabled(isChecked);
            syncMasterUi();
            if (adapter != null) {
                adapter.notifyDataSetChanged();
            }
            Toast.makeText(
                    this,
                    isChecked ? getToastGlobalEnabledRes() : getToastGlobalDisabledRes(),
                    Toast.LENGTH_SHORT
            ).show();
        });

        binding.btnEnableAllMedia.setOnClickListener(v -> BaseActivity.showDialog(this, new MaterialAlertDialogBuilder(this)
                .setTitle(getEnableAllDialogTitleRes())
                .setMessage(getEnableAllDialogMessageRes())
                .setPositiveButton(R.string.action_enable_all_media, (d, w) -> {
                    resetAllRuleEnabled();
                    syncMasterUi();
                    applyFilter();
                    Toast.makeText(this, getToastAllEnabledRes(), Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null)));

        binding.btnDisableAllMedia.setOnClickListener(v -> BaseActivity.showDialog(this, new MaterialAlertDialogBuilder(this)
                .setTitle(getDisableAllDialogTitleRes())
                .setMessage(getDisableAllDialogMessageRes())
                .setPositiveButton(R.string.action_disable_all_media, (d, w) -> {
                    setAllRuleDisabledPerApp();
                    syncMasterUi();
                    applyFilter();
                    Toast.makeText(this, getToastAllDisabledRes(), Toast.LENGTH_LONG).show();
                })
                .setNegativeButton(android.R.string.cancel, null)));
    }

    private void syncMasterUi() {
        if (binding == null) return;
        boolean globalEnabled = isGlobalRuleEnabled();
        suppressMasterListener = true;
        binding.switchGlobalMediaCapture.setChecked(globalEnabled);
        suppressMasterListener = false;
        binding.cardMediaCapturePausedBanner.setVisibility(globalEnabled ? View.GONE : View.VISIBLE);
    }

    private void setupSearchAndChips() {
        binding.etSearchApps.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                currentQuery = s != null ? s.toString().trim().toLowerCase(Locale.getDefault()) : "";
                applyFilter();
            }
        });

        binding.chipGroupFilter.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty() || binding == null) return;
            binding.appBarMediaCapture.setExpanded(true, true);
            int id = checkedIds.get(0);
            if (id == R.id.chip_user_apps) {
                currentFilter = FILTER_USER;
            } else if (id == R.id.chip_allowed_apps) {
                currentFilter = FILTER_ALLOWED;
            } else if (id == R.id.chip_disabled_apps) {
                currentFilter = FILTER_DISABLED;
            } else if (id == R.id.chip_system_apps) {
                currentFilter = FILTER_SYSTEM;
            } else if (id == R.id.chip_work_apps) {
                currentFilter = FILTER_WORK;
            }
            applyFilter();
        });
    }

    private void loadInstalledApps() {
        binding.layoutLoading.setVisibility(View.VISIBLE);
        binding.recyclerMediaCaptureApps.setVisibility(View.GONE);
        binding.layoutEmpty.setVisibility(View.GONE);

        InstalledAppsRepository.getInstance(this).loadApps(snapshot -> {
            if (isFinishing() || isDestroyed() || binding == null) return;

            allApps.clear();
            for (InstalledAppsRepository.InstalledAppEntry entry : snapshot.allSortedApps) {
                allApps.add(new AppRuleItem(
                        entry.packageName,
                        entry.appName,
                        entry.isSystem,
                        entry.isWorkProfile,
                        entry.userId
                ));
            }
            binding.layoutLoading.setVisibility(View.GONE);
            binding.chipWorkApps.setVisibility(!snapshot.workApps.isEmpty() ? View.VISIBLE : View.GONE);
            applyFilter();
        });
    }

    private void applyFilter() {
        if (binding == null) return;
        filteredApps.clear();

        final boolean defaultAll = isRuleDefaultAll();
        final Set<String> excludedPackages = defaultAll ? getRuleExcludedPackages() : null;
        final Set<String> includedPackages = !defaultAll ? getRuleIncludedPackages() : null;

        for (AppRuleItem item : allApps) {
            boolean ruleAllowed = PreferenceUtil.isPackageAllowedByPerAppRule(
                    defaultAll, excludedPackages, includedPackages, item.packageName);

            boolean matchesChip;
            switch (currentFilter) {
                case FILTER_ALLOWED:
                    matchesChip = ruleAllowed;
                    break;
                case FILTER_DISABLED:
                    matchesChip = !ruleAllowed;
                    break;
                case FILTER_SYSTEM:
                    matchesChip = item.isSystemApp && !item.isWorkProfile;
                    break;
                case FILTER_WORK:
                    matchesChip = item.isWorkProfile;
                    break;
                case FILTER_USER:
                default:
                    matchesChip = !item.isSystemApp && !item.isWorkProfile;
                    break;
            }

            if (!matchesChip) continue;

            if (!currentQuery.isEmpty()) {
                boolean matchesQuery = item.appName.toLowerCase(Locale.getDefault()).contains(currentQuery)
                        || item.packageName.toLowerCase(Locale.getDefault()).contains(currentQuery);
                if (!matchesQuery) continue;
            }

            filteredApps.add(item);
        }

        adapter.notifyDataSetChanged();
        boolean isEmpty = filteredApps.isEmpty();
        binding.layoutEmpty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        binding.recyclerMediaCaptureApps.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private void onAppToggleChanged(int adapterPos, AppRuleItem item, boolean enabled,
                                    AppRuleAdapter.ViewHolder holder) {
        setAppRuleEnabled(item.packageName, enabled);
        bindStatusText(holder.binding, isGlobalRuleEnabled(), enabled);
        for (int i = 0; i < filteredApps.size(); i++) {
            if (i != adapterPos && item.packageName.equals(filteredApps.get(i).packageName)) {
                adapter.notifyItemChanged(i);
            }
        }
    }

    private void bindStatusText(ItemMediaCaptureAppBinding itemBinding, boolean globalEnabled, boolean ruleAllowed) {
        if (!ruleAllowed) {
            itemBinding.tvCaptureStatus.setText(getStatusDisabledRes());
            itemBinding.tvCaptureStatus.setTextColor(MaterialColors.getColor(
                    this, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY));
        } else if (!globalEnabled) {
            itemBinding.tvCaptureStatus.setText(getStatusPausedRes());
            itemBinding.tvCaptureStatus.setTextColor(MaterialColors.getColor(
                    this, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY));
        } else {
            itemBinding.tvCaptureStatus.setText(getStatusEnabledRes());
            itemBinding.tvCaptureStatus.setTextColor(MaterialColors.getColor(
                    this, com.google.android.material.R.attr.colorPrimary, Color.BLUE));
        }
    }

    private class AppRuleAdapter extends RecyclerView.Adapter<AppRuleAdapter.ViewHolder> {

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemMediaCaptureAppBinding itemBinding = ItemMediaCaptureAppBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new ViewHolder(itemBinding);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            AppRuleItem item = filteredApps.get(position);
            boolean globalEnabled = isGlobalRuleEnabled();
            boolean ruleAllowed = isAppAllowedByRule(item.packageName);

            holder.binding.tvAppName.setText(item.appName);
            holder.binding.tvWorkBadge.setVisibility(item.isWorkProfile ? View.VISIBLE : View.GONE);

            AppIconLoader.getInstance(BasePackageToggleRulesActivity.this).loadInto(
                    holder.binding.ivAppIcon,
                    item.packageName,
                    item.userId,
                    android.R.drawable.sym_def_app_icon
            );

            bindStatusText(holder.binding, globalEnabled, ruleAllowed);

            holder.binding.switchAppMediaCapture.setAlpha(globalEnabled ? 1.0f : 0.65f);
            holder.binding.switchAppMediaCapture.setOnCheckedChangeListener(null);
            holder.binding.switchAppMediaCapture.setChecked(ruleAllowed);
            holder.binding.switchAppMediaCapture.setOnCheckedChangeListener((buttonView, isChecked) -> {
                int pos = holder.getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                onAppToggleChanged(pos, filteredApps.get(pos), isChecked, holder);
            });

            holder.binding.cardMediaCaptureApp.setOnClickListener(v ->
                    holder.binding.switchAppMediaCapture.toggle());
        }

        @Override
        public int getItemCount() {
            return filteredApps.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            final ItemMediaCaptureAppBinding binding;

            ViewHolder(ItemMediaCaptureAppBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }
        }
    }
}
