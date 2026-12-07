package com.wuwa.config.manager.ui;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import com.wuwa.config.manager.R;

/** Stacks two sections until the tablet workspace has enough room to show them side by side. */
public final class AdaptiveColumnsLayout extends LinearLayout {
    private final boolean tablet;
    private final int splitMinWidth;
    private final int primaryWidth;
    private final int columnGap;

    public AdaptiveColumnsLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(VERTICAL);
        setBaselineAligned(false);
        tablet = getResources().getBoolean(R.bool.tablet_workspace);
        columnGap = getResources().getDimensionPixelSize(R.dimen.tablet_column_gap);
        TypedArray options = context.obtainStyledAttributes(attrs, R.styleable.AdaptiveColumnsLayout);
        try {
            splitMinWidth = options.getDimensionPixelSize(
                    R.styleable.AdaptiveColumnsLayout_splitMinWidth, Integer.MAX_VALUE);
            primaryWidth = options.getDimensionPixelSize(
                    R.styleable.AdaptiveColumnsLayout_primaryColumnWidth, 0);
        } finally {
            options.recycle();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int available = MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
        boolean split = tablet && getChildCount() == 2
                && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED
                && available >= splitMinWidth;
        int orientation = split ? HORIZONTAL : VERTICAL;
        if (getOrientation() != orientation) {
            setOrientation(orientation);
            LayoutParams primary = (LayoutParams) getChildAt(0).getLayoutParams();
            LayoutParams secondary = (LayoutParams) getChildAt(1).getLayoutParams();
            primary.width = split ? primaryWidth : ViewGroup.LayoutParams.MATCH_PARENT;
            primary.weight = split && primaryWidth == 0 ? 1f : 0f;
            secondary.width = split ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
            secondary.weight = split ? 1f : 0f;
            secondary.setMarginStart(split ? columnGap : 0);
            secondary.resolveLayoutDirection(getLayoutDirection());
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}
