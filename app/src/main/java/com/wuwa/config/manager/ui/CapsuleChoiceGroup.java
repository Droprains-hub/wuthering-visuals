package com.wuwa.config.manager.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.Checkable;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Single-selection capsule row. Unlike {@code MaterialButtonToggleGroup} it keeps every child's
 * own background shape intact, so a checked capsule stays a full pill instead of inheriting the
 * group's joined-segment corners.
 */
public final class CapsuleChoiceGroup extends LinearLayout {

    /** Mirrors the listener signature the controllers already use for toggle groups. */
    public interface OnCapsuleCheckedListener {
        void onCapsuleChecked(CapsuleChoiceGroup group, int checkedId, boolean isChecked);
    }

    private final List<OnCapsuleCheckedListener> listeners = new ArrayList<>();
    private int checkedId = View.NO_ID;
    private boolean binding;

    public CapsuleChoiceGroup(@NonNull Context context) {
        this(context, null);
    }

    public CapsuleChoiceGroup(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CapsuleChoiceGroup(
            @NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setOrientation(HORIZONTAL);
        setGravity(android.view.Gravity.CENTER_VERTICAL);
    }

    @Override
    public void addView(View child, int index, android.view.ViewGroup.LayoutParams params) {
        super.addView(child, index, params);
        if (child instanceof Checkable && child.isClickable()) {
            child.setOnClickListener(view -> check(view.getId()));
        }
    }

    public void addOnCapsuleCheckedListener(OnCapsuleCheckedListener listener) {
        if (listener != null) listeners.add(listener);
    }

    public void clearOnCapsuleCheckedListeners() {
        listeners.clear();
    }

    public int getCheckedId() {
        return checkedId;
    }

    /** Checks the capsule with {@code id}; ignores ids that are not part of this row. */
    public void check(int id) {
        if (id == checkedId) return;
        View target = findViewById(id);
        if (!(target instanceof Checkable) || !target.isEnabled()) return;
        binding = true;
        for (int index = 0; index < getChildCount(); index++) {
            View child = getChildAt(index);
            if (child instanceof Checkable) {
                ((Checkable) child).setChecked(child.getId() == id);
            }
        }
        checkedId = id;
        binding = false;
        for (OnCapsuleCheckedListener listener : new ArrayList<>(listeners)) {
            listener.onCapsuleChecked(this, id, true);
        }
    }

    /** Clears the current selection without notifying listeners. */
    public void clearCheck() {
        binding = true;
        for (int index = 0; index < getChildCount(); index++) {
            View child = getChildAt(index);
            if (child instanceof Checkable) ((Checkable) child).setChecked(false);
        }
        checkedId = View.NO_ID;
        binding = false;
    }

    boolean isBinding() {
        return binding;
    }
}
