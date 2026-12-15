package com.zygisk_enc.notivault.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.color.MaterialColors;
import com.zygisk_enc.notivault.R;

/**
 * Hardware-accelerated frosted glass surface that blurs a sibling backdrop view
 * in real time on Android 12+ (API 31+) and falls back cleanly to calibrated
 * translucent layered glass on Android 8-11.
 */
public class FrostedGlassBackdropView extends View {

    private static final float DOWNSCALE = 4.0f;
    private static final float DEFAULT_BLUR_RADIUS_DP = 20.0f;

    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final RectF boundsRect = new RectF();
    private final int[] selfLoc = new int[2];
    private final int[] sourceLoc = new int[2];

    private final java.util.Set<View> hookedTargets =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    @NonNull
    private java.lang.ref.WeakReference<View> blurSourceRef = new java.lang.ref.WeakReference<>(null);
    @NonNull
    private java.lang.ref.WeakReference<ViewTreeObserver> attachedVtoRef = new java.lang.ref.WeakReference<>(null);
    @Nullable
    private Object blurRenderNode; // android.graphics.RenderNode on API 31+
    private int recordedNodeW = 0;
    private int recordedNodeH = 0;
    private boolean hasRecordedBlur = false;
    private boolean blurDirty = true;
    private boolean isCapturing = false;
    private boolean listenersAttached = false;

    @ColorInt
    private int baseTintColor;
    @ColorInt
    private int highlightTopColor;
    @ColorInt
    private int strokeColor;
    @ColorInt
    private int accentOverlayColor = Color.TRANSPARENT;

    private float cornerRadiusPx = -1f; // < 0 means automatic full pill/capsule
    private float blurRadiusPx;
    private float strokeWidthPx;

    private final ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
        if (blurDirty && isShown() && getBlurSource() != null) {
            blurDirty = false;
            updateBlurSnapshot();
        }
        return true;
    };

    private final ViewTreeObserver.OnScrollChangedListener scrollListener = this::refreshBlurImmediate;
    private final ViewTreeObserver.OnGlobalLayoutListener globalLayoutListener = () -> {
        updateScrollTargets(getBlurSource(), true);
        requestBlurRefresh();
    };
    private final RecyclerView.OnScrollListener rvScrollListener = new RecyclerView.OnScrollListener() {
        @Override
        public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
            refreshBlurImmediate();
        }
    };
    private final AppBarLayout.OnOffsetChangedListener appBarOffsetListener =
            (appBarLayout, verticalOffset) -> refreshBlurImmediate();
    private final OnLayoutChangeListener layoutChangeListener =
            (v, l, t, r, b, ol, ot, or, ob) -> requestBlurRefresh();

    public FrostedGlassBackdropView(@NonNull Context context) {
        super(context);
        init();
    }

    public FrostedGlassBackdropView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public FrostedGlassBackdropView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        float density = getResources().getDisplayMetrics().density;
        blurRadiusPx = DEFAULT_BLUR_RADIUS_DP * density;
        strokeWidthPx = Math.max(1f, 1.15f * density);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(strokeWidthPx);

        resolveThemeTokens();

        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                int w = view.getWidth();
                int h = view.getHeight();
                if (w > 0 && h > 0) {
                    outline.setRoundRect(0, 0, w, h, resolveCornerRadius(w, h));
                }
            }
        });
        setClipToOutline(true);
    }

    public void resolveThemeTokens() {
        Context ctx = getContext();
        baseTintColor = MaterialColors.getColor(ctx, R.attr.glassNavDock, 0x78FFFFFF);
        highlightTopColor = MaterialColors.getColor(ctx, R.attr.glassHighlightTop, 0x3DFFFFFF);
        strokeColor = MaterialColors.getColor(ctx, R.attr.glassStrokeStrong, 0x3DFFFFFF);

        // Without real-time GPU blur (< Android 12), raise translucency floor so labels stay crisp.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            int alpha = Color.alpha(baseTintColor);
            int boostedAlpha = Math.max(alpha, 204);
            tintPaint.setColor(Color.argb(boostedAlpha, Color.red(baseTintColor),
                    Color.green(baseTintColor), Color.blue(baseTintColor)));
        } else {
            tintPaint.setColor(baseTintColor);
        }
        strokePaint.setColor(strokeColor);
        invalidate();
    }

    /**
     * Sets a custom corner radius in pixels, or pass negative to automatically use half the minor dimension.
     */
    public void setCornerRadiusPx(float cornerRadiusPx) {
        this.cornerRadiusPx = cornerRadiusPx;
        updateGeometry();
        invalidate();
    }

    public void setAccentOverlayColor(@ColorInt int color) {
        if (this.accentOverlayColor != color) {
            this.accentOverlayColor = color;
            invalidate();
        }
    }

    @Nullable
    private View getBlurSource() {
        return blurSourceRef.get();
    }

    public void setBlurSource(@Nullable View sourceView) {
        if (getBlurSource() == sourceView) {
            return;
        }
        detachListeners();
        this.blurSourceRef = new java.lang.ref.WeakReference<>(sourceView);
        this.hasRecordedBlur = false;
        this.blurDirty = true;
        if (isAttachedToWindow()) {
            attachListeners();
        }
        requestBlurRefresh();
    }

    public void requestBlurRefresh() {
        blurDirty = true;
        if (isAttachedToWindow() && getVisibility() == VISIBLE) {
            postInvalidateOnAnimation();
        }
    }

    public void refreshBlurImmediate() {
        blurDirty = true;
        if (isAttachedToWindow() && getVisibility() == VISIBLE) {
            invalidate();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attachListeners();
        requestBlurRefresh();
    }

    @Override
    protected void onDetachedFromWindow() {
        detachListeners();
        discardRenderNode();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateGeometry();
        requestBlurRefresh();
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            requestBlurRefresh();
        }
    }

    private void attachListeners() {
        View source = getBlurSource();
        if (listenersAttached || source == null) return;
        ViewTreeObserver vto = source.getViewTreeObserver();
        if (vto != null && vto.isAlive()) {
            vto.addOnPreDrawListener(preDrawListener);
            vto.addOnScrollChangedListener(scrollListener);
            vto.addOnGlobalLayoutListener(globalLayoutListener);
            attachedVtoRef = new java.lang.ref.WeakReference<>(vto);
        }
        source.addOnLayoutChangeListener(layoutChangeListener);
        updateScrollTargets(source, true);
        listenersAttached = true;
    }

    private void updateScrollTargets(@Nullable View view, boolean attach) {
        if (view == null) return;
        if (attach) {
            if (!hookedTargets.contains(view)) {
                if (view instanceof RecyclerView) {
                    hookedTargets.add(view);
                    ((RecyclerView) view).addOnScrollListener(rvScrollListener);
                } else if (view instanceof AppBarLayout) {
                    hookedTargets.add(view);
                    ((AppBarLayout) view).addOnOffsetChangedListener(appBarOffsetListener);
                }
            }
        } else if (hookedTargets.remove(view)) {
            if (view instanceof RecyclerView) {
                ((RecyclerView) view).removeOnScrollListener(rvScrollListener);
            } else if (view instanceof AppBarLayout) {
                ((AppBarLayout) view).removeOnOffsetChangedListener(appBarOffsetListener);
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            int count = vg.getChildCount();
            for (int i = 0; i < count; i++) {
                updateScrollTargets(vg.getChildAt(i), attach);
            }
        }
    }

    private void detachListeners() {
        ViewTreeObserver attachedVto = attachedVtoRef.get();
        if (attachedVto != null && attachedVto.isAlive()) {
            attachedVto.removeOnPreDrawListener(preDrawListener);
            attachedVto.removeOnScrollChangedListener(scrollListener);
            attachedVto.removeOnGlobalLayoutListener(globalLayoutListener);
        }
        attachedVtoRef = new java.lang.ref.WeakReference<>(null);

        View source = getBlurSource();
        if (source != null) {
            ViewTreeObserver currentVto = source.getViewTreeObserver();
            if (currentVto != null && currentVto != attachedVto && currentVto.isAlive()) {
                currentVto.removeOnPreDrawListener(preDrawListener);
                currentVto.removeOnScrollChangedListener(scrollListener);
                currentVto.removeOnGlobalLayoutListener(globalLayoutListener);
            }
            source.removeOnLayoutChangeListener(layoutChangeListener);
            updateScrollTargets(source, false);
        }
        hookedTargets.clear();
        listenersAttached = false;
    }

    private float resolveCornerRadius(int w, int h) {
        if (cornerRadiusPx >= 0f) {
            return cornerRadiusPx;
        }
        return Math.min(w, h) * 0.5f;
    }

    private void updateGeometry() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float r = resolveCornerRadius(w, h);
        boundsRect.set(0f, 0f, w, h);
        clipPath.reset();
        clipPath.addRoundRect(boundsRect, r, r, Path.Direction.CW);

        sheenPaint.setShader(new LinearGradient(
                0f, 0f, 0f, h * 0.65f,
                new int[]{highlightTopColor, Color.TRANSPARENT},
                new float[]{0f, 1f},
                Shader.TileMode.CLAMP
        ));
        invalidateOutline();
    }

    private void updateBlurSnapshot() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        View source = getBlurSource();
        if (isCapturing || source == null || !isHardwareAccelerated()) return;

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || source.getWidth() <= 0 || source.getHeight() <= 0) {
            return;
        }

        isCapturing = true;
        try {
            recordBlurredBackdropApi31(source, w, h);
        } catch (Exception ignored) {
            hasRecordedBlur = false;
        } finally {
            isCapturing = false;
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    private void recordBlurredBackdropApi31(@NonNull View source, int w, int h) {
        getLocationInWindow(selfLoc);
        source.getLocationInWindow(sourceLoc);
        float dx = selfLoc[0] - sourceLoc[0];
        float dy = selfLoc[1] - sourceLoc[1];

        int rw = Math.max(1, Math.round(w / DOWNSCALE));
        int rh = Math.max(1, Math.round(h / DOWNSCALE));

        RenderNode node = (RenderNode) blurRenderNode;
        if (node == null) {
            node = new RenderNode("NotiVaultFrostedDock");
            blurRenderNode = node;
        }

        if (recordedNodeW != rw || recordedNodeH != rh) {
            recordedNodeW = rw;
            recordedNodeH = rh;
        }
        node.setPosition(0, 0, rw, rh);

        float scaledBlur = Math.max(1f, blurRadiusPx / DOWNSCALE);
        node.setRenderEffect(RenderEffect.createBlurEffect(scaledBlur, scaledBlur, Shader.TileMode.CLAMP));

        RecordingCanvas rc = node.beginRecording(rw, rh);
        try {
            rc.scale(1f / DOWNSCALE, 1f / DOWNSCALE);
            rc.translate(-dx, -dy);
            source.draw(rc);
        } finally {
            node.endRecording();
        }
        hasRecordedBlur = true;
    }

    private void discardRenderNode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && blurRenderNode instanceof RenderNode) {
            ((RenderNode) blurRenderNode).discardDisplayList();
        }
        blurRenderNode = null;
        hasRecordedBlur = false;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float r = resolveCornerRadius(w, h);
        int save = canvas.save();
        canvas.clipPath(clipPath);

        // 1. Live GPU frosted blur slice (Android 12+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && hasRecordedBlur
                && canvas.isHardwareAccelerated()
                && blurRenderNode instanceof RenderNode
                && recordedNodeW > 0
                && recordedNodeH > 0) {
            RenderNode node = (RenderNode) blurRenderNode;
            if (node.hasDisplayList()) {
                int blurSave = canvas.save();
                canvas.scale((float) w / recordedNodeW, (float) h / recordedNodeH);
                canvas.drawRenderNode(node);
                canvas.restoreToCount(blurSave);
            }
        }

        // 2. Calibrated translucent glass tint
        canvas.drawRoundRect(boundsRect, r, r, tintPaint);

        // 3. Optional subtle accent tint overlay (e.g. Work Profile active state)
        if (Color.alpha(accentOverlayColor) > 0) {
            canvas.drawColor(accentOverlayColor);
        }

        // 4. Top-edge specular sheen
        canvas.drawRect(0f, 0f, w, h * 0.65f, sheenPaint);

        canvas.restoreToCount(save);

        // 5. Crisp 1dp hairline border inset by half stroke width so it never clips
        float halfStroke = strokeWidthPx * 0.5f;
        float strokeRadius = Math.max(0f, r - halfStroke);
        canvas.drawRoundRect(
                halfStroke,
                halfStroke,
                w - halfStroke,
                h - halfStroke,
                strokeRadius,
                strokeRadius,
                strokePaint);
    }
}
