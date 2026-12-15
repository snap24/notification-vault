package com.zygisk_enc.notivault;

import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;
import androidx.activity.BackEventCompat;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.preference.PreferenceManager;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.zygisk_enc.notivault.util.AppLockManager;
import com.zygisk_enc.notivault.util.ThemeHelper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;

public abstract class BaseActivity extends AppCompatActivity {

    public static final String BUY_ME_A_COFFEE_URL = "https://buymeacoffee.com/snap24";
    public static final String SOURCE_REPO_URL = "https://github.com/snap24/notification-vault";

    private static final float DIALOG_RENDER_BLUR_RADIUS = 24f;
    private static final int DEFAULT_DIALOG_BLUR_BEHIND_RADIUS = 28;

    private View lockOverlayView;
    private View privacyBlurOverlayView;
    private boolean isAuthenticating = false;
    private final Set<Dialog> activeDialogs = Collections.newSetFromMap(new WeakHashMap<>());
    private final List<Dialog> blurredDialogStack = new ArrayList<>();
    private final Set<View> blurAttachedDecorViews = Collections.newSetFromMap(new WeakHashMap<>());
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final Set<Dialog> nonCancelableDialogs = Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<BaseActivity> aliveBaseActivities = Collections.newSetFromMap(new WeakHashMap<>());
    private static long internalNavPendingUntilMs = 0L;
    private final Map<Dialog, Object> dialogBackCallbacks = new WeakHashMap<>();

    public static void markDialogNonCancelable(@Nullable Dialog dialog) {
        if (dialog != null) {
            nonCancelableDialogs.add(dialog);
        }
    }

    public static void applyPredictiveBackTransform(
            @Nullable View target,
            @NonNull BackEventCompat backEvent,
            float maxScaleDrop,
            float maxShiftDp,
            float maxAlphaDrop) {
        if (target == null) return;
        target.animate().cancel();
        target.setPivotX(target.getWidth() * 0.5f);
        target.setPivotY(target.getHeight() * 0.5f);
        float p = Math.max(0f, Math.min(1f, backEvent.getProgress()));
        float scale = 1f - (maxScaleDrop * p);
        float maxShiftPx = maxShiftDp * target.getResources().getDisplayMetrics().density;
        float dir = backEvent.getSwipeEdge() == BackEventCompat.EDGE_LEFT ? 1f : -1f;
        target.setScaleX(scale);
        target.setScaleY(scale);
        target.setTranslationX(dir * maxShiftPx * p);
        if (maxAlphaDrop > 0f) {
            target.setAlpha(1f - (maxAlphaDrop * p));
        }
    }

    public static void resetPredictiveBackTransform(@Nullable View target, boolean animate) {
        if (target == null) return;
        target.animate().cancel();
        if (animate) {
            target.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(140L)
                    .start();
        } else {
            target.setScaleX(1f);
            target.setScaleY(1f);
            target.setTranslationX(0f);
            target.setAlpha(1f);
        }
    }

    public static BaseActivity findBaseActivity(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof BaseActivity) {
                return (BaseActivity) context;
            }
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    public static AlertDialog showDialog(Context context, MaterialAlertDialogBuilder builder) {
        if (context != null) {
            Drawable glassBg = ContextCompat.getDrawable(context, R.drawable.bg_glass_dialog);
            if (glassBg != null) {
                builder.setBackground(glassBg);
            }
        }
        AlertDialog dialog = builder.create();
        return showDialog(context, dialog);
    }

    public static <T extends Dialog> T showDialog(Context context, T dialog) {
        if (dialog == null) return null;
        BaseActivity activity = findBaseActivity(context);
        if (activity != null && (activity.isFinishing() || activity.isDestroyed())) {
            return dialog;
        }

        if (dialog instanceof BottomSheetDialog) {
            applyGlassBottomSheetWindow((BottomSheetDialog) dialog);
        } else {
            applyGlassDialogDefaults(context, dialog);
        }

        if (dialog.getWindow() != null) {
            resetPredictiveBackTransform(dialog.getWindow().getDecorView(), false);
        }
        dialog.show();
        if (activity != null) {
            activity.registerActiveDialog(dialog);
            activity.pushBlurredDialog(dialog);
            activity.attachDialogPredictiveBack(dialog);
        }
        return dialog;
    }

    private static void applyGlassDialogDefaults(@Nullable Context context, @NonNull Dialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;

        View decorView = window.getDecorView();
        Drawable existingBg = decorView != null ? decorView.getBackground() : null;
        boolean isTransparentWindow = existingBg instanceof ColorDrawable
                && ((ColorDrawable) existingBg).getColor() == Color.TRANSPARENT;

        // Upgrade Material AlertDialogs created outside showDialog(ctx, builder) to glass card
        // while preserving Material dialog outer insets and leaving transparent custom cards untouched.
        if (dialog instanceof AlertDialog && !isTransparentWindow && context != null) {
            Drawable glassBg = ContextCompat.getDrawable(context, R.drawable.bg_glass_dialog);
            if (glassBg != null) {
                if (existingBg instanceof InsetDrawable) {
                    Drawable inner = ((InsetDrawable) existingBg).getDrawable();
                    boolean innerIsGlass = inner instanceof LayerDrawable;
                    boolean innerIsTransparent = inner instanceof ColorDrawable
                            && ((ColorDrawable) inner).getColor() == Color.TRANSPARENT;
                    if (!innerIsGlass && !innerIsTransparent) {
                        Rect insets = new Rect();
                        existingBg.getPadding(insets);
                        window.setBackgroundDrawable(new InsetDrawable(
                                glassBg, insets.left, insets.top, insets.right, insets.bottom));
                    }
                } else if (!(existingBg instanceof LayerDrawable)) {
                    float density = context.getResources().getDisplayMetrics().density;
                    int hInset = Math.round(16f * density);
                    int vInset = Math.round(24f * density);
                    window.setBackgroundDrawable(new InsetDrawable(
                            glassBg, hInset, vInset, hInset, vInset));
                }
            }
        }

        applyGlassWindowBlur(window, 0.45f, DEFAULT_DIALOG_BLUR_BEHIND_RADIUS, false);
    }

    private static void applyGlassWindowBlur(
            @Nullable Window window,
            float defaultDim,
            int defaultBlurRadius,
            boolean forceValues) {
        if (window == null) return;
        WindowManager.LayoutParams lp = window.getAttributes();
        if (forceValues || (lp.flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND) == 0) {
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(defaultDim);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            lp = window.getAttributes();
            boolean needsBlurBehind = forceValues
                    || (lp.flags & WindowManager.LayoutParams.FLAG_BLUR_BEHIND) == 0
                    || lp.getBlurBehindRadius() <= 0;
            if (needsBlurBehind) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                lp = window.getAttributes();
                lp.setBlurBehindRadius(defaultBlurRadius);
                window.setAttributes(lp);
            }
        }
    }

    public static void openExternalUrl(@Nullable Context context, @NonNull String url) {
        if (context == null) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            context.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(context, R.string.toast_failed_to_open_link, Toast.LENGTH_SHORT).show();
        }
    }

    public static void openBuyMeACoffee(@Nullable Context context) {
        openExternalUrl(context, BUY_ME_A_COFFEE_URL);
    }

    public static Dialog showFrostedCardDialog(@NonNull Context context, @NonNull View dialogView, float widthFraction) {
        return showFrostedCardDialog(context, dialogView, widthFraction, false, null);
    }

    public static Dialog showFrostedCardDialog(
            @NonNull Context context,
            @NonNull View dialogView,
            float widthFraction,
            boolean resizeForKeyboard,
            @Nullable Runnable extraOnDismiss) {
        return showFrostedCardDialog(context, dialogView, widthFraction, resizeForKeyboard, true, extraOnDismiss);
    }

    public static Dialog showFrostedCardDialog(
            @NonNull Context context,
            @NonNull View dialogView,
            float widthFraction,
            boolean resizeForKeyboard,
            boolean cancelable,
            @Nullable Runnable extraOnDismiss) {
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(dialogView);
        if (!cancelable) {
            dialog.setCancelable(false);
            dialog.setCanceledOnTouchOutside(false);
            markDialogNonCancelable(dialog);
        }

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            dialog.getWindow().setDimAmount(0.48f);
            int width = (int) (context.getResources().getDisplayMetrics().widthPixels * widthFraction);
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (resizeForKeyboard) {
                @SuppressWarnings("deprecation")
                int mode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
                dialog.getWindow().setSoftInputMode(mode);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                WindowManager.LayoutParams lp = dialog.getWindow().getAttributes();
                lp.setBlurBehindRadius(32);
                dialog.getWindow().setAttributes(lp);
            }
        }

        if (extraOnDismiss != null) {
            dialog.setOnDismissListener(d -> extraOnDismiss.run());
        }

        return showDialog(context, dialog);
    }

    public static void capDialogScrollHeight(
            @NonNull Context context,
            @Nullable View scrollView,
            @Nullable View contentView,
            float widthFraction,
            float horizontalPaddingDp,
            float maxHeightFraction) {
        if (scrollView == null || contentView == null) return;
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        float density = dm.density;
        int innerWidth = Math.max(1, Math.round(dm.widthPixels * widthFraction) - Math.round(horizontalPaddingDp * density));
        contentView.measure(
                View.MeasureSpec.makeMeasureSpec(innerWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int maxHeightPx = Math.round(dm.heightPixels * maxHeightFraction);
        if (contentView.getMeasuredHeight() > maxHeightPx && maxHeightPx > 0) {
            ViewGroup.LayoutParams lp = scrollView.getLayoutParams();
            lp.height = maxHeightPx;
            scrollView.setLayoutParams(lp);
        }
    }

    public static void ensureDialogInputVisibleAboveKeyboard(
            @NonNull Dialog dialog,
            @Nullable View inputContainer,
            @Nullable View inputField) {
        if (inputContainer == null || inputField == null) return;
        Runnable revealInput = () -> {
            if (!dialog.isShowing() || inputContainer.getWidth() <= 0 || inputContainer.getHeight() <= 0) {
                return;
            }
            android.graphics.Rect rect = new android.graphics.Rect(
                    0, 0, inputContainer.getWidth(), inputContainer.getHeight());
            inputContainer.requestRectangleOnScreen(rect, false);
        };
        inputField.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                inputContainer.postDelayed(revealInput, 120L);
            }
        });
        inputContainer.post(revealInput);
    }

    public static void applyGlassBottomSheetWindow(BottomSheetDialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        applyGlassWindowBlur(dialog.getWindow(), 0.42f, DEFAULT_DIALOG_BLUR_BEHIND_RADIUS, true);
    }

    public static void styleShownBottomSheet(BottomSheetDialog dialog) {
        if (dialog == null) return;
        View sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (sheet != null) {
            sheet.setBackgroundResource(R.drawable.bg_glass_sheet);
        }
    }

    public static void applyGlassBottomSheet(BottomSheetDialog dialog) {
        if (dialog == null) return;
        applyGlassBottomSheetWindow(dialog);
        dialog.setOnShowListener(d -> styleShownBottomSheet(dialog));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        ThemeHelper.applyTheme(this);
        super.onCreate(savedInstanceState);
        aliveBaseActivities.add(this);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void startActivityForResult(Intent intent, int requestCode, @Nullable Bundle options) {
        boolean isInternalTarget = intent != null
                && intent.getComponent() != null
                && getPackageName().equals(intent.getComponent().getPackageName());
        if (isInternalTarget) {
            internalNavPendingUntilMs = SystemClock.uptimeMillis() + 1500L;
        }
        try {
            super.startActivityForResult(intent, requestCode, options);
        } catch (RuntimeException e) {
            if (isInternalTarget) {
                internalNavPendingUntilMs = 0L;
            }
            throw e;
        }
    }

    private boolean isInternalTransitionPause() {
        if (isChangingConfigurations()) {
            return true;
        }
        if (SystemClock.uptimeMillis() <= internalNavPendingUntilMs) {
            return true;
        }
        if (isFinishing() && !isTaskRoot()) {
            for (BaseActivity other : aliveBaseActivities) {
                if (other != null && other != this && !other.isFinishing() && !other.isDestroyed()) {
                    return true;
                }
            }
        }
        return false;
    }

    private void hidePrivacyOverlayImmediate() {
        if (privacyBlurOverlayView != null && privacyBlurOverlayView.getVisibility() != View.GONE) {
            privacyBlurOverlayView.setVisibility(View.GONE);
        }
    }

    @Override
    public void setContentView(int layoutResID) {
        super.setContentView(layoutResID);
        setupOverlays();
    }

    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        setupOverlays();
    }

    @Override
    public void setContentView(View view, ViewGroup.LayoutParams params) {
        super.setContentView(view, params);
        setupOverlays();
    }

    private void setupOverlays() {
        ViewGroup root = findViewById(android.R.id.content);
        if (root != null) {
            // 1. Setup Privacy Blur Overlay for Recent Apps
            if (privacyBlurOverlayView == null) {
                View existingPrivacyOverlay = findViewById(R.id.layout_privacy_blur_overlay);
                if (existingPrivacyOverlay != null) {
                    privacyBlurOverlayView = existingPrivacyOverlay;
                } else {
                    privacyBlurOverlayView = LayoutInflater.from(this).inflate(R.layout.view_privacy_blur_overlay, root, false);
                    root.addView(privacyBlurOverlayView);
                }
                privacyBlurOverlayView.setVisibility(View.GONE);
            }

            // 2. Setup Full-Screen Biometric Lock Overlay
            if (lockOverlayView == null) {
                View existingLockOverlay = findViewById(R.id.layout_lock_overlay);
                if (existingLockOverlay != null) {
                    lockOverlayView = existingLockOverlay;
                } else {
                    lockOverlayView = LayoutInflater.from(this).inflate(R.layout.view_lock_overlay, root, false);
                    root.addView(lockOverlayView);
                }
                MaterialButton btnUnlock = lockOverlayView.findViewById(R.id.btn_unlock);
                if (btnUnlock != null) {
                    btnUnlock.setOnClickListener(v -> showBiometricPrompt());
                }
                lockOverlayView.setVisibility(View.GONE);
            }
        }
    }

    private void pushBlurredDialog(@NonNull Dialog dialog) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        if (!blurredDialogStack.contains(dialog)) {
            blurredDialogStack.add(dialog);
        }
        syncDialogRenderBlur();

        Window window = dialog.getWindow();
        View decorView = window != null ? window.getDecorView() : null;
        if (decorView == null) return;

        if (!blurAttachedDecorViews.contains(decorView)) {
            blurAttachedDecorViews.add(decorView);
            decorView.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(@NonNull View v) {
                    if (!dialog.isShowing()) {
                        popBlurredDialog(dialog);
                    }
                }

                @Override
                public void onViewDetachedFromWindow(@NonNull View v) {
                    popBlurredDialog(dialog);
                }
            });
        }

        scheduleFastDismissGuard(dialog, decorView, 0);
    }

    private void scheduleFastDismissGuard(@NonNull Dialog dialog, @NonNull View decorView, int attempt) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        Runnable check = () -> {
            if (isFinishing() || isDestroyed() || !dialog.isShowing()) {
                popBlurredDialog(dialog);
                return;
            }
            if (!decorView.isAttachedToWindow() && attempt < 12) {
                scheduleFastDismissGuard(dialog, decorView, attempt + 1);
            }
        };
        View contentRoot = findViewById(android.R.id.content);
        if (attempt == 0) {
            mainHandler.post(check);
        } else if (contentRoot != null) {
            contentRoot.postOnAnimation(check);
        } else {
            mainHandler.postDelayed(check, 16L);
        }
    }

    private void attachDialogPredictiveBack(@NonNull Dialog dialog) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return;
        if (dialog instanceof BottomSheetDialog || nonCancelableDialogs.contains(dialog)) return;
        if (dialogBackCallbacks.containsKey(dialog)) return;
        Object callback = PredictiveBackApi34.registerDialogCallback(dialog);
        if (callback != null) {
            dialogBackCallbacks.put(dialog, callback);
        }
    }

    private void detachDialogPredictiveBack(@NonNull Dialog dialog) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return;
        Object callback = dialogBackCallbacks.remove(dialog);
        if (callback != null) {
            PredictiveBackApi34.unregisterDialogCallback(dialog, callback);
        }
        if (dialog.getWindow() != null) {
            resetPredictiveBackTransform(dialog.getWindow().getDecorView(), false);
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private static final class PredictiveBackApi34 {
        @Nullable
        static Object registerDialogCallback(@NonNull Dialog dialog) {
            Window window = dialog.getWindow();
            View decorView = window != null ? window.getDecorView() : null;
            android.window.OnBackInvokedDispatcher dispatcher = dialog.getOnBackInvokedDispatcher();
            if (decorView == null || dispatcher == null) return null;

            final float maxShiftPx = 18f * dialog.getContext().getResources().getDisplayMetrics().density;
            android.window.OnBackAnimationCallback callback = new android.window.OnBackAnimationCallback() {
                @Override
                public void onBackStarted(@NonNull android.window.BackEvent backEvent) {
                    decorView.animate().cancel();
                    decorView.setPivotX(decorView.getWidth() * 0.5f);
                    decorView.setPivotY(decorView.getHeight() * 0.5f);
                }

                @Override
                public void onBackProgressed(@NonNull android.window.BackEvent backEvent) {
                    float p = Math.max(0f, Math.min(1f, backEvent.getProgress()));
                    float scale = 1f - (0.09f * p);
                    float dir = backEvent.getSwipeEdge() == android.window.BackEvent.EDGE_LEFT ? 1f : -1f;
                    decorView.setScaleX(scale);
                    decorView.setScaleY(scale);
                    decorView.setTranslationX(dir * maxShiftPx * p);
                    decorView.setAlpha(1f - (0.14f * p));
                }

                @Override
                public void onBackCancelled() {
                    resetPredictiveBackTransform(decorView, true);
                }

                @Override
                public void onBackInvoked() {
                    resetPredictiveBackTransform(decorView, false);
                    dialog.onBackPressed();
                }
            };
            dispatcher.registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            return callback;
        }

        static void unregisterDialogCallback(@NonNull Dialog dialog, @NonNull Object callbackObj) {
            try {
                if (callbackObj instanceof android.window.OnBackInvokedCallback) {
                    dialog.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                            (android.window.OnBackInvokedCallback) callbackObj);
                }
            } catch (Exception ignored) {}
        }
    }

    private void popBlurredDialog(@NonNull Dialog dialog) {
        detachDialogPredictiveBack(dialog);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        boolean removed = blurredDialogStack.remove(dialog);
        Window window = dialog.getWindow();
        if (window != null) {
            setViewRenderBlur(window.getDecorView(), false);
        }
        if (removed) {
            syncDialogRenderBlur();
        }
    }

    private void syncDialogRenderBlur() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        View contentRoot = findViewById(android.R.id.content);
        if (isFinishing() || isDestroyed()) {
            setViewRenderBlur(contentRoot, false);
            blurredDialogStack.clear();
            return;
        }

        blurredDialogStack.removeIf(d -> d == null || !d.isShowing());
        if (blurredDialogStack.isEmpty()) {
            setViewRenderBlur(contentRoot, false);
            return;
        }

        setViewRenderBlur(contentRoot, true);
        int topIndex = blurredDialogStack.size() - 1;
        for (int i = 0; i < blurredDialogStack.size(); i++) {
            Dialog d = blurredDialogStack.get(i);
            Window w = d != null ? d.getWindow() : null;
            if (w != null) {
                setViewRenderBlur(w.getDecorView(), i < topIndex);
            }
        }
    }

    private static void setViewRenderBlur(@Nullable View target, boolean enable) {
        if (target == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        try {
            target.setRenderEffect(enable
                    ? RenderEffect.createBlurEffect(
                            DIALOG_RENDER_BLUR_RADIUS, DIALOG_RENDER_BLUR_RADIUS, Shader.TileMode.CLAMP)
                    : null);
        } catch (Exception ignored) {}
    }

    public void registerActiveDialog(Dialog dialog) {
        if (dialog != null) {
            activeDialogs.add(dialog);
        }
    }

    public void unregisterActiveDialog(Dialog dialog) {
        if (dialog != null) {
            activeDialogs.remove(dialog);
            popBlurredDialog(dialog);
        }
    }

    public void dismissAllOpenDialogs() {
        // Dismiss all DialogFragments (MaterialDatePicker, etc.)
        try {
            dismissDialogsInFragmentManager(getSupportFragmentManager());
        } catch (Exception ignored) {}

        // Dismiss all tracked Dialogs (AlertDialogs, custom dialogs)
        List<Dialog> dialogsCopy = new ArrayList<>(activeDialogs);
        for (Dialog d : dialogsCopy) {
            if (d != null && d.isShowing()) {
                try {
                    d.dismiss();
                } catch (Exception ignored) {}
            }
        }
        activeDialogs.clear();
        blurredDialogStack.clear();
        syncDialogRenderBlur();
    }

    private void dismissDialogsInFragmentManager(FragmentManager fm) {
        if (fm == null) return;
        List<Fragment> fragments = fm.getFragments();
        for (Fragment f : fragments) {
            if (f != null) {
                if (f instanceof DialogFragment) {
                    try {
                        ((DialogFragment) f).dismissAllowingStateLoss();
                    } catch (Exception ignored) {}
                }
                dismissDialogsInFragmentManager(f.getChildFragmentManager());
            }
        }
    }

    protected boolean isBiometricLockEnabledForActivity() {
        return true;
    }

    public boolean isAppLocked() {
        if (!isBiometricLockEnabledForActivity()) {
            return false;
        }
        boolean isBiometricEnabled = PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean("biometric_lock", false);
        return isBiometricEnabled && !AppLockManager.isUnlocked();
    }

    public void checkBiometricLock() {
        if (!isBiometricLockEnabledForActivity()) {
            if (lockOverlayView != null) {
                lockOverlayView.setVisibility(View.GONE);
            }
            return;
        }

        boolean isBiometricEnabled = PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean("biometric_lock", false);

        if (isBiometricEnabled && !AppLockManager.isUnlocked()) {
            dismissAllOpenDialogs();
            if (lockOverlayView != null) {
                lockOverlayView.setVisibility(View.VISIBLE);
                lockOverlayView.bringToFront();
            }
            showBiometricPrompt();
        } else {
            if (lockOverlayView != null) {
                lockOverlayView.setVisibility(View.GONE);
            }
        }
    }

    public void showBiometricPrompt() {
        if (isAuthenticating || isFinishing() || isDestroyed()) return;
        isAuthenticating = true;

        Executor executor = ContextCompat.getMainExecutor(this);
        BiometricPrompt biometricPrompt = new BiometricPrompt(this,
                executor, new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                super.onAuthenticationError(errorCode, errString);
                isAuthenticating = false;
            }

            @Override
            public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                super.onAuthenticationSucceeded(result);
                isAuthenticating = false;
                AppLockManager.setUnlocked(true);
                if (lockOverlayView != null) {
                    lockOverlayView.setVisibility(View.GONE);
                }
                onAuthenticated();
            }

            @Override
            public void onAuthenticationFailed() {
                super.onAuthenticationFailed();
                isAuthenticating = false;
            }
        });

        BiometricPrompt.PromptInfo promptInfo = new BiometricPrompt.PromptInfo.Builder()
                .setTitle(getString(R.string.app_lock_prompt_title))
                .setSubtitle(getString(R.string.auth_confirm_unlock))
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG | 
                                          BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build();

        biometricPrompt.authenticate(promptInfo);
    }

    protected void onAuthenticated() {
        // Optional hook for subclasses
    }

    @Override
    protected void onStart() {
        super.onStart();
        hidePrivacyOverlayImmediate();
        syncDialogRenderBlur();
    }

    @Override
    protected void onPause() {
        super.onPause();
        boolean isBiometricEnabled = PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean("biometric_lock", false);
        if (isBiometricEnabled && !AppLockManager.isExpectingActivityResult()) {
            dismissAllOpenDialogs();
        }

        // Skip privacy cover during internal Activity transitions (forward, back, predictive back,
        // or config changes) so "Notification Vault" never flashes between pages inside the app.
        if (isInternalTransitionPause()) {
            return;
        }

        boolean isFlagSecure = PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean("flag_secure", true);

        if (isFlagSecure) {
            // Apply GPU Gaussian blur on Android 12+
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                View contentRoot = findViewById(android.R.id.content);
                if (contentRoot != null) {
                    try {
                        contentRoot.setRenderEffect(RenderEffect.createBlurEffect(
                                35f, 35f, Shader.TileMode.CLAMP));
                    } catch (Exception ignored) {}
                }
            }
            // Show frosted translucent privacy overlay
            if (privacyBlurOverlayView != null) {
                privacyBlurOverlayView.setVisibility(View.VISIBLE);
                privacyBlurOverlayView.bringToFront();
            }
            // Temporarily clear FLAG_SECURE so OS snapshot captures the blurred preview
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        internalNavPendingUntilMs = 0L;
        boolean isFlagSecure = PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean("flag_secure", true);

        if (isFlagSecure) {
            // Re-arm FLAG_SECURE on foreground window to block live screenshots & recordings
            getWindow().setFlags(
                    WindowManager.LayoutParams.FLAG_SECURE,
                    WindowManager.LayoutParams.FLAG_SECURE
            );
            // Clear GPU blur
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                View contentRoot = findViewById(android.R.id.content);
                if (contentRoot != null) {
                    try {
                        contentRoot.setRenderEffect(null);
                    } catch (Exception ignored) {}
                }
            }
            // Hide privacy overlay
            hidePrivacyOverlayImmediate();
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                View contentRoot = findViewById(android.R.id.content);
                if (contentRoot != null) {
                    try {
                        contentRoot.setRenderEffect(null);
                    } catch (Exception ignored) {}
                }
            }
            hidePrivacyOverlayImmediate();
        }

        if (AppLockManager.isExpectingActivityResult()) {
            AppLockManager.setExpectingActivityResult(false);
        }
        syncDialogRenderBlur();
        checkBiometricLock();
    }

    @Override
    protected void onStop() {
        super.onStop();
        boolean isBiometricEnabled = PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean("biometric_lock", false);
        if ((isBiometricEnabled && !AppLockManager.isExpectingActivityResult()) || !AppLockManager.isUnlocked()) {
            dismissAllOpenDialogs();
        }
    }

    @Override
    protected void onDestroy() {
        aliveBaseActivities.remove(this);
        mainHandler.removeCallbacksAndMessages(null);
        dismissAllOpenDialogs();
        super.onDestroy();
    }
}
