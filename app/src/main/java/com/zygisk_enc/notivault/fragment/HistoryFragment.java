package com.zygisk_enc.notivault.fragment;

import com.zygisk_enc.notivault.MainActivity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.inputmethod.InputMethodManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.graphics.drawable.Drawable;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.File;
import android.widget.Toast;
import com.google.android.material.datepicker.MaterialDatePicker;
import java.util.Calendar;
import com.google.android.material.datepicker.CalendarConstraints;
import com.google.android.material.datepicker.DateValidatorPointBackward;
import com.google.android.material.datepicker.DateValidatorPointForward;
import com.google.android.material.datepicker.CompositeDateValidator;
import androidx.core.util.Pair;

import android.view.ViewGroup;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import com.zygisk_enc.notivault.util.AppExecutor;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.zygisk_enc.notivault.BaseActivity;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.adapter.NotificationAdapter;
import com.zygisk_enc.notivault.util.AppLockManager;
import com.zygisk_enc.notivault.util.BackupUtil;
import com.zygisk_enc.notivault.util.EncryptionHelper;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.util.RuleDialogHelper;
import com.zygisk_enc.notivault.database.NotificationEntity;
import com.zygisk_enc.notivault.databinding.FragmentHistoryBinding;
import com.zygisk_enc.notivault.util.DateUtils;
import com.zygisk_enc.notivault.viewmodel.NotificationViewModel;
import com.zygisk_enc.notivault.worker.DriveBackupWorker;
import androidx.biometric.BiometricPrompt;
import androidx.biometric.BiometricManager;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.List;

public class HistoryFragment extends Fragment {

    private static final String CLOUD_BACKUP_WORK_TAG = "cloud_backup_periodic";

    private FragmentHistoryBinding binding;
    private NotificationViewModel viewModel;
    private Long oldestNotificationTimestamp = null;
    private NotificationAdapter adapter;
    private int lockedPosition = -1;
    private int lockedOffset = 0;
    private boolean isViewingMessage = false;
    private androidx.activity.OnBackPressedCallback searchBackPressedCallback;
    private final android.os.Handler searchDebounceHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable searchDebounceRunnable;
    private int rawNotificationCount = 0;
    private boolean isLoadingPage = false;
    private boolean userHasScrolled = false;
    private String currentScrollingDateLabel = "";
    private boolean isSearchBoxScrolledAway = false;
    private long listBuildGeneration = 0;
    private boolean contentRendered = false;
    private boolean viewJustCreated = true;
    private List<NotificationEntity> lastRenderedRawList = null;
    private long lastRenderedBundlingVersion = -1L;

    // Only reveal the "Unlocking Encrypted Vault" state if loading is actually slow,
    // so cached content never flashes a loading screen for one or two frames.
    private static final long LOADING_OVERLAY_DELAY_MS = 120L;

    // Histories at or below this size are cheap enough to build on the main thread, so a
    // small feed appears in the same frame instead of hopping to a background thread and back.
    private static final int SYNC_BUILD_THRESHOLD = 300;
    private final Runnable showLoadingRunnable = () -> {
        if (binding == null || contentRendered) return;
        binding.layoutFeedLoading.setVisibility(View.VISIBLE);
        binding.layoutFeedLoading.setAlpha(1f);
    };

    // SAF folder picker for cloud backup destination
    private final ActivityResultLauncher<Uri> folderPickerLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(),
            uri -> {
                AppLockManager.setExpectingActivityResult(false);
                if (uri == null) return;
                // Take persistent read+write permission so WorkManager can write on schedule
                requireContext().getContentResolver().takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                );
                PreferenceUtil.setCloudBackupUri(requireContext(), uri.toString());
                showCloudBackupConfigDialog();
            }
    );

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentHistoryBinding.inflate(inflater, container, false);
        viewJustCreated = true;
        contentRendered = false;
        isLoadingPage = false;
        lastRenderedRawList = null;
        lastRenderedBundlingVersion = -1L;
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(NotificationViewModel.class);

        setupRecyclerView();
        renderCachedSnapshotIfAvailable();
        setupSearchBar();
        setupSwipeToDelete();
        setupSwipeToRefresh();
        observeNotifications();

        binding.chipAppRules.setOnClickListener(v -> {
            Intent intent = new Intent(requireContext(), com.zygisk_enc.notivault.AppRulesActivity.class);
            startActivity(intent);
        });

        binding.chipToastsHistory.setOnClickListener(v -> {
            android.content.Intent intent = new android.content.Intent(requireContext(), com.zygisk_enc.notivault.ToastHistoryActivity.class);
            startActivity(intent);
        });

        binding.chipCloudBackup.setOnClickListener(v -> showCloudBackupDialog());
        binding.chipClearLogs.setOnClickListener(v -> showDeleteCalendar());

        viewModel.getFilterFavorites().observe(getViewLifecycleOwner(), favsOnly -> {
            androidx.appcompat.app.ActionBar actionBar =
                    ((androidx.appcompat.app.AppCompatActivity) requireActivity()).getSupportActionBar();
            if (actionBar != null) {
                if (favsOnly != null && favsOnly) {
                    actionBar.setSubtitle(R.string.pref_favorites_title);
                } else {
                    actionBar.setSubtitle(null);
                }
            }
        });

        binding.recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                super.onScrollStateChanged(recyclerView, newState);
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING || newState == RecyclerView.SCROLL_STATE_SETTLING) {
                    userHasScrolled = true;
                }
            }

            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
                if (Math.abs(dy) > 2) {
                    userHasScrolled = true;
                }
                LinearLayoutManager layout = (LinearLayoutManager) recyclerView.getLayoutManager();
                if (layout != null) {
                    int visibleCount = layout.getChildCount();
                    int totalCount = layout.getItemCount();
                    int firstVisiblePos = layout.findFirstVisibleItemPosition();

                    updateScrollingDateBadge(firstVisiblePos);

                    // Prefetch threshold: trigger next page load when 250 items remain
                    int threshold = Math.max(0, totalCount - 250);
                    if ((visibleCount + firstVisiblePos) >= threshold && firstVisiblePos >= 0) {
                        Integer currentLimit = viewModel.getFilterLimit().getValue();
                        // Guard against concurrent multiple updates until current limit is loaded
                        if (!isLoadingPage && currentLimit != null && rawNotificationCount >= currentLimit) {
                            isLoadingPage = true;
                            // Capture the exact position and offset at trigger time
                            lockedPosition = firstVisiblePos;
                            android.view.View firstVisibleView = layout.findViewByPosition(firstVisiblePos);
                            if (firstVisibleView != null) {
                                lockedOffset = firstVisibleView.getTop() - recyclerView.getPaddingTop();
                            } else {
                                lockedOffset = 0;
                            }
                            viewModel.loadNextPage();
                        }
                    }
                }
            }
        });
    }

    private final Runnable stopRefreshRunnable = () -> {
        if (binding != null) {
            binding.swipeRefresh.setRefreshing(false);
        }
    };

    private void setupSwipeToRefresh() {
        binding.swipeRefresh.setOnRefreshListener(() -> {
            userHasScrolled = false;
            // Reset filters to show all notifications on refresh
            viewModel.resetAllFilters();
            closeSearchBox();
            binding.recyclerView.scrollToPosition(0);

            binding.swipeRefresh.removeCallbacks(stopRefreshRunnable);
            binding.swipeRefresh.postDelayed(stopRefreshRunnable, 600);
        });
    }

    private void setupRecyclerView() {
        adapter = new NotificationAdapter();
        adapter.setShowReadUnreadStatus(PreferenceUtil.isShowReadUnreadEnabled(requireContext()));
        binding.recyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.recyclerView.setItemViewCacheSize(25);
        binding.recyclerView.setAdapter(adapter);

        // Disable change animations to prevent item update animations from shifting scroll position
        androidx.recyclerview.widget.RecyclerView.ItemAnimator animator = binding.recyclerView.getItemAnimator();
        if (animator instanceof androidx.recyclerview.widget.SimpleItemAnimator) {
            ((androidx.recyclerview.widget.SimpleItemAnimator) animator).setSupportsChangeAnimations(false);
        }

        adapter.setOnItemClickListener(new NotificationAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(NotificationEntity entity) {
                viewModel.markAsRead(entity.id);
                showDetailDialog(entity);
            }

            @Override
            public void onItemLongClick(NotificationEntity entity) {
                String decTitle = EncryptionHelper.decrypt(entity.title);
                String decText = EncryptionHelper.decrypt(entity.text);
                String content = decTitle + (decText.isEmpty() ? "" : "\n" + decText);
                ClipboardManager clipboard = (ClipboardManager)
                        requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
                ClipData clip = ClipData.newPlainText("notification", content);
                clipboard.setPrimaryClip(clip);
                showAnchoredSnackbar(Snackbar.make(binding.getRoot(), R.string.copied_to_clipboard, Snackbar.LENGTH_SHORT));
            }

            @Override
            public void onDeleteClick(NotificationEntity entity) {
                viewModel.deleteById(entity.id);
            }

            @Override
            public void onFavoriteClick(NotificationEntity entity) {
                if (entity == null) return;
                entity.isFavorite = !entity.isFavorite;
                viewModel.setFavorite(entity.id, entity.isFavorite);
                adapter.notifyDataSetChanged();
            }

            @Override
            public void onBundleClick(NotificationAdapter.NotificationBundle bundle) {
                showBundleDetailDialog(bundle);
            }

            @Override
            public void onBundleFavoriteClick(NotificationAdapter.NotificationBundle bundle) {
                if (bundle == null || bundle.notifications == null) return;
                boolean newFav = !bundle.hasFavorite();
                for (NotificationEntity entity : bundle.notifications) {
                    entity.isFavorite = newFav;
                    viewModel.setFavorite(entity.id, newFav);
                }
                adapter.notifyDataSetChanged();
            }
        });
    }

    /**
     * The ViewModel is activity-scoped, so when this fragment is recreated (e.g. tab switch)
     * the decrypted notification list is usually already in memory. Render it synchronously
     * before the first frame instead of flashing the loading overlay and fading the list in.
     */
    private void renderCachedSnapshotIfAvailable() {
        if (binding == null || viewModel == null) return;

        List<NotificationEntity> cached = viewModel.getNotifications().getValue();
        if (cached == null || !viewModel.isSnapshotCurrent(cached) || !snapshotMatchesCurrentFilters(cached)) {
            // Genuine first load, or a filter was just applied and the authoritative result
            // is still on its way. Never render the previous (broader) list in that case.
            // Show the loading state only if it takes noticeable time, otherwise a fast load
            // would still flash "Unlocking Encrypted Vault".
            showPendingFirstLoad();
            return;
        }

        contentRendered = true;
        binding.getRoot().removeCallbacks(showLoadingRunnable);
        binding.layoutFeedLoading.setVisibility(View.GONE);

        long currentBundlingVersion = PreferenceUtil.getBundlingConfigVersion(requireContext());
        if (cached.isEmpty()) {
            binding.recyclerView.setVisibility(View.GONE);
            binding.emptyState.setVisibility(View.VISIBLE);
            binding.emptyState.setAlpha(1f);
            lastRenderedBundlingVersion = currentBundlingVersion;
            adapter.submitList(new ArrayList<>());
            return;
        }

        binding.emptyState.setVisibility(View.GONE);
        binding.recyclerView.setVisibility(View.VISIBLE);
        binding.recyclerView.setAlpha(1f);
        adapter.submitList(buildListWithHeaders(requireContext(), cached));
        lastRenderedRawList = cached;
        lastRenderedBundlingVersion = currentBundlingVersion;
        updateScrollingDateBadge(0);
    }

    private void showPendingFirstLoad() {
        if (binding == null) return;
        contentRendered = false;
        binding.getRoot().removeCallbacks(showLoadingRunnable);
        binding.layoutFeedLoading.setVisibility(View.GONE);
        binding.emptyState.setVisibility(View.GONE);
        binding.recyclerView.setVisibility(View.VISIBLE);
        binding.recyclerView.setAlpha(1f);
        binding.getRoot().postDelayed(showLoadingRunnable, LOADING_OVERLAY_DELAY_MS);
    }

    /**
     * Returns true when the given list was produced with at least the filters that are active
     * right now, so it is safe to show it instead of waiting for the database query.
     */
    private boolean snapshotMatchesCurrentFilters(List<NotificationEntity> snapshot) {
        if (snapshot == null) return false;
        String pkg = viewModel.getFilterPackage().getValue();
        Boolean favs = viewModel.getFilterFavorites().getValue();
        boolean packageFilter = pkg != null && !pkg.isEmpty();
        boolean favoritesOnly = favs != null && favs;
        if (!packageFilter && !favoritesOnly) return true;
        for (NotificationEntity entity : snapshot) {
            if (packageFilter && !pkg.equals(entity.packageName)) return false;
            if (favoritesOnly && !entity.isFavorite) return false;
        }
        return true;
    }

    private void setupSearchBar() {
        viewModel.getOldestTimestamp().observe(getViewLifecycleOwner(), timestamp -> {
            oldestNotificationTimestamp = timestamp;
        });

        // Date filter chip click
        binding.chipFilterDate.setOnClickListener(v -> openDatePicker());
        binding.chipFilterDate.setOnLongClickListener(v -> {
            if (viewModel.getFilterDateStart().getValue() != null) {
                viewModel.setDateFilter(null, null);
                showAnchoredSnackbar(Snackbar.make(binding.getRoot(), R.string.date_filter_cleared, Snackbar.LENGTH_SHORT));
            } else {
                showAnchoredSnackbar(Snackbar.make(binding.getRoot(), R.string.hint_long_press_clear_date, Snackbar.LENGTH_SHORT));
            }
            return true;
        });

        // Observe Date Filter for active chip
        viewModel.getFilterDateStart().observe(getViewLifecycleOwner(), start -> {
            updateActiveFilters();
        });

        // Observe Package Filter for active chip
        viewModel.getFilterPackage().observe(getViewLifecycleOwner(), pkg -> {
            updateActiveFilters();
        });

        searchBackPressedCallback = new androidx.activity.OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                closeSearchBox();
            }
        };
        requireActivity().getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), searchBackPressedCallback);

        viewModel.getOpenSearchEvent().observe(getViewLifecycleOwner(), open -> {
            if (open != null && open) {
                viewModel.clearOpenSearchEvent();
                binding.getRoot().post(this::openSearchBox);
            }
        });

        binding.appBarHistory.addOnOffsetChangedListener((appBarLayout, verticalOffset) -> {
            boolean scrolledAway = Math.abs(verticalOffset) > 40;
            if (scrolledAway != isSearchBoxScrolledAway) {
                isSearchBoxScrolledAway = scrolledAway;
                updateToolbarDatePill();
            }
        });

        binding.etSearch.setOnFocusChangeListener((v, hasFocus) -> {
            if (searchBackPressedCallback != null) {
                String query = binding.etSearch.getText() != null ? binding.etSearch.getText().toString().trim() : "";
                searchBackPressedCallback.setEnabled(hasFocus || !query.isEmpty());
            }
        });

        binding.etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String query = s != null ? s.toString().trim() : "";
                if (searchBackPressedCallback != null) {
                    searchBackPressedCallback.setEnabled(binding.etSearch.hasFocus() || !query.isEmpty());
                }

                if (!query.isEmpty()) {
                    if (binding.cardSearchScrollDate.getVisibility() != View.GONE) {
                        binding.cardSearchScrollDate.animate().cancel();
                        binding.cardSearchScrollDate.animate().alpha(0f).setDuration(120).withEndAction(() -> {
                            if (binding != null) binding.cardSearchScrollDate.setVisibility(View.GONE);
                        }).start();
                    }
                } else {
                    if (binding != null && binding.recyclerView != null) {
                        LinearLayoutManager lm = (LinearLayoutManager) binding.recyclerView.getLayoutManager();
                        if (lm != null) {
                            updateScrollingDateBadge(lm.findFirstVisibleItemPosition());
                        }
                    }
                }

                if (searchDebounceRunnable != null) {
                    searchDebounceHandler.removeCallbacks(searchDebounceRunnable);
                }

                if (query.isEmpty()) {
                    viewModel.setSearchQuery(null);
                } else {
                    searchDebounceRunnable = () -> viewModel.setSearchQuery(query);
                    searchDebounceHandler.postDelayed(searchDebounceRunnable, 100);
                }
            }
        });

        binding.etSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH ||
                actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
                (event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER && event.getAction() == android.view.KeyEvent.ACTION_DOWN)) {

                if (searchDebounceRunnable != null) {
                    searchDebounceHandler.removeCallbacks(searchDebounceRunnable);
                }

                String query = binding.etSearch.getText() != null ? binding.etSearch.getText().toString().trim() : "";
                viewModel.setSearchQuery(query.isEmpty() ? null : query);

                // Hide soft keyboard and clear focus
                InputMethodManager imm = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.hideSoftInputFromWindow(binding.etSearch.getWindowToken(), 0);
                }
                binding.etSearch.clearFocus();
                return true;
            }
            return false;
        });
    }

    private void updateActiveFilters() {
        if (binding == null) return;
        String pkg = viewModel.getFilterPackage().getValue();
        Long dateStart = viewModel.getFilterDateStart().getValue();

        boolean hasActiveFilter = false;

        if (pkg != null && !pkg.isEmpty()) {
            hasActiveFilter = true;
            binding.chipActiveAppFilter.setVisibility(View.VISIBLE);
            binding.chipActiveAppFilter.setText(getString(R.string.filter_app_prefix, pkg));
            binding.chipActiveAppFilter.setOnCloseIconClickListener(v -> viewModel.setFilterPackage(null));
        } else {
            binding.chipActiveAppFilter.setVisibility(View.GONE);
        }

        if (dateStart != null) {
            hasActiveFilter = true;
            binding.chipActiveDateFilter.setVisibility(View.VISIBLE);
            String dateLabel = DateUtils.getRelativeTimeLabel(requireContext(), dateStart);
            binding.chipActiveDateFilter.setText(getString(R.string.filter_date_prefix, dateLabel));
            binding.chipActiveDateFilter.setOnCloseIconClickListener(v -> viewModel.setDateFilter(null, null));
        } else {
            binding.chipActiveDateFilter.setVisibility(View.GONE);
        }

        binding.layoutActiveFilters.setVisibility(hasActiveFilter ? View.VISIBLE : View.GONE);
    }

    private void openDatePicker() {
        Long currentStart = viewModel.getFilterDateStart().getValue();
        MaterialDatePicker.Builder<Long> builder = MaterialDatePicker.Builder.datePicker();
        builder.setTitleText(getString(R.string.desc_select_date));
        if (currentStart != null) builder.setSelection(currentStart);

        CalendarConstraints.Builder constraintsBuilder = new CalendarConstraints.Builder();
        long todayUtc = MaterialDatePicker.todayInUtcMilliseconds();
        
        constraintsBuilder.setEnd(todayUtc);
        
        long startUtc = todayUtc;
        if (oldestNotificationTimestamp != null && oldestNotificationTimestamp > 0) {
            Calendar c = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
            Calendar localOld = Calendar.getInstance();
            localOld.setTimeInMillis(oldestNotificationTimestamp);
            c.set(localOld.get(Calendar.YEAR), localOld.get(Calendar.MONTH), localOld.get(Calendar.DAY_OF_MONTH), 0, 0, 0);
            c.set(Calendar.MILLISECOND, 0);
            startUtc = c.getTimeInMillis();
        }
        if (startUtc > todayUtc) startUtc = todayUtc;
        
        constraintsBuilder.setStart(startUtc);
        
        java.util.List<CalendarConstraints.DateValidator> validators = new java.util.ArrayList<>();
        validators.add(DateValidatorPointBackward.before(todayUtc + 1));
        validators.add(DateValidatorPointForward.from(startUtc - 1));
        constraintsBuilder.setValidator(CompositeDateValidator.allOf(validators));
        
        builder.setCalendarConstraints(constraintsBuilder.build());

        MaterialDatePicker<Long> picker = builder.build();
        picker.addOnPositiveButtonClickListener(selection -> {
            Calendar utc = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
            utc.setTimeInMillis(selection);
            
            Calendar local = Calendar.getInstance();
            local.set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH), 0, 0, 0);
            local.set(Calendar.MILLISECOND, 0);
            long start = local.getTimeInMillis();
            local.add(Calendar.DAY_OF_YEAR, 1);
            long end = local.getTimeInMillis() - 1;
            viewModel.setDateFilter(start, end);
        });
        picker.show(getParentFragmentManager(), "DATE_PICKER");
    }

    private void openSearchBox() {
        if (binding == null || !isAdded()) return;
        if (binding.appBarHistory != null) {
            binding.appBarHistory.setExpanded(true, true);
        }
        binding.etSearch.requestFocus();
        if (searchBackPressedCallback != null) {
            searchBackPressedCallback.setEnabled(true);
        }
        InputMethodManager imm = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(binding.etSearch, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void closeSearchBox() {
        if (searchDebounceRunnable != null) {
            searchDebounceHandler.removeCallbacks(searchDebounceRunnable);
        }
        if (binding == null) return;
        binding.etSearch.setText("");
        binding.etSearch.clearFocus();
        viewModel.setSearchQuery(null);
        InputMethodManager imm = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(binding.etSearch.getWindowToken(), 0);
        }
        if (searchBackPressedCallback != null) {
            searchBackPressedCallback.setEnabled(false);
        }
    }

    private void showDeleteCalendar() {
        MaterialDatePicker.Builder<Long> builder = MaterialDatePicker.Builder.datePicker();
        builder.setTitleText(getString(R.string.select_date_to_delete_logs));
        builder.setSelection(MaterialDatePicker.todayInUtcMilliseconds());

        CalendarConstraints.Builder constraintsBuilder = new CalendarConstraints.Builder();
        long todayUtc = MaterialDatePicker.todayInUtcMilliseconds();
        constraintsBuilder.setEnd(todayUtc);

        long startUtc = todayUtc;
        if (oldestNotificationTimestamp != null && oldestNotificationTimestamp > 0) {
            Calendar c = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
            Calendar localOld = Calendar.getInstance();
            localOld.setTimeInMillis(oldestNotificationTimestamp);
            c.set(localOld.get(Calendar.YEAR), localOld.get(Calendar.MONTH), localOld.get(Calendar.DAY_OF_MONTH), 0, 0, 0);
            c.set(Calendar.MILLISECOND, 0);
            startUtc = c.getTimeInMillis();
        }
        if (startUtc > todayUtc) startUtc = todayUtc;
        constraintsBuilder.setStart(startUtc);

        java.util.List<CalendarConstraints.DateValidator> validators = new java.util.ArrayList<>();
        validators.add(DateValidatorPointBackward.before(todayUtc + 1));
        validators.add(DateValidatorPointForward.from(startUtc - 1));
        constraintsBuilder.setValidator(CompositeDateValidator.allOf(validators));

        builder.setCalendarConstraints(constraintsBuilder.build());

        MaterialDatePicker<Long> picker = builder.build();

        // Inject "Delete All" button beside Cancel button on bottom-left
        getParentFragmentManager().registerFragmentLifecycleCallbacks(new androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
            @Override
            public void onFragmentViewCreated(@NonNull androidx.fragment.app.FragmentManager fm, @NonNull Fragment f, @NonNull View v, @Nullable Bundle savedInstanceState) {
                if (f == picker) {
                    fm.unregisterFragmentLifecycleCallbacks(this);
                    View cancelButton = v.findViewById(com.google.android.material.R.id.cancel_button);
                    if (cancelButton != null && cancelButton.getParent() instanceof ViewGroup) {
                        ViewGroup buttonContainer = (ViewGroup) cancelButton.getParent();
                        
                        com.google.android.material.button.MaterialButton btnDeleteAll = 
                                new com.google.android.material.button.MaterialButton(requireContext(), null, com.google.android.material.R.attr.borderlessButtonStyle);
                        btnDeleteAll.setText(R.string.clear_all);
                        int errorColor = com.google.android.material.color.MaterialColors.getColor(
                                requireContext(), com.google.android.material.R.attr.colorError, android.graphics.Color.RED);
                        btnDeleteAll.setTextColor(errorColor);
                        
                        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
                        lp.gravity = android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL;
                        btnDeleteAll.setLayoutParams(lp);
                        
                        btnDeleteAll.setOnClickListener(delView -> {
                            picker.dismiss();
                            confirmDeleteAll();
                        });
                        
                        buttonContainer.addView(btnDeleteAll, 0);
                    }
                }
            }
        }, false);

        picker.addOnPositiveButtonClickListener(selection -> {
            if (selection == null) return;
            Calendar utc = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
            utc.setTimeInMillis(selection);
            
            Calendar local = Calendar.getInstance();
            local.set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH), 0, 0, 0);
            local.set(Calendar.MILLISECOND, 0);
            long start = local.getTimeInMillis();
            local.add(Calendar.DAY_OF_YEAR, 1);
            long end = local.getTimeInMillis() - 1;

            java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("MMMM d, yyyy", java.util.Locale.getDefault());
            String formattedDate = sdf.format(new java.util.Date(start));

            Runnable proceedToDeleteDate = () -> {
                BaseActivity.showDialog(requireContext(), new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(getString(R.string.delete_logs_for_date_title, formattedDate))
                        .setMessage(getString(R.string.delete_logs_for_date_message, formattedDate))
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.clear, (d, w) -> {
                            viewModel.deleteByDateRange(start, end);
                            showAnchoredSnackbar(Snackbar.make(binding.getRoot(), getString(R.string.snackbar_logs_deleted_date, formattedDate), Snackbar.LENGTH_SHORT));
                        }));
            };

            proceedToDeleteDate.run();
        });

        picker.show(getParentFragmentManager(), "DELETE_CALENDAR_PICKER");
    }

    private void confirmDeleteAll() {
        BaseActivity.showDialog(requireContext(), new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.clear_all_title)
                .setMessage(R.string.clear_all_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.clear, (dialog, which) -> {
                    viewModel.deleteAll();
                    showAnchoredSnackbar(Snackbar.make(binding.getRoot(), R.string.snackbar_all_notifications_cleared, Snackbar.LENGTH_SHORT));
                }));
    }

    private void showAnchoredSnackbar(Snackbar snackbar) {
        if (getActivity() != null) {
            View navCard = getActivity().findViewById(R.id.bottom_navigation_card);
            if (navCard != null) {
                snackbar.setAnchorView(navCard);
            }
        }
        snackbar.show();
    }

    private void setupSwipeToDelete() {
        ItemTouchHelper.SimpleCallback callback = new ItemTouchHelper.SimpleCallback(
                0, ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT) {
            @Override
            public boolean onMove(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder vh,
                                  @NonNull RecyclerView.ViewHolder target) {
                return false;
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
                int position = viewHolder.getAdapterPosition();
                NotificationAdapter.ListItem item = adapter.getItem(position);
                if (item.type == NotificationAdapter.ListItem.TYPE_NOTIFICATION && item.entity != null) {
                    NotificationEntity entity = item.entity;
                    viewModel.deleteById(entity.id);
                    Snackbar snackbar = Snackbar.make(binding.getRoot(), R.string.notification_deleted, Snackbar.LENGTH_LONG)
                            .setAction(R.string.undo, v -> {
                                if (entity != null) {
                                    viewModel.insert(entity);
                                }
                            });
                    showAnchoredSnackbar(snackbar);
                } else if (item.type == NotificationAdapter.ListItem.TYPE_BUNDLE && item.bundle != null) {
                    List<NotificationEntity> list = new ArrayList<>(item.bundle.notifications);
                    for (NotificationEntity entity : list) {
                        viewModel.deleteById(entity.id);
                    }
                    String msg = getString(R.string.bundled_logs_deleted, list.size());
                    Snackbar snackbar = Snackbar.make(binding.getRoot(), msg, Snackbar.LENGTH_LONG)
                            .setAction(R.string.undo, v -> {
                                for (NotificationEntity entity : list) {
                                    viewModel.insert(entity);
                                }
                            });
                    showAnchoredSnackbar(snackbar);
                }
            }

            @Override
            public int getSwipeDirs(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder vh) {
                // Disable swipe on headers
                if (rv.getAdapter() != null) {
                    int pos = vh.getAdapterPosition();
                    if (pos >= 0 && pos < adapter.getItemCount()) {
                        if (adapter.getItem(pos).type == NotificationAdapter.ListItem.TYPE_HEADER) {
                            return 0;
                        }
                    }
                }
                return super.getSwipeDirs(rv, vh);
            }
        };
        new ItemTouchHelper(callback).attachToRecyclerView(binding.recyclerView);
    }

    private void observeNotifications() {
        viewModel.getNotifications().observe(getViewLifecycleOwner(), notifications -> {
            final long currentGen = ++listBuildGeneration;
            rawNotificationCount = notifications != null ? notifications.size() : 0;
            if (binding != null) {
                binding.swipeRefresh.removeCallbacks(stopRefreshRunnable);
                binding.swipeRefresh.setRefreshing(false);
                binding.getRoot().removeCallbacks(showLoadingRunnable);
            }
            final Context ctx = getContext();
            final long currentBundlingVersion = ctx != null ? PreferenceUtil.getBundlingConfigVersion(ctx) : -1L;
            if (notifications == null || notifications.isEmpty()) {
                // An empty list that was produced before the current filter change is not a
                // real "no notifications" result. Wait for the authoritative query instead of
                // flashing the empty state for a few frames.
                if (!contentRendered && !viewModel.isSnapshotCurrent(notifications)) {
                    showPendingFirstLoad();
                    return;
                }
                isLoadingPage = false;
                contentRendered = true;
                lastRenderedRawList = notifications;
                lastRenderedBundlingVersion = currentBundlingVersion;
                showRecyclerView(false);
                adapter.submitList(new ArrayList<>());
                return;
            }
            // A stricter filter was just applied and the list on hand was produced before
            // that change. Keep the previous content (or a loading state) instead of
            // rendering notifications from other apps while the query finishes.
            if (!contentRendered && (!viewModel.isSnapshotCurrent(notifications)
                    || !snapshotMatchesCurrentFilters(notifications))) {
                showPendingFirstLoad();
                return;
            }
            // The activity-scoped ViewModel re-delivers the list when this fragment is
            // recreated, and Room re-runs the query on every filter change. If that produces
            // a fresh instance with the same visible content and bundling config, keep what is
            // already on screen instead of triggering another diff pass a few frames later.
            if (currentBundlingVersion == lastRenderedBundlingVersion
                    && isSameNotificationList(notifications, lastRenderedRawList)) {
                lastRenderedRawList = notifications;
                isLoadingPage = false;
                contentRendered = true;
                return;
            }
            lastRenderedRawList = notifications;
            android.util.Log.d("NotiVault_Decryption", "HistoryFragment observer received notifications list size: " + (notifications != null ? notifications.size() : 0) + " at " + System.currentTimeMillis());

            if (ctx == null) return;
            rebuildRenderedList(ctx, notifications, currentGen, currentBundlingVersion);
        });

        viewModel.getScrollToTopEvent().observe(getViewLifecycleOwner(), scroll -> {
            if (scroll != null && scroll) {
                viewModel.clearScrollToTopEvent();
                userHasScrolled = false;
                closeSearchBox();
                animateScrollToTop();
            }
        });

        viewModel.getSearchQuery().observe(getViewLifecycleOwner(), query -> {
            if (query == null || query.isEmpty()) {
                if (binding != null && binding.etSearch.getText() != null && binding.etSearch.getText().length() > 0) {
                    binding.etSearch.setText("");
                }
                if (searchBackPressedCallback != null) {
                    searchBackPressedCallback.setEnabled(false);
                }
            }
        });
    }

    private void animateScrollToTop() {
        if (binding == null) return;
        if (binding.appBarHistory != null) {
            binding.appBarHistory.setExpanded(true, true);
        }
        isSearchBoxScrolledAway = false;
        updateToolbarDatePill();
        binding.recyclerView.stopScroll();
        userHasScrolled = false;
        androidx.recyclerview.widget.LinearLayoutManager lm = 
                (androidx.recyclerview.widget.LinearLayoutManager) binding.recyclerView.getLayoutManager();
        if (lm != null) {
            lm.scrollToPositionWithOffset(0, 0);
        } else {
            binding.recyclerView.scrollToPosition(0);
        }

        // Don't play the slide-in animation when the screen was just opened; the
        // scroll-to-top event fires on every tab navigation and would make the feed
        // appear to flicker (alpha 0.3 -> 1) right after it became visible.
        if (viewJustCreated) return;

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

    private void updateToolbarDatePill() {
        if (getActivity() instanceof MainActivity) {
            MainActivity activity = (MainActivity) getActivity();
            boolean hasQuery = binding != null && binding.etSearch.getText() != null && binding.etSearch.getText().length() > 0;
            if (isSearchBoxScrolledAway && !hasQuery && currentScrollingDateLabel != null && !currentScrollingDateLabel.isEmpty()) {
                activity.setToolbarScrollDate(currentScrollingDateLabel, true);
            } else {
                activity.setToolbarScrollDate(null, false);
            }
        }
    }

    private void updateScrollingDateBadge(int firstVisiblePos) {
        if (binding == null || adapter == null) return;
        if (binding.etSearch.getText() != null && binding.etSearch.getText().length() > 0) {
            if (binding.cardSearchScrollDate.getVisibility() != View.GONE) {
                binding.cardSearchScrollDate.setVisibility(View.GONE);
            }
            updateToolbarDatePill();
            return;
        }

        List<NotificationAdapter.ListItem> list = adapter.getCurrentList();
        if (list == null || list.isEmpty() || firstVisiblePos < 0 || firstVisiblePos >= list.size()) {
            if (binding.cardSearchScrollDate.getVisibility() != View.GONE) {
                binding.cardSearchScrollDate.setVisibility(View.GONE);
            }
            updateToolbarDatePill();
            return;
        }

        NotificationAdapter.ListItem item = list.get(firstVisiblePos);
        String label = "";
        if (item.type == NotificationAdapter.ListItem.TYPE_HEADER && item.header != null) {
            label = item.header;
        } else if (item.type == NotificationAdapter.ListItem.TYPE_NOTIFICATION && item.entity != null) {
            label = DateUtils.getRelativeTimeLabel(getContext(), item.entity.timestamp);
        } else if (item.type == NotificationAdapter.ListItem.TYPE_BUNDLE && item.bundle != null) {
            label = DateUtils.getRelativeTimeLabel(getContext(), item.bundle.latestTimestamp);
        }

        if (!label.isEmpty()) {
            if (!label.equals(currentScrollingDateLabel)) {
                currentScrollingDateLabel = label;
                binding.tvSearchScrollDate.setText(label);
                if (isSearchBoxScrolledAway) {
                    updateToolbarDatePill();
                }
            }
            if (binding.cardSearchScrollDate.getVisibility() != View.VISIBLE) {
                binding.cardSearchScrollDate.animate().cancel();
                binding.cardSearchScrollDate.setAlpha(0f);
                binding.cardSearchScrollDate.setVisibility(View.VISIBLE);
                binding.cardSearchScrollDate.animate().alpha(1f).setDuration(150).start();
            }
        }
    }

    private void showRecyclerView(boolean show) {
        if (binding == null) return;
        binding.getRoot().removeCallbacks(showLoadingRunnable);
        if (binding.layoutFeedLoading.getVisibility() == View.VISIBLE) {
            binding.layoutFeedLoading.animate().alpha(0f).setDuration(180)
                    .withEndAction(() -> {
                        if (binding != null) binding.layoutFeedLoading.setVisibility(View.GONE);
                    });
        }
        if (show) {
            if (binding.recyclerView.getVisibility() != View.VISIBLE) {
                binding.recyclerView.setAlpha(0f);
                binding.recyclerView.setVisibility(View.VISIBLE);
                binding.recyclerView.animate().alpha(1f).setDuration(250).setListener(null);
            }
            if (binding.emptyState.getVisibility() == View.VISIBLE) {
                binding.emptyState.animate().alpha(0f).setDuration(200)
                        .withEndAction(() -> {
                            if (binding != null) binding.emptyState.setVisibility(View.GONE);
                        });
            }
        } else {
            if (binding.emptyState.getVisibility() != View.VISIBLE) {
                binding.emptyState.setAlpha(0f);
                binding.emptyState.setVisibility(View.VISIBLE);
                binding.emptyState.animate().alpha(1f).setDuration(250).setListener(null);
            }
            if (binding.recyclerView.getVisibility() == View.VISIBLE) {
                binding.recyclerView.animate().alpha(0f).setDuration(200)
                        .withEndAction(() -> {
                            if (binding != null) binding.recyclerView.setVisibility(View.GONE);
                        });
            }
        }
    }

    /**
     * Applies an already-built list to the adapter and restores the scroll position.
     * Runs on the main thread (both the synchronous small-list path and the posted
     * background-build path land here).
     */
    private void rebuildRenderedList(Context context,
                                     List<NotificationEntity> notifications,
                                     long currentGen,
                                     long bundlingVersion) {
        if (binding == null || context == null || notifications == null) return;

        final boolean viewingMsg = isViewingMessage;
        isViewingMessage = false;

        androidx.recyclerview.widget.LinearLayoutManager layoutManager =
                (androidx.recyclerview.widget.LinearLayoutManager) binding.recyclerView.getLayoutManager();
        int firstVisiblePos = -1;
        int topOffset = 0;
        if (layoutManager != null) {
            firstVisiblePos = layoutManager.findFirstVisibleItemPosition();
            android.view.View firstVisibleView = layoutManager.findViewByPosition(firstVisiblePos);
            if (firstVisibleView != null) {
                topOffset = firstVisibleView.getTop() - binding.recyclerView.getPaddingTop();
            }
        }

        final int restorePos = firstVisiblePos;
        final int restoreOffset = topOffset;
        final Context appCtx = context.getApplicationContext();

        if (notifications.size() <= SYNC_BUILD_THRESHOLD) {
            List<NotificationAdapter.ListItem> items = buildListWithHeaders(context, notifications);
            submitBuiltList(items, currentGen, bundlingVersion, viewingMsg, layoutManager, restorePos, restoreOffset);
        } else {
            AppExecutor.execute(() -> {
                if (currentGen != listBuildGeneration) {
                    return;
                }
                List<NotificationAdapter.ListItem> items = buildListWithHeaders(appCtx, notifications);
                if (currentGen != listBuildGeneration) {
                    return;
                }
                if (getActivity() != null) {
                    getActivity().runOnUiThread(() ->
                            submitBuiltList(items, currentGen, bundlingVersion, viewingMsg, layoutManager, restorePos, restoreOffset));
                }
            });
        }
    }

    /**
     * Submits the computed display list if this build generation is still current, updates
     * empty/content visibility, and triggers auto-pagination when the screen is not yet filled.
     */
    private void submitBuiltList(List<NotificationAdapter.ListItem> items,
                                 long currentGen,
                                 long bundlingVersion,
                                 boolean viewingMsg,
                                 androidx.recyclerview.widget.LinearLayoutManager layoutManager,
                                 int restorePos,
                                 int restoreOffset) {
        if (binding == null || currentGen != listBuildGeneration) return;
        lastRenderedBundlingVersion = bundlingVersion;
        android.util.Log.d("NotiVault_Decryption", "HistoryFragment submitting list to adapter size: " + items.size() + " at " + System.currentTimeMillis());
        // Reveal the list only once it actually has items, so the first frame
        // never shows an empty (but visible) feed.
        contentRendered = true;
        showRecyclerView(true);
        adapter.submitList(items, () -> {
            if (currentGen != listBuildGeneration) return;
            isLoadingPage = false;
            if (binding != null) {
                if (viewingMsg && layoutManager != null && restorePos >= 0) {
                    layoutManager.scrollToPositionWithOffset(restorePos, restoreOffset);
                } else if (!userHasScrolled) {
                    androidx.recyclerview.widget.LinearLayoutManager lm =
                            (androidx.recyclerview.widget.LinearLayoutManager) binding.recyclerView.getLayoutManager();
                    if (lm != null) {
                        lm.scrollToPositionWithOffset(0, 0);
                    }
                }
                if (layoutManager != null) {
                    updateScrollingDateBadge(layoutManager.findFirstVisibleItemPosition());
                }
                // Auto-load next page if the list doesn't fill the screen and more data exists
                if (!binding.recyclerView.canScrollVertically(1)
                        && !binding.recyclerView.canScrollVertically(-1)) {
                    Integer currentLimit = viewModel.getFilterLimit().getValue();
                    int rawCount = viewModel.getNotifications().getValue() != null
                            ? viewModel.getNotifications().getValue().size() : 0;
                    if (!isLoadingPage && currentLimit != null && rawCount >= currentLimit) {
                        isLoadingPage = true;
                        viewModel.loadNextPage();
                    }
                }
            }
        });
    }

    /**
     * Cheap structural comparison of the fields that are actually rendered. Used to skip a
     * redundant adapter rebuild when Room hands us a new list instance with identical content.
     */
    private boolean isSameNotificationList(List<NotificationEntity> a, List<NotificationEntity> b) {
        if (a == b) return true;
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0, n = a.size(); i < n; i++) {
            NotificationEntity x = a.get(i);
            NotificationEntity y = b.get(i);
            if (x.id != y.id
                    || x.isRead != y.isRead
                    || x.isFavorite != y.isFavorite
                    || x.duplicateCount != y.duplicateCount
                    || x.timestamp != y.timestamp
                    || !java.util.Objects.equals(x.appName, y.appName)
                    || !java.util.Objects.equals(x.packageName, y.packageName)
                    || !java.util.Objects.equals(x.bundleId, y.bundleId)
                    || !java.util.Objects.equals(x.imagePath, y.imagePath)
                    || !java.util.Objects.equals(x.decryptedTitle, y.decryptedTitle)
                    || !java.util.Objects.equals(x.decryptedText, y.decryptedText)
                    || !java.util.Objects.equals(x.decryptedBigText, y.decryptedBigText)) {
                return false;
            }
        }
        return true;
    }

    private List<NotificationAdapter.ListItem> buildListWithHeaders(Context context, List<NotificationEntity> notifications) {
        List<NotificationAdapter.ListItem> result = new ArrayList<>();
        if (notifications == null || notifications.isEmpty()) return result;

        final boolean bundlingEnabled = PreferenceUtil.isBundlingEnabled(context);
        final boolean defaultAll = bundlingEnabled && PreferenceUtil.isBundlingDefaultAll(context);
        final java.util.Set<String> excludedPackages = (bundlingEnabled && defaultAll)
                ? PreferenceUtil.getBundlingExcludedPackages(context)
                : java.util.Collections.emptySet();
        final java.util.Set<String> includedPackages = (bundlingEnabled && !defaultAll)
                ? PreferenceUtil.getBundlingIncludedPackages(context)
                : java.util.Collections.emptySet();

        int i = 0;
        int size = notifications.size();

        while (i < size) {
            NotificationEntity first = notifications.get(i);
            String currentDateGroup = DateUtils.getDateGroupKey(first.timestamp);
            result.add(new NotificationAdapter.ListItem(DateUtils.getRelativeTimeLabel(context, first.timestamp)));

            // Process all items in this date group
            while (i < size && DateUtils.getDateGroupKey(notifications.get(i).timestamp).equals(currentDateGroup)) {
                NotificationEntity current = notifications.get(i);

                boolean hasBundleId = (current.bundleId != null && !current.bundleId.isEmpty());
                String pkg = current.packageName;
                boolean pkgBundlingAllowed = bundlingEnabled && pkg != null && (defaultAll
                        ? !excludedPackages.contains(pkg)
                        : includedPackages.contains(pkg));

                if (!pkgBundlingAllowed) {
                    while (i < size &&
                            DateUtils.getDateGroupKey(notifications.get(i).timestamp).equals(currentDateGroup) &&
                            java.util.Objects.equals(pkg, notifications.get(i).packageName)) {
                        result.add(new NotificationAdapter.ListItem(notifications.get(i)));
                        i++;
                    }
                } else if (hasBundleId) {
                    String bundleId = current.bundleId;
                    int streakStart = i;

                    while (i < size &&
                            DateUtils.getDateGroupKey(notifications.get(i).timestamp).equals(currentDateGroup) &&
                            bundleId.equals(notifications.get(i).bundleId) &&
                            pkg.equals(notifications.get(i).packageName)) {
                        i++;
                    }

                    List<NotificationEntity> bundleItems = new ArrayList<>(notifications.subList(streakStart, i));
                    String appName = bundleItems.get(0).appName;
                    result.add(new NotificationAdapter.ListItem(new NotificationAdapter.NotificationBundle(pkg, appName, bundleItems)));
                } else {
                    int streakStart = i;

                    // Scan consecutive unbundled items from the exact same package
                    while (i < size &&
                            DateUtils.getDateGroupKey(notifications.get(i).timestamp).equals(currentDateGroup) &&
                            (notifications.get(i).bundleId == null || notifications.get(i).bundleId.isEmpty()) &&
                            pkg.equals(notifications.get(i).packageName)) {
                        i++;
                    }

                    int streakCount = i - streakStart;
                    String currentAppFilter = viewModel != null && viewModel.getFilterPackage() != null ? viewModel.getFilterPackage().getValue() : null;
                    boolean isAppFilterActive = (currentAppFilter != null && !currentAppFilter.isEmpty());

                    if (isAppFilterActive && streakStart < 30 && streakCount >= 10) {
                        int unbundledCount = Math.min(30 - streakStart, streakCount);
                        for (int j = streakStart; j < streakStart + unbundledCount; j++) {
                            result.add(new NotificationAdapter.ListItem(notifications.get(j)));
                        }
                        int remainingCount = streakCount - unbundledCount;
                        if (remainingCount >= 10) {
                            List<NotificationEntity> bundleItems = new ArrayList<>(notifications.subList(streakStart + unbundledCount, i));
                            String appName = bundleItems.get(0).appName;
                            result.add(new NotificationAdapter.ListItem(new NotificationAdapter.NotificationBundle(pkg, appName, bundleItems)));
                        } else {
                            for (int j = streakStart + unbundledCount; j < i; j++) {
                                result.add(new NotificationAdapter.ListItem(notifications.get(j)));
                            }
                        }
                    } else if (streakCount >= 10) {
                        List<NotificationEntity> bundleItems = new ArrayList<>(notifications.subList(streakStart, i));
                        String appName = bundleItems.get(0).appName;
                        result.add(new NotificationAdapter.ListItem(new NotificationAdapter.NotificationBundle(pkg, appName, bundleItems)));
                    } else {
                        for (int j = streakStart; j < i; j++) {
                            result.add(new NotificationAdapter.ListItem(notifications.get(j)));
                        }
                    }
                }
            }
        }
        return result;
    }

    private void showBundleDetailDialog(NotificationAdapter.NotificationBundle bundle) {
        if (bundle == null || bundle.notifications == null || bundle.notifications.isEmpty()) return;

        android.app.Dialog dialog = new android.app.Dialog(requireContext());
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        View dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_bundle_detail, null);

        ImageView ivAppIcon = dialogView.findViewById(R.id.iv_bundle_app_icon);
        TextView tvAppName = dialogView.findViewById(R.id.tv_bundle_app_name);
        TextView tvSubInfo = dialogView.findViewById(R.id.tv_bundle_sub_info);
        ImageButton btnClose = dialogView.findViewById(R.id.btn_bundle_close);
        com.google.android.material.button.MaterialButton btnCopyAll = dialogView.findViewById(R.id.btn_bundle_copy_all);
        com.google.android.material.button.MaterialButton btnStarAll = dialogView.findViewById(R.id.btn_bundle_star_all);
        com.google.android.material.button.MaterialButton btnOpenApp = dialogView.findViewById(R.id.btn_bundle_open_app);
        com.google.android.material.button.MaterialButton btnDeleteAll = dialogView.findViewById(R.id.btn_bundle_delete_all);
        RecyclerView rv = dialogView.findViewById(R.id.rv_bundle_items);

        // Header
        tvAppName.setText(bundle.appName != null && !bundle.appName.isEmpty() ? bundle.appName : bundle.packageName);
        String relativeTime = DateUtils.getRelativeTimeLabel(requireContext(), bundle.latestTimestamp);
        tvSubInfo.setText(getString(R.string.bundled_logs_count, bundle.getCount()) + " • " + relativeTime);

        try {
            Drawable icon = requireContext().getPackageManager().getApplicationIcon(bundle.packageName);
            ivAppIcon.setImageDrawable(icon);
        } catch (Exception e) {
            ivAppIcon.setImageResource(android.R.drawable.sym_def_app_icon);
        }

        btnClose.setOnClickListener(v -> dialog.dismiss());

        // Action: Copy All
        btnCopyAll.setOnClickListener(v -> {
            StringBuilder sb = new StringBuilder();
            for (NotificationEntity entity : bundle.notifications) {
                String title = entity.title != null ? EncryptionHelper.decrypt(entity.title) : "";
                String text = entity.text != null ? EncryptionHelper.decrypt(entity.text) : "";
                String bigText = entity.bigText != null ? EncryptionHelper.decrypt(entity.bigText) : null;
                String msg = bigText != null && !bigText.isEmpty() ? bigText : text;
                String timeStr = DateUtils.getTimeString(requireContext(), entity.timestamp);

                if (sb.length() > 0) sb.append("\n\n---\n\n");
                sb.append("[").append(timeStr).append("] ");
                if (!title.isEmpty()) sb.append(title).append("\n");
                sb.append(msg);
            }

            ClipboardManager clipboard = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("bundle_notifications", sb.toString()));
                showAnchoredSnackbar(Snackbar.make(binding.getRoot(), R.string.copied_to_clipboard, Snackbar.LENGTH_SHORT));
            }
        });

        // Action: Star All / Unstar All
        final boolean[] isStarAll = {bundle.hasFavorite()};
        updateStarChip(btnStarAll, isStarAll[0]);

        // Setup RecyclerView for bundle items
        rv.setLayoutManager(new LinearLayoutManager(requireContext()));
        NotificationAdapter bundleAdapter = new NotificationAdapter();

        btnStarAll.setOnClickListener(v -> {
            isStarAll[0] = !isStarAll[0];
            for (NotificationEntity entity : bundle.notifications) {
                entity.isFavorite = isStarAll[0];
                viewModel.setFavorite(entity.id, isStarAll[0]);
            }
            updateStarChip(btnStarAll, isStarAll[0]);
            bundleAdapter.notifyDataSetChanged();
            adapter.notifyDataSetChanged();
        });

        // Action: Open App
        btnOpenApp.setOnClickListener(v -> {
            try {
                Intent launchIntent = requireContext().getPackageManager().getLaunchIntentForPackage(bundle.packageName);
                if (launchIntent != null) {
                    startActivity(launchIntent);
                    dialog.dismiss();
                } else {
                    showAnchoredSnackbar(Snackbar.make(binding.getRoot(), R.string.app_not_installed, Snackbar.LENGTH_SHORT));
                }
            } catch (Exception e) {
                showAnchoredSnackbar(Snackbar.make(binding.getRoot(), R.string.app_not_installed, Snackbar.LENGTH_SHORT));
            }
        });

        // Action: Delete All
        btnDeleteAll.setOnClickListener(v -> {
            List<NotificationEntity> list = new ArrayList<>(bundle.notifications);
            for (NotificationEntity entity : list) {
                viewModel.deleteById(entity.id);
            }
            dialog.dismiss();
            String msg = getString(R.string.bundled_logs_deleted, list.size());
            Snackbar snackbar = Snackbar.make(binding.getRoot(), msg, Snackbar.LENGTH_LONG)
                    .setAction(R.string.undo, u -> {
                        for (NotificationEntity entity : list) {
                            viewModel.insert(entity);
                        }
                    });
            showAnchoredSnackbar(snackbar);
        });
        boolean showStatus = PreferenceManager.getDefaultSharedPreferences(requireContext())
                .getBoolean("show_read_unread_status", true);
        bundleAdapter.setShowReadUnreadStatus(showStatus);
        bundleAdapter.setOnItemClickListener(new NotificationAdapter.OnItemClickListener() {
            @Override
            public void onItemClick(NotificationEntity entity) {
                showDetailDialog(entity, () -> {
                    bundleAdapter.notifyDataSetChanged();
                    isStarAll[0] = bundle.hasFavorite();
                    updateStarChip(btnStarAll, isStarAll[0]);
                    tvSubInfo.setText(getString(R.string.bundled_logs_count, bundle.getCount()) + " • " + DateUtils.getRelativeTimeLabel(requireContext(), bundle.latestTimestamp));
                    if (bundle.notifications.isEmpty()) {
                        dialog.dismiss();
                    }
                });
            }

            @Override
            public void onItemLongClick(NotificationEntity entity) {
                String decTitle = EncryptionHelper.decrypt(entity.title);
                String decText = EncryptionHelper.decrypt(entity.text);
                String content = decTitle + (decText.isEmpty() ? "" : "\n" + decText);
                ClipboardManager clipboard = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
                ClipData clip = ClipData.newPlainText("notification", content);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(clip);
                }
                showAnchoredSnackbar(Snackbar.make(binding.getRoot(), R.string.copied_to_clipboard, Snackbar.LENGTH_SHORT));
            }

            @Override
            public void onDeleteClick(NotificationEntity entity) {
                bundle.notifications.remove(entity);
                viewModel.deleteById(entity.id);
                bundleAdapter.notifyDataSetChanged();
                adapter.notifyDataSetChanged();
                isStarAll[0] = bundle.hasFavorite();
                updateStarChip(btnStarAll, isStarAll[0]);
                tvSubInfo.setText(getString(R.string.bundled_logs_count, bundle.getCount()) + " • " + DateUtils.getRelativeTimeLabel(requireContext(), bundle.latestTimestamp));
                if (bundle.notifications.isEmpty()) {
                    dialog.dismiss();
                }
            }

            @Override
            public void onFavoriteClick(NotificationEntity entity) {
                if (entity == null) return;
                entity.isFavorite = !entity.isFavorite;
                viewModel.setFavorite(entity.id, entity.isFavorite);
                bundleAdapter.notifyDataSetChanged();
                adapter.notifyDataSetChanged();
                isStarAll[0] = bundle.hasFavorite();
                updateStarChip(btnStarAll, isStarAll[0]);
            }

            @Override
            public void onBundleClick(NotificationAdapter.NotificationBundle b) {
                // Nested bundle no-op
            }

            @Override
            public void onBundleFavoriteClick(NotificationAdapter.NotificationBundle b) {
                // Nested bundle no-op
            }
        });

        View skeletonContainer = dialogView.findViewById(R.id.layout_bundle_skeleton);
        com.google.android.material.progressindicator.CircularProgressIndicator progressIndicator =
                dialogView.findViewById(R.id.progress_bundle_decrypt);

        rv.setAdapter(bundleAdapter);
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int maxRvHeight = Math.max((int) (560 * getResources().getDisplayMetrics().density), (int) (screenHeight * 0.72f));
        ViewGroup.LayoutParams rvLp = rv.getLayoutParams();
        if (rvLp != null) {
            rvLp.height = maxRvHeight;
            rv.setLayoutParams(rvLp);
        }

        dialog.setContentView(dialogView);
        setupDialogWindowAndBlur(dialog);
        if (dialog.getWindow() != null) {
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.95f);
            dialog.getWindow().setLayout(width, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        BaseActivity.showDialog(requireContext(), dialog);

        // Check if items in bundle are already decrypted
        boolean allDecrypted = true;
        for (NotificationEntity entity : bundle.notifications) {
            if (entity.decryptedTitle == null && entity.decryptedText == null) {
                allDecrypted = false;
                break;
            }
        }

        if (allDecrypted) {
            if (skeletonContainer != null) skeletonContainer.setVisibility(View.GONE);
            if (progressIndicator != null) progressIndicator.setVisibility(View.GONE);
            rv.setVisibility(View.VISIBLE);
            List<NotificationAdapter.ListItem> listItems = new ArrayList<>(bundle.notifications.size());
            for (NotificationEntity entity : bundle.notifications) {
                listItems.add(new NotificationAdapter.ListItem(entity));
            }
            bundleAdapter.submitList(listItems);
        } else {
            if (skeletonContainer != null) skeletonContainer.setVisibility(View.VISIBLE);
            rv.setVisibility(View.GONE);
            if (progressIndicator != null) {
                progressIndicator.setAlpha(1f);
                progressIndicator.setProgressCompat(0, false);
                progressIndicator.setVisibility(View.VISIBLE);
            }

            AppExecutor.execute(() -> {
                final int total = bundle.notifications.size();
                for (int i = 0; i < total; i++) {
                    NotificationEntity entity = bundle.notifications.get(i);
                    viewModel.ensureEntityDecrypted(entity);
                    final int progress = Math.min(100, ((i + 1) * 100) / total);
                    if (i % 5 == 0 || i == total - 1) {
                        if (getActivity() != null) {
                            getActivity().runOnUiThread(() -> {
                                if (dialog.isShowing()) {
                                    if (progressIndicator != null) progressIndicator.setProgressCompat(progress, true);
                                }
                            });
                        }
                    }
                }

                if (getActivity() != null) {
                    getActivity().runOnUiThread(() -> {
                        if (dialog.isShowing()) {
                            List<NotificationAdapter.ListItem> listItems = new ArrayList<>(total);
                            for (NotificationEntity entity : bundle.notifications) {
                                listItems.add(new NotificationAdapter.ListItem(entity));
                            }
                            bundleAdapter.submitList(listItems, () -> {
                                if (skeletonContainer != null) skeletonContainer.setVisibility(View.GONE);
                                if (progressIndicator != null) {
                                    progressIndicator.animate().alpha(0f).setDuration(150).withEndAction(() -> {
                                        progressIndicator.setVisibility(View.GONE);
                                    }).start();
                                }
                                rv.setVisibility(View.VISIBLE);
                            });
                        }
                    });
                }
            });
        }
    }

    private void showDetailDialog(NotificationEntity entity) {
        showDetailDialog(entity, null);
    }

    private void showDetailDialog(NotificationEntity entity, Runnable onDismissCallback) {
        if (entity == null) return;

        String decTitle = EncryptionHelper.decrypt(entity.title);
        String decText = EncryptionHelper.decrypt(entity.text);
        String decBigText = EncryptionHelper.decrypt(entity.bigText);
        String content = decBigText != null && !decBigText.isEmpty() ? decBigText : decText;
        String displayTitle = decTitle != null && !decTitle.isEmpty() ? decTitle : entity.appName;

        android.app.Dialog dialog = new android.app.Dialog(requireContext());
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        View dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_notification_detail, null);

        ImageView ivAppIcon = dialogView.findViewById(R.id.iv_detail_app_icon);
        TextView tvAppName = dialogView.findViewById(R.id.tv_detail_app_name);
        TextView tvSubInfo = dialogView.findViewById(R.id.tv_detail_sub_info);
        ImageButton btnClose = dialogView.findViewById(R.id.btn_detail_close);
        View btnMetadata = dialogView.findViewById(R.id.btn_detail_metadata);

        com.google.android.material.button.MaterialButton chipCopy = dialogView.findViewById(R.id.chip_detail_copy);
        com.google.android.material.button.MaterialButton chipStar = dialogView.findViewById(R.id.chip_detail_star);
        com.google.android.material.button.MaterialButton chipOpenApp = dialogView.findViewById(R.id.chip_detail_open_app);
        com.google.android.material.button.MaterialButton chipDelete = dialogView.findViewById(R.id.chip_detail_delete);

        TextView tvTitle = dialogView.findViewById(R.id.tv_detail_title);
        TextView tvText = dialogView.findViewById(R.id.tv_detail_text);
        TextView tvDuplicateCount = dialogView.findViewById(R.id.tv_detail_duplicate_count);
        LinearLayout layoutMedia = dialogView.findViewById(R.id.layout_detail_media);

        // Populate Header
        tvAppName.setText(entity.appName != null && !entity.appName.isEmpty() ? entity.appName : entity.packageName);
        String fullTime = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                .format(new java.util.Date(entity.timestamp));
        tvSubInfo.setText(entity.packageName + " • " + fullTime);

        try {
            Drawable icon = requireContext().getPackageManager().getApplicationIcon(entity.packageName);
            ivAppIcon.setImageDrawable(icon);
        } catch (Exception e) {
            ivAppIcon.setImageResource(android.R.drawable.sym_def_app_icon);
        }

        btnClose.setOnClickListener(v -> dialog.dismiss());
        if (btnMetadata != null) {
            btnMetadata.setOnClickListener(v -> {
                com.zygisk_enc.notivault.dialog.NotificationMetadataSheet.show(requireContext(), entity);
            });
        }

        dialog.setOnDismissListener(d -> {
            if (onDismissCallback != null) {
                onDismissCallback.run();
            }
        });

        // Populate Content
        tvTitle.setText(displayTitle);
        tvText.setText(content != null ? content : "");

        if (entity.duplicateCount > 1) {
            tvDuplicateCount.setVisibility(View.VISIBLE);
            tvDuplicateCount.setText(getString(R.string.received_times, entity.duplicateCount));
        } else {
            tvDuplicateCount.setVisibility(View.GONE);
        }

        // Action: Copy
        chipCopy.setOnClickListener(v -> {
            String fullText = displayTitle + (content.isEmpty() ? "" : "\n" + content);
            ClipboardManager clipboard = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("notification", fullText));
                showAnchoredSnackbar(Snackbar.make(binding.getRoot(), R.string.copied_to_clipboard, Snackbar.LENGTH_SHORT));
            }
        });

        // Action: Star/Favorite
        final boolean[] isFav = {entity.isFavorite};
        updateStarChip(chipStar, isFav[0]);
        chipStar.setOnClickListener(v -> {
            isFav[0] = !isFav[0];
            entity.isFavorite = isFav[0];
            viewModel.setFavorite(entity.id, isFav[0]);
            updateStarChip(chipStar, isFav[0]);
            adapter.notifyDataSetChanged();
            if (onDismissCallback != null) {
                onDismissCallback.run();
            }
        });

        // Action: Open App
        chipOpenApp.setOnClickListener(v -> {
            try {
                Intent launchIntent = requireContext().getPackageManager().getLaunchIntentForPackage(entity.packageName);
                if (launchIntent != null) {
                    startActivity(launchIntent);
                    dialog.dismiss();
                } else {
                    showAnchoredSnackbar(Snackbar.make(binding.getRoot(), R.string.app_not_installed, Snackbar.LENGTH_SHORT));
                }
            } catch (Exception e) {
                showAnchoredSnackbar(Snackbar.make(binding.getRoot(), R.string.app_not_installed, Snackbar.LENGTH_SHORT));
            }
        });

        // Action: Delete
        chipDelete.setOnClickListener(v -> {
            viewModel.deleteById(entity.id);
            dialog.dismiss();
            Snackbar snackbar = Snackbar.make(binding.getRoot(), R.string.notification_deleted, Snackbar.LENGTH_LONG)
                    .setAction(R.string.undo, u -> {
                        viewModel.insert(entity);
                        if (onDismissCallback != null) {
                            onDismissCallback.run();
                        }
                    });
            showAnchoredSnackbar(snackbar);
        });

        // Media Gallery
        if (entity.imagePath != null && !entity.imagePath.isEmpty()) {
            String[] imagePaths = entity.imagePath.split("\\|");
            layoutMedia.removeAllViews();
            boolean hasImages = false;

            for (String imgPath : imagePaths) {
                if (imgPath == null || imgPath.trim().isEmpty()) continue;
                final String currentPath = imgPath.trim();
                try {
                    File file = new File(currentPath);
                    byte[] decryptedBytes = EncryptionHelper.decryptFile(file);
                    if (decryptedBytes != null) {
                        Bitmap bitmap = BitmapFactory.decodeByteArray(decryptedBytes, 0, decryptedBytes.length);
                        if (bitmap != null) {
                            hasImages = true;
                            com.google.android.material.card.MaterialCardView imgCard = new com.google.android.material.card.MaterialCardView(requireContext());
                            imgCard.setRadius(14 * getResources().getDisplayMetrics().density);
                            imgCard.setCardElevation(0);
                            imgCard.setStrokeWidth(1);
                            imgCard.setStrokeColor(com.google.android.material.color.MaterialColors.getColor(
                                    requireContext(), com.google.android.material.R.attr.colorOutlineVariant, android.graphics.Color.GRAY));
                            imgCard.setCardBackgroundColor(com.google.android.material.color.MaterialColors.getColor(
                                    requireContext(), com.google.android.material.R.attr.colorSurfaceContainerLow, android.graphics.Color.WHITE));

                            LinearLayout imgLayout = new LinearLayout(requireContext());
                            imgLayout.setOrientation(LinearLayout.VERTICAL);
                            int p = (int) (10 * getResources().getDisplayMetrics().density);
                            imgLayout.setPadding(p, p, p, p);

                            ImageView iv = new ImageView(requireContext());
                            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    (int) (240 * getResources().getDisplayMetrics().density)
                            );
                            iv.setLayoutParams(ivLp);
                            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                            iv.setImageBitmap(bitmap);
                            imgLayout.addView(iv);

                            com.google.android.material.button.MaterialButton btnSave = new com.google.android.material.button.MaterialButton(requireContext());
                            btnSave.setText(R.string.save_to_gallery);
                            btnSave.setCornerRadius((int) (12 * getResources().getDisplayMetrics().density));
                            LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                            );
                            btnLp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                            btnLp.topMargin = (int) (8 * getResources().getDisplayMetrics().density);
                            btnSave.setLayoutParams(btnLp);
                            btnSave.setOnClickListener(sv -> saveImageToPublicDirectory(currentPath, entity.appName));
                            imgLayout.addView(btnSave);

                            imgCard.addView(imgLayout);

                            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                            );
                            cardLp.topMargin = (int) (10 * getResources().getDisplayMetrics().density);
                            imgCard.setLayoutParams(cardLp);
                            layoutMedia.addView(imgCard);
                        }
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }

            layoutMedia.setVisibility(hasImages ? View.VISIBLE : View.GONE);
        } else {
            layoutMedia.setVisibility(View.GONE);
        }

        dialog.setContentView(dialogView);
        setupDialogWindowAndBlur(dialog);
        BaseActivity.showDialog(requireContext(), dialog);
    }

    private int activeBlurDialogCount = 0;

    private void setupDialogWindowAndBlur(android.app.Dialog dialog) {
        if (dialog == null) return;

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            dialog.getWindow().setDimAmount(0.55f);

            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.92f);
            dialog.getWindow().setLayout(width, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                dialog.getWindow().getAttributes().setBlurBehindRadius(35);
            }
        }

        // Apply GPU Gaussian Blur to Activity background while any dialog is active
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S && getActivity() != null) {
            activeBlurDialogCount++;
            android.view.View contentRoot = getActivity().findViewById(android.R.id.content);
            if (contentRoot != null) {
                try {
                    contentRoot.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                            25f, 25f, android.graphics.Shader.TileMode.CLAMP));
                } catch (Exception ignored) {}
            }

            dialog.setOnDismissListener(d -> {
                activeBlurDialogCount = Math.max(0, activeBlurDialogCount - 1);
                if (activeBlurDialogCount == 0 && getActivity() != null) {
                    android.view.View root = getActivity().findViewById(android.R.id.content);
                    if (root != null) {
                        try {
                            root.setRenderEffect(null);
                        } catch (Exception ignored) {}
                    }
                }
            });
        }
    }

    private void updateStarChip(com.google.android.material.button.MaterialButton chip, boolean isFavorite) {
        if (chip == null) return;
        if (isFavorite) {
            chip.setIconResource(R.drawable.ic_star);
            chip.setIconTint(android.content.res.ColorStateList.valueOf(androidx.core.content.ContextCompat.getColor(requireContext(), R.color.gold_star)));
        } else {
            chip.setIconResource(R.drawable.ic_star_border);
            chip.setIconTint(null);
        }
    }

    private void saveImageToPublicDirectory(String encImagePath, String appName) {
        try {
            java.io.File file = new java.io.File(encImagePath);
            byte[] decryptedBytes = EncryptionHelper.decryptFile(file);
            if (decryptedBytes == null) {
                android.widget.Toast.makeText(requireContext(), R.string.toast_decrypt_image_failed, android.widget.Toast.LENGTH_SHORT).show();
                return;
            }

            String filename = "img_" + appName.replaceAll("\\s+", "_") + "_" + System.currentTimeMillis() + ".jpg";

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                android.content.ContentValues values = new android.content.ContentValues();
                values.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, filename);
                values.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                values.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/notivault image record");
                values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 1);

                android.net.Uri collection = android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY);
                android.net.Uri imageUri = requireContext().getContentResolver().insert(collection, values);

                if (imageUri != null) {
                    try (java.io.OutputStream os = requireContext().getContentResolver().openOutputStream(imageUri)) {
                        os.write(decryptedBytes);
                    }
                    values.clear();
                    values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0);
                    requireContext().getContentResolver().update(imageUri, values, null, null);
                    android.widget.Toast.makeText(requireContext(), getString(R.string.toast_image_saved, "Pictures/notivault image record"), android.widget.Toast.LENGTH_LONG).show();
                } else {
                    android.widget.Toast.makeText(requireContext(), R.string.toast_save_image_failed, android.widget.Toast.LENGTH_SHORT).show();
                }
            } else {
                java.io.File picturesDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES);
                java.io.File targetDir = new java.io.File(picturesDir, "notivault image record");
                if (!targetDir.exists() && !targetDir.mkdirs()) {
                    android.widget.Toast.makeText(requireContext(), R.string.toast_create_dir_failed, android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                java.io.File targetFile = new java.io.File(targetDir, filename);
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(targetFile)) {
                    fos.write(decryptedBytes);
                }
                android.media.MediaScannerConnection.scanFile(requireContext(),
                        new String[]{targetFile.getAbsolutePath()},
                        new String[]{"image/jpeg"}, null);
                android.widget.Toast.makeText(requireContext(), getString(R.string.toast_image_saved, targetFile.getAbsolutePath()), android.widget.Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            e.printStackTrace();
            android.widget.Toast.makeText(requireContext(), getString(R.string.toast_error_saving_image, e.getMessage()), android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    // ── Cloud Backup ──────────────────────────────────────────────────────────

    /**
     * Entry point: if a folder is already configured, go straight to the config
     * dialog; otherwise open the folder picker first.
     */
    private void showCloudBackupDialog() {
        String existingUri = PreferenceUtil.getCloudBackupUri(requireContext());
        if (existingUri != null) {
            showCloudBackupConfigDialog();
        } else {
            Context ctx = requireContext();

            // Build dialog view programmatically
            android.widget.ScrollView scrollView = new android.widget.ScrollView(ctx);
            android.widget.LinearLayout container = new android.widget.LinearLayout(ctx);
            container.setOrientation(android.widget.LinearLayout.VERTICAL);
            int pad = (int) (16 * ctx.getResources().getDisplayMetrics().density);
            container.setPadding(pad, pad / 2, pad, pad / 2);

            // Instructions text
            TextView tvInstruction = new TextView(ctx);
            tvInstruction.setText(R.string.cloud_backup_instruction);
            tvInstruction.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            tvInstruction.setPadding(0, 0, 0, (int) (12 * ctx.getResources().getDisplayMetrics().density));
            container.addView(tvInstruction);

            // Image guide
            android.widget.ImageView ivGuide = new android.widget.ImageView(ctx);
            ivGuide.setImageResource(R.drawable.drive_instruction);
            ivGuide.setAdjustViewBounds(true);
            android.widget.LinearLayout.LayoutParams imgLp = new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
            ivGuide.setLayoutParams(imgLp);
            container.addView(ivGuide);

            scrollView.addView(container);

            androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                    .setTitle(R.string.cloud_backup_setup_title)
                    .setView(scrollView)
                    .setPositiveButton(R.string.pick_folder, (d, w) -> {
                        AppLockManager.setExpectingActivityResult(true);
                        folderPickerLauncher.launch(null);
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .setCancelable(true)
                    .create();

            BaseActivity.showDialog(ctx, dialog);
        }
    }

    /**
     * Main config dialog: shows current folder, password field, schedule
     * spinner, and buttons for manual backup + change folder.
     */
    private void showCloudBackupConfigDialog() {
        Context ctx = requireContext();
        String folderUri  = PreferenceUtil.getCloudBackupUri(ctx);
        String savedPass  = PreferenceUtil.getCloudBackupPassword(ctx);
        int    savedHours = PreferenceUtil.getCloudBackupIntervalHours(ctx);
        long   lastRun    = PreferenceUtil.getCloudBackupLastRun(ctx);

        // Build a short human-readable folder label from the URI
        String folderLabel = folderUri != null
                ? androidx.documentfile.provider.DocumentFile.fromTreeUri(ctx, Uri.parse(folderUri)) != null
                    ? "..." + folderUri.substring(Math.max(0, folderUri.lastIndexOf('%') - 0))
                          .replace("%2F", "/").replace("%3A", ":")
                    : folderUri
                : getString(R.string.label_none);
        // Trim for display
        if (folderLabel.length() > 45) folderLabel = "..." + folderLabel.substring(folderLabel.length() - 42);

        String lastRunLabel = lastRun == 0 ? getString(R.string.never) :
                new java.text.SimpleDateFormat("dd MMM yyyy HH:mm", java.util.Locale.getDefault())
                        .format(new java.util.Date(lastRun));

        View dialogView = LayoutInflater.from(ctx).inflate(
                android.R.layout.select_dialog_item, null); // placeholder; we build programmatically

        // ── Build dialog content programmatically ────────────────────────────
        android.widget.LinearLayout layout = new android.widget.LinearLayout(ctx);
        layout.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int) (16 * ctx.getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad / 2, pad, 0);

        // Folder info row
        TextView tvFolder = new TextView(ctx);
        tvFolder.setText(getString(R.string.label_folder_format, folderLabel));
        tvFolder.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        layout.addView(tvFolder);

        // Last run row
        TextView tvLast = new TextView(ctx);
        tvLast.setText(getString(R.string.label_last_backup_format, lastRunLabel));
        tvLast.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int)(4 * ctx.getResources().getDisplayMetrics().density);
        tvLast.setLayoutParams(lp);
        layout.addView(tvLast);

        // Divider
        View divider = new View(ctx);
        android.widget.LinearLayout.LayoutParams divLp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 1);
        divLp.topMargin = pad / 2;
        divLp.bottomMargin = pad / 2;
        divider.setLayoutParams(divLp);
        divider.setBackgroundColor(0x1F888888);
        layout.addView(divider);

        // Password field
        com.google.android.material.textfield.TextInputLayout tilPass =
                new com.google.android.material.textfield.TextInputLayout(ctx);
        tilPass.setHint(getString(R.string.hint_backup_password));
        tilPass.setHelperText(getString(R.string.helper_backup_password_optional));
        tilPass.setHelperTextEnabled(true);
        tilPass.setEndIconMode(com.google.android.material.textfield.TextInputLayout.END_ICON_PASSWORD_TOGGLE);
        TextInputEditText etPass = new TextInputEditText(ctx);
        etPass.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (savedPass != null) etPass.setText(savedPass);
        tilPass.addView(etPass);
        android.widget.LinearLayout.LayoutParams passLp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        tilPass.setLayoutParams(passLp);
        layout.addView(tilPass);

        // Schedule spinner
        TextView tvScheduleLabel = new TextView(ctx);
        tvScheduleLabel.setText(R.string.label_auto_backup_schedule);
        tvScheduleLabel.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);
        android.widget.LinearLayout.LayoutParams sLp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = (int)(12 * ctx.getResources().getDisplayMetrics().density);
        tvScheduleLabel.setLayoutParams(sLp);
        layout.addView(tvScheduleLabel);

        String[] scheduleLabels = getResources().getStringArray(R.array.cloud_backup_schedule_entries);
        int[]    scheduleHours  = {0, 24, 168, 720};
        Spinner spinner = new Spinner(ctx);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(ctx,
                android.R.layout.simple_spinner_item, scheduleLabels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        // Select previously saved value
        for (int i = 0; i < scheduleHours.length; i++) {
            if (scheduleHours[i] == savedHours) { spinner.setSelection(i); break; }
        }
        layout.addView(spinner);

        // Include media toggle
        boolean savedIncludeMedia = PreferenceUtil.getCloudBackupIncludeMedia(ctx);
        com.google.android.material.materialswitch.MaterialSwitch switchMedia =
                new com.google.android.material.materialswitch.MaterialSwitch(ctx);
        switchMedia.setText(R.string.label_include_media_attachments);
        switchMedia.setChecked(savedIncludeMedia);
        android.widget.LinearLayout.LayoutParams mediaLp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        mediaLp.topMargin = (int)(10 * ctx.getResources().getDisplayMetrics().density);
        mediaLp.bottomMargin = (int)(4 * ctx.getResources().getDisplayMetrics().density);
        switchMedia.setLayoutParams(mediaLp);
        layout.addView(switchMedia);

        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.cloud_backup_dialog_title)
                .setView(layout)
                .setPositiveButton(R.string.save_backup_now, null) // handled below
                .setNeutralButton(R.string.change_folder, (d, w) -> {
                    AppLockManager.setExpectingActivityResult(true);
                    folderPickerLauncher.launch(null);
                })
                .setNegativeButton(R.string.cancel, null)
                .create();

        dialog.setOnShowListener(d -> {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String password = etPass.getText() != null ? etPass.getText().toString().trim() : "";
                int selectedIdx = spinner.getSelectedItemPosition();
                int hours = scheduleHours[selectedIdx];
                boolean includeMedia = switchMedia.isChecked();

                PreferenceUtil.setCloudBackupPassword(ctx, password);
                PreferenceUtil.setCloudBackupIntervalHours(ctx, hours);
                PreferenceUtil.setCloudBackupIncludeMedia(ctx, includeMedia);

                applySchedule(hours);
                runManualCloudBackup(includeMedia);
                dialog.dismiss();
            });
        });

        BaseActivity.showDialog(ctx, dialog);
    }

    private void applySchedule(int intervalHours) {
        WorkManager wm = WorkManager.getInstance(requireContext());
        if (intervalHours <= 0) {
            wm.cancelUniqueWork(CLOUD_BACKUP_WORK_TAG);
            return;
        }
        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(
                DriveBackupWorker.class, intervalHours, TimeUnit.HOURS)
                .addTag(CLOUD_BACKUP_WORK_TAG)
                .build();
        wm.enqueueUniquePeriodicWork(
                CLOUD_BACKUP_WORK_TAG,
                ExistingPeriodicWorkPolicy.UPDATE,
                request);
    }

    private void runManualCloudBackup(boolean includeMedia) {
        Context ctx = requireContext();
        String folderUriStr = PreferenceUtil.getCloudBackupUri(ctx);
        String password     = PreferenceUtil.getCloudBackupPassword(ctx);

        if (folderUriStr == null || folderUriStr.isEmpty()) {
            Toast.makeText(ctx, R.string.toast_backup_folder_not_set, Toast.LENGTH_SHORT).show();
            return;
        }

        Uri folderUri = Uri.parse(folderUriStr);
        androidx.documentfile.provider.DocumentFile folder =
                androidx.documentfile.provider.DocumentFile.fromTreeUri(ctx, folderUri);

        if (folder == null || !folder.exists() || !folder.canWrite()) {
            Toast.makeText(ctx, R.string.toast_backup_folder_inaccessible, Toast.LENGTH_LONG).show();
            return;
        }

        String timestamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
                .format(new java.util.Date());
        String filename = "notivault_backup_" + timestamp + ".vault";

        androidx.documentfile.provider.DocumentFile newFile =
                folder.createFile("application/octet-stream", filename);
        if (newFile == null) {
            Toast.makeText(ctx, R.string.toast_backup_create_file_failed, Toast.LENGTH_LONG).show();
            return;
        }

        Intent intent = new Intent(ctx, com.zygisk_enc.notivault.service.BackupService.class);
        intent.setAction(com.zygisk_enc.notivault.service.BackupService.ACTION_EXPORT);
        intent.putExtra("uri", newFile.getUri().toString());
        intent.putExtra("password", password != null ? password : "");
        intent.putExtra("includeMedia", includeMedia);
        intent.putExtra("isCloudBackup", true);
        androidx.core.content.ContextCompat.startForegroundService(ctx, intent);

        Toast.makeText(ctx, R.string.toast_export_started, Toast.LENGTH_LONG).show();
    }

    // ─────────────────────────────────────────────────────────────────────────

    @Override
    public void onResume() {
        super.onResume();
        viewJustCreated = false;
        if (binding != null) {
            binding.swipeRefresh.removeCallbacks(stopRefreshRunnable);
            binding.swipeRefresh.setRefreshing(false);
        }
        if (adapter != null && getContext() != null) {
            Context ctx = requireContext();
            adapter.setShowReadUnreadStatus(PreferenceUtil.isShowReadUnreadEnabled(ctx));
            long currentBundlingVersion = PreferenceUtil.getBundlingConfigVersion(ctx);
            if (currentBundlingVersion != lastRenderedBundlingVersion
                    && lastRenderedRawList != null && !lastRenderedRawList.isEmpty()) {
                final long gen = ++listBuildGeneration;
                rebuildRenderedList(ctx, lastRenderedRawList, gen, currentBundlingVersion);
            }
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (binding != null) {
            binding.swipeRefresh.removeCallbacks(stopRefreshRunnable);
            binding.swipeRefresh.setRefreshing(false);
        }
    }

    @Override
    public void onDestroyView() {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).setToolbarScrollDate(null, false);
        }
        if (searchDebounceRunnable != null) {
            searchDebounceHandler.removeCallbacks(searchDebounceRunnable);
        }
        if (binding != null) {
            binding.swipeRefresh.removeCallbacks(stopRefreshRunnable);
            binding.swipeRefresh.setRefreshing(false);
            binding.getRoot().removeCallbacks(showLoadingRunnable);
        }
        super.onDestroyView();
        binding = null;
    }
}
