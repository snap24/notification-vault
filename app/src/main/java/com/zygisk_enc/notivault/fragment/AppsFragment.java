package com.zygisk_enc.notivault.fragment;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.zygisk_enc.notivault.AppRuleEditActivity;
import com.zygisk_enc.notivault.BaseActivity;
import com.zygisk_enc.notivault.MainActivity;
import com.zygisk_enc.notivault.MediaCleanupActivity;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.adapter.AppFilterAdapter;
import com.zygisk_enc.notivault.database.AppSummary;
import com.zygisk_enc.notivault.databinding.FragmentAppsBinding;
import com.zygisk_enc.notivault.util.AutoDeleteDialogHelper;
import com.zygisk_enc.notivault.util.BundleManager;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.viewmodel.NotificationViewModel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public class AppsFragment extends Fragment {

    private FragmentAppsBinding binding;
    private NotificationViewModel viewModel;
    private AppFilterAdapter adapter;
    private OnBackPressedCallback backPressedCallback;
    private OnBackPressedCallback searchBackPressedCallback;
    private TextWatcher searchTextWatcher;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentAppsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(NotificationViewModel.class);

        adapter = new AppFilterAdapter();
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.recyclerView.setItemViewCacheSize(25);
        viewModel.getBatchDeleteResultMessage().observe(getViewLifecycleOwner(), message -> {
            if (message != null && !message.isEmpty() && getContext() != null) {
                Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show();
                viewModel.clearBatchDeleteResultMessage();
            }
        });
        binding.recyclerView.setAdapter(adapter);

        // System back navigation callback when selection mode is active
        backPressedCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackProgressed(@NonNull androidx.activity.BackEventCompat backEvent) {
                if (binding != null) {
                    BaseActivity.applyPredictiveBackTransform(binding.layoutBatchActions, backEvent, 0.05f, 14f, 0.28f);
                }
            }

            @Override
            public void handleOnBackCancelled() {
                if (binding != null) {
                    BaseActivity.resetPredictiveBackTransform(binding.layoutBatchActions, true);
                }
            }

            @Override
            public void handleOnBackPressed() {
                if (binding != null) {
                    BaseActivity.resetPredictiveBackTransform(binding.layoutBatchActions, false);
                }
                exitSelectionMode();
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), backPressedCallback);

        searchBackPressedCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackProgressed(@NonNull androidx.activity.BackEventCompat backEvent) {
                if (binding != null) {
                    BaseActivity.applyPredictiveBackTransform(binding.tilSearchApps, backEvent, 0.04f, 12f, 0.25f);
                }
            }

            @Override
            public void handleOnBackCancelled() {
                if (binding != null) {
                    BaseActivity.resetPredictiveBackTransform(binding.tilSearchApps, true);
                }
            }

            @Override
            public void handleOnBackPressed() {
                if (binding == null) return;
                BaseActivity.resetPredictiveBackTransform(binding.tilSearchApps, false);
                binding.etSearchApps.setText("");
                binding.etSearchApps.clearFocus();
                android.view.inputmethod.InputMethodManager imm = 
                        (android.view.inputmethod.InputMethodManager) requireContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(binding.etSearchApps.getWindowToken(), 0);
                }
                setEnabled(false);
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), searchBackPressedCallback);

        binding.etSearchApps.setOnFocusChangeListener((v, hasFocus) -> {
            if (binding == null) return;
            String q = binding.etSearchApps.getText() != null ? binding.etSearchApps.getText().toString().trim() : "";
            if (searchBackPressedCallback != null) {
                searchBackPressedCallback.setEnabled(hasFocus || !q.isEmpty());
            }
        });

        adapter.setOnAppClickListener(this::openAppLogs);

        adapter.setOnAppLongClickListener(this::showAppActionsDialog);

        // Delete action button beside sort chips
        binding.btnTriggerDeleteApps.setOnClickListener(v -> {
            if (adapter.getItemCount() == 0) return;
            toggleSelectionMode();
        });

        // Media gallery & cleanup button beside Delete
        binding.btnOpenMedia.setOnClickListener(v -> {
            if (!isAdded()) return;
            startActivity(new Intent(requireContext(), MediaCleanupActivity.class));
        });

        // Selection changed listener
        adapter.setOnSelectionChangedListener((selectedCount, totalCount) -> {
            binding.tvSelectedCount.setText(getString(R.string.selected_count_format, selectedCount));
            binding.btnDeleteSelected.setEnabled(selectedCount > 0);
            binding.btnDeleteSelected.setAlpha(selectedCount > 0 ? 1.0f : 0.45f);

            binding.cbSelectAll.setOnCheckedChangeListener(null);
            binding.cbSelectAll.setChecked(totalCount > 0 && selectedCount == totalCount);
            setupSelectAllListener();
        });

        setupSelectAllListener();
        setupSortingChips();

        // Cancel selection button
        binding.btnCancelSelection.setOnClickListener(v -> exitSelectionMode());

        // Delete selected button
        binding.btnDeleteSelected.setOnClickListener(v -> {
            List<AppSummary> selected = adapter.getSelectedApps();
            if (selected.isEmpty()) return;

            Runnable proceedWithDeletion = () -> {
                int count = selected.size();
                String message = count == 1
                        ? getString(R.string.delete_app_logs_message_singular, count)
                        : getString(R.string.delete_app_logs_message_plural, count);

                BaseActivity.showDialog(requireContext(), new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.delete_app_logs_title)
                        .setMessage(message)
                        .setPositiveButton(R.string.delete, (dialog, which) -> {
                            String toastMsg = count == 1
                                    ? getString(R.string.toast_deleted_apps_logs_singular, count)
                                    : getString(R.string.toast_deleted_apps_logs_plural, count);
                            viewModel.deleteByAppSummaries(selected, toastMsg);
                            exitSelectionMode();
                        })
                        .setNegativeButton(R.string.cancel, null));
            };

            proceedWithDeletion.run();
        });

        if (searchTextWatcher != null) {
            binding.etSearchApps.removeTextChangedListener(searchTextWatcher);
        }
        searchTextWatcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (binding == null || adapter == null) return;
                String q = s != null ? s.toString().trim() : "";
                adapter.filter(q);
                if (binding.cardAppsTotalBadge != null) {
                    if (!q.isEmpty()) {
                        if (binding.cardAppsTotalBadge.getVisibility() != View.GONE) {
                            binding.cardAppsTotalBadge.setVisibility(View.GONE);
                        }
                    } else {
                        if (binding.cardAppsTotalBadge.getVisibility() != View.VISIBLE) {
                            binding.cardAppsTotalBadge.setVisibility(View.VISIBLE);
                        }
                    }
                }
                if (searchBackPressedCallback != null) {
                    searchBackPressedCallback.setEnabled(binding.etSearchApps.hasFocus() || !q.isEmpty());
                }
            }
            @Override
            public void afterTextChanged(Editable s) {}
        };
        binding.etSearchApps.addTextChangedListener(searchTextWatcher);

        viewModel.getAppSummaries().observe(getViewLifecycleOwner(), summaries -> {
            if (summaries == null || summaries.isEmpty()) {
                binding.emptyState.setVisibility(View.VISIBLE);
                binding.recyclerView.setVisibility(View.GONE);
                binding.tvTotalNotificationsBadge.setText(R.string.zero_alerts);
                adapter.submitList(new ArrayList<>());
                exitSelectionMode();
            } else {
                binding.emptyState.setVisibility(View.GONE);
                binding.recyclerView.setVisibility(View.VISIBLE);
                adapter.submitList(summaries);

                int totalAlerts = 0;
                for (AppSummary s : summaries) {
                    totalAlerts += s.count;
                }
                binding.tvTotalNotificationsBadge.setText(getString(R.string.total_notifications_badge_format, totalAlerts));
            }
        });
    }

    private void setupSortingChips() {
        binding.chipGroupSort.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            if (binding != null && binding.appBarApps != null) {
                binding.appBarApps.setExpanded(true, true);
            }
            int checkedId = checkedIds.get(0);

            if (checkedId == R.id.chip_sort_volume) {
                adapter.setSortMode(AppFilterAdapter.SORT_VOLUME_DESC);
            } else if (checkedId == R.id.chip_sort_name) {
                adapter.setSortMode(AppFilterAdapter.SORT_NAME_ASC);
            } else if (checkedId == R.id.chip_sort_least) {
                adapter.setSortMode(AppFilterAdapter.SORT_VOLUME_ASC);
            }
        });
    }

    private void showAppActionsDialog(AppSummary summary) {
        String appName = summary.appName != null ? summary.appName : summary.packageName;
        boolean ruleAllowed = PreferenceUtil.isAppBundlingAllowedByRule(requireContext(), summary.packageName);
        String bundleActionLabel = getString(ruleAllowed ? R.string.action_debundle_app : R.string.action_bundle_app);
        String[] options = new String[]{
                getString(R.string.action_view_all_notifications),
                getString(R.string.action_configure_rules),
                getString(R.string.action_set_auto_delete),
                bundleActionLabel,
                getString(R.string.action_clear_app_logs)
        };

        BaseActivity.showDialog(requireContext(), new MaterialAlertDialogBuilder(requireContext())
                .setTitle(appName)
                .setItems(options, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            openAppLogs(summary);
                            break;
                        case 1:
                            Intent ruleIntent = new Intent(requireContext(), AppRuleEditActivity.class);
                            ruleIntent.putExtra(AppRuleEditActivity.EXTRA_PACKAGE_NAME, summary.packageName);
                            ruleIntent.putExtra(AppRuleEditActivity.EXTRA_APP_NAME, appName);
                            ruleIntent.putExtra(AppRuleEditActivity.EXTRA_USER_ID, summary.userId);
                            startActivity(ruleIntent);
                            break;
                        case 2:
                            showAppAutoDeletePicker(summary);
                            break;
                        case 3:
                            toggleAppBundling(summary, appName, ruleAllowed);
                            break;
                        case 4:
                            confirmClearAppLogs(summary);
                            break;
                    }
                })
                .setNegativeButton(R.string.cancel, null));
    }

    private void toggleAppBundling(AppSummary summary, String appName, boolean currentlyAllowed) {
        Context appCtx = requireContext().getApplicationContext();
        if (currentlyAllowed) {
            BundleManager.debundlePackage(appCtx, summary.packageName, null);
            Toast.makeText(requireContext(), getString(R.string.toast_app_debundled, appName), Toast.LENGTH_SHORT).show();
        } else {
            boolean globalEnabled = PreferenceUtil.isBundlingEnabled(requireContext());
            BundleManager.bundlePackage(appCtx, summary.packageName, null);
            Toast.makeText(
                    requireContext(),
                    getString(globalEnabled ? R.string.toast_app_bundled : R.string.toast_app_bundled_rule_saved, appName),
                    Toast.LENGTH_SHORT
            ).show();
        }
    }

    private void showAppAutoDeletePicker(AppSummary summary) {
        int globalDays = PreferenceUtil.getGlobalAutoDeleteDays(requireContext());
        Integer currentRule = PreferenceUtil.getAppAutoDeleteRule(requireContext(), summary.packageName, summary.userId);
        String displayName = (summary.appName != null && !summary.appName.isEmpty())
                ? summary.appName
                : summary.packageName;
        String subtitle = com.zygisk_enc.notivault.util.ProfileUtil.isWorkProfile(requireContext(), summary.userId)
                ? summary.packageName + " • " + getString(R.string.badge_work)
                : summary.packageName;

        AutoDeleteDialogHelper.showAppRetentionSheet(
                requireContext(),
                summary.packageName,
                summary.userId,
                displayName,
                subtitle,
                globalDays,
                currentRule,
                newRule -> {
                    PreferenceUtil.setAppAutoDeleteRule(requireContext(), summary.packageName, summary.userId, newRule);
                    if (newRule == null) {
                        Toast.makeText(requireContext(), R.string.toast_using_global_default, Toast.LENGTH_SHORT).show();
                    } else if (newRule == -1) {
                        Toast.makeText(requireContext(), R.string.toast_never_auto_delete, Toast.LENGTH_SHORT).show();
                    } else if (newRule == 1) {
                        Toast.makeText(requireContext(), R.string.toast_auto_delete_set_1_day, Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(requireContext(), getString(R.string.toast_auto_delete_set_x_days, newRule), Toast.LENGTH_SHORT).show();
                    }
                }
        );
    }

    private void confirmClearAppLogs(AppSummary summary) {
        String appName = summary.appName != null ? summary.appName : summary.packageName;
        BaseActivity.showDialog(requireContext(), new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.delete_app_logs_title)
                .setMessage(getString(R.string.confirm_delete_app_logs_message, summary.count, appName))
                .setPositiveButton(R.string.delete, (dialog, which) -> {
                    viewModel.deleteByAppSummaries(
                            Collections.singletonList(summary),
                            getString(R.string.toast_cleared_logs_for_app, appName));
                })
                .setNegativeButton(R.string.cancel, null));
    }

    private void setupSelectAllListener() {
        binding.cbSelectAll.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked) {
                adapter.selectAll();
            } else {
                adapter.deselectAll();
            }
        });
    }

    private void toggleSelectionMode() {
        if (binding == null) return;
        boolean next = !adapter.isSelectionMode();
        if (binding.getRoot() instanceof ViewGroup) {
            androidx.transition.TransitionManager.beginDelayedTransition(
                    (ViewGroup) binding.getRoot(),
                    new androidx.transition.AutoTransition().setDuration(180));
        }
        adapter.setSelectionMode(next);
        binding.layoutBatchActions.setVisibility(next ? View.VISIBLE : View.GONE);
        binding.btnTriggerDeleteApps.setVisibility(next ? View.GONE : View.VISIBLE);
        binding.btnOpenMedia.setVisibility(next ? View.GONE : View.VISIBLE);
        backPressedCallback.setEnabled(next);
        if (next) {
            binding.appBarApps.setExpanded(true, true);
            binding.cbSelectAll.setChecked(false);
            binding.tvSelectedCount.setText(getString(R.string.selected_count_format, 0));
            binding.btnDeleteSelected.setEnabled(false);
            binding.btnDeleteSelected.setAlpha(0.45f);
        }
    }

    private void openAppLogs(AppSummary summary) {
        if (summary == null || summary.packageName == null) return;
        // Disable search Back interception immediately so the ViewPager2 transition to
        // Logs does not momentarily consume Back on AppsFragment before onPause runs.
        if (searchBackPressedCallback != null) {
            searchBackPressedCallback.setEnabled(false);
        }
        viewModel.showAppLogs(summary.packageName);
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).navigateToTab(MainActivity.TAB_HISTORY, true);
        }
    }

    private void exitSelectionMode() {
        if (binding == null) return;
        if (binding.getRoot() instanceof ViewGroup) {
            androidx.transition.TransitionManager.beginDelayedTransition(
                    (ViewGroup) binding.getRoot(),
                    new androidx.transition.AutoTransition().setDuration(180));
        }
        adapter.setSelectionMode(false);
        binding.layoutBatchActions.setVisibility(View.GONE);
        binding.btnTriggerDeleteApps.setVisibility(View.VISIBLE);
        binding.btnOpenMedia.setVisibility(View.VISIBLE);
        backPressedCallback.setEnabled(false);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (backPressedCallback != null && adapter != null) {
            backPressedCallback.setEnabled(adapter.isSelectionMode());
        }
        if (searchBackPressedCallback != null && binding != null) {
            String q = binding.etSearchApps.getText() != null ? binding.etSearchApps.getText().toString().trim() : "";
            searchBackPressedCallback.setEnabled(binding.etSearchApps.hasFocus() || !q.isEmpty());
        }
        if (viewModel != null) {
            viewModel.refreshAppSummaries();
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (backPressedCallback != null) {
            backPressedCallback.setEnabled(false);
        }
        if (searchBackPressedCallback != null) {
            searchBackPressedCallback.setEnabled(false);
        }
    }

    @Override
    public void onDestroyView() {
        if (binding != null) {
            if (searchTextWatcher != null) {
                binding.etSearchApps.removeTextChangedListener(searchTextWatcher);
                searchTextWatcher = null;
            }
            binding.recyclerView.setAdapter(null);
        }
        adapter = null;
        super.onDestroyView();
        binding = null;
    }
}
