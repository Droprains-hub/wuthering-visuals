package com.wuwa.config.manager;

import android.app.Application;
import android.content.Context;

import com.google.android.material.color.DynamicColors;
import com.wuwa.config.manager.diagnostics.AppLogger;
import com.wuwa.config.manager.privilege.PrivilegeManager;

public final class WuWaApplication extends Application {

    /** App-scoped privileged shell access shared by every file operation. */
    private PrivilegeManager privilegeManager;

    @Override
    public void onCreate() {
        super.onCreate();
        AppLogger.initialize(this);
        // 默认跟随系统动态取色（Android 12+ 从壁纸取色），低版本自动回落到主题自带配色。
        DynamicColors.applyToActivitiesIfAvailable(this);
    }

    /**
     * Returns the single privileged shell manager for the app. Created lazily and kept for the
     * process lifetime so the activity and the config repository share one Shizuku UserService
     * session instead of binding a second one.
     */
    public PrivilegeManager getPrivilegeManager() {
        if (privilegeManager == null) {
            privilegeManager = new PrivilegeManager(this, false);
        }
        return privilegeManager;
    }

    public static WuWaApplication from(Context context) {
        return (WuWaApplication) context.getApplicationContext();
    }
}
