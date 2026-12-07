package com.wuwa.config.manager.ui.presenter;

import android.app.Activity;
import android.view.View;
import android.widget.TextView;

import com.wuwa.config.manager.R;
import com.wuwa.config.manager.data.LspState;

/**
 * 配置页 Root 方案的状态区：LSPosed 横幅 + 控件可交互性。
 *
 * <p>规则集中在这里，避免和 Activity 的其它逻辑混在一起：
 * 开关本身只要 Root + LSPosed 就绪就能点；参数必须开关已启用才可编辑。</p>
 */
public final class ConfigStatusPresenter {

    /** 由 Activity 提供，用来真正切换两个 Controller 的可用性。 */
    public interface Gating {
        void apply(boolean canToggle, boolean detailsReady);
    }

    private final Activity activity;
    private final TextView banner;
    private final Gating gating;

    public ConfigStatusPresenter(Activity activity, TextView banner, Gating gating) {
        this.activity = activity;
        this.banner = banner;
        this.gating = gating;
    }

    /**
     * @param rootGranted Root 是否可用
     * @param lspActive   LSPosed 是否已接管
     * @param state       LSPosed 探测结果（用于区分未安装/未启用/未勾选作用域）
     * @param hookEnabled Root 方案总开关是否打开
     */
    public void render(boolean rootGranted, boolean lspActive, LspState state,
            boolean hookEnabled) {
        boolean canToggle = rootGranted && lspActive;
        boolean ready = canToggle && hookEnabled;

        if (banner != null) {
            // 未启用 Root 方案时不展示 LSPosed 横幅，避免误以为注入正在生效。
            banner.setVisibility(hookEnabled ? View.VISIBLE : View.GONE);
            if (hookEnabled) {
                renderBannerText(rootGranted, lspActive, state);
            }
        }
        if (gating != null) gating.apply(canToggle, ready);
    }

    private void renderBannerText(boolean rootGranted, boolean lspActive, LspState state) {
        int text;
        boolean error;
        if (!rootGranted) {
            text = R.string.permission_root_missing;
            error = true;
        } else if (lspActive) {
            text = R.string.lsp_banner_active;
            error = false;
        } else {
            LspState.Reason reason = state == null ? LspState.Reason.UNKNOWN : state.reason;
            switch (reason) {
                case NO_LSPOSED:
                    text = R.string.lsp_banner_no_lsposed;
                    break;
                case MODULE_DISABLED:
                    text = R.string.lsp_banner_disabled;
                    break;
                case NOT_SCOPED:
                    text = R.string.lsp_banner_not_scoped;
                    break;
                default:
                    text = R.string.lsp_banner_not_injected;
                    break;
            }
            error = true;
        }
        banner.setText(text);
        banner.setTextColor(activity.getColor(error ? R.color.wuwa_error : R.color.wuwa_success));
        banner.setBackgroundResource(error ? R.drawable.bg_warning_card : R.drawable.bg_ok_card);
    }
}
