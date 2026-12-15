package com.zygisk_enc.notivault;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.util.DisplayMetrics;
import android.util.LruCache;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.NotificationDao;
import com.zygisk_enc.notivault.util.AppExecutor;
import com.zygisk_enc.notivault.util.AppIconLoader;
import com.zygisk_enc.notivault.util.EncryptionHelper;
import com.zygisk_enc.notivault.util.MediaStorageHelper;
import com.zygisk_enc.notivault.view.ZoomableImageView;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Displays all saved notification media for a single app in a 3-column M3 Glass grid,
 * with long-press multi-selection (Save / Delete) and a fullscreen ViewPager2 swipe viewer.
 */
public class AppMediaGalleryActivity extends BaseActivity {

    public static final String EXTRA_PACKAGE_NAME = "extra_package_name";
    public static final String EXTRA_APP_NAME = "extra_app_name";
    public static final String EXTRA_USER_ID = "extra_user_id";
    public static final String EXTRA_IS_WORK_PROFILE = "extra_is_work_profile";
    public static final String EXTRA_IS_ORPHANED = "extra_is_orphaned";

    private static final int GRID_SPAN_COUNT = 3;
    private static final int THUMB_TARGET_PX = 380;
    private static final int VIEWER_MAX_DIM_CAP_PX = 2048;

    private String packageName = "";
    private String appName = "";
    private int userId = 0;
    private boolean isWorkProfile = false;
    private boolean isOrphanedGroup = false;

    private ImageView ivAppIcon;
    private TextView tvTitle;
    private View tvWorkBadge;
    private TextView tvSubtitle;
    private MaterialButton btnWipeAll;
    private View layoutSelectionActions;
    private MaterialButton btnSelectAll;
    private MaterialButton btnClear;
    private LinearProgressIndicator progressBusy;

    private RecyclerView rvGrid;
    private View layoutLoading;
    private View layoutEmpty;
    private View layoutSelectionBar;
    private MaterialButton btnGridSaveSelected;
    private MaterialButton btnGridDeleteSelected;

    private View layoutFullscreenViewer;
    private ViewPager2 vpFullscreen;
    private View layoutViewerTopBar;
    private ImageButton btnViewerClose;
    private TextView tvViewerCounter;
    private TextView tvViewerMeta;
    private View layoutViewerBottomBar;
    private MaterialButton btnViewerSave;
    private MaterialButton btnViewerDelete;

    private final List<MediaPhotoItem> mediaItems = new ArrayList<>();
    private GridMediaAdapter gridAdapter;
    private FullscreenPagerAdapter pagerAdapter;

    private ExecutorService decodeExecutor;
    private LruCache<String, Bitmap> thumbCache;
    private LruCache<String, Bitmap> viewerCache;
    private OnBackPressedCallback galleryBackPressedCallback;
    private boolean isViewerOpen = false;
    private int loadGeneration = 0;
    private volatile boolean cachesDisposed = false;
    private boolean isBusy = false;
    private boolean hasDeletedAnything = false;
    private boolean viewerChromeVisible = true;
    private int viewerMaxDimPx = 1600;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_app_media_gallery);

        packageName = getIntent().getStringExtra(EXTRA_PACKAGE_NAME);
        if (packageName == null) packageName = "";
        appName = getIntent().getStringExtra(EXTRA_APP_NAME);
        if (appName == null || appName.trim().isEmpty()) appName = packageName;
        userId = getIntent().getIntExtra(EXTRA_USER_ID, 0);
        isWorkProfile = getIntent().getBooleanExtra(EXTRA_IS_WORK_PROFILE, false);
        isOrphanedGroup = getIntent().getBooleanExtra(EXTRA_IS_ORPHANED, false);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        viewerMaxDimPx = Math.min(VIEWER_MAX_DIM_CAP_PX, Math.max(1280, Math.max(dm.widthPixels, dm.heightPixels)));

        int maxMemoryKb = (int) (Runtime.getRuntime().maxMemory() / 1024L);
        int thumbCacheKb = Math.max(4096, Math.min(20480, maxMemoryKb / 10));
        int viewerCacheKb = Math.max(8192, Math.min(32768, maxMemoryKb / 8));
        thumbCache = new LruCache<String, Bitmap>(thumbCacheKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
        viewerCache = new LruCache<String, Bitmap>(viewerCacheKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
        decodeExecutor = Executors.newFixedThreadPool(3);

        bindViews();
        setupToolbarAndCallbacks();
        loadAppMedia();
    }

    private void bindViews() {
        ivAppIcon = findViewById(R.id.iv_gallery_app_icon);
        tvTitle = findViewById(R.id.tv_gallery_title);
        tvWorkBadge = findViewById(R.id.tv_gallery_work_badge);
        tvSubtitle = findViewById(R.id.tv_gallery_subtitle);
        btnWipeAll = findViewById(R.id.btn_gallery_wipe_all);
        layoutSelectionActions = findViewById(R.id.layout_gallery_selection_actions);
        btnSelectAll = findViewById(R.id.btn_gallery_select_all);
        btnClear = findViewById(R.id.btn_gallery_clear);
        progressBusy = findViewById(R.id.progress_gallery_busy);

        rvGrid = findViewById(R.id.rv_media_grid);
        rvGrid.setLayoutManager(new GridLayoutManager(this, GRID_SPAN_COUNT));
        layoutLoading = findViewById(R.id.layout_gallery_loading);
        layoutEmpty = findViewById(R.id.layout_gallery_empty);
        layoutSelectionBar = findViewById(R.id.layout_grid_selection_bar);
        btnGridSaveSelected = findViewById(R.id.btn_grid_save_selected);
        btnGridDeleteSelected = findViewById(R.id.btn_grid_delete_selected);

        layoutFullscreenViewer = findViewById(R.id.layout_fullscreen_viewer);
        vpFullscreen = findViewById(R.id.vp_fullscreen_media);
        layoutViewerTopBar = findViewById(R.id.layout_viewer_top_bar);
        btnViewerClose = findViewById(R.id.btn_viewer_close);
        tvViewerCounter = findViewById(R.id.tv_viewer_counter);
        tvViewerMeta = findViewById(R.id.tv_viewer_meta);
        layoutViewerBottomBar = findViewById(R.id.layout_viewer_bottom_bar);
        btnViewerSave = findViewById(R.id.btn_viewer_save);
        btnViewerDelete = findViewById(R.id.btn_viewer_delete);

        tvTitle.setText(appName);
        tvWorkBadge.setVisibility(isWorkProfile ? View.VISIBLE : View.GONE);
        if (isOrphanedGroup) {
            ivAppIcon.setImageResource(R.drawable.ic_apps);
            int iconTint = MaterialColors.getColor(
                    this, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);
            ivAppIcon.setImageTintList(ColorStateList.valueOf(iconTint));
        } else {
            ivAppIcon.setImageTintList(null);
            AppIconLoader.getInstance(this).loadInto(ivAppIcon, packageName, userId, R.drawable.ic_code);
        }

        gridAdapter = new GridMediaAdapter();
        rvGrid.setAdapter(gridAdapter);

        pagerAdapter = new FullscreenPagerAdapter();
        vpFullscreen.setAdapter(pagerAdapter);
        vpFullscreen.setOffscreenPageLimit(1);
        vpFullscreen.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                updateViewerHeader(position);
                if (position >= 0 && position < mediaItems.size()) {
                    rvGrid.scrollToPosition(position);
                }
            }
        });
    }

    private void setupToolbarAndCallbacks() {
        MaterialToolbar toolbar = findViewById(R.id.toolbar_gallery);
        toolbar.setNavigationOnClickListener(v -> handleBackPressed());

        galleryBackPressedCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackProgressed(@NonNull androidx.activity.BackEventCompat backEvent) {
                if (isViewerOpen && layoutFullscreenViewer.getVisibility() == View.VISIBLE) {
                    BaseActivity.applyPredictiveBackTransform(layoutFullscreenViewer, backEvent, 0.10f, 22f, 0.15f);
                } else if (hasAnySelected()) {
                    BaseActivity.applyPredictiveBackTransform(layoutSelectionBar, backEvent, 0.05f, 14f, 0.25f);
                }
            }

            @Override
            public void handleOnBackCancelled() {
                BaseActivity.resetPredictiveBackTransform(layoutFullscreenViewer, true);
                BaseActivity.resetPredictiveBackTransform(layoutSelectionBar, true);
            }

            @Override
            public void handleOnBackPressed() {
                BaseActivity.resetPredictiveBackTransform(layoutFullscreenViewer, false);
                BaseActivity.resetPredictiveBackTransform(layoutSelectionBar, false);
                if (layoutFullscreenViewer.getVisibility() == View.VISIBLE) {
                    closeViewer();
                } else if (hasAnySelected()) {
                    clearSelection();
                } else {
                    setEnabled(false);
                }
            }
        };
        getOnBackPressedDispatcher().addCallback(this, galleryBackPressedCallback);

        btnWipeAll.setOnClickListener(v -> {
            if (!isBusy && !mediaItems.isEmpty()) {
                confirmDeletePhotos(new ArrayList<>(mediaItems), false);
            }
        });

        btnSelectAll.setOnClickListener(v -> {
            if (!isBusy) selectAllPhotos();
        });
        btnClear.setOnClickListener(v -> {
            if (!isBusy) clearSelection();
        });

        btnGridSaveSelected.setOnClickListener(v -> {
            if (isBusy) return;
            List<MediaPhotoItem> selected = getSelectedPhotos();
            if (selected.isEmpty()) return;
            List<String> paths = new ArrayList<>(selected.size());
            for (MediaPhotoItem item : selected) {
                paths.add(item.filePath);
            }
            setBusy(true);
            MediaStorageHelper.saveEncryptedImagesToGalleryAsync(this, paths, appName, (saved, failed) -> {
                if (isFinishing() || isDestroyed()) return;
                setBusy(false);
                clearSelection();
            });
        });

        btnGridDeleteSelected.setOnClickListener(v -> {
            if (isBusy) return;
            List<MediaPhotoItem> selected = getSelectedPhotos();
            if (!selected.isEmpty()) {
                confirmDeletePhotos(selected, true);
            }
        });

        btnViewerClose.setOnClickListener(v -> closeViewer());

        btnViewerSave.setOnClickListener(v -> {
            if (isBusy) return;
            MediaPhotoItem current = getCurrentViewerItem();
            if (current == null) return;
            btnViewerSave.setEnabled(false);
            MediaStorageHelper.saveEncryptedImagesToGalleryAsync(
                    this,
                    Collections.singletonList(current.filePath),
                    appName,
                    (saved, failed) -> {
                        if (!isFinishing() && !isDestroyed()) {
                            btnViewerSave.setEnabled(true);
                        }
                    });
        });

        btnViewerDelete.setOnClickListener(v -> {
            if (isBusy) return;
            MediaPhotoItem current = getCurrentViewerItem();
            if (current != null) {
                confirmDeletePhotos(Collections.singletonList(current), true);
            }
        });
    }

    private void handleBackPressed() {
        if (layoutFullscreenViewer.getVisibility() == View.VISIBLE) {
            closeViewer();
        } else if (hasAnySelected()) {
            clearSelection();
        } else {
            finish();
        }
    }

    private void loadAppMedia() {
        final int gen = ++loadGeneration;
        layoutLoading.setVisibility(View.VISIBLE);
        rvGrid.setVisibility(View.GONE);
        layoutEmpty.setVisibility(View.GONE);

        AppExecutor.execute(() -> {
            Context appCtx = getApplicationContext();
            File filesDir = appCtx.getFilesDir();
            AppDatabase db = AppDatabase.getInstance(appCtx);
            NotificationDao dao = db.notificationDao();

            List<MediaPhotoItem> loaded = new ArrayList<>();
            Set<String> seenAbsPaths = new HashSet<>();

            if (isOrphanedGroup) {
                Set<String> referenced = MediaStorageHelper.collectRemainingMediaPaths(dao, filesDir);
                if (filesDir != null && filesDir.exists()) {
                    File[] files = filesDir.listFiles();
                    if (files != null) {
                        for (File f : files) {
                            if (f.isFile() && MediaStorageHelper.isMediaFileName(f.getName())) {
                                String abs = f.getAbsolutePath();
                                if (!referenced.contains(abs) && seenAbsPaths.add(abs)) {
                                    loaded.add(new MediaPhotoItem(abs, f.length(), f.lastModified()));
                                }
                            }
                        }
                    }
                }
                loaded.sort((a, b) -> Long.compare(b.timestamp, a.timestamp));
            } else {
                List<NotificationDao.NotificationMediaRow> rows =
                        dao.getMediaRowsForPackageAndUserSync(packageName, userId);
                if (rows != null) {
                    for (NotificationDao.NotificationMediaRow row : rows) {
                        if (row == null || row.imagePath == null || row.imagePath.trim().isEmpty()) {
                            continue;
                        }
                        String[] tokens = row.imagePath.split("\\|");
                        for (String token : tokens) {
                            if (token == null) continue;
                            String trimmed = token.trim();
                            if (trimmed.isEmpty()) continue;
                            File f = MediaStorageHelper.resolveMediaFile(filesDir, trimmed);
                            String abs = f.getAbsolutePath();
                            if (f.exists() && f.isFile() && seenAbsPaths.add(abs)) {
                                long ts = row.timestamp > 0 ? row.timestamp : f.lastModified();
                                loaded.add(new MediaPhotoItem(abs, f.length(), ts));
                            }
                        }
                    }
                }
            }

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || gen != loadGeneration) return;
                layoutLoading.setVisibility(View.GONE);
                mediaItems.clear();
                mediaItems.addAll(loaded);
                gridAdapter.notifyDataSetChanged();
                pagerAdapter.notifyDataSetChanged();
                updateGalleryStateUi();
            });
        });
    }

    private void updateGalleryStateUi() {
        boolean isEmpty = mediaItems.isEmpty();
        rvGrid.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        layoutEmpty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);

        List<MediaPhotoItem> selected = getSelectedPhotos();
        int selectedCount = selected.size();
        boolean selectionActive = selectedCount > 0;

        long totalBytes = 0L;
        for (MediaPhotoItem item : mediaItems) {
            totalBytes += item.fileSize;
        }
        String formattedTotal = MediaStorageHelper.formatBytes(totalBytes);

        if (selectionActive) {
            long selectedBytes = 0L;
            for (MediaPhotoItem item : selected) {
                selectedBytes += item.fileSize;
            }
            tvSubtitle.setText(getString(R.string.media_cleanup_selected_count, selectedCount)
                    + " • " + MediaStorageHelper.formatBytes(selectedBytes));
        } else {
            String summary = mediaItems.size() == 1
                    ? getString(R.string.media_item_subtitle_single, formattedTotal)
                    : getString(R.string.media_item_subtitle, mediaItems.size(), formattedTotal);
            tvSubtitle.setText(summary);
        }

        btnWipeAll.setVisibility(!selectionActive && !isEmpty ? View.VISIBLE : View.GONE);
        btnWipeAll.setEnabled(!isBusy && !isEmpty);
        layoutSelectionActions.setVisibility(selectionActive ? View.VISIBLE : View.GONE);
        btnSelectAll.setEnabled(!isBusy);
        btnClear.setEnabled(!isBusy);

        layoutSelectionBar.setVisibility(selectionActive && !isBusy ? View.VISIBLE : View.GONE);
        btnGridSaveSelected.setText(getString(R.string.action_save_selected_media, selectedCount));
        btnGridDeleteSelected.setText(getString(R.string.action_wipe_selected_media, selectedCount));
        btnGridSaveSelected.setEnabled(!isBusy);
        btnGridDeleteSelected.setEnabled(!isBusy);
        updateBackCallbackState();
    }

    private void updateBackCallbackState() {
        if (galleryBackPressedCallback != null) {
            galleryBackPressedCallback.setEnabled(isViewerOpen || hasAnySelected());
        }
    }

    private boolean hasAnySelected() {
        for (MediaPhotoItem item : mediaItems) {
            if (item.isSelected) return true;
        }
        return false;
    }

    private List<MediaPhotoItem> getSelectedPhotos() {
        List<MediaPhotoItem> selected = new ArrayList<>();
        for (MediaPhotoItem item : mediaItems) {
            if (item.isSelected) {
                selected.add(item);
            }
        }
        return selected;
    }

    private void togglePhotoSelection(int position) {
        if (position < 0 || position >= mediaItems.size()) return;
        MediaPhotoItem item = mediaItems.get(position);
        item.isSelected = !item.isSelected;
        gridAdapter.notifyItemChanged(position);
        updateGalleryStateUi();
    }

    private void selectAllPhotos() {
        for (MediaPhotoItem item : mediaItems) {
            item.isSelected = true;
        }
        gridAdapter.notifyDataSetChanged();
        updateGalleryStateUi();
    }

    private void clearSelection() {
        for (MediaPhotoItem item : mediaItems) {
            item.isSelected = false;
        }
        gridAdapter.notifyDataSetChanged();
        updateGalleryStateUi();
    }

    private void openViewer(int position) {
        if (position < 0 || position >= mediaItems.size()) return;
        isViewerOpen = true;
        updateBackCallbackState();
        layoutFullscreenViewer.animate().cancel();
        BaseActivity.resetPredictiveBackTransform(layoutFullscreenViewer, false);
        viewerChromeVisible = true;
        layoutViewerTopBar.animate().cancel();
        layoutViewerTopBar.setVisibility(View.VISIBLE);
        layoutViewerTopBar.setAlpha(1f);
        layoutViewerBottomBar.animate().cancel();
        layoutViewerBottomBar.setVisibility(View.VISIBLE);
        layoutViewerBottomBar.setAlpha(1f);

        layoutFullscreenViewer.setAlpha(0f);
        layoutFullscreenViewer.setVisibility(View.VISIBLE);
        vpFullscreen.setCurrentItem(position, false);
        updateViewerHeader(position);
        layoutFullscreenViewer.animate().alpha(1f).setDuration(160).start();
    }

    private void closeViewer() {
        isViewerOpen = false;
        updateBackCallbackState();
        if (layoutFullscreenViewer.getVisibility() != View.VISIBLE) return;
        layoutFullscreenViewer.animate().cancel();
        layoutFullscreenViewer.animate()
                .alpha(0f)
                .setDuration(140)
                .withEndAction(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        layoutFullscreenViewer.setVisibility(View.GONE);
                        BaseActivity.resetPredictiveBackTransform(layoutFullscreenViewer, false);
                    }
                })
                .start();
    }

    private void toggleViewerChrome() {
        viewerChromeVisible = !viewerChromeVisible;
        layoutViewerTopBar.animate().cancel();
        layoutViewerBottomBar.animate().cancel();
        if (viewerChromeVisible) {
            layoutViewerTopBar.setVisibility(View.VISIBLE);
            layoutViewerBottomBar.setVisibility(View.VISIBLE);
            layoutViewerTopBar.animate().alpha(1f).setDuration(150).start();
            layoutViewerBottomBar.animate().alpha(1f).setDuration(150).start();
        } else {
            layoutViewerTopBar.animate().alpha(0f).setDuration(150).withEndAction(() -> {
                if (!viewerChromeVisible && !isFinishing() && !isDestroyed()) {
                    layoutViewerTopBar.setVisibility(View.GONE);
                }
            }).start();
            layoutViewerBottomBar.animate().alpha(0f).setDuration(150).withEndAction(() -> {
                if (!viewerChromeVisible && !isFinishing() && !isDestroyed()) {
                    layoutViewerBottomBar.setVisibility(View.GONE);
                }
            }).start();
        }
    }

    private void updateViewerHeader(int position) {
        if (position < 0 || position >= mediaItems.size()) return;
        MediaPhotoItem item = mediaItems.get(position);
        tvViewerCounter.setText((position + 1) + " / " + mediaItems.size() + " • " + appName);

        String dateStr = DateFormat.getMediumDateFormat(this).format(new Date(item.timestamp))
                + ", " + DateFormat.getTimeFormat(this).format(new Date(item.timestamp));
        tvViewerMeta.setText(dateStr + " • " + MediaStorageHelper.formatBytes(item.fileSize));
    }

    private MediaPhotoItem getCurrentViewerItem() {
        int pos = vpFullscreen.getCurrentItem();
        if (pos >= 0 && pos < mediaItems.size()) {
            return mediaItems.get(pos);
        }
        return null;
    }

    private void setBusy(boolean busy) {
        isBusy = busy;
        progressBusy.setVisibility(busy ? View.VISIBLE : View.GONE);
        updateGalleryStateUi();
    }

    private void confirmDeletePhotos(List<MediaPhotoItem> targets, boolean skipSingleConfirm) {
        if (targets.isEmpty() || isFinishing() || isDestroyed()) return;
        if (skipSingleConfirm && targets.size() == 1) {
            performDeletePhotos(targets);
            return;
        }
        long totalBytes = 0L;
        for (MediaPhotoItem item : targets) {
            totalBytes += item.fileSize;
        }
        BaseActivity.showDialog(this, new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.wipe_photos_confirm_title)
                .setMessage(getString(
                        R.string.wipe_photos_confirm_message,
                        targets.size(),
                        MediaStorageHelper.formatBytes(totalBytes)))
                .setPositiveButton(R.string.action_wipe_media_confirm, (d, w) -> performDeletePhotos(targets))
                .setNegativeButton(R.string.cancel, null));
    }

    private void performDeletePhotos(List<MediaPhotoItem> targets) {
        setBusy(true);
        btnViewerDelete.setEnabled(false);

        final Set<String> targetPaths = new HashSet<>(targets.size());
        for (MediaPhotoItem item : targets) {
            targetPaths.add(item.filePath);
        }

        AppExecutor.execute(() -> {
            long[] result = MediaStorageHelper.deleteSpecificMediaPaths(
                    this, packageName, userId, isOrphanedGroup, targetPaths);
            long deletedCount = result[0];
            long freedBytes = result[1];

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;

                hasDeletedAnything = true;
                setResult(RESULT_OK);

                for (int i = mediaItems.size() - 1; i >= 0; i--) {
                    MediaPhotoItem item = mediaItems.get(i);
                    if (targetPaths.contains(item.filePath)) {
                        thumbCache.remove(item.filePath);
                        viewerCache.remove(item.filePath);
                        mediaItems.remove(i);
                    } else {
                        item.isSelected = false;
                    }
                }

                gridAdapter.notifyDataSetChanged();
                pagerAdapter.notifyDataSetChanged();
                setBusy(false);
                btnViewerDelete.setEnabled(true);

                Toast.makeText(
                        this,
                        getString(R.string.toast_media_wiped, (int) deletedCount, MediaStorageHelper.formatBytes(freedBytes)),
                        Toast.LENGTH_SHORT).show();

                if (layoutFullscreenViewer.getVisibility() == View.VISIBLE) {
                    if (mediaItems.isEmpty()) {
                        closeViewer();
                    } else {
                        int newPos = Math.min(vpFullscreen.getCurrentItem(), mediaItems.size() - 1);
                        vpFullscreen.setCurrentItem(newPos, false);
                        updateViewerHeader(newPos);
                    }
                }
            });
        });
    }

    private static Bitmap decodeSampledEncryptedBitmap(File file, int maxDimPx) {
        byte[] bytes = EncryptionHelper.decryptFile(file);
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        if (opts.outWidth <= 0 || opts.outHeight <= 0) {
            return null;
        }
        int inSampleSize = 1;
        while ((opts.outWidth / inSampleSize) > maxDimPx || (opts.outHeight / inSampleSize) > maxDimPx) {
            inSampleSize *= 2;
        }
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = inSampleSize;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
    }

    @Override
    public void finish() {
        if (hasDeletedAnything) {
            setResult(RESULT_OK);
        }
        super.finish();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND) {
            if (thumbCache != null) thumbCache.evictAll();
            if (viewerCache != null) viewerCache.evictAll();
        } else if (level >= TRIM_MEMORY_UI_HIDDEN) {
            if (viewerCache != null) viewerCache.evictAll();
            if (thumbCache != null) thumbCache.trimToSize(Math.max(1024, thumbCache.maxSize() / 2));
        }
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        if (thumbCache != null) thumbCache.evictAll();
        if (viewerCache != null) viewerCache.evictAll();
    }

    @Override
    protected void onDestroy() {
        cachesDisposed = true;
        super.onDestroy();
        if (decodeExecutor != null) {
            decodeExecutor.shutdownNow();
        }
        if (thumbCache != null) {
            thumbCache.evictAll();
        }
        if (viewerCache != null) {
            viewerCache.evictAll();
        }
    }

    static class MediaPhotoItem {
        final String filePath;
        final long fileSize;
        final long timestamp;
        boolean isSelected = false;

        MediaPhotoItem(String filePath, long fileSize, long timestamp) {
            this.filePath = filePath;
            this.fileSize = fileSize;
            this.timestamp = timestamp;
        }
    }

    class GridMediaAdapter extends RecyclerView.Adapter<GridMediaAdapter.ThumbViewHolder> {

        @NonNull
        @Override
        public ThumbViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_media_grid_thumb, parent, false);
            return new ThumbViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ThumbViewHolder holder, int position) {
            MediaPhotoItem item = mediaItems.get(position);
            holder.tvSize.setText(MediaStorageHelper.formatBytes(item.fileSize));

            int strokeAttr = item.isSelected ? R.attr.glassStrokeTonal : R.attr.glassStroke;
            int strokeColor = MaterialColors.getColor(
                    AppMediaGalleryActivity.this, strokeAttr, Color.GRAY);
            holder.card.setStrokeColor(ColorStateList.valueOf(strokeColor));
            holder.card.setStrokeWidth(item.isSelected
                    ? Math.round(2.5f * getResources().getDisplayMetrics().density)
                    : Math.round(1f * getResources().getDisplayMetrics().density));
            holder.scrim.setVisibility(item.isSelected ? View.VISIBLE : View.GONE);
            holder.badgeSelected.setVisibility(item.isSelected ? View.VISIBLE : View.GONE);

            holder.itemView.setTag(item.filePath);
            Bitmap cached = thumbCache.get(item.filePath);
            if (cached != null && !cached.isRecycled()) {
                holder.ivThumb.setImageBitmap(cached);
            } else {
                holder.ivThumb.setImageDrawable(null);
                decodeExecutor.execute(() -> {
                    if (cachesDisposed || isFinishing() || isDestroyed()) return;
                    Bitmap decoded = decodeSampledEncryptedBitmap(new File(item.filePath), THUMB_TARGET_PX);
                    if (decoded != null && !cachesDisposed && !isFinishing() && !isDestroyed()) {
                        thumbCache.put(item.filePath, decoded);
                    }
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (item.filePath.equals(holder.itemView.getTag())) {
                            if (decoded != null) {
                                holder.ivThumb.setImageBitmap(decoded);
                            } else {
                                holder.ivThumb.setImageResource(R.drawable.ic_apps);
                            }
                        }
                    });
                });
            }

            holder.card.setOnClickListener(v -> {
                if (isBusy) return;
                int pos = holder.getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                if (hasAnySelected()) {
                    togglePhotoSelection(pos);
                } else {
                    openViewer(pos);
                }
            });

            holder.card.setOnLongClickListener(v -> {
                if (isBusy) return false;
                int pos = holder.getBindingAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return false;
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                togglePhotoSelection(pos);
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return mediaItems.size();
        }

        class ThumbViewHolder extends RecyclerView.ViewHolder {
            final MaterialCardView card;
            final ImageView ivThumb;
            final View scrim;
            final TextView tvSize;
            final View badgeSelected;

            ThumbViewHolder(@NonNull View itemView) {
                super(itemView);
                card = itemView.findViewById(R.id.card_media_thumb);
                ivThumb = itemView.findViewById(R.id.iv_media_thumb);
                scrim = itemView.findViewById(R.id.view_thumb_selected_scrim);
                tvSize = itemView.findViewById(R.id.tv_thumb_size);
                badgeSelected = itemView.findViewById(R.id.badge_thumb_selected);
            }
        }
    }

    class FullscreenPagerAdapter extends RecyclerView.Adapter<FullscreenPagerAdapter.PageViewHolder> {

        @NonNull
        @Override
        public PageViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_media_pager_page, parent, false);
            return new PageViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull PageViewHolder holder, int position) {
            MediaPhotoItem item = mediaItems.get(position);
            holder.itemView.setTag(item.filePath);
            holder.tvError.setVisibility(View.GONE);
            holder.ivFullscreen.setOnViewTapListener(AppMediaGalleryActivity.this::toggleViewerChrome);
            holder.ivFullscreen.resetZoom();

            Bitmap cached = viewerCache.get(item.filePath);
            if (cached != null && !cached.isRecycled()) {
                holder.progress.setVisibility(View.GONE);
                holder.ivFullscreen.setImageBitmap(cached);
            } else {
                holder.ivFullscreen.setImageDrawable(null);
                holder.progress.setVisibility(View.VISIBLE);
                decodeExecutor.execute(() -> {
                    if (cachesDisposed || isFinishing() || isDestroyed()) return;
                    Bitmap decoded = decodeSampledEncryptedBitmap(new File(item.filePath), viewerMaxDimPx);
                    if (decoded != null && !cachesDisposed && !isFinishing() && !isDestroyed()) {
                        viewerCache.put(item.filePath, decoded);
                    }
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (item.filePath.equals(holder.itemView.getTag())) {
                            holder.progress.setVisibility(View.GONE);
                            if (decoded != null) {
                                holder.ivFullscreen.setImageBitmap(decoded);
                            } else {
                                holder.tvError.setVisibility(View.VISIBLE);
                            }
                        }
                    });
                });
            }
        }

        @Override
        public void onViewDetachedFromWindow(@NonNull PageViewHolder holder) {
            super.onViewDetachedFromWindow(holder);
            holder.ivFullscreen.resetZoom();
        }

        @Override
        public int getItemCount() {
            return mediaItems.size();
        }

        class PageViewHolder extends RecyclerView.ViewHolder {
            final ZoomableImageView ivFullscreen;
            final CircularProgressIndicator progress;
            final TextView tvError;

            PageViewHolder(@NonNull View itemView) {
                super(itemView);
                ivFullscreen = itemView.findViewById(R.id.iv_fullscreen_media);
                progress = itemView.findViewById(R.id.progress_page_load);
                tvError = itemView.findViewById(R.id.tv_page_error);
            }
        }
    }
}
