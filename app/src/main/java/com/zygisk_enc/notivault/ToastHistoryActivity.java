package com.zygisk_enc.notivault;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.zygisk_enc.notivault.adapter.ToastAdapter;
import com.zygisk_enc.notivault.databinding.ActivityToastHistoryBinding;
import com.zygisk_enc.notivault.dialog.MultiDateDeleteDialog;
import com.zygisk_enc.notivault.util.MultiDateCalendarLogic;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.viewmodel.ToastViewModel;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

public class ToastHistoryActivity extends BaseActivity {

    private static final String STATE_FORMATTED_DATE_FILTER = "state_formatted_date_filter";

    private ActivityToastHistoryBinding binding;
    private ToastViewModel viewModel;
    private ToastAdapter adapter;
    private Long oldestToastTimestamp = null;
    private String formattedDateFilter = null;
    private boolean isLoadingPage = false;
    private boolean shouldResetScroll = false;
    private boolean isToastRevealed = false;
    private android.app.Dialog activeToastDialog = null;
    private final android.os.Handler progressHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable hideProgressRunnable = null;
    private java.util.List<com.zygisk_enc.notivault.database.ToastEntity> lastSubmittedToasts = null;

    private final ActivityResultLauncher<Intent> appFilterLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    boolean showAll = result.getData().getBooleanExtra(ToastAppFilterActivity.EXTRA_SHOW_ALL, false);
                    String selectedPackage = result.getData().getStringExtra(ToastAppFilterActivity.EXTRA_SELECTED_PACKAGE);
                    shouldResetScroll = true;
                    if (showAll) {
                        viewModel.resetAllFilters();
                        formattedDateFilter = null;
                    } else if (selectedPackage != null) {
                        viewModel.setFilterPackage(selectedPackage);
                    }
                    updateFilterDisplay();
                }
            }
    );

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityToastHistoryBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        if (savedInstanceState != null) {
            formattedDateFilter = savedInstanceState.getString(STATE_FORMATTED_DATE_FILTER);
        }

        setSupportActionBar(binding.toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        binding.toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());

        viewModel = new ViewModelProvider(this).get(ToastViewModel.class);

        // Bind Source Button
        binding.btnViewSource.setOnClickListener(v ->
                BaseActivity.openExternalUrl(this, BaseActivity.SOURCE_REPO_URL));

        binding.btnToolbarAccessibilityAlert.setOnClickListener(v -> {
            com.zygisk_enc.notivault.util.PreferenceUtil.openAccessibilitySettings(this);
        });

        setupRecyclerView();
        setupVisibilityToggle();
        setupAppPicker();
        setupDatePicker();
        setupClearAll();

        binding.btnGrantAccessibility.setOnClickListener(v -> {
            try {
                Intent intent = new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
                startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(this, R.string.toast_open_accessibility_failed, Toast.LENGTH_SHORT).show();
            }
        });

        viewModel.getToasts().observe(this, toasts -> updateUI());
        viewModel.getIsLoading().observe(this, loading -> updateUI());

        hideProgressRunnable = () -> {
            if (!isFinishing() && !isDestroyed() && binding != null && binding.cardToolbarDecryption != null) {
                binding.cardToolbarDecryption.animate().cancel();
                binding.cardToolbarDecryption.animate().alpha(0f).setDuration(180).withEndAction(() -> {
                    if (!isFinishing() && !isDestroyed() && binding != null) {
                        binding.cardToolbarDecryption.setVisibility(View.GONE);
                    }
                }).start();
            }
        };

        viewModel.getLoadProgress().observe(this, progress -> {
            if (binding == null) return;
            boolean shouldShow = progress != null && progress >= 0;
            if (shouldShow) {
                progressHandler.removeCallbacks(hideProgressRunnable);
                if (binding.cardToolbarDecryption.getVisibility() != View.VISIBLE) {
                    binding.cardToolbarDecryption.animate().cancel();
                    binding.cardToolbarDecryption.setAlpha(0f);
                    binding.cardToolbarDecryption.setVisibility(View.VISIBLE);
                    binding.cardToolbarDecryption.animate().alpha(1f).setDuration(120).start();
                }
                int p = Math.min(100, Math.max(0, progress));
                binding.progressToolbarDecryption.setProgressCompat(p, true);
                if (p == 100) {
                    progressHandler.postDelayed(hideProgressRunnable, 220);
                }
            } else {
                progressHandler.postDelayed(hideProgressRunnable, 220);
            }
        });

        viewModel.getScrollToTopEvent().observe(this, scroll -> {
            if (scroll != null && scroll && viewModel.isCurrentResultReady()) {
                shouldResetScroll = false;
                viewModel.clearScrollToTopEvent();
                animateScrollToTop();
            }
        });

        // Observe oldest toast timestamp for calendar picker constraints
        viewModel.getOldestTimestamp().observe(this, timestamp -> {
            oldestToastTimestamp = timestamp;
        });

        viewModel.getFilterSelectedDaysUtc().observe(this, days -> {
            if (days != null && !days.isEmpty()) {
                formattedDateFilter = MultiDateCalendarLogic.formatSelectedDatesSummary(days, Locale.getDefault());
            } else if (viewModel.getFilterDateStart().getValue() == null) {
                formattedDateFilter = null;
            }
            updateFilterDisplay();
        });

        updateFilterDisplay();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (formattedDateFilter != null) {
            outState.putString(STATE_FORMATTED_DATE_FILTER, formattedDateFilter);
        }
    }

    private void animateScrollToTop() {
        if (binding == null) return;
        binding.recyclerView.animate().cancel();
        binding.recyclerView.stopScroll();
        if (binding.appBarLayout != null) {
            binding.appBarLayout.setExpanded(true, true);
        }
        LinearLayoutManager lm = (LinearLayoutManager) binding.recyclerView.getLayoutManager();
        if (lm != null) {
            lm.scrollToPositionWithOffset(0, 0);
        } else {
            binding.recyclerView.scrollToPosition(0);
        }

        float slideDistance = 24 * getResources().getDisplayMetrics().density;
        binding.recyclerView.setTranslationY(slideDistance);
        binding.recyclerView.setAlpha(0.3f);
        binding.recyclerView.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(220)
                .setInterpolator(new androidx.interpolator.view.animation.FastOutSlowInInterpolator())
                .start();
    }

    private void updateUI() {
        if (!viewModel.isCurrentResultReady()) {
            return;
        }
        java.util.List<com.zygisk_enc.notivault.database.ToastEntity> toasts = viewModel.getToasts().getValue();
        Boolean isLoading = viewModel.getIsLoading().getValue();
        if (isLoading == null) isLoading = false;

        boolean isAccessibilityEnabled = isAccessibilityServiceEnabled();
        binding.btnToolbarAccessibilityAlert.setVisibility(isAccessibilityEnabled ? View.GONE : View.VISIBLE);

        if (toasts == null || toasts.isEmpty()) {
            lastSubmittedToasts = toasts;
            shouldResetScroll = false;
            viewModel.clearScrollToTopEvent();
            binding.recyclerView.setVisibility(View.GONE);
            binding.emptyState.setVisibility(View.VISIBLE);
            
            if (!isAccessibilityEnabled) {
                binding.tvEmptyTitle.setText(R.string.empty_toasts_title);
                binding.tvAccessibilityHint.setText(R.string.empty_toasts_desc);
                binding.btnGrantAccessibility.setVisibility(View.VISIBLE);
            } else if (isLoading) {
                binding.tvEmptyTitle.setText(R.string.loading_toasts);
                binding.tvAccessibilityHint.setText(R.string.decrypting_secure_log);
                binding.btnGrantAccessibility.setVisibility(View.GONE);
            } else {
                binding.tvEmptyTitle.setText(R.string.empty_toasts_title);
                binding.tvAccessibilityHint.setText(R.string.toasts_active_desc);
                binding.btnGrantAccessibility.setVisibility(View.GONE);
            }
        } else {
            binding.recyclerView.setVisibility(View.VISIBLE);
            binding.emptyState.setVisibility(View.GONE);
            if (toasts == lastSubmittedToasts) {
                Boolean scroll = viewModel.getScrollToTopEvent().getValue();
                if ((scroll != null && scroll) || shouldResetScroll) {
                    shouldResetScroll = false;
                    viewModel.clearScrollToTopEvent();
                    animateScrollToTop();
                }
                return;
            }
            lastSubmittedToasts = toasts;
            adapter.submitList(toasts, () -> {
                if (binding == null) return;
                isLoadingPage = false;
                Boolean scroll = viewModel.getScrollToTopEvent().getValue();
                if ((scroll != null && scroll) || shouldResetScroll) {
                    shouldResetScroll = false;
                    viewModel.clearScrollToTopEvent();
                    animateScrollToTop();
                }
                // Auto-load next page if the list doesn't fill the screen and more data exists
                if (!binding.recyclerView.canScrollVertically(1)
                        && !binding.recyclerView.canScrollVertically(-1)) {
                    Integer currentLimit = viewModel.getFilterLimit().getValue();
                    java.util.List<com.zygisk_enc.notivault.database.ToastEntity> currentList = viewModel.getToasts().getValue();
                    int rawCount = currentList != null ? currentList.size() : 0;
                    if (!isLoadingPage && currentLimit != null && rawCount >= currentLimit) {
                        isLoadingPage = true;
                        viewModel.loadNextPage();
                    }
                }
            });
        }
    }

    private void setupRecyclerView() {
        adapter = new ToastAdapter();
        adapter.setRedactContent(com.zygisk_enc.notivault.util.PreferenceUtil.isContentRedactionEnabled(this));
        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        binding.recyclerView.setLayoutManager(layoutManager);
        binding.recyclerView.setAdapter(adapter);

        binding.recyclerView.addOnScrollListener(new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull androidx.recyclerview.widget.RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
                int visibleCount = layoutManager.getChildCount();
                int totalCount = layoutManager.getItemCount();
                int firstVisiblePos = layoutManager.findFirstVisibleItemPosition();

                int threshold = Math.max(0, totalCount - 250);
                if ((visibleCount + firstVisiblePos) >= threshold && firstVisiblePos >= 0) {
                    Integer currentLimit = viewModel.getFilterLimit().getValue();
                    java.util.List<com.zygisk_enc.notivault.database.ToastEntity> currentList = viewModel.getToasts().getValue();
                    int currentRawCount = currentList != null ? currentList.size() : totalCount;
                    if (!isLoadingPage && currentLimit != null && currentRawCount >= currentLimit) {
                        isLoadingPage = true;
                        viewModel.loadNextPage();
                    }
                }
            }
        });
    }

    private void setupAppPicker() {
        binding.btnFilterApp.setOnClickListener(v ->
                appFilterLauncher.launch(new Intent(this, ToastAppFilterActivity.class)));
        binding.btnFilterApp.setOnLongClickListener(v -> {
            shouldResetScroll = true;
            viewModel.setFilterPackage(null);
            updateFilterDisplay();
            Snackbar.make(binding.getRoot(), R.string.app_filter_cleared, Snackbar.LENGTH_SHORT).show();
            return true;
        });

        binding.chipActiveAppFilter.setOnCloseIconClickListener(v -> {
            shouldResetScroll = true;
            viewModel.setFilterPackage(null);
            updateFilterDisplay();
            Snackbar.make(binding.getRoot(), R.string.app_filter_cleared, Snackbar.LENGTH_SHORT).show();
        });

        binding.chipActiveDateFilter.setOnCloseIconClickListener(v -> {
            shouldResetScroll = true;
            viewModel.setDateFilter(null, null);
            formattedDateFilter = null;
            updateFilterDisplay();
            Snackbar.make(binding.getRoot(), R.string.date_filter_cleared, Snackbar.LENGTH_SHORT).show();
        });
    }

    private void updateFilterDisplay() {
        String pkg = viewModel.getFilterPackage().getValue();
        boolean hasAppFilter = (pkg != null && !pkg.isEmpty());
        boolean hasDateFilter = (formattedDateFilter != null && !formattedDateFilter.isEmpty());

        boolean hasAnyFilter = hasAppFilter || hasDateFilter;

        if (!hasAnyFilter) {
            binding.scrollActiveFilters.setVisibility(View.GONE);
            binding.btnReloadAll.setVisibility(View.GONE);
        } else {
            binding.scrollActiveFilters.setVisibility(View.VISIBLE);
            binding.btnReloadAll.setVisibility(View.VISIBLE);

            String appLabel = pkg;
            if (hasAppFilter) {
                try {
                    android.content.pm.ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg, 0);
                    CharSequence name = getPackageManager().getApplicationLabel(ai);
                    if (name != null && name.length() > 0) {
                        appLabel = name.toString();
                    }
                } catch (Exception ignored) {}

                binding.chipActiveAppFilter.setVisibility(View.VISIBLE);
                binding.chipActiveAppFilter.setText(getString(R.string.app_filter_format, appLabel));
            } else {
                binding.chipActiveAppFilter.setVisibility(View.GONE);
            }

            if (hasDateFilter) {
                binding.chipActiveDateFilter.setVisibility(View.VISIBLE);
                binding.chipActiveDateFilter.setText(getString(R.string.date_filter_format, formattedDateFilter));
            } else {
                binding.chipActiveDateFilter.setVisibility(View.GONE);
            }
        }
    }

    private void setupVisibilityToggle() {
        updateToastVisibilityButton();
        binding.btnToastToggleVisibility.setOnClickListener(v -> {
            if (!PreferenceUtil.isContentRedactionEnabled(this)) return;
            isToastRevealed = !isToastRevealed;
            updateToastVisibilityButton();
            if (adapter != null) {
                adapter.setRedactContent(!isToastRevealed);
            }
        });
    }

    private void updateToastVisibilityButton() {
        if (binding == null) return;
        boolean redactionOn = PreferenceUtil.isContentRedactionEnabled(this);
        if (!redactionOn) {
            isToastRevealed = false;
            binding.btnToastToggleVisibility.setVisibility(View.GONE);
            return;
        }
        binding.btnToastToggleVisibility.setVisibility(View.VISIBLE);
        binding.btnToastToggleVisibility.setText(
                isToastRevealed ? R.string.action_hide_bundle_content : R.string.action_view_bundle_content);
        binding.btnToastToggleVisibility.setIconResource(
                isToastRevealed ? R.drawable.ic_visibility_off : R.drawable.ic_visibility);
    }

    private void setupDatePicker() {
        binding.btnOpenCalendar.setOnClickListener(v -> {
            if (activeToastDialog != null && activeToastDialog.isShowing()) {
                return;
            }
            List<Long> preselected = viewModel.getFilterSelectedDaysUtc().getValue();
            if ((preselected == null || preselected.isEmpty()) && viewModel.getFilterDateStart().getValue() != null) {
                Calendar localCal = Calendar.getInstance();
                localCal.setTimeInMillis(viewModel.getFilterDateStart().getValue());
                preselected = java.util.Collections.singletonList(
                        MultiDateCalendarLogic.toUtcMidnightMillis(
                                localCal.get(Calendar.YEAR),
                                localCal.get(Calendar.MONTH),
                                localCal.get(Calendar.DAY_OF_MONTH)));
            }

            activeToastDialog = MultiDateDeleteDialog.showForFilter(
                    this,
                    viewModel::getLoggedLocalDatesBetween,
                    oldestToastTimestamp,
                    preselected,
                    new MultiDateDeleteDialog.Callbacks() {
                        @Override
                        public void onDeleteSelectedDays(@NonNull List<Long> selectedDaysUtc) {
                            activeToastDialog = null;
                            if (selectedDaysUtc.isEmpty()) return;
                            shouldResetScroll = true;
                            viewModel.setMultiDateFilter(selectedDaysUtc);
                            formattedDateFilter = MultiDateCalendarLogic.formatSelectedDatesSummary(
                                    selectedDaysUtc, Locale.getDefault());
                            updateFilterDisplay();
                        }

                        @Override
                        public void onClearAllRequested() {
                            activeToastDialog = null;
                            shouldResetScroll = true;
                            viewModel.setDateFilter(null, null);
                            formattedDateFilter = null;
                            updateFilterDisplay();
                        }
                    });
        });

        // Setup reload button click to clear all filters
        binding.btnReloadAll.setOnClickListener(v -> {
            shouldResetScroll = true;
            viewModel.resetAllFilters();
            formattedDateFilter = null;
            updateFilterDisplay();
            Snackbar.make(binding.getRoot(), R.string.filters_reset, Snackbar.LENGTH_SHORT).show();
        });

        binding.btnOpenCalendar.setOnLongClickListener(v -> {
            shouldResetScroll = true;
            viewModel.setDateFilter(null, null);
            formattedDateFilter = null;
            updateFilterDisplay();
            Snackbar.make(binding.getRoot(), R.string.date_filter_cleared, Snackbar.LENGTH_SHORT).show();
            return true;
        });
    }

    private void setupClearAll() {
        binding.btnClearAll.setOnClickListener(v -> {
            if (activeToastDialog != null && activeToastDialog.isShowing()) {
                return;
            }
            activeToastDialog = MultiDateDeleteDialog.show(
                    this,
                    viewModel::getLoggedLocalDatesBetween,
                    oldestToastTimestamp,
                    new MultiDateDeleteDialog.Callbacks() {
                        @Override
                        public void onDeleteSelectedDays(@NonNull List<Long> selectedDaysUtc) {
                            activeToastDialog = null;
                            if (selectedDaysUtc.isEmpty()) return;
                            confirmDeleteSelectedToastDays(selectedDaysUtc);
                        }

                        @Override
                        public void onClearAllRequested() {
                            activeToastDialog = null;
                            confirmClearAllToasts();
                        }
                    });
        });
    }

    private void confirmDeleteSelectedToastDays(@NonNull List<Long> selectedDaysUtc) {
        if (isFinishing() || isDestroyed() || selectedDaysUtc.isEmpty()) return;
        String summary = MultiDateCalendarLogic.formatSelectedDatesSummary(selectedDaysUtc, Locale.getDefault());
        int count = selectedDaysUtc.size();

        String title = count == 1
                ? getString(R.string.delete_logs_for_date_title, summary)
                : getString(R.string.delete_logs_for_multiple_dates_title, count);
        String message = count == 1
                ? getString(R.string.delete_toasts_for_date_message, summary)
                : getString(R.string.delete_toasts_for_multiple_dates_message, count, summary);
        String snackMsg = count == 1
                ? getString(R.string.snackbar_logs_deleted_date, summary)
                : getString(R.string.snackbar_logs_deleted_days_count, count);

        BaseActivity.showDialog(this, new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.clear, (d, w) -> {
                    viewModel.deleteByDays(selectedDaysUtc);
                    if (binding != null) {
                        Snackbar.make(binding.getRoot(), snackMsg, Snackbar.LENGTH_SHORT).show();
                    }
                }));
    }

    private void confirmClearAllToasts() {
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_clear_toasts, null);
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(ToastHistoryActivity.this)
                .setView(dialogView)
                .create();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            dialog.getWindow().setDimAmount(0.45f);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                dialog.getWindow().getAttributes().setBlurBehindRadius(28);
            }
        }

        dialogView.findViewById(R.id.btn_dialog_cancel).setOnClickListener(v1 -> dialog.dismiss());
        dialogView.findViewById(R.id.btn_dialog_confirm_clear).setOnClickListener(v1 -> {
            dialog.dismiss();
            viewModel.clearAllToasts();
            Toast.makeText(ToastHistoryActivity.this, R.string.toast_history_cleared, Toast.LENGTH_SHORT).show();
        });

        BaseActivity.showDialog(ToastHistoryActivity.this, dialog);
    }

    private boolean isAccessibilityServiceEnabled() {
        String expectedPackage = getPackageName();
        String expectedClass = com.zygisk_enc.notivault.service.ToastRecorderService.class.getName();
        
        String enabledServicesSetting = android.provider.Settings.Secure.getString(
                getContentResolver(), android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabledServicesSetting == null) return false;
        
        android.text.TextUtils.SimpleStringSplitter colonSplitter = new android.text.TextUtils.SimpleStringSplitter(':');
        colonSplitter.setString(enabledServicesSetting);
        while (colonSplitter.hasNext()) {
            String componentNameString = colonSplitter.next();
            android.content.ComponentName cn = android.content.ComponentName.unflattenFromString(componentNameString);
            if (cn != null && cn.getPackageName().equals(expectedPackage) 
                    && cn.getClassName().equals(expectedClass)) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (binding == null) return;
        if (adapter != null) {
            boolean shouldRedact = !isToastRevealed && PreferenceUtil.isContentRedactionEnabled(this);
            adapter.setRedactContent(shouldRedact);
        }
        updateToastVisibilityButton();
        boolean isAccessibilityEnabled = isAccessibilityServiceEnabled();
        binding.btnToolbarAccessibilityAlert.setVisibility(isAccessibilityEnabled ? View.GONE : View.VISIBLE);
        if (adapter != null && adapter.getItemCount() == 0) {
            if (isAccessibilityEnabled) {
                binding.tvAccessibilityHint.setText(R.string.toasts_active_desc);
                binding.btnGrantAccessibility.setVisibility(View.GONE);
            } else {
                binding.tvAccessibilityHint.setText(R.string.empty_toasts_desc);
                binding.btnGrantAccessibility.setVisibility(View.VISIBLE);
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        isToastRevealed = false;
        if (adapter != null) {
            adapter.clearRevealed();
            adapter.setRedactContent(PreferenceUtil.isContentRedactionEnabled(this));
        }
        updateToastVisibilityButton();
    }

    @Override
    protected void onDestroy() {
        if (activeToastDialog != null) {
            try {
                if (activeToastDialog.isShowing()) {
                    activeToastDialog.dismiss();
                }
            } catch (Exception ignored) {}
            activeToastDialog = null;
        }
        progressHandler.removeCallbacksAndMessages(null);
        hideProgressRunnable = null;
        if (binding != null) {
            binding.cardToolbarDecryption.animate().cancel();
            binding.recyclerView.animate().cancel();
            binding.recyclerView.setAdapter(null);
        }
        adapter = null;
        super.onDestroy();
        binding = null;
    }
}
