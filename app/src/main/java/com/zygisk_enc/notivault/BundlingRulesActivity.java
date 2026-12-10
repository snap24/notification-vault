package com.zygisk_enc.notivault;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.os.UserHandle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.zygisk_enc.notivault.databinding.ActivityBundlingRulesBinding;
import com.zygisk_enc.notivault.databinding.ItemBundlingAppBinding;
import com.zygisk_enc.notivault.util.AppExecutor;
import com.zygisk_enc.notivault.util.AppIconLoader;
import com.zygisk_enc.notivault.util.BundleManager;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.util.ProfileUtil;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Manages global notification bundling toggle, bulk Bundle All / Debundle All actions,
 * and per-app bundling rules across personal, system, and work profiles.
 */
public class BundlingRulesActivity extends BaseActivity {

    private static final int FILTER_USER = 0;
    private static final int FILTER_UNBUNDLED = 1;
    private static final int FILTER_SYSTEM = 2;
    private static final int FILTER_WORK = 3;

    private ActivityBundlingRulesBinding binding;
    private final List<AppBundleItem> allApps = new ArrayList<>();
    private final List<AppBundleItem> filteredApps = new ArrayList<>();
    private BundlingAdapter adapter;

    private int currentFilter = FILTER_USER;
    private String currentQuery = "";
    private boolean suppressMasterListener = false;

    static class AppBundleItem {
        final String packageName;
        final String appName;
        final boolean isSystemApp;
        final boolean isWorkProfile;
        final int userId;

        AppBundleItem(String packageName, String appName, boolean isSystemApp, boolean isWorkProfile, int userId) {
            this.packageName = packageName;
            this.appName = appName;
            this.isSystemApp = isSystemApp;
            this.isWorkProfile = isWorkProfile;
            this.userId = userId;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityBundlingRulesBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        adapter = new BundlingAdapter();
        binding.recyclerBundlingApps.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerBundlingApps.setAdapter(adapter);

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

    private void setupMasterControls() {
        syncMasterUi();

        binding.switchGlobalBundling.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (suppressMasterListener) return;

            setProgressVisible(isChecked, isChecked ? 0 : 100);
            BundleManager.setGlobalBundlingEnabled(this, isChecked, new BundleManager.BundlingCallback() {
                @Override
                public void onProgress(int progress) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (isChecked) {
                            binding.progressBundling.setIndeterminate(false);
                            binding.progressBundling.setProgress(progress);
                        }
                    });
                }

                @Override
                public void onComplete() {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        setProgressVisible(false, 0);
                        syncMasterUi();
                        adapter.notifyDataSetChanged();
                        Toast.makeText(
                                BundlingRulesActivity.this,
                                isChecked ? R.string.toast_bundling_enabled : R.string.toast_bundling_disabled,
                                Toast.LENGTH_SHORT
                        ).show();
                    });
                }

                @Override
                public void onError(Exception e) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        setProgressVisible(false, 0);
                        syncMasterUi();
                        adapter.notifyDataSetChanged();
                    });
                }
            });

            syncMasterUi();
            adapter.notifyDataSetChanged();
        });

        binding.btnBundleAll.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.bundling_dialog_bundle_all_title)
                .setMessage(R.string.bundling_dialog_bundle_all_message)
                .setPositiveButton(R.string.action_bundle_all, (d, w) -> performBundleAll())
                .setNegativeButton(android.R.string.cancel, null)
                .show());

        binding.btnDebundleAll.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.bundling_dialog_debundle_all_title)
                .setMessage(R.string.bundling_dialog_debundle_all_message)
                .setPositiveButton(R.string.action_debundle_all, (d, w) -> performDebundleAll())
                .setNegativeButton(android.R.string.cancel, null)
                .show());
    }

    private void performBundleAll() {
        setBulkActionsEnabled(false);
        setProgressVisible(true, 0);

        BundleManager.bundleAll(this, new BundleManager.BundlingCallback() {
            @Override
            public void onProgress(int progress) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    binding.progressBundling.setIndeterminate(false);
                    binding.progressBundling.setProgress(progress);
                });
            }

            @Override
            public void onComplete() {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setBulkActionsEnabled(true);
                    setProgressVisible(false, 0);
                    syncMasterUi();
                    applyFilter();
                    Toast.makeText(BundlingRulesActivity.this, R.string.toast_bundling_complete, Toast.LENGTH_SHORT).show();
                });
            }

            @Override
            public void onError(Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setBulkActionsEnabled(true);
                    setProgressVisible(false, 0);
                    syncMasterUi();
                });
            }
        });
    }

    private void performDebundleAll() {
        setBulkActionsEnabled(false);
        binding.progressBundling.setIndeterminate(true);
        binding.progressBundling.setVisibility(View.VISIBLE);

        BundleManager.debundleAll(this, new BundleManager.BundlingCallback() {
            @Override
            public void onProgress(int progress) {}

            @Override
            public void onComplete() {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setBulkActionsEnabled(true);
                    setProgressVisible(false, 0);
                    syncMasterUi();
                    applyFilter();
                    Toast.makeText(BundlingRulesActivity.this, R.string.toast_debundle_all_complete, Toast.LENGTH_SHORT).show();
                });
            }

            @Override
            public void onError(Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setBulkActionsEnabled(true);
                    setProgressVisible(false, 0);
                });
            }
        });
    }

    private void setBulkActionsEnabled(boolean enabled) {
        binding.btnBundleAll.setEnabled(enabled);
        binding.btnDebundleAll.setEnabled(enabled);
        binding.switchGlobalBundling.setEnabled(enabled);
    }

    private void setProgressVisible(boolean visible, int progress) {
        if (!visible) {
            binding.progressBundling.setVisibility(View.GONE);
            return;
        }
        binding.progressBundling.setIndeterminate(false);
        binding.progressBundling.setProgress(progress);
        binding.progressBundling.setVisibility(View.VISIBLE);
    }

    private void syncMasterUi() {
        boolean globalEnabled = PreferenceUtil.isBundlingEnabled(this);
        suppressMasterListener = true;
        binding.switchGlobalBundling.setChecked(globalEnabled);
        suppressMasterListener = false;
        binding.tvMasterDesc.setText(globalEnabled
                ? R.string.bundling_master_toggle_desc_on
                : R.string.bundling_master_toggle_desc_off);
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
            if (checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            if (id == R.id.chip_user_apps) {
                currentFilter = FILTER_USER;
            } else if (id == R.id.chip_unbundled_apps) {
                currentFilter = FILTER_UNBUNDLED;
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
        binding.recyclerBundlingApps.setVisibility(View.GONE);
        binding.layoutEmpty.setVisibility(View.GONE);

        AppExecutor.execute(() -> {
            PackageManager pm = getPackageManager();
            List<AppBundleItem> loaded = new ArrayList<>();
            Set<String> personalPackages = new HashSet<>();
            Set<String> seenWorkPackages = new HashSet<>();
            boolean hasWorkApps = false;

            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            for (ApplicationInfo appInfo : apps) {
                String pkg = appInfo.packageName;
                if (pkg == null || pkg.equals(getPackageName()) || !personalPackages.add(pkg)) {
                    continue;
                }
                boolean isSystem = (appInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                String label = pm.getApplicationLabel(appInfo).toString();
                loaded.add(new AppBundleItem(pkg, label, isSystem, false, 0));
            }

            try {
                LauncherApps launcherApps = (LauncherApps) getSystemService(Context.LAUNCHER_APPS_SERVICE);
                if (launcherApps != null) {
                    List<UserHandle> profiles = ProfileUtil.getAllProfiles(this);
                    for (UserHandle profile : profiles) {
                        int uid = ProfileUtil.getUserId(profile);
                        if (ProfileUtil.isWorkProfile(this, uid)) {
                            List<LauncherActivityInfo> actList = launcherApps.getActivityList(null, profile);
                            if (actList != null) {
                                for (LauncherActivityInfo act : actList) {
                                    String pkg = act.getApplicationInfo().packageName;
                                    if (pkg == null || pkg.equals(getPackageName()) || !seenWorkPackages.add(pkg)) {
                                        continue;
                                    }
                                    boolean isSystem = (act.getApplicationInfo().flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                                    String label = ProfileUtil.getAppLabel(this, pkg, uid, act.getLabel().toString());
                                    loaded.add(new AppBundleItem(pkg, label, isSystem, true, uid));
                                    hasWorkApps = true;
                                }
                            }
                        }
                    }
                }
            } catch (Exception ignored) {}

            loaded.sort((a, b) -> {
                int cmp = a.appName.compareToIgnoreCase(b.appName);
                if (cmp != 0) return cmp;
                return Boolean.compare(a.isWorkProfile, b.isWorkProfile);
            });

            final boolean showWorkChip = hasWorkApps;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                allApps.clear();
                allApps.addAll(loaded);
                binding.layoutLoading.setVisibility(View.GONE);
                binding.chipWorkApps.setVisibility(showWorkChip ? View.VISIBLE : View.GONE);
                applyFilter();
            });
        });
    }

    private void applyFilter() {
        filteredApps.clear();

        final boolean defaultAll = PreferenceUtil.isBundlingDefaultAll(this);
        final Set<String> excludedPackages = defaultAll
                ? PreferenceUtil.getBundlingExcludedPackages(this)
                : null;
        final Set<String> includedPackages = !defaultAll
                ? PreferenceUtil.getBundlingIncludedPackages(this)
                : null;

        for (AppBundleItem item : allApps) {
            boolean matchesChip;
            switch (currentFilter) {
                case FILTER_UNBUNDLED:
                    boolean ruleAllowed = defaultAll
                            ? !excludedPackages.contains(item.packageName)
                            : includedPackages.contains(item.packageName);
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
        binding.recyclerBundlingApps.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private void onAppToggleChanged(int adapterPos, AppBundleItem item, boolean enabled,
                                    BundlingAdapter.ViewHolder holder) {
        if (enabled) {
            BundleManager.bundlePackage(this, item.packageName, null);
        } else {
            BundleManager.debundlePackage(this, item.packageName, null);
        }
        bindStatusText(holder.binding, PreferenceUtil.isBundlingEnabled(this), enabled);
        for (int i = 0; i < filteredApps.size(); i++) {
            if (i != adapterPos && item.packageName.equals(filteredApps.get(i).packageName)) {
                adapter.notifyItemChanged(i);
            }
        }
    }

    private void bindStatusText(ItemBundlingAppBinding itemBinding, boolean globalEnabled, boolean ruleAllowed) {
        if (!ruleAllowed) {
            itemBinding.tvBundleStatus.setText(R.string.bundling_status_disabled);
            itemBinding.tvBundleStatus.setTextColor(MaterialColors.getColor(
                    this, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY));
        } else if (!globalEnabled) {
            itemBinding.tvBundleStatus.setText(R.string.bundling_status_paused);
            itemBinding.tvBundleStatus.setTextColor(MaterialColors.getColor(
                    this, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY));
        } else {
            itemBinding.tvBundleStatus.setText(R.string.bundling_status_enabled);
            itemBinding.tvBundleStatus.setTextColor(MaterialColors.getColor(
                    this, com.google.android.material.R.attr.colorPrimary, Color.BLUE));
        }
    }

    private class BundlingAdapter extends RecyclerView.Adapter<BundlingAdapter.ViewHolder> {

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemBundlingAppBinding itemBinding = ItemBundlingAppBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new ViewHolder(itemBinding);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            AppBundleItem item = filteredApps.get(position);
            boolean globalEnabled = PreferenceUtil.isBundlingEnabled(BundlingRulesActivity.this);
            boolean ruleAllowed = PreferenceUtil.isAppBundlingAllowedByRule(BundlingRulesActivity.this, item.packageName);

            holder.binding.tvAppName.setText(item.appName);
            holder.binding.tvPackageName.setText(item.packageName);

            AppIconLoader.getInstance(BundlingRulesActivity.this).loadInto(
                    holder.binding.ivAppIcon,
                    item.packageName,
                    item.userId,
                    android.R.drawable.sym_def_app_icon
            );

            bindStatusText(holder.binding, globalEnabled, ruleAllowed);

            holder.binding.switchAppBundling.setAlpha(globalEnabled ? 1.0f : 0.65f);
            holder.binding.switchAppBundling.setOnCheckedChangeListener(null);
            holder.binding.switchAppBundling.setChecked(ruleAllowed);
            holder.binding.switchAppBundling.setOnCheckedChangeListener((buttonView, isChecked) -> {
                int pos = holder.getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                onAppToggleChanged(pos, filteredApps.get(pos), isChecked, holder);
            });

            holder.binding.getRoot().setOnClickListener(v -> holder.binding.switchAppBundling.toggle());
        }

        @Override
        public int getItemCount() {
            return filteredApps.size();
        }

        class ViewHolder extends RecyclerView.ViewHolder {
            final ItemBundlingAppBinding binding;

            ViewHolder(ItemBundlingAppBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }
        }
    }
}
