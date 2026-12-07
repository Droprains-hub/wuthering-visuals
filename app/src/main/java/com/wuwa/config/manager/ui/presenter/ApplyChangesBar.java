package com.wuwa.config.manager.ui.presenter;

import android.app.Activity;
import android.view.View;

import com.google.android.material.button.MaterialButton;
import com.wuwa.config.manager.R;

/**
 * 旧版顶部的「应用修改 / 放弃」浮条。
 *
 * <p>从 MainActivity 抽出，Activity 只需要在数量变化时调用 {@link #update(int)}。</p>
 */
public final class ApplyChangesBar {

    public interface Controller {
        void applyPending();

        void discardPending();
    }

    private final Activity activity;
    private final View row;
    private final MaterialButton applyButton;

    public ApplyChangesBar(Activity activity) {
        this.activity = activity;
        this.row = activity.findViewById(R.id.apply_changes_row);
        this.applyButton = activity.findViewById(R.id.apply_changes_button);
    }

    public void bind(Controller controller) {
        if (applyButton != null) {
            applyButton.setOnClickListener(view -> controller.applyPending());
        }
        View discard = activity.findViewById(R.id.apply_changes_discard);
        if (discard != null) {
            discard.setOnClickListener(view -> controller.discardPending());
        }
    }

    public void update(int count) {
        if (row == null) return;
        // 当前的“确认修改”使用配置页底部按钮。
        row.setVisibility(View.GONE);
    }
}
