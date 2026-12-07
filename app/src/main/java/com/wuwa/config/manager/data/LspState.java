package com.wuwa.config.manager.data;

/**
 * LSPosed 接管状态。
 *
 * <p>判定顺序与参考实现一致：优先读 LSPosed 自己的 {@code modules_config.db}
 * （模块启用 + 作用域包含目标包），数据库不可用时退回「payload 是否在游戏进程里跑过」的心跳
 * （{@code wuwa_hook/state.txt} 里的 {@code hooks_ready=1}）。</p>
 */
public final class LspState {
    public enum Reason {
        ACTIVE,
        NO_LSPOSED,
        MODULE_DISABLED,
        NOT_SCOPED,
        NOT_INJECTED,
        UNKNOWN
    }

    public final boolean installed;
    public final boolean enabled;
    public final boolean scoped;
    public final boolean injected;
    /** 是否可用：数据库可读时要求 安装 + 启用 + 作用域；否则要求 安装 + 已注入。 */
    public final boolean active;
    public final Reason reason;

    LspState(boolean installed, boolean enabled, boolean scoped, boolean injected,
            boolean active, Reason reason) {
        this.installed = installed;
        this.enabled = enabled;
        this.scoped = scoped;
        this.injected = injected;
        this.active = active;
        this.reason = reason;
    }

    public static LspState unknown() {
        return new LspState(false, false, false, false, false, Reason.UNKNOWN);
    }

    static LspState fromDatabase(boolean installed, boolean enabled, boolean scoped,
            boolean injected) {
        boolean active = installed && enabled && scoped;
        Reason reason;
        if (active) {
            reason = Reason.ACTIVE;
        } else if (!installed) {
            reason = Reason.NO_LSPOSED;
        } else if (!enabled) {
            reason = Reason.MODULE_DISABLED;
        } else {
            reason = Reason.NOT_SCOPED;
        }
        return new LspState(installed, enabled, scoped, injected, active, reason);
    }

    static LspState fromHeartbeat(boolean installed, boolean injected) {
        boolean active = installed && injected;
        Reason reason = active ? Reason.ACTIVE
                : (installed ? Reason.NOT_INJECTED : Reason.NO_LSPOSED);
        return new LspState(installed, false, false, injected, active, reason);
    }
}
