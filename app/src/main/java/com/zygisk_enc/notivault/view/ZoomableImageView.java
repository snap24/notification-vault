package com.zygisk_enc.notivault.view;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageView;

/**
 * Lightweight pinch-to-zoom, double-tap, and pan ImageView that cooperates smoothly
 * with ViewPager2 horizontal swipes at 1x zoom or when panned to a horizontal edge.
 */
public class ZoomableImageView extends AppCompatImageView {

    public interface OnViewTapListener {
        void onViewTap();
    }

    private static final float MIN_SCALE = 1.0f;
    private static final float DOUBLE_TAP_SCALE = 2.5f;
    private static final float MAX_SCALE = 4.5f;

    private final Matrix matrix = new Matrix();
    private final float[] matrixValues = new float[9];

    private ScaleGestureDetector scaleDetector;
    private GestureDetector gestureDetector;
    private OnViewTapListener tapListener;

    private float currentScale = 1.0f;
    private float baseScale = 1.0f;
    private float lastTouchX = 0f;
    private float lastTouchY = 0f;
    private float downTouchX = 0f;
    private float downTouchY = 0f;
    private int touchSlop = 0;
    private boolean isDragging = false;

    public ZoomableImageView(@NonNull Context context) {
        super(context);
        init(context);
    }

    public ZoomableImageView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public ZoomableImageView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        setScaleType(ScaleType.MATRIX);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        scaleDetector = new ScaleGestureDetector(context, new ScaleListener());
        gestureDetector = new GestureDetector(context, new GestureListener());
    }

    public void setOnViewTapListener(@Nullable OnViewTapListener listener) {
        this.tapListener = listener;
    }

    public void resetZoom() {
        fitToView();
    }

    @Override
    public void setImageBitmap(Bitmap bm) {
        super.setImageBitmap(bm);
        post(this::fitToView);
    }

    @Override
    public void setImageDrawable(@Nullable Drawable drawable) {
        super.setImageDrawable(drawable);
        post(this::fitToView);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            fitToView();
        }
    }

    private void fitToView() {
        Drawable d = getDrawable();
        int viewW = getWidth();
        int viewH = getHeight();
        if (d == null || viewW <= 0 || viewH <= 0) {
            return;
        }
        int dw = d.getIntrinsicWidth();
        int dh = d.getIntrinsicHeight();
        if (dw <= 0 || dh <= 0) {
            return;
        }

        float scaleX = (float) viewW / dw;
        float scaleY = (float) viewH / dh;
        baseScale = Math.min(scaleX, scaleY);
        currentScale = MIN_SCALE;

        float dx = (viewW - dw * baseScale) * 0.5f;
        float dy = (viewH - dh * baseScale) * 0.5f;

        matrix.reset();
        matrix.postScale(baseScale, baseScale);
        matrix.postTranslate(dx, dy);
        setImageMatrix(matrix);
    }

    private void zoomTo(float targetScale, float focusX, float focusY) {
        Drawable d = getDrawable();
        if (d == null) return;
        float clampedTarget = Math.max(MIN_SCALE, Math.min(MAX_SCALE, targetScale));
        float factor = clampedTarget / currentScale;
        currentScale = clampedTarget;
        matrix.postScale(factor, factor, focusX, focusY);
        clampTranslation();
        setImageMatrix(matrix);
    }

    private void clampTranslation() {
        Drawable d = getDrawable();
        int viewW = getWidth();
        int viewH = getHeight();
        if (d == null || viewW <= 0 || viewH <= 0) return;

        matrix.getValues(matrixValues);
        float totalScale = matrixValues[Matrix.MSCALE_X];
        float contentW = d.getIntrinsicWidth() * totalScale;
        float contentH = d.getIntrinsicHeight() * totalScale;
        float transX = matrixValues[Matrix.MTRANS_X];
        float transY = matrixValues[Matrix.MTRANS_Y];

        float minX = contentW > viewW ? viewW - contentW : (viewW - contentW) * 0.5f;
        float maxX = contentW > viewW ? 0f : (viewW - contentW) * 0.5f;
        float minY = contentH > viewH ? viewH - contentH : (viewH - contentH) * 0.5f;
        float maxY = contentH > viewH ? 0f : (viewH - contentH) * 0.5f;

        float clampedX = Math.max(minX, Math.min(maxX, transX));
        float clampedY = Math.max(minY, Math.min(maxY, transY));

        if (clampedX != transX || clampedY != transY) {
            matrix.postTranslate(clampedX - transX, clampedY - transY);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        boolean handled = scaleDetector.onTouchEvent(event);
        handled |= gestureDetector.onTouchEvent(event);

        ViewParent parent = getParent();
        int action = event.getActionMasked();

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                downTouchX = event.getX();
                downTouchY = event.getY();
                lastTouchX = downTouchX;
                lastTouchY = downTouchY;
                isDragging = true;
                if (parent != null) {
                    parent.requestDisallowInterceptTouchEvent(currentScale > 1.02f);
                }
                break;

            case MotionEvent.ACTION_MOVE:
                if (isDragging && !scaleDetector.isInProgress() && event.getPointerCount() == 1) {
                    float dx = event.getX() - lastTouchX;
                    float dy = event.getY() - lastTouchY;
                    lastTouchX = event.getX();
                    lastTouchY = event.getY();

                    if (currentScale > 1.02f) {
                        Drawable d = getDrawable();
                        if (d != null && parent != null && Math.abs(dx) > Math.abs(dy)) {
                            matrix.getValues(matrixValues);
                            float left = matrixValues[Matrix.MTRANS_X];
                            float contentW = d.getIntrinsicWidth() * matrixValues[Matrix.MSCALE_X];
                            float right = left + contentW;
                            boolean atLeftEdge = left >= -1.5f && dx > 0f;
                            boolean atRightEdge = right <= getWidth() + 1.5f && dx < 0f;
                            if (atLeftEdge || atRightEdge) {
                                parent.requestDisallowInterceptTouchEvent(false);
                            } else {
                                parent.requestDisallowInterceptTouchEvent(true);
                            }
                        }
                        matrix.postTranslate(dx, dy);
                        clampTranslation();
                        setImageMatrix(matrix);
                        handled = true;
                    } else if (parent != null) {
                        parent.requestDisallowInterceptTouchEvent(false);
                    }
                }
                break;

            case MotionEvent.ACTION_UP:
                if (!scaleDetector.isInProgress()
                        && Math.hypot(event.getX() - downTouchX, event.getY() - downTouchY) <= touchSlop) {
                    performClick();
                }
                isDragging = false;
                if (currentScale <= 1.02f && parent != null) {
                    parent.requestDisallowInterceptTouchEvent(false);
                }
                break;

            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_UP:
                isDragging = false;
                if (currentScale <= 1.02f && parent != null) {
                    parent.requestDisallowInterceptTouchEvent(false);
                }
                break;
        }
        return handled || super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private class ScaleListener extends ScaleGestureDetector.SimpleOnScaleGestureListener {
        @Override
        public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
            ViewParent parent = getParent();
            if (parent != null) {
                parent.requestDisallowInterceptTouchEvent(true);
            }
            return true;
        }

        @Override
        public boolean onScale(@NonNull ScaleGestureDetector detector) {
            zoomTo(currentScale * detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
            return true;
        }
    }

    private class GestureListener extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(@NonNull MotionEvent e) {
            return true;
        }

        @Override
        public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
            if (tapListener != null) {
                tapListener.onViewTap();
            }
            return true;
        }

        @Override
        public boolean onDoubleTap(@NonNull MotionEvent e) {
            if (currentScale > 1.15f) {
                fitToView();
            } else {
                zoomTo(DOUBLE_TAP_SCALE, e.getX(), e.getY());
            }
            return true;
        }
    }
}
