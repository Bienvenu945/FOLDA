package com.folda.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

/**
 * Pure-SDK pinch-zoom (1x–4x), double-tap toggle, and bounded pan ImageView
 * tailored for sharp PDF page inspection inside PDF Studio.
 */
public final class ZoomableImageView extends ImageView {
    public interface OnZoomChangeListener {
        void onZoomChanged(int zoomPercent);
    }

    private static final float MIN_SCALE = 1.0f;
    private static final float MAX_SCALE = 4.0f;
    private static final float DOUBLE_TAP_SCALE = 2.2f;

    private final Matrix drawMatrix = new Matrix();
    private final float[] matrixValues = new float[9];
    private float baseScale = 1.0f;
    private float currentZoom = 1.0f;
    private OnZoomChangeListener zoomChangeListener;

    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector gestureDetector;

    public ZoomableImageView(Context context) {
        this(context, null);
    }

    public ZoomableImageView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ZoomableImageView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setScaleType(ScaleType.MATRIX);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float factor = detector.getScaleFactor();
                if (Float.isNaN(factor) || Float.isInfinite(factor)) return false;
                float targetZoom = clamp(currentZoom * factor, MIN_SCALE, MAX_SCALE);
                float applied = targetZoom / Math.max(0.01f, currentZoom);
                currentZoom = targetZoom;
                drawMatrix.postScale(applied, applied, detector.getFocusX(), detector.getFocusY());
                clampTranslation();
                setImageMatrix(drawMatrix);
                notifyZoom();
                return true;
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                FoldaUiKit.hapticTap(ZoomableImageView.this);
                if (currentZoom > 1.15f) {
                    fitToView();
                } else {
                    zoomTo(DOUBLE_TAP_SCALE, e.getX(), e.getY());
                }
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) {
                if (currentZoom <= 1.02f) return false;
                drawMatrix.postTranslate(-distanceX, -distanceY);
                clampTranslation();
                setImageMatrix(drawMatrix);
                return true;
            }
        });
    }

    public void setOnZoomChangeListener(OnZoomChangeListener listener) {
        this.zoomChangeListener = listener;
        notifyZoom();
    }

    public void resetZoom() {
        fitToView();
    }

    public int getZoomPercent() {
        return Math.round(currentZoom * 100f);
    }

    @Override
    public void setImageBitmap(Bitmap bm) {
        super.setImageBitmap(bm);
        fitToView();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            fitToView();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (getDrawable() == null) return super.onTouchEvent(event);
        boolean scaleHandled = scaleDetector.onTouchEvent(event);
        boolean gestureHandled = gestureDetector.onTouchEvent(event);
        if (currentZoom > 1.02f && getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        return scaleHandled || gestureHandled || super.onTouchEvent(event);
    }

    private void fitToView() {
        Drawable d = getDrawable();
        int vw = getWidth() - getPaddingLeft() - getPaddingRight();
        int vh = getHeight() - getPaddingTop() - getPaddingBottom();
        if (d == null || vw <= 0 || vh <= 0) {
            currentZoom = 1.0f;
            notifyZoom();
            return;
        }
        int dw = d.getIntrinsicWidth();
        int dh = d.getIntrinsicHeight();
        if (dw <= 0 || dh <= 0) return;

        baseScale = Math.min((float) vw / dw, (float) vh / dh);
        currentZoom = 1.0f;
        drawMatrix.reset();
        drawMatrix.postScale(baseScale, baseScale);
        float dx = getPaddingLeft() + (vw - dw * baseScale) * 0.5f;
        float dy = getPaddingTop() + (vh - dh * baseScale) * 0.5f;
        drawMatrix.postTranslate(dx, dy);
        setImageMatrix(drawMatrix);
        notifyZoom();
    }

    private void zoomTo(float targetZoom, float focusX, float focusY) {
        fitToView();
        float clamped = clamp(targetZoom, MIN_SCALE, MAX_SCALE);
        currentZoom = clamped;
        drawMatrix.postScale(clamped, clamped, focusX, focusY);
        clampTranslation();
        setImageMatrix(drawMatrix);
        notifyZoom();
    }

    private void clampTranslation() {
        Drawable d = getDrawable();
        if (d == null) return;
        RectF bounds = new RectF(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());
        drawMatrix.mapRect(bounds);

        float vw = getWidth() - getPaddingLeft() - getPaddingRight();
        float vh = getHeight() - getPaddingTop() - getPaddingBottom();
        float dx = 0f;
        float dy = 0f;

        if (bounds.width() <= vw) {
            dx = (getPaddingLeft() + (vw - bounds.width()) * 0.5f) - bounds.left;
        } else {
            if (bounds.left > getPaddingLeft()) dx = getPaddingLeft() - bounds.left;
            else if (bounds.right < getPaddingLeft() + vw) dx = (getPaddingLeft() + vw) - bounds.right;
        }

        if (bounds.height() <= vh) {
            dy = (getPaddingTop() + (vh - bounds.height()) * 0.5f) - bounds.top;
        } else {
            if (bounds.top > getPaddingTop()) dy = getPaddingTop() - bounds.top;
            else if (bounds.bottom < getPaddingTop() + vh) dy = (getPaddingTop() + vh) - bounds.bottom;
        }

        drawMatrix.postTranslate(dx, dy);
        drawMatrix.getValues(matrixValues);
    }

    private void notifyZoom() {
        if (zoomChangeListener != null) {
            zoomChangeListener.onZoomChanged(getZoomPercent());
        }
    }

    private static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }
}
