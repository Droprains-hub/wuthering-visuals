package com.wuwa.config.manager.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.CompoundButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.color.MaterialColors;
import com.wuwa.config.manager.R;

/**
 * Aurora-styled switch: a neon gradient track when checked, a glass track with a hairline edge
 * when idle. Built as a real {@link CompoundButton} so checked-state handling, accessibility and
 * {@code setOnCheckedChangeListener} keep working exactly like a Material switch.
 */
public final class NeonSwitchView extends CompoundButton {

    private static final float TRACK_WIDTH_DP = 54f;
    private static final float TRACK_HEIGHT_DP = 30f;
    private static final float THUMB_DP = 22f;
    private static final float INSET_DP = 4f;
    private static final long ANIMATION_MS = 220L;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final float density;
    private final int primaryColor;
    private final int tertiaryColor;
    private final int secondaryColor;
    private final int idleTrackColor;
    private final int idleEdgeColor;
    private final PathInterpolator motion = new PathInterpolator(0.2f, 0f, 0f, 1f);

    private float progress;
    private ValueAnimator animator;

    public NeonSwitchView(@NonNull Context context) {
        this(context, null);
    }

    public NeonSwitchView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, android.R.attr.checkboxStyle);
    }

    public NeonSwitchView(
            @NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        primaryColor = MaterialColors.getColor(
                this, androidx.appcompat.R.attr.colorPrimary, 0xFF6C4CE0);
        secondaryColor = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorSecondary, 0xFF0F9E92);
        tertiaryColor = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorTertiary, 0xFFD1479F);
        int onSurfaceVariant = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF6C678C);
        idleTrackColor = withAlpha(onSurfaceVariant, 0x2E);
        idleEdgeColor = withAlpha(onSurfaceVariant, 0x55);
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(dp(1f));
        edgePaint.setColor(idleEdgeColor);
        setButtonDrawable(null);
        setBackground(null);
        setWillNotDraw(false);
        // The thumb carries a soft drop shadow, which only rasterises on a software layer.
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        progress = isChecked() ? 1f : 0f;
    }

    @Override
    public void setChecked(boolean checked) {
        boolean changed = isChecked() != checked;
        super.setChecked(checked);
        if (changed) animateTo(checked ? 1f : 0f);
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : 0.45f);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // Views are re-inflated with a checked state already applied; paint that state directly
        // instead of replaying an animation on first layout.
        progress = isChecked() ? 1f : 0f;
        invalidate();
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(
                resolveSize(Math.round(dp(TRACK_WIDTH_DP)), widthMeasureSpec),
                resolveSize(Math.round(dp(TRACK_HEIGHT_DP)), heightMeasureSpec));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        float radius = dp(TRACK_HEIGHT_DP) / 2f;
        float width = getWidth();
        float height = getHeight();
        trackRect.set(0f, 0f, width, height);

        trackPaint.setShader(null);
        if (progress > 0f) {
            trackPaint.setShader(new LinearGradient(
                    0f, 0f, width, 0f,
                    new int[] {primaryColor, tertiaryColor, secondaryColor},
                    new float[] {0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            trackPaint.setAlpha(Math.round(255 * progress));
            canvas.drawRoundRect(trackRect, radius, radius, trackPaint);
        }

        if (progress < 1f) {
            // Keep the translucent idle colours intact; Paint alpha fades them out on toggle.
            float fade = 1f - progress;
            trackPaint.setShader(null);
            trackPaint.setColor(idleTrackColor);
            trackPaint.setAlpha(Math.round(0x2E * fade));
            canvas.drawRoundRect(trackRect, radius, radius, trackPaint);
            edgePaint.setAlpha(Math.round(0x55 * fade));
            canvas.drawRoundRect(trackRect, radius, radius, edgePaint);
        }
        trackPaint.setAlpha(255);

        float thumbRadius = dp(THUMB_DP) / 2f;
        float travel = width - dp(INSET_DP) * 2f - dp(THUMB_DP);
        float centerX = dp(INSET_DP) + thumbRadius + travel * progress;
        float centerY = height / 2f;
        thumbPaint.setColor(Color.WHITE);
        thumbPaint.setShadowLayer(dp(2f), 0f, dp(1f),
                withAlpha(0xFF120C26, progress > 0.5f ? 0x40 : 0x24));
        canvas.drawCircle(centerX, centerY, thumbRadius, thumbPaint);
    }

    private void animateTo(float target) {
        if (animator != null) animator.cancel();
        if (!isAttachedToWindow() || getWindowVisibility() != View.VISIBLE) {
            progress = target;
            invalidate();
            return;
        }
        animator = ValueAnimator.ofFloat(progress, target);
        animator.setDuration(ANIMATION_MS);
        animator.setInterpolator(motion);
        animator.addUpdateListener(animation -> {
            progress = (float) animation.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private float dp(float value) {
        return value * density;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }
}
