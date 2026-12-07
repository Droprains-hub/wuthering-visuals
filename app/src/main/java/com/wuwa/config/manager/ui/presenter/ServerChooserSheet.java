package com.wuwa.config.manager.ui.presenter;

import android.app.Activity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.snackbar.Snackbar;
import com.wuwa.config.manager.R;
import com.wuwa.config.manager.model.GameServer;

import java.util.List;

/** 区服选择底部弹层：行渲染与点击逻辑，从 MainActivity 抽出。 */
public final class ServerChooserSheet {

    public interface Host {
        boolean isInstalled(GameServer server);

        GameServer selected();

        String displayName(GameServer server);

        void onSelected(GameServer server);

        /** 安装状态文案配色 + 胶囊背景，由 Activity 统一处理主题色。 */
        void styleStatus(TextView status, boolean installed);

        /** 弹层显示后的收尾（滚动高度上限、入场动画）。 */
        void afterShow(BottomSheetDialog dialog, View content, LinearLayout list);
    }

    private final Activity activity;
    private final Host host;

    public ServerChooserSheet(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void show() {
        View content = activity.getLayoutInflater().inflate(
                R.layout.dialog_server_chooser, null, false);
        BottomSheetDialog dialog = new BottomSheetDialog(activity);
        dialog.setContentView(content);
        LinearLayout list = content.findViewById(R.id.server_list_container);

        for (GameServer server : GameServer.values()) {
            boolean installed = host.isInstalled(server);
            View row = activity.getLayoutInflater()
                    .inflate(R.layout.item_server, list, false);
            ((TextView) row.findViewById(R.id.server_item_name))
                    .setText(host.displayName(server));
            ((TextView) row.findViewById(R.id.server_item_version))
                    .setText(server.getPackageName());
            TextView status = row.findViewById(R.id.server_item_status);
            status.setText(installed
                    ? R.string.server_installed : R.string.server_not_installed);
            host.styleStatus(status, installed);
            ImageView selectedIcon = row.findViewById(R.id.server_item_selected_icon);
            boolean selected = installed && server == host.selected();
            row.setSelected(selected);
            selectedIcon.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
            row.setAlpha(installed ? 1f : 0.55f);
            row.setOnClickListener(view -> {
                if (!host.isInstalled(server)) {
                    Snackbar.make(content,
                            activity.getString(R.string.server_not_installed_message,
                                    host.displayName(server)),
                            Snackbar.LENGTH_SHORT).show();
                    return;
                }
                host.onSelected(server);
                dialog.dismiss();
            });
            list.addView(row);
        }

        dialog.show();
        View sheet = dialog.findViewById(
                com.google.android.material.R.id.design_bottom_sheet);
        if (sheet != null) {
            BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(sheet);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            behavior.setSkipCollapsed(true);
            behavior.setDraggable(true);
        }
        host.afterShow(dialog, content, list);
    }
}
