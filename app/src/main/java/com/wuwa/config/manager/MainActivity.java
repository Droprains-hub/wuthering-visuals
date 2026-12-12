package com.wuwa.config.manager;

import android.annotation.SuppressLint;
import android.animation.ValueAnimator;
import android.Manifest;
import android.app.Dialog;
import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.content.ClipData;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.PackageInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.view.animation.PathInterpolator;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.navigation.NavigationBarView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.snackbar.Snackbar;
import com.wuwa.config.manager.data.ConfigRepository;
import com.wuwa.config.manager.data.DailyActiveReporter;
import com.wuwa.config.manager.data.OperationException;
import com.wuwa.config.manager.data.RemoteNoticeEvaluator;
import com.wuwa.config.manager.data.RemoteNoticePayload;
import com.wuwa.config.manager.data.RemoteNoticeRepository;
import com.wuwa.config.manager.diagnostics.AppLogger;
import com.wuwa.config.manager.diagnostics.DiagnosticCaptureService;
import com.wuwa.config.manager.device.DeviceInformation;
import com.wuwa.config.manager.model.GameServer;
import com.wuwa.config.manager.model.QualityPreset;
import com.wuwa.config.manager.privilege.PrivilegeManager;
import com.wuwa.config.manager.privilege.PrivilegeState;
import com.wuwa.config.manager.ui.CapsuleChoiceGroup;
import com.wuwa.config.manager.ui.InteractiveMotion;
import com.wuwa.config.manager.ui.NeonSwitchView;
import com.wuwa.config.manager.ui.UiAccessibility;
import com.wuwa.config.manager.ui.controller.ConfigurationOperationsController;
import com.wuwa.config.manager.ui.controller.ForceQualityController;
import com.wuwa.config.manager.ui.controller.RemoteNoticeController;
import com.wuwa.config.manager.data.LspState;
import com.wuwa.config.manager.data.QualityParameterStore;
import com.wuwa.config.manager.model.QualityParameter;
import com.wuwa.config.manager.ui.controller.QualityParameterController;
import com.wuwa.config.manager.ui.controller.SettingsPageController;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.function.IntConsumer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends AppCompatActivity implements PrivilegeManager.Listener {
    private static final String PREFS = "wuwa_config_preferences";
    private static final String KEY_SELECTED_PACKAGE = "selected_package";
    private static final String KEY_SELECTED_PRESET = "selected_preset";
    /** Which configuration scheme the config page shows: Shizuku presets or LSPosed injection. */
    private static final String KEY_CONFIG_SCHEME = "config_scheme";
    /** Bottom navigation item to come back to after the activity is rebuilt. */
    private static final String KEY_CURRENT_PAGE = "current_page";

    private static final String[] RANDOM_GAME_OFFICIAL_URLS = {
            "https://ys.mihoyo.com/",
            "https://sr.mihoyo.com/",
            "https://zzz.mihoyo.com/",
            "https://bh3.mihoyo.com/",
            "https://mc.kurogames.com/",
            "https://pns.kurogames.com/",
            "https://ak.hypergryph.com/",
            "https://endfield.hypergryph.com/",
            "https://game.bilibili.com/blhx/",
            "https://bluearchive-cn.com/",
            "https://gf2.sunborngame.com/",
            "https://www.cbjq.com/",
            "https://seed.qq.com/",
            "https://reverse1999.bluepoch.com/",
            "https://infinitynikki.nuanpaper.com/",
            "https://ht.wanmei.com/",
            "https://skzy.ys4fun.com/",
            "https://wqmt.aisnogames.com/",
            "https://dna.yingxiong.com",
            "https://yh.wanmei.com/",
    };
    private static final long VERSION_TRIPLE_TAP_WINDOW_MS = 1_200L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    /** Bottom navigation item saved in {@link #onSaveInstanceState}, 0 when there is none. */
    private int restoredPageItemId;
    private final PathInterpolator emphasizedMotion =
            new PathInterpolator(0.20f, 0f, 0f, 1f);
    private final PathInterpolator exitMotion =
            new PathInterpolator(0.40f, 0f, 1f, 1f);
    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "wuwa-config-worker");
        thread.setDaemon(true);
        return thread;
    });

    private PrivilegeManager privilegeManager;
    private ConfigRepository repository;
    private SharedPreferences preferences;
    private List<GameServer> installedServers = new ArrayList<>();
    private GameServer selectedServer;
    private QualityPreset selectedPreset = QualityPreset.MEDIUM;
    private PrivilegeState privilegeState = new PrivilegeState(
            true, false, PrivilegeState.ShizukuStatus.NOT_RUNNING, null);
    private boolean presetsReady;
    private boolean presetsChecked;
    private boolean operationRunning;
    private boolean destroyed;
    private boolean activityResumed;
    private Dialog progressDialog;
    private String rootProviderName;
    private boolean rootProviderLookupRunning;
    private String selinuxLabel;
    private boolean selinuxLookupRunning;
    private boolean selinuxLookupTried;
    private AlertDialog mandatoryUpdateDialog;
    private Scheme selectedScheme = Scheme.FREE_ROOT;

    // Home
    private View homePermissionCard;
    private ImageView permissionModeIcon;
    private TextView permissionModeStatus;
    private LspState lspState = LspState.unknown();
    private int lspProbeGeneration;
    private TextView rootLspBanner;
    private View applyChangesRow;
    private com.google.android.material.button.MaterialButton applyChangesButton;
    private View permissionWarningCard;
    private TextView permissionWarningText;
    private MaterialButton permissionWarningRefreshButton;
    private TextView rootManagerValue;
    private TextView selinuxValue;
    private TextView kernelVersionValue;
    private TextView architectureValue;
    private com.wuwa.config.manager.ui.presenter.DeviceInfoPresenter deviceInfoPresenter;
    private com.wuwa.config.manager.ui.presenter.ConfigStatusPresenter configStatusPresenter;
    private com.wuwa.config.manager.ui.presenter.ApplyChangesBar applyChangesBar;



    private TextView targetName;
    private TextView gameVersionStatus;

    // Config
    private View configTargetCard;
    private TextView configTargetName;
    private TextView configTargetPackage;
    private TextView configTargetStatus;
    private ImageView configTargetIcon;
    private View schemeFreeCard;
    private View schemeRootCard;
    private View schemeFreeSection;
    private View schemeRootSection;
    private View schemeRootControls;
    private TextView presetCardTitle;
    private CapsuleChoiceGroup presetToggleGroup;
    private TextView presetSelectionDetail;
    private MaterialButton replaceButton;
    private MaterialButton launchGameButton;
    private MaterialButton rootLaunchGameButton;

    // Settings
    private CapsuleChoiceGroup themeStyleGroup;
    private LinearLayout accentRow;
    private TextView announcementStatus;
    private TextView announcementTitle;
    private List<RemoteNoticePayload.Announcement> latestAnnouncements = new ArrayList<>();
    private TextView settingsUpdateStatus;

    // Shell
    private View homePage;
    private View configPage;
    private View settingsPage;
    private View licensesPage;
    private com.wuwa.config.manager.ui.presenter.PageRouter pageRouter;
    private com.wuwa.config.manager.ui.presenter.DialogFactory dialogFactory;
    private com.wuwa.config.manager.ui.presenter.RemoteNoticeDialogs remoteNoticeDialogs;
    private NavigationBarView bottomNavigation;
    private ActivityResultLauncher<String> diagnosticNotificationPermissionLauncher;
    private int settingsTapCount;
    private long settingsTapFirstAt;
    private SettingsPageController settingsPageController;
    private ConfigurationOperationsController configurationOperationsController;
    private ForceQualityController forceQualityController;
    private QualityParameterController qualityParameterController;
    private RemoteNoticeRepository remoteNoticeRepository;
    private com.wuwa.config.manager.ui.presenter.LicensesPresenter licensesPresenter;
    private RemoteNoticeController remoteNoticeController;
    private final OnBackPressedCallback licensesBackCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            closeLicensesPage();
        }
    };
    private final OnBackPressedCallback pendingChangesBackCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            showDiscardPendingDialog();
        }
    };

    /** The two configuration schemes the config page can show. */
    private enum Scheme {
        /** Shizuku/Root file swap of the built-in quality presets. */
        FREE_ROOT,
        /** Root + LSPosed injection that forces the highest in-game quality. */
        ROOT
    }


    @Override
    protected void attachBaseContext(Context newBase) {
        // Respect the user's full system font scale. Layouts are tuned after inflation.
        super.attachBaseContext(newBase);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        // 只用内置默认主题：外观/强调色设置已移除。
        setTheme(R.style.Theme_WuWaConfigManager);
SettingsPageController.prepareBeforeCreate(preferences);
        super.onCreate(savedInstanceState);
        // The activity is rebuilt whenever the screen turns. Remember the page so the user is
        // not thrown back to the home page after launching the game.
        restoredPageItemId = savedInstanceState == null
                ? 0 : savedInstanceState.getInt(KEY_CURRENT_PAGE, 0);
        settingsPageController = new SettingsPageController(this, preferences);
        getOnBackPressedDispatcher().addCallback(this, licensesBackCallback);
        getOnBackPressedDispatcher().addCallback(this, pendingChangesBackCallback);
        diagnosticNotificationPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    DiagnosticCaptureService.start(this);
                    Toast.makeText(this, "诊断日志记录已开始，请复现问题后点通知栏“停止并导出”",
                            Toast.LENGTH_LONG).show();
                });
        setContentView(R.layout.activity_main);
        licensesPresenter = new com.wuwa.config.manager.ui.presenter.LicensesPresenter(
                this, this::openConfiguredLink);
        remoteNoticeRepository = new RemoteNoticeRepository(
                this,
                getString(R.string.remote_notice_endpoint),
                getString(R.string.remote_notice_fallback_endpoint));
        remoteNoticeController = new RemoteNoticeController(
                preferences,
                remoteNoticeRepository,
                new DailyActiveReporter(
                        preferences, getString(R.string.remote_analytics_endpoint)),
                worker,
                mainHandler,
                new RemoteNoticeHost());
        settingsPageController.configureSystemBars();
        bindViews();
        AppLogger.info("Activity", "MainActivity 已创建");

        initializePresetSelector();
        privilegeManager = WuWaApplication.from(this).getPrivilegeManager();
        repository = new ConfigRepository(this, privilegeManager);
        configurationOperationsController = new ConfigurationOperationsController(
                repository, worker, mainHandler, new ConfigurationOperationsHost());
        forceQualityController = new ForceQualityController(
                this,
                repository,
                worker,
                mainHandler,
                preferences,
                new ForceQualityHost());
        forceQualityController.bind(
                findViewById(R.id.force_quality_switch),
                findViewById(R.id.force_quality_120_switch),
                findViewById(R.id.anti_fade_switch),
                findViewById(R.id.anti_fade_global_switch),
                findViewById(R.id.force_quality_fps_group));
        qualityParameterController = new QualityParameterController(
                this,
                repository,
                worker,
                mainHandler,
                new QualityParameterStore(preferences),
                new QualityParameterHost());
        qualityParameterController.bind(
                findViewById(R.id.root_params_container),
                findViewById(R.id.performance_params_container));
        installedServers = detectInstalledServers();
        chooseInitialServer();
        privilegeManager.setListener(this);
        preparePresetsAsync();
        refreshUi();
        mainHandler.post(this::refreshLspStateAsync);
        mainHandler.post(() -> checkRemoteUpdates(false));
    }

    private static final DateTimeFormatter NOTICE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
                    .withZone(ZoneId.systemDefault());

    /** Formats ISO-8601 notice timestamps for display; falls back to the raw value. */
    private String formatNoticeTimestamp(String raw) {
        if (TextUtils.isEmpty(raw)) return raw;
        String value = raw.trim();
        try {
            return NOTICE_TIME_FORMATTER.format(Instant.parse(value));
        } catch (DateTimeParseException ignored) {
            try {
                return NOTICE_TIME_FORMATTER.format(
                        OffsetDateTime.parse(value).toInstant());
            } catch (DateTimeParseException invalid) {
                return raw;
            }
        }
    }


    private void bindViews() {
        homePermissionCard = findViewById(R.id.home_permission_card);
        permissionModeIcon = findViewById(R.id.permission_mode_icon);
        permissionModeStatus = findViewById(R.id.permission_mode_status);
        permissionWarningCard = findViewById(R.id.permission_warning_card);
        permissionWarningText = findViewById(R.id.permission_warning_text);
        permissionWarningRefreshButton = findViewById(R.id.permission_warning_refresh_button);
        rootManagerValue = findViewById(R.id.root_manager_value);
        selinuxValue = findViewById(R.id.selinux_value);
        kernelVersionValue = findViewById(R.id.kernel_version_value);
        architectureValue = findViewById(R.id.architecture_value);
        deviceInfoPresenter = new com.wuwa.config.manager.ui.presenter.DeviceInfoPresenter(this);
        configStatusPresenter = new com.wuwa.config.manager.ui.presenter.ConfigStatusPresenter(
                this,
                findViewById(R.id.root_lsp_banner),
                (canToggle, detailsReady) -> {
                    if (forceQualityController != null) {
                        forceQualityController.setInteractionEnabled(canToggle);
                    }
                    if (qualityParameterController != null) {
                        qualityParameterController.setEditable(detailsReady);
                    }
                });



        targetName = findViewById(R.id.target_name);
        gameVersionStatus = findViewById(R.id.game_version_status);

        configTargetCard = findViewById(R.id.config_target_card);
        configTargetName = findViewById(R.id.config_target_name);
        configTargetPackage = findViewById(R.id.config_target_package);
        configTargetStatus = findViewById(R.id.config_target_status);
        configTargetIcon = findViewById(R.id.config_target_icon);
        schemeFreeCard = findViewById(R.id.scheme_free_card);
        schemeRootCard = findViewById(R.id.scheme_root_card);
        schemeFreeSection = findViewById(R.id.scheme_free_section);
        schemeRootSection = findViewById(R.id.scheme_root_section);
        schemeRootControls = findViewById(R.id.scheme_root_controls);
        presetCardTitle = findViewById(R.id.preset_card_title);
        presetToggleGroup = findViewById(R.id.preset_toggle_group);
        presetSelectionDetail = findViewById(R.id.preset_selection_detail);
        replaceButton = findViewById(R.id.replace_button);
        launchGameButton = findViewById(R.id.launch_game_button);
        rootLaunchGameButton = findViewById(R.id.launch_game_button_root);

        rootLspBanner = findViewById(R.id.root_lsp_banner);
        announcementStatus = findViewById(R.id.announcement_status);
        announcementTitle = findViewById(R.id.announcement_title);
        settingsUpdateStatus = findViewById(R.id.settings_update_status);

        homePage = findViewById(R.id.home_page);
        configPage = findViewById(R.id.config_page);
        settingsPage = findViewById(R.id.settings_page);
        licensesPage = findViewById(R.id.licenses_page);
        bottomNavigation = findViewById(R.id.bottom_navigation);
        selectedScheme = readScheme();

        TextView settingsAppIdentity = findViewById(R.id.settings_app_identity);
        settingsAppIdentity.setText(getString(
                R.string.settings_app_identity_format,
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE));
        settingsUpdateStatus.setText(getString(
                R.string.current_version_click_check, BuildConfig.VERSION_NAME));
        installVersionTripleTap(settingsAppIdentity);
        licensesPresenter.populate();

        homePermissionCard.setOnClickListener(view -> {
            if (privilegeState.isReady()) privilegeManager.refresh();
            else privilegeManager.requestAuthorization();
        });
        findViewById(R.id.home_server_row).setOnClickListener(view -> showServerChooser());
        configTargetCard.setOnClickListener(view -> showServerChooser());
        schemeFreeCard.setOnClickListener(view -> selectScheme(Scheme.FREE_ROOT));
        schemeRootCard.setOnClickListener(view -> selectScheme(Scheme.ROOT));
        permissionWarningRefreshButton.setOnClickListener(
                view -> privilegeManager.requestAuthorization());
        replaceButton.setOnClickListener(
                view -> configurationOperationsController.replaceSelectedPreset());
        launchGameButton.setOnClickListener(view -> configurationOperationsController
                .launchGame(true));
        rootLaunchGameButton.setOnClickListener(view -> configurationOperationsController
                .launchGame(false));
        findViewById(R.id.confirm_modifications_button).setOnClickListener(view -> {
            if (qualityParameterController == null) return;
            qualityParameterController.applyPending();
            Toast.makeText(this, R.string.apply_changes_done, Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.clear_modifications_entry).setOnClickListener(
                view -> configurationOperationsController.clearModifications());
        applyChangesRow = findViewById(R.id.apply_changes_row);
        applyChangesBar = new com.wuwa.config.manager.ui.presenter.ApplyChangesBar(this);
        applyChangesButton = findViewById(R.id.apply_changes_button);
        applyChangesButton.setOnClickListener(view -> {
            if (qualityParameterController == null) return;
            qualityParameterController.applyPending();
            Toast.makeText(this, R.string.apply_changes_done, Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.apply_changes_discard).setOnClickListener(view -> {
            if (qualityParameterController != null) qualityParameterController.discardPending();
        });
        findViewById(R.id.announcement_entry)
                .setOnClickListener(view -> openAnnouncementCenter());
        installVersionTripleTap(
                findViewById(R.id.update_check_entry),
                () -> checkRemoteUpdates(true));
        findViewById(R.id.author_entry).setOnClickListener(view ->
                openConfiguredLink(getString(R.string.support_bilibili_url)));
        findViewById(R.id.qq_group_entry).setOnClickListener(view ->
                openConfiguredLink(getString(R.string.support_qq_group_url)));
        findViewById(R.id.open_source_entry).setOnClickListener(view -> showLicensesPage());
        findViewById(R.id.licenses_back_button).setOnClickListener(view -> closeLicensesPage());
        findViewById(R.id.source_code_entry).setOnClickListener(view ->
                openConfiguredLink(getString(R.string.source_repository_url)));
        bottomNavigation.setOnItemSelectedListener(item -> {
            showPage(item.getItemId());
            if (item.getItemId() == R.id.navigation_settings) recordSettingsTap();
            if (animationsEnabled()) {
                InteractiveMotion.animateNavigationSelection(
                        bottomNavigation, item.getItemId());
            }
            return true;
        });
        bottomNavigation.setOnItemReselectedListener(item -> {
            if (item.getItemId() == R.id.navigation_settings) recordSettingsTap();
        });
        bottomNavigation.setSelectedItemId(restoredPageItemId != 0
                ? restoredPageItemId : R.id.navigation_home);
        deviceInfoPresenter.bind();
        bindPrivilegeHardwareRows();
        settingsPageController.bind(null, null);
        applyScheme(selectedScheme);
        View mainRoot = findViewById(R.id.main_root);
        UiAccessibility.apply(mainRoot);
        InteractiveMotion.install(mainRoot, animationsEnabled());
        if (animationsEnabled()) {
            InteractiveMotion.animateNavigationEntrance(bottomNavigation);
        }
        applyWindowInsets();
    }

    private void recordSettingsTap() {
        long now = SystemClock.elapsedRealtime();
        if (settingsTapFirstAt == 0L || now - settingsTapFirstAt > 5_000L) {
            settingsTapFirstAt = now;
            settingsTapCount = 1;
            return;
        }
        settingsTapCount++;
        if (settingsTapCount < 7) return;
        settingsTapCount = 0;
        settingsTapFirstAt = 0L;
        if (DiagnosticCaptureService.running) {
            Toast.makeText(this, "诊断日志正在记录中，请使用通知栏停止并导出",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            diagnosticNotificationPermissionLauncher.launch(
                    Manifest.permission.POST_NOTIFICATIONS);
            return;
        }
        DiagnosticCaptureService.start(this);
        Toast.makeText(this, "诊断日志记录已开始，请复现问题后点通知栏“停止并导出”",
                Toast.LENGTH_LONG).show();
    }

    /**
     * Keeps the page content below the status bar/cutout and moves the floating bottom bar above
     * the system navigation area. Fixed dp values alone misalign on devices with gesture/3-button
     * navigation, display cutouts or larger font scales.
     */
    private void applyWindowInsets() {
        View mainRoot = findViewById(R.id.main_root);
        View navigation = findViewById(R.id.bottom_navigation);
        if (mainRoot == null) return;
        boolean tabletWorkspace = getResources().getBoolean(R.bool.tablet_workspace);
        final int baseBottomMargin = dp(6);
        ViewCompat.setOnApplyWindowInsetsListener(mainRoot, (view, windowInsets) -> {
            androidx.core.graphics.Insets bars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, tabletWorkspace ? bars.bottom : 0);
            if (navigation != null && !tabletWorkspace) {
                ViewGroup.MarginLayoutParams params =
                        (ViewGroup.MarginLayoutParams) navigation.getLayoutParams();
                int bottomMargin = baseBottomMargin + bars.bottom;
                if (params.bottomMargin != bottomMargin) {
                    params.bottomMargin = bottomMargin;
                    navigation.setLayoutParams(params);
                }
            }
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(mainRoot);
    }

    /** 页面路由延迟创建：底部导航绑定早于字段初始化，早创建会拿到 null。 */
    private com.wuwa.config.manager.ui.presenter.PageRouter ensurePageRouter() {
        if (pageRouter == null) {
            pageRouter = new com.wuwa.config.manager.ui.presenter.PageRouter(
                    homePage, configPage, settingsPage, licensesPage,
                    new com.wuwa.config.manager.ui.presenter.PageRouter.Animations() {
                        @Override
                        public boolean enabled() {
                            return animationsEnabled();
                        }

                        @Override
                        public int dp(int value) {
                            return MainActivity.this.dp(value);
                        }

                        @Override
                        public android.animation.TimeInterpolator exit() {
                            return exitMotion;
                        }

                        @Override
                        public android.animation.TimeInterpolator emphasized() {
                            return emphasizedMotion;
                        }
                    });
        }
        return pageRouter;
    }

    private void showPage(int itemId) {
        View targetPage;
        if (itemId == R.id.navigation_config) targetPage = configPage;
        else if (itemId == R.id.navigation_settings) targetPage = settingsPage;
        else targetPage = homePage;

        licensesBackCallback.setEnabled(false);
        bottomNavigation.setVisibility(View.VISIBLE);
        ensurePageRouter().show(targetPage);
        if (itemId == R.id.navigation_home) startSystemLoadMonitor();
        else stopSystemLoadMonitor();
        if (itemId == R.id.navigation_home) bindPrivilegeHardwareRows();
    }

    private void showLicensesPage() {
        stopSystemLoadMonitor();
        bottomNavigation.setVisibility(View.GONE);
        ensurePageRouter().show(licensesPage);
        licensesBackCallback.setEnabled(true);
    }

    private void closeLicensesPage() {
        licensesBackCallback.setEnabled(false);
        ensurePageRouter().show(settingsPage);
        bottomNavigation.setVisibility(View.VISIBLE);
        if (bottomNavigation.getSelectedItemId() != R.id.navigation_settings) {
            bottomNavigation.setSelectedItemId(R.id.navigation_settings);
        }
    }

    /** Opens the selected server's game after its launch command line has been installed. */
    private void startGame(GameServer server) {
        if (server == null) {
            showError(getString(R.string.launch_game_not_installed));
            return;
        }
        Intent launchIntent = getPackageManager().getLaunchIntentForPackage(
                server.getPackageName());
        if (launchIntent == null) {
            showError(getString(R.string.launch_game_failed));
            return;
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(launchIntent);
        } catch (Exception error) {
            AppLogger.error("Launch", "打开游戏失败", error);
            showError(getString(R.string.launch_game_failed));
        }
    }

    /** Physical memory is static; refresh it once whenever the home page is shown. */
    private void startSystemLoadMonitor() {
        deviceInfoPresenter.refreshMemory();
    }

    private void stopSystemLoadMonitor() {
        // No periodic sampling: the device card only shows static hardware information.
    }

    private void initializePresetSelector() {
        // Old preferences may still name a removed tier; fromId() migrates "extreme" to HIGH.
        selectedPreset = QualityPreset.fromId(
                preferences.getString(KEY_SELECTED_PRESET, null));
        preferences.edit().putString(KEY_SELECTED_PRESET, selectedPreset.getId()).apply();
        presetToggleGroup.check(buttonIdForPreset(selectedPreset));
        presetToggleGroup.addOnCapsuleCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || operationRunning) return;
            QualityPreset preset = presetForButtonId(checkedId);
            if (preset == null || !preset.isAvailable() || preset == selectedPreset) return;
            selectedPreset = preset;
            preferences.edit().putString(KEY_SELECTED_PRESET, preset.getId()).apply();
            refreshUi();
        });
    }

    private static int buttonIdForPreset(QualityPreset preset) {
        switch (preset) {
            case LOW:
                return R.id.preset_low_button;
            case HIGH:
                return R.id.preset_high_button;
            case MEDIUM:
            default:
                return R.id.preset_medium_button;
        }
    }

    private static QualityPreset presetForButtonId(int buttonId) {
        if (buttonId == R.id.preset_low_button) return QualityPreset.LOW;
        if (buttonId == R.id.preset_medium_button) return QualityPreset.MEDIUM;
        if (buttonId == R.id.preset_high_button) return QualityPreset.HIGH;
        return null;
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (bottomNavigation != null) {
            outState.putInt(KEY_CURRENT_PAGE, bottomNavigation.getSelectedItemId());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        AppLogger.debug("Activity", "MainActivity onResume");
        activityResumed = true;
        startSystemLoadMonitor();
        if (forceQualityController != null) forceQualityController.refresh();
        checkRemoteUpdates(false);
        if (privilegeManager == null || operationRunning) return;

        installedServers = detectInstalledServers();
        if (selectedServer != null && !installedServers.contains(selectedServer)) {
            selectServer(installedServers.isEmpty() ? null : installedServers.get(0));
        }
        refreshUi();
        privilegeManager.refresh();
        refreshLspStateAsync();
    }

    @Override
    public void onPrivilegeStateChanged(PrivilegeState state) {
        if (destroyed) return;
        privilegeState = state;
            AppLogger.event("Permission", "权限状态变化：ready=" + state.isReady() +
                "，root=" + state.isRootAvailable() +
                "，shizuku=" + state.getShizukuStatus() +
                (TextUtils.isEmpty(state.getDetail()) ? "" : "，detail=" + state.getDetail()));
        if (state.isRootAvailable()) {
            detectRootProviderAsync();
            if (qualityParameterController != null) qualityParameterController.onRootAvailable();
        } else {
            rootProviderName = null;
            rootProviderLookupRunning = false;
        }
        refreshUi();
        if (state.isReady()) {
            refreshLspStateAsync();
            // A newly granted privilege can unlock the SELinux query; allow one more attempt.
            selinuxLookupTried = false;
            if (forceQualityController != null) forceQualityController.refresh();
        }
    }

    private void chooseInitialServer() {
        if (installedServers.isEmpty()) {
            selectedServer = null;
            return;
        }
        GameServer saved = GameServer.fromPackageName(
                preferences.getString(KEY_SELECTED_PACKAGE, null));
        if (saved != null && installedServers.contains(saved)) {
            selectedServer = saved;
            return;
        }

        selectedServer = installedServers.get(0);
        persistSelectedServer(selectedServer);
    }

    private List<GameServer> detectInstalledServers() {
        List<GameServer> result = new ArrayList<>();
        PackageManager packageManager = getPackageManager();
        for (GameServer server : GameServer.values()) {
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    packageManager.getPackageInfo(
                            server.getPackageName(), PackageManager.PackageInfoFlags.of(0));
                } else {
                    //noinspection deprecation
                    packageManager.getPackageInfo(server.getPackageName(), 0);
                }
                result.add(server);
            } catch (PackageManager.NameNotFoundException ignored) {
                // Not installed for the current Android user/profile.
            }
        }
        return result;
    }

    private void showServerChooser() {
        new com.wuwa.config.manager.ui.presenter.ServerChooserSheet(
                this,
                new com.wuwa.config.manager.ui.presenter.ServerChooserSheet.Host() {
                    @Override
                    public boolean isInstalled(GameServer server) {
                        return installedServers.contains(server);
                    }

                    @Override
                    public GameServer selected() {
                        return selectedServer;
                    }

                    @Override
                    public String displayName(GameServer server) {
                        return serverDisplayName(server);
                    }

                    @Override
                    public void onSelected(GameServer server) {
                        selectServer(server);
                    }

                    @Override
                    public void styleStatus(TextView status, boolean installed) {
                        int color = resolveStatusColor(status, installed
                                ? R.color.wuwa_success : R.color.wuwa_on_surface_variant);
                        status.setTextColor(color);
                        applyStatusPill(status, color);
                    }

                    @Override
                    public void afterShow(BottomSheetDialog dialog, View content,
                            LinearLayout list) {
                        capDialogScrollArea(content.findViewById(R.id.server_list_scroll),
                                0.55f, 420);
                        animateListChildren(list);
                    }
                }).show();
    }

    private void selectServer(GameServer server) {
        if (selectedServer != server) lspState = LspState.unknown();
        selectedServer = server;
        AppLogger.info("Server", "当前目标=" +
                (server == null ? "none" : server.getPackageName()));
        if (server != null) persistSelectedServer(server);
        refreshUi();
        refreshLspStateAsync();
        if (forceQualityController != null) forceQualityController.refresh();
    }

    private void detectRootProviderAsync() {
        if (rootProviderLookupRunning || !TextUtils.isEmpty(rootProviderName)
                || privilegeManager == null) return;
        rootProviderLookupRunning = true;
        worker.execute(() -> {
            String detected = privilegeManager.detectRootProvider();
            mainHandler.post(() -> {
                rootProviderLookupRunning = false;
                if (destroyed || !privilegeState.isRootAvailable()) return;
                rootProviderName = TextUtils.isEmpty(detected) ? "Root" : detected;
                refreshUi();
            });
        });
    }

    private void persistSelectedServer(GameServer server) {
        preferences.edit().putString(KEY_SELECTED_PACKAGE, server.getPackageName()).apply();
    }

    private void preparePresetsAsync() {
        worker.execute(() -> {
            boolean ready = repository.preparePresets();
            mainHandler.post(() -> {
                if (destroyed) return;
                presetsChecked = true;
                presetsReady = ready;
                refreshUi();
            });
        });
    }

    /** Which 方案 the config page is showing, persisted across launches. */
    private Scheme readScheme() {
        return "root".equals(preferences.getString(KEY_CONFIG_SCHEME, ""))
                ? Scheme.ROOT : Scheme.FREE_ROOT;
    }

    private void selectScheme(Scheme scheme) {
        if (scheme == selectedScheme) return;
        selectedScheme = scheme;
        preferences.edit()
                .putString(KEY_CONFIG_SCHEME, scheme == Scheme.ROOT ? "root" : "free")
                .apply();
        applyScheme(scheme);
        if (scheme == Scheme.ROOT) {
            if (!privilegeState.isRootAvailable()) {
                Snackbar.make(configPage, R.string.scheme_root_requires_root, Snackbar.LENGTH_LONG)
                        .show();
            }
            if (forceQualityController != null) forceQualityController.refresh();
        }
    }

    /** Swaps the 免Root / Root card highlight and the matching content section. */
    private void applyScheme(Scheme scheme) {
        if (schemeFreeCard == null) return;
        boolean free = scheme == Scheme.FREE_ROOT;
        schemeFreeCard.setSelected(free);
        schemeRootCard.setSelected(!free);
        schemeFreeSection.setVisibility(free ? View.VISIBLE : View.GONE);
        schemeRootSection.setVisibility(free ? View.GONE : View.VISIBLE);
        schemeRootControls.setVisibility(free ? View.GONE : View.VISIBLE);
        View floatingBar = findViewById(R.id.floating_action_bar);
        if (floatingBar != null) {
            floatingBar.setVisibility(free ? View.GONE : View.VISIBLE);
        }
        if (getResources().getBoolean(R.bool.tablet_workspace)) {
            View scroll = findViewById(R.id.config_scroll);
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) scroll.getLayoutParams();
            int bottomMargin = free ? 0 : getResources().getDimensionPixelSize(R.dimen.tablet_config_footer_space);
            if (params.bottomMargin != bottomMargin) {
                params.bottomMargin = bottomMargin;
                scroll.setLayoutParams(params);
            }
        }
    }

    private void refreshUi() {
        if (destroyed || targetName == null) return;

        boolean checking = privilegeState.isCheckingRoot()
                || privilegeState.getShizukuStatus() == PrivilegeState.ShizukuStatus.CONNECTING;
        boolean ready = privilegeState.isReady();
        boolean installed = selectedServer != null && installedServers.contains(selectedServer);

        renderTargetRows(installed);
        bindPrivilegeHardwareRows();

        InteractiveMotion.setVisible(
                permissionWarningCard, !ready && !checking, View.GONE, animationsEnabled());
        permissionWarningRefreshButton.setEnabled(!operationRunning && !checking);
        String provider = TextUtils.isEmpty(rootProviderName) ? "Root" : rootProviderName;
        boolean rootGranted = privilegeState.isRootAvailable();
        boolean lspActive = lspState.active;
        if (rootGranted && lspActive) {
            showReadyPermission(getString(R.string.permission_root_and_lsp_format, provider));
        } else if (rootGranted) {
            // Root is fine; only the Root 方案 hook is unavailable. Saying "未授权" here made
            // users who had granted superuser believe the Root grant itself had failed.
            showBlockedPermission(getString(
                    R.string.permission_root_granted_lsp_missing, provider));
        } else if (privilegeState.isShizukuReady()) {
            // 免Root 方案 only needs Shizuku; LSPosed is irrelevant for it, so a Root-shaped
            // "未授权" line would be plainly wrong on a working Shizuku device.
            showReadyPermission(getString(R.string.permission_shizuku_authorized));
        } else if (lspActive) {
            showBlockedPermission(getString(R.string.permission_root_missing));
        } else if (checking) {
            permissionModeIcon.setImageResource(R.drawable.ic_shield);
            tint(permissionModeIcon, R.color.wuwa_on_surface_variant);
            setStatus(permissionModeStatus, R.string.status_checking,
                    R.color.wuwa_on_surface_variant);
        } else {
            showBlockedPermission(
                    getString(R.string.permission_root_and_lsp_missing_format, provider));
            permissionWarningText.setText(TextUtils.isEmpty(privilegeState.getDetail())
                    ? getString(R.string.permission_required)
                    : getString(R.string.permission_with_detail, privilegeState.getDetail()));
        }
        applyRootAvailability(rootGranted, lspActive);

        applyScheme(selectedScheme);
        if (qualityParameterController != null) qualityParameterController.refresh();

        boolean selectedPresetReady = presetsReady && repository.presetsReady(selectedPreset);
        boolean canReplace = !operationRunning && ready && installed && selectedPresetReady;
        replaceButton.setEnabled(canReplace);
        replaceButton.setAlpha(canReplace ? 1f : 0.45f);
        for (int i = 0; i < presetToggleGroup.getChildCount(); i++) {
            View presetButton = presetToggleGroup.getChildAt(i);
            QualityPreset preset = presetForButtonId(presetButton.getId());
            boolean available = preset != null && preset.isAvailable();
            boolean enabled = available && !operationRunning;
            presetButton.setEnabled(enabled);
            presetButton.setAlpha(available ? (enabled ? 1f : 0.45f) : 0.38f);
        }
        // 该行固定显示免Root 的限制提示，不再被预设检查状态覆盖。

        boolean canLaunchGame = !operationRunning && installed;
        launchGameButton.setEnabled(canLaunchGame);
        launchGameButton.setAlpha(canLaunchGame ? 1f : 0.45f);
        rootLaunchGameButton.setEnabled(canLaunchGame);
        rootLaunchGameButton.setAlpha(canLaunchGame ? 1f : 0.45f);
        configTargetCard.setEnabled(!operationRunning);
        schemeFreeCard.setEnabled(!operationRunning);
        schemeRootCard.setEnabled(!operationRunning);
    }

    /** Fills the server rows shared by the home page and the config target card. */
    private void renderTargetRows(boolean installed) {
        if (selectedServer == null) {
            targetName.setText(R.string.current_target_none);
            gameVersionStatus.setText(R.string.value_pending);
            configTargetName.setText(R.string.current_target_none);
            configTargetPackage.setText(R.string.current_target_none_detail);
            configTargetStatus.setText(R.string.server_not_installed);
            int idleColor = resolveStatusColor(
                    configTargetStatus, R.color.wuwa_on_surface_variant);
            configTargetStatus.setTextColor(idleColor);
            applyStatusPill(configTargetStatus, idleColor);
            bindGameIcon(null);
            presetCardTitle.setText(R.string.preset_version_title);
            return;
        }
        String gameVersion = getGameVersion(selectedServer);
        String name = serverDisplayName(selectedServer);
        setAnimatedText(targetName, name);
        setAnimatedText(gameVersionStatus, getString(R.string.game_version_short, gameVersion));
        setAnimatedText(configTargetName, name);
        configTargetPackage.setText(selectedServer.getPackageName());
        configTargetStatus.setText(
                installed ? R.string.server_installed : R.string.server_not_installed);
        int statusColor = resolveStatusColor(configTargetStatus,
                installed ? R.color.wuwa_success : R.color.wuwa_error);
        configTargetStatus.setTextColor(statusColor);
        applyStatusPill(configTargetStatus, statusColor);
        bindGameIcon(installed ? selectedServer : null);
        presetCardTitle.setText(R.string.preset_version_title);
    }

    /** 区服卡头像：优先用游戏自身的图标，未安装时回落到渐变占位图。 */
    private void bindGameIcon(GameServer server) {
        if (configTargetIcon == null) return;
        bindServerAvatar(configTargetIcon, server);
    }

    private void bindServerAvatar(ImageView icon, GameServer server) {
        if (icon == null) return;
        Drawable drawable = server == null ? null : loadGameIcon(server);
        if (drawable != null) {
            icon.setBackground(null);
            icon.setPadding(0, 0, 0, 0);
            icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            icon.setImageTintList(null);
            icon.setImageDrawable(drawable);
        } else {
            int padding = dp(11);
            icon.setPadding(padding, padding, padding, padding);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImageResource(R.drawable.ic_game);
            icon.setImageTintList(ColorStateList.valueOf(android.graphics.Color.WHITE));
            icon.setBackgroundResource(
                    server == null ? R.drawable.bg_avatar_neutral : avatarFor(server));
        }
    }

    private Drawable loadGameIcon(GameServer server) {
        try {
            return getPackageManager().getApplicationIcon(server.getPackageName());
        } catch (Exception ignored) {
            // Not installed: the caller falls back to the gradient placeholder.
            return null;
        }
    }

    /** Root manager / SELinux / kernel / ABI rows on the home status card. */
    private void bindPrivilegeHardwareRows() {
        if (rootManagerValue == null) return;
        String unknown = getString(R.string.value_pending);
        String manager;
        if (privilegeState.isRootAvailable()) {
            manager = TextUtils.isEmpty(rootProviderName) ? "Root" : rootProviderName;
        } else if (privilegeState.isShizukuReady()) {
            manager = "Shizuku";
        } else {
            manager = unknown;
        }
        rootManagerValue.setText(manager);
        kernelVersionValue.setText(DeviceInformation.kernelVersion(unknown));
        architectureValue.setText(DeviceInformation.primaryArchitecture(unknown));
        selinuxValue.setText(TextUtils.isEmpty(selinuxLabel) ? unknown : selinuxLabel);
        if (TextUtils.isEmpty(selinuxLabel)) refreshSelinuxAsync();
    }

    /** SELinux 只能通过特权 shell 读取，读到后缓存，避免每次刷新都起 shell。 */
    private void refreshSelinuxAsync() {
        if (selinuxLookupRunning || selinuxLookupTried || repository == null || destroyed) return;
        selinuxLookupRunning = true;
        selinuxLookupTried = true;
        worker.execute(() -> {
            String mode = repository.selinuxMode();
            mainHandler.post(() -> {
                selinuxLookupRunning = false;
                if (destroyed || selinuxValue == null) return;
                if (!TextUtils.isEmpty(mode)) selinuxLabel = mode;
                selinuxValue.setText(TextUtils.isEmpty(selinuxLabel)
                        ? getString(R.string.value_pending) : selinuxLabel);
            });
        });
    }

    private static int avatarFor(GameServer server) {
        if (server == null) return R.drawable.bg_avatar_neutral;
        switch (server) {
            case CHINA_OFFICIAL:
                return R.drawable.bg_avatar_official;
            case CHINA_BILIBILI:
                return R.drawable.bg_avatar_bilibili;
            case GLOBAL:
            default:
                return R.drawable.bg_avatar_global;
        }
    }

    /** Tints a status pill with the same accent used for its label (Aurora 14% wash). */
    private void applyStatusPill(TextView view, int color) {
        GradientDrawable pill = new GradientDrawable();
        pill.setShape(GradientDrawable.RECTANGLE);
        pill.setCornerRadius(dp(100));
        pill.setColor(ColorUtils.setAlphaComponent(color, 0x24));
        view.setBackground(pill);
    }

    @Override
    protected void onPause() {
        AppLogger.debug("Activity", "MainActivity onPause");
        activityResumed = false;
        stopSystemLoadMonitor();
        super.onPause();
    }

    private String getGameVersion(GameServer server) {
        try {
            PackageInfo info;
            if (Build.VERSION.SDK_INT >= 33) {
                info = getPackageManager().getPackageInfo(
                        server.getPackageName(), PackageManager.PackageInfoFlags.of(0));
            } else {
                //noinspection deprecation
                info = getPackageManager().getPackageInfo(server.getPackageName(), 0);
            }
            String version = info.versionName;
            if (TextUtils.isEmpty(version)) return getString(R.string.unknown_value);
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("(\\d+)\\.(\\d+)")
                    .matcher(version);
            return matcher.find() ? matcher.group(1) + "." + matcher.group(2) : version;
        } catch (PackageManager.NameNotFoundException error) {
            return getString(R.string.unknown_value);
        }
    }

    private String serverDisplayName(GameServer server) {
        if (server == null) return getString(R.string.current_target_none);
        switch (server) {
            case CHINA_OFFICIAL:
                return getString(R.string.server_china_official);
            case CHINA_BILIBILI:
                return getString(R.string.server_china_bilibili);
            case GLOBAL:
            default:
                return getString(R.string.server_global);
        }
    }

    private String presetDisplayName(QualityPreset preset) {
        if (preset == null) return getString(R.string.preset_medium);
        switch (preset) {
            case LOW:
                return getString(R.string.preset_low);
            case HIGH:
                return getString(R.string.preset_high);
            case MEDIUM:
            default:
                return getString(R.string.preset_medium);
        }
    }

    private void showReadyPermission(CharSequence modeText) {
        permissionModeIcon.setImageResource(R.drawable.ic_check);
        tint(permissionModeIcon, R.color.wuwa_success);
        permissionModeStatus.setText(modeText);
        permissionModeStatus.setTextColor(resolveStatusColor(
                permissionModeStatus, R.color.wuwa_success));
    }

    /** 权限不足时的标题样式：红色警示图标 + 错误色文字。 */
    private void showBlockedPermission(CharSequence modeText) {
        permissionModeIcon.setImageResource(R.drawable.ic_warning);
        tint(permissionModeIcon, R.color.wuwa_error);
        permissionModeStatus.setText(modeText);
        permissionModeStatus.setTextColor(resolveStatusColor(
                permissionModeStatus, R.color.wuwa_error));
    }

    /** 配置页 Root 方案：LSPosed 横幅 + 可交互性统一由这里决定。 */
    private void applyRootAvailability(boolean rootGranted, boolean lspActive) {
        if (configStatusPresenter == null) return;
        configStatusPresenter.render(
                rootGranted,
                lspActive,
                lspState,
                ForceQualityController.isEnabled(preferences));
    }

    /** 探测 LSPosed 接管状态；结果直接驱动首页标题与配置页置灰。 */
    private void refreshLspStateAsync() {
        if (repository == null || destroyed) return;
        final GameServer server = selectedServer;
        if (server == null) {
            lspState = LspState.unknown();
            refreshUi();
            return;
        }
        // Root 就绪前后会各触发一次探测，用代次号只采纳最后一次结果。
        final int generation = ++lspProbeGeneration;
        worker.execute(() -> {
            LspState state;
            try {
                state = repository.probeLspState(server);
            } catch (Exception error) {
                AppLogger.warn("LSP", "LSPosed 状态探测失败：" + error.getMessage());
                state = LspState.unknown();
            }
            final LspState result = state;
            mainHandler.post(() -> {
                if (destroyed || generation != lspProbeGeneration) return;
                lspState = result;
                refreshUi();
            });
        });
    }

    private boolean validateOperation(GameServer server, boolean needsPreset) {
        if (server == null) {
            showError(getString(R.string.no_game));
            return false;
        }
        if (!privilegeState.isReady()) {
            showError(getString(R.string.permission_required));
            return false;
        }
        if (needsPreset && !presetsReady) {
            showError(getString(R.string.preset_missing));
            return false;
        }
        return true;
    }

    private void finishOperation() {
        operationRunning = false;
        dismissProgress();
        refreshUi();
    }

    private void showSuccessDialog() {
        showPanelDialog(
                getString(R.string.dialog_completed),
                getString(R.string.operation_success),
                DialogTone.SUCCESS,
                0,
                null,
                R.string.done,
                null,
                false);
    }

    private void shareLogs(List<Uri> uris) {
        if (uris == null || uris.isEmpty()) {
            Toast.makeText(this, R.string.log_share_failed, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Intent share;
            if (uris.size() == 1) {
                share = new Intent(Intent.ACTION_SEND)
                        .putExtra(Intent.EXTRA_STREAM, uris.get(0));
            } else {
                share = new Intent(Intent.ACTION_SEND_MULTIPLE)
                        .putParcelableArrayListExtra(
                                Intent.EXTRA_STREAM, new ArrayList<>(uris));
            }
            share.setType("text/plain");
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ClipData clipData = ClipData.newRawUri("Wuwa CFBP log", uris.get(0));
            for (int i = 1; i < uris.size(); i++) {
                clipData.addItem(new ClipData.Item(uris.get(i)));
            }
            share.setClipData(clipData);
            AppLogger.info("Logs", "分享日志，数量=" + uris.size());
            startActivity(Intent.createChooser(
                    share, getString(R.string.log_share_chooser)));
        } catch (RuntimeException error) {
            AppLogger.error("Logs", "分享日志失败", error);
            Toast.makeText(this, R.string.log_share_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void openAnnouncementCenter() {
        remoteNoticeController.openAnnouncementCenter();
    }

    private void checkRemoteUpdates(boolean userInitiated) {
        remoteNoticeController.checkUpdates(userInitiated);
    }

    private boolean isRemoteNoticeConfigured() {
        return remoteNoticeController != null && remoteNoticeController.isConfigured();
    }

    private void updateRemoteFrameworkStatus() {
        if (remoteNoticeController != null) remoteNoticeController.updateUnconfiguredStatus();
    }

    private void setUpdateStatusText(CharSequence status) {
        if (settingsUpdateStatus != null) setAnimatedText(settingsUpdateStatus, status);
    }

    @SuppressLint("InlinedApi")
    private CharSequence styledAnnouncementBody(RemoteNoticePayload.Announcement announcement) {
        return com.wuwa.config.manager.ui.presenter.RemoteNoticeFormatter
                .styledBody(this, announcement);
    }

    private boolean isSafeHttpsUrl(String rawUrl) {
        if (TextUtils.isEmpty(rawUrl)) return false;
        Uri uri = Uri.parse(rawUrl.trim());
        return "https".equalsIgnoreCase(uri.getScheme()) && !TextUtils.isEmpty(uri.getHost());
    }

    private void openAnnouncementAction(RemoteNoticePayload.Announcement announcement) {
        if (!announcement.isActionConfirm()) {
            openExternalLink(announcement.getActionUrl(), false);
            return;
        }
        Uri uri = Uri.parse(announcement.getActionUrl());
        showPanelDialog(
                getString(R.string.external_link_confirmation_title),
                getString(R.string.external_link_confirmation_message, uri.getHost()),
                DialogTone.INFO,
                R.string.cancel,
                null,
                R.string.continue_open,
                () -> openExternalLink(announcement.getActionUrl(), false),
                false);
    }

    private void showRemoteUpdate(RemoteNoticePayload.Update update) {
        String version = displayRemoteVersion(update);
        boolean mandatory = remoteNoticeController.isMandatoryUpdate(update);
        if (mandatory && mandatoryUpdateDialog != null
                && mandatoryUpdateDialog.isShowing()) return;
        String title = TextUtils.isEmpty(update.getTitle())
                ? getString(R.string.update_available_format, version) : update.getTitle();
        String content = TextUtils.isEmpty(update.getContent())
                ? getString(R.string.update_available_format, version) : update.getContent();
        View panel = getLayoutInflater().inflate(R.layout.dialog_remote_update, null, false);
        ((TextView) panel.findViewById(R.id.remote_update_title)).setText(title);
        ((TextView) panel.findViewById(R.id.remote_update_badge)).setText(
                mandatory ? R.string.required_update : R.string.optional_update);
        ((TextView) panel.findViewById(R.id.remote_update_current_version)).setText(
                getString(R.string.version_with_code,
                        BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
        ((TextView) panel.findViewById(R.id.remote_update_target_version)).setText(
                getString(R.string.version_with_code,
                        version, update.getLatestVersionCode()));
        ((TextView) panel.findViewById(R.id.remote_update_content)).setText(content);
        setOptionalUpdateDetail(panel, R.id.remote_update_published,
                TextUtils.isEmpty(update.getPublishedAt()) ? ""
                        : getString(R.string.update_published_detail,
                                formatNoticeTimestamp(update.getPublishedAt())));
        setOptionalUpdateDetail(panel, R.id.remote_update_size,
                update.getApkSizeBytes() <= 0L ? ""
                        : getString(R.string.update_size_detail,
                                formatFileSize(update.getApkSizeBytes())));
        String downloadChannel = displayRemoteDownloadChannel(update);
        setOptionalUpdateDetail(panel, R.id.remote_update_channel,
                TextUtils.isEmpty(downloadChannel) ? ""
                        : getString(R.string.update_channel_detail, downloadChannel));
        setOptionalUpdateDetail(panel, R.id.remote_update_sha256,
                TextUtils.isEmpty(update.getSha256()) ? ""
                        : getString(R.string.update_sha256_detail,
                                abbreviateHash(update.getSha256())));

        MaterialButton ignore = panel.findViewById(R.id.remote_update_ignore);
        MaterialButton secondary = panel.findViewById(R.id.remote_update_secondary);
        MaterialButton primary = panel.findViewById(R.id.remote_update_primary);
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setView(panel)
                .setCancelable(!mandatory)
                .create();
        dialog.setCanceledOnTouchOutside(!mandatory);
        ignore.setVisibility(mandatory ? View.GONE : View.VISIBLE);
        ignore.setOnClickListener(view -> {
            remoteNoticeController.ignoreUpdate(update.getLatestVersionCode());
            dialog.dismiss();
        });
        secondary.setText(mandatory ? R.string.refresh_update_status : R.string.later);
        secondary.setOnClickListener(view -> {
            if (mandatory) {
                checkRemoteUpdates(true);
            } else {
                dialog.dismiss();
            }
        });
        primary.setOnClickListener(view -> {
            openExternalLink(update.getUrl(), false);
            if (!mandatory) dialog.dismiss();
        });
        dialog.setOnDismissListener(ignored -> {
            if (mandatoryUpdateDialog == dialog) mandatoryUpdateDialog = null;
        });
        dialog.show();
        capDialogScrollArea(panel.findViewById(R.id.remote_update_scroll), 0.38f, 320);
        if (mandatory) mandatoryUpdateDialog = dialog;
        animateDialogEntrance(dialog);
    }

    private void setOptionalUpdateDetail(View panel, int viewId, String value) {
        TextView view = panel.findViewById(viewId);
        if (TextUtils.isEmpty(value)) {
            view.setVisibility(View.GONE);
        } else {
            view.setText(value);
            view.setVisibility(View.VISIBLE);
        }
    }

    private String formatFileSize(long bytes) {
        return com.wuwa.config.manager.ui.presenter.RemoteNoticeFormatter.fileSize(bytes);
    }

    private String abbreviateHash(String hash) {
        return com.wuwa.config.manager.ui.presenter.RemoteNoticeFormatter.abbreviateHash(hash);
    }

    private String displayRemoteVersion(RemoteNoticePayload.Update update) {
        return com.wuwa.config.manager.ui.presenter.RemoteNoticeFormatter.version(update);
    }

    /**
     * The download channel is presentation metadata, not trusted UI text. Older
     * manifests were once saved through a non-UTF-8 Windows code page and turned
     * "UC网盘" into mojibake. Recognise UC links/labels and render a localised,
     * app-owned label so a malformed manifest cannot corrupt the dialog again.
     */
    private String displayRemoteDownloadChannel(RemoteNoticePayload.Update update) {
        return com.wuwa.config.manager.ui.presenter.RemoteNoticeFormatter.downloadChannel(this, update);
    }

    private AlertDialog buildRemoteNoticeDialog(
            int iconResource,
            CharSequence title,
            CharSequence metadata,
            CharSequence badge,
            CharSequence body,
            boolean mandatory,
            CharSequence positiveText,
            Runnable positiveAction,
            int negativeText,
            Runnable negativeAction) {
        return ensureRemoteNoticeDialogs().build(iconResource, title, metadata, badge, body,
                mandatory, positiveText, positiveAction, negativeText, negativeAction);
    }

    private void showRemoteAnnouncementCenter(
            List<RemoteNoticePayload.Announcement> announcements) {
        ensureRemoteNoticeDialogs().showAnnouncementCenter(announcements);
    }

    private void showRemoteAnnouncement(RemoteNoticePayload.Announcement announcement) {
        ensureRemoteNoticeDialogs().showAnnouncement(announcement);
    }

    private com.wuwa.config.manager.ui.presenter.RemoteNoticeDialogs
            ensureRemoteNoticeDialogs() {
        if (remoteNoticeDialogs == null) {
            remoteNoticeDialogs = new com.wuwa.config.manager.ui.presenter.RemoteNoticeDialogs(
                    this, ensureDialogFactory(),
                    new com.wuwa.config.manager.ui.presenter.RemoteNoticeDialogs.Host() {
                        @Override
                        public String formatTimestamp(String raw) {
                            return formatNoticeTimestamp(raw);
                        }

                        @Override
                        public boolean isSafeUrl(String rawUrl) {
                            return isSafeHttpsUrl(rawUrl);
                        }

                        @Override
                        public CharSequence styledBody(
                                RemoteNoticePayload.Announcement announcement) {
                            return styledAnnouncementBody(announcement);
                        }

                        @Override
                        public void onAnnouncementShown(
                                RemoteNoticePayload.Announcement announcement) {
                            remoteNoticeController.markAnnouncementShown(announcement);
                        }

                        @Override
                        public void openAnnouncementAction(
                                RemoteNoticePayload.Announcement announcement) {
                            openAnnouncementAction(announcement);
                        }
                    });
        }
        return remoteNoticeDialogs;
    }

    private void openConfiguredLink(String url) {
        if (TextUtils.isEmpty(url == null ? "" : url.trim())) {
            showPanelDialog(
                    getString(R.string.support_link_unconfigured_title),
                    getString(R.string.support_link_unconfigured_message),
                    DialogTone.INFO, 0, null, R.string.done, null, false);
            return;
        }
        openExternalLink(url, true);
    }

    private void installVersionTripleTap(View versionView) {
        installVersionTripleTap(versionView, null);
    }

    private void installVersionTripleTap(View versionView, Runnable singleTapAction) {
        final int[] tapCount = {0};
        final long[] firstTapTime = {0L};
        versionView.setOnClickListener(view -> {
            long now = SystemClock.elapsedRealtime();
            if (firstTapTime[0] == 0L
                    || now - firstTapTime[0] > VERSION_TRIPLE_TAP_WINDOW_MS) {
                firstTapTime[0] = now;
                tapCount[0] = 1;
            } else {
                tapCount[0]++;
            }

            if (tapCount[0] >= 3) {
                tapCount[0] = 0;
                firstTapTime[0] = 0L;
                openExternalLink(RANDOM_GAME_OFFICIAL_URLS[
                        java.util.concurrent.ThreadLocalRandom.current().nextInt(
                                RANDOM_GAME_OFFICIAL_URLS.length)], false);
                return;
            }

            if (tapCount[0] == 1 && singleTapAction != null && !destroyed) {
                singleTapAction.run();
            }
        });
    }

    private boolean openExternalLink(String rawUrl, boolean allowAppSchemes) {
        if (TextUtils.isEmpty(rawUrl)) {
            showPanelDialog(
                    getString(R.string.support_link_unconfigured_title),
                    getString(R.string.support_link_unconfigured_message),
                    DialogTone.INFO, 0, null, R.string.done, null, false);
            return false;
        }
        Uri uri = Uri.parse(rawUrl.trim());
        String scheme = uri.getScheme();
        boolean safeWeb = "https".equalsIgnoreCase(scheme);
        boolean safeApp = allowAppSchemes && ("bilibili".equalsIgnoreCase(scheme)
                || "mqqapi".equalsIgnoreCase(scheme));
        if (!safeWeb && !safeApp) {
            showPanelDialog(
                    getString(R.string.link_open_failed),
                    getString(R.string.link_open_failed),
                    DialogTone.WARNING, 0, null, R.string.done, null, false);
            return false;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
            return true;
        } catch (RuntimeException error) {
            showPanelDialog(
                    getString(R.string.link_open_failed),
                    getString(R.string.link_open_failed),
                    DialogTone.WARNING, 0, null, R.string.done, null, false);
            return false;
        }
    }

    @SuppressLint("InlinedApi")
    private AlertDialog showPanelDialog(
            CharSequence title,
            CharSequence message,
            DialogTone tone,
            int negativeText,
            Runnable negativeAction,
            int positiveText,
            Runnable positiveAction,
            boolean destructive) {
        return ensureDialogFactory().showPanel(
                title, message,
                com.wuwa.config.manager.ui.presenter.DialogFactory.Tone.valueOf(tone.name()),
                negativeText, negativeAction, positiveText, positiveAction, destructive);
    }

    private AlertDialog showChoicePanel(
            CharSequence title,
            CharSequence description,
            CharSequence[] labels,
            CharSequence[] details,
            int[] icons,
            ChoiceAction choiceAction) {
        return ensureDialogFactory().showChoice(
                title, description, labels, details, icons,
                index -> choiceAction.onChoice(index));
    }

    private com.wuwa.config.manager.ui.presenter.DialogFactory ensureDialogFactory() {
        if (dialogFactory == null) {
            dialogFactory = new com.wuwa.config.manager.ui.presenter.DialogFactory(
                    this,
                    new com.wuwa.config.manager.ui.presenter.DialogFactory.Host() {
                        @Override
                        public int dp(int value) {
                            return MainActivity.this.dp(value);
                        }

                        @Override
                        public boolean animationsEnabled() {
                            return MainActivity.this.animationsEnabled();
                        }

                        @Override
                        public boolean destroyed() {
                            return destroyed;
                        }

                        @Override
                        public android.animation.TimeInterpolator exit() {
                            return exitMotion;
                        }

                        @Override
                        public android.animation.TimeInterpolator emphasized() {
                            return emphasizedMotion;
                        }

                        @Override
                        public void applyAdaptiveDialogWindow(android.app.Dialog dialog) {
                            MainActivity.this.applyAdaptiveDialogWindow(dialog);
                        }

                        @Override
                        public int resolveStatusColor(View view, int colorResource) {
                            return MainActivity.this.resolveStatusColor(view, colorResource);
                        }
                    });
        }
        return dialogFactory;
    }

    private void showProgress(String message) {
        dismissProgress();
        View content = getLayoutInflater().inflate(R.layout.dialog_progress, null, false);
        TextView label = content.findViewById(R.id.progress_message);
        label.setText(message);

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setView(content)
                .setCancelable(false)
                .create();
        dialog.setCanceledOnTouchOutside(false);
        progressDialog = dialog;
        dialog.show();
        animateDialogEntrance(dialog);
    }

    private void dismissProgress() {
        if (progressDialog == null) return;
        progressDialog.dismiss();
        progressDialog = null;
    }

    private void showError(String message) {
        AppLogger.error("UI", "向用户显示错误：" + message, null);
        boolean connectionProblem = message.contains("Shizuku")
                || message.contains("Root")
                || message.contains("权限")
                || message.contains("共享存储");
        showPanelDialog(
                getString(R.string.operation_failed),
                message,
                DialogTone.ERROR,
                connectionProblem ? R.string.done : 0,
                null,
                connectionProblem ? R.string.open_permission_settings : R.string.done,
                connectionProblem
                        ? () -> bottomNavigation.setSelectedItemId(R.id.navigation_settings)
                        : null,
                false);
    }

    private boolean animationsEnabled() {
        if (Build.VERSION.SDK_INT >= 26) return ValueAnimator.areAnimatorsEnabled();
        try {
            return Settings.Global.getFloat(
                    getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f;
        } catch (RuntimeException ignored) {
            return true;
        }
    }

    private void animateDialogEntrance(Dialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        applyAdaptiveDialogWindow(dialog);
        View decor = dialog.getWindow().getDecorView();
        UiAccessibility.apply(decor);
        InteractiveMotion.install(decor, animationsEnabled());
        if (!animationsEnabled()) return;
        decor.animate().cancel();
        decor.setAlpha(0f);
        decor.setScaleX(0.96f);
        decor.setScaleY(0.96f);
        decor.setTranslationY(dp(18));
        decor.post(() -> decor.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(260L)
                .setInterpolator(emphasizedMotion)
                .start());
        InteractiveMotion.revealContent(decor, dp(10), 75L);
    }

    private void dismissDialogAnimated(Dialog dialog, Runnable afterDismiss) {
        if (dialog == null || !dialog.isShowing() || !animationsEnabled()
                || dialog.getWindow() == null) {
            if (dialog != null && dialog.isShowing()) dialog.dismiss();
            if (afterDismiss != null && !destroyed) afterDismiss.run();
            return;
        }
        View decor = dialog.getWindow().getDecorView();
        decor.animate().cancel();
        decor.animate()
                .alpha(0f)
                .scaleX(0.98f)
                .scaleY(0.98f)
                .translationY(dp(8))
                .setDuration(130L)
                .setInterpolator(exitMotion)
                .withEndAction(() -> {
                    if (dialog.isShowing()) dialog.dismiss();
                    if (afterDismiss != null && !destroyed) afterDismiss.run();
                })
                .start();
    }

    /**
     * Give every custom dialog the same safe width instead of relying on the
     * device/OEM AlertDialog minimum width. The latter varies considerably with
     * display zoom, font scale and vendor themes and was the source of several
     * narrow or over-wide layouts on user devices.
     */
    private void applyAdaptiveDialogWindow(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        float widthDp = screenWidth / getResources().getDisplayMetrics().density;
        int horizontalMargin = dp(widthDp < 360f ? 12 : 20);
        int maxWidth = dp(screenWidth > screenHeight ? 720 : 560);
        int availableWidth = Math.max(dp(240), screenWidth - horizontalMargin * 2);
        window.setLayout(Math.min(availableWidth, maxWidth), ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** Caps variable-length dialog content to the current screen and keeps it scrollable. */
    private void capDialogScrollArea(View scrollView, float screenFraction, int maxHeightDp) {
        if (scrollView == null || scrollView.getVisibility() == View.GONE) return;
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int cap = Math.min(dp(maxHeightDp), Math.max(dp(120), (int) (screenHeight * screenFraction)));
        scrollView.post(() -> {
            if (destroyed || scrollView.getVisibility() == View.GONE) return;
            ViewGroup.LayoutParams params = scrollView.getLayoutParams();
            int measured = scrollView.getMeasuredHeight();
            if (measured <= 0 || measured > cap || params.height > cap) {
                params.height = cap;
                scrollView.setLayoutParams(params);
            }
        });
    }

    private void animateListChildren(LinearLayout list) {
        if (!animationsEnabled() || list == null) return;
        InteractiveMotion.revealContent(list, dp(10), 45L);
    }

    private void setStatus(TextView view, int textResource, int colorResource) {
        setStatus(view, getString(textResource), colorResource);
    }

    private void setStatus(TextView view, CharSequence text, int colorResource) {
        CharSequence previousText = view.getText();
        int previousColor = view.getCurrentTextColor();
        int resolvedColor = resolveStatusColor(view, colorResource);
        view.setText(text);
        view.setTextColor(resolvedColor);
        if (animationsEnabled()
                && (!TextUtils.equals(previousText, view.getText())
                || previousColor != resolvedColor)) {
            InteractiveMotion.animateStatusChange(view);
        }
    }

    private void setAnimatedText(TextView view, CharSequence text) {
        if (view == null || TextUtils.equals(view.getText(), text)) return;
        view.setText(text);
        if (animationsEnabled()) InteractiveMotion.animateStatusChange(view);
    }

    private void tint(ImageView view, int colorResource) {
        int color = resolveStatusColor(view, colorResource);
        view.setImageTintList(ColorStateList.valueOf(color));
        // The shield sits in an oval halo; tint the halo with the same accent so the card reads
        // like the aurora status mark instead of a permanently violet badge.
        if (view.getParent() instanceof View) {
            ((View) view.getParent()).setBackgroundTintList(
                    ColorStateList.valueOf(ColorUtils.setAlphaComponent(color, 0x24)));
        }
    }

    private int resolveStatusColor(View view, int colorResource) {
        if (colorResource == R.color.wuwa_primary) {
            return MaterialColors.getColor(
                    view, androidx.appcompat.R.attr.colorPrimary, getColor(colorResource));
        }
        if (colorResource == R.color.wuwa_on_surface_variant) {
            return MaterialColors.getColor(view,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                    getColor(colorResource));
        }
        if (colorResource == R.color.wuwa_error) {
            return MaterialColors.getColor(
                    view, androidx.appcompat.R.attr.colorError, getColor(colorResource));
        }
        if (colorResource == R.color.wuwa_success) {
            return getColor(colorResource);
        }
        if (colorResource == R.color.wuwa_success_container) {
            return getColor(colorResource);
        }
        return getColor(colorResource);
    }

    private static String safeMessage(Throwable error) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty()
                ? error.getClass().getSimpleName() : message;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        double value = bytes / 1024d;
        if (value < 1024d) return String.format(Locale.getDefault(), "%.1f KB", value);
        value /= 1024d;
        if (value < 1024d) return String.format(Locale.getDefault(), "%.1f MB", value);
        value /= 1024d;
        return String.format(Locale.getDefault(), "%.2f GB", value);
    }

    /** 设置页公告：直接展示最新一条公告的标题与内容；没有公告时显示「暂无公告」。 */
    private void renderSettingsAnnouncement() {
        if (announcementTitle == null) return;
        String title = null;
        String content = "";
        try {
            java.util.List<RemoteNoticePayload.Announcement> list = remoteNoticeController == null
                    ? latestAnnouncements : remoteNoticeController.currentAnnouncements();
            if (list != null && !list.isEmpty()) {
                RemoteNoticePayload.Announcement first = list.get(0);
                if (first != null) {
                    title = first.getTitle();
                    content = first.getContent();
                }
            }
        } catch (Exception error) {
            AppLogger.warn("Announcement", "读取公告失败：" + error.getMessage());
        }
        if (title == null || title.trim().isEmpty()) {
            announcementTitle.setText(R.string.announcement_empty);
            announcementStatus.setText(content == null || content.trim().isEmpty()
                    ? "" : content.trim());
        } else {
            announcementTitle.setText(title.trim());
            announcementStatus.setText(content == null || content.trim().isEmpty()
                    ? "" : content.trim());
        }
    }

    /** 顶部旧浮条不再显示；只更新底部「应用修改」按钮的待确认数量。 */
    private void updateApplyBar(int count) {
        pendingChangesBackCallback.setEnabled(qualityParameterController != null
                && qualityParameterController.hasPending());
        if (applyChangesBar != null) applyChangesBar.update(count);
        MaterialButton confirm = findViewById(R.id.confirm_modifications_button);
        if (confirm != null) {
            confirm.setText(count > 0
                    ? getString(R.string.apply_changes_count, count)
                    : getString(R.string.apply_changes));
        }
    }

    private void showDiscardPendingDialog() {
        int count = qualityParameterController.pendingCount();
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.apply_changes_discard_title)
                .setMessage(getString(R.string.apply_changes_discard_message, count))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.apply_changes_discard,
                        (dialog, which) -> qualityParameterController.discardPending())
                .show();
    }

    @Override
    protected void onDestroy() {
        AppLogger.info("Activity", "MainActivity onDestroy");
        destroyed = true;        stopSystemLoadMonitor();
        if (configurationOperationsController != null) {
            configurationOperationsController.destroy();
        }
        if (forceQualityController != null) forceQualityController.destroy();
        if (qualityParameterController != null) qualityParameterController.destroy();
        if (remoteNoticeController != null) remoteNoticeController.destroy();
        dismissProgress();
        worker.shutdownNow();
        if (privilegeManager != null) {
            // App-scoped manager: drop this activity as a listener, never shut the shared session.
            privilegeManager.setListener(null);
        }
        super.onDestroy();
    }

    private final class RemoteNoticeHost implements RemoteNoticeController.Host {
        @Override
        public String string(int resourceId) {
            return getString(resourceId);
        }

        @Override
        public String string(int resourceId, Object... arguments) {
            return getString(resourceId, arguments);
        }

        @Override
        public String displayRemoteVersion(RemoteNoticePayload.Update update) {
            return MainActivity.this.displayRemoteVersion(update);
        }

        @Override
        public void setAnnouncementStatus(CharSequence status) {
            renderSettingsAnnouncement();
            if (announcementStatus != null) setAnimatedText(announcementStatus, status);
        }

        @Override
        public void setUpdateStatus(CharSequence status) {
            setUpdateStatusText(status);
        }

        @Override
        public void showServiceUnconfigured() {
            showPanelDialog(
                    getString(R.string.announcement_service_unconfigured_title),
                    getString(R.string.announcement_service_unconfigured_message),
                    DialogTone.INFO,
                    0,
                    null,
                    R.string.done,
                    null,
                    false);
        }

        @Override
        public void showRequestFailure(String detail) {
            showPanelDialog(
                    getString(R.string.update_check_failed),
                    getString(R.string.update_check_failed_message_detail, detail),
                    DialogTone.WARNING,
                    0,
                    null,
                    R.string.done,
                    null,
                    false);
        }

        @Override
        public void showAnnouncementCenterEmpty() {
            showPanelDialog(
                    getString(R.string.announcement_center),
                    getString(R.string.announcement_empty),
                    DialogTone.INFO,
                    0,
                    null,
                    R.string.done,
                    null,
                    false);
        }

        @Override
        public void showUnconfirmedUpdateStatus() {
            showPanelDialog(
                    getString(R.string.update_check_unconfirmed_title),
                    getString(R.string.update_check_unconfirmed_message),
                    DialogTone.WARNING,
                    0,
                    null,
                    R.string.done,
                    null,
                    false);
        }

        @Override
        public void showNoUpdateMessage() {
            Snackbar.make(
                    settingsPage,
                    getString(
                            R.string.no_update_message,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE),
                    Snackbar.LENGTH_SHORT)
                    .show();
        }


        @Override
        public void dismissMandatoryUpdate() {
            if (mandatoryUpdateDialog == null) return;
            mandatoryUpdateDialog.dismiss();
            mandatoryUpdateDialog = null;
        }

        @Override
        public void showAnnouncement(RemoteNoticePayload.Announcement announcement) {
            MainActivity.this.showRemoteAnnouncement(announcement);
        }

        @Override
        public void showAnnouncements(List<RemoteNoticePayload.Announcement> announcements) {
            MainActivity.this.showRemoteAnnouncementCenter(announcements);
        }

        @Override
        public void showUpdate(RemoteNoticePayload.Update update) {
            MainActivity.this.showRemoteUpdate(update);
        }
    }

    private final class ForceQualityHost implements ForceQualityController.Host {

        @Override
        public GameServer selectedServer() {
            return selectedServer;
        }

        @Override
        public boolean isInstalled(GameServer server) {
            return installedServers.contains(server);
        }

        @Override
        public void showError(String message) {
            MainActivity.this.showError(message);
        }

        @Override
        public void onEnabledChanged(boolean enabled) {
            runOnUiThread(() -> {
                refreshUi();
                refreshLspStateAsync();
            });
        }
    }

    /** Host bridge for the parameter page: server state, errors and the value chooser. */
    private final class QualityParameterHost implements QualityParameterController.Host {
        @Override
        public GameServer selectedServer() {
            return selectedServer;
        }

        @Override
        public void onPendingChanged(int count) {
            runOnUiThread(() -> updateApplyBar(count));
        }

        @Override
        public boolean isInstalled(GameServer server) {
            return installedServers.contains(server);
        }

        @Override
        public boolean isBusy() {
            return operationRunning;
        }

        @Override
        public void showError(String message) {
            MainActivity.this.showError(message);
        }
    }

    private final class ConfigurationOperationsHost
            implements ConfigurationOperationsController.Host {
        @Override
        public GameServer selectedServer() {
            return selectedServer;
        }

        @Override
        public QualityPreset selectedPreset() {
            return selectedPreset;
        }

        @Override
        public boolean isInstalled(GameServer server) {
            return installedServers.contains(server);
        }

        @Override
        public boolean validateOperation(GameServer server, boolean needsPreset) {
            return MainActivity.this.validateOperation(server, needsPreset);
        }

        @Override
        public String serverDisplayName(GameServer server) {
            return MainActivity.this.serverDisplayName(server);
        }

        @Override
        public String presetDisplayName(QualityPreset preset) {
            return MainActivity.this.presetDisplayName(preset);
        }

        @Override
        public String string(int resourceId) {
            return getString(resourceId);
        }

        @Override
        public String string(int resourceId, Object... arguments) {
            return getString(resourceId, arguments);
        }

        @Override
        public void showConfirmation(
                String title, String message, int positiveButtonText, Runnable positiveAction) {
            showPanelDialog(
                    title,
                    message,
                    DialogTone.WARNING,
                    R.string.cancel,
                    null,
                    positiveButtonText,
                    positiveAction,
                    false);
        }

        @Override
        public void beginOperation(String progressMessage) {
            operationRunning = true;
            refreshUi();
            showProgress(progressMessage);
        }

        @Override
        public void finishOperation() {
            MainActivity.this.finishOperation();
        }

        @Override
        public void onModificationsCleared() {
            if (forceQualityController != null) forceQualityController.resetAfterClear();
            if (qualityParameterController != null) qualityParameterController.clearAll();
        }

        @Override
        public void showOperationSuccess() {
            showSuccessDialog();
        }

        @Override
        public void showSuccess(String title, String message) {
            showPanelDialog(
                    title,
                    message,
                    DialogTone.SUCCESS,
                    0,
                    null,
                    R.string.done,
                    null,
                    false);
        }

        @Override
        public void showError(String message) {
            MainActivity.this.showError(message);
        }

        @Override
        public void startGame(GameServer server) {
            MainActivity.this.startGame(server);
        }
    }

    private interface ChoiceAction {
        void onChoice(int index);
    }

    private enum DialogTone {
        INFO,
        SUCCESS,
        WARNING,
        ERROR
    }
}
