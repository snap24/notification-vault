package com.zygisk_enc.notivault.view;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Container for calendar month pages that tracks live horizontal drag + fling velocity across
 * both clickable and locked/empty day cells without disrupting single-day taps.
 */
public class SwipeableCalendarContainer extends FrameLayout {

    public interface OnHorizontalSwipeListener {
        boolean canSwipeDirection(int delta);
        void onSwipeMonth(int delta);
    }

    private final int touchSlop;
    private final float distanceThresholdPx;
    private final float flickMinDistancePx;
    private final float flingVelocityThresholdPx;

    private float downX;
    private float downY;
    private boolean isHorizontalSwipe;
    private boolean swipeEnabled = true;

    @Nullable
    private VelocityTracker velocityTracker;
    @Nullable
    private View dragTarget;
    @Nullable
    private OnHorizontalSwipeListener swipeListener;

    public SwipeableCalendarContainer(@NonNull Context context) {
        this(context, null);
    }

    public SwipeableCalendarContainer(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SwipeableCalendarContainer(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        float density = context.getResources().getDisplayMetrics().density;
        touchSlop = Math.max(8, (int) (ViewConfiguration.get(context).getScaledTouchSlop() * 0.75f));
        distanceThresholdPx = 42f * density;
        flickMinDistancePx = 14f * density;
        flingVelocityThresholdPx = 320f * density;
    }

    public void setDragTarget(@Nullable View target) {
        this.dragTarget = target;
    }

    public void setOnHorizontalSwipeListener(@Nullable OnHorizontalSwipeListener listener) {
        this.swipeListener = listener;
    }

    public void setSwipeEnabled(boolean enabled) {
        this.swipeEnabled = enabled;
        if (!enabled) {
            isHorizontalSwipe = false;
            recycleVelocityTracker();
            snapDragTargetBack();
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (!swipeEnabled || swipeListener == null) {
            return super.onInterceptTouchEvent(ev);
        }
        ensureVelocityTracker();
        velocityTracker.addMovement(ev);

        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                isHorizontalSwipe = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                    isHorizontalSwipe = true;
                    if (dragTarget != null) {
                        dragTarget.animate().cancel();
                    }
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    return true;
                }
                return false;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                isHorizontalSwipe = false;
                recycleVelocityTracker();
                return false;
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!swipeEnabled || swipeListener == null) {
            return super.onTouchEvent(event);
        }
        ensureVelocityTracker();
        velocityTracker.addMovement(event);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                isHorizontalSwipe = false;
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                // Important when ACTION_DOWN landed on an unclickable/locked cell so onInterceptTouchEvent(MOVE) didn't run
                if (!isHorizontalSwipe && Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                    isHorizontalSwipe = true;
                    if (dragTarget != null) {
                        dragTarget.animate().cancel();
                    }
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                }
                if (isHorizontalSwipe && dragTarget != null) {
                    int dir = dx < 0 ? 1 : -1;
                    boolean allowed = swipeListener.canSwipeDirection(dir);
                    float damp = allowed ? 0.55f : 0.18f;
                    dragTarget.setTranslationX(dx * damp);
                    int w = Math.max(1, getWidth());
                    float fade = allowed ? Math.min(0.45f, Math.abs(dx) / (w * 1.2f)) : 0f;
                    dragTarget.setAlpha(1f - fade);
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                float totalDx = event.getX() - downX;
                float vx = 0f;
                if (velocityTracker != null) {
                    velocityTracker.computeCurrentVelocity(1000);
                    vx = velocityTracker.getXVelocity();
                }
                recycleVelocityTracker();

                boolean swiped = false;
                if (isHorizontalSwipe) {
                    int delta = totalDx < 0 ? 1 : -1;
                    float widthThreshold = getWidth() > 0 ? Math.min(distanceThresholdPx, getWidth() * 0.22f) : distanceThresholdPx;
                    boolean passedDistance = Math.abs(totalDx) >= widthThreshold;
                    boolean passedFling = Math.abs(totalDx) >= flickMinDistancePx
                            && Math.abs(vx) >= flingVelocityThresholdPx
                            && (totalDx * vx) > 0f;
                    if ((passedDistance || passedFling) && swipeListener.canSwipeDirection(delta)) {
                        swiped = true;
                        swipeListener.onSwipeMonth(delta);
                    }
                }
                if (!swiped) {
                    snapDragTargetBack();
                }
                isHorizontalSwipe = false;
                performClick();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                recycleVelocityTracker();
                snapDragTargetBack();
                isHorizontalSwipe = false;
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        recycleVelocityTracker();
        super.onDetachedFromWindow();
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void snapDragTargetBack() {
        if (dragTarget != null && (dragTarget.getTranslationX() != 0f || dragTarget.getAlpha() != 1f)) {
            dragTarget.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(140)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        }
    }

    private void ensureVelocityTracker() {
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain();
        }
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }
}
