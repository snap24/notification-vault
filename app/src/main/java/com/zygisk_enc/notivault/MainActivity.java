package com.zygisk_enc.notivault;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;
import android.view.Menu;
import android.view.MenuItem;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;
import androidx.biometric.BiometricPrompt;
import androidx.biometric.BiometricManager;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import java.util.concurrent.Executor;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.preference.PreferenceManager;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.zygisk_enc.notivault.databinding.ActivityMainBinding;
import com.zygisk_enc.notivault.fragment.AppsFragment;
import com.zygisk_enc.notivault.fragment.HistoryFragment;
import com.zygisk_enc.notivault.fragment.SettingsFragment;
import com.zygisk_enc.notivault.fragment.StatsFragment;
import com.zygisk_enc.notivault.service.NotiVaultService;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.view.FlowingGlassNavBar;

public class MainActivity extends BaseActivity {

    public static final int TAB_HISTORY = 0;
    public static final int TAB_APPS = 1;
    public static final int TAB_STATS = 2;
    public static final int TAB_SETTINGS = 3;

    private static final String PREF_COFFEE_PROMPT_SEEN_VERSION = "coffee_prompt_seen_version";

    private ActivityMainBinding binding;
    private OnBackPressedCallback tabBackPressedCallback;
    private android.content.SharedPreferences.OnSharedPreferenceChangeListener profilePrefListener;
    private android.app.Dialog migrationDialog = null;
    private androidx.appcompat.app.AlertDialog postImportSuccessDialog = null;
    private android.app.Dialog versionCoffeeDialog = null;
    private android.os.CountDownTimer permissionCountdownTimer = null;
    private final android.os.Handler progressHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable showProgressRunnable = null;
    private Runnable hideProgressRunnable = null;
    private android.animation.ValueAnimator coffeeJumpAnimator = null;
    private boolean isLiquidJumpAnimating = false;
    private float currentCoffeePresence = 0f;
    private com.google.android.material.progressindicator.LinearProgressIndicator migrationProgressBar = null;
    private android.widget.TextView migrationProgressText = null;
    private android.app.Dialog ftsMigrationDialog = null;
    private android.widget.TextView ftsMigrationTitle = null;
    private android.widget.TextView ftsMigrationMessage = null;
    private com.google.android.material.progressindicator.LinearProgressIndicator ftsMigrationProgressBar = null;
    private android.widget.TextView ftsMigrationProgressText = null;
    private com.google.android.material.button.MaterialButton ftsMigrationOkButton = null;
    private final com.zygisk_enc.notivault.util.DatabaseCompactionHelper.CompactionListener ftsCompactionListener =
            this::syncFtsMigrationDialogWithState;
    private boolean dockOrbBound = false;

    private static final class MainPagerAdapter extends FragmentStateAdapter {
        MainPagerAdapter(@NonNull FragmentActivity fa) {
            super(fa);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            switch (position) {
                case TAB_APPS:
                    return new AppsFragment();
                case TAB_STATS:
                    return new StatsFragment();
                case TAB_SETTINGS:
                    return new SettingsFragment();
                case TAB_HISTORY:
                default:
                    return new HistoryFragment();
            }
        }

        @Override
        public int getItemCount() {
            return 4;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        setSupportActionBar(binding.toolbar);

        binding.viewPager.setAdapter(new MainPagerAdapter(this));
        binding.viewPager.setOffscreenPageLimit(3);

        binding.dockFrostedBackdrop.setBlurSource(binding.mainBackdropSource);
        binding.orbFrostedBackdrop.setBlurSource(binding.mainBackdropSource);

        tabBackPressedCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackProgressed(@NonNull androidx.activity.BackEventCompat backEvent) {
                if (binding != null) {
                    BaseActivity.applyPredictiveBackTransform(binding.viewPager, backEvent, 0.06f, 22f, 0.16f);
                }
            }

            @Override
            public void handleOnBackCancelled() {
                if (binding != null) {
                    BaseActivity.resetPredictiveBackTransform(binding.viewPager, true);
                }
            }

            @Override
            public void handleOnBackPressed() {
                if (binding == null) return;
                BaseActivity.resetPredictiveBackTransform(binding.viewPager, false);
                if (binding.viewPager.getCurrentItem() != TAB_HISTORY) {
                    navigateToTab(TAB_HISTORY, true);
                } else {
                    com.zygisk_enc.notivault.viewmodel.NotificationViewModel vm = getNotifViewModel();
                    if (vm.hasActiveFeedFilters()) {
                        vm.resetAllFilters();
                        vm.requestScrollToTop();
                    } else {
                        setEnabled(false);
                    }
                }
            }
        };
        getOnBackPressedDispatcher().addCallback(this, tabBackPressedCallback);

        binding.flowingNavBar.setOnTabInteractionListener(new FlowingGlassNavBar.OnTabInteractionListener() {
            @Override
            public void onTabSelected(int index, boolean reselected) {
                if (binding == null) return;
                if (index == TAB_HISTORY) {
                    com.zygisk_enc.notivault.viewmodel.NotificationViewModel vm =
                            new androidx.lifecycle.ViewModelProvider(MainActivity.this)
                            .get(com.zygisk_enc.notivault.viewmodel.NotificationViewModel.class);
                    vm.resetAllFilters();
                    vm.requestScrollToTop();
                }
                switchPagerToTab(index, true);
            }

            @Override
            public void onTabScrubbed(int index) {
                if (binding == null) return;
                switchPagerToTab(index, true);
            }
        });

        binding.viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageScrolled(int position, float positionOffset, int positionOffsetPixels) {
                if (binding == null) return;
                binding.flowingNavBar.setPageScrollOffset(position, positionOffset);
                if (!isLiquidJumpAnimating) {
                    float pagePos = position + positionOffset;
                    setCoffeeLiquidPresence(Math.max(0f, Math.min(1f, pagePos - (TAB_SETTINGS - 1))));
                }
                binding.dockFrostedBackdrop.refreshBlurImmediate();
                if (binding.btnProfileSwitchOrb.getVisibility() == View.VISIBLE) {
                    binding.orbFrostedBackdrop.refreshBlurImmediate();
                }
            }

            @Override
            public void onPageSelected(int position) {
                if (binding == null) return;
                binding.flowingNavBar.onPageSelectedFromPager(position);
                updateToolbarForTab(position);
                updateTabBackPressedState();
                hideKeyboardIfOpen();
                binding.dockFrostedBackdrop.requestBlurRefresh();
            }

            @Override
            public void onPageScrollStateChanged(int state) {
                if (binding == null) return;
                binding.flowingNavBar.onPageScrollStateChanged(state);
                if (state == ViewPager2.SCROLL_STATE_DRAGGING) {
                    if (coffeeJumpAnimator != null) {
                        coffeeJumpAnimator.cancel();
                    }
                    isLiquidJumpAnimating = false;
                } else if (state == ViewPager2.SCROLL_STATE_IDLE) {
                    if (!isLiquidJumpAnimating) {
                        setCoffeeLiquidPresence(binding.viewPager.getCurrentItem() == TAB_SETTINGS ? 1f : 0f);
                    }
                    binding.dockFrostedBackdrop.requestBlurRefresh();
                }
            }
        });

        updateToolbarForTab(TAB_HISTORY);
        setCoffeeLiquidPresence(0f);
        binding.btnToolbarWidgets.setOnClickListener(v -> showWidgetsGuideDialog());

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        }

        initAppServicesAndViewModel();

        // Hide bottom navigation card when keyboard is open to prevent UI layout constraints overlapping search
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            boolean keyboardVisible = insets.isVisible(WindowInsetsCompat.Type.ime());
            binding.bottomNavigationCard.setVisibility(keyboardVisible ? android.view.View.GONE : android.view.View.VISIBLE);
            
            // Adjust bottom margin dynamically to account for system navigation bar gesture line / curved screen vertices
            int bottomInset = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
            androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams lp = 
                    (androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) binding.bottomNavigationCard.getLayoutParams();
            lp.bottomMargin = Math.max(bottomInset, (int)(12 * getResources().getDisplayMetrics().density));
            binding.bottomNavigationCard.setLayoutParams(lp);
            
            return insets;
        });

        // Bind Toolbar Source & Buy Me a Coffee Buttons
        binding.btnViewSource.setOnClickListener(v ->
                BaseActivity.openExternalUrl(this, BaseActivity.SOURCE_REPO_URL));
        binding.btnBuyMeCoffee.setOnClickListener(v ->
                BaseActivity.openBuyMeACoffee(this));

        // Check permissions in sequence
        checkPermissionsSequence();

        // Request post notification permission for Android 13+ (API 33+)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) 
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                androidx.core.app.ActivityCompat.requestPermissions(this, 
                        new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 101);
            }
        }

        // Launcher shortcuts rebuild four adaptive icon bitmaps; keep that off the main thread
        // so it does not compete with the first frame. Labels refresh on every activity launch.
        com.zygisk_enc.notivault.util.AppExecutor.execute(
                () -> com.zygisk_enc.notivault.util.ShortcutHelper.updateDynamicShortcuts(getApplicationContext()));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShortcutIntent(intent);
        checkPendingPostImportVerification();
    }

    private void handleShortcutIntent(Intent intent) {
        if (intent == null) return;

        // Check if intent came from tapping a widget feed notification item
        String pkgName = intent.getStringExtra("package_name");
        if (pkgName != null && !pkgName.trim().isEmpty()) {
            navigateToTab(TAB_HISTORY, false);
            com.zygisk_enc.notivault.viewmodel.NotificationViewModel vm =
                    new androidx.lifecycle.ViewModelProvider(this)
                    .get(com.zygisk_enc.notivault.viewmodel.NotificationViewModel.class);
            vm.setFilterFavorites(false);
            vm.setDateFilter(null, null);
            vm.setFilterPackage(pkgName.trim());
            vm.requestScrollToTop();
            intent.removeExtra("package_name");
            intent.removeExtra("notification_id");
            return;
        }

        String action = intent.getStringExtra("shortcut_action");
        if (action == null) return;

        if ("open_favorites".equals(action)) {
            navigateToTab(TAB_HISTORY, false);
            com.zygisk_enc.notivault.viewmodel.NotificationViewModel vm =
                    new androidx.lifecycle.ViewModelProvider(this)
                    .get(com.zygisk_enc.notivault.viewmodel.NotificationViewModel.class);
            vm.setFilterPackage(null);
            vm.setFilterFavorites(true);
            vm.setDateFilter(null, null);
            vm.requestScrollToTop();
        } else if ("open_search".equals(action)) {
            navigateToTab(TAB_HISTORY, false);
            com.zygisk_enc.notivault.viewmodel.NotificationViewModel vm =
                    new androidx.lifecycle.ViewModelProvider(this)
                    .get(com.zygisk_enc.notivault.viewmodel.NotificationViewModel.class);
            vm.requestOpenSearch();
        } else if ("toggle_capture".equals(action)) {
            Intent authIntent = new Intent(this, com.zygisk_enc.notivault.util.AuthActionActivity.class);
            authIntent.putExtra(com.zygisk_enc.notivault.util.AuthActionActivity.EXTRA_ACTION,
                    com.zygisk_enc.notivault.util.AuthActionActivity.ACTION_TOGGLE_CAPTURE);
            startActivity(authIntent);
        }
    }

    private void updateSearchCountPill(String query, java.util.List<?> list) {
        boolean shouldShow = query != null && !query.trim().isEmpty();
        int newVisibility = shouldShow ? android.view.View.VISIBLE : android.view.View.GONE;
        if (binding.cardToolbarSearchCount.getVisibility() != newVisibility) {
            androidx.transition.TransitionManager.beginDelayedTransition(binding.layoutToolbarPills, new androidx.transition.ChangeBounds().setDuration(200));
            binding.cardToolbarSearchCount.setVisibility(newVisibility);
        }
        if (shouldShow) {
            int count = list != null ? list.size() : 0;
            binding.tvToolbarSearchCount.setText(getString(R.string.search_found_count, count));
        }
    }

    private void runAutoDeleteCleanup() {
        int days = PreferenceUtil.getAutoDeleteDays(this);
        if (days > 0) {
            long cutoff = System.currentTimeMillis() - (days * 24L * 60L * 60L * 1000L);
            String mode = PreferenceUtil.getAutoDeleteMode(this);
            com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
                AppDatabase db = AppDatabase.getInstance(MainActivity.this);
                if ("per_app".equals(mode)) {
                    java.util.Set<String> pkgs = PreferenceUtil.getAutoDeletePackages(MainActivity.this);
                    if (pkgs != null && !pkgs.isEmpty()) {
                        java.util.List<String> pkgList = new java.util.ArrayList<>(pkgs);
                        java.util.List<String> imagePaths = db.notificationDao().getOldImagePathsForPackages(cutoff, pkgList);
                        if (imagePaths != null) {
                            for (String p : imagePaths) deleteEncryptedImage(p);
                        }
                        db.notificationDao().deleteOlderThanForPackages(cutoff, pkgList);
                    }
                } else {
                    java.util.List<String> imagePaths = db.notificationDao().getOldImagePaths(cutoff);
                    if (imagePaths != null) {
                        for (String p : imagePaths) deleteEncryptedImage(p);
                    }
                    db.notificationDao().deleteOlderThan(cutoff);
                }
            });
        }
    }

    private void deleteEncryptedImage(String imagePath) {
        if (imagePath != null && !imagePath.isEmpty()) {
            String[] paths = imagePath.split("\\|");
            for (String p : paths) {
                if (p != null && !p.trim().isEmpty()) {
                    try {
                        java.io.File f = new java.io.File(p.trim());
                        if (f.exists()) f.delete();
                    } catch (Exception ignored) {}
                }
            }
        }
    }

    private void updateToolbarForTab(int position) {
        if (getSupportActionBar() != null) {
            int[] titles = new int[]{
                    R.string.nav_history,
                    R.string.nav_apps,
                    R.string.nav_stats,
                    R.string.nav_settings
            };
            if (position >= 0 && position < titles.length) {
                getSupportActionBar().setTitle(titles[position]);
            }
            if (position != TAB_HISTORY) {
                getSupportActionBar().setSubtitle(null);
            } else {
                com.zygisk_enc.notivault.viewmodel.NotificationViewModel vm =
                        new androidx.lifecycle.ViewModelProvider(this)
                        .get(com.zygisk_enc.notivault.viewmodel.NotificationViewModel.class);
                Boolean favs = vm.getFilterFavorites().getValue();
                getSupportActionBar().setSubtitle(Boolean.TRUE.equals(favs)
                        ? getString(R.string.pref_favorites_title)
                        : null);
            }
        }
        binding.btnToolbarWidgets.setVisibility(position == TAB_SETTINGS ? View.VISIBLE : View.GONE);
        if (position != TAB_HISTORY) {
            setToolbarScrollDate(null, false);
        }
    }

    private void hideKeyboardIfOpen() {
        View focus = getCurrentFocus();
        if (focus != null) {
            focus.clearFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            }
        }
    }

    public void navigateToTab(int tabIndex, boolean smoothScroll) {
        if (binding == null) return;
        int clamped = Math.max(TAB_HISTORY, Math.min(TAB_SETTINGS, tabIndex));
        int current = binding.viewPager.getCurrentItem();
        if (current == clamped) {
            binding.flowingNavBar.setSelectedTab(clamped, false);
            return;
        }
        binding.flowingNavBar.setSelectedTab(clamped, true);
        switchPagerToTab(clamped, smoothScroll);
    }

    private void switchPagerToTab(int targetIndex, boolean smoothIfAdjacent) {
        if (binding == null) return;
        int current = binding.viewPager.getCurrentItem();
        if (current == targetIndex) return;
        boolean usePagerScroll = smoothIfAdjacent && Math.abs(targetIndex - current) == 1;
        if (!usePagerScroll && (current == TAB_SETTINGS || targetIndex == TAB_SETTINGS)) {
            animateCoffeeLiquidTo(targetIndex == TAB_SETTINGS ? 1f : 0f);
        } else if (!usePagerScroll) {
            setCoffeeLiquidPresence(0f);
        }
        binding.viewPager.setCurrentItem(targetIndex, usePagerScroll);
    }

    private void setCoffeeLiquidPresence(float presence) {
        currentCoffeePresence = Math.max(0f, Math.min(1f, presence));
        if (binding != null && binding.btnBuyMeCoffee != null) {
            binding.btnBuyMeCoffee.setLiquidPresence(currentCoffeePresence);
        }
    }

    private void animateCoffeeLiquidTo(float targetPresence) {
        if (coffeeJumpAnimator != null) {
            coffeeJumpAnimator.cancel();
            coffeeJumpAnimator = null;
        }
        float clampedTarget = Math.max(0f, Math.min(1f, targetPresence));
        if (Math.abs(currentCoffeePresence - clampedTarget) < 0.005f) {
            isLiquidJumpAnimating = false;
            setCoffeeLiquidPresence(clampedTarget);
            return;
        }

        isLiquidJumpAnimating = true;
        coffeeJumpAnimator = android.animation.ValueAnimator.ofFloat(currentCoffeePresence, clampedTarget);
        coffeeJumpAnimator.setDuration(420L);
        coffeeJumpAnimator.setInterpolator(new androidx.interpolator.view.animation.FastOutSlowInInterpolator());
        coffeeJumpAnimator.addUpdateListener(anim -> {
            setCoffeeLiquidPresence((float) anim.getAnimatedValue());
        });
        coffeeJumpAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                isLiquidJumpAnimating = false;
                if (binding != null) {
                    setCoffeeLiquidPresence(binding.viewPager.getCurrentItem() == TAB_SETTINGS ? 1f : 0f);
                }
            }

            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                isLiquidJumpAnimating = false;
            }
        });
        coffeeJumpAnimator.start();
    }

    private int getEffectiveDockOrbFace(boolean hasWorkProfile, boolean showRedactOrb) {
        if (hasWorkProfile && showRedactOrb) {
            return PreferenceUtil.getDockOrbActiveFace(this);
        }
        if (showRedactOrb) {
            return PreferenceUtil.DOCK_ORB_FACE_REDACTION;
        }
        return PreferenceUtil.DOCK_ORB_FACE_PROFILE;
    }

    private void applyOrbAccentVisual(
            android.widget.ImageView iconView,
            com.zygisk_enc.notivault.view.FrostedGlassBackdropView backdropView,
            boolean active) {
        if (!active) {
            int inactiveTint = MaterialColors.getColor(this,
                    com.google.android.material.R.attr.colorOnSurfaceVariant, android.graphics.Color.GRAY);
            iconView.setColorFilter(inactiveTint);
            backdropView.setAccentOverlayColor(android.graphics.Color.TRANSPARENT);
        } else {
            int primary = MaterialColors.getColor(this,
                    com.google.android.material.R.attr.colorPrimary, android.graphics.Color.BLUE);
            int tonal = MaterialColors.getColor(this, R.attr.glassSurfaceTonal, primary);
            iconView.setColorFilter(primary);
            backdropView.setAccentOverlayColor(ColorUtils.setAlphaComponent(tonal, 110));
        }
    }

    private void animateOrbTap(View orb) {
        orb.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
        orb.animate().cancel();
        orb.animate().scaleX(0.90f).scaleY(0.90f).setDuration(90L).withEndAction(() ->
                orb.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
        ).start();
    }

    private void flipDockOrbFace(com.zygisk_enc.notivault.viewmodel.NotificationViewModel vm, float dx, float dy) {
        if (binding == null) return;
        boolean hasWorkProfile = com.zygisk_enc.notivault.util.ProfileUtil.hasWorkProfile(this);
        boolean showRedactOrb = PreferenceUtil.isShowRedactDockButtonEnabled(this);
        if (!hasWorkProfile || !showRedactOrb) return;

        int nextFace = PreferenceUtil.getDockOrbActiveFace(this) == PreferenceUtil.DOCK_ORB_FACE_PROFILE
                ? PreferenceUtil.DOCK_ORB_FACE_REDACTION
                : PreferenceUtil.DOCK_ORB_FACE_PROFILE;
        PreferenceUtil.setDockOrbActiveFace(this, nextFace);
        binding.btnProfileSwitchOrb.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);

        boolean horizontal = Math.abs(dx) >= Math.abs(dy);
        float shiftOut = (horizontal ? Math.signum(dx) : Math.signum(dy)) * 14f * getResources().getDisplayMetrics().density;
        if (shiftOut == 0f) {
            shiftOut = 14f * getResources().getDisplayMetrics().density;
        }
        final float enterFrom = -shiftOut;

        binding.ivProfileSwitchOrb.animate().cancel();
        binding.btnProfileSwitchOrb.animate().cancel();
        binding.btnProfileSwitchOrb.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80L).withEndAction(() -> {
            if (binding != null) {
                binding.btnProfileSwitchOrb.animate().scaleX(1f).scaleY(1f).setDuration(130L).start();
            }
        }).start();

        android.view.ViewPropertyAnimator outAnim = binding.ivProfileSwitchOrb.animate()
                .alpha(0f)
                .scaleX(0.75f)
                .scaleY(0.75f)
                .setDuration(85L);
        if (horizontal) {
            outAnim.translationX(shiftOut).translationY(0f);
        } else {
            outAnim.translationY(shiftOut).translationX(0f);
        }
        outAnim.withEndAction(() -> {
            if (isFinishing() || isDestroyed() || binding == null) return;
            updateSingleDockOrbVisual(vm);
            binding.ivProfileSwitchOrb.setAlpha(0f);
            binding.ivProfileSwitchOrb.setScaleX(0.75f);
            binding.ivProfileSwitchOrb.setScaleY(0.75f);
            if (horizontal) {
                binding.ivProfileSwitchOrb.setTranslationX(enterFrom);
                binding.ivProfileSwitchOrb.setTranslationY(0f);
            } else {
                binding.ivProfileSwitchOrb.setTranslationY(enterFrom);
                binding.ivProfileSwitchOrb.setTranslationX(0f);
            }
            binding.ivProfileSwitchOrb.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationX(0f)
                    .translationY(0f)
                    .setDuration(135L)
                    .start();
        }).start();
    }

    private void updateSingleDockOrbVisual(com.zygisk_enc.notivault.viewmodel.NotificationViewModel vm) {
        if (binding == null) return;
        boolean hasWorkProfile = com.zygisk_enc.notivault.util.ProfileUtil.hasWorkProfile(this);
        boolean showRedactOrb = PreferenceUtil.isShowRedactDockButtonEnabled(this);
        boolean bothEnabled = hasWorkProfile && showRedactOrb;
        int face = getEffectiveDockOrbFace(hasWorkProfile, showRedactOrb);

        // Toolbar Work tag always reflects active profile when Work Profile is available
        Integer modeObj = vm != null ? vm.getProfileMode().getValue() : 0;
        int currentProfileMode = modeObj != null ? modeObj : 0;
        if (hasWorkProfile && currentProfileMode != 0) {
            binding.cardToolbarWorkTag.setVisibility(View.VISIBLE);
            if (binding.tvToolbarProfileTag != null) {
                binding.tvToolbarProfileTag.setText(
                        com.zygisk_enc.notivault.util.ProfileUtil.getProfileModeCompactTag(this, currentProfileMode));
            }
            if (binding.ivToolbarProfileIcon != null) {
                binding.ivToolbarProfileIcon.setImageResource(
                        currentProfileMode == com.zygisk_enc.notivault.util.ProfileUtil.MODE_ALL
                                ? R.drawable.ic_profile_switch
                                : R.drawable.ic_work_bag);
            }
        } else {
            binding.cardToolbarWorkTag.setVisibility(View.GONE);
        }

        if (face == PreferenceUtil.DOCK_ORB_FACE_REDACTION) {
            boolean redacted = PreferenceUtil.isContentRedactionEnabled(this);
            binding.ivProfileSwitchOrb.setImageResource(
                    redacted ? R.drawable.ic_visibility_off : R.drawable.ic_visibility);
            applyOrbAccentVisual(binding.ivProfileSwitchOrb, binding.orbFrostedBackdrop, redacted);
            String desc = getString(R.string.desc_toggle_redaction);
            binding.btnProfileSwitchOrb.setContentDescription(desc);
            binding.btnProfileSwitchOrb.setTooltipText(desc);
        } else {
            binding.ivProfileSwitchOrb.setImageResource(R.drawable.ic_profile_switch);
            applyOrbAccentVisual(binding.ivProfileSwitchOrb, binding.orbFrostedBackdrop, currentProfileMode != 0);
            String desc = getString(R.string.nav_switch);
            binding.btnProfileSwitchOrb.setContentDescription(desc);
            binding.btnProfileSwitchOrb.setTooltipText(desc);
        }

        if (bothEnabled) {
            binding.layoutOrbDots.setVisibility(View.VISIBLE);
            int activeDot = MaterialColors.getColor(this,
                    com.google.android.material.R.attr.colorPrimary, android.graphics.Color.BLUE);
            int inactiveDot = MaterialColors.getColor(this,
                    com.google.android.material.R.attr.colorOnSurfaceVariant, android.graphics.Color.GRAY);
            boolean profileActive = (face == PreferenceUtil.DOCK_ORB_FACE_PROFILE);
            binding.dotOrbProfile.setColorFilter(profileActive ? activeDot : inactiveDot);
            binding.dotOrbProfile.setAlpha(profileActive ? 1f : 0.35f);
            binding.dotOrbRedact.setColorFilter(!profileActive ? activeDot : inactiveDot);
            binding.dotOrbRedact.setAlpha(!profileActive ? 1f : 0.35f);
        } else {
            binding.layoutOrbDots.setVisibility(View.GONE);
        }
    }

    private void setupProfileSwitcher(com.zygisk_enc.notivault.viewmodel.NotificationViewModel vm) {
        if (binding == null) return;
        boolean hasWorkProfile = com.zygisk_enc.notivault.util.ProfileUtil.hasWorkProfile(this);
        boolean showRedactOrb = PreferenceUtil.isShowRedactDockButtonEnabled(this);
        boolean orbVisible = hasWorkProfile || showRedactOrb;

        // Keep exact original bottom nav bar widths (222dp with orb, 236dp without)
        android.view.ViewGroup.LayoutParams pillLp = binding.pillNavContainer.getLayoutParams();
        pillLp.width = Math.round((orbVisible ? 222f : 236f) * getResources().getDisplayMetrics().density);
        binding.pillNavContainer.setLayoutParams(pillLp);

        binding.btnProfileSwitchOrb.setVisibility(orbVisible ? View.VISIBLE : View.GONE);
        if (orbVisible && !dockOrbBound) {
            dockOrbBound = true;
            binding.btnProfileSwitchOrb.setOnClickListener(v -> {
                boolean workAvail = com.zygisk_enc.notivault.util.ProfileUtil.hasWorkProfile(this);
                boolean redactAvail = PreferenceUtil.isShowRedactDockButtonEnabled(this);
                int face = getEffectiveDockOrbFace(workAvail, redactAvail);
                if (face == PreferenceUtil.DOCK_ORB_FACE_REDACTION) {
                    boolean next = !PreferenceUtil.isContentRedactionEnabled(this);
                    PreferenceUtil.setContentRedactionEnabled(this, next);
                    updateSingleDockOrbVisual(vm);
                    com.zygisk_enc.notivault.widget.NotificationFeedService.invalidateWidgetDecryptedCaches();
                    com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(this);
                    animateOrbTap(v);
                    Toast.makeText(this,
                            next ? R.string.toast_redaction_enabled : R.string.toast_redaction_disabled,
                            Toast.LENGTH_SHORT).show();
                } else {
                    java.util.List<Integer> enabledModes =
                            com.zygisk_enc.notivault.util.PreferenceUtil.getEnabledProfileSwitchModes(this);
                    if (enabledModes.size() <= 1) {
                        com.zygisk_enc.notivault.util.ProfileSwitcherDialogHelper.show(this, vm);
                        return;
                    }
                    vm.toggleProfileMode();
                    animateOrbTap(v);
                }
            });
            binding.btnProfileSwitchOrb.setOnLongClickListener(v -> {
                boolean workAvail = com.zygisk_enc.notivault.util.ProfileUtil.hasWorkProfile(this);
                boolean redactAvail = PreferenceUtil.isShowRedactDockButtonEnabled(this);
                int face = getEffectiveDockOrbFace(workAvail, redactAvail);
                if (face == PreferenceUtil.DOCK_ORB_FACE_PROFILE && workAvail) {
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    com.zygisk_enc.notivault.util.ProfileSwitcherDialogHelper.show(this, vm);
                    return true;
                }
                return false;
            });

            attachDockOrbTouchListener(binding.btnProfileSwitchOrb, vm);

            binding.cardToolbarWorkTag.setOnClickListener(v ->
                    com.zygisk_enc.notivault.util.ProfileSwitcherDialogHelper.show(this, vm));

            vm.getProfileMode().observe(this, mode -> {
                if (binding == null) return;
                updateSingleDockOrbVisual(vm);
            });
        }
        if (!hasWorkProfile) {
            binding.cardToolbarWorkTag.setVisibility(View.GONE);
            Integer currentMode = vm.getProfileMode().getValue();
            if (currentMode != null && currentMode != 0) {
                vm.setProfileMode(0);
            }
        }
        updateSingleDockOrbVisual(vm);
        binding.dockFrostedBackdrop.requestBlurRefresh();
        binding.orbFrostedBackdrop.requestBlurRefresh();
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void attachDockOrbTouchListener(
            View orb,
            com.zygisk_enc.notivault.viewmodel.NotificationViewModel vm) {
        final float swipeThresholdPx = Math.max(
                android.view.ViewConfiguration.get(this).getScaledTouchSlop(),
                Math.round(14f * getResources().getDisplayMetrics().density));
        final long longPressTimeoutMs = android.view.ViewConfiguration.getLongPressTimeout();
        orb.setOnTouchListener(new View.OnTouchListener() {
            float downX = 0f;
            float downY = 0f;
            boolean didSwipe = false;
            boolean didLongPress = false;
            final Runnable longPressTask = () -> {
                if (isFinishing() || isDestroyed() || binding == null) return;
                if (!didSwipe && orb.isPressed()) {
                    didLongPress = orb.performLongClick();
                    if (didLongPress) {
                        orb.setPressed(false);
                    }
                }
            };

            @Override
            public boolean onTouch(View v, android.view.MotionEvent event) {
                boolean canFlip = com.zygisk_enc.notivault.util.ProfileUtil.hasWorkProfile(MainActivity.this)
                        && PreferenceUtil.isShowRedactDockButtonEnabled(MainActivity.this);
                switch (event.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        didSwipe = false;
                        didLongPress = false;
                        v.setPressed(true);
                        v.removeCallbacks(longPressTask);
                        v.postDelayed(longPressTask, longPressTimeoutMs);
                        if (canFlip && v.getParent() != null) {
                            v.getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE:
                        if (!didSwipe && !didLongPress && canFlip) {
                            float dx = event.getRawX() - downX;
                            float dy = event.getRawY() - downY;
                            if (Math.hypot(dx, dy) >= swipeThresholdPx) {
                                didSwipe = true;
                                v.removeCallbacks(longPressTask);
                                v.setPressed(false);
                                flipDockOrbFace(vm, dx, dy);
                            }
                        }
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                        v.removeCallbacks(longPressTask);
                        boolean wasPressed = v.isPressed();
                        v.setPressed(false);
                        if (!didSwipe && !didLongPress && wasPressed) {
                            v.performClick();
                        }
                        return true;
                    case android.view.MotionEvent.ACTION_CANCEL:
                        v.removeCallbacks(longPressTask);
                        v.setPressed(false);
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (binding != null) {
            binding.dockFrostedBackdrop.requestBlurRefresh();
            binding.orbFrostedBackdrop.requestBlurRefresh();
            if (!isLiquidJumpAnimating) {
                setCoffeeLiquidPresence(binding.viewPager.getCurrentItem() == TAB_SETTINGS ? 1f : 0f);
            }
        }
        com.zygisk_enc.notivault.viewmodel.NotificationViewModel notifViewModel = getNotifViewModel();
        setupProfileSwitcher(notifViewModel);
        updateTabBackPressedState();
        if (!isAppLocked()) {
            checkPermissionsSequence();
            checkPendingPostImportVerification();
            checkAndPerformLegacyMigration();
            syncFtsMigrationDialogWithState();
        }
    }

    @Override
    protected void onAuthenticated() {
        super.onAuthenticated();
        updateTabBackPressedState();
        checkPermissionsSequence();
        checkPendingPostImportVerification();
        checkAndPerformLegacyMigration();
        syncFtsMigrationDialogWithState();
        maybeShowVersionCoffeeDialog();
    }

    private void checkPendingPostImportVerification() {
        boolean pending = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean("pending_post_import_verify", false);
        boolean fromIntent = getIntent() != null && getIntent().getBooleanExtra("trigger_verify_integrity", false);
        if (pending || fromIntent) {
            handlePostImportCompletion();
        }
    }

    private void handlePostImportCompletion() {
        if (isFinishing() || isDestroyed()) return;

        android.content.SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        int importedNotifs = prefs.getInt("last_import_notif_count", 0);
        int importedToasts = prefs.getInt("last_import_toast_count", 0);
        prefs.edit()
                .remove("pending_post_import_verify")
                .remove("last_import_notif_count")
                .remove("last_import_toast_count")
                .apply();
        if (getIntent() != null) {
            getIntent().removeExtra("trigger_verify_integrity");
        }

        com.zygisk_enc.notivault.viewmodel.NotificationViewModel vm = getNotifViewModel();
        vm.clearPostImportVerificationTrigger();
        vm.forceRefreshAfterImport();
        try {
            com.zygisk_enc.notivault.widget.WidgetHelper.updateAllWidgets(this);
        } catch (Exception ignored) {}

        if (postImportSuccessDialog != null && postImportSuccessDialog.isShowing()) {
            return;
        }

        String message = (importedNotifs > 0 || importedToasts > 0)
                ? getString(R.string.import_success_message_counts, importedNotifs, importedToasts)
                : getString(R.string.import_success_message_generic);

        postImportSuccessDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.import_success_title)
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    postImportSuccessDialog = null;
                    navigateToTab(TAB_HISTORY, true);
                    getNotifViewModel().requestScrollToTop();
                })
                .create();
        postImportSuccessDialog.setCanceledOnTouchOutside(false);
        markDialogNonCancelable(postImportSuccessDialog);
        showDialog(this, postImportSuccessDialog);
    }

    private boolean isNotificationServiceEnabled() {
        String pkgName = getPackageName();
        final String flat = Settings.Secure.getString(
                getContentResolver(), "enabled_notification_listeners");
        if (!TextUtils.isEmpty(flat)) {
            final String[] names = flat.split(":");
            for (String name : names) {
                final ComponentName cn = ComponentName.unflattenFromString(name);
                if (cn != null) {
                    if (TextUtils.equals(pkgName, cn.getPackageName())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private androidx.appcompat.app.AlertDialog activePermissionDialog = null;

    private boolean isAccessibilityServiceEnabled() {
        String expectedPackage = getPackageName();
        String expectedClass = com.zygisk_enc.notivault.service.ToastRecorderService.class.getName();
        String enabledServices = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabledServices == null) return false;

        TextUtils.SimpleStringSplitter colonSplitter = new TextUtils.SimpleStringSplitter(':');
        colonSplitter.setString(enabledServices);
        while (colonSplitter.hasNext()) {
            String componentName = colonSplitter.next();
            ComponentName cn = ComponentName.unflattenFromString(componentName);
            if (cn != null && cn.getPackageName().equals(expectedPackage)
                    && cn.getClassName().equals(expectedClass)) {
                return true;
            }
        }
        return false;
    }

    private void checkPermissionsSequence() {
        if (!isNotificationServiceEnabled()) {
            showNotificationPermissionDialog();
        } else if (!isAccessibilityServiceEnabled()) {
            boolean prompted = PreferenceManager.getDefaultSharedPreferences(this)
                    .getBoolean("accessibility_prompted", false);
            if (!prompted) {
                showAccessibilityPermissionDialog();
            } else if (binding != null) {
                binding.getRoot().post(this::maybeShowVersionCoffeeDialog);
            }
        } else if (binding != null) {
            binding.getRoot().post(this::maybeShowVersionCoffeeDialog);
        }
    }

    private void showNotificationPermissionDialog() {
        if (activePermissionDialog != null && activePermissionDialog.isShowing()) {
            return;
        }

        android.view.View dialogView = getLayoutInflater().inflate(R.layout.dialog_permission_instruction, null);
        activePermissionDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.permission_required_title)
                .setView(dialogView)
                .setCancelable(false)
                .setPositiveButton(R.string.grant_access, (d, which) -> {
                    activePermissionDialog = null;
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                })
                .setNegativeButton(R.string.not_now, (d, which) -> {
                    activePermissionDialog = null;
                    if (!isAccessibilityServiceEnabled()
                            && !PreferenceManager.getDefaultSharedPreferences(this).getBoolean("accessibility_prompted", false)) {
                        showAccessibilityPermissionDialog();
                    } else {
                        maybeShowVersionCoffeeDialog();
                    }
                })
                .create();

        final androidx.appcompat.app.AlertDialog permDialog = activePermissionDialog;
        permDialog.setOnDismissListener(d -> {
            if (permissionCountdownTimer != null) {
                permissionCountdownTimer.cancel();
                permissionCountdownTimer = null;
            }
            if (activePermissionDialog == permDialog) {
                activePermissionDialog = null;
            }
        });

        permDialog.setOnShowListener(d -> {
            android.widget.Button positiveButton = permDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE);
            if (positiveButton == null) return;
            positiveButton.setEnabled(false);
            if (permissionCountdownTimer != null) {
                permissionCountdownTimer.cancel();
            }
            permissionCountdownTimer = new android.os.CountDownTimer(3000, 1000) {
                @Override
                public void onTick(long millisUntilFinished) {
                    if (isFinishing() || isDestroyed() || !permDialog.isShowing()) {
                        cancel();
                        return;
                    }
                    positiveButton.setText(getString(R.string.grant_access_countdown, ((millisUntilFinished / 1000) + 1)));
                }

                @Override
                public void onFinish() {
                    permissionCountdownTimer = null;
                    if (isFinishing() || isDestroyed() || !permDialog.isShowing()) {
                        return;
                    }
                    positiveButton.setEnabled(true);
                    positiveButton.setText(R.string.grant_access);
                }
            }.start();
        });
        
        markDialogNonCancelable(permDialog);
        showDialog(this, permDialog);
    }

    private void showAccessibilityPermissionDialog() {
        PreferenceManager.getDefaultSharedPreferences(this).edit()
                .putBoolean("accessibility_prompted", true).apply();

        android.view.View dialogView = getLayoutInflater().inflate(R.layout.dialog_accessibility_permission_instruction, null);
        activePermissionDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.accessibility_permission_required_title)
                .setView(dialogView)
                .setCancelable(false)
                .setPositiveButton(R.string.grant_access, (d, which) -> {
                    activePermissionDialog = null;
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                })
                .setNegativeButton(R.string.not_now, (d, which) -> {
                    activePermissionDialog = null;
                    maybeShowVersionCoffeeDialog();
                })
                .create();

        markDialogNonCancelable(activePermissionDialog);
        showDialog(this, activePermissionDialog);
    }

    private void showWidgetsGuideDialog() {
        com.google.android.material.bottomsheet.BottomSheetDialog dialog =
                new com.google.android.material.bottomsheet.BottomSheetDialog(this);
        android.view.View dialogView = getLayoutInflater().inflate(R.layout.dialog_widgets_guide, null);
        dialog.setContentView(dialogView);

        android.view.View btnClose = dialogView.findViewById(R.id.btn_close_dialog);
        android.view.View btnGotIt = dialogView.findViewById(R.id.btn_got_it);
        android.view.View cardPinSection = dialogView.findViewById(R.id.card_pin_widgets_section);
        com.google.android.material.button.MaterialButton btnPinDashboard = dialogView.findViewById(R.id.btn_pin_dashboard);
        com.google.android.material.button.MaterialButton btnPinFeed = dialogView.findViewById(R.id.btn_pin_feed);
        com.google.android.material.button.MaterialButton btnPinCapture = dialogView.findViewById(R.id.btn_pin_capture);

        if (btnClose != null) btnClose.setOnClickListener(v -> dialog.dismiss());
        if (btnGotIt != null) btnGotIt.setOnClickListener(v -> dialog.dismiss());

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            android.appwidget.AppWidgetManager appWidgetManager =
                    getSystemService(android.appwidget.AppWidgetManager.class);
            if (appWidgetManager != null && appWidgetManager.isRequestPinAppWidgetSupported()) {
                if (cardPinSection != null) cardPinSection.setVisibility(android.view.View.VISIBLE);

                if (btnPinDashboard != null) {
                    btnPinDashboard.setOnClickListener(v -> {
                        ComponentName provider = new ComponentName(this, com.zygisk_enc.notivault.widget.VaultDashboardWidgetProvider.class);
                        appWidgetManager.requestPinAppWidget(provider, null, null);
                    });
                }
                if (btnPinFeed != null) {
                    btnPinFeed.setOnClickListener(v -> {
                        ComponentName provider = new ComponentName(this, com.zygisk_enc.notivault.widget.NotificationFeedWidgetProvider.class);
                        appWidgetManager.requestPinAppWidget(provider, null, null);
                    });
                }
                if (btnPinCapture != null) {
                    btnPinCapture.setOnClickListener(v -> {
                        ComponentName provider = new ComponentName(this, com.zygisk_enc.notivault.widget.CaptureWidgetProvider.class);
                        appWidgetManager.requestPinAppWidget(provider, null, null);
                    });
                }
            } else if (cardPinSection != null) {
                cardPinSection.setVisibility(android.view.View.GONE);
            }
        } else if (cardPinSection != null) {
            cardPinSection.setVisibility(android.view.View.GONE);
        }

        dialog.getBehavior().setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
        dialog.getBehavior().setSkipCollapsed(true);

        BaseActivity.applyGlassBottomSheetWindow(dialog);
        dialog.setOnShowListener(d -> {
            BaseActivity.styleShownBottomSheet(dialog);
            dialog.getBehavior().setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
        });

        showDialog(this, dialog);
    }

    private void initAppServicesAndViewModel() {
        if (isFinishing() || isDestroyed()) return;

        // Check and trigger background database bundling (first 3 opens + weekly maintenance)
        com.zygisk_enc.notivault.util.BundleManager.checkAndTriggerAppLaunchBundling(this);

        // Check and perform one-time migration for legacy per-record encrypted entries
        checkAndPerformLegacyMigration();

        // Listen for FTS4 upgrade & storage compaction lifecycle so users see live progress & space saved
        com.zygisk_enc.notivault.util.DatabaseCompactionHelper.setListener(ftsCompactionListener);
        syncFtsMigrationDialogWithState();

        com.zygisk_enc.notivault.viewmodel.NotificationViewModel notifViewModel =
                new androidx.lifecycle.ViewModelProvider(this)
                .get(com.zygisk_enc.notivault.viewmodel.NotificationViewModel.class);

        profilePrefListener = (prefs, key) -> {
            if ("force_show_work_profile".equals(key)) {
                com.zygisk_enc.notivault.util.ProfileUtil.invalidateCache();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || binding == null) return;
                    setupProfileSwitcher(notifViewModel);
                    boolean isEnabled = prefs.getBoolean("force_show_work_profile", false);
                    if (!isEnabled && notifViewModel.getProfileMode().getValue() != null && notifViewModel.getProfileMode().getValue() != 0) {
                        notifViewModel.setProfileMode(0);
                    }
                });
            } else if (PreferenceUtil.KEY_SHOW_REDACT_DOCK_BUTTON.equals(key)
                    || PreferenceUtil.KEY_REDACT_CONTENT.equals(key)) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || binding == null) return;
                    setupProfileSwitcher(notifViewModel);
                });
            }
        };
        PreferenceManager.getDefaultSharedPreferences(this)
                .registerOnSharedPreferenceChangeListener(profilePrefListener);

        hideProgressRunnable = () -> {
            if (!isFinishing() && !isDestroyed() && binding != null && binding.cardToolbarDecryption != null) {
                binding.cardToolbarDecryption.animate().cancel();
                binding.cardToolbarDecryption.animate().alpha(0f).setDuration(180).withEndAction(() -> {
                    if (!isFinishing() && !isDestroyed() && binding != null) {
                        binding.cardToolbarDecryption.setVisibility(android.view.View.GONE);
                    }
                }).start();
            }
        };

        // Progress is only meaningful for slow operations. Reveal the ring after a short
        // delay and never show it if the work already finished, otherwise every fast
        // cache-hit refresh makes it blink for a couple of frames.
        final long progressShowDelayMs = 180L;
        final boolean[] progressWanted = {false};
        final boolean[] progressShowScheduled = {false};
        showProgressRunnable = () -> {
            progressShowScheduled[0] = false;
            if (isFinishing() || isDestroyed() || binding == null || !progressWanted[0]) return;
            if (binding.cardToolbarDecryption.getVisibility() != android.view.View.VISIBLE) {
                binding.cardToolbarDecryption.animate().cancel();
                binding.cardToolbarDecryption.setAlpha(0f);
                binding.cardToolbarDecryption.setVisibility(android.view.View.VISIBLE);
                binding.cardToolbarDecryption.animate().alpha(1f).setDuration(120).start();
            }
        };

        notifViewModel.getOperationProgress().observe(this, op -> {
            if (binding == null) return;
            boolean shouldShow = op != null && op.type != com.zygisk_enc.notivault.viewmodel.NotificationViewModel.OperationProgress.TYPE_NONE && op.progress >= 0;
            progressWanted[0] = shouldShow;
            if (shouldShow) {
                progressHandler.removeCallbacks(hideProgressRunnable);
                int progress = Math.min(100, Math.max(0, op.progress));
                binding.progressToolbarDecryption.setProgressCompat(progress, true);
                if (progress >= 100) {
                    // Done: cancel a pending reveal so the ring never flashes in at the end.
                    progressShowScheduled[0] = false;
                    progressHandler.removeCallbacks(showProgressRunnable);
                    progressHandler.postDelayed(hideProgressRunnable, 200);
                } else if (binding.cardToolbarDecryption.getVisibility() != android.view.View.VISIBLE
                        && !progressShowScheduled[0]) {
                    progressShowScheduled[0] = true;
                    progressHandler.postDelayed(showProgressRunnable, progressShowDelayMs);
                }
            } else {
                progressWanted[0] = false;
                progressShowScheduled[0] = false;
                progressHandler.removeCallbacks(showProgressRunnable);
                progressHandler.removeCallbacks(hideProgressRunnable);
                progressHandler.postDelayed(hideProgressRunnable, 80);
            }
        });

        // Observe search query and notifications to update search count pill
        notifViewModel.getSearchQuery().observe(this, query -> updateSearchCountPill(query, notifViewModel.getNotifications().getValue()));
        notifViewModel.getNotifications().observe(this, list -> updateSearchCountPill(notifViewModel.getSearchQuery().getValue(), list));

        // Keep Back handler armed when another tab is active or Logs is showing a filtered subset
        notifViewModel.getFilterPackage().observe(this, pkg -> updateTabBackPressedState());
        notifViewModel.getFilterFavorites().observe(this, favs -> updateTabBackPressedState());
        notifViewModel.getFilterDateStart().observe(this, start -> updateTabBackPressedState());
        updateTabBackPressedState();

        // Observe post-import completion event
        notifViewModel.getPostImportVerificationTrigger().observe(this, trigger -> {
            if (trigger != null && trigger) {
                handlePostImportCompletion();
            }
        });

        // Setup Single Swipeable Dock Orb (Profile Switch / Privacy Redaction)
        setupProfileSwitcher(notifViewModel);

        // Trigger auto-delete cleanup on startup
        runAutoDeleteCleanup();

        // Handle launcher shortcut action if any
        handleShortcutIntent(getIntent());

        // Warm installed app catalog & missing disk icons gently after main feed settles
        com.zygisk_enc.notivault.util.InstalledAppsRepository.getInstance(this).scheduleStartupWarmup();
    }

    private void checkAndPerformLegacyMigration() {
        if (com.zygisk_enc.notivault.util.LegacyRecordConverter.isMigrationCompleted(this)) {
            if (migrationDialog != null && migrationDialog.isShowing()) {
                try { migrationDialog.dismiss(); } catch (Exception ignored) {}
                migrationDialog = null;
            }
            try {
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } catch (Exception ignored) {}
            return;
        }

        if (com.zygisk_enc.notivault.util.LegacyRecordConverter.isConverting()) {
            runOnUiThread(() -> showMigrationDialog(com.zygisk_enc.notivault.util.LegacyRecordConverter.getLastTotal()));
            return;
        }

        final android.content.Context appCtx = getApplicationContext();
        com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
            int legacyCount = com.zygisk_enc.notivault.util.LegacyRecordConverter.countLegacyRecords(appCtx);
            if (legacyCount > 0) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        showMigrationDialog(legacyCount);
                    }
                });
            } else {
                com.zygisk_enc.notivault.util.LegacyRecordConverter.setMigrationCompleted(appCtx, true);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        maybeShowVersionCoffeeDialog();
                    }
                });
            }
        });
    }

    private void showMigrationDialog(int totalRecords) {
        if (isFinishing() || isDestroyed()) return;

        // Bypass screen timer: keep screen awake while migration is taking place!
        try {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Exception ignored) {}

        if (migrationDialog != null && migrationDialog.isShowing()) {
            if (migrationProgressBar != null && totalRecords > 0) {
                int current = com.zygisk_enc.notivault.util.LegacyRecordConverter.getLastCurrent();
                int pct = com.zygisk_enc.notivault.util.LegacyRecordConverter.getLastPercentage();
                migrationProgressBar.setProgressCompat(pct, true);
                if (migrationProgressText != null) {
                    migrationProgressText.setText(getString(R.string.migration_dialog_progress, current, totalRecords, pct));
                }
            }
            return;
        }

        android.view.View dialogView = getLayoutInflater().inflate(R.layout.dialog_database_migration, null);
        migrationProgressBar = dialogView.findViewById(R.id.progress_migration);
        migrationProgressText = dialogView.findViewById(R.id.tv_migration_progress_text);

        int initCurrent = com.zygisk_enc.notivault.util.LegacyRecordConverter.getLastCurrent();
        int initTotal = totalRecords > 0 ? totalRecords : com.zygisk_enc.notivault.util.LegacyRecordConverter.getLastTotal();
        int initPct = com.zygisk_enc.notivault.util.LegacyRecordConverter.getLastPercentage();
        if (migrationProgressBar != null) {
            migrationProgressBar.setProgressCompat(initPct, false);
        }
        if (migrationProgressText != null && initTotal > 0) {
            migrationProgressText.setText(getString(R.string.migration_dialog_progress, initCurrent, initTotal, initPct));
        }

        migrationDialog = showFrostedMigrationCard(dialogView);
        if (migrationDialog.getWindow() != null) {
            migrationDialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        com.zygisk_enc.notivault.util.LegacyRecordConverter.MigrationProgressListener listener =
                new com.zygisk_enc.notivault.util.LegacyRecordConverter.MigrationProgressListener() {
            @Override
            public void onProgress(int current, int total, int percentage) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    try {
                        if (migrationProgressBar != null) {
                            migrationProgressBar.setProgressCompat(percentage, true);
                        }
                        if (migrationProgressText != null) {
                            migrationProgressText.setText(getString(R.string.migration_dialog_progress, current, total, percentage));
                        }
                    } catch (Exception ignored) {}
                });
            }

            @Override
            public void onComplete() {
                runOnUiThread(() -> {
                    try {
                        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    } catch (Exception ignored) {}

                    try {
                        if (migrationDialog != null && migrationDialog.isShowing()) {
                            migrationDialog.dismiss();
                        }
                    } catch (Exception ignored) {}
                    migrationDialog = null;

                    if (isFinishing() || isDestroyed()) return;

                    try {
                        if (binding != null && binding.getRoot() != null) {
                            com.google.android.material.snackbar.Snackbar.make(
                                    binding.getRoot(), R.string.migration_dialog_complete, com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show();
                        }

                        // Refresh feed with clean plaintext
                        com.zygisk_enc.notivault.viewmodel.NotificationViewModel vm =
                                new androidx.lifecycle.ViewModelProvider(MainActivity.this)
                                .get(com.zygisk_enc.notivault.viewmodel.NotificationViewModel.class);
                        vm.resetAllFilters();
                    } catch (Exception ignored) {}
                    maybeShowVersionCoffeeDialog();
                });
            }

            @Override
            public void onError(Exception e) {
                runOnUiThread(() -> {
                    try {
                        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    } catch (Exception ignored) {}

                    try {
                        if (migrationDialog != null && migrationDialog.isShowing()) {
                            migrationDialog.dismiss();
                        }
                    } catch (Exception ignored) {}
                    migrationDialog = null;
                });
            }
        };

        if (com.zygisk_enc.notivault.util.LegacyRecordConverter.isConverting()) {
            com.zygisk_enc.notivault.util.LegacyRecordConverter.setListener(listener);
        } else {
            com.zygisk_enc.notivault.util.LegacyRecordConverter.convertAll(
                    this, com.zygisk_enc.notivault.util.LegacyRecordConverter.ACTION_PLACEHOLDER, listener);
        }
    }

    private void maybeShowVersionCoffeeDialog() {
        if (isFinishing() || isDestroyed() || binding == null || isAppLocked()) return;
        if (activePermissionDialog != null && activePermissionDialog.isShowing()) return;
        if (migrationDialog != null && migrationDialog.isShowing()) return;
        if (ftsMigrationDialog != null && ftsMigrationDialog.isShowing()) return;
        if (com.zygisk_enc.notivault.util.DatabaseCompactionHelper.hasPendingDialog(this)) return;
        if (!com.zygisk_enc.notivault.util.LegacyRecordConverter.isMigrationCompleted(this)) return;
        if (versionCoffeeDialog != null && versionCoffeeDialog.isShowing()) return;
        if (getIntent() != null && "toggle_capture".equals(getIntent().getStringExtra("shortcut_action"))) {
            return;
        }

        String versionName = "3.1.1";
        long versionCode = 6L;
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (info != null) {
                if (info.versionName != null && !info.versionName.isEmpty()) {
                    versionName = info.versionName;
                }
                versionCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info);
            }
        } catch (Exception ignored) {}

        String currentVersionKey = versionCode + ":" + versionName;
        android.content.SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        if (currentVersionKey.equals(prefs.getString(PREF_COFFEE_PROMPT_SEEN_VERSION, ""))) {
            return;
        }
        prefs.edit().putString(PREF_COFFEE_PROMPT_SEEN_VERSION, currentVersionKey).apply();

        View dialogView = getLayoutInflater().inflate(R.layout.dialog_version_coffee, null);
        android.widget.TextView tvTitle = dialogView.findViewById(R.id.tv_coffee_welcome_title);
        if (tvTitle != null) {
            tvTitle.setText(getString(R.string.coffee_welcome_title, versionName));
        }

        android.app.Dialog dialog = BaseActivity.showFrostedCardDialog(this, dialogView, 0.90f);
        versionCoffeeDialog = dialog;

        View btnClose = dialogView.findViewById(R.id.btn_coffee_dialog_close);
        View btnLater = dialogView.findViewById(R.id.btn_coffee_later);
        View btnSupport = dialogView.findViewById(R.id.btn_coffee_support);

        if (btnClose != null) btnClose.setOnClickListener(v -> dialog.dismiss());
        if (btnLater != null) btnLater.setOnClickListener(v -> dialog.dismiss());
        if (btnSupport != null) {
            btnSupport.setOnClickListener(v -> {
                dialog.dismiss();
                BaseActivity.openBuyMeACoffee(this);
            });
        }
    }

    private void syncFtsMigrationDialogWithState() {
        syncFtsMigrationDialogWithState(
                com.zygisk_enc.notivault.util.DatabaseCompactionHelper.getSnapshot(this));
    }

    private void syncFtsMigrationDialogWithState(
            @NonNull com.zygisk_enc.notivault.util.DatabaseCompactionHelper.CompactionSnapshot snapshot) {
        if (isFinishing() || isDestroyed() || isAppLocked()) return;
        if (snapshot.state == com.zygisk_enc.notivault.util.DatabaseCompactionHelper.STATE_NONE) {
            return;
        }
        if (migrationDialog != null && migrationDialog.isShowing()) {
            return;
        }

        if ((snapshot.state == com.zygisk_enc.notivault.util.DatabaseCompactionHelper.STATE_INDEXING
                && !com.zygisk_enc.notivault.util.DatabaseCompactionHelper.isMigrationActiveInProcess())
                || snapshot.state == com.zygisk_enc.notivault.util.DatabaseCompactionHelper.STATE_COMPACTING) {
            com.zygisk_enc.notivault.database.AppDatabase.triggerVacuumCleanupAsync(getApplicationContext(), true);
        }

        ensureFtsMigrationDialogShown();
        if (ftsMigrationDialog == null) return;

        if (snapshot.state == com.zygisk_enc.notivault.util.DatabaseCompactionHelper.STATE_INDEXING) {
            keepMigrationScreenOn(true);
            if (ftsMigrationTitle != null) ftsMigrationTitle.setText(R.string.fts_migration_title);
            if (ftsMigrationMessage != null) ftsMigrationMessage.setText(R.string.fts_migration_phase_indexing);
            if (ftsMigrationProgressBar != null) ftsMigrationProgressBar.setProgressCompat(35, true);
            if (ftsMigrationProgressText != null) {
                ftsMigrationProgressText.setText(getString(R.string.fts_migration_progress_step, 1, 2, 35));
            }
            if (ftsMigrationOkButton != null) ftsMigrationOkButton.setVisibility(View.GONE);
        } else if (snapshot.state == com.zygisk_enc.notivault.util.DatabaseCompactionHelper.STATE_COMPACTING) {
            keepMigrationScreenOn(true);
            if (ftsMigrationTitle != null) ftsMigrationTitle.setText(R.string.fts_migration_title);
            if (ftsMigrationMessage != null) ftsMigrationMessage.setText(R.string.fts_migration_phase_compacting);
            if (ftsMigrationProgressBar != null) ftsMigrationProgressBar.setProgressCompat(75, true);
            if (ftsMigrationProgressText != null) {
                ftsMigrationProgressText.setText(getString(R.string.fts_migration_progress_step, 2, 2, 75));
            }
            if (ftsMigrationOkButton != null) ftsMigrationOkButton.setVisibility(View.GONE);
        } else if (snapshot.state == com.zygisk_enc.notivault.util.DatabaseCompactionHelper.STATE_AWAITING_OK) {
            keepMigrationScreenOn(false);
            if (ftsMigrationTitle != null) ftsMigrationTitle.setText(R.string.fts_migration_complete_title);
            if (ftsMigrationMessage != null) {
                long savedBytes = snapshot.getSavedBytes();
                String afterStr = com.zygisk_enc.notivault.util.DatabaseCompactionHelper.formatByteSize(snapshot.afterBytes);
                if (savedBytes > 0L && snapshot.beforeBytes > 0L) {
                    String beforeStr = com.zygisk_enc.notivault.util.DatabaseCompactionHelper.formatByteSize(snapshot.beforeBytes);
                    String savedStr = com.zygisk_enc.notivault.util.DatabaseCompactionHelper.formatByteSize(savedBytes);
                    ftsMigrationMessage.setText(getString(
                            R.string.fts_migration_complete_saved, beforeStr, afterStr, savedStr));
                } else {
                    ftsMigrationMessage.setText(getString(R.string.fts_migration_complete_no_change, afterStr));
                }
            }
            if (ftsMigrationProgressBar != null) ftsMigrationProgressBar.setProgressCompat(100, true);
            if (ftsMigrationProgressText != null) {
                ftsMigrationProgressText.setText(R.string.fts_migration_complete_progress);
            }
            if (ftsMigrationOkButton != null) {
                ftsMigrationOkButton.setVisibility(View.VISIBLE);
            }
        }
    }

    private void ensureFtsMigrationDialogShown() {
        if (isFinishing() || isDestroyed()) return;
        if (ftsMigrationDialog != null && ftsMigrationDialog.isShowing()) {
            return;
        }
        android.view.View dialogView = getLayoutInflater().inflate(R.layout.dialog_database_migration, null);
        ftsMigrationTitle = dialogView.findViewById(R.id.tv_migration_title);
        ftsMigrationMessage = dialogView.findViewById(R.id.tv_migration_message);
        ftsMigrationProgressBar = dialogView.findViewById(R.id.progress_migration);
        ftsMigrationProgressText = dialogView.findViewById(R.id.tv_migration_progress_text);
        ftsMigrationOkButton = dialogView.findViewById(R.id.btn_migration_ok);

        if (ftsMigrationOkButton != null) {
            ftsMigrationOkButton.setOnClickListener(v -> {
                com.zygisk_enc.notivault.util.DatabaseCompactionHelper.acknowledgeCompletion(this);
                dismissFtsMigrationDialog();
                try {
                    getNotifViewModel().resetAllFilters();
                } catch (Exception ignored) {}
                maybeShowVersionCoffeeDialog();
            });
        }

        ftsMigrationDialog = showFrostedMigrationCard(dialogView);
    }

    private android.app.Dialog showFrostedMigrationCard(@NonNull android.view.View dialogView) {
        dialogView.setBackgroundResource(R.drawable.bg_glass_dialog);
        return BaseActivity.showFrostedCardDialog(this, dialogView, 0.90f, false, false, null);
    }

    private void keepMigrationScreenOn(boolean keepOn) {
        try {
            if (keepOn) {
                getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (ftsMigrationDialog != null && ftsMigrationDialog.getWindow() != null) {
                    ftsMigrationDialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
            } else {
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (ftsMigrationDialog != null && ftsMigrationDialog.getWindow() != null) {
                    ftsMigrationDialog.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
            }
        } catch (Exception ignored) {}
    }

    private void dismissFtsMigrationDialog() {
        keepMigrationScreenOn(false);
        if (ftsMigrationDialog != null) {
            try {
                if (ftsMigrationDialog.isShowing()) {
                    ftsMigrationDialog.dismiss();
                }
            } catch (Exception ignored) {}
            ftsMigrationDialog = null;
        }
        ftsMigrationTitle = null;
        ftsMigrationMessage = null;
        ftsMigrationProgressBar = null;
        ftsMigrationProgressText = null;
        ftsMigrationOkButton = null;
    }

    private com.zygisk_enc.notivault.viewmodel.NotificationViewModel getNotifViewModel() {
        return new androidx.lifecycle.ViewModelProvider(this)
                .get(com.zygisk_enc.notivault.viewmodel.NotificationViewModel.class);
    }

    private void updateTabBackPressedState() {
        if (tabBackPressedCallback == null || binding == null) return;
        if (isAppLocked()) {
            tabBackPressedCallback.setEnabled(false);
            return;
        }
        boolean notOnHistory = binding.viewPager.getCurrentItem() != TAB_HISTORY;
        boolean hasFeedFilters = getNotifViewModel().hasActiveFeedFilters();
        tabBackPressedCallback.setEnabled(notOnHistory || hasFeedFilters);
    }

    public void setToolbarScrollDate(String label, boolean visible) {
        if (binding == null) return;
        if (visible && label != null && !label.isEmpty()) {
            binding.tvToolbarScrollDate.setText(label);
            if (binding.cardToolbarScrollDate.getVisibility() != android.view.View.VISIBLE) {
                binding.cardToolbarScrollDate.animate().cancel();
                binding.cardToolbarScrollDate.setAlpha(0f);
                binding.cardToolbarScrollDate.setVisibility(android.view.View.VISIBLE);
                binding.cardToolbarScrollDate.animate().alpha(1f).setDuration(150).start();
            }
        } else {
            if (binding.cardToolbarScrollDate.getVisibility() != android.view.View.GONE) {
                binding.cardToolbarScrollDate.animate().cancel();
                binding.cardToolbarScrollDate.animate().alpha(0f).setDuration(120).withEndAction(() -> {
                    if (binding != null) binding.cardToolbarScrollDate.setVisibility(android.view.View.GONE);
                }).start();
            }
        }
    }

    @Override
    public boolean onSupportNavigateUp() {
        return super.onSupportNavigateUp();
    }

    @Override
    protected void onDestroy() {
        com.zygisk_enc.notivault.util.LegacyRecordConverter.setListener(null);
        com.zygisk_enc.notivault.util.DatabaseCompactionHelper.setListener(null);
        migrationProgressBar = null;
        migrationProgressText = null;
        ftsMigrationTitle = null;
        ftsMigrationMessage = null;
        ftsMigrationProgressBar = null;
        ftsMigrationProgressText = null;
        ftsMigrationOkButton = null;
        progressHandler.removeCallbacksAndMessages(null);
        showProgressRunnable = null;
        hideProgressRunnable = null;

        if (permissionCountdownTimer != null) {
            permissionCountdownTimer.cancel();
            permissionCountdownTimer = null;
        }
        if (coffeeJumpAnimator != null) {
            coffeeJumpAnimator.cancel();
            coffeeJumpAnimator = null;
        }
        if (profilePrefListener != null) {
            PreferenceManager.getDefaultSharedPreferences(this)
                    .unregisterOnSharedPreferenceChangeListener(profilePrefListener);
            profilePrefListener = null;
        }
        if (!isChangingConfigurations()) {
            com.zygisk_enc.notivault.viewmodel.NotificationViewModel.clearDecryptedCache();
        }
        try {
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Exception ignored) {}
        if (activePermissionDialog != null) {
            try {
                if (activePermissionDialog.isShowing()) {
                    activePermissionDialog.dismiss();
                }
            } catch (Exception ignored) {}
            activePermissionDialog = null;
        }
        if (versionCoffeeDialog != null) {
            try {
                if (versionCoffeeDialog.isShowing()) {
                    versionCoffeeDialog.dismiss();
                }
            } catch (Exception ignored) {}
            versionCoffeeDialog = null;
        }
        if (migrationDialog != null) {
            try {
                if (migrationDialog.isShowing()) {
                    migrationDialog.dismiss();
                }
            } catch (Exception ignored) {}
            migrationDialog = null;
        }
        if (ftsMigrationDialog != null) {
            try {
                if (ftsMigrationDialog.isShowing()) {
                    ftsMigrationDialog.dismiss();
                }
            } catch (Exception ignored) {}
            ftsMigrationDialog = null;
        }
        if (postImportSuccessDialog != null) {
            try {
                if (postImportSuccessDialog.isShowing()) {
                    postImportSuccessDialog.dismiss();
                }
            } catch (Exception ignored) {}
            postImportSuccessDialog = null;
        }
        if (binding != null) {
            binding.ivProfileSwitchOrb.animate().cancel();
            binding.btnProfileSwitchOrb.animate().cancel();
            binding.cardToolbarDecryption.animate().cancel();
            binding.cardToolbarScrollDate.animate().cancel();
        }
        super.onDestroy();
        binding = null;
    }
}
