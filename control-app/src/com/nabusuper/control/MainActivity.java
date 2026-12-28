package com.nabusuper.control;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.nabusuper.control.DesignTokens.*;
import static com.nabusuper.control.I18n.t;
import static com.nabusuper.control.I18n.tf;

/**
 * NabuSuper Control: Operate-mode native hardware tuner & Game Mode manager for Xiaomi Pad 5 (nabu).
 * Responsive shell: left structural navigation rail (>=840dp landscape) or bottom bar (<840dp portrait).
 */
public final class MainActivity extends Activity {

    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_GAMES    = 1;
    private static final int TAB_TUNING   = 2;
    private static final int TAB_VIDEO    = 3;
    private static final int TAB_DISPLAY  = 4;

    private static final int[] NAV_ICONS = {
            R.drawable.ic_nav_overview,
            R.drawable.ic_nav_games,
            R.drawable.ic_nav_tuning,
            R.drawable.ic_nav_video,
            R.drawable.ic_nav_display
    };
    private static String navLabelFull(int idx) {
        switch (idx) {
            case TAB_OVERVIEW: return t("Обзор", "Overview");
            case TAB_GAMES:    return t("Игры", "Games");
            case TAB_TUNING:   return t("Режим игры", "Kernel");
            case TAB_VIDEO:    return t("Видео", "Video");
            case TAB_DISPLAY:  return t("Дисплей и питание", "Display & Power");
            default:           return "";
        }
    }

    private static String navLabelShort(int idx) {
        switch (idx) {
            case TAB_OVERVIEW: return t("Обзор", "Home");
            case TAB_GAMES:    return t("Игры", "Games");
            case TAB_TUNING:   return t("Режим", "Kernel");
            case TAB_VIDEO:    return t("Видео", "Video");
            case TAB_DISPLAY:  return t("Дисплей", "Power");
            default:           return "";
        }
    }

    private static final class AppEntry {
        final String pkg;
        final String label;
        final Drawable icon;
        final boolean installed;

        AppEntry(String pkg, String label, Drawable icon, boolean installed) {
            this.pkg = pkg;
            this.label = label;
            this.icon = icon;
            this.installed = installed;
        }
    }

    private final ExecutorService pollExec = Executors.newSingleThreadExecutor();
    private final ExecutorService ioExec = Executors.newSingleThreadExecutor();
    private final ExecutorService pmExec = Executors.newSingleThreadExecutor();
    private final ExecutorService otaExec = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private int currentTab = TAB_OVERVIEW;
    private boolean isWideLayout = false;
    private boolean activityVisible = false;
    private boolean initialSnapshotLoaded = false;
    private volatile boolean pollInFlight = false;
    private volatile int mutationGen = 0;
    private boolean appsLoaded = false;
    private boolean appsLoading = false;
    private boolean showOnlySelected = false;
    private String searchQuery = "";
    private boolean showOnlySelectedVideos = false;
    private String videoSearchQuery = "";

    private KernelBridge.Snapshot lastSnap = new KernelBridge.Snapshot();
    private final Set<String> selectedGames = new LinkedHashSet<>();
    private final Set<String> selectedVideos = new LinkedHashSet<>();
    private final List<AppEntry> installedApps = new ArrayList<>();

    private int insetTop = 0, insetBottom = 0, insetLeft = 0, insetRight = 0;

    // Shell views
    private FrameLayout rootHost;
    private LinearLayout contentColumn;
    private ScrollView contentScroll;
    private final View[] navButtons = new View[5];
    private final ImageView[] navIconViews = new ImageView[5];
    private final TextView[] navLabelViews = new TextView[5];
    private TextView railStatusSub;
    private TextView railFooterInfo;
    private TextView topBarBadge;
    private LinearLayout bannerBox;
    private TextView bannerText;
    private TextView bannerKsuBtn;
    private TextView bannerRetryBtn;
    private final Runnable hideBannerTask = () -> {
        if (bannerBox != null) bannerBox.setVisibility(View.GONE);
    };

    // Overview live bindings
    private TextView ovStatePill;
    private TextView ovActivePkg;
    private TextView ovActiveDetail;
    private TactileSwitch ovAutoSwitch;
    private TextView ovReclaimBtn;
    private TextView ovCpu0, ovCpu4, ovCpu7, ovGpu, ovAdreno, ovBus;
    private TextView ovRam, ovZram, ovReclaimed, ovBoard, ovBattery, ovGamesCount;
    private TextView ovBatHealthBadge, ovBatCapRow, ovBatCyclesRow, ovBatVoltRow, ovBatChargerRow, ovBatResRow;
    private View ovBatBarFill, ovBatBarRest;
    private TextView ovMemHealthBadge, ovUfsModelRow, ovUfsWearRow, ovUfsEolRow, ovStorageDataRow, ovRamHealthRow;
    private View ovMemBarFill, ovMemBarRest;

    // GitHub OTA Updater bindings (Overview bottom card)
    private TextView otaBadge, otaStatusText, otaChangelogText;
    private TextView otaCurKernelRow, otaCurAppRow, otaLatestRow;
    private View otaBarWrap, otaBarFill, otaBarRest;
    private TextView otaCheckBtn, otaApkBtn, otaKernelBtn, otaRebootBtn;
    private UpdateManager.ReleaseInfo lastRelease = null;
    private boolean otaBusy = false;
    private boolean otaNeedsReboot = false;
    private int otaProgressPct = 0;
    private String otaStageMsg = "";
    private final List<TextView> railLangSegBtns = new ArrayList<>();
    private final List<TextView> dispLangSegBtns = new ArrayList<>();
    private TextView topBarLangBtn;

    private String defaultOtaStageMsg() {
        return tf("Репозиторий: %s · проверка SHA-256 и авто-бэкап boot перед прошивкой.",
                  "Repository: %s · SHA-256 verification and automatic boot backup before flashing.",
                  UpdateManager.REPO_SLUG);
    }

    // Games tab bindings
    private LinearLayout gamesListContainer;
    private TextView filterAllBtn, filterSelBtn;
    private EditText manualPkgInput;
    private TextView manualErrText;

    // Tuning tab bindings
    private TactileSwitch swEnabled, swAdaptiveBoost, swDeepSleep, swAutoEngines;
    private TactileSwitch swIsolation, swTopBoost, swBgReclaim;
    private final List<TextView> ddrSegBtns = new ArrayList<>();
    private final List<TextView> adrenoSegBtns = new ArrayList<>();
    private TextView tempReadout;
    private SeekBar tempSeek;
    private TextView tuningReclaimBtn;

    // Video & 4K Eco tab bindings
    private static final int[][] VIDEO_COLOR_PRESETS = {
            {256, 256, 256, 255, 255, 255},
            {256, 245, 228, 258, 260, 255},
            {256, 254, 256, 282, 266, 260},
            {256, 224, 184, 248, 252, 244}
    };
    private TextView vidStatePill;
    private TextView vidHeroTitle, vidHeroDesc, vidPowerChip;
    private TactileSwitch swVideoEco;
    private TextView vidWatts, vidHzRow, vidVenusRow, vidCpuCapRow, vidGpuCapRow, vidDdrRow, vidCoresRow;
    private final List<TextView> vidHzSegBtns = new ArrayList<>();
    private final List<TextView> vidProfSegBtns = new ArrayList<>();
    private final List<TextView> vidColorSegBtns = new ArrayList<>();
    private TextView vidBrowserName, vidBrowserStatus;
    private TextView vidBroOptBtn, vidBroResetBtn;
    private LinearLayout videosListContainer;
    private TextView vidFilterAllBtn, vidFilterSelBtn;
    private EditText vidManualInput;
    private TextView vidManualErr;

    // Display & Power tab bindings
    private static final int[][] KCAL_PRESETS = {
            {256, 256, 256, 255, 255, 255},
            {256, 252, 256, 285, 263, 255},
            {256, 242, 222, 260, 255, 255},
            {234, 246, 256, 258, 255, 255}
    };
    private TextView kcalNotice;
    private final List<TextView> kcalPresetBtns = new ArrayList<>();
    private SeekBar sbKcalR, sbKcalG, sbKcalB, sbKcalSat, sbKcalCont, sbKcalVal;
    private TextView tvKcalR, tvKcalG, tvKcalB, tvKcalSat, tvKcalCont, tvKcalVal;
    private TextView kcalResetBtn, applyAllBtn;
    private TactileSwitch swInputSuspend, swBootApply;
    private TextView tvBatPowerInfo;
    // Live Charger & Discharge Analytics bindings (Tab 4)
    private TextView pwrStateBadge;
    private TextView pwrInHeroVal, pwrInHeroSub;
    private TextView pwrBatHeroVal, pwrBatHeroSub;
    private TextView pwrProtoRow, pwrSysLoadRow, pwrRateEtaRow, pwrThermRow;
    private LinearLayout pwrAdviceBox;
    private boolean lastWasCharging = false;
    private final List<Double> pwrSessionWatts = new ArrayList<>();
    private double pwrSessionMinW = Double.MAX_VALUE;
    private double pwrSessionPeakW = 0.0;
    private TextView calStateBadge, calGuideText;
    private View calBarFill, calBarRest;
    private TextView calLiveRow, calCapDeltaRow, calPhaseRow;
    private TextView calPrimaryBtn, calSkipBtn, calResetStatsBtn;
    private boolean suppressControlCallbacks = false;
    private final Object kcalPushLock = new Object();
    private int[] pendingLiveKcal = null;
    private boolean liveKcalDraining = false;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!activityVisible) return;
            refreshSnapshot(false);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        I18n.init(this);
        otaStageMsg = defaultOtaStageMsg();

        String savedList = KernelBridge.prefs(this)
                .getString(KernelBridge.KEY_GAME_LIST, KernelBridge.DEFAULT_GAMES);
        selectedGames.clear();
        selectedGames.addAll(KernelBridge.parseGameList(savedList));

        String savedVidList = KernelBridge.prefs(this)
                .getString(KernelBridge.KEY_VIDEO_LIST, KernelBridge.DEFAULT_VIDEOS);
        selectedVideos.clear();
        selectedVideos.addAll(KernelBridge.parseGameList(savedVidList));

        rootHost = new FrameLayout(this);
        rootHost.setBackgroundColor(BG_CANVAS);
        setContentView(rootHost);
        configureSystemBars();

        isWideLayout = computeWideLayout();
        buildShell();
        renderTab(currentTab, false);
        refreshSnapshot(true);
        loadInstalledAppsAsync();
        mainHandler.postDelayed(() -> checkGithubUpdates(false), 1400);
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityVisible = true;
        mainHandler.removeCallbacks(pollRunnable);
        mainHandler.post(pollRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        activityVisible = false;
        mainHandler.removeCallbacks(pollRunnable);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        pollExec.shutdownNow();
        ioExec.shutdownNow();
        pmExec.shutdownNow();
        otaExec.shutdownNow();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean wasEn = I18n.isEn();
        I18n.recompute();
        boolean wide = computeWideLayout();
        if (wide != isWideLayout || wasEn != I18n.isEn()) {
            isWideLayout = wide;
            if (!otaBusy && lastRelease == null) otaStageMsg = defaultOtaStageMsg();
            buildShell();
            renderTab(currentTab, false);
            applySnapshotToVisibleTab();
        }
    }

    private void switchLanguage(int modeIdx) {
        if (modeIdx == I18n.getModeIndex()) return;
        I18n.setModeIndex(this, modeIdx);
        if (!otaBusy) {
            otaStageMsg = formatOtaIdleMessage(lastRelease);
        }
        buildShell();
        renderTab(currentTab, false);
        applySnapshotToVisibleTab();
        String msg = modeIdx == 0
                ? t("Язык: Авто (системный)", "Language: Auto (System)")
                : (modeIdx == 1 ? "Язык интерфейса: Русский" : "Interface language: English");
        showBanner(msg, 0);
    }

    private String formatOtaIdleMessage(UpdateManager.ReleaseInfo info) {
        if (info == null) return defaultOtaStageMsg();
        if (info.kernelUpdateAvailable || info.apkUpdateAvailable) {
            return tf("Найдено обновление %s (%s). Контрольные суммы SHA-256 загружены.",
                      "Update %s available (%s). SHA-256 checksums loaded.",
                      info.tag, info.publishedDate);
        } else if (info.apkPatchAvailable) {
            return tf("Найдена обновлённая сборка APK в релизе %s (новый SHA-256).",
                      "Updated APK build found in release %s (new SHA-256).", info.tag);
        }
        return tf("Установлена последняя версия (%s). При желании можно переустановить APK или перепрошить ядро.",
                  "Latest version (%s) is installed. You can reinstall the APK or reflash the kernel anytime.",
                  info.tag);
    }

    private boolean computeWideLayout() {
        return getResources().getConfiguration().screenWidthDp >= 840;
    }

    private void configureSystemBars() {
        Window w = getWindow();
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            rootHost.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                if (sys.top != insetTop || sys.bottom != insetBottom
                        || sys.left != insetLeft || sys.right != insetRight) {
                    insetTop = sys.top;
                    insetBottom = sys.bottom;
                    insetLeft = sys.left;
                    insetRight = sys.right;
                    buildShell();
                    renderTab(currentTab, false);
                    applySnapshotToVisibleTab();
                }
                return insets;
            });
            rootHost.post(() -> {
                try {
                    WindowInsetsController ctl = w.getInsetsController();
                    if (ctl != null) {
                        ctl.setSystemBarsAppearance(0,
                                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                    }
                } catch (Throwable ignored) {}
            });
        }
    }

    // -------------------------------------------------------------------------
    // Responsive Shell (Left Rail on Landscape >=840dp, Bottom Bar on Portrait)
    // -------------------------------------------------------------------------

    private void buildShell() {
        rootHost.removeAllViews();

        if (isWideLayout) {
            LinearLayout shell = new LinearLayout(this);
            shell.setOrientation(LinearLayout.HORIZONTAL);
            shell.setBackgroundColor(BG_CANVAS);

            shell.addView(buildLeftRail(), new LinearLayout.LayoutParams(
                    dp(this, 236), ViewGroup.LayoutParams.MATCH_PARENT));
            shell.addView(hairline(this, false));

            LinearLayout rightPane = buildContentPane(true);
            shell.addView(rightPane, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

            rootHost.addView(shell, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            LinearLayout shell = new LinearLayout(this);
            shell.setOrientation(LinearLayout.VERTICAL);
            shell.setBackgroundColor(BG_CANVAS);

            shell.addView(buildCompactTopBar(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            shell.addView(hairline(this, true));

            LinearLayout centerPane = buildContentPane(false);
            shell.addView(centerPane, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            shell.addView(hairline(this, true));
            shell.addView(buildBottomNavBar(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            rootHost.addView(shell, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        updateNavSelection();
    }

    private View buildLeftRail() {
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setBackgroundColor(BG_RAIL);
        rail.setPadding(dp(this, 16) + insetLeft, dp(this, 20) + insetTop,
                dp(this, 16), dp(this, 18) + insetBottom);

        // Brand mark header
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.setPadding(dp(this, 6), 0, dp(this, 6), dp(this, 20));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        brand.addView(logo, new LinearLayout.LayoutParams(dp(this, 34), dp(this, 34)));

        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams btlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        btlp.leftMargin = dp(this, 12);

        TextView appTitle = new TextView(this);
        appTitle.setText("NabuSuper");
        appTitle.setTextColor(INK_PRIMARY);
        appTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        appTitle.setTypeface(SANS_BOLD);
        brandText.addView(appTitle);

        railStatusSub = monoDataText(this, t("v3.0 · проверка", "v3.0 · checking"), 11, INK_MUTED);
        brandText.addView(railStatusSub);

        brand.addView(brandText, btlp);
        rail.addView(brand);

        // Navigation items
        for (int i = 0; i < 5; i++) {
            final int tabIdx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setMinimumHeight(dp(this, 46));
            item.setPadding(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
            item.setClickable(true);
            item.setFocusable(true);
            attachTactilePress(item);
            item.setOnClickListener(v -> selectTab(tabIdx));

            ImageView icon = new ImageView(this);
            icon.setImageResource(NAV_ICONS[i]);
            item.addView(icon, new LinearLayout.LayoutParams(dp(this, 20), dp(this, 20)));

            TextView lbl = new TextView(this);
            lbl.setText(navLabelFull(i));
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            lbl.setTypeface(SANS_MEDIUM);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.leftMargin = dp(this, 12);
            item.addView(lbl, llp);

            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.bottomMargin = dp(this, 6);
            rail.addView(item, ilp);

            navButtons[i] = item;
            navIconViews[i] = icon;
            navLabelViews[i] = lbl;
        }

        // Spacer
        rail.addView(new View(this), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Compact language switcher (Auto / RU / EN)
        railLangSegBtns.clear();
        LinearLayout langStrip = new LinearLayout(this);
        langStrip.setOrientation(LinearLayout.HORIZONTAL);
        langStrip.setBackground(roundRect(this, BG_SURFACE, BORDER_SUBTLE, RADIUS_CONTROL_DP));
        langStrip.setPadding(dp(this, 2), dp(this, 2), dp(this, 2), dp(this, 2));
        String[] langShort = {t("Авто", "Auto"), "RU", "EN"};
        int curLangIdx = I18n.getModeIndex();
        for (int i = 0; i < 3; i++) {
            final int lIdx = i;
            TextView chip = buildSegmentChip(langShort[i], i == curLangIdx);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            chip.setPadding(dp(this, 6), dp(this, 4), dp(this, 6), dp(this, 4));
            chip.setOnClickListener(v -> switchLanguage(lIdx));
            railLangSegBtns.add(chip);
            langStrip.addView(chip, new LinearLayout.LayoutParams(0, dp(this, 30), 1f));
        }
        LinearLayout.LayoutParams lslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lslp.bottomMargin = dp(this, 12);
        rail.addView(langStrip, lslp);

        // Footer live hardware strip
        View div = hairline(this, true);
        LinearLayout.LayoutParams dlp = (LinearLayout.LayoutParams) div.getLayoutParams();
        dlp.bottomMargin = dp(this, 12);
        rail.addView(div);

        railFooterInfo = monoDataText(this, "Xiaomi Pad 5 (nabu)", 11, INK_MUTED);
        railFooterInfo.setLineSpacing(dpf(this, 3), 1f);
        railFooterInfo.setPadding(dp(this, 6), 0, dp(this, 6), 0);
        rail.addView(railFooterInfo);

        return rail;
    }

    private View buildCompactTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(BG_RAIL);
        bar.setPadding(dp(this, 16) + insetLeft, dp(this, 12) + insetTop,
                dp(this, 16) + insetRight, dp(this, 12));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        bar.addView(logo, new LinearLayout.LayoutParams(dp(this, 28), dp(this, 28)));

        TextView title = new TextView(this);
        title.setText("NabuSuper");
        title.setTextColor(INK_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(SANS_BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(this, 10);
        bar.addView(title, tlp);

        topBarLangBtn = monoDataText(this, I18n.isEn() ? "EN" : "RU", 11, INK_PRIMARY);
        topBarLangBtn.setPadding(dp(this, 10), dp(this, 5), dp(this, 10), dp(this, 5));
        topBarLangBtn.setBackground(rippleSurface(this, BG_SURFACE, BORDER_SUBTLE, ACCENT_RIPPLE, 99));
        topBarLangBtn.setClickable(true);
        topBarLangBtn.setFocusable(true);
        attachTactilePress(topBarLangBtn);
        topBarLangBtn.setOnClickListener(v -> switchLanguage(I18n.isEn() ? 1 : 2));
        LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tblp.rightMargin = dp(this, 8);
        bar.addView(topBarLangBtn, tblp);

        topBarBadge = monoDataText(this, "v3.0", 11, INK_SECONDARY);
        topBarBadge.setPadding(dp(this, 10), dp(this, 5), dp(this, 10), dp(this, 5));
        topBarBadge.setBackground(roundRect(this, BG_SURFACE, BORDER_SUBTLE, 99));
        bar.addView(topBarBadge);

        return bar;
    }

    private View buildBottomNavBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(BG_RAIL);
        bar.setPadding(dp(this, 8) + insetLeft, dp(this, 6),
                dp(this, 8) + insetRight, dp(this, 8) + insetBottom);

        for (int i = 0; i < 5; i++) {
            final int tabIdx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(dp(this, 52));
            item.setPadding(dp(this, 4), dp(this, 6), dp(this, 4), dp(this, 6));
            item.setClickable(true);
            item.setFocusable(true);
            attachTactilePress(item);
            item.setOnClickListener(v -> selectTab(tabIdx));

            ImageView icon = new ImageView(this);
            icon.setImageResource(NAV_ICONS[i]);
            item.addView(icon, new LinearLayout.LayoutParams(dp(this, 20), dp(this, 20)));

            TextView lbl = new TextView(this);
            lbl.setText(navLabelShort(i));
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            lbl.setTypeface(SANS_MEDIUM);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = dp(this, 4);
            item.addView(lbl, llp);

            bar.addView(item, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            navButtons[i] = item;
            navIconViews[i] = icon;
            navLabelViews[i] = lbl;
        }
        return bar;
    }

    private LinearLayout buildContentPane(boolean wide) {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(BG_CANVAS);
        if (wide) {
            outer.setPadding(0, insetTop, insetRight, 0);
        }

        // Transient / error feedback banner
        bannerBox = new LinearLayout(this);
        bannerBox.setOrientation(LinearLayout.HORIZONTAL);
        bannerBox.setGravity(Gravity.CENTER_VERTICAL);
        bannerBox.setVisibility(View.GONE);
        bannerBox.setPadding(dp(this, 16), dp(this, 10), dp(this, 12), dp(this, 10));
        bannerText = new TextView(this);
        bannerText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        bannerText.setTypeface(SANS_MEDIUM);
        bannerBox.addView(bannerText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        bannerKsuBtn = new TextView(this);
        bannerKsuBtn.setText(t("Открыть KernelSU", "Open KernelSU"));
        bannerKsuBtn.setTextColor(ACCENT_INK);
        bannerKsuBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        bannerKsuBtn.setTypeface(SANS_MEDIUM);
        bannerKsuBtn.setPadding(dp(this, 12), dp(this, 6), dp(this, 12), dp(this, 6));
        bannerKsuBtn.setBackground(rippleSurface(this, ACCENT, 0, 0x33000000, 6));
        bannerKsuBtn.setClickable(true);
        bannerKsuBtn.setVisibility(View.GONE);
        attachTactilePress(bannerKsuBtn);
        bannerKsuBtn.setOnClickListener(v -> openRootManager());
        LinearLayout.LayoutParams bklp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bklp.leftMargin = dp(this, 12);
        bannerBox.addView(bannerKsuBtn, bklp);

        bannerRetryBtn = new TextView(this);
        bannerRetryBtn.setText(t("Повторить", "Retry"));
        bannerRetryBtn.setTextColor(INK_PRIMARY);
        bannerRetryBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        bannerRetryBtn.setTypeface(SANS_MEDIUM);
        bannerRetryBtn.setPadding(dp(this, 12), dp(this, 6), dp(this, 12), dp(this, 6));
        bannerRetryBtn.setBackground(rippleSurface(this, BG_ELEVATED, BORDER_STRONG, ACCENT_RIPPLE, 6));
        bannerRetryBtn.setClickable(true);
        bannerRetryBtn.setVisibility(View.GONE);
        attachTactilePress(bannerRetryBtn);
        bannerRetryBtn.setOnClickListener(v -> refreshSnapshot(true));
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brlp.leftMargin = dp(this, 8);
        bannerBox.addView(bannerRetryBtn, brlp);

        int hPad = dp(this, wide ? 28 : 16);

        FrameLayout overlay = new FrameLayout(this);

        contentScroll = new ScrollView(this);
        contentScroll.setFillViewport(true);
        contentScroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);

        FrameLayout centerWrap = new FrameLayout(this);
        contentColumn = new LinearLayout(this);
        contentColumn.setOrientation(LinearLayout.VERTICAL);
        contentColumn.setPadding(hPad, dp(this, wide ? 22 : 18),
                hPad, dp(this, 32) + (wide ? insetBottom : 0));

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL);
        centerWrap.addView(contentColumn, clp);
        contentScroll.addView(centerWrap);
        overlay.addView(contentScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        bannerBox.setElevation(dpf(this, 8));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        blp.setMargins(hPad, 0, hPad, dp(this, 16) + (wide ? insetBottom : 0));
        overlay.addView(bannerBox, blp);

        outer.addView(overlay, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return outer;
    }

    private void selectTab(int tabIdx) {
        if (currentTab == tabIdx) return;
        currentTab = tabIdx;
        updateNavSelection();
        renderTab(tabIdx, true);
        applySnapshotToVisibleTab();

        mainHandler.removeCallbacks(pollRunnable);
        boolean calOn = KernelBridge.prefs(this).getBoolean(KernelBridge.KEY_CAL_ACTIVE, false);
        updateCalibrationWakeLock(calOn && currentTab == TAB_DISPLAY);
        if ((currentTab == TAB_OVERVIEW || currentTab == TAB_VIDEO || currentTab == TAB_DISPLAY) && activityVisible) {
            mainHandler.post(pollRunnable);
        } else {
            refreshSnapshot(false);
        }
    }

    private void updateNavSelection() {
        for (int i = 0; i < 5; i++) {
            boolean active = (i == currentTab);
            View btn = navButtons[i];
            if (btn == null) continue;
            if (isWideLayout) {
                btn.setBackground(active
                        ? roundRect(this, ACCENT_SUBTLE, ACCENT_BORDER, RADIUS_CONTROL_DP)
                        : rippleSurface(this, Color.TRANSPARENT, 0, ACCENT_RIPPLE, RADIUS_CONTROL_DP));
            } else {
                btn.setBackground(active
                        ? roundRect(this, ACCENT_SUBTLE, ACCENT_BORDER, RADIUS_CONTROL_DP)
                        : rippleSurface(this, Color.TRANSPARENT, 0, ACCENT_RIPPLE, RADIUS_CONTROL_DP));
            }
            navIconViews[i].setColorFilter(active ? ACCENT : INK_MUTED);
            navLabelViews[i].setTextColor(active ? INK_PRIMARY : INK_SECONDARY);
        }
    }

    private void renderTab(int tabIdx, boolean animate) {
        contentColumn.removeAllViews();
        contentScroll.scrollTo(0, 0);

        switch (tabIdx) {
            case TAB_OVERVIEW: buildOverviewTab(contentColumn); break;
            case TAB_GAMES:    buildGamesTab(contentColumn); break;
            case TAB_TUNING:   buildTuningTab(contentColumn); break;
            case TAB_VIDEO:    buildVideoTab(contentColumn); break;
            case TAB_DISPLAY:  buildDisplayTab(contentColumn); break;
        }

        if (animate && !isReducedMotion(this)) {
            contentColumn.setAlpha(0f);
            contentColumn.setTranslationY(dp(this, 6));
            contentColumn.animate().cancel();
            contentColumn.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(MOTION_STATE_MS)
                    .setInterpolator(EASE_OUT)
                    .start();
        } else {
            contentColumn.setAlpha(1f);
            contentColumn.setTranslationY(0f);
        }
    }

    private void showBanner(String msg, int kind) {
        // kind: 0 = ok, 1 = warn, 2 = error
        mainHandler.removeCallbacks(hideBannerTask);
        if (bannerBox == null) return;
        int bg = kind == 2 ? STATE_ERR_BG : (kind == 1 ? STATE_WARN_BG : STATE_OK_BG);
        int bd = kind == 2 ? STATE_ERR_BORDER : (kind == 1 ? STATE_WARN_BORDER : STATE_OK_BORDER);
        int ink = kind == 2 ? STATE_ERR : (kind == 1 ? STATE_WARN : STATE_OK);
        bannerBox.setBackground(roundRect(this, bg, bd, RADIUS_CONTROL_DP));
        bannerText.setTextColor(ink);
        bannerText.setText(msg);
        if (bannerKsuBtn != null) {
            bannerKsuBtn.setVisibility(kind == 2 && !lastSnap.hasRoot ? View.VISIBLE : View.GONE);
        }
        if (bannerRetryBtn != null) {
            bannerRetryBtn.setVisibility(kind >= 1 && (!lastSnap.hasRoot || !lastSnap.hasV2Kernel)
                    ? View.VISIBLE : View.GONE);
        }
        bannerBox.setVisibility(View.VISIBLE);
        if (kind == 0) {
            mainHandler.postDelayed(hideBannerTask, 3200);
        }
    }

    private void openRootManager() {
        PackageManager pm = getPackageManager();
        String[] candidates = {
                "me.weishu.kernelsu",
                "com.rifsxd.ksunext",
                "com.resukisu.resukisu",
                "com.topjohnwu.magisk"
        };
        for (String pkg : candidates) {
            Intent launch = pm.getLaunchIntentForPackage(pkg);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
                return;
            }
        }
        showBanner(t(
                "Менеджер KernelSU не найден. Установите KernelSU v3.3.1 или KernelSU-Next.",
                "KernelSU Manager not found. Install KernelSU v3.3.1 or KernelSU-Next."), 1);
    }

    // -------------------------------------------------------------------------
    // Tab 0: Overview (Live Hardware Telemetry & Game Mode Status)
    // -------------------------------------------------------------------------

    private void buildOverviewTab(LinearLayout parent) {
        // Title row
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(titleText(this, t("Обзор системы", "System Overview")),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ovStatePill = monoDataText(this, t("Ожидание", "Idle"), 12, INK_SECONDARY);
        ovStatePill.setPadding(dp(this, 12), dp(this, 6), dp(this, 12), dp(this, 6));
        ovStatePill.setBackground(roundRect(this, BG_SURFACE, BORDER_SUBTLE, 99));
        header.addView(ovStatePill);

        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = dp(this, 18);
        parent.addView(header, hlp);

        // Primary Game Mode engine status panel
        LinearLayout heroPanel = surfacePanel(this);
        LinearLayout heroTop = new LinearLayout(this);
        heroTop.setOrientation(LinearLayout.VERTICAL);
        heroTop.setPadding(dp(this, 18), dp(this, 16), dp(this, 18), dp(this, 16));

        ovActivePkg = new TextView(this);
        ovActivePkg.setText(t("Игровой режим в ожидании", "Game Mode Idle"));
        ovActivePkg.setTextColor(INK_PRIMARY);
        ovActivePkg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        ovActivePkg.setTypeface(SANS_BOLD);
        heroTop.addView(ovActivePkg);

        ovActiveDetail = bodyText(this, t(
                "Игры на Unity, UE, Godot, DXVK и из ручного списка переводятся на ядра 4-7 автоматически.",
                "Checked games are isolated on CPU 4-7 with full Big/Prime boost and DDR 7980 automatically."));
        LinearLayout.LayoutParams adlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        adlp.topMargin = dp(this, 4);
        heroTop.addView(ovActiveDetail, adlp);
        heroPanel.addView(heroTop);

        heroPanel.addView(hairline(this, true));

        LinearLayout heroActions = new LinearLayout(this);
        heroActions.setOrientation(isWideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        heroActions.setGravity(Gravity.CENTER_VERTICAL);
        heroActions.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));

        LinearLayout swGroup = new LinearLayout(this);
        swGroup.setOrientation(LinearLayout.HORIZONTAL);
        swGroup.setGravity(Gravity.CENTER_VERTICAL);

        TextView swLbl = new TextView(this);
        swLbl.setText(t("Авто-режим ядра", "Kernel Auto-Engine"));
        swLbl.setTextColor(INK_PRIMARY);
        swLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        swLbl.setTypeface(SANS_MEDIUM);
        swGroup.addView(swLbl, new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : 0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                isWideLayout ? 0f : 1f));

        ovAutoSwitch = new TactileSwitch(this);
        ovAutoSwitch.setOnToggleListener(checked -> {
            if (suppressControlCallbacks) return;
            toggleKernelBool("enabled", KernelBridge.KEY_ENABLED, checked);
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = dp(this, 14);
        swGroup.addView(ovAutoSwitch, slp);

        heroActions.addView(swGroup, new LinearLayout.LayoutParams(
                isWideLayout ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                isWideLayout ? 1f : 0f));

        ovReclaimBtn = primaryButton(this, t("Сжать фон в ZSTD", "Compress BG to ZSTD"));
        ovReclaimBtn.setOnClickListener(v -> triggerReclaim(ovReclaimBtn));
        LinearLayout.LayoutParams rblp = new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (!isWideLayout) rblp.topMargin = dp(this, 10);
        heroActions.addView(ovReclaimBtn, rblp);

        heroPanel.addView(heroActions);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.bottomMargin = dp(this, 18);
        parent.addView(heroPanel, plp);

        // Telemetry grid: 2 columns on landscape, 1 column on portrait
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(isWideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        LinearLayout leftCol = surfacePanel(this);
        addPanelHeader(leftCol, t("Процессор и графика", "CPU & GPU"));
        ovCpu0   = addMetricRow(leftCol, t("Кластер E (0-3)", "E-Cluster (0-3)"), "...");
        ovCpu4   = addMetricRow(leftCol, t("Кластер Big (4-6)", "Big Cluster (4-6)"), "...");
        ovCpu7   = addMetricRow(leftCol, t("Ядро Prime (7)", "Prime Core (7)"), "...");
        ovGpu    = addMetricRow(leftCol, "Adreno 640", "...");
        ovAdreno = addMetricRow(leftCol, "AdrenoBoost", "...");
        ovBus    = addMetricRow(leftCol, "LPDDR4X / GPUBW", "...");

        LinearLayout rightCol = surfacePanel(this);
        addPanelHeader(rightCol, t("Память и термоконтроль", "Memory & Thermals"));
        ovRam        = addMetricRow(rightCol, t("Доступно ОЗУ", "Available RAM"), "...");
        ovZram       = addMetricRow(rightCol, "ZRAM", "...");
        ovReclaimed  = addMetricRow(rightCol, t("Сжато в фоне", "BG Reclaimed"), "...");
        ovBoard      = addMetricRow(rightCol, t("Плата / порог", "Board / Limit"), "...");
        ovBattery    = addMetricRow(rightCol, t("Батарея", "Battery"), "...");
        ovGamesCount = addMetricRow(rightCol, t("Ручной список игр", "Manual Game List"), "...");

        if (isWideLayout) {
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp1.rightMargin = dp(this, 10);
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp2.leftMargin = dp(this, 10);
            grid.addView(leftCol, lp1);
            grid.addView(rightCol, lp2);
        } else {
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp1.bottomMargin = dp(this, 14);
            grid.addView(leftCol, lp1);
            grid.addView(rightCol, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gridLp.bottomMargin = dp(this, 18);
        parent.addView(grid, gridLp);

        // Hardware Health row: Battery Health + Memory & UFS Storage Health
        LinearLayout healthGrid = new LinearLayout(this);
        healthGrid.setOrientation(isWideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        LinearLayout batHealthCol = surfacePanel(this);
        ovBatHealthBadge = addPanelHeaderWithBadge(batHealthCol, t("Здоровье батареи", "Battery Health"), "...");
        View[] batBar = addHealthBar(batHealthCol);
        ovBatBarFill = batBar[0];
        ovBatBarRest = batBar[1];
        ovBatCapRow     = addMetricRow(batHealthCol, t("Факт. / заводская ёмкость", "Actual / Design Capacity"), "...");
        ovBatCyclesRow  = addMetricRow(batHealthCol, t("Циклы и статус BMS", "Cycles & BMS Health"), "...");
        ovBatChargerRow = addMetricRow(batHealthCol, t("Зарядка (вход)", "Charger Input"), "...");
        ovBatVoltRow    = addMetricRow(batHealthCol, t("Батарея (напр. / нетто)", "Battery (V / Net)"), "...");
        ovBatResRow     = addMetricRow(batHealthCol, t("Внутр. сопротивление", "Internal Resistance"), "...");

        LinearLayout memHealthCol = surfacePanel(this);
        ovMemHealthBadge = addPanelHeaderWithBadge(memHealthCol, t("Здоровье памяти (UFS / ОЗУ)", "Storage & RAM Health (UFS)"), "...");
        View[] memBar = addHealthBar(memHealthCol);
        ovMemBarFill = memBar[0];
        ovMemBarRest = memBar[1];
        ovUfsModelRow    = addMetricRow(memHealthCol, t("Накопитель UFS", "UFS Flash Drive"), "...");
        ovUfsWearRow     = addMetricRow(memHealthCol, t("Ресурс NAND (SLC / TLC)", "NAND Wear (SLC / TLC)"), "...");
        ovUfsEolRow      = addMetricRow(memHealthCol, t("Резерв (Pre-EOL)", "Spare Blocks (Pre-EOL)"), "...");
        ovStorageDataRow = addMetricRow(memHealthCol, t("Хранилище /data", "/data Storage"), "...");
        ovRamHealthRow   = addMetricRow(memHealthCol, t("ОЗУ и Swap / ZRAM", "RAM & Swap / ZRAM"), "...");

        if (isWideLayout) {
            LinearLayout.LayoutParams hlp1 = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            hlp1.rightMargin = dp(this, 10);
            LinearLayout.LayoutParams hlp2 = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            hlp2.leftMargin = dp(this, 10);
            healthGrid.addView(batHealthCol, hlp1);
            healthGrid.addView(memHealthCol, hlp2);
        } else {
            LinearLayout.LayoutParams hlp1 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp1.bottomMargin = dp(this, 14);
            healthGrid.addView(batHealthCol, hlp1);
            healthGrid.addView(memHealthCol, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        LinearLayout.LayoutParams hglp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hglp.bottomMargin = dp(this, 18);
        parent.addView(healthGrid, hglp);

        // GitHub OTA Updater Panel (APK + Kernel HOS3/AOSP with SHA-256 & boot backup)
        LinearLayout otaPanel = surfacePanel(this);
        otaBadge = addPanelHeaderWithBadge(otaPanel, t("Обновления с GitHub (OTA)", "GitHub OTA Updates"), t("Проверка...", "Checking..."));

        LinearLayout barWrap = new LinearLayout(this);
        barWrap.setOrientation(LinearLayout.HORIZONTAL);
        barWrap.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 4));
        LinearLayout otaTrack = new LinearLayout(this);
        otaTrack.setOrientation(LinearLayout.HORIZONTAL);
        otaTrack.setWeightSum(100f);
        otaTrack.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 99));
        otaTrack.setPadding(dp(this, 1), dp(this, 1), dp(this, 1), dp(this, 1));
        otaBarFill = new View(this);
        otaBarFill.setBackground(roundRect(this, ACCENT, 0, 99));
        otaBarRest = new View(this);
        otaTrack.addView(otaBarFill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f));
        otaTrack.addView(otaBarRest, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 100f));
        barWrap.addView(otaTrack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(this, 8)));
        barWrap.setVisibility(View.GONE);
        otaBarWrap = barWrap;
        otaPanel.addView(barWrap);

        otaStatusText = bodyText(this, otaStageMsg);
        otaStatusText.setPadding(dp(this, 18), dp(this, 10), dp(this, 18), dp(this, 10));
        otaPanel.addView(otaStatusText);

        otaCurKernelRow = addMetricRow(otaPanel, t("Установленное ядро", "Installed Kernel"), "...");
        otaCurAppRow    = addMetricRow(otaPanel, t("Установленный APK", "Installed APK"), "NabuSuper Control v" + UpdateManager.getInstalledAppVersion(this));
        otaLatestRow    = addMetricRow(otaPanel, t("Последний релиз GitHub", "Latest GitHub Release"), "...");

        otaChangelogText = bodyText(this, "");
        otaChangelogText.setTextColor(INK_SECONDARY);
        otaChangelogText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        otaChangelogText.setPadding(dp(this, 14), dp(this, 10), dp(this, 14), dp(this, 10));
        otaChangelogText.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, RADIUS_CONTROL_DP));
        otaChangelogText.setVisibility(View.GONE);
        LinearLayout.LayoutParams cllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cllp.setMargins(dp(this, 18), dp(this, 8), dp(this, 18), dp(this, 12));
        otaPanel.addView(otaChangelogText, cllp);

        otaPanel.addView(hairline(this, true));

        LinearLayout otaFoot = new LinearLayout(this);
        otaFoot.setOrientation(isWideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        otaFoot.setGravity(Gravity.END);
        otaFoot.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));

        otaCheckBtn = secondaryButton(this, t("Проверить GitHub", "Check GitHub"));
        otaCheckBtn.setOnClickListener(v -> checkGithubUpdates(true));
        LinearLayout.LayoutParams ckLp = new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (isWideLayout) ckLp.rightMargin = dp(this, 10);
        else ckLp.bottomMargin = dp(this, 10);
        otaFoot.addView(otaCheckBtn, ckLp);

        otaApkBtn = secondaryButton(this, t("Обновить APK", "Update APK"));
        otaApkBtn.setVisibility(View.GONE);
        otaApkBtn.setOnClickListener(v -> startApkOtaUpdate());
        LinearLayout.LayoutParams akLp = new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (isWideLayout) akLp.rightMargin = dp(this, 10);
        else akLp.bottomMargin = dp(this, 10);
        otaFoot.addView(otaApkBtn, akLp);

        otaKernelBtn = primaryButton(this, t("Обновить ядро", "Update Kernel"));
        otaKernelBtn.setVisibility(View.GONE);
        otaKernelBtn.setOnClickListener(v -> confirmAndFlashKernelUpdate());
        LinearLayout.LayoutParams krLp = new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (isWideLayout) krLp.rightMargin = dp(this, 10);
        else krLp.bottomMargin = dp(this, 10);
        otaFoot.addView(otaKernelBtn, krLp);

        otaRebootBtn = primaryButton(this, t("Перезагрузить планшет", "Reboot Tablet"));
        otaRebootBtn.setVisibility(View.GONE);
        otaRebootBtn.setOnClickListener(v -> confirmRebootDevice());
        otaFoot.addView(otaRebootBtn, new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        otaPanel.addView(otaFoot);
        parent.addView(otaPanel);

        bindOtaPanel();
    }

    private void checkGithubUpdates(final boolean userInitiated) {
        if (otaBusy) return;
        otaBusy = true;
        otaProgressPct = 15;
        otaStageMsg = tf("Запрос последнего релиза из GitHub (%s)...",
                         "Fetching latest release from GitHub (%s)...", UpdateManager.REPO_SLUG);
        bindOtaPanel();

        final KernelBridge.Snapshot snapRef = lastSnap;
        otaExec.execute(() -> {
            try {
                final UpdateManager.ReleaseInfo info = UpdateManager.fetchLatestRelease(MainActivity.this, snapRef);
                mainHandler.post(() -> {
                    otaBusy = false;
                    lastRelease = info;
                    otaStageMsg = formatOtaIdleMessage(info);
                    if (userInitiated) {
                        if (info.kernelUpdateAvailable || info.apkUpdateAvailable) {
                            showBanner(tf("Доступно обновление NabuSuper %s", "NabuSuper %s update available", info.tag), 0);
                        } else if (info.apkPatchAvailable) {
                            showBanner(tf("Доступен патч NabuSuperControl %s", "NabuSuperControl %s patch available", info.tag), 0);
                        } else {
                            showBanner(tf("Установлена актуальная версия %s", "Up to date: %s", info.tag), 0);
                        }
                    }
                    bindOtaPanel();
                });
            } catch (Throwable err) {
                final String errMsg = err.getMessage() != null ? err.getMessage() : err.getClass().getSimpleName();
                mainHandler.post(() -> {
                    otaBusy = false;
                    otaStageMsg = t("Не удалось проверить GitHub: ", "GitHub check failed: ") + errMsg;
                    if (userInitiated) showBanner(t("Ошибка проверки GitHub: ", "GitHub check error: ") + errMsg, 1);
                    bindOtaPanel();
                });
            }
        });
    }

    private void startApkOtaUpdate() {
        if (otaBusy || lastRelease == null || lastRelease.apkAsset == null) return;
        if (!lastSnap.hasRoot) {
            showBanner(t("Для автоматической установки APK требуется root-доступ (KernelSU)",
                         "Root access (KernelSU) is required for automatic APK installation"), 2);
            return;
        }
        otaBusy = true;
        otaProgressPct = 5;
        otaStageMsg = t("Подготовка загрузки APK...", "Preparing APK download...");
        bindOtaPanel();

        final UpdateManager.ReleaseInfo rel = lastRelease;
        otaExec.execute(() -> {
            UpdateManager.ActionResult res = UpdateManager.installApkUpdate(
                    MainActivity.this, rel,
                    (pct, msg) -> mainHandler.post(() -> {
                        otaProgressPct = pct;
                        otaStageMsg = msg;
                        bindOtaPanel();
                    }));
            mainHandler.post(() -> {
                otaBusy = false;
                otaProgressPct = res.ok ? 100 : 0;
                otaStageMsg = res.message;
                showBanner(res.message, res.ok ? 0 : 2);
                bindOtaPanel();
            });
        });
    }

    private void confirmAndFlashKernelUpdate() {
        if (otaBusy || lastRelease == null || lastRelease.preferredKernelAsset() == null) return;
        if (!lastSnap.hasRoot) {
            showBanner(t("Для прошивки ядра требуется root-доступ (KernelSU)",
                         "Root access (KernelSU) is required to flash the kernel"), 2);
            return;
        }
        final UpdateManager.ReleaseInfo rel = lastRelease;
        final UpdateManager.Asset asset = rel.preferredKernelAsset();
        String branch = rel.isHos3Branch ? "HyperOS 3 (4.14.180)" : "AOSP (4.14.357)";
        double sizeMb = asset.size / 1048576.0;
        String msg = tf(
                "Релиз: %s (%s)\nФайл: %s (%.1f МБ)\nЦелевой раздел: boot%s\n\n" +
                "Перед прошивкой приложение:\n" +
                "1) Проверит SHA-256 архива и заголовок ARM64.\n" +
                "2) Сохранит резервную копию текущего boot%s в Download.\n" +
                "3) Пересоберёт boot через magiskboot с сохранением ramdisk вашей прошивки.\n" +
                "4) Сверит контрольную сумму после записи.",
                "Release: %s (%s)\nFile: %s (%.1f MB)\nTarget partition: boot%s\n\n" +
                "Before flashing, the app will:\n" +
                "1) Verify archive SHA-256 and ARM64 image header.\n" +
                "2) Save a backup of your current boot%s into Download.\n" +
                "3) Repack boot via magiskboot preserving your ROM ramdisk.\n" +
                "4) Verify exact SHA-256 readback after writing.",
                rel.tag, branch, asset.name, sizeMb, rel.activeSlot, rel.activeSlot);

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(tf("Прошить ядро %s?", "Flash kernel %s?", rel.tag))
                .setMessage(msg)
                .setPositiveButton(t("Прошить", "Flash"), (d, w) -> runKernelOtaFlash(rel))
                .setNegativeButton(t("Отмена", "Cancel"), null)
                .show();
    }

    private void runKernelOtaFlash(final UpdateManager.ReleaseInfo rel) {
        otaBusy = true;
        otaNeedsReboot = false;
        otaProgressPct = 2;
        otaStageMsg = tf("Запуск безопасной OTA-прошивки ядра %s...",
                         "Starting safe OTA flash for kernel %s...", rel.tag);
        bindOtaPanel();

        otaExec.execute(() -> {
            UpdateManager.ActionResult res = UpdateManager.flashKernelUpdate(
                    MainActivity.this, rel,
                    (pct, msg) -> mainHandler.post(() -> {
                        otaProgressPct = pct;
                        otaStageMsg = msg;
                        bindOtaPanel();
                    }));
            mainHandler.post(() -> {
                otaBusy = false;
                otaProgressPct = res.ok ? 100 : 0;
                otaNeedsReboot = res.needsReboot;
                otaStageMsg = res.message;
                showBanner(res.ok
                                ? tf("Ядро %s прошито и проверено! Перезагрузите планшет.",
                                     "Kernel %s flashed and verified! Reboot tablet.", rel.tag)
                                : res.message,
                        res.ok ? 0 : 2);
                bindOtaPanel();
            });
        });
    }

    private void confirmRebootDevice() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(t("Перезагрузить Xiaomi Pad 5?", "Reboot Xiaomi Pad 5?"))
                .setMessage(t("Планшет перезагрузится с новым ядром NabuSuper.",
                              "The tablet will reboot into the new NabuSuper kernel."))
                .setPositiveButton(t("Перезагрузить", "Reboot"), (d, w) -> otaExec.execute(UpdateManager::rebootDevice))
                .setNegativeButton(t("Позже", "Later"), null)
                .show();
    }

    private void bindOtaPanel() {
        if (otaBadge == null) return;
        KernelBridge.Snapshot s = lastSnap;
        String kRel = !TextUtils.isEmpty(s.kernelRelease) ? s.kernelRelease : System.getProperty("os.version", "");
        String appVer = UpdateManager.getInstalledAppVersion(this);

        if (otaCurKernelRow != null) {
            otaCurKernelRow.setText(TextUtils.isEmpty(kRel) ? "..." : kRel);
        }
        if (otaCurAppRow != null) {
            otaCurAppRow.setText("NabuSuper Control v" + appVer);
        }
        if (otaStatusText != null) {
            otaStatusText.setText(otaStageMsg);
        }
        if (otaBarWrap != null) {
            if (otaBusy || otaNeedsReboot) {
                otaBarWrap.setVisibility(View.VISIBLE);
                updateHealthBar(otaBarFill, otaBarRest, otaProgressPct, otaNeedsReboot ? STATE_OK : ACCENT);
            } else {
                otaBarWrap.setVisibility(View.GONE);
            }
        }

        if (otaBusy) {
            styleHealthBadge(otaBadge, otaProgressPct > 0 ? (otaProgressPct + "%") : t("Работа...", "Working..."), 1);
        } else if (otaNeedsReboot) {
            styleHealthBadge(otaBadge, t("Готово · Ребут", "Ready · Reboot"), 0);
        } else if (lastRelease == null) {
            styleHealthBadge(otaBadge, "GitHub OTA", -1);
        } else if (lastRelease.kernelUpdateAvailable || lastRelease.apkUpdateAvailable) {
            styleHealthBadge(otaBadge, t("Доступно ", "Update ") + lastRelease.tag, 1);
        } else if (lastRelease.apkPatchAvailable) {
            styleHealthBadge(otaBadge, t("Патч APK ", "APK Patch ") + lastRelease.tag, 1);
        } else {
            styleHealthBadge(otaBadge, t("Актуально · ", "Up to date · ") + lastRelease.tag, 0);
        }

        if (otaLatestRow != null) {
            if (lastRelease == null) {
                otaLatestRow.setText(otaBusy ? t("запрос GitHub API...", "querying GitHub API...")
                        : t("не проверено", "not checked"));
            } else {
                String shaTag = lastRelease.sha256Map.isEmpty() ? "" : " · SHA-256";
                String branch = lastRelease.isHos3Branch ? "HOS3" : "AOSP";
                otaLatestRow.setText(String.format(Locale.US, "%s (%s · %s%s)",
                        lastRelease.tag, lastRelease.publishedDate, branch, shaTag));
            }
        }

        if (otaChangelogText != null) {
            if (lastRelease != null && !TextUtils.isEmpty(lastRelease.changelog)) {
                otaChangelogText.setText(t("Что нового в ", "What's new in ") + lastRelease.tag + ":\n" + lastRelease.changelog);
                otaChangelogText.setVisibility(View.VISIBLE);
            } else {
                otaChangelogText.setVisibility(View.GONE);
            }
        }

        boolean canAct = !otaBusy && s.hasRoot;
        if (otaCheckBtn != null) {
            otaCheckBtn.setEnabled(!otaBusy);
            otaCheckBtn.setAlpha(!otaBusy ? 1f : 0.42f);
        }
        if (otaApkBtn != null) {
            boolean hasApk = lastRelease != null && lastRelease.apkAsset != null;
            otaApkBtn.setVisibility(hasApk ? View.VISIBLE : View.GONE);
            if (hasApk) {
                boolean isUpd = lastRelease.apkUpdateAvailable || lastRelease.apkPatchAvailable;
                otaApkBtn.setText(isUpd
                        ? tf("Обновить APK (%s)", "Update APK (%s)", lastRelease.tag)
                        : t("Переустановить APK", "Reinstall APK"));
                otaApkBtn.setTextColor(isUpd ? ACCENT_INK : INK_PRIMARY);
                otaApkBtn.setBackground(isUpd
                        ? rippleSurface(this, ACCENT, 0, 0x33000000, RADIUS_CONTROL_DP)
                        : rippleSurface(this, BG_ELEVATED, BORDER_STRONG, ACCENT_RIPPLE, RADIUS_CONTROL_DP));
                otaApkBtn.setEnabled(canAct);
                otaApkBtn.setAlpha(canAct ? 1f : 0.42f);
            }
        }
        if (otaKernelBtn != null) {
            boolean hasK = lastRelease != null && lastRelease.preferredKernelAsset() != null;
            otaKernelBtn.setVisibility(hasK ? View.VISIBLE : View.GONE);
            if (hasK) {
                boolean isUpd = lastRelease.kernelUpdateAvailable;
                otaKernelBtn.setText(isUpd
                        ? tf("Обновить ядро (%s)", "Update Kernel (%s)", lastRelease.tag)
                        : tf("Перепрошить ядро (%s)", "Reflash Kernel (%s)", lastRelease.tag));
                otaKernelBtn.setTextColor(isUpd ? ACCENT_INK : INK_PRIMARY);
                otaKernelBtn.setBackground(isUpd
                        ? rippleSurface(this, ACCENT, 0, 0x33000000, RADIUS_CONTROL_DP)
                        : rippleSurface(this, BG_ELEVATED, BORDER_STRONG, ACCENT_RIPPLE, RADIUS_CONTROL_DP));
                otaKernelBtn.setEnabled(canAct);
                otaKernelBtn.setAlpha(canAct ? 1f : 0.42f);
            }
        }
        if (otaRebootBtn != null) {
            otaRebootBtn.setVisibility(otaNeedsReboot ? View.VISIBLE : View.GONE);
            otaRebootBtn.setEnabled(!otaBusy && s.hasRoot);
        }
    }

    private void addPanelHeader(LinearLayout panel, String heading) {
        TextView h = sectionHeading(this, heading);
        h.setPadding(dp(this, 18), dp(this, 14), dp(this, 18), dp(this, 12));
        panel.addView(h);
        panel.addView(hairline(this, true));
    }

    private TextView addPanelHeaderWithBadge(LinearLayout panel, String heading, String initialBadge) {
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(dp(this, 18), dp(this, 12), dp(this, 14), dp(this, 11));

        TextView h = sectionHeading(this, heading);
        hdr.addView(h, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = monoDataText(this, initialBadge, 11.5f, INK_SECONDARY);
        badge.setPadding(dp(this, 10), dp(this, 4), dp(this, 10), dp(this, 4));
        badge.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 99));
        hdr.addView(badge);

        panel.addView(hdr);
        panel.addView(hairline(this, true));
        return badge;
    }

    private View[] addHealthBar(LinearLayout panel) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 6));

        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setWeightSum(100f);
        track.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 99));
        track.setPadding(dp(this, 1), dp(this, 1), dp(this, 1), dp(this, 1));

        View fill = new View(this);
        fill.setBackground(roundRect(this, STATE_OK, 0, 99));
        View rest = new View(this);
        track.addView(fill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 50f));
        track.addView(rest, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 50f));

        wrap.addView(track, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(this, 8)));
        panel.addView(wrap);
        return new View[]{fill, rest};
    }

    private void updateHealthBar(View fill, View rest, int pct, int color) {
        if (fill == null || rest == null) return;
        int clamped = clamp(pct, 0, 100);
        fill.setBackground(roundRect(this, color, 0, 99));
        ((LinearLayout.LayoutParams) fill.getLayoutParams()).weight = clamped;
        ((LinearLayout.LayoutParams) rest.getLayoutParams()).weight = 100 - clamped;
        fill.requestLayout();
        rest.requestLayout();
    }

    private void styleHealthBadge(TextView badge, String text, int tier) {
        if (badge == null) return;
        // tier: 0 = ok, 1 = warn, 2 = err, -1 = neutral
        badge.setText(text);
        if (tier == 0) {
            badge.setTextColor(STATE_OK);
            badge.setBackground(roundRect(this, STATE_OK_BG, STATE_OK_BORDER, 99));
        } else if (tier == 1) {
            badge.setTextColor(STATE_WARN);
            badge.setBackground(roundRect(this, STATE_WARN_BG, STATE_WARN_BORDER, 99));
        } else if (tier == 2) {
            badge.setTextColor(STATE_ERR);
            badge.setBackground(roundRect(this, STATE_ERR_BG, STATE_ERR_BORDER, 99));
        } else {
            badge.setTextColor(INK_SECONDARY);
            badge.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 99));
        }
    }

    private TextView addMetricRow(LinearLayout panel, String label, String initial) {
        if (panel.getChildCount() > 2) {
            panel.addView(hairline(this, true));
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));

        TextView k = new TextView(this);
        k.setText(label);
        k.setTextColor(INK_SECONDARY);
        k.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        k.setTypeface(SANS_REGULAR);
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        klp.rightMargin = dp(this, 12);
        row.addView(k, klp);

        TextView v = monoDataText(this, initial, 13, INK_PRIMARY);
        v.setGravity(Gravity.END);
        row.addView(v);

        panel.addView(row);
        return v;
    }

    // -------------------------------------------------------------------------
    // Tab 1: Games & Apps Manual Selector
    // -------------------------------------------------------------------------

    private void buildGamesTab(LinearLayout parent) {
        parent.addView(titleText(this, t("Игры и приложения", "Games & Apps")));

        TextView sub = bodyText(this, t(
                "Игровой режим включается строго для приложений с галочкой ниже (если не включено автоопределение движков в «Режим игры»). " +
                "Выбранные игры изолируются на ядрах 4-7 с бустом 2.42/2.96 ГГц и DDR 7980.",
                "Game Mode activates strictly for checked apps below (unless engine auto-detect is enabled in Kernel). " +
                "Selected games are isolated on CPU 4-7 with 2.42/2.96 GHz boost and DDR 7980."));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(this, 6);
        slp.bottomMargin = dp(this, 16);
        parent.addView(sub, slp);

        // Search & Filter row
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(isWideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);

        EditText searchInput = buildInput(t("Поиск по названию или пакету", "Search by app name or package"));
        searchInput.setText(searchQuery);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                searchQuery = s.toString().trim();
                renderGamesList();
            }
        });
        controls.addView(searchInput, new LinearLayout.LayoutParams(
                isWideLayout ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                dp(this, 44),
                isWideLayout ? 1f : 0f));

        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setBackground(roundRect(this, BG_SURFACE, BORDER_SUBTLE, RADIUS_CONTROL_DP));
        filterRow.setPadding(dp(this, 3), dp(this, 3), dp(this, 3), dp(this, 3));

        filterAllBtn = buildSegmentChip(t("Все", "All"), !showOnlySelected);
        filterSelBtn = buildSegmentChip(tf("Выбраны (%d)", "Selected (%d)", selectedGames.size()), showOnlySelected);
        filterAllBtn.setOnClickListener(v -> {
            showOnlySelected = false;
            updateGamesFilterVisual();
            renderGamesList();
        });
        filterSelBtn.setOnClickListener(v -> {
            showOnlySelected = true;
            updateGamesFilterVisual();
            renderGamesList();
        });
        filterRow.addView(filterAllBtn, new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : 0, dp(this, 36),
                isWideLayout ? 0f : 1f));
        filterRow.addView(filterSelBtn, new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : 0, dp(this, 36),
                isWideLayout ? 0f : 1f));

        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                dp(this, 44));
        if (isWideLayout) flp.leftMargin = dp(this, 12);
        else flp.topMargin = dp(this, 10);
        controls.addView(filterRow, flp);

        LinearLayout.LayoutParams ctlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctlLp.bottomMargin = dp(this, 14);
        parent.addView(controls, ctlLp);

        // Inline manual package addition (label above input, error below)
        LinearLayout manualPanel = surfacePanel(this);
        manualPanel.setPadding(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));

        TextView manualLbl = new TextView(this);
        manualLbl.setText(t("Добавить пакет вручную", "Add package manually"));
        manualLbl.setTextColor(INK_PRIMARY);
        manualLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        manualLbl.setTypeface(SANS_MEDIUM);
        manualPanel.addView(manualLbl);

        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams arlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arlp.topMargin = dp(this, 8);

        manualPkgInput = buildInput(t("Например: com.miHoYo.GenshinImpact", "Example: com.miHoYo.GenshinImpact"));
        manualPkgInput.setTypeface(MONO_DATA);
        manualPkgInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        manualPkgInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        manualPkgInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                addManualPackage(manualPkgInput.getText().toString());
                return true;
            }
            return false;
        });
        addRow.addView(manualPkgInput, new LinearLayout.LayoutParams(0, dp(this, 44), 1f));

        TextView addBtn = primaryButton(this, t("Добавить", "Add"));
        addBtn.setOnClickListener(v -> addManualPackage(manualPkgInput.getText().toString()));
        LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(this, 44));
        ablp.leftMargin = dp(this, 10);
        addRow.addView(addBtn, ablp);
        manualPanel.addView(addRow, arlp);

        manualErrText = new TextView(this);
        manualErrText.setTextColor(STATE_ERR);
        manualErrText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        manualErrText.setVisibility(View.GONE);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = dp(this, 6);
        manualPanel.addView(manualErrText, elp);

        LinearLayout.LayoutParams mplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mplp.bottomMargin = dp(this, 16);
        parent.addView(manualPanel, mplp);

        // App list container
        gamesListContainer = surfacePanel(this);
        parent.addView(gamesListContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        renderGamesList();
    }

    private EditText buildInput(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(INK_MUTED);
        et.setTextColor(INK_PRIMARY);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        et.setTypeface(SANS_REGULAR);
        et.setSingleLine(true);
        et.setPadding(dp(this, 14), dp(this, 10), dp(this, 14), dp(this, 10));
        et.setBackground(roundRect(this, BG_ELEVATED, BORDER_STRONG, RADIUS_CONTROL_DP));
        return et;
    }

    private void updateGamesFilterVisual() {
        if (filterAllBtn == null || filterSelBtn == null) return;
        styleSegmentChip(filterAllBtn, !showOnlySelected);
        filterSelBtn.setText(tf("Выбраны (%d)", "Selected (%d)", selectedGames.size()));
        styleSegmentChip(filterSelBtn, showOnlySelected);
    }

    private void addManualPackage(String raw) {
        String pkg = raw == null ? "" : raw.trim();
        if (!KernelBridge.isValidPackageName(pkg)) {
            if (manualErrText != null) {
                manualErrText.setText(t(
                        "Введите корректный идентификатор пакета с точкой, например com.studio.game",
                        "Enter a valid dot-separated package name, e.g. com.studio.game"));
                manualErrText.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (manualErrText != null) manualErrText.setVisibility(View.GONE);
        selectedGames.add(pkg);
        if (manualPkgInput != null) manualPkgInput.setText("");
        persistGameList(t("Пакет добавлен: ", "Package added: ") + pkg);
        updateGamesFilterVisual();
        renderGamesList();
    }

    private void loadInstalledAppsAsync() {
        if (appsLoading || appsLoaded) return;
        appsLoading = true;
        pmExec.execute(() -> {
            PackageManager pm = getPackageManager();
            Intent launch = new Intent(Intent.ACTION_MAIN, null);
            launch.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> resolved = pm.queryIntentActivities(launch, 0);
            Map<String, AppEntry> dedup = new HashMap<>();
            for (ResolveInfo ri : resolved) {
                if (ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(getPackageName()) || dedup.containsKey(pkg)) continue;
                CharSequence cs = ri.loadLabel(pm);
                String label = cs != null && cs.length() > 0 ? cs.toString() : pkg;
                Drawable icon = null;
                try { icon = ri.loadIcon(pm); } catch (Throwable ignored) {}
                dedup.put(pkg, new AppEntry(pkg, label, icon, true));
            }
            List<AppEntry> list = new ArrayList<>(dedup.values());
            Collections.sort(list, (a, b) -> a.label.compareToIgnoreCase(b.label));

            mainHandler.post(() -> {
                installedApps.clear();
                installedApps.addAll(list);
                appsLoaded = true;
                appsLoading = false;
                if (currentTab == TAB_GAMES) {
                    renderGamesList();
                } else if (currentTab == TAB_VIDEO) {
                    renderVideosList();
                }
            });
        });
    }

    private void renderGamesList() {
        if (gamesListContainer == null) return;
        gamesListContainer.removeAllViews();

        if (!appsLoaded) {
            // Skeleton loader rows matching final row height & rhythm
            for (int i = 0; i < 6; i++) {
                if (i > 0) gamesListContainer.addView(hairline(this, true));
                gamesListContainer.addView(buildSkeletonRow());
            }
            return;
        }

        // Merge installed apps + any custom packages in selectedGames that are not launcher apps
        List<AppEntry> merged = new ArrayList<>(installedApps);
        Set<String> present = new LinkedHashSet<>();
        for (AppEntry e : installedApps) present.add(e.pkg);
        for (String pkg : selectedGames) {
            if (!present.contains(pkg)) {
                merged.add(new AppEntry(pkg, pkg, null, false));
            }
        }

        String q = searchQuery.toLowerCase(Locale.ROOT);
        List<AppEntry> selectedFirst = new ArrayList<>();
        List<AppEntry> unselectedRest = new ArrayList<>();

        for (AppEntry e : merged) {
            boolean isSel = selectedGames.contains(e.pkg);
            if (showOnlySelected && !isSel) continue;
            if (!q.isEmpty()
                    && !e.label.toLowerCase(Locale.ROOT).contains(q)
                    && !e.pkg.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            if (isSel) selectedFirst.add(e);
            else unselectedRest.add(e);
        }

        List<AppEntry> visible = new ArrayList<>(selectedFirst.size() + unselectedRest.size());
        visible.addAll(selectedFirst);
        visible.addAll(unselectedRest);

        if (visible.isEmpty()) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(dp(this, 24), dp(this, 28), dp(this, 24), dp(this, 28));

            TextView msg = bodyText(this, showOnlySelected
                    ? t("В ручном списке пока нет выбранных приложений. Переключите фильтр на «Все» или введите пакет выше.",
                        "No apps selected yet. Switch the filter to All or add a package above.")
                    : tf("По запросу «%s» приложения не найдены.", "No apps matching \"%s\".", searchQuery));
            msg.setGravity(Gravity.CENTER);
            empty.addView(msg);

            if (KernelBridge.isValidPackageName(searchQuery)) {
                TextView quickAdd = secondaryButton(this, tf("Добавить «%s»", "Add \"%s\"", searchQuery));
                quickAdd.setOnClickListener(v -> addManualPackage(searchQuery));
                LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                qlp.topMargin = dp(this, 14);
                empty.addView(quickAdd, qlp);
            }
            gamesListContainer.addView(empty);
            return;
        }

        for (int i = 0; i < visible.size(); i++) {
            if (i > 0) gamesListContainer.addView(hairline(this, true));
            gamesListContainer.addView(buildAppRow(visible.get(i)));
        }
    }

    private View buildSkeletonRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 12));

        View icon = new View(this);
        icon.setBackground(roundRect(this, BG_ELEVATED, 0, 8));
        row.addView(icon, new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));

        LinearLayout lines = new LinearLayout(this);
        lines.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        llp.leftMargin = dp(this, 14);

        View l1 = new View(this);
        l1.setBackground(roundRect(this, BG_ELEVATED, 0, 4));
        lines.addView(l1, new LinearLayout.LayoutParams(dp(this, 160), dp(this, 13)));

        View l2 = new View(this);
        l2.setBackground(roundRect(this, BG_ELEVATED, 0, 4));
        LinearLayout.LayoutParams l2p = new LinearLayout.LayoutParams(dp(this, 220), dp(this, 10));
        l2p.topMargin = dp(this, 8);
        lines.addView(l2, l2p);

        row.addView(lines, llp);
        return row;
    }

    private View buildAppRow(final AppEntry entry) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(this, 64));
        row.setPadding(dp(this, 16), dp(this, 10), dp(this, 16), dp(this, 10));
        row.setBackground(rippleSurface(this, Color.TRANSPARENT, 0, ACCENT_RIPPLE, 0));
        row.setClickable(true);

        if (entry.icon != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(entry.icon);
            row.addView(iv, new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));
        } else {
            TextView badge = monoDataText(this, "PKG", 11, INK_SECONDARY);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 8));
            row.addView(badge, new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));
        }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dp(this, 14);
        clp.rightMargin = dp(this, 12);

        TextView name = new TextView(this);
        name.setText(entry.installed ? entry.label : entry.pkg + t(" (вручную)", " (manual)"));
        name.setTextColor(INK_PRIMARY);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        name.setTypeface(SANS_MEDIUM);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(name);

        TextView pkgTv = monoDataText(this, entry.pkg, 11.5f, INK_MUTED);
        pkgTv.setSingleLine(true);
        pkgTv.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(pkgTv);

        row.addView(col, clp);

        final TactileSwitch sw = new TactileSwitch(this);
        sw.setChecked(selectedGames.contains(entry.pkg), false);
        TactileSwitch.OnToggleListener handler = checked -> {
            if (checked) selectedGames.add(entry.pkg);
            else selectedGames.remove(entry.pkg);
            persistGameList(checked
                    ? t("Добавлено в игровой режим: ", "Added to Game Mode: ") + entry.label
                    : t("Удалено из списка: ", "Removed from Game Mode: ") + entry.label);
            updateGamesFilterVisual();
            if (showOnlySelected && !checked) renderGamesList();
        };
        sw.setOnToggleListener(handler);
        row.setOnClickListener(v -> {
            boolean next = !sw.isChecked();
            sw.setChecked(next, true);
            handler.onToggle(next);
        });
        row.addView(sw);
        return row;
    }

    private void persistGameList(final String okMsg) {
        final String joined = KernelBridge.joinGameList(selectedGames);
        KernelBridge.prefs(this).edit().putString(KernelBridge.KEY_GAME_LIST, joined).apply();
        ioExec.execute(() -> {
            boolean ok = KernelBridge.writeNabuNode("game_list", joined);
            mainHandler.post(() -> {
                if (ok) showBanner(okMsg, 0);
                else showBanner(t("Сохранено локально, но запись в /sys/kernel/nabu_super/game_list не удалась",
                                  "Saved locally, but writing /sys/kernel/nabu_super/game_list failed"), 1);
            });
        });
    }

    // -------------------------------------------------------------------------
    // Tab 2: Kernel Engine Tuning
    // -------------------------------------------------------------------------

    private void buildTuningTab(LinearLayout parent) {
        parent.addView(titleText(this, t("Ядро и режимы", "Kernel & Modes")));

        TextView sub = bodyText(this, t(
                "Управление 4-режимным движком NabuSuper v3.0: глубокий сон, лёгкий обычный режим с авто-бустом по нагрузке, экономное видео и строгий игровой режим.",
                "Controls the 4-state NabuSuper v3.0 engine: deep hibernation, load-aware eco normal mode, power-saving video mode, and strict Game Mode."));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(this, 6);
        slp.bottomMargin = dp(this, 18);
        parent.addView(sub, slp);

        // Adaptive Power & Sleep Panel
        LinearLayout ecoPanel = surfacePanel(this);
        addPanelHeader(ecoPanel, t("Энергосбережение и авто-режимы", "Power Saving & Adaptive States"));
        swEnabled = addSwitchRow(ecoPanel, t("Адаптивный движок ядра", "Adaptive Kernel Engine"),
                t("Управляет режимами Сон, Обычный, Видео и Игра автоматически",
                  "Automatically manages Sleep, Normal, Video, and Game states"),
                checked -> toggleKernelBool("enabled", KernelBridge.KEY_ENABLED, checked));
        ecoPanel.addView(hairline(this, true));
        swAdaptiveBoost = addSwitchRow(ecoPanel, t("Умный авто-буст по нагрузке", "Smart Load-Aware Auto-Boost"),
                t("В обычном режиме держит лёгкие частоты и усыпляет лишние ядра, поднимая 2.42/2.96 ГГц только при реальной нагрузке CPU/GPU",
                  "Keeps light clocks and sleeps idle heavy cores in Normal mode, boosting 2.42/2.96 GHz only under real CPU/GPU load"),
                checked -> toggleKernelBool("adaptive_boost", KernelBridge.KEY_ADAPTIVE_BOOST, checked));
        ecoPanel.addView(hairline(this, true));
        swDeepSleep = addSwitchRow(ecoPanel, t("Глубокая гибернация при блокировке", "Deep Hibernation on Screen Off"),
                t("При выключении экрана усыпляет все тяжёлые ядра CPU 4-7, сбрасывает шины DDR/LLCC/L3 в 0 и ограничивает E-ядра до 1.11 ГГц",
                  "Sleeps all heavy CPU 4-7 cores on screen lock, resets DDR/LLCC/L3 floors to 0, and caps E-cores at 1.11 GHz"),
                checked -> toggleKernelBool("deep_sleep", KernelBridge.KEY_DEEP_SLEEP, checked));
        LinearLayout.LayoutParams ecoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ecoLp.bottomMargin = dp(this, 16);
        parent.addView(ecoPanel, ecoLp);

        // Game Mode Switches panel
        LinearLayout swPanel = surfacePanel(this);
        addPanelHeader(swPanel, t("Игровой режим (только для отмеченных игр)", "Game Mode (Checked Games Only)"));
        swAutoEngines = addSwitchRow(swPanel, t("Автоопределение движков (Unity/UE/DXVK)", "Auto-Detect Game Engines (Unity/UE/DXVK)"),
                t("Выключено: игровой режим включается строго только для приложений с галочкой во вкладке «Игры»",
                  "When off, Game Mode activates strictly for apps checked in the Games tab"),
                checked -> toggleKernelBool("auto_detect_engines", KernelBridge.KEY_AUTO_ENGINES, checked));
        swPanel.addView(hairline(this, true));
        swIsolation = addSwitchRow(swPanel, t("Изоляция ядер 4-7 для игр", "Isolate CPU 4-7 for Games"),
                t("Игровые потоки привязываются к Big и Prime (CPU 4-7), фоновые приложения выносятся на E-ядра (CPU 0-2)",
                  "Pins game render/logic threads to Big & Prime (CPU 4-7) and pushes background tasks onto E-cores (CPU 0-2)"),
                checked -> toggleKernelBool("core_isolation", KernelBridge.KEY_CORE_ISOLATION, checked));
        swPanel.addView(hairline(this, true));
        swTopBoost = addSwitchRow(swPanel, t("Разгон Big, Prime и DDR 7980 в играх", "Boost Big, Prime & DDR 7980 in Games"),
                t("Удерживает 2.42 / 2.96 ГГц и шину памяти 7980 MB/s при температуре ниже порога",
                  "Holds 2.42 / 2.96 GHz clocks and 7980 MB/s memory bus while board temperature stays below threshold"),
                checked -> toggleKernelBool("top_boost", KernelBridge.KEY_TOP_BOOST, checked));
        swPanel.addView(hairline(this, true));
        swBgReclaim = addSwitchRow(swPanel, t("Сжатие фона в ZSTD при старте игры", "ZSTD Background Reclaim on Game Start"),
                t("Автоматически выгружает неактивные приложения в ZRAM для стабильного 1% Low FPS",
                  "Automatically compresses inactive apps into ZRAM for steady 1% Low FPS"),
                checked -> toggleKernelBool("bg_reclaim", KernelBridge.KEY_BG_RECLAIM, checked));

        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.bottomMargin = dp(this, 16);
        parent.addView(swPanel, swLp);

        // Hardware floors & thermal ceiling panel
        LinearLayout hwPanel = surfacePanel(this);
        addPanelHeader(hwPanel, t("Частоты и термоконтроль", "Clocks & Thermal Control"));

        // DDR floor segments
        ddrSegBtns.clear();
        final int[] ddrValues = {0, 5472, 6881, 7980};
        final String[] ddrLabels = {t("Авто", "Auto"), "5472", "6881", "7980"};
        addSegmentedRow(hwPanel, t("Порог шины LPDDR4X вне игр (реком. Авто)", "Idle LPDDR4X Bus Floor (Auto recommended)"),
                ddrLabels, ddrSegBtns, idx -> {
                    int val = ddrValues[idx];
                    KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_DDR_FLOOR, val).apply();
                    lastSnap.ddrFloor = val;
                    updateSegmentSelection(ddrSegBtns, idx);
                    ioExec.execute(() -> {
                        boolean ok = KernelBridge.writeNabuNode("ddr_floor", String.valueOf(val));
                        mainHandler.post(() -> showBanner(ok
                                ? t("Порог LPDDR4X обновлён: ", "LPDDR4X floor updated: ") + ddrLabels[idx]
                                : t("Не удалось изменить порог LPDDR4X", "Failed to update LPDDR4X floor"), ok ? 0 : 2));
                    });
                });
        hwPanel.addView(hairline(this, true));

        // AdrenoBoost segments
        adrenoSegBtns.clear();
        final String[] abLabels = {t("Выкл", "Off"), t("Низкий", "Low"), t("Средний", "Med"), t("Макс", "Max")};
        addSegmentedRow(hwPanel, t("AdrenoBoost в играх (вне игр всегда Выкл)", "AdrenoBoost in Games (Always Off Outside Games)"),
                abLabels, adrenoSegBtns, idx -> {
                    KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_ADRENOBOOST, idx).apply();
                    lastSnap.adrenoBoost = idx;
                    updateSegmentSelection(adrenoSegBtns, idx);
                    ioExec.execute(() -> {
                        boolean ok = lastSnap.hasV3Kernel
                                ? KernelBridge.writeNabuNode("game_adrenoboost", String.valueOf(idx))
                                : KernelBridge.writeSysfs(
                                        "/sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost", String.valueOf(idx));
                        mainHandler.post(() -> showBanner(ok
                                ? t("AdrenoBoost в играх: ", "Game AdrenoBoost: ") + abLabels[idx]
                                : t("Не удалось изменить AdrenoBoost", "Failed to update AdrenoBoost"), ok ? 0 : 2));
                    });
                });
        hwPanel.addView(hairline(this, true));

        // Thermal ceiling slider (40..54 C)
        LinearLayout thermRow = new LinearLayout(this);
        thermRow.setOrientation(LinearLayout.VERTICAL);
        thermRow.setPadding(dp(this, 18), dp(this, 14), dp(this, 18), dp(this, 14));

        LinearLayout thermTop = new LinearLayout(this);
        thermTop.setOrientation(LinearLayout.HORIZONTAL);
        thermTop.setGravity(Gravity.CENTER_VERTICAL);
        TextView tTitle = new TextView(this);
        tTitle.setText(t("Температурный предел платы", "Board Thermal Ceiling"));
        tTitle.setTextColor(INK_PRIMARY);
        tTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tTitle.setTypeface(SANS_MEDIUM);
        thermTop.addView(tTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tempReadout = monoDataText(this, "48 °C", 14, ACCENT);
        thermTop.addView(tempReadout);
        thermRow.addView(thermTop);

        TextView tDesc = bodyText(this, t(
                "При достижении порога ядро временно снимает верхний разгон ядер до остывания на 3 °C.",
                "When reached, the kernel temporarily steps down top core boost until board temp cools by 3 °C."));
        LinearLayout.LayoutParams tdlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tdlp.topMargin = dp(this, 4);
        tdlp.bottomMargin = dp(this, 8);
        thermRow.addView(tDesc, tdlp);

        tempSeek = new SeekBar(this);
        tempSeek.setMax(14); // 40..54 C
        styleSeekBar(this, tempSeek);
        tempSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tempReadout.setText((40 + progress) + " °C");
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                int c = 40 + seekBar.getProgress();
                KernelBridge.prefs(MainActivity.this).edit().putInt(KernelBridge.KEY_MAX_TEMP_C, c).apply();
                lastSnap.maxBoardTempC = c;
                ioExec.execute(() -> {
                    boolean ok = KernelBridge.writeNabuNode("max_board_temp_mc", String.valueOf(c * 1000));
                    mainHandler.post(() -> showBanner(ok
                            ? tf("Температурный предел: %d °C", "Thermal ceiling: %d °C", c)
                            : t("Не удалось обновить температурный предел", "Failed to update thermal ceiling"), ok ? 0 : 2));
                });
            }
        });
        thermRow.addView(tempSeek);
        hwPanel.addView(thermRow);

        hwPanel.addView(hairline(this, true));

        LinearLayout actionFoot = new LinearLayout(this);
        actionFoot.setOrientation(LinearLayout.HORIZONTAL);
        actionFoot.setGravity(Gravity.END);
        actionFoot.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));
        tuningReclaimBtn = secondaryButton(this, t("Сжать фоновые процессы сейчас", "Compress Background Processes Now"));
        tuningReclaimBtn.setOnClickListener(v -> triggerReclaim(tuningReclaimBtn));
        actionFoot.addView(tuningReclaimBtn);
        hwPanel.addView(actionFoot);

        parent.addView(hwPanel);
    }

    private TactileSwitch addSwitchRow(LinearLayout panel, String title, String desc,
                                       TactileSwitch.OnToggleListener onToggle) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(this, 18), dp(this, 14), dp(this, 18), dp(this, 14));
        row.setBackground(rippleSurface(this, Color.TRANSPARENT, 0, ACCENT_RIPPLE, 0));
        row.setClickable(true);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.rightMargin = dp(this, 16);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(INK_PRIMARY);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTypeface(SANS_MEDIUM);
        col.addView(t);

        TextView d = bodyText(this, desc);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(this, 3);
        col.addView(d, dlp);

        row.addView(col, clp);

        final TactileSwitch sw = new TactileSwitch(this);
        sw.setOnToggleListener(checked -> {
            if (suppressControlCallbacks) return;
            onToggle.onToggle(checked);
        });
        row.setOnClickListener(v -> {
            if (!sw.isEnabled()) return;
            boolean next = !sw.isChecked();
            sw.setChecked(next, true);
            if (!suppressControlCallbacks) onToggle.onToggle(next);
        });
        row.addView(sw);
        panel.addView(row);
        return sw;
    }

    private interface OnSegSelect {
        void onSelect(int index);
    }

    private void addSegmentedRow(LinearLayout panel, String label, String[] items,
                                 List<TextView> holder, OnSegSelect listener) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(this, 18), dp(this, 14), dp(this, 18), dp(this, 14));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(INK_PRIMARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTypeface(SANS_MEDIUM);
        box.addView(tv);

        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setBackground(roundRect(this, BG_CANVAS, BORDER_SUBTLE, RADIUS_CONTROL_DP));
        strip.setPadding(dp(this, 3), dp(this, 3), dp(this, 3), dp(this, 3));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(this, 10);

        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            TextView chip = buildSegmentChip(items[i], false);
            chip.setOnClickListener(v -> listener.onSelect(idx));
            holder.add(chip);
            strip.addView(chip, new LinearLayout.LayoutParams(0, dp(this, 40), 1f));
        }

        box.addView(strip, slp);
        panel.addView(box);
    }

    private TextView buildSegmentChip(String label, boolean active) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(SANS_MEDIUM);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setPadding(dp(this, 12), dp(this, 6), dp(this, 12), dp(this, 6));
        tv.setClickable(true);
        tv.setFocusable(true);
        attachTactilePress(tv);
        styleSegmentChip(tv, active);
        return tv;
    }

    private void styleSegmentChip(TextView chip, boolean active) {
        if (active) {
            chip.setTextColor(INK_PRIMARY);
            chip.setBackground(roundRect(this, ACCENT_SUBTLE, ACCENT_BORDER, 6));
        } else {
            chip.setTextColor(INK_SECONDARY);
            chip.setBackground(rippleSurface(this, Color.TRANSPARENT, 0, ACCENT_RIPPLE, 6));
        }
    }

    private void updateSegmentSelection(List<TextView> chips, int activeIdx) {
        for (int i = 0; i < chips.size(); i++) {
            styleSegmentChip(chips.get(i), i == activeIdx);
        }
    }

    // -------------------------------------------------------------------------
    // Tab 3: Video & 4K Hardware Eco
    // -------------------------------------------------------------------------

    private void buildVideoTab(LinearLayout parent) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(titleText(this, t("Видео и 4K Эко", "Video & 4K Eco")),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        vidStatePill = monoDataText(this, t("Обычный режим", "Normal Mode"), 12, INK_SECONDARY);
        vidStatePill.setPadding(dp(this, 12), dp(this, 6), dp(this, 12), dp(this, 6));
        vidStatePill.setBackground(roundRect(this, BG_SURFACE, BORDER_SUBTLE, 99));
        header.addView(vidStatePill);

        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = dp(this, 18);
        parent.addView(header, hlp);

        // Hero Eco Mode switch panel
        LinearLayout hero = surfacePanel(this);
        LinearLayout heroTop = new LinearLayout(this);
        heroTop.setOrientation(LinearLayout.VERTICAL);
        heroTop.setPadding(dp(this, 18), dp(this, 16), dp(this, 18), dp(this, 16));

        vidHeroTitle = new TextView(this);
        vidHeroTitle.setText(t("Экономичный просмотр видео до 4K60 HDR", "Power-Saving Video Playback up to 4K60 HDR"));
        vidHeroTitle.setTextColor(INK_PRIMARY);
        vidHeroTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        vidHeroTitle.setTypeface(SANS_BOLD);
        heroTop.addView(vidHeroTitle);

        vidHeroDesc = bodyText(this, t(
                "При открытии отмеченных видеоприложений ядро само усыпляет прожорливые ядра CPU 4-7, " +
                "сбрасывает шины DDR/LLCC/L3 в 0 и декодирует 4K60 HDR аппаратным блоком Qualcomm Venus VPU.",
                "When opening checked video apps, the kernel automatically sleeps heavy CPU 4-7 cores, " +
                "drops DDR/LLCC/L3 floors to 0, and decodes 4K60 HDR on Qualcomm Venus hardware VPU."));
        LinearLayout.LayoutParams hdlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hdlp.topMargin = dp(this, 4);
        heroTop.addView(vidHeroDesc, hdlp);
        hero.addView(heroTop);

        hero.addView(hairline(this, true));

        LinearLayout heroAct = new LinearLayout(this);
        heroAct.setOrientation(LinearLayout.HORIZONTAL);
        heroAct.setGravity(Gravity.CENTER_VERTICAL);
        heroAct.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));
        heroAct.setBackground(rippleSurface(this, Color.TRANSPARENT, 0, ACCENT_RIPPLE, 0));
        heroAct.setClickable(true);

        TextView ecoLbl = new TextView(this);
        ecoLbl.setText(t("Принудительный Эко-режим 4K", "Force 4K Eco Mode"));
        ecoLbl.setTextColor(INK_PRIMARY);
        ecoLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        ecoLbl.setTypeface(SANS_MEDIUM);
        heroAct.addView(ecoLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        vidPowerChip = monoDataText(this, t("... Вт", "... W"), 12, INK_SECONDARY);
        vidPowerChip.setPadding(dp(this, 10), dp(this, 5), dp(this, 10), dp(this, 5));
        vidPowerChip.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 99));
        LinearLayout.LayoutParams pclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pclp.rightMargin = dp(this, 14);
        heroAct.addView(vidPowerChip, pclp);

        swVideoEco = new TactileSwitch(this);
        swVideoEco.setOnToggleListener(checked -> {
            if (suppressControlCallbacks) return;
            toggleVideoEco(checked);
        });
        heroAct.setOnClickListener(v -> {
            if (swVideoEco == null || !swVideoEco.isEnabled()) return;
            boolean next = !swVideoEco.isChecked();
            swVideoEco.setChecked(next, true);
            toggleVideoEco(next);
        });
        heroAct.addView(swVideoEco);
        hero.addView(heroAct);

        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.bottomMargin = dp(this, 16);
        parent.addView(hero, plp);

        // Telemetry grid: 2 columns on landscape, 1 on portrait
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(isWideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        LinearLayout leftCol = surfacePanel(this);
        addPanelHeader(leftCol, t("Энергия и экран", "Power & Display"));
        vidWatts    = addMetricRow(leftCol, t("Потребление батареи", "Battery Draw"), "...");
        vidHzRow    = addMetricRow(leftCol, t("Частота экрана", "Refresh Rate"), "...");
        vidCoresRow = addMetricRow(leftCol, t("Ядра Big / Prime", "Big / Prime Cores"), "...");
        vidVenusRow = addMetricRow(leftCol, "Venus VPU (HW 4K)", "...");

        LinearLayout rightCol = surfacePanel(this);
        addPanelHeader(rightCol, t("Лимиты видеопрофиля", "Video Profile Limits"));
        vidCpuCapRow = addMetricRow(rightCol, t("Лимит Big / Prime", "Big / Prime Cap"), "...");
        vidGpuCapRow = addMetricRow(rightCol, t("Лимит Adreno 640", "Adreno 640 Cap"), "...");
        vidDdrRow    = addMetricRow(rightCol, t("Шина LPDDR4X", "LPDDR4X Bus"), "...");
        addMetricRow(rightCol, t("Кодеки / HDR", "Codecs / HDR"), "VP9 4K139 · HEVC · HDR10");

        if (isWideLayout) {
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp1.rightMargin = dp(this, 10);
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp2.leftMargin = dp(this, 10);
            grid.addView(leftCol, lp1);
            grid.addView(rightCol, lp2);
        } else {
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp1.bottomMargin = dp(this, 14);
            grid.addView(leftCol, lp1);
            grid.addView(rightCol, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.bottomMargin = dp(this, 16);
        parent.addView(grid, glp);

        // Video Playback & Refresh Controls panel
        LinearLayout ctlPanel = surfacePanel(this);
        addPanelHeader(ctlPanel, t("Параметры воспроизведения", "Playback Settings"));

        vidHzSegBtns.clear();
        final String[] hzLabels = {t("60 Гц", "60 Hz"), t("Авто 60-120", "Auto 60-120"), t("120 Гц", "120 Hz")};
        addSegmentedRow(ctlPanel, t("Частота обновления экрана", "Display Refresh Rate"), hzLabels, vidHzSegBtns, idx -> {
            final int gen = ++mutationGen;
            mainHandler.removeCallbacks(pollRunnable);
            updateSegmentSelection(vidHzSegBtns, idx);
            lastSnap.refreshMinHz = (idx == 2) ? 120 : 60;
            lastSnap.refreshPeakHz = (idx == 0) ? 60 : 120;
            if (lastSnap.videoForce) {
                KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_VIDEO_HZ_MODE, idx).apply();
            } else {
                KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_PRE_VIDEO_HZ, idx).apply();
            }
            ioExec.execute(() -> {
                boolean ok = KernelBridge.setRefreshRateMode(idx);
                mainHandler.post(() -> {
                    if (gen != mutationGen) return;
                    showBanner(ok ? t("Частота экрана: ", "Refresh rate: ") + hzLabels[idx]
                            : t("Не удалось переключить частоту экрана", "Failed to change refresh rate"), ok ? 0 : 2);
                    if (activityVisible) mainHandler.postDelayed(pollRunnable, 1200);
                });
            });
        });
        ctlPanel.addView(hairline(this, true));

        vidProfSegBtns.clear();
        final String[] profLabels = {t("Эко 4K", "Eco 4K"), t("Баланс 4K", "Balanced 4K"), t("Макс. эко", "Max Eco")};
        addSegmentedRow(ctlPanel, t("Профиль усыпления ядер для видео", "Video Core-Sleep Profile"), profLabels, vidProfSegBtns, idx -> {
            final int gen = ++mutationGen;
            mainHandler.removeCallbacks(pollRunnable);
            KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_VIDEO_PROFILE, idx).apply();
            lastSnap.videoProfile = idx;
            updateSegmentSelection(vidProfSegBtns, idx);
            ioExec.execute(() -> {
                boolean ok;
                if (lastSnap.hasV3Kernel) {
                    ok = KernelBridge.writeNabuNode("video_profile", String.valueOf(idx));
                } else if (lastSnap.videoEcoActive) {
                    int hz = KernelBridge.prefs(this).getInt(KernelBridge.KEY_VIDEO_HZ_MODE, 0);
                    ok = KernelBridge.applyVideoEcoMode(MainActivity.this, true, idx, hz);
                } else {
                    ok = true;
                }
                mainHandler.post(() -> {
                    if (gen != mutationGen) return;
                    showBanner(ok ? t("Видеопрофиль: ", "Video profile: ") + profLabels[idx]
                            : t("Ошибка применения видеопрофиля", "Failed to apply video profile"), ok ? 0 : 2);
                    if (activityVisible) mainHandler.postDelayed(pollRunnable, 1200);
                });
            });
        });
        ctlPanel.addView(hairline(this, true));

        vidColorSegBtns.clear();
        final String[] vcLabels = {t("Стандарт", "Standard"), t("Кино D65", "Cinema D65"), t("HDR Яркий", "HDR Vivid"), t("Ночной", "Night")};
        addSegmentedRow(ctlPanel, t("Цветовой профиль видео (HWC)", "Video Color Profile (HWC)"), vcLabels, vidColorSegBtns, idx -> {
            int[] p = VIDEO_COLOR_PRESETS[idx];
            lastSnap.kcalR = p[0]; lastSnap.kcalG = p[1]; lastSnap.kcalB = p[2];
            lastSnap.kcalSat = p[3]; lastSnap.kcalCont = p[4]; lastSnap.kcalVal = p[5];
            updateSegmentSelection(vidColorSegBtns, idx);
            applyKcalNow(t("Цветовой профиль видео: ", "Video color profile: ") + vcLabels[idx]);
        });

        LinearLayout.LayoutParams cplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cplp.bottomMargin = dp(this, 16);
        parent.addView(ctlPanel, cplp);

        // Browser 4K HW Eco Optimizer panel
        LinearLayout broPanel = surfacePanel(this);
        addPanelHeader(broPanel, t("Браузер: 4K и экономия заряда", "Browser: 4K Hardware Eco"));
        vidBrowserName   = addMetricRow(broPanel, t("Браузер", "Browser"), "...");
        vidBrowserStatus = addMetricRow(broPanel, t("Состояние флагов", "Flags Status"), "...");
        broPanel.addView(hairline(this, true));

        TextView broDesc = bodyText(this, t(
                "Включает zero-copy видео, GPU-растеризацию, снятие блокировки Adreno 640, HTTP/3 QUIC, " +
                "параллельную буферизацию и 60 Гц тик основного потока. Вкладки, история и аккаунт сохраняются.",
                "Enables zero-copy video, GPU rasterization, Adreno 640 blocklist override, HTTP/3 QUIC, " +
                "parallel buffering, and 60 Hz main-thread throttling. Tabs, history, and sign-in are preserved."));
        broDesc.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));
        broPanel.addView(broDesc);

        broPanel.addView(hairline(this, true));

        LinearLayout broFoot = new LinearLayout(this);
        broFoot.setOrientation(isWideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        broFoot.setGravity(Gravity.END);
        broFoot.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));

        vidBroResetBtn = secondaryButton(this, t("Сбросить флаги", "Reset Flags"));
        vidBroResetBtn.setOnClickListener(v -> runBrowserVideoOpt(false));
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (isWideLayout) brlp.rightMargin = dp(this, 10);
        else brlp.bottomMargin = dp(this, 10);
        broFoot.addView(vidBroResetBtn, brlp);

        vidBroOptBtn = primaryButton(this, t("Настроить браузер на 4K Эко", "Optimize Browser for 4K Eco"));
        vidBroOptBtn.setOnClickListener(v -> runBrowserVideoOpt(true));
        broFoot.addView(vidBroOptBtn, new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        broPanel.addView(broFoot);
        LinearLayout.LayoutParams broLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        broLp.bottomMargin = dp(this, 18);
        parent.addView(broPanel, broLp);

        // Per-App Video Mode selector (writes to /sys/kernel/nabu_super/video_list)
        TextView vidAppsHeading = sectionHeading(this, t("Приложения для авто-режима видео", "Auto Video Mode Apps"));
        LinearLayout.LayoutParams vahlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vahlp.bottomMargin = dp(this, 4);
        parent.addView(vidAppsHeading, vahlp);

        TextView vidAppsSub = bodyText(this, t(
                "Отмеченные браузеры и плееры автоматически переводят ядро в экономный режим видео с усыплением ядер CPU 4-7.",
                "Checked browsers and players automatically switch the kernel into Video Eco mode with CPU 4-7 asleep."));
        LinearLayout.LayoutParams vaslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vaslp.bottomMargin = dp(this, 12);
        parent.addView(vidAppsSub, vaslp);

        LinearLayout vControls = new LinearLayout(this);
        vControls.setOrientation(isWideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        vControls.setGravity(Gravity.CENTER_VERTICAL);

        EditText vSearchInput = buildInput(t("Поиск видеоприложения или браузера", "Search video app or browser"));
        vSearchInput.setText(videoSearchQuery);
        vSearchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        vSearchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                videoSearchQuery = s.toString().trim();
                renderVideosList();
            }
        });
        vControls.addView(vSearchInput, new LinearLayout.LayoutParams(
                isWideLayout ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                dp(this, 44), isWideLayout ? 1f : 0f));

        LinearLayout vFilterRow = new LinearLayout(this);
        vFilterRow.setOrientation(LinearLayout.HORIZONTAL);
        vFilterRow.setBackground(roundRect(this, BG_SURFACE, BORDER_SUBTLE, RADIUS_CONTROL_DP));
        vFilterRow.setPadding(dp(this, 3), dp(this, 3), dp(this, 3), dp(this, 3));

        vidFilterAllBtn = buildSegmentChip(t("Все", "All"), !showOnlySelectedVideos);
        vidFilterSelBtn = buildSegmentChip(tf("Выбраны (%d)", "Selected (%d)", selectedVideos.size()), showOnlySelectedVideos);
        vidFilterAllBtn.setOnClickListener(v -> {
            showOnlySelectedVideos = false;
            updateVideosFilterVisual();
            renderVideosList();
        });
        vidFilterSelBtn.setOnClickListener(v -> {
            showOnlySelectedVideos = true;
            updateVideosFilterVisual();
            renderVideosList();
        });
        vFilterRow.addView(vidFilterAllBtn, new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : 0, dp(this, 36),
                isWideLayout ? 0f : 1f));
        vFilterRow.addView(vidFilterSelBtn, new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : 0, dp(this, 36),
                isWideLayout ? 0f : 1f));

        LinearLayout.LayoutParams vflp = new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                dp(this, 44));
        if (isWideLayout) vflp.leftMargin = dp(this, 12);
        else vflp.topMargin = dp(this, 10);
        vControls.addView(vFilterRow, vflp);

        LinearLayout.LayoutParams vclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vclp.bottomMargin = dp(this, 12);
        parent.addView(vControls, vclp);

        LinearLayout vManualPanel = surfacePanel(this);
        vManualPanel.setPadding(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        TextView vManLbl = new TextView(this);
        vManLbl.setText(t("Добавить видеопакет вручную", "Add video package manually"));
        vManLbl.setTextColor(INK_PRIMARY);
        vManLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        vManLbl.setTypeface(SANS_MEDIUM);
        vManualPanel.addView(vManLbl);

        LinearLayout vAddRow = new LinearLayout(this);
        vAddRow.setOrientation(LinearLayout.HORIZONTAL);
        vAddRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams varlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        varlp.topMargin = dp(this, 8);

        vidManualInput = buildInput(t("Например: com.yandex.browser.alpha", "Example: com.google.android.youtube"));
        vidManualInput.setTypeface(MONO_DATA);
        vidManualInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        vidManualInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        vidManualInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                addManualVideoPackage(vidManualInput.getText().toString());
                return true;
            }
            return false;
        });
        vAddRow.addView(vidManualInput, new LinearLayout.LayoutParams(0, dp(this, 44), 1f));

        TextView vAddBtn = primaryButton(this, t("Добавить", "Add"));
        vAddBtn.setOnClickListener(v -> addManualVideoPackage(vidManualInput.getText().toString()));
        LinearLayout.LayoutParams vablp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(this, 44));
        vablp.leftMargin = dp(this, 10);
        vAddRow.addView(vAddBtn, vablp);
        vManualPanel.addView(vAddRow, varlp);

        vidManualErr = new TextView(this);
        vidManualErr.setTextColor(STATE_ERR);
        vidManualErr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        vidManualErr.setVisibility(View.GONE);
        LinearLayout.LayoutParams velp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        velp.topMargin = dp(this, 6);
        vManualPanel.addView(vidManualErr, velp);

        LinearLayout.LayoutParams vmplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vmplp.bottomMargin = dp(this, 14);
        parent.addView(vManualPanel, vmplp);

        videosListContainer = surfacePanel(this);
        parent.addView(videosListContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        renderVideosList();
    }

    private void updateVideosFilterVisual() {
        if (vidFilterAllBtn == null || vidFilterSelBtn == null) return;
        styleSegmentChip(vidFilterAllBtn, !showOnlySelectedVideos);
        vidFilterSelBtn.setText(tf("Выбраны (%d)", "Selected (%d)", selectedVideos.size()));
        styleSegmentChip(vidFilterSelBtn, showOnlySelectedVideos);
    }

    private void addManualVideoPackage(String raw) {
        String pkg = raw == null ? "" : raw.trim();
        if (!KernelBridge.isValidPackageName(pkg)) {
            if (vidManualErr != null) {
                vidManualErr.setText(t("Введите корректный идентификатор пакета с точкой",
                                       "Enter a valid dot-separated package name"));
                vidManualErr.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (vidManualErr != null) vidManualErr.setVisibility(View.GONE);
        selectedVideos.add(pkg);
        if (vidManualInput != null) vidManualInput.setText("");
        persistVideoList(t("Добавлено в авто-режим видео: ", "Added to Video Auto-Mode: ") + pkg);
        updateVideosFilterVisual();
        renderVideosList();
    }

    private void persistVideoList(final String okMsg) {
        final String joined = KernelBridge.joinGameList(selectedVideos);
        KernelBridge.prefs(this).edit().putString(KernelBridge.KEY_VIDEO_LIST, joined).apply();
        ioExec.execute(() -> {
            boolean ok = KernelBridge.writeNabuNode("video_list", joined);
            mainHandler.post(() -> {
                if (ok) showBanner(okMsg, 0);
                else showBanner(t("Сохранено локально (узел video_list доступен в ядре v3.0)",
                                  "Saved locally (video_list node requires v3.0 kernel)"), 1);
            });
        });
    }

    private void renderVideosList() {
        if (videosListContainer == null) return;
        videosListContainer.removeAllViews();

        if (!appsLoaded) {
            for (int i = 0; i < 4; i++) {
                if (i > 0) videosListContainer.addView(hairline(this, true));
                videosListContainer.addView(buildSkeletonRow());
            }
            return;
        }

        List<AppEntry> merged = new ArrayList<>(installedApps);
        Set<String> present = new LinkedHashSet<>();
        for (AppEntry e : installedApps) present.add(e.pkg);
        for (String pkg : selectedVideos) {
            if (!present.contains(pkg)) {
                merged.add(new AppEntry(pkg, pkg, null, false));
            }
        }

        String q = videoSearchQuery.toLowerCase(Locale.ROOT);
        List<AppEntry> selFirst = new ArrayList<>();
        List<AppEntry> rest = new ArrayList<>();
        for (AppEntry e : merged) {
            boolean isSel = selectedVideos.contains(e.pkg);
            if (showOnlySelectedVideos && !isSel) continue;
            if (!q.isEmpty()
                    && !e.label.toLowerCase(Locale.ROOT).contains(q)
                    && !e.pkg.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            if (isSel) selFirst.add(e);
            else rest.add(e);
        }

        List<AppEntry> visible = new ArrayList<>(selFirst.size() + rest.size());
        visible.addAll(selFirst);
        visible.addAll(rest);

        if (visible.isEmpty()) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(dp(this, 24), dp(this, 24), dp(this, 24), dp(this, 24));
            TextView msg = bodyText(this, showOnlySelectedVideos
                    ? t("Нет выбранных видеоприложений. Переключите фильтр на «Все».",
                        "No video apps selected. Switch filter to All.")
                    : tf("По запросу «%s» приложения не найдены.", "No apps matching \"%s\".", videoSearchQuery));
            msg.setGravity(Gravity.CENTER);
            empty.addView(msg);
            videosListContainer.addView(empty);
            return;
        }

        for (int i = 0; i < visible.size(); i++) {
            if (i > 0) videosListContainer.addView(hairline(this, true));
            videosListContainer.addView(buildVideoAppRow(visible.get(i)));
        }
    }

    private View buildVideoAppRow(final AppEntry entry) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(this, 64));
        row.setPadding(dp(this, 16), dp(this, 10), dp(this, 16), dp(this, 10));
        row.setBackground(rippleSurface(this, Color.TRANSPARENT, 0, ACCENT_RIPPLE, 0));
        row.setClickable(true);

        if (entry.icon != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(entry.icon);
            row.addView(iv, new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));
        } else {
            TextView badge = monoDataText(this, "VID", 11, INK_SECONDARY);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 8));
            row.addView(badge, new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));
        }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dp(this, 14);
        clp.rightMargin = dp(this, 12);

        TextView name = new TextView(this);
        name.setText(entry.installed ? entry.label : entry.pkg + t(" (вручную)", " (manual)"));
        name.setTextColor(INK_PRIMARY);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        name.setTypeface(SANS_MEDIUM);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(name);

        TextView pkgTv = monoDataText(this, entry.pkg, 11.5f, INK_MUTED);
        pkgTv.setSingleLine(true);
        pkgTv.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(pkgTv);

        row.addView(col, clp);

        final TactileSwitch sw = new TactileSwitch(this);
        sw.setChecked(selectedVideos.contains(entry.pkg), false);
        TactileSwitch.OnToggleListener handler = checked -> {
            if (checked) selectedVideos.add(entry.pkg);
            else selectedVideos.remove(entry.pkg);
            persistVideoList(checked
                    ? t("Авто-видео включено для: ", "Auto-video enabled for: ") + entry.label
                    : t("Удалено из видеосписка: ", "Removed from video list: ") + entry.label);
            updateVideosFilterVisual();
            if (showOnlySelectedVideos && !checked) renderVideosList();
        };
        sw.setOnToggleListener(handler);
        row.setOnClickListener(v -> {
            boolean next = !sw.isChecked();
            sw.setChecked(next, true);
            handler.onToggle(next);
        });
        row.addView(sw);
        return row;
    }

    private void toggleVideoEco(final boolean enable) {
        final int gen = ++mutationGen;
        mainHandler.removeCallbacks(pollRunnable);

        if (enable && !lastSnap.videoForce) {
            int curHzMode = KernelBridge.inferRefreshMode(lastSnap.refreshMinHz, lastSnap.refreshPeakHz);
            KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_PRE_VIDEO_HZ, curHzMode).apply();
        }
        lastSnap.videoForce = enable;
        lastSnap.videoEcoActive = enable;
        if (!enable && "VIDEO".equalsIgnoreCase(lastSnap.state) && "manual-video".equals(lastSnap.activePkg)) {
            lastSnap.state = "NORMAL";
            lastSnap.activePkg = "none";
        }
        applySnapshotToVisibleTab();

        final int profileIdx = KernelBridge.prefs(this).getInt(KernelBridge.KEY_VIDEO_PROFILE, 0);
        final int hzMode = KernelBridge.prefs(this).getInt(KernelBridge.KEY_VIDEO_HZ_MODE, 0);
        ioExec.execute(() -> {
            boolean ok = KernelBridge.applyVideoEcoMode(MainActivity.this, enable, profileIdx, hzMode);
            mainHandler.post(() -> {
                if (gen != mutationGen) return;
                showBanner(ok
                        ? (enable ? t("Принудительный Эко-режим 4K включён", "Force 4K Eco Mode enabled")
                                  : t("Принудительный режим выключен (авто-режим ядра активен)", "Forced mode disabled (kernel auto-mode active)"))
                        : t("Не удалось переключить Эко-режим видео", "Failed to toggle Video Eco mode"), ok ? 0 : 2);
                // Delay next poll slightly so kernel poll thread finishes VIDEO -> NORMAL transition
                mainHandler.removeCallbacks(pollRunnable);
                if (activityVisible) {
                    mainHandler.postDelayed(pollRunnable, 1700);
                }
            });
        });
    }

    private void runBrowserVideoOpt(final boolean enable) {
        final String pkg = lastSnap.detectedBrowserPkg;
        if (TextUtils.isEmpty(pkg)) {
            showBanner(t("Поддерживаемый Chromium-браузер не найден", "No supported Chromium browser detected"), 1);
            return;
        }
        if (vidBroOptBtn != null) { vidBroOptBtn.setEnabled(false); vidBroOptBtn.setAlpha(0.55f); }
        if (vidBroResetBtn != null) { vidBroResetBtn.setEnabled(false); vidBroResetBtn.setAlpha(0.55f); }
        ioExec.execute(() -> {
            boolean ok = KernelBridge.configureBrowserVideoOpt(MainActivity.this, pkg, enable);
            mainHandler.post(() -> {
                showBanner(ok
                        ? (enable ? t("Браузер настроен на 4K Эко (перезапущен для применения)", "Browser optimized for 4K Eco (restarted to apply)")
                                  : t("Флаги браузера сброшены на стандартные", "Browser flags reset to defaults"))
                        : t("Не удалось обновить конфигурацию браузера", "Failed to update browser configuration"), ok ? 0 : 2);
                refreshSnapshot(false);
            });
        });
    }

    private int matchVideoColorPreset() {
        for (int i = 0; i < VIDEO_COLOR_PRESETS.length; i++) {
            int[] p = VIDEO_COLOR_PRESETS[i];
            if (lastSnap.kcalR == p[0] && lastSnap.kcalG == p[1] && lastSnap.kcalB == p[2]
                    && lastSnap.kcalSat == p[3] && lastSnap.kcalCont == p[4] && lastSnap.kcalVal == p[5]) {
                return i;
            }
        }
        return -1;
    }

    // -------------------------------------------------------------------------
    // Tab 4: Display (HWC / KCAL) & Power
    // -------------------------------------------------------------------------

    private void buildDisplayTab(LinearLayout parent) {
        parent.addView(titleText(this, t("Дисплей и питание", "Display & Power")));

        TextView sub = bodyText(this, t(
                "Живой анализ зарядки и разрядки в ваттах с рекомендациями, калибровка BMS, обход зарядки и аппаратный цвет HWC/PCC.",
                "Live charge/discharge wattage analyzer with recommendations, BMS calibration, bypass charging, and HWC/PCC color calibration."));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(this, 6);
        slp.bottomMargin = dp(this, 18);
        parent.addView(sub, slp);

        // Live Charger & Discharge Analytics + Optimizer Panel
        LinearLayout pwrAnalyticsPanel = surfacePanel(this);
        pwrStateBadge = addPanelHeaderWithBadge(pwrAnalyticsPanel, t("Зарядка и разрядка (анализ)", "Charge & Discharge Analyzer"), "...");

        // Dual Hero Wattage Strip (Adapter Input W vs Battery Net W)
        LinearLayout heroWatts = new LinearLayout(this);
        heroWatts.setOrientation(isWideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        LinearLayout inBox = new LinearLayout(this);
        inBox.setOrientation(LinearLayout.VERTICAL);
        inBox.setPadding(dp(this, 18), dp(this, 14), dp(this, 18), dp(this, 14));
        TextView inLbl = new TextView(this);
        inLbl.setText(t("Адаптер (вход USB-C)", "Adapter (USB-C Input)"));
        inLbl.setTextColor(INK_SECONDARY);
        inLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        inLbl.setTypeface(SANS_MEDIUM);
        inBox.addView(inLbl);
        pwrInHeroVal = monoDataText(this, t("0.0 Вт", "0.0 W"), 22, INK_PRIMARY);
        pwrInHeroVal.setTypeface(MONO_DATA, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams ivlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ivlp.topMargin = dp(this, 4);
        inBox.addView(pwrInHeroVal, ivlp);
        pwrInHeroSub = monoDataText(this, t("Не подключён", "Disconnected"), 11.5f, INK_MUTED);
        LinearLayout.LayoutParams islp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        islp.topMargin = dp(this, 2);
        inBox.addView(pwrInHeroSub, islp);

        LinearLayout batBox = new LinearLayout(this);
        batBox.setOrientation(LinearLayout.VERTICAL);
        batBox.setPadding(dp(this, 18), dp(this, 14), dp(this, 18), dp(this, 14));
        TextView batLbl = new TextView(this);
        batLbl.setText(t("Батарея (нетто)", "Battery (Net)"));
        batLbl.setTextColor(INK_SECONDARY);
        batLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        batLbl.setTypeface(SANS_MEDIUM);
        batBox.addView(batLbl);
        pwrBatHeroVal = monoDataText(this, t("0.00 Вт", "0.00 W"), 22, INK_PRIMARY);
        pwrBatHeroVal.setTypeface(MONO_DATA, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams bvlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bvlp.topMargin = dp(this, 4);
        batBox.addView(pwrBatHeroVal, bvlp);
        pwrBatHeroSub = monoDataText(this, "...", 11.5f, INK_MUTED);
        LinearLayout.LayoutParams bslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bslp.topMargin = dp(this, 2);
        batBox.addView(pwrBatHeroSub, bslp);

        if (isWideLayout) {
            heroWatts.addView(inBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            heroWatts.addView(hairline(this, false));
            heroWatts.addView(batBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        } else {
            heroWatts.addView(inBox, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            heroWatts.addView(hairline(this, true));
            heroWatts.addView(batBox, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        pwrAnalyticsPanel.addView(heroWatts);
        pwrAnalyticsPanel.addView(hairline(this, true));

        pwrProtoRow   = addMetricRow(pwrAnalyticsPanel, t("Протокол и лимит адаптера", "Protocol & Adapter Limit"), "...");
        pwrSysLoadRow = addMetricRow(pwrAnalyticsPanel, t("Нагрузка системы / статистика", "System Load / Session Stats"), "...");
        pwrRateEtaRow = addMetricRow(pwrAnalyticsPanel, t("Скорость и прогноз", "Rate & Estimate"), "...");
        pwrThermRow   = addMetricRow(pwrAnalyticsPanel, t("Термоконтроль питания", "Charging Thermals"), "...");

        pwrAnalyticsPanel.addView(hairline(this, true));

        pwrAdviceBox = new LinearLayout(this);
        pwrAdviceBox.setOrientation(LinearLayout.VERTICAL);
        pwrAdviceBox.setPadding(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 14));
        pwrAnalyticsPanel.addView(pwrAdviceBox);

        LinearLayout.LayoutParams palp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        palp.bottomMargin = dp(this, 16);
        parent.addView(pwrAnalyticsPanel, palp);

        // KCAL Panel
        LinearLayout kcalPanel = surfacePanel(this);
        addPanelHeader(kcalPanel, t("Калибровка цвета (HWC / KCAL)", "Color Calibration (HWC / KCAL)"));

        kcalNotice = bodyText(this, t("Для калибровки цвета требуется доступ root.", "Root access is required for color calibration."));
        kcalNotice.setTextColor(STATE_WARN);
        kcalNotice.setPadding(dp(this, 18), dp(this, 10), dp(this, 18), dp(this, 4));
        kcalNotice.setVisibility(View.GONE);
        kcalPanel.addView(kcalNotice);

        kcalPresetBtns.clear();
        final String[] presetLabels = {t("Стандарт", "Standard"), t("Насыщенный", "Vivid"), t("Тёплый", "Warm"), t("Холодный", "Cool")};
        addSegmentedRow(kcalPanel, t("Профили экрана", "Display Presets"), presetLabels, kcalPresetBtns, idx -> {
            int[] p = KCAL_PRESETS[idx];
            lastSnap.kcalR = p[0]; lastSnap.kcalG = p[1]; lastSnap.kcalB = p[2];
            lastSnap.kcalSat = p[3]; lastSnap.kcalCont = p[4]; lastSnap.kcalVal = p[5];
            updateSegmentSelection(kcalPresetBtns, idx);
            syncKcalSlidersFromSnap();
            applyKcalNow(t("Профиль экрана: ", "Display profile: ") + presetLabels[idx]);
        });
        kcalPanel.addView(hairline(this, true));

        LinearLayout slidersWrap = new LinearLayout(this);
        slidersWrap.setOrientation(LinearLayout.VERTICAL);
        slidersWrap.setPadding(dp(this, 18), dp(this, 10), dp(this, 18), dp(this, 10));

        tvKcalR = new TextView(this); sbKcalR = addKcalSlider(slidersWrap, t("Красный (R)", "Red (R)"), 100, 256, tvKcalR);
        tvKcalG = new TextView(this); sbKcalG = addKcalSlider(slidersWrap, t("Зелёный (G)", "Green (G)"), 100, 256, tvKcalG);
        tvKcalB = new TextView(this); sbKcalB = addKcalSlider(slidersWrap, t("Синий (B)", "Blue (B)"), 100, 256, tvKcalB);
        tvKcalSat = new TextView(this); sbKcalSat = addKcalSlider(slidersWrap, t("Насыщенность", "Saturation"), 128, 355, tvKcalSat);
        tvKcalCont = new TextView(this); sbKcalCont = addKcalSlider(slidersWrap, t("Контраст", "Contrast"), 224, 320, tvKcalCont);
        tvKcalVal = new TextView(this); sbKcalVal = addKcalSlider(slidersWrap, t("Яркость матрицы", "Panel Value"), 224, 320, tvKcalVal);
        kcalPanel.addView(slidersWrap);

        kcalPanel.addView(hairline(this, true));
        LinearLayout kFoot = new LinearLayout(this);
        kFoot.setOrientation(LinearLayout.HORIZONTAL);
        kFoot.setGravity(Gravity.END);
        kFoot.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));
        kcalResetBtn = secondaryButton(this, t("Сбросить калибровку", "Reset Calibration"));
        kcalResetBtn.setOnClickListener(v -> {
            lastSnap.kcalR = 256; lastSnap.kcalG = 256; lastSnap.kcalB = 256;
            lastSnap.kcalSat = 255; lastSnap.kcalCont = 255; lastSnap.kcalVal = 255;
            updateSegmentSelection(kcalPresetBtns, 0);
            syncKcalSlidersFromSnap();
            applyKcalNow(t("Калибровка цвета сброшена", "Color calibration reset"));
        });
        kFoot.addView(kcalResetBtn);
        kcalPanel.addView(kFoot);

        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        klp.bottomMargin = dp(this, 16);
        parent.addView(kcalPanel, klp);

        // Power, Language & Boot Panel
        LinearLayout pwrPanel = surfacePanel(this);
        addPanelHeader(pwrPanel, t("Питание, язык и автозапуск", "Power, Language & Autostart"));

        tvBatPowerInfo = monoDataText(this, t("Батарея: ...", "Battery: ..."), 12.5f, INK_SECONDARY);
        tvBatPowerInfo.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 4));
        pwrPanel.addView(tvBatPowerInfo);

        swInputSuspend = addSwitchRow(pwrPanel, t("Обход зарядки от адаптера", "Bypass Adapter Charging"),
                t("Останавливает заряд батареи при работе от сети (input_suspend), снижая нагрев в долгих сессиях",
                  "Suspends battery charging while plugged in (input_suspend), reducing heat during long sessions"),
                checked -> applyInputSuspend(checked));

        pwrPanel.addView(hairline(this, true));

        swBootApply = addSwitchRow(pwrPanel, t("Применять при загрузке системы", "Apply Settings on Boot"),
                t("Восстанавливает ручной список игр, пороги DDR, AdrenoBoost и калибровку цвета после перезагрузки",
                  "Restores game/video lists, DDR floor, AdrenoBoost, and color calibration after reboot"),
                checked -> {
                    KernelBridge.prefs(this).edit().putBoolean(KernelBridge.KEY_BOOT_APPLY, checked).apply();
                    showBanner(checked ? t("Автоприменение при загрузке включено", "Apply on boot enabled")
                            : t("Автоприменение при загрузке отключено", "Apply on boot disabled"), 0);
                });

        pwrPanel.addView(hairline(this, true));

        dispLangSegBtns.clear();
        final String[] langOpts = {t("Авто", "Auto"), "Русский", "English"};
        addSegmentedRow(pwrPanel, t("Язык интерфейса", "Interface Language"), langOpts, dispLangSegBtns, this::switchLanguage);
        updateSegmentSelection(dispLangSegBtns, I18n.getModeIndex());

        pwrPanel.addView(hairline(this, true));

        LinearLayout pFoot = new LinearLayout(this);
        pFoot.setOrientation(LinearLayout.HORIZONTAL);
        pFoot.setGravity(Gravity.END);
        pFoot.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));
        applyAllBtn = primaryButton(this, t("Применить все настройки", "Apply All Settings"));
        applyAllBtn.setOnClickListener(v -> {
            applyAllBtn.setEnabled(false);
            applyAllBtn.setAlpha(0.55f);
            ioExec.execute(() -> {
                boolean ok = KernelBridge.applySavedConfig(MainActivity.this);
                mainHandler.post(() -> {
                    applyAllBtn.setEnabled(lastSnap.hasRoot);
                    applyAllBtn.setAlpha(lastSnap.hasRoot ? 1.0f : 0.42f);
                    showBanner(ok ? t("Все сохранённые настройки применены", "All saved settings applied")
                            : t("Ошибка применения настроек", "Failed to apply settings"), ok ? 0 : 2);
                    refreshSnapshot(false);
                });
            });
        });
        pFoot.addView(applyAllBtn);
        pwrPanel.addView(pFoot);

        LinearLayout.LayoutParams pwrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pwrLp.bottomMargin = dp(this, 16);
        parent.addView(pwrPanel, pwrLp);

        // Battery Calibration Mode Panel (Qualcomm qpnp-fg-gen4 BMS + Android batterystats)
        LinearLayout calPanel = surfacePanel(this);
        calStateBadge = addPanelHeaderWithBadge(calPanel, t("Режим калибровки батареи (BMS)", "Battery Calibration Mode (BMS)"), t("Выключен", "Off"));
        View[] calBar = addHealthBar(calPanel);
        calBarFill = calBar[0];
        calBarRest = calBar[1];

        calGuideText = bodyText(this, t(
                "Калибрует контроллер Qualcomm FG (qpnp-fg-gen4) и статистику Android: 1) разряд до <=10%, " +
                "2) непрерывный заряд до 100% + добор тока (<150 мА) при 15-42 °C, 3) сброс batterystats.",
                "Calibrates Qualcomm FG (qpnp-fg-gen4) BMS and Android stats: 1) discharge to <=10%, " +
                "2) uninterrupted charge to 100% + CV taper (<150 mA) at 15-42 °C, 3) reset batterystats."));
        calGuideText.setPadding(dp(this, 18), dp(this, 6), dp(this, 18), dp(this, 12));
        calPanel.addView(calGuideText);

        calLiveRow     = addMetricRow(calPanel, t("Заряд / OCV / ток", "Level / OCV / Current"), "...");
        calCapDeltaRow = addMetricRow(calPanel, t("Ёмкость BMS (до / сейчас)", "BMS Capacity (Before / Now)"), "...");
        calPhaseRow    = addMetricRow(calPanel, t("Температура и фаза", "Temperature & Phase"), "...");

        calPanel.addView(hairline(this, true));

        LinearLayout calFoot = new LinearLayout(this);
        calFoot.setOrientation(isWideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        calFoot.setGravity(Gravity.END);
        calFoot.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));

        calResetStatsBtn = secondaryButton(this, t("Сбросить batterystats", "Reset batterystats"));
        calResetStatsBtn.setOnClickListener(v -> runResetBatteryStats());
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (isWideLayout) crlp.rightMargin = dp(this, 10);
        else crlp.bottomMargin = dp(this, 10);
        calFoot.addView(calResetStatsBtn, crlp);

        calSkipBtn = secondaryButton(this, t("К шагу 2 (заряд)", "Skip to Step 2 (Charge)"));
        calSkipBtn.setVisibility(View.GONE);
        calSkipBtn.setOnClickListener(v -> {
            KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_CAL_STAGE, 2).apply();
            showBanner(t("Шаг 2: подключите зарядку и заряжайте непрерывно до 100%",
                         "Step 2: connect charger and charge uninterrupted to 100%"), 0);
            applySnapshotToVisibleTab();
        });
        LinearLayout.LayoutParams cslp = new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (isWideLayout) cslp.rightMargin = dp(this, 10);
        else cslp.bottomMargin = dp(this, 10);
        calFoot.addView(calSkipBtn, cslp);

        calPrimaryBtn = primaryButton(this, t("Запустить калибровку", "Start Calibration"));
        calPrimaryBtn.setOnClickListener(v -> toggleBatteryCalibration());
        calFoot.addView(calPrimaryBtn, new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        calPanel.addView(calFoot);
        parent.addView(calPanel);
    }

    private void updateCalibrationWakeLock(boolean keepOn) {
        try {
            if (keepOn) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Throwable ignored) {}
    }

    private void toggleBatteryCalibration() {
        android.content.SharedPreferences p = KernelBridge.prefs(this);
        boolean active = p.getBoolean(KernelBridge.KEY_CAL_ACTIVE, false);
        if (active) {
            p.edit()
                    .putBoolean(KernelBridge.KEY_CAL_ACTIVE, false)
                    .putInt(KernelBridge.KEY_CAL_STAGE, 0)
                    .apply();
            updateCalibrationWakeLock(false);
            showBanner(t("Режим калибровки батареи остановлен", "Battery calibration stopped"), 0);
            applySnapshotToVisibleTab();
            return;
        }
        int initStage = (lastSnap.batLevel > 0 && lastSnap.batLevel <= 10) ? 2 : 1;
        int baseFullMah = lastSnap.batChargeFullUah > 0 ? (lastSnap.batChargeFullUah / 1000) : 0;
        p.edit()
                .putBoolean(KernelBridge.KEY_CAL_ACTIVE, true)
                .putInt(KernelBridge.KEY_CAL_STAGE, initStage)
                .putInt(KernelBridge.KEY_CAL_BASE_FULL, baseFullMah)
                .putInt(KernelBridge.KEY_CAL_BASE_SOH, lastSnap.batSohPct)
                .putLong(KernelBridge.KEY_CAL_START_MS, System.currentTimeMillis())
                .putInt(KernelBridge.KEY_INPUT_SUSPEND, 0)
                .apply();
        updateCalibrationWakeLock(currentTab == TAB_DISPLAY);
        ioExec.execute(() -> {
            KernelBridge.writeSysfs("/sys/class/power_supply/battery/input_suspend", "0");
            mainHandler.post(() -> {
                showBanner(initStage == 1
                        ? t("Калибровка запущена: шаг 1 (разряд до <=10%, обход зарядки отключён)",
                            "Calibration started: Step 1 (discharge to <=10%, bypass charging disabled)")
                        : t("Калибровка запущена: шаг 2 (подключите зарядку и заряжайте до 100%)",
                            "Calibration started: Step 2 (plug in charger and charge to 100%)"), 0);
                mainHandler.removeCallbacks(pollRunnable);
                if (activityVisible) mainHandler.post(pollRunnable);
            });
        });
    }

    private void runResetBatteryStats() {
        if (calResetStatsBtn != null) {
            calResetStatsBtn.setEnabled(false);
            calResetStatsBtn.setAlpha(0.55f);
        }
        ioExec.execute(() -> {
            boolean ok = KernelBridge.resetBatteryStats(false);
            mainHandler.post(() -> {
                if (calResetStatsBtn != null) {
                    calResetStatsBtn.setEnabled(lastSnap.hasRoot);
                    calResetStatsBtn.setAlpha(lastSnap.hasRoot ? 1f : 0.42f);
                }
                showBanner(ok ? t("Статистика батареи Android (batterystats) сброшена", "Android battery stats (batterystats) reset")
                        : t("Не удалось сбросить batterystats", "Failed to reset batterystats"), ok ? 0 : 2);
            });
        });
    }

    private void evaluateBatteryCalibration(KernelBridge.Snapshot s) {
        if (!s.hasRoot) return;
        android.content.SharedPreferences p = KernelBridge.prefs(this);
        if (!p.getBoolean(KernelBridge.KEY_CAL_ACTIVE, false)) return;
        int stage = p.getInt(KernelBridge.KEY_CAL_STAGE, 1);
        boolean pluggedOrCharging = "Charging".equals(s.batStatus) || "Full".equals(s.batStatus);
        if (stage == 1 && s.batLevel > 0 && s.batLevel <= 10) {
            p.edit().putInt(KernelBridge.KEY_CAL_STAGE, 2).apply();
            showBanner(t("Шаг 1 выполнен (<=10%)! Подключите зарядку для непрерывного заряда до 100%",
                         "Step 1 complete (<=10%)! Connect charger for uninterrupted charge to 100%"), 0);
        } else if (stage == 2 && s.batLevel >= 99 && pluggedOrCharging) {
            p.edit().putInt(KernelBridge.KEY_CAL_STAGE, 3).apply();
            showBanner(t("Шаг 2 выполнен (100%)! Не отключайте кабель: идёт добор тока BMS (<150 мА)",
                         "Step 2 complete (100%)! Keep plugged in for BMS CV taper (<150 mA)"), 0);
        } else if (stage == 3 && s.batLevel >= 99 && pluggedOrCharging) {
            boolean done = "Full".equals(s.batStatus)
                    || (s.batCurrentUa <= 0 && Math.abs(s.batCurrentUa) <= 150000);
            if (done) {
                p.edit()
                        .putBoolean(KernelBridge.KEY_CAL_ACTIVE, false)
                        .putInt(KernelBridge.KEY_CAL_STAGE, 4)
                        .apply();
                updateCalibrationWakeLock(false);
                ioExec.execute(() -> {
                    KernelBridge.resetBatteryStats(false);
                    mainHandler.post(() -> {
                        showBanner(t("Калибровка батареи завершена! Статистика Android сброшена.",
                                     "Battery calibration complete! Android batterystats reset."), 0);
                        applySnapshotToVisibleTab();
                    });
                });
            }
        }
    }

    private SeekBar addKcalSlider(LinearLayout wrap, String label, final int minVal, int maxVal,
                                  final TextView valueView) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(this, 6), 0, dp(this, 6));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(INK_SECONDARY);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        lbl.setTypeface(SANS_REGULAR);
        top.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        valueView.setTextColor(INK_PRIMARY);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        valueView.setTypeface(MONO_DATA);
        valueView.setFontFeatureSettings("tnum");
        valueView.setText(String.valueOf(minVal));
        top.addView(valueView);
        row.addView(top);

        SeekBar sb = new SeekBar(this);
        sb.setMax(maxVal - minVal);
        styleSeekBar(this, sb);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                valueView.setText(String.valueOf(minVal + progress));
                if (!fromUser || suppressControlCallbacks || !lastSnap.hasRoot) return;
                readSlidersIntoSnap();
                scheduleLiveKcalPush(lastSnap.kcalR, lastSnap.kcalG, lastSnap.kcalB,
                        lastSnap.kcalSat, lastSnap.kcalCont, lastSnap.kcalVal);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (suppressControlCallbacks) return;
                readSlidersIntoSnap();
                updateSegmentSelection(kcalPresetBtns, matchKcalPreset());
                applyKcalNow(t("Калибровка цвета применена", "Color calibration applied"));
            }
        });
        row.addView(sb);
        wrap.addView(row);
        return sb;
    }

    private void scheduleLiveKcalPush(int r, int g, int b, int sat, int cont, int val) {
        synchronized (kcalPushLock) {
            pendingLiveKcal = new int[]{r, g, b, sat, cont, val};
            if (liveKcalDraining) return;
            liveKcalDraining = true;
        }
        ioExec.execute(() -> {
            while (true) {
                int[] next;
                synchronized (kcalPushLock) {
                    next = pendingLiveKcal;
                    pendingLiveKcal = null;
                    if (next == null) {
                        liveKcalDraining = false;
                        return;
                    }
                }
                KernelBridge.writeKcal(next[0], next[1], next[2], next[3], next[4], next[5]);
            }
        });
    }

    private int matchKcalPreset() {
        for (int i = 0; i < KCAL_PRESETS.length; i++) {
            int[] p = KCAL_PRESETS[i];
            if (lastSnap.kcalR == p[0] && lastSnap.kcalG == p[1] && lastSnap.kcalB == p[2]
                    && lastSnap.kcalSat == p[3] && lastSnap.kcalCont == p[4] && lastSnap.kcalVal == p[5]) {
                return i;
            }
        }
        return -1;
    }

    private void readSlidersIntoSnap() {
        lastSnap.kcalR = 100 + sbKcalR.getProgress();
        lastSnap.kcalG = 100 + sbKcalG.getProgress();
        lastSnap.kcalB = 100 + sbKcalB.getProgress();
        lastSnap.kcalSat = 128 + sbKcalSat.getProgress();
        lastSnap.kcalCont = 224 + sbKcalCont.getProgress();
        lastSnap.kcalVal = 224 + sbKcalVal.getProgress();
    }

    private void syncKcalSlidersFromSnap() {
        if (sbKcalR == null) return;
        suppressControlCallbacks = true;
        sbKcalR.setProgress(clamp(lastSnap.kcalR - 100, 0, 156));
        sbKcalG.setProgress(clamp(lastSnap.kcalG - 100, 0, 156));
        sbKcalB.setProgress(clamp(lastSnap.kcalB - 100, 0, 156));
        sbKcalSat.setProgress(clamp(lastSnap.kcalSat - 128, 0, 227));
        sbKcalCont.setProgress(clamp(lastSnap.kcalCont - 224, 0, 96));
        sbKcalVal.setProgress(clamp(lastSnap.kcalVal - 224, 0, 96));
        tvKcalR.setText(String.valueOf(lastSnap.kcalR));
        tvKcalG.setText(String.valueOf(lastSnap.kcalG));
        tvKcalB.setText(String.valueOf(lastSnap.kcalB));
        tvKcalSat.setText(String.valueOf(lastSnap.kcalSat));
        tvKcalCont.setText(String.valueOf(lastSnap.kcalCont));
        tvKcalVal.setText(String.valueOf(lastSnap.kcalVal));
        suppressControlCallbacks = false;
    }

    private void applyKcalNow(final String okMsg) {
        final int r = lastSnap.kcalR, g = lastSnap.kcalG, b = lastSnap.kcalB;
        final int sat = lastSnap.kcalSat, cont = lastSnap.kcalCont, val = lastSnap.kcalVal;
        synchronized (kcalPushLock) {
            pendingLiveKcal = null;
        }
        KernelBridge.prefs(this).edit()
                .putInt(KernelBridge.KEY_KCAL_R, r)
                .putInt(KernelBridge.KEY_KCAL_G, g)
                .putInt(KernelBridge.KEY_KCAL_B, b)
                .putInt(KernelBridge.KEY_KCAL_SAT, sat)
                .putInt(KernelBridge.KEY_KCAL_CONT, cont)
                .putInt(KernelBridge.KEY_KCAL_VAL, val)
                .apply();
        ioExec.execute(() -> {
            boolean ok = KernelBridge.writeKcal(r, g, b, sat, cont, val);
            mainHandler.post(() -> showBanner(ok ? okMsg
                    : t("Не удалось применить калибровку цвета", "Failed to apply color calibration"), ok ? 0 : 2));
        });
    }

    // -------------------------------------------------------------------------
    // Kernel Actions & Snapshot Binding
    // -------------------------------------------------------------------------

    private void toggleKernelBool(final String node, final String prefKey, final boolean checked) {
        final int gen = ++mutationGen;
        mainHandler.removeCallbacks(pollRunnable);
        KernelBridge.prefs(this).edit().putBoolean(prefKey, checked).apply();
        ioExec.execute(() -> {
            boolean ok = KernelBridge.writeNabuNode(node, checked ? "1" : "0");
            mainHandler.post(() -> {
                if (gen != mutationGen) return;
                if (!ok) showBanner(t("Не удалось обновить /sys/kernel/nabu_super/", "Failed to write /sys/kernel/nabu_super/") + node, 2);
                refreshSnapshot(false);
            });
        });
    }

    private void triggerReclaim(final TextView btn) {
        final CharSequence orig = btn.getText();
        btn.setEnabled(false);
        btn.setAlpha(0.55f);
        btn.setText(t("Сжатие...", "Compressing..."));
        ioExec.execute(() -> {
            int count = KernelBridge.triggerReclaimNow();
            mainHandler.post(() -> {
                btn.setEnabled(true);
                btn.setAlpha(1.0f);
                btn.setText(orig);
                if (count >= 0) {
                    showBanner(tf("Фоновые задачи сжаты в ZSTD: %d процессов",
                                  "Background tasks compressed into ZSTD: %d procs", count), 0);
                    refreshSnapshot(false);
                } else {
                    showBanner(t("Не удалось выполнить сжатие ZSTD (нужен root и ядро v2.0)",
                                 "ZSTD reclaim failed (requires root and v2.0+ kernel)"), 2);
                }
            });
        });
    }

    private void refreshSnapshot(final boolean syncGameListFromKernel) {
        if (pollInFlight && !syncGameListFromKernel) return;
        pollInFlight = true;
        final int startGen = mutationGen;
        pollExec.execute(() -> {
            final KernelBridge.Snapshot s = KernelBridge.readSnapshot(MainActivity.this);
            mainHandler.post(() -> {
                pollInFlight = false;
                if (startGen == mutationGen) {
                    initialSnapshotLoaded = true;
                    lastSnap = s;
                    if (s.hasRoot && s.hasV2Kernel) {
                        if (syncGameListFromKernel) {
                            Set<String> fromKernel = KernelBridge.parseGameList(s.gameListRaw);
                            if (!fromKernel.isEmpty() && !fromKernel.equals(selectedGames)) {
                                selectedGames.clear();
                                selectedGames.addAll(fromKernel);
                                if (currentTab == TAB_GAMES) {
                                    renderGamesList();
                                }
                            }
                            if (s.hasV3Kernel) {
                                Set<String> vidsKernel = KernelBridge.parseGameList(s.videoListRaw);
                                if (!vidsKernel.isEmpty() && !vidsKernel.equals(selectedVideos)) {
                                    selectedVideos.clear();
                                    selectedVideos.addAll(vidsKernel);
                                    if (currentTab == TAB_VIDEO) {
                                        renderVideosList();
                                    }
                                }
                            }
                            KernelBridge.saveConfigIfUninitialized(MainActivity.this, s);
                        }
                        if (bannerBox != null && bannerBox.getVisibility() == View.VISIBLE
                                && bannerText.getText().toString().contains("root")) {
                            bannerBox.setVisibility(View.GONE);
                        }
                    } else if (!TextUtils.isEmpty(s.errorMessage)) {
                        showBanner(s.errorMessage, s.hasRoot ? 1 : 2);
                    }
                    evaluateBatteryCalibration(s);
                    applySnapshotToVisibleTab();
                }
                if (activityVisible && (currentTab == TAB_OVERVIEW || currentTab == TAB_VIDEO || currentTab == TAB_DISPLAY)) {
                    mainHandler.removeCallbacks(pollRunnable);
                    mainHandler.postDelayed(pollRunnable, 2200);
                }
            });
        });
    }

    private void applySnapshotToVisibleTab() {
        KernelBridge.Snapshot s = lastSnap;
        boolean gaming = "GAME".equalsIgnoreCase(s.state);
        boolean videoMode = "VIDEO".equalsIgnoreCase(s.state);
        boolean boosted = "NORMAL_BOOST".equalsIgnoreCase(s.state);
        String verTag = s.hasV3Kernel ? "v3.0" : "v2.0";

        // Update chrome status
        if (railStatusSub != null) {
            if (!initialSnapshotLoaded) {
                railStatusSub.setText(t("v3.0 · загрузка", "v3.0 · loading"));
                railStatusSub.setTextColor(INK_MUTED);
            } else if (!s.hasRoot) {
                railStatusSub.setText(t("нет root", "no root"));
                railStatusSub.setTextColor(STATE_ERR);
            } else if (!s.hasV2Kernel) {
                railStatusSub.setText(t("ядро < v2.0", "kernel < v2.0"));
                railStatusSub.setTextColor(STATE_WARN);
            } else if (gaming) {
                railStatusSub.setText(verTag + t(" · игра", " · game"));
                railStatusSub.setTextColor(ACCENT);
            } else if (videoMode) {
                railStatusSub.setText(verTag + t(" · видео", " · video"));
                railStatusSub.setTextColor(STATE_OK);
            } else if (boosted) {
                railStatusSub.setText(verTag + t(" · авто-буст", " · boost"));
                railStatusSub.setTextColor(ACCENT);
            } else {
                railStatusSub.setText(s.enabled ? (verTag + t(" · эко", " · eco")) : (verTag + t(" · выкл", " · off")));
                railStatusSub.setTextColor(s.enabled ? STATE_OK : INK_MUTED);
            }
        }
        if (railFooterInfo != null) {
            String kShort = TextUtils.isEmpty(s.kernelRelease) ? "Xiaomi Pad 5 (nabu)" : s.kernelRelease;
            if (s.hasRoot) {
                String tempStr = s.boardTempMc > 0
                        ? String.format(Locale.US, "%.1f °C", s.boardTempMc / 1000.0)
                        : String.format(Locale.US, "%.1f °C", s.batTempDeciC / 10.0);
                railFooterInfo.setText(kShort + tf("\nПлата %s · Заряд %d%%", "\nBoard %s · Bat %d%%", tempStr, s.batLevel));
            } else {
                railFooterInfo.setText(kShort + t("\nТребуется доступ su", "\nRoot (su) required"));
            }
        }
        if (topBarBadge != null) {
            if (!initialSnapshotLoaded) {
                topBarBadge.setText("v3.0");
                topBarBadge.setTextColor(INK_MUTED);
            } else {
                topBarBadge.setText(!s.hasRoot ? t("нет root", "no root")
                        : (gaming ? t("ИГРА", "GAME") : (videoMode ? t("ВИДЕО", "VIDEO")
                        : (boosted ? t("БУСТ", "BOOST") : (s.enabled ? t("ЭКО", "ECO") : t("ВЫКЛ", "OFF"))))));
                topBarBadge.setTextColor(!s.hasRoot ? STATE_ERR
                        : ((gaming || boosted) ? ACCENT : (s.enabled ? STATE_OK : INK_MUTED)));
            }
        }

        suppressControlCallbacks = true;
        try {
            if (currentTab == TAB_OVERVIEW && ovStatePill != null) {
                boolean ready = s.hasRoot && s.hasV2Kernel;
                if (!initialSnapshotLoaded) {
                    ovStatePill.setText(t("Загрузка...", "Loading..."));
                    ovStatePill.setTextColor(INK_MUTED);
                    ovStatePill.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 99));
                } else if (!ready) {
                    ovStatePill.setText(s.hasRoot ? t("Ядро < v2.0", "Kernel < v2.0") : t("Ожидание root", "Waiting for root"));
                    ovStatePill.setTextColor(INK_MUTED);
                    ovStatePill.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 99));
                } else if (gaming) {
                    ovStatePill.setText(t("Игровой режим", "Game Mode"));
                    ovStatePill.setTextColor(ACCENT);
                    ovStatePill.setBackground(roundRect(this, ACCENT_SUBTLE, ACCENT_BORDER, 99));
                } else if (videoMode) {
                    ovStatePill.setText(t("Видео Эко 4K", "Video 4K Eco"));
                    ovStatePill.setTextColor(STATE_OK);
                    ovStatePill.setBackground(roundRect(this, STATE_OK_BG, STATE_OK_BORDER, 99));
                } else if (boosted) {
                    ovStatePill.setText(t("Авто-буст нагрузки", "Load Auto-Boost"));
                    ovStatePill.setTextColor(ACCENT);
                    ovStatePill.setBackground(roundRect(this, ACCENT_SUBTLE, ACCENT_BORDER, 99));
                } else if (s.enabled) {
                    ovStatePill.setText(s.hasV3Kernel ? t("Эко-режим (обычный)", "Normal Eco Mode") : t("Ожидание игры", "Game Idle"));
                    ovStatePill.setTextColor(STATE_OK);
                    ovStatePill.setBackground(roundRect(this, STATE_OK_BG, STATE_OK_BORDER, 99));
                } else {
                    ovStatePill.setText(t("Выключено", "Disabled"));
                    ovStatePill.setTextColor(INK_MUTED);
                    ovStatePill.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 99));
                }

                if (gaming && !"none".equals(s.activePkg)) {
                    ovActivePkg.setText(s.activePkg);
                    ovActiveDetail.setText(String.format(Locale.US,
                            "PID %d · TOP_TID %d -> CPU 7 · GFX_TID %d -> CPU 6 · Boost %s",
                            s.activePid, s.topTid, s.gfxTid,
                            s.boostActive ? t("ВКЛ", "ON") : t("лимит нагрева", "thermal cap")));
                } else if (videoMode) {
                    ovActivePkg.setText(t("Видео Эко: ", "Video Eco: ")
                            + ("none".equals(s.activePkg) ? t("ручной", "manual") : s.activePkg));
                    ovActiveDetail.setText(tf(
                            "Big %d/3 · Prime %d/1 · CPU %d%% · GPU %d%% · шины DDR/LLCC/L3 = Авто",
                            "Big %d/3 · Prime %d/1 · CPU %d%% · GPU %d%% · DDR/LLCC/L3 bus = Auto",
                            s.activeBigCores, s.activePrimeCores, s.cpuLoadPct, s.gpuLoadPct));
                } else if (s.hasV3Kernel && s.enabled) {
                    ovActivePkg.setText(boosted
                            ? t("Обнаружена высокая нагрузка", "High Load Detected")
                            : t("Экономичный обычный режим", "Power-Saving Normal Mode"));
                    ovActiveDetail.setText(tf(
                            "Активны Big %d/3 · Prime %d/1 · CPU %d%% · GPU %d%% · Игры: %d · Видео: %d",
                            "Active Big %d/3 · Prime %d/1 · CPU %d%% · GPU %d%% · Games: %d · Video: %d",
                            s.activeBigCores, s.activePrimeCores, s.cpuLoadPct, s.gpuLoadPct,
                            selectedGames.size(), selectedVideos.size()));
                } else {
                    ovActivePkg.setText(s.enabled
                            ? t("Игровой режим в ожидании", "Game Mode Idle")
                            : t("Авто-режим остановлен", "Auto-Engine Stopped"));
                    ovActiveDetail.setText(t(
                            "Игры из списка во вкладке «Игры» переводятся на ядра 4-7 автоматически.",
                            "Checked games in the Games tab are isolated on CPU 4-7 automatically."));
                }
                ovAutoSwitch.setChecked(s.enabled, false);
                ovAutoSwitch.setEnabled(ready);
                ovReclaimBtn.setEnabled(ready);
                ovReclaimBtn.setAlpha(ready ? 1.0f : 0.42f);

                if (s.hasRoot) {
                    ovCpu0.setText(s.cpu0MHz + " / " + s.cpu0MaxMHz + " MHz");
                    ovCpu4.setText(s.cpu4MHz + " / " + s.cpu4MaxMHz + " MHz");
                    ovCpu7.setText(s.cpu7MHz + " / " + s.cpu7MaxMHz + " MHz");
                    ovGpu.setText(s.gpuCurMHz + " / " + (s.gpuMaxMHz > 0 ? s.gpuMaxMHz : 692) + " MHz");
                    if (s.hasV3Kernel) {
                        ovAdreno.setText(s.liveAdrenoBoost > 0
                                ? (t("Уровень ", "Level ") + s.liveAdrenoBoost)
                                : tf("Выкл (в играх: %d)", "Off (in games: %d)", s.adrenoBoost));
                    } else {
                        ovAdreno.setText(t("Уровень ", "Level ") + s.adrenoBoost);
                    }
                    ovBus.setText(s.ddrCur + " / " + s.gpubwCur + " MB/s");

                    ovRam.setText((s.memAvailKb / 1024) + " / " + (s.memTotalKb / 1024) + " MB");
                    if (s.zramComprBytes > 0) {
                        double ratio = (double) s.zramOrigBytes / (double) s.zramComprBytes;
                        ovZram.setText(String.format(Locale.US, "%s · %d MB (%.1fx)",
                                TextUtils.isEmpty(s.zramAlgo) ? "zstd" : s.zramAlgo,
                                s.zramMemBytes / (1024 * 1024), ratio));
                    } else {
                        ovZram.setText(TextUtils.isEmpty(s.zramAlgo) ? "zstd" : s.zramAlgo);
                    }
                    ovReclaimed.setText(s.reclaimedProcs + t(" проц.", " procs"));
                    double bdC = s.boardTempMc > 0 ? s.boardTempMc / 1000.0 : s.batTempDeciC / 10.0;
                    ovBoard.setText(String.format(Locale.US, "%.1f °C / %d °C", bdC, s.maxBoardTempC));
                    String stLabel = translateBatStatus(s.batStatus);
                    ovBattery.setText(TextUtils.isEmpty(stLabel)
                            ? String.format(Locale.US, "%d%% · %.1f °C", s.batLevel, s.batTempDeciC / 10.0)
                            : String.format(Locale.US, "%d%% · %.1f °C · %s", s.batLevel, s.batTempDeciC / 10.0, stLabel));

                    // Battery Health Card
                    int designMah = s.batChargeDesignUah > 0 ? (s.batChargeDesignUah / 1000) : 8720;
                    int fullMah = s.batChargeFullUah > 0 ? (s.batChargeFullUah / 1000) : 0;
                    int realPct = fullMah > 0 ? clamp((int) Math.round(fullMah * 100.0 / designMah), 0, 100)
                            : (s.batSohPct > 0 ? clamp(s.batSohPct, 0, 100) : -1);
                    if (realPct >= 0) {
                        int bTier = realPct >= 80 ? 0 : (realPct >= 65 ? 1 : 2);
                        String bTag = realPct >= 80 ? t("Отлично", "Good") : (realPct >= 65 ? t("Норма", "Fair") : t("Износ", "Worn"));
                        styleHealthBadge(ovBatHealthBadge, realPct + "% · " + bTag, bTier);
                        updateHealthBar(ovBatBarFill, ovBatBarRest, realPct,
                                bTier == 0 ? STATE_OK : (bTier == 1 ? STATE_WARN : STATE_ERR));
                    } else {
                        styleHealthBadge(ovBatHealthBadge, translateBatHealth(s.batHealth), -1);
                        updateHealthBar(ovBatBarFill, ovBatBarRest, 0, INK_MUTED);
                    }
                    if (fullMah > 0) {
                        ovBatCapRow.setText(s.batSohPct > 0
                                ? tf("%d / %d мА·ч (BMS %d%%)", "%d / %d mAh (BMS %d%%)", fullMah, designMah, s.batSohPct)
                                : tf("%d / %d мА·ч", "%d / %d mAh", fullMah, designMah));
                    } else {
                        ovBatCapRow.setText(s.batSohPct > 0 ? ("BMS SOH " + s.batSohPct + "%") : t("нет данных", "no data"));
                    }
                    String hLabel = translateBatHealth(s.batHealth);
                    ovBatCyclesRow.setText(s.batCycleCount >= 0
                            ? tf("%d циклов · %s", "%d cycles · %s", s.batCycleCount, hLabel)
                            : hLabel);
                    double bVolt = s.batVoltageUv / 1e6;
                    double bWatts = Math.abs((double) s.batCurrentUa * (double) s.batVoltageUv) / 1e12;
                    int bMa = Math.abs(s.batCurrentUa) / 1000;
                    String curSign = s.batCurrentUa < 0 ? "+" : "-";
                    ovBatVoltRow.setText(tf("%.2f В · %s%d мА (%s%.2f Вт)", "%.2f V · %s%d mA (%s%.2f W)",
                            bVolt, curSign, bMa, curSign, bWatts));
                    PowerMetrics pmOv = computePowerMetrics(s);
                    if (pmOv.usbConnected) {
                        ovBatChargerRow.setText(tf("%.1f Вт · %.1f В / %.2f А · %s", "%.1f W · %.1f V / %.2f A · %s",
                                pmOv.chargerInW, pmOv.effVbusV, pmOv.effInA, pmOv.protoShort));
                        ovBatChargerRow.setTextColor(pmOv.chargerInW >= 15.0 ? STATE_OK : INK_PRIMARY);
                    } else {
                        ovBatChargerRow.setText(t("От батареи (не подключена)", "On battery (unplugged)"));
                        ovBatChargerRow.setTextColor(INK_MUTED);
                    }
                    if (s.batResistanceUohm > 0) {
                        ovBatResRow.setText(tf("%.1f мОм · %s", "%.1f mOhm · %s",
                                s.batResistanceUohm / 1000.0,
                                TextUtils.isEmpty(s.batTech) ? "Li-poly" : s.batTech));
                    } else {
                        ovBatResRow.setText(TextUtils.isEmpty(s.batTech) ? "Li-poly" : s.batTech);
                    }

                    // Memory & UFS Storage Health Card
                    String ufsLabel = (s.ufsVendor + " " + s.ufsModel).trim();
                    if (!TextUtils.isEmpty(s.ufsRev)) ufsLabel = ufsLabel + " (r" + s.ufsRev + ")";
                    ovUfsModelRow.setText(TextUtils.isEmpty(ufsLabel) ? t("UFS накопитель", "UFS Storage") : ufsLabel);

                    int worstLife = Math.max(s.ufsLifeA, s.ufsLifeB);
                    if (worstLife >= 1 && worstLife <= 11) {
                        int remPct = clamp(105 - worstLife * 10, 5, 100);
                        int uTier = (worstLife <= 5 && s.ufsEol <= 1) ? 0
                                : ((worstLife <= 8 && s.ufsEol <= 2) ? 1 : 2);
                        String uTag = uTier == 0 ? t("Отлично", "Healthy")
                                : (uTier == 1 ? t("Средний износ", "Moderate Wear") : t("Высокий износ", "High Wear"));
                        styleHealthBadge(ovMemHealthBadge, remPct + "% · " + uTag, uTier);
                        updateHealthBar(ovMemBarFill, ovMemBarRest, remPct,
                                uTier == 0 ? STATE_OK : (uTier == 1 ? STATE_WARN : STATE_ERR));
                        ovUfsWearRow.setText(tf("Износ %s / %s", "Wear %s / %s",
                                formatUfsLife(s.ufsLifeA), formatUfsLife(s.ufsLifeB)));
                    } else {
                        int freePct = s.storageTotalKb > 0
                                ? clamp((int) Math.round(s.storageAvailKb * 100.0 / s.storageTotalKb), 0, 100)
                                : 100;
                        int uTier = freePct >= 15 ? 0 : (freePct >= 8 ? 1 : 2);
                        styleHealthBadge(ovMemHealthBadge, t("Своб. ", "Free ") + freePct + "%", uTier);
                        updateHealthBar(ovMemBarFill, ovMemBarRest, freePct,
                                uTier == 0 ? STATE_OK : (uTier == 1 ? STATE_WARN : STATE_ERR));
                        ovUfsWearRow.setText(t("Обновите ядро на v3.0 (UFS SMART)", "Update to v3.0 kernel (UFS SMART)"));
                    }

                    String eolStr = formatUfsEol(s.ufsEol);
                    if (s.ufsIoErr >= 0) {
                        eolStr = eolStr + t(" · I/O ош.: ", " · I/O err: ") + s.ufsIoErr;
                    }
                    ovUfsEolRow.setText(eolStr);

                    if (s.storageTotalKb > 0) {
                        double availGb = s.storageAvailKb / (1024.0 * 1024.0);
                        double totalGb = s.storageTotalKb / (1024.0 * 1024.0);
                        if (s.f2fsLifetimeWriteKb >= 0) {
                            double wrGb = s.f2fsLifetimeWriteKb / (1024.0 * 1024.0);
                            ovStorageDataRow.setText(tf("%.1f / %.1f ГБ · запись %.1f ГБ", "%.1f / %.1f GB · written %.1f GB",
                                    availGb, totalGb, wrGb));
                        } else {
                            ovStorageDataRow.setText(tf("Свободно %.1f / %.1f ГБ", "Free %.1f / %.1f GB",
                                    availGb, totalGb));
                        }
                    } else {
                        ovStorageDataRow.setText(t("нет данных", "no data"));
                    }

                    int ramFreePct = s.memTotalKb > 0
                            ? clamp((int) Math.round(s.memAvailKb * 100.0 / s.memTotalKb), 0, 100)
                            : 0;
                    long swapUsedMb = Math.max(0L, (s.swapTotalKb - s.swapFreeKb) / 1024L);
                    long swapTotalMb = s.swapTotalKb / 1024L;
                    ovRamHealthRow.setText(tf("ОЗУ своб. %d%% · Swap %d / %d МБ", "RAM free %d%% · Swap %d / %d MB",
                            ramFreePct, swapUsedMb, swapTotalMb));
                } else {
                    String nr = t("нужен root", "root needed");
                    ovCpu0.setText(s.cpu0MHz > 0 ? (s.cpu0MHz + " / 1785 MHz") : nr);
                    ovCpu4.setText(s.cpu4MHz > 0 ? (s.cpu4MHz + " / 2419 MHz") : nr);
                    ovCpu7.setText(s.cpu7MHz > 0 ? (s.cpu7MHz + " / 2956 MHz") : nr);
                    ovGpu.setText(nr);
                    ovAdreno.setText(nr);
                    ovBus.setText(s.hasV2Kernel ? (t("порог ", "floor ") + s.ddrFloor + " MB/s") : nr);
                    ovRam.setText(s.memTotalKb > 0 ? ((s.memAvailKb / 1024) + " / " + (s.memTotalKb / 1024) + " MB") : nr);
                    ovZram.setText("zstd");
                    ovReclaimed.setText(s.hasV2Kernel ? (s.reclaimedProcs + t(" проц.", " procs")) : nr);
                    ovBoard.setText(s.boardTempMc > 0
                            ? String.format(Locale.US, "%.1f °C / %d °C", s.boardTempMc / 1000.0, s.maxBoardTempC)
                            : nr);
                    ovBattery.setText(nr);
                    styleHealthBadge(ovBatHealthBadge, nr, -1);
                    updateHealthBar(ovBatBarFill, ovBatBarRest, 0, INK_MUTED);
                    ovBatCapRow.setText(nr);
                    ovBatCyclesRow.setText(nr);
                    ovBatChargerRow.setText(nr);
                    ovBatVoltRow.setText(nr);
                    ovBatResRow.setText(nr);
                    styleHealthBadge(ovMemHealthBadge, nr, -1);
                    updateHealthBar(ovMemBarFill, ovMemBarRest, 0, INK_MUTED);
                    ovUfsModelRow.setText(nr);
                    ovUfsWearRow.setText(nr);
                    ovUfsEolRow.setText(nr);
                    ovStorageDataRow.setText(nr);
                    ovRamHealthRow.setText(nr);
                }
                ovGamesCount.setText(selectedGames.size() + t(" в списке", " listed"));
                bindOtaPanel();
            } else if (currentTab == TAB_GAMES) {
                updateGamesFilterVisual();
            } else if (currentTab == TAB_TUNING && swEnabled != null) {
                boolean ready = s.hasRoot && s.hasV2Kernel;
                boolean v3Ready = s.hasRoot && s.hasV3Kernel;
                swEnabled.setChecked(s.enabled, false); swEnabled.setEnabled(ready);
                swAdaptiveBoost.setChecked(s.adaptiveBoost, false); swAdaptiveBoost.setEnabled(v3Ready);
                swDeepSleep.setChecked(s.deepSleep, false); swDeepSleep.setEnabled(v3Ready);
                swAutoEngines.setChecked(s.autoDetectEngines, false); swAutoEngines.setEnabled(v3Ready);
                swIsolation.setChecked(s.coreIsolation, false); swIsolation.setEnabled(ready);
                swTopBoost.setChecked(s.topBoost, false); swTopBoost.setEnabled(ready);
                swBgReclaim.setChecked(s.bgReclaim, false); swBgReclaim.setEnabled(ready);

                int ddrIdx = s.ddrFloor == 0 ? 0 : (s.ddrFloor <= 5472 ? 1 : (s.ddrFloor <= 6881 ? 2 : 3));
                updateSegmentSelection(ddrSegBtns, ddrIdx);
                updateSegmentSelection(adrenoSegBtns, clamp(s.adrenoBoost, 0, 3));
                for (TextView b : ddrSegBtns) { b.setEnabled(ready); b.setAlpha(ready ? 1f : 0.42f); }
                for (TextView b : adrenoSegBtns) { b.setEnabled(s.hasRoot); b.setAlpha(s.hasRoot ? 1f : 0.42f); }

                tempSeek.setProgress(clamp(s.maxBoardTempC - 40, 0, 14));
                tempReadout.setText(s.maxBoardTempC + " °C");
                tempSeek.setEnabled(ready);
                tempSeek.setAlpha(ready ? 1.0f : 0.42f);
                tuningReclaimBtn.setEnabled(ready);
                tuningReclaimBtn.setAlpha(ready ? 1.0f : 0.42f);
            } else if (currentTab == TAB_VIDEO && swVideoEco != null) {
                boolean ready = s.hasRoot;
                float a = ready ? 1.0f : 0.42f;
                int hzMode = KernelBridge.inferRefreshMode(s.refreshMinHz, s.refreshPeakHz);
                String hzLabel = hzMode == 0 ? t("60 Гц", "60 Hz")
                        : (hzMode == 1 ? t("Авто 60-120 Гц", "Auto 60-120 Hz") : t("120 Гц", "120 Hz"));

                if (!ready) {
                    vidStatePill.setText(t("Нужен root", "Root needed"));
                    vidStatePill.setTextColor(INK_MUTED);
                    vidStatePill.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 99));
                } else if (s.videoEcoActive) {
                    vidStatePill.setText(t("Эко 4K активен", "4K Eco Active"));
                    vidStatePill.setTextColor(STATE_OK);
                    vidStatePill.setBackground(roundRect(this, STATE_OK_BG, STATE_OK_BORDER, 99));
                } else {
                    vidStatePill.setText(t("Обычный режим", "Normal Mode"));
                    vidStatePill.setTextColor(INK_SECONDARY);
                    vidStatePill.setBackground(roundRect(this, BG_SURFACE, BORDER_SUBTLE, 99));
                }

                swVideoEco.setChecked(s.hasV3Kernel ? s.videoForce : s.videoEcoActive, false);
                swVideoEco.setEnabled(ready);

                if (ready) {
                    double watts = Math.abs((double) s.batCurrentUa * (double) s.batVoltageUv) / 1e12;
                    int ma = Math.abs(s.batCurrentUa) / 1000;
                    String pDir = s.batCurrentUa < 0 ? t("Заряд +", "Charge +") : "";
                    vidWatts.setText(tf("%s%.2f Вт · %d мА", "%s%.2f W · %d mA", pDir, watts, ma));
                    vidPowerChip.setText(tf("%.1f Вт · %s", "%.1f W · %s", watts,
                            hzMode == 0 ? t("60 Гц", "60 Hz") : (hzMode == 1 ? t("Авто", "Auto") : t("120 Гц", "120 Hz"))));
                    vidHzRow.setText(hzLabel);
                    if (vidCoresRow != null) {
                        vidCoresRow.setText(s.hasV3Kernel
                                ? String.format(Locale.US, "Big %d/3 · Prime %d/1", s.activeBigCores, s.activePrimeCores)
                                : "v2.0");
                    }
                    vidVenusRow.setText(s.venusDdrCur > 0
                            ? (t("активен · ", "active · ") + s.venusDdrCur + " MB/s")
                            : t("ожидание · HW 4K60", "standby · HW 4K60"));
                    vidCpuCapRow.setText(s.cpu4ScaleMaxMHz + " / " + s.cpu7ScaleMaxMHz + " MHz");
                    vidGpuCapRow.setText(s.gpuMaxMHz + " MHz · Boost " + (gaming ? s.adrenoBoost : 0));
                    vidDdrRow.setText(tf("%d MB/s (порог %s)", "%d MB/s (floor %s)",
                            s.ddrCur, s.ddrFloor == 0 ? t("Авто", "Auto") : String.valueOf(s.ddrFloor)));
                } else {
                    String nr = t("нужен root", "root needed");
                    vidWatts.setText(nr);
                    vidPowerChip.setText(t("нет root", "no root"));
                    vidHzRow.setText(nr);
                    if (vidCoresRow != null) vidCoresRow.setText(nr);
                    vidVenusRow.setText(nr);
                    vidCpuCapRow.setText(nr);
                    vidGpuCapRow.setText(nr);
                    vidDdrRow.setText(nr);
                }

                updateSegmentSelection(vidHzSegBtns, hzMode);
                for (TextView b : vidHzSegBtns) { b.setEnabled(ready); b.setAlpha(a); }

                int profIdx = s.hasV3Kernel ? s.videoProfile
                        : KernelBridge.prefs(this).getInt(KernelBridge.KEY_VIDEO_PROFILE, 0);
                updateSegmentSelection(vidProfSegBtns, clamp(profIdx, 0, 2));
                for (TextView b : vidProfSegBtns) { b.setEnabled(ready); b.setAlpha(a); }
                updateVideosFilterVisual();

                updateSegmentSelection(vidColorSegBtns, matchVideoColorPreset());
                for (TextView b : vidColorSegBtns) { b.setEnabled(ready); b.setAlpha(a); }

                boolean hasBro = ready && !TextUtils.isEmpty(s.detectedBrowserPkg);
                vidBrowserName.setText(hasBro ? s.detectedBrowserName
                        : (ready ? t("Не обнаружен", "Not detected") : t("нужен root", "root needed")));
                if (!ready) {
                    vidBrowserStatus.setText(t("нужен root", "root needed"));
                    vidBrowserStatus.setTextColor(INK_MUTED);
                } else if (!hasBro) {
                    vidBrowserStatus.setText(t("Chromium-браузер не найден", "No Chromium browser found"));
                    vidBrowserStatus.setTextColor(INK_MUTED);
                } else if (s.browserVideoOptEnabled) {
                    vidBrowserStatus.setText(t("Оптимизирован · 7 флагов 4K HW", "Optimized · 7 4K HW flags"));
                    vidBrowserStatus.setTextColor(STATE_OK);
                } else {
                    vidBrowserStatus.setText(t("По умолчанию", "Default"));
                    vidBrowserStatus.setTextColor(INK_SECONDARY);
                }
                if (vidBroOptBtn != null) { vidBroOptBtn.setEnabled(hasBro); vidBroOptBtn.setAlpha(hasBro ? 1f : 0.42f); }
                if (vidBroResetBtn != null) {
                    boolean canReset = hasBro && s.browserVideoOptEnabled;
                    vidBroResetBtn.setEnabled(canReset);
                    vidBroResetBtn.setAlpha(canReset ? 1f : 0.42f);
                }
            } else if (currentTab == TAB_DISPLAY && swInputSuspend != null) {
                kcalNotice.setVisibility(s.hasRoot ? View.GONE : View.VISIBLE);
                boolean kcalOn = s.hasRoot;
                float ka = kcalOn ? 1.0f : 0.42f;
                sbKcalR.setEnabled(kcalOn); sbKcalR.setAlpha(ka);
                sbKcalG.setEnabled(kcalOn); sbKcalG.setAlpha(ka);
                sbKcalB.setEnabled(kcalOn); sbKcalB.setAlpha(ka);
                sbKcalSat.setEnabled(kcalOn); sbKcalSat.setAlpha(ka);
                sbKcalCont.setEnabled(kcalOn); sbKcalCont.setAlpha(ka);
                sbKcalVal.setEnabled(kcalOn); sbKcalVal.setAlpha(ka);
                for (TextView b : kcalPresetBtns) { b.setEnabled(kcalOn); b.setAlpha(ka); }
                updateSegmentSelection(kcalPresetBtns, matchKcalPreset());
                syncKcalSlidersFromSnap();
                if (kcalResetBtn != null) { kcalResetBtn.setEnabled(kcalOn); kcalResetBtn.setAlpha(ka); }
                if (applyAllBtn != null) { applyAllBtn.setEnabled(kcalOn); applyAllBtn.setAlpha(ka); }
                updateSegmentSelection(dispLangSegBtns, I18n.getModeIndex());

                if (s.hasRoot) {
                    String stLabel = translateBatStatus(s.batStatus);
                    int desMah = s.batChargeDesignUah > 0 ? (s.batChargeDesignUah / 1000) : 8720;
                    int curFullMah = s.batChargeFullUah > 0 ? (s.batChargeFullUah / 1000) : 0;
                    if (curFullMah > 0) {
                        int hp = clamp((int) Math.round(curFullMah * 100.0 / desMah), 0, 100);
                        String cyc = s.batCycleCount >= 0 ? (t(" · ", " · ") + s.batCycleCount + t(" ц.", " cyc.")) : "";
                        tvBatPowerInfo.setText(tf(
                                "Заряд %d%% · Здоровье %d%% (%d/%d мА·ч%s) · %.1f °C · %s",
                                "Level %d%% · Health %d%% (%d/%d mAh%s) · %.1f °C · %s",
                                s.batLevel, hp, curFullMah, desMah, cyc, s.batTempDeciC / 10.0, stLabel));
                    } else {
                        tvBatPowerInfo.setText(tf(
                                "Заряд %d%% · Температура %.1f °C · %s",
                                "Level %d%% · Temp %.1f °C · %s",
                                s.batLevel, s.batTempDeciC / 10.0, stLabel));
                    }
                    bindPowerAnalyticsPanel(s);
                } else {
                    tvBatPowerInfo.setText(t("Для чтения телеметрии питания требуется доступ root", "Root access required to read power telemetry"));
                    bindPowerAnalyticsNoRoot();
                }
                swInputSuspend.setChecked(s.inputSuspend == 1, false);
                swInputSuspend.setEnabled(s.hasRoot);
                boolean bootOn = KernelBridge.prefs(this).getBoolean(KernelBridge.KEY_BOOT_APPLY, true);
                swBootApply.setChecked(bootOn, false);

                // Battery Calibration Panel live updates
                if (calStateBadge != null) {
                    android.content.SharedPreferences cp = KernelBridge.prefs(this);
                    boolean calAct = cp.getBoolean(KernelBridge.KEY_CAL_ACTIVE, false);
                    int stage = cp.getInt(KernelBridge.KEY_CAL_STAGE, 0);
                    int baseFull = cp.getInt(KernelBridge.KEY_CAL_BASE_FULL, 0);
                    int curFull = s.batChargeFullUah > 0 ? (s.batChargeFullUah / 1000) : 0;
                    int desMah = s.batChargeDesignUah > 0 ? (s.batChargeDesignUah / 1000) : 8720;

                    if (calAct) {
                        if (stage <= 1) {
                            styleHealthBadge(calStateBadge, t("Шаг 1/3 · Разряд", "Step 1/3 · Discharge"), 1);
                            updateHealthBar(calBarFill, calBarRest, 25, STATE_WARN);
                            calGuideText.setText(tf(
                                    "Шаг 1 из 3: Отключите зарядку и разрядите планшет до 10%% или ниже (сейчас %d%%). " +
                                    "Обход зарядки отключён; при достижении 10%% шаг 2 включится автоматически.",
                                    "Step 1 of 3: Unplug charger and discharge tablet to 10%% or lower (now %d%%). " +
                                    "Bypass charging is disabled; Step 2 starts automatically at 10%%.",
                                    s.batLevel));
                        } else if (stage == 2) {
                            styleHealthBadge(calStateBadge, t("Шаг 2/3 · Заряд", "Step 2/3 · Charge"), 1);
                            int pctBar = 33 + clamp((int) Math.round(s.batLevel * 0.42), 0, 42);
                            updateHealthBar(calBarFill, calBarRest, pctBar, ACCENT);
                            calGuideText.setText(t(
                                    "Шаг 2 из 3: Подключите зарядку и заряжайте непрерывно до 100%. " +
                                    "Держите температуру батареи в пределах 15-42 °C, чтобы BMS записала реальную ёмкость.",
                                    "Step 2 of 3: Plug in charger and charge uninterrupted to 100%. " +
                                    "Keep battery temperature within 15-42 °C so the BMS learns true full capacity."));
                        } else {
                            styleHealthBadge(calStateBadge, t("Шаг 3/3 · Добор", "Step 3/3 · Taper"), 0);
                            updateHealthBar(calBarFill, calBarRest, 88, STATE_OK);
                            calGuideText.setText(t(
                                    "Шаг 3 из 3: Не отключайте кабель при 100%! Идёт фаза насыщения CV: ждём падения тока ниже 150 мА " +
                                    "или статуса «Заряжено», после чего batterystats сбросится автоматически.",
                                    "Step 3 of 3: Keep plugged in at 100%! CV saturation phase is running: waiting for current to drop below 150 mA " +
                                    "or Full status, then batterystats resets automatically."));
                        }
                        calPrimaryBtn.setText(t("Остановить калибровку", "Stop Calibration"));
                        calSkipBtn.setVisibility(stage <= 1 ? View.VISIBLE : View.GONE);
                    } else if (stage == 4) {
                        styleHealthBadge(calStateBadge, t("Готово · 100%", "Done · 100%"), 0);
                        updateHealthBar(calBarFill, calBarRest, 100, STATE_OK);
                        calGuideText.setText(t(
                                "Калибровка BMS завершена и статистика Android сброшена. " +
                                "Можно отключать зарядку; при сильном дрейфе повторите цикл через 2-3 дня.",
                                "BMS calibration completed and Android batterystats reset. " +
                                "You may unplug now; if drift persists, repeat one cycle after 2-3 days."));
                        calPrimaryBtn.setText(t("Запустить новый цикл", "Start New Cycle"));
                        calSkipBtn.setVisibility(View.GONE);
                    } else {
                        styleHealthBadge(calStateBadge, t("Выключен", "Off"), -1);
                        updateHealthBar(calBarFill, calBarRest, 0, INK_MUTED);
                        calGuideText.setText(t(
                                "Калибрует контроллер Qualcomm FG (qpnp-fg-gen4) и статистику Android: 1) разряд до <=10%, " +
                                "2) непрерывный заряд до 100% + добор тока (<150 мА) при 15-42 °C, 3) сброс batterystats.",
                                "Calibrates Qualcomm FG (qpnp-fg-gen4) BMS and Android stats: 1) discharge to <=10%, " +
                                "2) uninterrupted charge to 100% + CV taper (<150 mA) at 15-42 °C, 3) reset batterystats."));
                        calPrimaryBtn.setText(t("Запустить калибровку", "Start Calibration"));
                        calSkipBtn.setVisibility(View.GONE);
                    }

                    calPrimaryBtn.setEnabled(s.hasRoot);
                    calPrimaryBtn.setAlpha(ka);
                    calResetStatsBtn.setEnabled(s.hasRoot);
                    calResetStatsBtn.setAlpha(ka);
                    calSkipBtn.setEnabled(s.hasRoot);
                    calSkipBtn.setAlpha(ka);

                    if (s.hasRoot) {
                        double vNow = s.batVoltageUv / 1e6;
                        int ma = Math.abs(s.batCurrentUa) / 1000;
                        String dir = s.batCurrentUa < 0 ? "+" : "-";
                        String rawPart = s.batCapacityRaw >= 0
                                ? String.format(Locale.US, " (raw %.1f%%)", s.batCapacityRaw / 100.0) : "";
                        String ocvPart = s.batVoltageOcvUv > 0
                                ? tf(" · OCV %.2f В", " · OCV %.2f V", s.batVoltageOcvUv / 1e6) : "";
                        calLiveRow.setText(tf("%d%%%s · %.2f В%s · %s%d мА", "%d%%%s · %.2f V%s · %s%d mA",
                                s.batLevel, rawPart, vNow, ocvPart, dir, ma));

                        if ((calAct || stage == 4) && baseFull > 0 && curFull > 0) {
                            int diff = curFull - baseFull;
                            String dStr = diff == 0 ? "0" : (diff > 0 ? ("+" + diff) : String.valueOf(diff));
                            calCapDeltaRow.setText(tf("%d -> %d мА·ч (%s) · SOH %d%%", "%d -> %d mAh (%s) · SOH %d%%",
                                    baseFull, curFull, dStr, s.batSohPct));
                        } else if (curFull > 0) {
                            calCapDeltaRow.setText(tf("%d / %d мА·ч · SOH %d%%", "%d / %d mAh · SOH %d%%",
                                    curFull, desMah, s.batSohPct));
                        } else {
                            calCapDeltaRow.setText(t("нет данных BMS", "no BMS data"));
                        }

                        double tC = s.batTempDeciC / 10.0;
                        boolean tOk = tC >= 15.0 && tC <= 42.0;
                        String chgT = TextUtils.isEmpty(s.batChargeType) ? translateBatStatus(s.batStatus) : s.batChargeType;
                        calPhaseRow.setText(String.format(Locale.US, "%.1f °C (%s) · %s",
                                tC, tOk ? t("норма BMS", "BMS OK") : t("вне 15-42 °C", "outside 15-42 °C"), chgT));
                        calPhaseRow.setTextColor(tOk ? INK_PRIMARY : STATE_WARN);
                    } else {
                        String nr = t("нужен root", "root needed");
                        calLiveRow.setText(nr);
                        calCapDeltaRow.setText(nr);
                        calPhaseRow.setText(nr);
                        calPhaseRow.setTextColor(INK_PRIMARY);
                    }
                }
            }
        } finally {
            suppressControlCallbacks = false;
        }
    }

    private static final class PowerMetrics {
        boolean usbConnected;
        boolean charging;
        boolean bypassActive;
        double chargerInW;
        double effVbusV;
        double effInA;
        double adapterMaxW;
        double adapterMaxV;
        double adapterMaxA;
        double batV;
        double batNetW;     // positive = into battery, negative = draining
        double batAbsW;
        double sysDrawW;    // estimated system load while plugged in
        double avgDrainW;
        double ratePctPerHr;
        int etaMinutes;
        String protoShort;
        String protoFull;
    }

    private PowerMetrics computePowerMetrics(KernelBridge.Snapshot s) {
        PowerMetrics m = new PowerMetrics();
        m.bypassActive = (s.inputSuspend == 1);
        m.usbConnected = (s.usbOnline == 1 || "Charging".equals(s.batStatus)
                || "Full".equals(s.batStatus) || s.usbVoltageUv > 3600000);
        m.charging = m.usbConnected && !m.bypassActive
                && ("Charging".equals(s.batStatus) || s.batCurrentUa < -50000);

        m.batV = s.batVoltageUv / 1e6;
        double batA = Math.abs(s.batCurrentUa) / 1e6;
        m.batAbsW = m.batV * batA;
        m.batNetW = (s.batCurrentUa < 0) ? m.batAbsW : -m.batAbsW;

        double smbV = s.usbVoltageUv > 100000 ? (s.usbVoltageUv / 1e6)
                : (s.usbVoltageUv > 100 ? s.usbVoltageUv / 1e3 : 0.0);
        double smbA = Math.abs(s.usbInputCurrNowUa) / 1e6;
        double cpV = s.cpBusVoltRaw > 100000 ? (s.cpBusVoltRaw / 1e6)
                : (s.cpBusVoltRaw > 100 ? s.cpBusVoltRaw / 1e3 : 0.0);
        double cpA = s.cpBusCurrRaw > 20000 ? (s.cpBusCurrRaw / 1e6)
                : (s.cpBusCurrRaw / 1e3);

        double smbW = (smbV > 0.5 && smbA > 0.01) ? (smbV * smbA) : 0.0;
        double cpW = (s.cpChargingEnabled == 1 && cpV > 0.5 && cpA > 0.05) ? (cpV * cpA) : 0.0;
        double rawInW = smbW + cpW;

        m.effVbusV = (cpW > 0.5 && cpV > 0.5) ? cpV : smbV;
        if (m.usbConnected && !m.bypassActive) {
            if (rawInW < 0.25 && m.batNetW > 0.3) {
                m.chargerInW = m.batNetW / 0.89;
            } else if (m.batNetW > 0.3 && rawInW < m.batNetW) {
                m.chargerInW = Math.max(rawInW, m.batNetW / 0.92);
            } else {
                m.chargerInW = rawInW;
            }
            if (m.effVbusV > 0.5) {
                m.effInA = m.chargerInW / m.effVbusV;
            } else {
                m.effInA = smbA + (s.cpChargingEnabled == 1 ? cpA : 0.0);
            }
            m.sysDrawW = Math.max(0.0, m.chargerInW - m.batNetW);
        } else if (m.bypassActive && m.usbConnected) {
            m.chargerInW = rawInW;
            m.effInA = (m.effVbusV > 0.5) ? (rawInW / m.effVbusV) : smbA;
            m.sysDrawW = rawInW;
        }

        m.adapterMaxV = s.usbVoltMaxUv > 100000 ? (s.usbVoltMaxUv / 1e6) : 0.0;
        m.adapterMaxA = s.usbCurrMaxUa > 10000 ? (s.usbCurrMaxUa / 1e6) : 0.0;
        m.adapterMaxW = m.adapterMaxV * m.adapterMaxA;

        // Protocol label
        if (!m.usbConnected) {
            m.protoShort = t("Батарея", "Battery");
            m.protoFull = t("От батареи", "On battery");
        } else if (s.cpChargingEnabled == 1 || s.usbQuickChargeType >= 3) {
            m.protoShort = s.usbPdActive == 2 ? "PD PPS 33W" : "Mi Turbo";
            m.protoFull = (s.usbPdActive == 2 ? "USB-PD PPS + 2:1 Pump" : "QC3+ / Mi Turbo (2:1 Pump)");
        } else if (s.usbPdActive == 2) {
            m.protoShort = "PD PPS";
            m.protoFull = "USB-PD PPS";
        } else if (s.usbPdActive == 1 || "USB_PD".equalsIgnoreCase(s.usbRealType)) {
            m.protoShort = "USB-PD";
            m.protoFull = "USB Power Delivery";
        } else if (s.usbRealType != null && s.usbRealType.contains("HVDCP")) {
            m.protoShort = "QC Fast";
            m.protoFull = "Qualcomm Quick Charge (" + s.usbRealType + ")";
        } else if ("USB_DCP".equalsIgnoreCase(s.usbRealType)) {
            m.protoShort = "AC DCP";
            m.protoFull = t("Сетевой адаптер (DCP 5V)", "AC Charger (DCP 5V)");
        } else if ("USB_CDP".equalsIgnoreCase(s.usbRealType)) {
            m.protoShort = "USB CDP";
            m.protoFull = t("Порт ПК (CDP 1.5A)", "PC Port (CDP 1.5A)");
        } else if ("USB".equalsIgnoreCase(s.usbRealType) || "USB_SDP".equalsIgnoreCase(s.usbRealType)) {
            m.protoShort = t("USB ПК", "USB PC");
            m.protoFull = t("Обычный USB-порт (SDP 0.5A)", "Standard USB Port (SDP 0.5A)");
        } else {
            m.protoShort = TextUtils.isEmpty(s.usbRealType) ? "USB-C" : s.usbRealType;
            m.protoFull = m.protoShort;
        }

        // Track rolling session wattage
        boolean isChgMode = m.usbConnected && !m.bypassActive;
        if (isChgMode != lastWasCharging) {
            lastWasCharging = isChgMode;
            pwrSessionWatts.clear();
            pwrSessionMinW = Double.MAX_VALUE;
            pwrSessionPeakW = 0.0;
        }
        double sampleW = isChgMode ? m.chargerInW : m.batAbsW;
        if (sampleW > 0.05) {
            pwrSessionWatts.add(sampleW);
            if (pwrSessionWatts.size() > 20) pwrSessionWatts.remove(0);
            if (sampleW < pwrSessionMinW) pwrSessionMinW = sampleW;
            if (sampleW > pwrSessionPeakW) pwrSessionPeakW = sampleW;
        }
        double sum = 0.0;
        for (double w : pwrSessionWatts) sum += w;
        m.avgDrainW = pwrSessionWatts.isEmpty() ? sampleW : (sum / pwrSessionWatts.size());

        // Rate (%/h) & ETA
        double fullMah = s.batChargeFullUah > 100000 ? (s.batChargeFullUah / 1000.0) : 6000.0;
        double refCurrMa = Math.abs(s.batCurrentAvgUa != 0 ? s.batCurrentAvgUa : s.batCurrentUa) / 1000.0;
        if (refCurrMa < 5.0) refCurrMa = Math.abs(s.batCurrentUa) / 1000.0;
        m.ratePctPerHr = fullMah > 0 ? (refCurrMa / fullMah) * 100.0 : 0.0;

        if (m.charging) {
            if (s.batTimeToFullSec > 60 && s.batTimeToFullSec < 86400) {
                m.etaMinutes = s.batTimeToFullSec / 60;
            } else if (refCurrMa > 40.0 && s.batLevel < 100) {
                double remMah = fullMah * (100 - s.batLevel) / 100.0;
                m.etaMinutes = (int) Math.round((remMah / refCurrMa) * 60.0);
            }
        } else if (!m.usbConnected && refCurrMa > 30.0) {
            if (s.batTimeToEmptySec > 60 && s.batTimeToEmptySec < 360000) {
                m.etaMinutes = s.batTimeToEmptySec / 60;
            } else {
                double curMah = s.batChargeCounterUah > 10000
                        ? (s.batChargeCounterUah / 1000.0)
                        : (fullMah * s.batLevel / 100.0);
                m.etaMinutes = (int) Math.round((curMah / refCurrMa) * 60.0);
            }
        }
        return m;
    }

    private void bindPowerAnalyticsNoRoot() {
        if (pwrStateBadge == null) return;
        String nr = t("нужен root", "root needed");
        styleHealthBadge(pwrStateBadge, nr, -1);
        pwrInHeroVal.setText(t("н/д", "N/A"));
        pwrInHeroSub.setText(t("Требуется доступ root", "Root access required"));
        pwrBatHeroVal.setText(t("н/д", "N/A"));
        pwrBatHeroSub.setText(t("Требуется доступ root", "Root access required"));
        pwrProtoRow.setText(nr);
        pwrSysLoadRow.setText(nr);
        pwrRateEtaRow.setText(nr);
        pwrThermRow.setText(nr);
        pwrAdviceBox.removeAllViews();
    }

    private void bindPowerAnalyticsPanel(KernelBridge.Snapshot s) {
        if (pwrStateBadge == null) return;
        PowerMetrics m = computePowerMetrics(s);

        if (m.bypassActive && m.usbConnected) {
            styleHealthBadge(pwrStateBadge, tf("Обход · %.1f Вт", "Bypass · %.1f W", m.chargerInW), 0);
        } else if (m.charging) {
            int tier;
            if (s.batTempDeciC >= 390 || s.batChargeCtrlLimit >= 5) tier = 2;
            else if (s.batLevel >= 85 || m.chargerInW >= 15.0) tier = 0;
            else if (m.chargerInW >= 5.0) tier = 1;
            else tier = 2;
            styleHealthBadge(pwrStateBadge, tf("+%.1f Вт · %s", "+%.1f W · %s", m.chargerInW, m.protoShort), tier);
        } else if ("Full".equals(s.batStatus)) {
            styleHealthBadge(pwrStateBadge, t("Заряжено · 100%", "Full · 100%"), 0);
        } else {
            int tier = m.batAbsW <= 3.0 ? 0 : (m.batAbsW <= 4.8 ? 1 : 2);
            styleHealthBadge(pwrStateBadge, tf("-%.2f Вт · %.1f%%/ч", "-%.2f W · %.1f%%/h", m.batAbsW, m.ratePctPerHr), tier);
        }

        // Hero Left: Adapter Input
        if (m.usbConnected) {
            pwrInHeroVal.setText(tf("%.1f Вт", "%.1f W", m.chargerInW));
            pwrInHeroVal.setTextColor(m.bypassActive ? ACCENT : (m.chargerInW >= 15.0 ? STATE_OK : INK_PRIMARY));
            String cpTag = s.cpChargingEnabled == 1 ? " · 2:1 Pump" : "";
            pwrInHeroSub.setText(tf("%.2f В · %.2f А · %s%s", "%.2f V · %.2f A · %s%s",
                    m.effVbusV, m.effInA, m.protoShort, cpTag));
        } else {
            pwrInHeroVal.setText(t("0.0 Вт", "0.0 W"));
            pwrInHeroVal.setTextColor(INK_MUTED);
            pwrInHeroSub.setText(t("Адаптер не подключён", "Adapter not connected"));
        }

        // Hero Right: Battery Net
        String sign = m.batNetW >= 0 ? "+" : "-";
        pwrBatHeroVal.setText(tf("%s%.2f Вт", "%s%.2f W", sign, m.batAbsW));
        pwrBatHeroVal.setTextColor(m.batNetW > 0.2 ? STATE_OK : (m.batAbsW > 4.8 ? STATE_WARN : INK_PRIMARY));
        int ma = Math.abs(s.batCurrentUa) / 1000;
        String etaPart = m.etaMinutes > 0 ? (" · ~" + formatDurationMin(m.etaMinutes)) : "";
        pwrBatHeroSub.setText(tf("%.2f В · %s%d мА%s", "%.2f V · %s%d mA%s",
                m.batV, sign, ma, etaPart));

        // Detailed rows
        if (m.usbConnected) {
            if (m.adapterMaxW > 1.0) {
                pwrProtoRow.setText(tf("%s (лимит %.0f В/%.1f А · %.0f Вт)", "%s (cap %.0f V/%.1f A · %.0f W)",
                        m.protoFull, m.adapterMaxV, m.adapterMaxA, m.adapterMaxW));
            } else {
                pwrProtoRow.setText(m.protoFull);
            }
            int effPct = (m.chargerInW > 0.5 && m.batNetW > 0)
                    ? clamp((int) Math.round((m.batNetW / m.chargerInW) * 100.0), 0, 100) : 0;
            if (m.bypassActive) {
                pwrSysLoadRow.setText(tf("Питание от сети ~%.1f Вт (АКБ отключён)", "Wall power ~%.1f W (battery bypassed)", m.sysDrawW));
            } else {
                pwrSysLoadRow.setText(tf("Система ~%.1f Вт · в АКБ %d%% · пик %.1f Вт", "System ~%.1f W · to bat %d%% · peak %.1f W",
                        m.sysDrawW, effPct, Math.max(m.chargerInW, pwrSessionPeakW)));
            }
            pwrRateEtaRow.setText(m.etaMinutes > 0
                    ? tf("+%.1f%%/ч · до 100%% ~%s", "+%.1f%%/h · full in ~%s", m.ratePctPerHr, formatDurationMin(m.etaMinutes))
                    : tf("+%.1f%%/ч · %s", "+%.1f%%/h · %s", m.ratePctPerHr, translateBatStatus(s.batStatus)));
        } else {
            int brPct = s.screenBrightness >= 0 ? clamp((int) Math.round(s.screenBrightness * 100.0 / 255.0), 0, 100) : -1;
            int hzMode = KernelBridge.inferRefreshMode(s.refreshMinHz, s.refreshPeakHz);
            String hzStr = hzMode == 0 ? t("60 Гц", "60 Hz")
                    : (hzMode == 1 ? t("Авто 60-120", "Auto 60-120") : t("120 Гц", "120 Hz"));
            pwrProtoRow.setText(brPct >= 0
                    ? tf("От батареи · яркость %d%% · %s", "On battery · brightness %d%% · %s", brPct, hzStr)
                    : (t("От батареи · ", "On battery · ") + hzStr));
            double minW = pwrSessionMinW < 999.0 ? pwrSessionMinW : m.batAbsW;
            double peakW = pwrSessionPeakW > 0.0 ? pwrSessionPeakW : m.batAbsW;
            pwrSysLoadRow.setText(tf("Ср. %.2f Вт · мин %.2f · пик %.2f Вт", "Avg %.2f W · min %.2f · peak %.2f W",
                    m.avgDrainW, minW, peakW));
            pwrRateEtaRow.setText(m.etaMinutes > 0
                    ? tf("-%.1f%%/ч · осталось ~%s", "-%.1f%%/h · left ~%s", m.ratePctPerHr, formatDurationMin(m.etaMinutes))
                    : tf("-%.1f%%/ч", "-%.1f%%/h", m.ratePctPerHr));
        }

        StringBuilder therm = new StringBuilder();
        therm.append(tf("АКБ %.1f °C", "Bat %.1f °C", s.batTempDeciC / 10.0));
        if (s.batChargerTempDeciC > 0) {
            therm.append(String.format(Locale.US, " · SMB5 %.1f °C", s.batChargerTempDeciC / 10.0));
        }
        if (s.batChargeCtrlLimit >= 0 && s.batChargeCtrlLimitMax > 0) {
            therm.append(tf(" · Лимит %d/%d", " · Limit %d/%d", s.batChargeCtrlLimit, s.batChargeCtrlLimitMax));
        }
        pwrThermRow.setText(therm.toString());
        pwrThermRow.setTextColor((s.batTempDeciC >= 390 || s.batChargeCtrlLimit >= 5) ? STATE_WARN : INK_PRIMARY);

        // Live Analysis & Actionable Optimization Advice
        renderPowerAdvice(s, m);
    }

    private void renderPowerAdvice(KernelBridge.Snapshot s, PowerMetrics m) {
        pwrAdviceBox.removeAllViews();

        TextView head = new TextView(this);
        head.setText(t("Анализ и предложения по оптимизации", "Analysis & Optimization Suggestions"));
        head.setTextColor(INK_PRIMARY);
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        head.setTypeface(SANS_MEDIUM);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = dp(this, 8);
        pwrAdviceBox.addView(head, hlp);

        int count = 0;
        double batC = s.batTempDeciC / 10.0;
        int hzMode = KernelBridge.inferRefreshMode(s.refreshMinHz, s.refreshPeakHz);
        int brPct = s.screenBrightness >= 0 ? clamp((int) Math.round(s.screenBrightness * 100.0 / 255.0), 0, 100) : -1;
        boolean gaming = "GAME".equalsIgnoreCase(s.state);

        if (m.usbConnected && !m.bypassActive) {
            // Charging diagnostics
            if (batC >= 39.0 || s.batChargeCtrlLimit >= 5) {
                addAdviceCard(2,
                        tf("Термоограничение зарядки (%.1f °C, лимит %d/%d)",
                           "Thermal charging throttle (%.1f °C, limit %d/%d)",
                           batC, Math.max(0, s.batChargeCtrlLimit), s.batChargeCtrlLimitMax),
                        t("Контроллер режет ток из-за нагрева. Уберите нагрузку, снимите чехол или включите обход зарядки.",
                          "PMIC is throttling current due to heat. Reduce load, remove case, or enable bypass charging."),
                        t("Включить обход", "Enable Bypass"), () -> quickEnableBypass());
                count++;
            }
            if ((gaming || m.sysDrawW >= 4.5) && count < 3) {
                addAdviceCard(1,
                        tf("Высокая нагрузка от сети (система ~%.1f Вт)", "High load while charging (system ~%.1f W)", m.sysDrawW),
                        t("Одновременная нагрузка и зарядка ускоряют деградацию АКБ. Включите обход зарядки (input_suspend).",
                          "Heavy load while charging accelerates battery wear. Enable bypass charging (input_suspend)."),
                        t("Обход зарядки", "Bypass Charge"), () -> quickEnableBypass());
                count++;
            }
            if (m.charging && m.chargerInW < 7.5 && s.batLevel < 80 && batC < 38.0 && count < 3) {
                addAdviceCard(1,
                        tf("Медленный адаптер или кабель (%.1f Вт, %s)", "Slow adapter or cable (%.1f W, %s)", m.chargerInW, m.protoShort),
                        t("Pad 5 поддерживает до 33 Вт (USB-PD PPS / QC3+). Проверьте кабель Type-C или подключите блок PD 18-33 Вт.",
                          "Pad 5 supports up to 33 W (USB-PD PPS / QC3+). Check Type-C cable or use an 18-33 W PD charger."),
                        null, null);
                count++;
            }
            if (s.batLevel >= 88 && m.charging && count < 3) {
                addAdviceCard(0,
                        tf("Финальная фаза насыщения CV (%d%% · %.1f Вт)", "Final CV saturation phase (%d%% · %.1f W)", s.batLevel, m.chargerInW),
                        t("Снижение мощности после 85-88% нормально для защиты химии Li-poly. Для калибровки BMS дождитесь <150 мА.",
                          "Power taper above 85-88% is normal Li-poly protection. For BMS calibration, wait until <150 mA."),
                        null, null);
                count++;
            }
            if (count == 0) {
                addAdviceCard(0,
                        tf("Оптимальная зарядка: %.1f Вт (%s, %.1f °C)", "Optimal charging: %.1f W (%s, %.1f °C)",
                           m.chargerInW, m.protoShort, batC),
                        t("Контроллер питания работает в штатном режиме без перегрева и ограничений.",
                          "Charging controller is operating normally with no overheating or throttling."),
                        null, null);
            }
        } else if (m.bypassActive && m.usbConnected) {
            addAdviceCard(0,
                    t("Активен обход зарядки от адаптера", "Bypass adapter charging active"),
                    t("Планшет питается напрямую от сети без износа и нагрева батареи. Отключите обход, когда нужно зарядить АКБ.",
                      "Tablet runs directly off wall power with no battery wear or charging heat. Disable bypass to charge."),
                    t("Вернуть зарядку", "Resume Charge"), () -> quickDisableBypass());
        } else {
            // Discharging diagnostics
            if (hzMode == 2 && !gaming) {
                addAdviceCard(1,
                        t("Зафиксирована частота 120 Гц вне игр", "Refresh rate locked to 120 Hz outside games"),
                        t("Постоянные 120 Гц добавляют 15-25% расхода. Режим «Авто 60-120 Гц» сохранит плавность прокрутки и сэкономит заряд.",
                          "Constant 120 Hz adds 15-25% drain. Auto 60-120 Hz keeps scrolling smooth while saving battery."),
                        t("Авто 60-120 Гц", "Auto 60-120 Hz"), () -> quickSetAutoHz());
                count++;
            }
            if (s.ddrFloor > 0 && !gaming && count < 3) {
                addAdviceCard(1,
                        tf("Постоянный порог шины LPDDR4X (%d MB/s)", "Fixed LPDDR4X bus floor (%d MB/s)", s.ddrFloor),
                        t("Вне игр лучше держать «Авто (0)»: шина памяти будет снижать частоту в простое и экономить 0.4-0.8 Вт.",
                          "Keep Auto (0) outside games so the memory bus scales down at idle, saving 0.4-0.8 W."),
                        t("DDR в Авто", "Set DDR Auto"), () -> quickResetDdrFloor());
                count++;
            }
            if (brPct >= 80 && m.batAbsW >= 3.5 && count < 3) {
                addAdviceCard(1,
                        tf("Высокая яркость экрана (%d%% · %.2f Вт)", "High screen brightness (%d%% · %.2f W)", brPct, m.batAbsW),
                        t("Подсветка 11-дюймового IPS-экрана на максимуме потребляет ~2.5-3.2 Вт. Снижение до 55-65% добавит +1.5-2.5 ч экрана.",
                          "Max 11-inch IPS backlight draws ~2.5-3.2 W. Lowering to 55-65% adds ~1.5-2.5 h of screen-on time."),
                        null, null);
                count++;
            }
            int ramFreePct = s.memTotalKb > 0
                    ? clamp((int) Math.round(s.memAvailKb * 100.0 / s.memTotalKb), 0, 100) : 50;
            if (ramFreePct < 22 && count < 3) {
                addAdviceCard(1,
                        tf("Низкий запас свободной ОЗУ (%d%%)", "Low free RAM headroom (%d%%)", ramFreePct),
                        t("Фоновые процессы нагружают планировщик. Сжатие неактивного фона в ZSTD снизит пробуждения CPU.",
                          "Background tasks increase scheduler wakeups. Reclaiming idle apps to ZSTD reduces CPU wakeups."),
                        t("Сжать в ZSTD", "Reclaim ZSTD"), () -> triggerReclaim(applyAllBtn));
                count++;
            }
            if (m.batAbsW >= 4.2 && !gaming && !"VIDEO".equalsIgnoreCase(s.state) && count < 3) {
                addAdviceCard(1,
                        tf("Повышенный расход (%.2f Вт · %.1f%%/ч)", "Elevated drain (%.2f W · %.1f%%/h)", m.batAbsW, m.ratePctPerHr),
                        t("Если смотрите видео, добавьте приложение во вкладку «Видео» для автоматического усыпления ядер CPU 4-7.",
                          "If watching video, check the app in the Video tab to automatically sleep heavy CPU 4-7 cores."),
                        null, null);
                count++;
            }
            int desMah = s.batChargeDesignUah > 0 ? (s.batChargeDesignUah / 1000) : 8720;
            int fullMah = s.batChargeFullUah > 0 ? (s.batChargeFullUah / 1000) : 0;
            if (fullMah > 0 && (fullMah * 100 / desMah) < 75 && count < 3) {
                addAdviceCard(1,
                        tf("Износ батареи: %d / %d мА·ч (%d%%)", "Battery wear: %d / %d mAh (%d%%)",
                           fullMah, desMah, (fullMah * 100 / desMah)),
                        t("Проведите 1 полный цикл в «Режиме калибровки батареи» ниже, чтобы уточнить реальную ёмкость BMS.",
                          "Run 1 full cycle in Battery Calibration Mode below to recalibrate true BMS capacity."),
                        null, null);
                count++;
            }
            if (count == 0) {
                addAdviceCard(0,
                        tf("Отличная автономность: %.2f Вт (%.1f%%/ч)", "Excellent efficiency: %.2f W (%.1f%%/h)",
                           m.batAbsW, m.ratePctPerHr),
                        tf("Режим ядра: %s · Big %d/3 · Prime %d/1 · шины в авто-режиме. Оптимизаций не требуется.",
                           "Kernel state: %s · Big %d/3 · Prime %d/1 · buses in auto mode. No optimizations needed.",
                           s.state, s.activeBigCores, s.activePrimeCores),
                        null, null);
            }
        }
    }

    private void addAdviceCard(int tier, String title, String detail, String actionLabel, Runnable action) {
        int bg = tier == 2 ? STATE_ERR_BG : (tier == 1 ? STATE_WARN_BG : STATE_OK_BG);
        int bd = tier == 2 ? STATE_ERR_BORDER : (tier == 1 ? STATE_WARN_BORDER : STATE_OK_BORDER);
        int ink = tier == 2 ? STATE_ERR : (tier == 1 ? STATE_WARN : STATE_OK);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(this, bg, bd, RADIUS_CONTROL_DP));
        card.setPadding(dp(this, 14), dp(this, 10), dp(this, 14), dp(this, 10));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(ink);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTypeface(SANS_MEDIUM);
        topRow.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (actionLabel != null && action != null) {
            TextView btn = new TextView(this);
            btn.setText(actionLabel);
            btn.setTextColor(INK_PRIMARY);
            btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            btn.setTypeface(SANS_MEDIUM);
            btn.setPadding(dp(this, 10), dp(this, 5), dp(this, 10), dp(this, 5));
            btn.setBackground(rippleSurface(this, BG_ELEVATED, BORDER_STRONG, ACCENT_RIPPLE, 6));
            btn.setClickable(true);
            attachTactilePress(btn);
            btn.setOnClickListener(v -> action.run());
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = dp(this, 10);
            topRow.addView(btn, blp);
        }
        card.addView(topRow);

        TextView d = bodyText(this, detail);
        d.setTextColor(INK_SECONDARY);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(this, 3);
        card.addView(d, dlp);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(this, 8);
        pwrAdviceBox.addView(card, clp);
    }

    private void applyInputSuspend(final boolean enable) {
        final int gen = ++mutationGen;
        mainHandler.removeCallbacks(pollRunnable);
        final int v = enable ? 1 : 0;
        KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_INPUT_SUSPEND, v).apply();
        lastSnap.inputSuspend = v;
        applySnapshotToVisibleTab();

        ioExec.execute(() -> {
            boolean ok = KernelBridge.writeSysfs(
                    "/sys/class/power_supply/battery/input_suspend", String.valueOf(v));
            mainHandler.post(() -> {
                if (gen != mutationGen) return;
                showBanner(ok
                        ? (enable ? t("Обход зарядки включён (input_suspend=1)", "Bypass charging enabled (input_suspend=1)")
                                  : t("Обычная зарядка восстановлена (input_suspend=0)", "Normal charging restored (input_suspend=0)"))
                        : t("Не удалось изменить input_suspend", "Failed to write input_suspend"), ok ? 0 : 2);
                mainHandler.removeCallbacks(pollRunnable);
                if (activityVisible) {
                    mainHandler.postDelayed(pollRunnable, 1200);
                }
            });
        });
    }

    private void quickEnableBypass() {
        applyInputSuspend(true);
    }

    private void quickDisableBypass() {
        applyInputSuspend(false);
    }

    private void quickSetAutoHz() {
        final int gen = ++mutationGen;
        mainHandler.removeCallbacks(pollRunnable);
        KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_PRE_VIDEO_HZ, 1).apply();
        lastSnap.refreshMinHz = 60;
        lastSnap.refreshPeakHz = 120;
        applySnapshotToVisibleTab();
        ioExec.execute(() -> {
            boolean ok = KernelBridge.setRefreshRateMode(1);
            mainHandler.post(() -> {
                if (gen != mutationGen) return;
                showBanner(ok ? t("Частота экрана переключена на Авто 60-120 Гц", "Refresh rate switched to Auto 60-120 Hz")
                        : t("Ошибка переключения частоты", "Failed to change refresh rate"), ok ? 0 : 2);
                if (activityVisible) mainHandler.postDelayed(pollRunnable, 1200);
            });
        });
    }

    private void quickResetDdrFloor() {
        final int gen = ++mutationGen;
        mainHandler.removeCallbacks(pollRunnable);
        KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_DDR_FLOOR, 0).apply();
        lastSnap.ddrFloor = 0;
        applySnapshotToVisibleTab();
        ioExec.execute(() -> {
            boolean ok = KernelBridge.writeNabuNode("ddr_floor", "0");
            mainHandler.post(() -> {
                if (gen != mutationGen) return;
                showBanner(ok ? t("Порог шины LPDDR4X сброшен в Авто (0)", "LPDDR4X bus floor reset to Auto (0)")
                        : t("Ошибка записи ddr_floor", "Failed to write ddr_floor"), ok ? 0 : 2);
                if (activityVisible) mainHandler.postDelayed(pollRunnable, 1200);
            });
        });
    }

    private static String formatDurationMin(int mins) {
        if (mins <= 0) return t("н/д", "N/A");
        int h = mins / 60;
        int m = mins % 60;
        if (h <= 0) return m + t(" мин", " min");
        return tf("%d ч %02d м", "%dh %02dm", h, m);
    }

    private static String translateBatStatus(String st) {
        if (st == null) return t("неизвестно", "Unknown");
        switch (st) {
            case "Charging":     return t("Зарядка", "Charging");
            case "Discharging":  return t("Разрядка", "Discharging");
            case "Not charging": return t("Без зарядки", "Not charging");
            case "Full":         return t("Заряжено", "Full");
            default:             return st;
        }
    }

    private static String translateBatHealth(String h) {
        if (h == null || h.isEmpty()) return t("Норма", "Good");
        switch (h) {
            case "Good":         return t("Норма", "Good");
            case "Overheat":     return t("Перегрев", "Overheat");
            case "Dead":         return t("Неисправна", "Dead");
            case "Over voltage": return t("Перенапряжение", "Over voltage");
            case "Cold":         return t("Переохлаждение", "Cold");
            case "Warm":         return t("Тёплая", "Warm");
            case "Cool":         return t("Прохладная", "Cool");
            default:             return h;
        }
    }

    private static String formatUfsLife(int code) {
        if (code <= 0) return t("н/д", "N/A");
        if (code >= 1 && code <= 10) {
            int lo = (code - 1) * 10;
            return lo + "-" + (lo + 10) + "%";
        }
        return ">100%";
    }

    private static String formatUfsEol(int eol) {
        switch (eol) {
            case 1:  return t("Норма (<80% резерва)", "Normal (<80% used)");
            case 2:  return t("Внимание (80% резерва)", "Warning (80% used)");
            case 3:  return t("Критический (>90%)", "Critical (>90% used)");
            default: return t("Недоступно", "Unavailable");
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
