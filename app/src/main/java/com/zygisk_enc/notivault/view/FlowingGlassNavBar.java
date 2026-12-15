package com.zygisk_enc.notivault.view;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.ColorInt;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.graphics.ColorUtils;
import com.google.android.material.color.MaterialColors;
import com.zygisk_enc.notivault.R;

/**
 * Interactive floating glass navigation bar with a liquid-style sliding pill
 * that glides continuously with ViewPager2 swipes, animates smoothly on taps,
 * and supports direct thumb dragging across tabs.
 */
public class FlowingGlassNavBar extends FrameLayout {

    public interface OnTabInteractionListener {
        void onTabSelected(int index, boolean reselected);
        void onTabScrubbed(int index);
    }

    private static final class TabSpec {
        @StringRes final int labelRes;
        @DrawableRes final int unselectedIconRes;
        @DrawableRes final int selectedIconRes;

        TabSpec(int labelRes, int unselectedIconRes, int selectedIconRes) {
            this.labelRes = labelRes;
            this.unselectedIconRes = unselectedIconRes;
            this.selectedIconRes = selectedIconRes;
        }
    }

    private static final TabSpec[] TAB_SPECS = new TabSpec[]{
            new TabSpec(R.string.nav_history, R.drawable.ic_nav_history_unselected, R.drawable.ic_nav_history_selected),
            new TabSpec(R.string.nav_apps, R.drawable.ic_nav_apps_unselected, R.drawable.ic_nav_apps_selected),
            new TabSpec(R.string.nav_stats, R.drawable.ic_nav_stats_unselected, R.drawable.ic_nav_stats_selected),
            new TabSpec(R.string.nav_settings, R.drawable.ic_nav_settings_unselected, R.drawable.ic_nav_settings_selected)
    };

    private static final int TAB_COUNT = TAB_SPECS.length;

    private final Paint pillFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillSheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF pillRect = new RectF();

    @Nullable private LinearGradient cachedFillShader;
    private float cachedFillTopY = Float.NaN;
    private float cachedFillBotY = Float.NaN;
    private int cachedFillColorTop = 0;
    private int cachedFillColorBot = 0;

    @Nullable private LinearGradient cachedSheenShader;
    private float cachedSheenTopY = Float.NaN;
    private float cachedSheenBotY = Float.NaN;
    private int cachedSheenColor = 0;

    private final ImageView[] iconViews = new ImageView[TAB_COUNT];
    private final TextView[] labelViews = new TextView[TAB_COUNT];
    private final boolean[] shownSelectedIcon = new boolean[TAB_COUNT];

    @Nullable
    private OnTabInteractionListener listener;

    @ColorInt private int activeColor;
    @ColorInt private int inactiveColor;
    @ColorInt private int pillTintColor;
    @ColorInt private int pillStrokeColor;
    @ColorInt private int highlightTopColor;

    private int selectedTab = 0;
    private float pillFraction = 0f;
    private float dragScale = 1.0f;

    private int touchSlop;
    private float downX;
    private float downY;
    private boolean isDragging = false;
    private boolean isTapAnimating = false;
    private int lastScrubbedTab = 0;

    @Nullable
    private ValueAnimator pillAnimator;
    @Nullable
    private ValueAnimator scaleAnimator;

    public FlowingGlassNavBar(@NonNull Context context) {
        super(context);
        init(context);
    }

    public FlowingGlassNavBar(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public FlowingGlassNavBar(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(@NonNull Context context) {
        setWillNotDraw(false);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        float density = getResources().getDisplayMetrics().density;

        int padH = Math.round(5f * density);
        int padV = Math.round(4f * density);
        setPadding(padH, padV, padH, padV);

        pillStrokePaint.setStyle(Paint.Style.STROKE);
        pillStrokePaint.setStrokeWidth(Math.max(1f, 1.0f * density));

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        int iconSize = Math.round(19f * density);
        for (int i = 0; i < TAB_COUNT; i++) {
            TabSpec spec = TAB_SPECS[i];

            LinearLayout slot = new LinearLayout(context);
            slot.setOrientation(LinearLayout.VERTICAL);
            slot.setGravity(Gravity.CENTER);
            slot.setContentDescription(context.getString(spec.labelRes));
            LinearLayout.LayoutParams slotLp = new LinearLayout.LayoutParams(
                    0, LayoutParams.MATCH_PARENT, 1f);
            slot.setLayoutParams(slotLp);

            ImageView iv = new ImageView(context);
            iv.setImageResource(spec.unselectedIconRes);
            iv.setLayoutParams(new LinearLayout.LayoutParams(iconSize, iconSize));
            iv.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

            TextView tv = new TextView(context);
            tv.setText(spec.labelRes);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setMaxLines(1);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            tvLp.topMargin = Math.round(2f * density);
            tv.setLayoutParams(tvLp);

            slot.addView(iv);
            slot.addView(tv);
            row.addView(slot);

            iconViews[i] = iv;
            labelViews[i] = tv;
            shownSelectedIcon[i] = false;
        }

        addView(row);
        resolveThemeTokens();
    }

    public void resolveThemeTokens() {
        Context ctx = getContext();
        activeColor = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorPrimary, Color.BLUE);
        inactiveColor = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);
        pillTintColor = MaterialColors.getColor(ctx, R.attr.glassSurfaceTonal, 0x66FFFFFF);
        pillStrokeColor = MaterialColors.getColor(ctx, R.attr.glassStrokeTonal, 0x55FFFFFF);
        highlightTopColor = MaterialColors.getColor(ctx, R.attr.glassHighlightTop, 0x44FFFFFF);

        pillStrokePaint.setColor(pillStrokeColor);
        updateTabVisuals();
        invalidate();
    }

    public void setOnTabInteractionListener(@Nullable OnTabInteractionListener listener) {
        this.listener = listener;
    }

    public int getSelectedTab() {
        return selectedTab;
    }

    /**
     * Called continuously by ViewPager2.OnPageChangeCallback.onPageScrolled.
     */
    public void setPageScrollOffset(int position, float positionOffset) {
        if (isDragging || isTapAnimating) return;
        float clamped = Math.max(0f, Math.min(TAB_COUNT - 1f, position + positionOffset));
        if (Math.abs(clamped - pillFraction) > 0.0005f) {
            pillFraction = clamped;
            updateTabVisuals();
            invalidate();
        }
    }

    public void onPageScrollStateChanged(int state) {
        if (state == 1 /* SCROLL_STATE_DRAGGING */) {
            cancelPillAnimation();
            isTapAnimating = false;
        } else if (state == 0 /* SCROLL_STATE_IDLE */ && !isDragging && !isTapAnimating) {
            setSelectedTabImmediate(selectedTab);
        }
    }

    /**
     * Records active tab selected by ViewPager2 without cancelling in-flight swipe/tap animations.
     */
    public void onPageSelectedFromPager(int index) {
        selectedTab = Math.max(0, Math.min(TAB_COUNT - 1, index));
    }

    public void setSelectedTab(int index, boolean animatePill) {
        int clamped = Math.max(0, Math.min(TAB_COUNT - 1, index));
        selectedTab = clamped;
        if (animatePill) {
            animatePillTo(clamped);
        } else {
            cancelPillAnimation();
            setSelectedTabImmediate(clamped);
        }
    }

    private void setSelectedTabImmediate(int index) {
        selectedTab = Math.max(0, Math.min(TAB_COUNT - 1, index));
        pillFraction = selectedTab;
        updateTabVisuals();
        invalidate();
    }

    public void animatePillTo(int targetIndex) {
        int clamped = Math.max(0, Math.min(TAB_COUNT - 1, targetIndex));
        cancelPillAnimation();

        if (Math.abs(pillFraction - clamped) < 0.002f) {
            setSelectedTabImmediate(clamped);
            return;
        }

        isTapAnimating = true;
        pillAnimator = ValueAnimator.ofFloat(pillFraction, clamped);
        pillAnimator.setDuration(280L);
        pillAnimator.setInterpolator(new OvershootInterpolator(0.45f));
        pillAnimator.addUpdateListener(anim -> {
            pillFraction = Math.max(0f, Math.min(TAB_COUNT - 1f, (float) anim.getAnimatedValue()));
            updateTabVisuals();
            invalidate();
        });
        pillAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                isTapAnimating = false;
                pillFraction = selectedTab;
                updateTabVisuals();
                invalidate();
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                isTapAnimating = false;
            }
        });
        pillAnimator.start();
    }

    private void cancelPillAnimation() {
        if (pillAnimator != null) {
            pillAnimator.cancel();
            pillAnimator = null;
        }
        isTapAnimating = false;
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelPillAnimation();
        if (scaleAnimator != null) {
            scaleAnimator.cancel();
            scaleAnimator = null;
        }
        super.onDetachedFromWindow();
    }

    private void animateDragScale(float targetScale) {
        if (scaleAnimator != null) {
            scaleAnimator.cancel();
        }
        scaleAnimator = ValueAnimator.ofFloat(dragScale, targetScale);
        scaleAnimator.setDuration(targetScale > 1f ? 140L : 220L);
        scaleAnimator.setInterpolator(targetScale > 1f
                ? new OvershootInterpolator(0.6f)
                : new OvershootInterpolator(0.8f));
        scaleAnimator.addUpdateListener(anim -> {
            dragScale = (float) anim.getAnimatedValue();
            invalidate();
        });
        scaleAnimator.start();
    }

    private void updateTabVisuals() {
        for (int i = 0; i < TAB_COUNT; i++) {
            if (iconViews[i] == null || labelViews[i] == null) continue;
            float weight = Math.max(0f, 1f - Math.abs(pillFraction - i));
            int tint = ColorUtils.blendARGB(inactiveColor, activeColor, weight);

            boolean wantSelected = weight >= 0.5f;
            if (wantSelected != shownSelectedIcon[i]) {
                shownSelectedIcon[i] = wantSelected;
                iconViews[i].setImageResource(wantSelected
                        ? TAB_SPECS[i].selectedIconRes
                        : TAB_SPECS[i].unselectedIconRes);
            }

            iconViews[i].setColorFilter(tint);
            float scale = 1.0f + (0.09f * weight);
            iconViews[i].setScaleX(scale);
            iconViews[i].setScaleY(scale);

            labelViews[i].setTextColor(tint);
            labelViews[i].setAlpha(0.76f + (0.24f * weight));
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        float x = event.getX();
        float y = event.getY();

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                cancelPillAnimation();
                downX = x;
                downY = y;
                isDragging = false;
                lastScrubbedTab = tabIndexAt(x);
                animateDragScale(1.06f);
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!isDragging && Math.abs(x - downX) > touchSlop) {
                    isDragging = true;
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                }
                if (isDragging) {
                    float fraction = xToFraction(x);
                    pillFraction = fraction;
                    updateTabVisuals();
                    invalidate();

                    int hovered = Math.max(0, Math.min(TAB_COUNT - 1, Math.round(fraction)));
                    if (hovered != lastScrubbedTab) {
                        lastScrubbedTab = hovered;
                        selectedTab = hovered;
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        if (listener != null) {
                            listener.onTabScrubbed(hovered);
                        }
                    }
                }
                return true;

            case MotionEvent.ACTION_UP:
                animateDragScale(1.0f);
                if (isDragging) {
                    int target = Math.max(0, Math.min(TAB_COUNT - 1, Math.round(pillFraction)));
                    isDragging = false;
                    selectedTab = target;
                    animatePillTo(target);
                    if (listener != null) {
                        listener.onTabScrubbed(target);
                    }
                } else {
                    float dy = Math.abs(y - downY);
                    if (dy < getHeight() * 1.35f) {
                        int tapped = tabIndexAt(x);
                        boolean reselected = (tapped == selectedTab);
                        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
                        selectedTab = tapped;
                        if (reselected) {
                            pulsePill();
                        } else {
                            animatePillTo(tapped);
                        }
                        if (listener != null) {
                            listener.onTabSelected(tapped, reselected);
                        }
                        performClick();
                    }
                }
                return true;

            case MotionEvent.ACTION_CANCEL:
                isDragging = false;
                animateDragScale(1.0f);
                animatePillTo(selectedTab);
                return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void pulsePill() {
        if (scaleAnimator != null) {
            scaleAnimator.cancel();
        }
        scaleAnimator = ValueAnimator.ofFloat(1.0f, 1.07f, 1.0f);
        scaleAnimator.setDuration(240L);
        scaleAnimator.addUpdateListener(a -> {
            dragScale = (float) a.getAnimatedValue();
            invalidate();
        });
        scaleAnimator.start();
    }

    private int tabIndexAt(float x) {
        float innerW = Math.max(1f, getWidth() - getPaddingLeft() - getPaddingRight());
        float slotW = innerW / TAB_COUNT;
        int idx = (int) Math.floor((x - getPaddingLeft()) / slotW);
        return Math.max(0, Math.min(TAB_COUNT - 1, idx));
    }

    private float xToFraction(float x) {
        float innerW = Math.max(1f, getWidth() - getPaddingLeft() - getPaddingRight());
        float slotW = innerW / TAB_COUNT;
        float raw = ((x - getPaddingLeft()) - slotW * 0.5f) / slotW;
        return Math.max(0f, Math.min(TAB_COUNT - 1f, raw));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);

        int w = getWidth();
        int h = getHeight();
        float padL = getPaddingLeft();
        float padR = getPaddingRight();
        float padT = getPaddingTop();
        float padB = getPaddingBottom();
        float innerW = w - padL - padR;
        float innerH = h - padT - padB;
        if (innerW <= 0f || innerH <= 0f) return;

        float density = getResources().getDisplayMetrics().density;
        float slotW = innerW / TAB_COUNT;

        float sub = pillFraction - (float) Math.floor(pillFraction);
        float flow = (float) Math.sin(Math.PI * sub); // 0 settled, 1 mid-transition

        float baseW = Math.max(12f * density, slotW - 4f * density);
        float pillW = baseW * (1f + 0.14f * flow) * dragScale;
        float pillH = innerH * (1f - 0.04f * flow) * Math.min(1.03f, dragScale);

        float centerX = padL + slotW * (pillFraction + 0.5f);
        float centerY = padT + innerH * 0.5f;

        float minLeft = padL;
        float maxRight = w - padR;
        float left = centerX - pillW * 0.5f;
        float right = centerX + pillW * 0.5f;
        if (left < minLeft) {
            right += (minLeft - left);
            left = minLeft;
        }
        if (right > maxRight) {
            left -= (right - maxRight);
            right = maxRight;
        }
        left = Math.max(minLeft, left);
        right = Math.min(maxRight, right);

        float top = Math.max(padT, centerY - pillH * 0.5f);
        float bottom = Math.min(h - padB, centerY + pillH * 0.5f);
        pillRect.set(left, top, right, bottom);

        float radius = pillRect.height() * 0.5f;

        // Calibrated frosted glass active capsule
        int baseAlpha = Color.alpha(pillTintColor);
        int topAlpha = Math.min(220, (int) (baseAlpha * (isDragging ? 0.92f : 0.78f)) + 34);
        int botAlpha = Math.max(48, (int) (topAlpha * 0.72f));
        int tintedGlow = ColorUtils.blendARGB(pillTintColor, activeColor, 0.14f);
        int fillTop = ColorUtils.setAlphaComponent(tintedGlow, topAlpha);
        int fillBot = ColorUtils.setAlphaComponent(tintedGlow, botAlpha);

        updatePillShaders(fillTop, fillBot);
        canvas.drawRoundRect(pillRect, radius, radius, pillFillPaint);

        // Specular top sheen inside the glass capsule
        canvas.drawRoundRect(pillRect, radius, radius, pillSheenPaint);

        // Subtle luminous rim
        float halfStroke = pillStrokePaint.getStrokeWidth() * 0.5f;
        canvas.drawRoundRect(
                pillRect.left + halfStroke,
                pillRect.top + halfStroke,
                pillRect.right - halfStroke,
                pillRect.bottom - halfStroke,
                Math.max(0f, radius - halfStroke),
                Math.max(0f, radius - halfStroke),
                pillStrokePaint);
    }

    private void updatePillShaders(int fillTop, int fillBot) {
        if (cachedFillShader == null
                || cachedFillTopY != pillRect.top
                || cachedFillBotY != pillRect.bottom
                || cachedFillColorTop != fillTop
                || cachedFillColorBot != fillBot) {
            cachedFillTopY = pillRect.top;
            cachedFillBotY = pillRect.bottom;
            cachedFillColorTop = fillTop;
            cachedFillColorBot = fillBot;
            cachedFillShader = new LinearGradient(
                    pillRect.left, pillRect.top,
                    pillRect.left, pillRect.bottom,
                    fillTop, fillBot,
                    Shader.TileMode.CLAMP);
            pillFillPaint.setShader(cachedFillShader);
        }

        float sheenBotY = pillRect.top + pillRect.height() * 0.55f;
        if (cachedSheenShader == null
                || cachedSheenTopY != pillRect.top
                || cachedSheenBotY != sheenBotY
                || cachedSheenColor != highlightTopColor) {
            cachedSheenTopY = pillRect.top;
            cachedSheenBotY = sheenBotY;
            cachedSheenColor = highlightTopColor;
            cachedSheenShader = new LinearGradient(
                    pillRect.left, pillRect.top,
                    pillRect.left, sheenBotY,
                    highlightTopColor, Color.TRANSPARENT,
                    Shader.TileMode.CLAMP);
            pillSheenPaint.setShader(cachedSheenShader);
        }
    }
}
