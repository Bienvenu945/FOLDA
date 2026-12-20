package com.folda.launcher;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/** Lightweight CSS-equivalent max-width container for balanced tablet/foldable layouts. */
public final class MaxWidthLinearLayout extends LinearLayout {
    private int maxWidthPx;

    public MaxWidthLinearLayout(Context context) {
        this(context, null);
    }

    public MaxWidthLinearLayout(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public MaxWidthLinearLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        if (attrs != null) {
            TypedArray ta = context.obtainStyledAttributes(attrs, new int[]{android.R.attr.maxWidth});
            maxWidthPx = ta.getDimensionPixelSize(0, 0);
            ta.recycle();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (maxWidthPx > 0) {
            int measuredWidth = MeasureSpec.getSize(widthMeasureSpec);
            int mode = MeasureSpec.getMode(widthMeasureSpec);
            if (measuredWidth > maxWidthPx) {
                widthMeasureSpec = MeasureSpec.makeMeasureSpec(
                        maxWidthPx,
                        mode == MeasureSpec.UNSPECIFIED ? MeasureSpec.AT_MOST : mode);
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}
