package com.folda.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Sleek capsule multi-segment proportional bar rendered on Canvas
 * for primary StatFs storage & folder category summaries.
 */
public final class StorageStackedBarView extends View {
    public static final class BarPart {
        public final long weight;
        public final int color;

        public BarPart(long weight, int color) {
            this.weight = Math.max(0L, weight);
            this.color = color;
        }
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint segPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final RectF bounds = new RectF();
    private final RectF segRect = new RectF();
    private final List<BarPart> parts = new ArrayList<>();
    private long totalCapacity = 1L;
    private float animProgress = 1f;
    private ValueAnimator animator;

    public StorageStackedBarView(Context context) {
        super(context);
        init(context);
    }

    public StorageStackedBarView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        trackPaint.setStyle(Paint.Style.FILL);
        trackPaint.setColor(context.getColor(R.color.border_subtle));
        segPaint.setStyle(Paint.Style.FILL);
    }

    public void setSegments(List<BarPart> segments, long totalCapacity, boolean animate) {
        this.parts.clear();
        if (segments != null) {
            for (BarPart p : segments) {
                if (p.weight > 0L) this.parts.add(p);
            }
        }
        this.totalCapacity = Math.max(1L, totalCapacity);

        if (animate && FoldaUiKit.areAnimationsEnabled()) {
            if (animator != null) animator.cancel();
            animProgress = 0f;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(260L);
            animator.setInterpolator(FoldaUiKit.EASE_OUT_QUINT);
            animator.addUpdateListener(a -> {
                animProgress = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        } else {
            animProgress = 1f;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        float radius = h / 2f;
        bounds.set(0f, 0f, w, h);
        clipPath.reset();
        clipPath.addRoundRect(bounds, radius, radius, Path.Direction.CW);

        int save = canvas.save();
        canvas.clipPath(clipPath);
        canvas.drawRect(bounds, trackPaint);

        float gap = 2f * getResources().getDisplayMetrics().density;
        float cursor = 0f;
        for (int i = 0; i < parts.size(); i++) {
            BarPart part = parts.get(i);
            float segW = (float) (w * (part.weight / (double) totalCapacity)) * animProgress;
            if (segW < 1f) continue;
            float drawW = (i < parts.size() - 1) ? Math.max(1f, segW - gap) : segW;
            segPaint.setColor(part.color);
            segRect.set(cursor, 0f, Math.min(w, cursor + drawW), h);
            canvas.drawRect(segRect, segPaint);
            cursor += segW;
            if (cursor >= w) break;
        }
        canvas.restoreToCount(save);
    }
}
