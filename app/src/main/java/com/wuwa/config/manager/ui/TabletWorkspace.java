package com.wuwa.config.manager.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

import com.wuwa.config.manager.R;

/** Centers the navigation and page canvas within a readable maximum width. */
public final class TabletWorkspace extends FrameLayout {
    private final int maximumWidth;

    public TabletWorkspace(Context context, AttributeSet attrs) {
        super(context, attrs);
        maximumWidth = getResources().getDimensionPixelSize(R.dimen.tablet_workspace_max_width);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        if (width > maximumWidth) {
            widthMeasureSpec = MeasureSpec.makeMeasureSpec(
                    maximumWidth, MeasureSpec.getMode(widthMeasureSpec));
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}
