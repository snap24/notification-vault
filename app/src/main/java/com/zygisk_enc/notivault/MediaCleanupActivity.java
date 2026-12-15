package com.zygisk_enc.notivault;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.NotificationDao;
import com.zygisk_enc.notivault.util.AppExecutor;
import com.zygisk_enc.notivault.util.AppIconLoader;
import com.zygisk_enc.notivault.util.InstalledAppsRepository;
import com.zygisk_enc.notivault.util.MediaStorageHelper;
import com.zygisk_enc.notivault.util.ProfileUtil;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * M3 Glass storage cleanup screen styled after AppRulesActivity.
 * Tap an app to browse its saved media grid & swipe viewer; long-press an app to select & wipe.
 */
public class MediaCleanupActivity extends BaseActivity {

    private RecyclerView rvMediaApps;
    private TextInputEditText etSearch;
    private TextView tvToolbarTitle;
    private View layoutToolbarSelectionActions;
    private MaterialButton btnToolbarSelectAll;
    private MaterialButton btnToolbarClear;
    private LinearProgressIndicator progressWipe;
    private ChipGroup chipGroupFilters;
    private Chip chipAll;
    private Chip chipSelected;
    private Chip chipUser;
    private Chip chipSystem;
    private Chip chipWork;
    private MaterialButton btnWipeAll;
    private MaterialButton btnFloatingWipeSelected;
    private View layoutLoading;
    private View layoutEmpty;
    private TextView tvEmptyMedia;
    private AppBarLayout appBarMedia;

    private final List<MediaAppItem> allMediaItems = new ArrayList<>();
    private final List<MediaAppItem> currentChipItems = new ArrayList<>();
    private MediaAppsAdapter adapter;
    private int mediaLoadGeneration = 0;
    private boolean isWipeRunning = false;
    private long totalMediaBytes = 0L;
    private int totalMediaFiles = 0;
    private OnBackPressedCallback selectionBackPressedCallback;

    private final ActivityResultLauncher<Intent> galleryLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == RESULT_OK) {
                    loadMediaData();
                }
            }
    );

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_media_cleanup);

        MaterialToolbar toolbar = findViewById(R.id.toolbar_media_cleanup);
        toolbar.setNavigationOnClickListener(v -> handleBackNavigation());

        selectionBackPressedCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackProgressed(@NonNull androidx.activity.BackEventCompat backEvent) {
                BaseActivity.applyPredictiveBackTransform(btnFloatingWipeSelected, backEvent, 0.08f, 14f, 0.25f);
                BaseActivity.applyPredictiveBackTransform(layoutToolbarSelectionActions, backEvent, 0.04f, 10f, 0.25f);
            }

            @Override
            public void handleOnBackCancelled() {
                BaseActivity.resetPredictiveBackTransform(btnFloatingWipeSelected, true);
                BaseActivity.resetPredictiveBackTransform(layoutToolbarSelectionActions, true);
            }

            @Override
            public void handleOnBackPressed() {
                BaseActivity.resetPredictiveBackTransform(btnFloatingWipeSelected, false);
                BaseActivity.resetPredictiveBackTransform(layoutToolbarSelectionActions, false);
                if (isSelectionMode()) {
                    clearSelection();
                } else {
                    setEnabled(false);
                }
            }
        };
        getOnBackPressedDispatcher().addCallback(this, selectionBackPressedCallback);

        tvToolbarTitle = findViewById(R.id.tv_toolbar_media_title);
        layoutToolbarSelectionActions = findViewById(R.id.layout_toolbar_selection_actions);
        btnToolbarSelectAll = findViewById(R.id.btn_toolbar_select_all);
        btnToolbarClear = findViewById(R.id.btn_toolbar_clear);

        rvMediaApps = findViewById(R.id.rv_media_apps);
        rvMediaApps.setLayoutManager(new LinearLayoutManager(this));

        etSearch = findViewById(R.id.et_search_apps);
        progressWipe = findViewById(R.id.progress_media_wipe);
        chipGroupFilters = findViewById(R.id.chip_group_media_filters);
        chipAll = findViewById(R.id.chip_all);
        chipSelected = findViewById(R.id.chip_selected);
        chipUser = findViewById(R.id.chip_user);
        chipSystem = findViewById(R.id.chip_system);
        chipWork = findViewById(R.id.chip_work);
        btnWipeAll = findViewById(R.id.btn_wipe_all);
        btnFloatingWipeSelected = findViewById(R.id.btn_floating_wipe_selected);
        layoutLoading = findViewById(R.id.layout_loading);
        layoutEmpty = findViewById(R.id.layout_empty);
        tvEmptyMedia = findViewById(R.id.tv_empty_media);
        appBarMedia = findViewById(R.id.app_bar_media);

        adapter = new MediaAppsAdapter(this, new MediaAppsAdapter.OnItemInteractionListener() {
            @Override
            public void onItemTap(MediaAppItem item) {
                if (isWipeRunning) return;
                if (isSelectionMode()) {
                    toggleItemSelection(item);
                } else {
                    openAppGallery(item);
                }
            }

            @Override
            public void onItemLongPress(MediaAppItem item) {
                if (isWipeRunning) return;
                toggleItemSelection(item);
            }
        });
        rvMediaApps.setAdapter(adapter);

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.filter(s != null ? s.toString() : "");
                updateEmptyAndListVisibility();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        chipGroupFilters.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (appBarMedia != null) {
                appBarMedia.setExpanded(true, true);
            }
            applySelectedFilterChip(true);
        });

        btnToolbarSelectAll.setOnClickListener(v -> {
            if (!isWipeRunning) {
                selectAllVisible();
            }
        });
        btnToolbarClear.setOnClickListener(v -> {
            if (!isWipeRunning) {
                clearSelection();
            }
        });

        View.OnClickListener wipeSelectedClick = v -> confirmWipeSelected();
        btnFloatingWipeSelected.setOnClickListener(wipeSelectedClick);
        btnWipeAll.setOnClickListener(v -> confirmWipeAll());

        updateSelectionUi();
        loadMediaData();
    }

    private void handleBackNavigation() {
        if (isSelectionMode()) {
            clearSelection();
        } else {
            finish();
        }
    }

    private void openAppGallery(MediaAppItem item) {
        Intent intent = new Intent(this, AppMediaGalleryActivity.class);
        intent.putExtra(AppMediaGalleryActivity.EXTRA_PACKAGE_NAME, item.packageName);
        intent.putExtra(AppMediaGalleryActivity.EXTRA_APP_NAME, item.appName);
        intent.putExtra(AppMediaGalleryActivity.EXTRA_USER_ID, item.userId);
        intent.putExtra(AppMediaGalleryActivity.EXTRA_IS_WORK_PROFILE, item.isWorkProfile);
        intent.putExtra(AppMediaGalleryActivity.EXTRA_IS_ORPHANED, item.isOrphanedGroup);
        galleryLauncher.launch(intent);
    }

    private void loadMediaData() {
        final int loadGen = ++mediaLoadGeneration;
        layoutLoading.setVisibility(View.VISIBLE);
        rvMediaApps.setVisibility(View.GONE);
        layoutEmpty.setVisibility(View.GONE);

        InstalledAppsRepository.getInstance(this).loadApps(snapshot -> {
            if (isFinishing() || isDestroyed() || loadGen != mediaLoadGeneration) return;

            AppExecutor.execute(() -> {
                Map<String, InstalledAppsRepository.InstalledAppEntry> installedMap = new LinkedHashMap<>();
                addInstalledEntries(installedMap, snapshot.personalUserApps);
                addInstalledEntries(installedMap, snapshot.personalSystemApps);
                addInstalledEntries(installedMap, snapshot.workApps);

                Context appCtx = getApplicationContext();
                File filesDir = appCtx.getFilesDir();
                AppDatabase db = AppDatabase.getInstance(appCtx);
                List<NotificationDao.MediaRowItem> rows = db.notificationDao().getAllMediaRowsSync();

                Map<String, MediaAppItem> grouped = new LinkedHashMap<>();
                Set<String> allReferencedAbsPaths = new HashSet<>();

                if (rows != null) {
                    for (NotificationDao.MediaRowItem row : rows) {
                        if (row == null || row.imagePath == null || row.imagePath.trim().isEmpty()) {
                            continue;
                        }
                        String pkg = row.packageName != null ? row.packageName : "";
                        String key = pkg + "|" + row.userId;

                        MediaAppItem item = grouped.get(key);
                        if (item == null) {
                            item = new MediaAppItem();
                            item.packageName = pkg;
                            item.userId = row.userId;
                            InstalledAppsRepository.InstalledAppEntry installed = installedMap.get(key);
                            if (installed != null) {
                                item.appName = installed.appName;
                                item.isSystemApp = installed.isSystem;
                                item.isWorkProfile = installed.isWorkProfile;
                            } else {
                                item.appName = (row.appName != null && !row.appName.trim().isEmpty())
                                        ? row.appName
                                        : pkg;
                                item.isSystemApp = false;
                                item.isWorkProfile = ProfileUtil.isWorkProfile(appCtx, row.userId);
                            }
                            grouped.put(key, item);
                        }

                        String[] tokens = row.imagePath.split("\\|");
                        for (String token : tokens) {
                            if (token == null) continue;
                            String trimmed = token.trim();
                            if (trimmed.isEmpty()) continue;
                            File f = MediaStorageHelper.resolveMediaFile(filesDir, trimmed);
                            String absPath = f.getAbsolutePath();
                            allReferencedAbsPaths.add(absPath);
                            if (item.uniqueFilePaths.add(absPath)) {
                                if (f.exists() && f.isFile()) {
                                    item.fileCount++;
                                    item.totalBytes += f.length();
                                } else {
                                    item.staleRefCount++;
                                }
                            }
                        }
                    }
                }

                List<MediaAppItem> loadedList = new ArrayList<>();
                long computedTotalBytes = 0L;
                Set<String> countedUniqueExistingFiles = new HashSet<>();

                for (MediaAppItem item : grouped.values()) {
                    if (item.fileCount == 0 && item.staleRefCount == 0) {
                        continue;
                    }
                    loadedList.add(item);
                    for (String absPath : item.uniqueFilePaths) {
                        if (countedUniqueExistingFiles.add(absPath)) {
                            File f = new File(absPath);
                            if (f.exists() && f.isFile()) {
                                computedTotalBytes += f.length();
                            }
                        }
                    }
                }

                loadedList.sort((a, b) -> {
                    int bytesCmp = Long.compare(b.totalBytes, a.totalBytes);
                    if (bytesCmp != 0) return bytesCmp;
                    int countCmp = Integer.compare(b.getDisplayCount(), a.getDisplayCount());
                    if (countCmp != 0) return countCmp;
                    return a.appName.compareToIgnoreCase(b.appName);
                });

                MediaAppItem orphanedItem = new MediaAppItem();
                orphanedItem.isOrphanedGroup = true;
                orphanedItem.packageName = MediaStorageHelper.ORPHANED_PACKAGE_KEY;
                orphanedItem.appName = getString(R.string.media_item_orphaned_name);
                orphanedItem.userId = 0;

                if (filesDir != null && filesDir.exists()) {
                    File[] dirFiles = filesDir.listFiles();
                    if (dirFiles != null) {
                        for (File f : dirFiles) {
                            if (f.isFile() && MediaStorageHelper.isMediaFileName(f.getName())) {
                                String absPath = f.getAbsolutePath();
                                if (!allReferencedAbsPaths.contains(absPath)) {
                                    orphanedItem.uniqueFilePaths.add(absPath);
                                    orphanedItem.fileCount++;
                                    long len = f.length();
                                    orphanedItem.totalBytes += len;
                                    if (countedUniqueExistingFiles.add(absPath)) {
                                        computedTotalBytes += len;
                                    }
                                }
                            }
                        }
                    }
                }

                int totalFiles = countedUniqueExistingFiles.size();
                int orphanCount = orphanedItem.fileCount;
                if (orphanCount > 0) {
                    loadedList.add(orphanedItem);
                }

                final long finalBytes = computedTotalBytes;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || loadGen != mediaLoadGeneration) return;
                    layoutLoading.setVisibility(View.GONE);

                    allMediaItems.clear();
                    allMediaItems.addAll(loadedList);
                    totalMediaBytes = finalBytes;
                    totalMediaFiles = totalFiles;

                    boolean hasWorkMedia = false;
                    for (MediaAppItem item : allMediaItems) {
                        if (item.isWorkProfile) {
                            hasWorkMedia = true;
                            break;
                        }
                    }
                    chipWork.setVisibility(hasWorkMedia ? View.VISIBLE : View.GONE);
                    if (!hasWorkMedia && chipWork.isChecked()) {
                        chipAll.setChecked(true);
                    }

                    applySelectedFilterChip(false);
                });
            });
        });
    }

    private static void addInstalledEntries(
            Map<String, InstalledAppsRepository.InstalledAppEntry> map,
            List<InstalledAppsRepository.InstalledAppEntry> entries) {
        if (entries == null) return;
        for (InstalledAppsRepository.InstalledAppEntry entry : entries) {
            map.put(entry.packageName + "|" + entry.userId, entry);
        }
    }

    private void applySelectedFilterChip(boolean clearSearch) {
        currentChipItems.clear();
        for (MediaAppItem item : allMediaItems) {
            if (chipSelected.isChecked()) {
                if (item.isSelected) currentChipItems.add(item);
            } else if (chipUser.isChecked()) {
                if (!item.isSystemApp && !item.isWorkProfile && !item.isOrphanedGroup) {
                    currentChipItems.add(item);
                }
            } else if (chipSystem.isChecked()) {
                if (item.isSystemApp && !item.isWorkProfile) {
                    currentChipItems.add(item);
                }
            } else if (chipWork.isChecked()) {
                if (item.isWorkProfile) {
                    currentChipItems.add(item);
                }
            } else {
                currentChipItems.add(item);
            }
        }

        if (clearSearch && etSearch.getText() != null && etSearch.getText().length() > 0) {
            etSearch.setText("");
        }

        adapter.setList(currentChipItems);
        String query = etSearch.getText() != null ? etSearch.getText().toString() : "";
        if (!query.isEmpty()) {
            adapter.filter(query);
        }

        updateSelectionUi();
        updateEmptyAndListVisibility();
    }

    private void toggleItemSelection(MediaAppItem item) {
        item.isSelected = !item.isSelected;
        adapter.notifyItemChangedFor(item);
        if (chipSelected.isChecked() && !hasAnySelected()) {
            chipAll.setChecked(true);
            return;
        }
        if (chipSelected.isChecked() && !item.isSelected) {
            applySelectedFilterChip(false);
            return;
        }
        updateSelectionUi();
    }

    private void selectAllVisible() {
        List<MediaAppItem> visible = adapter.getFilteredList();
        if (visible.isEmpty()) return;
        for (MediaAppItem item : visible) {
            item.isSelected = true;
        }
        adapter.notifyDataSetChanged();
        updateSelectionUi();
    }

    private void clearSelection() {
        for (MediaAppItem item : allMediaItems) {
            item.isSelected = false;
        }
        if (chipSelected.isChecked()) {
            chipAll.setChecked(true);
        } else {
            adapter.notifyDataSetChanged();
            updateSelectionUi();
        }
    }

    private boolean isSelectionMode() {
        return hasAnySelected();
    }

    private boolean hasAnySelected() {
        for (MediaAppItem item : allMediaItems) {
            if (item.isSelected) return true;
        }
        return false;
    }

    private void updateSelectionUi() {
        List<MediaAppItem> selected = getSelectedItems();
        int selectedCount = selected.size();
        boolean selectionActive = selectedCount > 0;
        boolean hasAnyMedia = !allMediaItems.isEmpty();

        tvToolbarTitle.setText(selectionActive
                ? getString(R.string.media_cleanup_selected_count, selectedCount)
                : getString(R.string.action_media));
        layoutToolbarSelectionActions.setVisibility(selectionActive && !isWipeRunning ? View.VISIBLE : View.GONE);
        chipSelected.setVisibility(selectionActive ? View.VISIBLE : View.GONE);

        btnWipeAll.setVisibility(selectionActive ? View.GONE : View.VISIBLE);
        btnWipeAll.setEnabled(hasAnyMedia && !isWipeRunning);
        btnWipeAll.setAlpha(hasAnyMedia && !isWipeRunning ? 1.0f : 0.48f);

        btnFloatingWipeSelected.setText(getString(R.string.action_wipe_selected_media, selectedCount));
        btnFloatingWipeSelected.setVisibility(selectionActive && !isWipeRunning ? View.VISIBLE : View.GONE);
        btnFloatingWipeSelected.setEnabled(selectionActive && !isWipeRunning);

        int bottomPadPx = Math.round((selectionActive ? 84f : 20f) * getResources().getDisplayMetrics().density);
        if (rvMediaApps.getPaddingBottom() != bottomPadPx) {
            rvMediaApps.setPadding(
                    rvMediaApps.getPaddingLeft(),
                    rvMediaApps.getPaddingTop(),
                    rvMediaApps.getPaddingRight(),
                    bottomPadPx);
        }
        if (selectionBackPressedCallback != null) {
            selectionBackPressedCallback.setEnabled(selectionActive);
        }
    }

    private void updateEmptyAndListVisibility() {
        boolean isEmpty = adapter.getItemCount() == 0;
        if (isEmpty) {
            rvMediaApps.setVisibility(View.GONE);
            layoutEmpty.setVisibility(View.VISIBLE);
            String query = etSearch.getText() != null ? etSearch.getText().toString().trim() : "";
            if (!query.isEmpty()) {
                tvEmptyMedia.setText(R.string.empty_search_apps);
            } else if (chipSelected.isChecked() && !allMediaItems.isEmpty()) {
                tvEmptyMedia.setText(R.string.empty_media_selected);
            } else if (allMediaItems.isEmpty()) {
                tvEmptyMedia.setText(R.string.empty_media_cleanup);
            } else {
                tvEmptyMedia.setText(R.string.no_apps_found);
            }
        } else {
            layoutEmpty.setVisibility(View.GONE);
            rvMediaApps.setVisibility(View.VISIBLE);
        }
    }

    private List<MediaAppItem> getSelectedItems() {
        List<MediaAppItem> selected = new ArrayList<>();
        for (MediaAppItem item : allMediaItems) {
            if (item.isSelected) {
                selected.add(item);
            }
        }
        return selected;
    }

    private void confirmWipeSelected() {
        if (isWipeRunning || isFinishing() || isDestroyed()) return;
        List<MediaAppItem> selected = getSelectedItems();
        if (selected.isEmpty()) return;

        int fileTotal = 0;
        long bytesTotal = 0L;
        Set<String> seenFiles = new HashSet<>();
        for (MediaAppItem item : selected) {
            fileTotal += item.getDisplayCount();
            for (String path : item.uniqueFilePaths) {
                if (seenFiles.add(path)) {
                    File f = new File(path);
                    if (f.exists() && f.isFile()) {
                        bytesTotal += f.length();
                    }
                }
            }
        }

        BaseActivity.showDialog(this, new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.wipe_selected_media_confirm_title)
                .setMessage(getString(
                        R.string.wipe_selected_media_confirm_message,
                        selected.size(),
                        fileTotal,
                        MediaStorageHelper.formatBytes(bytesTotal)))
                .setPositiveButton(R.string.action_wipe_media_confirm, (d, w) -> performWipeSelected(selected))
                .setNegativeButton(R.string.cancel, null));
    }

    private void confirmWipeAll() {
        if (isWipeRunning || allMediaItems.isEmpty() || isFinishing() || isDestroyed()) return;

        int displayCount = totalMediaFiles > 0 ? totalMediaFiles : countAllStaleRefs();
        BaseActivity.showDialog(this, new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.wipe_all_media_confirm_title)
                .setMessage(getString(
                        R.string.wipe_all_media_confirm_message,
                        displayCount,
                        MediaStorageHelper.formatBytes(totalMediaBytes)))
                .setPositiveButton(R.string.action_wipe_media_confirm, (d, w) -> performWipeAll())
                .setNegativeButton(R.string.cancel, null));
    }

    private int countAllStaleRefs() {
        int count = 0;
        for (MediaAppItem item : allMediaItems) {
            count += item.getDisplayCount();
        }
        return count;
    }

    private void setWipeRunning(boolean running) {
        isWipeRunning = running;
        progressWipe.setVisibility(running ? View.VISIBLE : View.GONE);
        adapter.setInteractive(!running);
        updateSelectionUi();
    }

    private void performWipeSelected(List<MediaAppItem> selected) {
        setWipeRunning(true);
        Context appCtx = getApplicationContext();

        AppExecutor.execute(() -> {
            AppDatabase db = AppDatabase.getInstance(appCtx);
            NotificationDao dao = db.notificationDao();
            File filesDir = appCtx.getFilesDir();

            db.runInTransaction(() -> {
                for (MediaAppItem item : selected) {
                    if (!item.isOrphanedGroup) {
                        dao.clearImagePathsForPackageAndUser(item.packageName, item.userId);
                    }
                }
            });

            Set<String> stillReferenced = MediaStorageHelper.collectRemainingMediaPaths(dao, filesDir);
            int deletedCount = 0;
            long freedBytes = 0L;
            Set<String> deletedOnce = new HashSet<>();

            for (MediaAppItem item : selected) {
                for (String path : item.uniqueFilePaths) {
                    if (!stillReferenced.contains(path) && deletedOnce.add(path)) {
                        File f = new File(path);
                        if (f.exists() && f.isFile()) {
                            long len = f.length();
                            if (f.delete()) {
                                deletedCount++;
                                freedBytes += len;
                            }
                        }
                    }
                }
            }

            MediaStorageHelper.finalizeMediaWipe(db, appCtx);

            final int finalDeleted = deletedCount;
            final long finalFreed = freedBytes;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setWipeRunning(false);
                Toast.makeText(
                        this,
                        getString(R.string.toast_media_wiped, finalDeleted, MediaStorageHelper.formatBytes(finalFreed)),
                        Toast.LENGTH_LONG).show();
                loadMediaData();
            });
        });
    }

    private void performWipeAll() {
        setWipeRunning(true);
        Context appCtx = getApplicationContext();
        final long wipeStartMs = System.currentTimeMillis();

        AppExecutor.execute(() -> {
            AppDatabase db = AppDatabase.getInstance(appCtx);
            NotificationDao dao = db.notificationDao();
            File filesDir = appCtx.getFilesDir();

            final List<NotificationDao.MediaRowItem> clearedRows = new ArrayList<>();
            db.runInTransaction(() -> {
                List<NotificationDao.MediaRowItem> rows = dao.getAllMediaRowsSync();
                if (rows != null) {
                    clearedRows.addAll(rows);
                }
                dao.clearAllImagePaths();
            });

            int deletedCount = 0;
            long freedBytes = 0L;
            Set<String> deletedOnce = new HashSet<>();

            for (NotificationDao.MediaRowItem row : clearedRows) {
                if (row == null || row.imagePath == null) continue;
                String[] tokens = row.imagePath.split("\\|");
                for (String token : tokens) {
                    if (token == null) continue;
                    String trimmed = token.trim();
                    if (trimmed.isEmpty()) continue;
                    File f = MediaStorageHelper.resolveMediaFile(filesDir, trimmed);
                    String abs = f.getAbsolutePath();
                    if (deletedOnce.add(abs) && f.exists() && f.isFile()) {
                        long len = f.length();
                        if (f.delete()) {
                            deletedCount++;
                            freedBytes += len;
                        }
                    }
                }
            }

            if (filesDir != null && filesDir.exists()) {
                File[] files = filesDir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (f.isFile() && MediaStorageHelper.isMediaFileName(f.getName()) && f.lastModified() <= wipeStartMs) {
                            String abs = f.getAbsolutePath();
                            if (deletedOnce.add(abs)) {
                                long len = f.length();
                                if (f.delete()) {
                                    deletedCount++;
                                    freedBytes += len;
                                }
                            }
                        }
                    }
                }
            }

            MediaStorageHelper.finalizeMediaWipe(db, appCtx);

            final int finalDeleted = deletedCount;
            final long finalFreed = freedBytes;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setWipeRunning(false);
                Toast.makeText(
                        this,
                        getString(R.string.toast_media_wiped, finalDeleted, MediaStorageHelper.formatBytes(finalFreed)),
                        Toast.LENGTH_LONG).show();
                loadMediaData();
            });
        });
    }

    static class MediaAppItem {
        String packageName;
        String appName;
        int userId = 0;
        boolean isSystemApp;
        boolean isWorkProfile;
        boolean isOrphanedGroup;
        boolean isSelected;
        int fileCount;
        int staleRefCount;
        long totalBytes;
        final Set<String> uniqueFilePaths = new HashSet<>();

        int getDisplayCount() {
            return fileCount > 0 ? fileCount : staleRefCount;
        }
    }

    static class MediaAppsAdapter extends RecyclerView.Adapter<MediaAppsAdapter.ViewHolder> {

        interface OnItemInteractionListener {
            void onItemTap(MediaAppItem item);
            void onItemLongPress(MediaAppItem item);
        }

        private final AppCompatActivity activity;
        private final List<MediaAppItem> fullList = new ArrayList<>();
        private final List<MediaAppItem> filteredList = new ArrayList<>();
        private final OnItemInteractionListener listener;
        private boolean interactive = true;

        MediaAppsAdapter(AppCompatActivity activity, OnItemInteractionListener listener) {
            this.activity = activity;
            this.listener = listener;
        }

        void setInteractive(boolean interactive) {
            this.interactive = interactive;
            notifyDataSetChanged();
        }

        void setList(List<MediaAppItem> list) {
            fullList.clear();
            if (list != null) {
                fullList.addAll(list);
            }
            filter("");
        }

        void filter(String query) {
            filteredList.clear();
            if (query == null || query.trim().isEmpty()) {
                filteredList.addAll(fullList);
            } else {
                String lower = query.toLowerCase(Locale.ROOT).trim();
                for (MediaAppItem item : fullList) {
                    if (item.appName.toLowerCase(Locale.ROOT).contains(lower)
                            || item.packageName.toLowerCase(Locale.ROOT).contains(lower)) {
                        filteredList.add(item);
                    }
                }
            }
            notifyDataSetChanged();
        }

        List<MediaAppItem> getFilteredList() {
            return filteredList;
        }

        void notifyItemChangedFor(MediaAppItem target) {
            int idx = filteredList.indexOf(target);
            if (idx >= 0) {
                notifyItemChanged(idx);
            } else {
                notifyDataSetChanged();
            }
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_media_app, parent, false);
            return new ViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            MediaAppItem item = filteredList.get(position);
            holder.tvName.setText(item.appName);
            holder.tvWorkBadge.setVisibility(item.isWorkProfile ? View.VISIBLE : View.GONE);

            int displayCount = item.getDisplayCount();
            String formattedSize = MediaStorageHelper.formatBytes(item.totalBytes);
            String stats = displayCount == 1
                    ? activity.getString(R.string.media_item_subtitle_single, formattedSize)
                    : activity.getString(R.string.media_item_subtitle, displayCount, formattedSize);
            holder.tvStats.setText(stats);

            if (item.isOrphanedGroup) {
                holder.ivIcon.setImageResource(R.drawable.ic_apps);
                int iconTint = MaterialColors.getColor(
                        activity, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);
                holder.ivIcon.setImageTintList(ColorStateList.valueOf(iconTint));
            } else {
                holder.ivIcon.setImageTintList(null);
                AppIconLoader.getInstance(activity).loadInto(
                        holder.ivIcon, item.packageName, item.userId, R.drawable.ic_code);
            }

            int cardColorAttr = item.isSelected ? R.attr.glassSurfaceTonal : R.attr.glassSurface;
            int strokeColorAttr = item.isSelected ? R.attr.glassStrokeTonal : R.attr.glassStroke;
            int cardColor = MaterialColors.getColor(activity, cardColorAttr, Color.TRANSPARENT);
            int strokeColor = MaterialColors.getColor(activity, strokeColorAttr, Color.GRAY);
            holder.card.setCardBackgroundColor(ColorStateList.valueOf(cardColor));
            holder.card.setStrokeColor(ColorStateList.valueOf(strokeColor));
            holder.badgeSelected.setVisibility(item.isSelected ? View.VISIBLE : View.GONE);

            holder.card.setEnabled(interactive);
            holder.card.setOnClickListener(v -> {
                if (interactive && listener != null) {
                    listener.onItemTap(item);
                }
            });
            holder.card.setOnLongClickListener(v -> {
                if (!interactive || listener == null) return false;
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                listener.onItemLongPress(item);
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return filteredList.size();
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            final MaterialCardView card;
            final ImageView ivIcon;
            final TextView tvName;
            final TextView tvWorkBadge;
            final TextView tvStats;
            final View badgeSelected;

            ViewHolder(@NonNull View itemView) {
                super(itemView);
                card = itemView.findViewById(R.id.card_media_app);
                ivIcon = itemView.findViewById(R.id.iv_app_icon);
                tvName = itemView.findViewById(R.id.tv_app_name);
                tvWorkBadge = itemView.findViewById(R.id.tv_work_badge);
                tvStats = itemView.findViewById(R.id.tv_media_stats);
                badgeSelected = itemView.findViewById(R.id.badge_selected);
            }
        }
    }
}
