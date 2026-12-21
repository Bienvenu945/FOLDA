package com.folda.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Interactive vector Donut chart rendered natively on Canvas.
 * Supports animated sweep reveal, touch hit-testing per arc segment,
 * dynamic center KPI readout, and full Light/Dark Obsidian token integration.
 */
public final class StorageDonutView extends View {
    public interface OnSegmentClickListener {
        void onSegmentSelected(SafFileHelper.Category category);
    }

    public static final class Segment {
        public final SafFileHelper.Category category;
        public final String label;
        public final long bytes;
        public final int count;
        public final int color;

        public Segment(SafFileHelper.Category category, String label, long bytes, int count, int color) {
            this.category = category;
            this.label = label;
            this.bytes = Math.max(0L, bytes);
            this.count = Math.max(0, count);
            this.color = color;
        }
    }

    private static final class ArcSlice {
        final Segment segment;
        final float startAngle;
        final float sweepAngle;

        ArcSlice(Segment segment, float startAngle, float sweepAngle) {
            this.segment = segment;
            this.startAngle = startAngle;
            this.sweepAngle = sweepAngle;
        }
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final List<ArcSlice> slices = new ArrayList<>();

    private String defaultCenterTitle = "—";
    private String defaultCenterSub = "";
    private SafFileHelper.Category selectedCategory = null;
    private float animProgress = 1f;
    private ValueAnimator animator;
    private OnSegmentClickListener listener;

    public StorageDonutView(Context context) {
        super(context);
        init(context);
    }

    public StorageDonutView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setColor(context.getColor(R.color.border_subtle));

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.BUTT);

        titlePaint.setTextAlign(Paint.Align.CENTER);
        titlePaint.setColor(context.getColor(R.color.text_primary));
        titlePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        titlePaint.setFontFeatureSettings("tnum");

        subPaint.setTextAlign(Paint.Align.CENTER);
        subPaint.setColor(context.getColor(R.color.text_subtle));
        subPaint.setFontFeatureSettings("tnum");

        setClickable(true);
    }

    public void setOnSegmentClickListener(OnSegmentClickListener listener) {
        this.listener = listener;
    }

    public void setData(List<Segment> segments, String centerTitle, String centerSub, boolean animate) {
        this.defaultCenterTitle = centerTitle == null ? "—" : centerTitle;
        this.defaultCenterSub = centerSub == null ? "" : centerSub;
        this.slices.clear();

        long total = 0L;
        int nonZero = 0;
        for (Segment s : segments) {
            if (s.bytes > 0L) {
                total += s.bytes;
                nonZero++;
            }
        }
        if (total > 0L && nonZero > 0) {
            float gap = nonZero > 1 ? 2.4f : 0f;
            float available = 360f - (gap * nonZero);
            float cursor = -90f;
            for (Segment s : segments) {
                if (s.bytes <= 0L) continue;
                float sweep = Math.max(2.5f, (float) (s.bytes * (double) available / total));
                slices.add(new ArcSlice(s, cursor, sweep));
                cursor += sweep + gap;
            }
        }

        if (animate && FoldaUiKit.areAnimationsEnabled()) {
            if (animator != null) animator.cancel();
            animProgress = 0f;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(280L);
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

    public void setSelectedCategory(SafFileHelper.Category category) {
        this.selectedCategory = category;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        float density = getResources().getDisplayMetrics().density;
        float strokeBase = 20f * density;
        float strokeHighlight = 25f * density;
        float pad = strokeHighlight / 2f + 4f * density;
        float side = Math.min(w, h) - pad * 2f;
        if (side <= 20f) return;

        float cx = w / 2f;
        float cy = h / 2f;
        float r = side / 2f;
        oval.set(cx - r, cy - r, cx + r, cy + r);

        trackPaint.setStrokeWidth(strokeBase);
        canvas.drawArc(oval, 0f, 360f, false, trackPaint);

        ArcSlice activeSlice = null;
        for (ArcSlice slice : slices) {
            boolean isSelected = selectedCategory != null && selectedCategory == slice.segment.category;
            if (isSelected) activeSlice = slice;

            float sweep = slice.sweepAngle * animProgress;
            if (sweep <= 0.2f) continue;

            arcPaint.setColor(slice.segment.color);
            if (selectedCategory == null) {
                arcPaint.setAlpha(255);
                arcPaint.setStrokeWidth(strokeBase);
            } else if (isSelected) {
                arcPaint.setAlpha(255);
                arcPaint.setStrokeWidth(strokeHighlight);
            } else {
                arcPaint.setAlpha(90);
                arcPaint.setStrokeWidth(strokeBase * 0.9f);
            }
            canvas.drawArc(oval, slice.startAngle, sweep, false, arcPaint);
        }

        String mainText = defaultCenterTitle;
        String subText = defaultCenterSub;
        if (activeSlice != null) {
            mainText = SafFileHelper.formatBytes(activeSlice.segment.bytes);
            subText = activeSlice.segment.label + " (" + activeSlice.segment.count + ")";
        }

        titlePaint.setTextSize(17f * density);
        subPaint.setTextSize(11f * density);
        float titleY = cy - (subText.isEmpty() ? 0f : 4f * density)
                - ((titlePaint.descent() + titlePaint.ascent()) / 2f);
        canvas.drawText(mainText, cx, titleY, titlePaint);
        if (!subText.isEmpty()) {
            float subY = cy + 14f * density - ((subPaint.descent() + subPaint.ascent()) / 2f);
            canvas.drawText(subText, cx, subY, subPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP && !slices.isEmpty()) {
            float w = getWidth();
            float h = getHeight();
            float cx = w / 2f;
            float cy = h / 2f;
            float dx = event.getX() - cx;
            float dy = event.getY() - cy;
            float dist = (float) Math.hypot(dx, dy);
            float density = getResources().getDisplayMetrics().density;
            float r = (Math.min(w, h) - 34f * density) / 2f;

            if (dist >= r * 0.52f && dist <= r * 1.25f) {
                double deg = Math.toDegrees(Math.atan2(dy, dx)); // -180..180, 0 at right
                // Normalize relative to -90 top clockwise [0..360)
                double norm = (deg + 90.0 + 360.0) % 360.0;
                for (ArcSlice slice : slices) {
                    double startNorm = (slice.startAngle + 90.0 + 360.0) % 360.0;
                    if (norm >= startNorm && norm <= startNorm + slice.sweepAngle) {
                        FoldaUiKit.hapticTap(this);
                        SafFileHelper.Category next = selectedCategory == slice.segment.category
                                ? null : slice.segment.category;
                        setSelectedCategory(next);
                        if (listener != null) listener.onSegmentSelected(next);
                        performClick();
                        return true;
                    }
                }
            } else if (dist < r * 0.52f && selectedCategory != null) {
                FoldaUiKit.hapticTap(this);
                setSelectedCategory(null);
                if (listener != null) listener.onSegmentSelected(null);
                performClick();
                return true;
            }
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
