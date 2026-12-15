package com.zygisk_enc.notivault.view;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RoundRectShape;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.view.animation.LinearInterpolator;
import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import com.google.android.material.color.MaterialColors;
import com.zygisk_enc.notivault.R;

/**
 * Borderless animated Buy Me a Coffee button:
 * - Continuously floats and tilts the cup icon beside Source.
 * - Every 10s, slowly slides the cup leftward, tints both cup and label yellow,
 *   flows the "?" mark from start to end unveiling "buymeacoffee" behind it,
 *   holds for 3s, then folds smoothly back.
 */
public class CoffeeSupportView extends View {

    private static final long CUP_CYCLE_MS = 6500L;
    private static final long INITIAL_REVEAL_DELAY_MS = 1200L;
    private static final long IDLE_INTERVAL_MS = 5_000L;
    private static final long SLIDE_DURATION_MS = 750L;
    private static final long Q_FLOW_DELAY_MS = 150L;
    private static final long Q_FLOW_DURATION_MS = 950L;
    private static final long HOLD_DURATION_MS = 3000L;

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint qMarkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Interpolator easeInterpolator = new FastOutSlowInInterpolator();

    @Nullable
    private Drawable cupDrawable;
    @Nullable
    private ValueAnimator frameAnimator;

    private String wordText = "buymeacoffee";
    private String qMark = "?";
    private float wordWidth = 0f;
    private float qWidth = 0f;
    private float qGapPx = 0f;
    private float textBaselineOffset = 0f;

    private float density = 1f;
    private int padH;
    private int iconSize;
    private int iconGap;
    private int collapsedWidthPx;
    private int expandedWidthPx;
    private int desiredHeightPx;
    private int currentTargetWidthPx;

    private long nextRevealAtMs = 0L;
    private long lastDrawTimeMs = 0L;
    private float expandFraction = 0f;
    private float qFlowFraction = 0f;
    private float colorFraction = 0f;
    private float liquidPresence = 0f;
    private float cupPhase = 0f;

    @ColorInt private int primaryColor;
    @ColorInt private int yellowColor;
    @ColorInt private int rippleColor;
    @ColorInt private int lastAppliedCupTint = 0;

    public CoffeeSupportView(@NonNull Context context) {
        super(context);
        init(context);
    }

    public CoffeeSupportView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public CoffeeSupportView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(@NonNull Context context) {
        density = getResources().getDisplayMetrics().density;
        padH = Math.round(4f * density);
        iconSize = Math.round(20f * density);
        iconGap = Math.round(3.5f * density);
        qGapPx = 1.5f * density;
        desiredHeightPx = Math.round(30f * density);

        String full = context.getString(R.string.buymeacoffee_label);
        if (full.endsWith("?") && full.length() > 1) {
            wordText = full.substring(0, full.length() - 1);
            qMark = "?";
        } else {
            wordText = full;
            qMark = "?";
        }

        setClickable(true);
        setFocusable(true);
        if (getContentDescription() == null) {
            setContentDescription(context.getString(R.string.buy_me_a_coffee));
        }

        float textPx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 10f, getResources().getDisplayMetrics());
        Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        textPaint.setTextSize(textPx);
        textPaint.setTypeface(medium);
        qMarkPaint.setTextSize(textPx);
        qMarkPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

        wordWidth = Math.max(0f, textPaint.measureText(wordText));
        qWidth = Math.max(0f, qMarkPaint.measureText(qMark));

        Paint.FontMetrics fm = textPaint.getFontMetrics();
        textBaselineOffset = -((fm.ascent + fm.descent) * 0.5f);

        collapsedWidthPx = Math.round(30f * density);
        expandedWidthPx = Math.max(
                collapsedWidthPx,
                padH + iconSize + iconGap + (int) Math.ceil(wordWidth + qGapPx + qWidth) + padH);
        currentTargetWidthPx = collapsedWidthPx;

        resolveThemeTokens(context);
    }

    private void resolveThemeTokens(@NonNull Context context) {
        primaryColor = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimary, 0xFF6750A4);
        rippleColor = MaterialColors.getColor(context, R.attr.glassRipple, 0x33000000);

        int nightModeFlags = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        boolean isNight = nightModeFlags == Configuration.UI_MODE_NIGHT_YES;
        // Classic Buy Me a Coffee yellow (#FFDD00), softly anchored on bright light glass for contrast
        yellowColor = isNight ? 0xFFFFDD00 : 0xFFE6AC00;
        if (isNight) {
            textPaint.clearShadowLayer();
            qMarkPaint.clearShadowLayer();
        } else {
            textPaint.setShadowLayer(1.25f * density, 0f, 0.5f * density, 0x33000000);
            qMarkPaint.setShadowLayer(1.25f * density, 0f, 0.5f * density, 0x33000000);
        }

        Drawable rawCup = ContextCompat.getDrawable(context, R.drawable.ic_buymeacoffee);
        if (rawCup != null) {
            cupDrawable = DrawableCompat.wrap(rawCup.mutate());
            lastAppliedCupTint = primaryColor;
            DrawableCompat.setTint(cupDrawable, primaryColor);
            int half = iconSize / 2;
            cupDrawable.setBounds(-half, -half, iconSize - half, iconSize - half);
        }

        float radius = desiredHeightPx * 0.5f;
        ShapeDrawable maskShape = new ShapeDrawable(new RoundRectShape(
                new float[]{radius, radius, radius, radius, radius, radius, radius, radius},
                null, null));
        maskShape.getPaint().setColor(Color.WHITE);
        setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), null, maskShape));
    }

    public void setLiquidPresence(float presence) {
        float clamped = Math.max(0f, Math.min(1f, presence));
        if (clamped <= 0.001f) {
            liquidPresence = 0f;
            if (getVisibility() != GONE) {
                setVisibility(GONE);
            }
            expandFraction = 0f;
            qFlowFraction = 0f;
            colorFraction = 0f;
            applyCupTint(primaryColor);
            updateDesiredWidth(collapsedWidthPx);
            setTranslationX(0f);
            setScaleX(1f);
            setScaleY(1f);
            setAlpha(1f);
            setClickable(false);
            return;
        }

        boolean wasHidden = getVisibility() != VISIBLE;
        liquidPresence = clamped;
        if (wasHidden) {
            nextRevealAtMs = AnimationUtils.currentAnimationTimeMillis() + INITIAL_REVEAL_DELAY_MS;
            expandFraction = 0f;
            qFlowFraction = 0f;
            colorFraction = 0f;
            applyCupTint(primaryColor);
            updateDesiredWidth(collapsedWidthPx);
            setVisibility(VISIBLE);
        }

        float flowArc = (float) Math.sin(Math.PI * clamped);
        setClickable(clamped > 0.5f);
        setTranslationX((1f - clamped) * (28f * density));
        setScaleX(0.70f + 0.30f * clamped + 0.22f * flowArc);
        setScaleY(0.78f + 0.22f * clamped - 0.12f * flowArc);
        setAlpha(Math.min(1f, (float) Math.pow(clamped, 0.85)));

        if (clamped < 1f && expandFraction > 0f) {
            expandFraction = Math.min(expandFraction, clamped);
            colorFraction = Math.min(colorFraction, clamped);
            int nextWidthPx = Math.round(collapsedWidthPx + (expandedWidthPx - collapsedWidthPx) * expandFraction);
            updateDesiredWidth(nextWidthPx);
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int targetW = expandFraction > 0.001f ? currentTargetWidthPx : collapsedWidthPx;
        int w = resolveSize(targetW, widthMeasureSpec);
        int h = resolveSize(desiredHeightPx, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        resolveThemeTokens(getContext());
        long now = AnimationUtils.currentAnimationTimeMillis();
        nextRevealAtMs = now + INITIAL_REVEAL_DELAY_MS;
        expandFraction = 0f;
        qFlowFraction = 0f;
        colorFraction = 0f;
        updateDesiredWidth(collapsedWidthPx);
        updateAnimationState();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimator();
        super.onDetachedFromWindow();
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        updateAnimationState();
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        updateAnimationState();
    }

    private void updateAnimationState() {
        boolean shouldAnimate = liquidPresence > 0.001f
                && isAttachedToWindow()
                && isShown()
                && hasWindowFocus()
                && ValueAnimator.areAnimatorsEnabled();
        if (shouldAnimate) {
            startAnimatorIfNeeded();
        } else {
            stopAnimator();
        }
    }

    private void startAnimatorIfNeeded() {
        if (frameAnimator != null && frameAnimator.isRunning()) {
            return;
        }
        long now = AnimationUtils.currentAnimationTimeMillis();
        long fullSpan = Math.max(SLIDE_DURATION_MS, Q_FLOW_DELAY_MS + Q_FLOW_DURATION_MS)
                + HOLD_DURATION_MS + SLIDE_DURATION_MS;
        if (nextRevealAtMs == 0L || now > nextRevealAtMs + fullSpan) {
            nextRevealAtMs = now + IDLE_INTERVAL_MS;
            expandFraction = 0f;
            qFlowFraction = 0f;
            colorFraction = 0f;
            updateDesiredWidth(collapsedWidthPx);
        }

        frameAnimator = ValueAnimator.ofFloat(0f, 1f);
        frameAnimator.setDuration(CUP_CYCLE_MS);
        frameAnimator.setRepeatCount(ValueAnimator.INFINITE);
        frameAnimator.setInterpolator(new LinearInterpolator());
        frameAnimator.addUpdateListener(a -> tickAnimation());
        frameAnimator.start();
    }

    private void stopAnimator() {
        if (frameAnimator != null) {
            frameAnimator.cancel();
            frameAnimator = null;
        }
        lastDrawTimeMs = 0L;
        if (expandFraction != 0f || qFlowFraction != 0f || colorFraction != 0f) {
            expandFraction = 0f;
            qFlowFraction = 0f;
            colorFraction = 0f;
            applyCupTint(primaryColor);
            updateDesiredWidth(collapsedWidthPx);
            invalidate();
        }
    }

    private void tickAnimation() {
        long now = AnimationUtils.currentAnimationTimeMillis();
        if (lastDrawTimeMs > 0L && (now - lastDrawTimeMs) > 2000L) {
            nextRevealAtMs = now + IDLE_INTERVAL_MS;
        }
        lastDrawTimeMs = now;

        cupPhase = (now % CUP_CYCLE_MS) / (float) CUP_CYCLE_MS;

        long revealStart = nextRevealAtMs;
        long slideEnd = revealStart + SLIDE_DURATION_MS;
        long flowStart = revealStart + Q_FLOW_DELAY_MS;
        long flowEnd = flowStart + Q_FLOW_DURATION_MS;
        long settledStart = Math.max(slideEnd, flowEnd);
        long collapseStart = settledStart + HOLD_DURATION_MS;
        long revealEnd = collapseStart + SLIDE_DURATION_MS;

        if (now < revealStart) {
            expandFraction = 0f;
            qFlowFraction = 0f;
            colorFraction = 0f;
        } else if (now < collapseStart) {
            // 1. Slow cup slide leftward
            if (now < slideEnd) {
                float rawSlide = (now - revealStart) / (float) SLIDE_DURATION_MS;
                expandFraction = easeInterpolator.getInterpolation(Math.max(0f, Math.min(1f, rawSlide)));
            } else {
                expandFraction = 1f;
            }

            // 2. Smooth color blend into yellow for both cup icon & string
            if (now < slideEnd) {
                colorFraction = Math.min(1f, expandFraction * 1.15f);
            } else {
                colorFraction = 1f;
            }

            // 3. "?" mark flows from start point to end, unveiling "buymeacoffee"
            if (now <= flowStart) {
                qFlowFraction = 0f;
            } else if (now < flowEnd) {
                float rawFlow = (now - flowStart) / (float) Q_FLOW_DURATION_MS;
                qFlowFraction = easeInterpolator.getInterpolation(Math.max(0f, Math.min(1f, rawFlow)));
            } else {
                qFlowFraction = 1f;
            }
        } else if (now < revealEnd) {
            // 4. Slow collapse back after 3s hold
            float rawCollapse = (now - collapseStart) / (float) SLIDE_DURATION_MS;
            float closeT = easeInterpolator.getInterpolation(Math.max(0f, Math.min(1f, rawCollapse)));
            expandFraction = 1f - closeT;
            colorFraction = expandFraction;
            qFlowFraction = 1f;
        } else {
            expandFraction = 0f;
            qFlowFraction = 0f;
            colorFraction = 0f;
            nextRevealAtMs = now + IDLE_INTERVAL_MS;
        }

        int nextWidthPx = Math.round(collapsedWidthPx + (expandedWidthPx - collapsedWidthPx) * (expandFraction * liquidPresence));
        updateDesiredWidth(nextWidthPx);
        invalidate();
    }

    private void updateDesiredWidth(int widthPx) {
        if (widthPx != currentTargetWidthPx) {
            currentTargetWidthPx = widthPx;
            requestLayout();
        }
    }

    private void applyCupTint(@ColorInt int color) {
        if (cupDrawable != null && color != lastAppliedCupTint) {
            lastAppliedCupTint = color;
            DrawableCompat.setTint(cupDrawable, color);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float centerY = h * 0.5f;
        boolean animating = frameAnimator != null && frameAnimator.isRunning();

        int activeColor = ColorUtils.blendARGB(primaryColor, yellowColor, colorFraction);
        applyCupTint(activeColor);

        // 1. Continuous bobbing + cozy tilt for the cup icon (slides smoothly left when expanded)
        float restCupCenterX = w * 0.5f;
        float expandedCupCenterX = padH + iconSize * 0.5f;
        float cupCenterX = restCupCenterX + (expandedCupCenterX - restCupCenterX) * expandFraction;

        if (cupDrawable != null) {
            float bobY = animating ? (float) Math.sin(cupPhase * Math.PI * 4.0) * (0.9f * density) : 0f;
            float tiltDeg = animating ? (float) Math.sin(cupPhase * Math.PI * 2.0) * 4.5f : 0f;

            int cupSave = canvas.save();
            canvas.translate(cupCenterX, centerY + bobY);
            if (tiltDeg != 0f) {
                canvas.rotate(tiltDeg);
            }
            cupDrawable.draw(canvas);
            canvas.restoreToCount(cupSave);
        }

        // 2. Flowing "?" mark + unveiled "buymeacoffee" in vibrant yellow during reveal & 3s hold
        if (expandFraction > 0.02f) {
            float textStartX = padH + iconSize + iconGap;
            float revealRight = w - padH;
            if (revealRight > textStartX) {
                float baselineY = centerY + textBaselineOffset;
                float qEndX = textStartX + wordWidth + qGapPx;
                float qCurrentX = textStartX + (qEndX - textStartX) * qFlowFraction;

                float alphaFactor = Math.min(1f, expandFraction * 1.4f);
                int alphaByte = Math.round(255f * alphaFactor);
                textPaint.setColor(ColorUtils.setAlphaComponent(activeColor, alphaByte));

                // Draw "buymeacoffee" cleanly revealed right behind the moving "?" mark
                float wordRevealRight = qFlowFraction >= 0.999f
                        ? Math.min(revealRight, textStartX + wordWidth + 1f)
                        : Math.min(revealRight, qCurrentX);

                if (wordRevealRight > textStartX) {
                    int wordSave = canvas.save();
                    canvas.clipRect(textStartX, 0f, wordRevealRight, h);
                    canvas.drawText(wordText, textStartX, baselineY, textPaint);
                    canvas.restoreToCount(wordSave);
                }

                // Draw the flowing "?" gliding from start point to end with a gentle wave
                if (qFlowFraction > 0.01f) {
                    float travelArc = (float) Math.sin(qFlowFraction * Math.PI);
                    float qAlpha = alphaFactor * Math.min(1f, qFlowFraction * 4f);
                    qMarkPaint.setColor(ColorUtils.setAlphaComponent(activeColor, Math.round(255f * qAlpha)));

                    float qDrawX = qCurrentX;
                    float qCenterX = qDrawX + qWidth * 0.5f;
                    float qHopY = -travelArc * (1.8f * density);
                    float qTiltDeg = travelArc * 10f;

                    int qSave = canvas.save();
                    canvas.clipRect(textStartX, 0f, revealRight, h);
                    canvas.translate(qCenterX, baselineY + qHopY);
                    if (qTiltDeg != 0f) {
                        canvas.rotate(qTiltDeg);
                    }
                    canvas.drawText(qMark, -qWidth * 0.5f, 0f, qMarkPaint);
                    canvas.restoreToCount(qSave);
                }
            }
        }
    }
}
