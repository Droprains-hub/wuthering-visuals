package com.wuwa.config.manager.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.text.Layout;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatTextView;

import com.google.android.material.color.MaterialColors;
import com.wuwa.config.manager.R;

/**
 * Page title painted with the aurora gradient instead of a flat colour. The shader spans the
 * measured text width so short CJK titles still sweep through the full palette.
 */
public final class AuroraTitleView extends AppCompatTextView {

    private final int[] gradientColors = new int[3];
    private final boolean gradientEnabled;
    private Shader shader;
    private float shaderWidth = -1f;

    public AuroraTitleView(@NonNull Context context) {
        this(context, null);
    }

    public AuroraTitleView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, android.R.attr.textViewStyle);
    }

    public AuroraTitleView(
            @NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        gradientColors[0] = MaterialColors.getColor(
                this, androidx.appcompat.R.attr.colorPrimary, 0xFF6C4CE0);
        gradientColors[1] = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorSecondary, 0xFF0F9E92);
        gradientColors[2] = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorTertiary, 0xFFD1479F);
        android.util.TypedValue enabled = new android.util.TypedValue();
        gradientEnabled = context.getTheme().resolveAttribute(
                R.attr.wuwaGradientTitle, enabled, true) && enabled.data != 0;
    }

    @Override
    public void setText(CharSequence text, BufferType type) {
        super.setText(text, type);
        shader = null;
        invalidate();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        applyGradient();
        super.onDraw(canvas);
    }

    private void applyGradient() {
        if (!gradientEnabled) {
            getPaint().setShader(null);
            return;
        }
        float width = measuredTextWidth();
        if (width <= 0f) {
            getPaint().setShader(null);
            return;
        }
        if (shader == null || Math.abs(width - shaderWidth) > 0.5f) {
            float start = getPaddingLeft();
            shader = new LinearGradient(
                    start, 0f, start + width, 0f,
                    gradientColors, null, Shader.TileMode.CLAMP);
            shaderWidth = width;
        }
        getPaint().setShader(shader);
    }

    private float measuredTextWidth() {
        Layout layout = getLayout();
        if (layout != null && layout.getLineCount() > 0) {
            float widest = 0f;
            for (int line = 0; line < layout.getLineCount(); line++) {
                widest = Math.max(widest, layout.getLineWidth(line));
            }
            return widest;
        }
        CharSequence text = getText();
        return text == null ? 0f : getPaint().measureText(text.toString());
    }
}
