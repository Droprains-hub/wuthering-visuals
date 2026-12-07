package com.wuwa.config.manager.ui.controller;

import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.view.LayoutInflater;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.color.MaterialColors;
import com.wuwa.config.manager.R;
import com.wuwa.config.manager.ui.TierSliderView;
import com.wuwa.config.manager.data.ConfigRepository;
import com.wuwa.config.manager.data.OperationException;
import com.wuwa.config.manager.data.QualityParameterStore;
import com.wuwa.config.manager.diagnostics.AppLogger;
import com.wuwa.config.manager.model.GameServer;
import com.wuwa.config.manager.model.QualityParameter;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/**
 * Root 方案的档位化画质设置。
 *
 * <p>每行是一个画质概念（阴影质量 / 反射质量 / 渲染距离 / 超采样 …），展开后在行下方内联列出
 * 「低 / 中 / 高 / 极致 / 极限」等档位；选档即把该档位对应的整组 CVar 写入 params.txt，
 * 不再逐颗 CVar 调参。</p>
 */
public final class QualityParameterController {
    public interface Host {
        GameServer selectedServer();

        boolean isInstalled(GameServer server);

        boolean isBusy();

        void showError(String message);

        /** 未应用的改动数量变化（0 = 没有待应用项）。 */
        void onPendingChanged(int count);
    }

    private static final PathInterpolator MOTION = new PathInterpolator(0.2f, 0f, 0f, 1f);

    private final AppCompatActivity activity;
    private final ConfigRepository repository;
    private final ExecutorService worker;
    private final Handler mainHandler;
    private final QualityParameterStore store;
    private final Host host;

    private LinearLayout container;
    private final Map<String, TextView> valueViews = new LinkedHashMap<>();
    private final Map<String, View> headerViews = new LinkedHashMap<>();
    private final Map<String, View> chevronViews = new LinkedHashMap<>();
    private final Map<String, LinearLayout> optionViews = new LinkedHashMap<>();
    private LinearLayout performanceContainer;
    private final java.util.Map<String, String> appliedValues = new LinkedHashMap<>();
    private final java.util.Map<String, String> pendingValues = new LinkedHashMap<>();
    /** 本次「关闭」操作显式删除的 CVar；保存时从基线里移除，而不是把整份基线丢掉。 */
    private final Set<String> removedCvars = new LinkedHashSet<>();
    private String expandedKey;
    private boolean destroyed;
    private boolean editable = true;
    private volatile String writtenSignature;
    private volatile boolean writeInFlight;
    private boolean unavailableOverridesCleanupScheduled;

    public QualityParameterController(
            AppCompatActivity activity,
            ConfigRepository repository,
            ExecutorService worker,
            Handler mainHandler,
            QualityParameterStore store,
            Host host) {
        this.activity = activity;
        this.repository = repository;
        this.worker = worker;
        this.mainHandler = mainHandler;
        this.store = store;
        this.host = host;
    }

    /** 构建分组卡片：每个分组一张卡，行之间一条细分隔线（对齐参考设计的 SectionHeader + Card）。 */
    public void bind(LinearLayout root) {
        bind(root, null);
    }

    /** performanceContainer 非空时，「性能」组的行会直接追加到帧率卡里，避免两张卡割裂。 */
    public void bind(LinearLayout root, LinearLayout performanceContainer) {
        container = root;
        this.performanceContainer = performanceContainer;
        if (container == null) return;
        container.removeAllViews();
        valueViews.clear();
        headerViews.clear();
        chevronViews.clear();
        optionViews.clear();
        expandedKey = null;
        LayoutInflater inflater = activity.getLayoutInflater();
        QualityParameter.Group currentGroup = null;
        LinearLayout card = null;
        for (QualityParameter.Entry entry : QualityParameter.ENTRIES) {
            if (entry.group != currentGroup) {
                if (card != null && card != performanceContainer) container.addView(card);
                currentGroup = entry.group;
                if (currentGroup == QualityParameter.Group.PERFORMANCE
                        && performanceContainer != null) {
                    // 行直接追加进帧率卡，共用一张卡。
                    card = performanceContainer;
                } else {
                    container.addView(buildGroupHeader(currentGroup));
                    card = buildCard();
                }
            } else if (card != null) {
                card.addView(buildDivider());
            }
            if (card == null) continue;
            View row = inflater.inflate(R.layout.item_param_row, card, false);
            TextView label = row.findViewById(R.id.param_row_label);
            TextView value = row.findViewById(R.id.param_row_value);
            LinearLayout options = row.findViewById(R.id.param_row_options);
            View header = row.findViewById(R.id.param_row_header);
            View chevron = row.findViewById(R.id.param_row_chevron);
            String labelText = activity.getString(entry.labelRes);
            label.setText(labelText);
            if (entry.isExperimental()) {
                header.setClickable(false);
                header.setFocusable(false);
                header.setEnabled(false);
                label.setTextColor(activity.getColor(R.color.wuwa_on_surface_variant));
                value.setVisibility(View.GONE);
                chevron.setVisibility(View.GONE);
            } else {
                header.setOnClickListener(view -> toggle(entry));
                com.wuwa.config.manager.ui.MotionExtras.attachPressScale(header);
            }
            card.addView(row);
            if ("perf_frame_interpolation".equals(entry.key)) {
                card.addView(buildInlineHint(R.string.frame_interpolation_hint));
            }
            valueViews.put(entry.key, value);
            headerViews.put(entry.key, header);
            chevronViews.put(entry.key, chevron);
            optionViews.put(entry.key, options);
        }
        if (card != null && card != performanceContainer) container.addView(card);
        refresh();
    }

    /** 分组卡片：主题卡片底 + 18dp 内边距。 */
    private LinearLayout buildCard() {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        android.util.TypedValue value = new android.util.TypedValue();
        if (activity.getTheme().resolveAttribute(
                R.attr.wuwaCardBg, value, true) && value.resourceId != 0) {
            card.setBackgroundResource(value.resourceId);
        }
        card.setPadding(dp(16), dp(2), dp(16), dp(6));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        card.setLayoutParams(params);
        return card;
    }

    /** 行内红色提示（例如插帧的「部分设备无效」）。 */
    private View buildInlineHint(int textRes) {
        TextView hint = new TextView(activity);
        hint.setText(textRes);
        hint.setTextSize(11f);
        hint.setLineSpacing(dp(2), 1f);
        hint.setTextColor(activity.getColor(R.color.wuwa_error));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        hint.setLayoutParams(params);
        return hint;
    }

    private View buildDivider() {
        View divider = new View(activity);
        divider.setBackgroundColor(activity.getColor(R.color.wuwa_hairline));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        divider.setLayoutParams(params);
        return divider;
    }

    /** 重新读取当前区服的参数值并刷新右侧档位文字。 */
    public void refresh() {
        if (container == null) return;
        GameServer server = host.selectedServer();
        Map<String, String> applied = sanitize(server, false);
        // 删除某个功能后，把旧 params.txt 里残留的 CVar 也清掉；否则删了行仍会生效。
        if (server != null) {
            Map<String, String> stored = store.load(server);
            if (!stored.equals(applied)) {
                store.save(server, applied);
                ensureWritten(server, applied);
            }
        }
        if (!applied.equals(appliedValues) || pendingValues.isEmpty()) {
            appliedValues.clear();
            appliedValues.putAll(applied);
            if (!hasPending()) {
                pendingValues.clear();
                pendingValues.putAll(applied);
                removedCvars.clear();
            }
        }
        Map<String, String> values = pendingValues;
        boolean enabled = editable && server != null && host.isInstalled(server) && !host.isBusy();
        for (QualityParameter.Entry entry : QualityParameter.ENTRIES) {
            TextView value = valueViews.get(entry.key);
            View header = headerViews.get(entry.key);
            if (value == null || header == null) continue;
            if (entry.isExperimental()) {
                header.setAlpha(0.55f);
                continue;
            }
            if (entry.isSlider()) {
                float current = entry.sliderValue(values);
                value.setText(entry.slider.label(current));
                boolean custom = Math.abs(current - entry.slider.defaultValue) > 1e-3;
                value.setTextColor(activity.getColor(custom
                        ? R.color.wuwa_primary : R.color.wuwa_on_surface_variant));
            } else {
                int tier = entry.tierOf(values);
                value.setText(tier >= 0 ? entry.labelOf(tier)
                        : activity.getString(R.string.param_off));
                value.setTextColor(activity.getColor(tier >= 0
                        ? R.color.wuwa_primary : R.color.wuwa_on_surface_variant));
            }
            header.setEnabled(enabled);
            header.setAlpha(enabled ? 1f : 0.5f);
        }
        if (expandedKey != null) renderOptions(QualityParameter.find(expandedKey), values);
    }

    /** 是否有未应用的改动。 */
    public boolean hasPending() {
        return !pendingValues.equals(appliedValues);
    }

    /** 待应用的行数（按行统计，不是 CVar 数）。 */
    public int pendingCount() {
        int count = 0;
        for (QualityParameter.Entry entry : QualityParameter.ENTRIES) {
            if (entry.isExperimental()) continue;
            if (entry.isSlider()) {
                float current = entry.sliderValue(pendingValues);
                float applied = entry.sliderValue(appliedValues);
                if (Math.abs(current - applied) > 1e-3) count++;
            } else if (entry.tierOf(pendingValues) != entry.tierOf(appliedValues)) {
                count++;
            }
        }
        return count;
    }

    /** 应用全部改动：写盘 + 落库。 */
    public void applyPending() {
        GameServer server = host.selectedServer();
        if (server == null) return;
        // 以 store 里的完整基线为准，再叠加本次改动；否则 pendingValues 只包含当前行，
        // 保存时会把其它行的 CVar 整段丢掉（开启插帧后渲染参数消失就是这个原因）。
        Map<String, String> snapshot = new LinkedHashMap<>(sanitize(server, false));
        snapshot.putAll(pendingValues);
        for (String cvar : removedCvars) snapshot.remove(cvar);
        snapshot.keySet().removeIf(QualityParameter::isExperimentalOverride);
        String precisionKey = "r.MobileContentScaleFactor";
        String precisionValue = snapshot.get(precisionKey);
        boolean precisionChanged = !Objects.equals(appliedValues.get(precisionKey),
                precisionValue);
        store.save(server, snapshot);
        ensureWritten(server, snapshot);
        // 只有确认后才置 confirmed=1；payload 启动时先看这个文件。
        worker.execute(() -> {
            try {
                repository.writeQualityActiveConfig(server, snapshot);
                // 只有“强制启用插帧/强制启用Vulkan”至少一个为开启时，才让游戏设置显示这两行。
                QualityParameter.Entry interpolation =
                        QualityParameter.find("perf_frame_interpolation");
                QualityParameter.Entry vulkan = QualityParameter.find("perf_vulkan");
                boolean showUi = (interpolation != null && interpolation.tierOf(snapshot) >= 0)
                        || (vulkan != null && vulkan.tierOf(snapshot) >= 0);
                repository.setGameUiSpoofEnabled(server, showUi);

                if (precisionChanged) repository.writeRootRenderScale(server, precisionValue);
            } catch (Exception error) {
                AppLogger.warn("QualityParams", "写入确认状态失败：" + safeMessage(error));
            }
        });
        appliedValues.clear();
        appliedValues.putAll(snapshot);
        pendingValues.clear();
        pendingValues.putAll(snapshot);
        removedCvars.clear();
        notifyPending();
        refresh();
    }

    /** “清除修改”后清空参数与偏好，并把 params.txt 写成空文件。 */
    public void clearAll() {
        GameServer server = host.selectedServer();
        appliedValues.clear();
        pendingValues.clear();
        removedCvars.clear();
        if (server != null) {
            store.clear(server);
            worker.execute(() -> {
                try {
                    repository.clearQualityActiveConfig(server);
                    repository.setGameUiSpoofEnabled(server, false);
                } catch (Exception error) {
                    AppLogger.warn("QualityParams", "清除确认状态失败：" + safeMessage(error));
                }
            });
            ensureWritten(server, java.util.Collections.emptyMap());
        }
        notifyPending();
        refresh();
    }

    /** 放弃未应用的改动。 */
    public void discardPending() {
        pendingValues.clear();
        pendingValues.putAll(appliedValues);
        removedCvars.clear();
        notifyPending();
        refresh();
    }

    private void notifyPending() {
        if (host != null) host.onPendingChanged(pendingCount());
    }

    public void destroy() {
        destroyed = true;
    }

    /** LSPosed / Root 未就绪时整页参数置灰。 */
    public void setEditable(boolean editable) {
        this.editable = editable;
        refresh();
    }

    public void onRootAvailable() {
        if (unavailableOverridesCleanupScheduled) return;
        unavailableOverridesCleanupScheduled = true;
        worker.execute(() -> {
            try {
                repository.removeUnavailableQualityOverrides();
            } catch (OperationException error) {
                AppLogger.warn("QualityParams", "清理未开放画质参数失败：" + safeMessage(error));
                mainHandler.post(() -> unavailableOverridesCleanupScheduled = false);
            }
        });
    }

    private View buildGroupHeader(QualityParameter.Group group) {
        TextView header = new TextView(activity);
        header.setText(group.labelRes);
        header.setTextSize(12f);
        header.setLetterSpacing(0.08f);
        header.setTextColor(activity.getColor(R.color.wuwa_on_surface_variant));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(26);
        params.bottomMargin = dp(0);
        header.setLayoutParams(params);
        return header;
    }

    /** 手风琴：展开当前行并收起上一个；再次点击收起。 */
    private void toggle(QualityParameter.Entry entry) {
        if (entry == null || entry.isExperimental() || host.isBusy() || !editable) return;
        GameServer server = host.selectedServer();
        if (server == null || !host.isInstalled(server)) {
            host.showError(activity.getString(R.string.launch_game_not_installed));
            return;
        }
        if (entry.key.equals(expandedKey)) {
            collapse(entry.key);
            return;
        }
        if (expandedKey != null) collapse(expandedKey);
        expand(entry, server);
    }

    private void expand(QualityParameter.Entry entry, GameServer server) {
        LinearLayout options = optionViews.get(entry.key);
        View chevron = chevronViews.get(entry.key);
        if (options == null) return;
        expandedKey = entry.key;
        if (entry.isSlider()) {
            buildSlider(entry, options, pendingValues);
        } else {
            renderOptions(entry, pendingValues);
        }
        options.setVisibility(View.VISIBLE);
        options.setAlpha(0f);
        options.animate().alpha(1f).setDuration(200L).setInterpolator(MOTION).start();
        int count = options.getChildCount();
        for (int index = 0; index < count; index++) {
            View child = options.getChildAt(index);
            child.setAlpha(0f);
            child.setTranslationY(dp(8));
            child.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(40L + index * 40L)
                    .setDuration(220L)
                    .setInterpolator(MOTION)
                    .start();
        }
        if (chevron != null) {
            chevron.animate().rotation(90f).setDuration(200L).setInterpolator(MOTION).start();
        }
    }

    private void collapse(String key) {
        LinearLayout options = optionViews.get(key);
        View chevron = chevronViews.get(key);
        if (options != null) {
            options.animate().alpha(0f).setDuration(140L).withEndAction(() -> {
                options.setVisibility(View.GONE);
                options.setAlpha(1f);
            }).start();
        }
        if (chevron != null) {
            chevron.animate().rotation(0f).setDuration(180L).setInterpolator(MOTION).start();
        }
        if (key.equals(expandedKey)) expandedKey = null;
    }

    /** 构建某一行展开后的档位列表（当前档位高亮）。 */
    private void renderOptions(QualityParameter.Entry entry, Map<String, String> values) {
        if (entry == null || entry.isExperimental()) return;
        LinearLayout options = optionViews.get(entry.key);
        if (options == null || entry.isSlider()) return;
        options.removeAllViews();
        int current = entry.tierOf(values);
        LayoutInflater inflater = activity.getLayoutInflater();
        for (int position = 0; position < entry.tiers.length; position++) {
            final int index = position;
            boolean selected = index == current;
            View row = inflater.inflate(R.layout.item_param_option, options, false);
            TextView label = row.findViewById(R.id.param_option_label);
            View check = row.findViewById(R.id.param_option_check);
            String optionLabel = entry.labelOf(index);
            label.setText(optionLabel);
            if (selected) {
                label.setTextColor(activity.getColor(R.color.wuwa_primary));
                row.setBackground(selectedOptionBackground());
                check.setVisibility(View.VISIBLE);
                check.setBackgroundTintList(ColorStateList.valueOf(
                        activity.getColor(R.color.wuwa_primary)));
            } else {
                label.setTextColor(activity.getColor(R.color.wuwa_on_surface));
                check.setVisibility(View.GONE);
            }
            row.setOnClickListener(view -> {
                com.wuwa.config.manager.ui.MotionExtras.pop(row);
                choose(entry, index);
            });
            options.addView(row);
        }
    }

    private void choose(QualityParameter.Entry entry, int tier) {
        if (host.isBusy() || !editable || entry.isExperimental()) return;
        GameServer server = host.selectedServer();
        if (server == null || !host.isInstalled(server)) {
            host.showError(activity.getString(R.string.launch_game_not_installed));
            return;
        }
        Map<String, String> values = entry.valuesOf(tier);
        if (values.isEmpty()) {
            // 「关闭」：把这一行涉及的 CVar 全部移除，等于不修改。
            for (String cvar : entry.cvarKeys) pendingValues.remove(cvar);
            removedCvars.addAll(Arrays.asList(entry.cvarKeys));
        } else {
            pendingValues.putAll(values);
            removedCvars.removeAll(Arrays.asList(entry.cvarKeys));
        }
        // 只暂存，等用户点“确认修改”再写 params.txt / active.conf。
        notifyPending();
        refresh();
        collapse(entry.key);
    }

    /**
     * 丢弃旧版逐项调参留下的、已不在档位表里的 CVar：这些残留会盖掉新的档位结果，
     * 表现为「界面显示默认、游戏里却还是老值」。清理后同步回写 params.txt。
     */
    private Map<String, String> sanitize(GameServer server) {
        return sanitize(server, true);
    }

    /**
     * @param persist true 时把清理结果落库并写 params.txt；applyPending 内部合并基线时必须传
     *                false，否则它会先占用 writeInFlight，导致随后带新参数的写入被跳过。
     */
    private Map<String, String> sanitize(GameServer server, boolean persist) {
        Map<String, String> stored = store.load(server);
        Map<String, String> clean = new LinkedHashMap<>();
        for (QualityParameter.Entry entry : QualityParameter.ENTRIES) {
            if (entry.isExperimental()) continue;
            boolean keep;
            if (entry.isSlider()) {
                // 滑块行没有档位表，之前用 tierOf() 判断会永远返回 -1，
                // 结果每次启动都把渲染精度/锐化/暗部/高光直接清掉——这就是"设置不保存"的原因。
                String value = stored.get(entry.cvarKeys[0]);
                keep = value != null && !value.isEmpty();
            } else {
                // 档位行：只保留整组齐全的档位，残缺的一组直接丢弃。
                keep = entry.tierOf(stored) >= 0;
            }
            if (!keep) continue;
            for (String cvar : entry.cvarKeys) {
                String value = stored.get(cvar);
                if (value != null) clean.put(cvar, value);
            }
        }
        if (persist) {
            if (!clean.equals(stored)) store.save(server, clean);
            ensureWritten(server, clean);
        }
        return clean;
    }

    /**
     * 把参数推到 params.txt。写失败（例如启动瞬间还没拿到 Root）时不清除签名，
     * 下一次 refresh 会自动重试——否则界面显示默认、文件里却留着老值。
     */
    private void ensureWritten(GameServer server, Map<String, String> values) {
        if (repository == null || server == null || writeInFlight) return;
        final String signature = signatureOf(values);
        if (signature.equals(writtenSignature)) return;
        writeInFlight = true;
        worker.execute(() -> {
            try {
                repository.writeQualityParameters(server, values);
                writtenSignature = signature;
                AppLogger.info("QualityParams", "参数已写入；数量=" + values.size());
            } catch (Exception error) {
                AppLogger.warn("QualityParams", "写入参数失败（下次刷新重试）："
                        + safeMessage(error));
            } finally {
                writeInFlight = false;
            }
        });
    }

    private static String signatureOf(Map<String, String> values) {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            builder.append(entry.getKey()).append('=').append(entry.getValue()).append(';');
        }
        return builder.toString();
    }
    /** 滑块行：拖动实时改右侧数值，松手才写盘；滑轨上标出游戏默认值。 */
    private void buildSlider(
            QualityParameter.Entry entry, LinearLayout options, Map<String, String> values) {
        options.removeAllViews();
        View row = activity.getLayoutInflater().inflate(R.layout.item_param_slider, options, false);
        TierSliderView slider = row.findViewById(R.id.param_slider);
        TextView valueView = valueViews.get(entry.key);
        QualityParameter.SliderSpec spec = entry.slider;
        slider.configure(spec.min, spec.max, spec.step, spec.defaultValue, spec.recommended);
        float current = Math.min(spec.max, Math.max(spec.min, entry.sliderValue(values)));
        slider.setValue(current);
        // 三档标签交给 View 自己按数值位置绘制，保证和轨道、默认刻度严格对齐。
        slider.setLabels(
                spec.label(spec.min),
                activity.getString(R.string.param_slider_default, spec.label(spec.defaultValue)),
                spec.label(spec.max),
                activity.getString(R.string.param_slider_recommended));
        slider.setListener(new TierSliderView.Listener() {
            @Override
            public void onValueChanged(float value) {
                if (valueView != null) valueView.setText(spec.label(value));
            }

            @Override
            public void onValueCommitted(float value) {
                persistSlider(entry, value);
            }
        });
        options.addView(row);
    }

    private void persistSlider(QualityParameter.Entry entry, float value) {
        if (host.isBusy() || !editable) return;
        GameServer server = host.selectedServer();
        if (server == null || !host.isInstalled(server)) {
            host.showError(activity.getString(R.string.launch_game_not_installed));
            return;
        }
        pendingValues.putAll(entry.valuesOfSlider(value));
        removedCvars.removeAll(Arrays.asList(entry.cvarKeys));
        notifyPending();
        refresh();
    }

    private GradientDrawable selectedOptionBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setCornerRadius(dp(12));
        int container = MaterialColors.getColor(activity,
                com.google.android.material.R.attr.colorPrimaryContainer,
                ContextCompat.getColor(activity, R.color.wuwa_primary_container));
        background.setColor((container & 0x00FFFFFF) | 0x59000000);
        return background;
    }

    private void persist(GameServer server, Map<String, String> values) {
        store.save(server, values);
        ensureWritten(server, values);
        refresh();
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }
}
