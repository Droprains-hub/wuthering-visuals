package com.wuwa.config.manager.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.color.MaterialColors;
import com.wuwa.config.manager.R;

/**
 * 画质滑块：圆角轨道 + 主色填充 + 竖直细条滑块 + 默认刻度 + 推荐标记。
 *
 * <p>排版：顶部一行「推荐」标记（画在推荐值对应的位置），中间轨道，下方第一行两端写最小/最大，
 * 第二行单独写「默认 2.0×」，避免文字和数字挤在同一行互相压住。</p>
 */
public final class TierSliderView extends View {

    public interface Listener {
        void onValueChanged(float value);

        void onValueCommitted(float value);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint recommendPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private float min = 0f;
    private float max = 1f;
    private float step = 0.1f;
    private float value = 0f;
    private float defaultValue = Float.NaN;
    private float recommended = Float.NaN;
    private Listener listener;
    private float dragStartX;
    private float dragStartValue;
    private boolean draggingThumb;

    private String labelMin = "";
    private String labelDefault = "";
    private String labelMax = "";
    private String labelRecommended = "";

    private final float density;

    public TierSliderView(Context context) {
        this(context, null);
    }

    public TierSliderView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        int onSurfaceVariant = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF44474E);
        int primary = ContextCompat.getColor(context, R.color.wuwa_primary);
        trackPaint.setColor(withAlpha(onSurfaceVariant, 0x33));
        fillPaint.setColor(primary);
        thumbPaint.setColor(primary);
        markerPaint.setColor(withAlpha(onSurfaceVariant, 0x99));
        labelPaint.setColor(onSurfaceVariant);
        labelPaint.setTextSize(11f * density);
        recommendPaint.setColor(primary);
        recommendPaint.setTextSize(10f * density);
        recommendPaint.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
        setFocusable(true);
    }

    public void configure(float min, float max, float step, float defaultValue,
            float recommended) {
        this.min = min;
        this.max = max;
        this.step = step <= 0f ? 0.01f : step;
        this.defaultValue = defaultValue;
        this.recommended = recommended;
        invalidate();
    }

    public void setLabels(String minLabel, String defaultLabel, String maxLabel,
            String recommendedLabel) {
        labelMin = minLabel == null ? "" : minLabel;
        labelDefault = defaultLabel == null ? "" : defaultLabel;
        labelMax = maxLabel == null ? "" : maxLabel;
        labelRecommended = recommendedLabel == null ? "" : recommendedLabel;
        invalidate();
    }

    public void setValue(float newValue) {
        float clamped = Math.max(min, Math.min(max, newValue));
        if (Math.abs(clamped - value) < 1e-4) return;
        value = clamped;
        invalidate();
    }

    public float getValue() {
        return value;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(Math.round(240 * density), widthMeasureSpec);
        // 推荐一行 + 轨道 + 数字行 + 默认值行
        int height = resolveSize(Math.round(98 * density), heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    private float inset() {
        return 12f * density;
    }

    private float trackCenterY() {
        return getHeight() * 0.36f;
    }

    private float trackLeft() {
        return inset();
    }

    private float trackRight() {
        return getWidth() - inset();
    }

    private float xForValue(float target) {
        float ratio = (target - min) / (max - min);
        ratio = Math.max(0f, Math.min(1f, ratio));
        return trackLeft() + (trackRight() - trackLeft()) * ratio;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        float centerY = trackCenterY();
        float trackHeight = 6f * density;
        float radius = trackHeight / 2f;
        float left = trackLeft();
        float right = trackRight();

        // 推荐标记：轨道上方一行小字 + 一条短刻度线
        if (!Float.isNaN(recommended)) {
            float recommendX = xForValue(recommended);
            canvas.drawText(labelRecommended, recommendX, centerY - 16f * density, recommendPaint);
            rect.set(recommendX - 1f * density, centerY - 11f * density,
                    recommendX + 1f * density, centerY - 5f * density);
            canvas.drawRoundRect(rect, density, density, recommendPaint);
        }

        rect.set(left, centerY - radius, right, centerY + radius);
        canvas.drawRoundRect(rect, radius, radius, trackPaint);

        float x = xForValue(value);
        rect.set(left, centerY - radius, x, centerY + radius);
        canvas.drawRoundRect(rect, radius, radius, fillPaint);

        if (!Float.isNaN(defaultValue)) {
            float defaultX = xForValue(defaultValue);
            rect.set(defaultX - 1f * density, centerY - 7f * density,
                    defaultX + 1f * density, centerY + 7f * density);
            canvas.drawRoundRect(rect, density, density, markerPaint);
        }

        float thumbHalf = 14f * density;
        float thumbWidth = 4f * density;
        rect.set(x - thumbWidth / 2f, centerY - thumbHalf,
                x + thumbWidth / 2f, centerY + thumbHalf);
        canvas.drawRoundRect(rect, thumbWidth / 2f, thumbWidth / 2f, thumbPaint);

        // 第一行数字：左右两端
        float numberY = getHeight() - 24f * density;
        labelPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(labelMin, left, numberY, labelPaint);
        labelPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(labelMax, right, numberY, labelPaint);

        // 第二行：默认值文字，单独一行，避免与数字互相压住
        if (!labelDefault.isEmpty()) {
            labelPaint.setTextAlign(Paint.Align.CENTER);
            float defaultX = Float.isNaN(defaultValue)
                    ? (left + right) / 2f : xForValue(defaultValue);
            float half = labelPaint.measureText(labelDefault) / 2f;
            float clampedX = Math.max(left + half, Math.min(right - half, defaultX));
            canvas.drawText(labelDefault, clampedX, getHeight() - 5f * density, labelPaint);
        }
    }

    @Override
    public boolean onTouchEvent(@NonNull MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                dragStartX = event.getX();
                dragStartValue = value;
                draggingThumb = Math.abs(event.getX() - xForValue(value)) < 28f * density;
                if (!draggingThumb) {
                    setValueFromTouch(event.getX());
                    dragStartX = event.getX();
                    dragStartValue = value;
                }
                return true;
            case MotionEvent.ACTION_MOVE: {
                float trackWidth = Math.max(1f, trackRight() - trackLeft());
                float delta = (event.getX() - dragStartX) / trackWidth * 0.85f;
                applyRawValue(dragStartValue + delta * (max - min));
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                if (listener != null) listener.onValueCommitted(value);
                performClick();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    private void applyRawValue(float raw) {
        float snapped = Math.round(raw / step) * step;
        snapped = Math.max(min, Math.min(max, snapped));
        if (Math.abs(snapped - value) < 1e-4) return;
        value = snapped;
        invalidate();
        if (listener != null) listener.onValueChanged(value);
    }

    private void setValueFromTouch(float touchX) {
        float width = Math.max(1f, trackRight() - trackLeft());
        float ratio = Math.max(0f, Math.min(1f, (touchX - trackLeft()) / width));
        applyRawValue(min + (max - min) * ratio);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }
}
