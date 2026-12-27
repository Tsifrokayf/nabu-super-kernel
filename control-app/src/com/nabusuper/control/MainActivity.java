package com.nabusuper.control;

import android.app.Activity;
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
    private static final String[] NAV_LABELS_FULL = {
            "Обзор", "Игры", "Режим игры", "Видео", "Дисплей и питание"
    };
    private static final String[] NAV_LABELS_SHORT = {
            "Обзор", "Игры", "Режим", "Видео", "Дисплей"
    };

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

    private final ExecutorService ioExec = Executors.newSingleThreadExecutor();
    private final ExecutorService pmExec = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private int currentTab = TAB_OVERVIEW;
    private boolean isWideLayout = false;
    private boolean activityVisible = false;
    private boolean appsLoaded = false;
    private boolean appsLoading = false;
    private boolean showOnlySelected = false;
    private String searchQuery = "";

    private KernelBridge.Snapshot lastSnap = new KernelBridge.Snapshot();
    private final Set<String> selectedGames = new LinkedHashSet<>();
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

    // Games tab bindings
    private LinearLayout gamesListContainer;
    private TextView filterAllBtn, filterSelBtn;
    private EditText manualPkgInput;
    private TextView manualErrText;

    // Tuning tab bindings
    private TactileSwitch swEnabled, swIsolation, swTopBoost, swBgReclaim;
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
    private TextView vidWatts, vidHzRow, vidVenusRow, vidCpuCapRow, vidGpuCapRow, vidDdrRow;
    private final List<TextView> vidHzSegBtns = new ArrayList<>();
    private final List<TextView> vidProfSegBtns = new ArrayList<>();
    private final List<TextView> vidColorSegBtns = new ArrayList<>();
    private TextView vidBrowserName, vidBrowserStatus;
    private TextView vidBroOptBtn, vidBroResetBtn;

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
    private boolean suppressControlCallbacks = false;
    private final Object kcalPushLock = new Object();
    private int[] pendingLiveKcal = null;
    private boolean liveKcalDraining = false;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!activityVisible) return;
            refreshSnapshot(false);
            if (currentTab == TAB_OVERVIEW || currentTab == TAB_VIDEO) {
                mainHandler.postDelayed(this, 2000);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String savedList = KernelBridge.prefs(this)
                .getString(KernelBridge.KEY_GAME_LIST, KernelBridge.DEFAULT_GAMES);
        selectedGames.clear();
        selectedGames.addAll(KernelBridge.parseGameList(savedList));

        rootHost = new FrameLayout(this);
        rootHost.setBackgroundColor(BG_CANVAS);
        setContentView(rootHost);
        configureSystemBars();

        isWideLayout = computeWideLayout();
        buildShell();
        renderTab(currentTab, false);
        refreshSnapshot(true);
        loadInstalledAppsAsync();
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
        ioExec.shutdownNow();
        pmExec.shutdownNow();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean wide = computeWideLayout();
        if (wide != isWideLayout) {
            isWideLayout = wide;
            buildShell();
            renderTab(currentTab, false);
            applySnapshotToVisibleTab();
        }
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

        railStatusSub = monoDataText(this, "v2.0 · проверка", 11, INK_MUTED);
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
            lbl.setText(NAV_LABELS_FULL[i]);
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

        topBarBadge = monoDataText(this, "v2.0", 11, INK_SECONDARY);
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
            lbl.setText(NAV_LABELS_SHORT[i]);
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
        bannerKsuBtn.setText("Открыть KernelSU");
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
        bannerRetryBtn.setText("Повторить");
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

        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int hPad = dp(this, wide ? 28 : 16);
        blp.setMargins(hPad, dp(this, 14), hPad, 0);
        outer.addView(bannerBox, blp);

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

        outer.addView(contentScroll, new LinearLayout.LayoutParams(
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
        if ((currentTab == TAB_OVERVIEW || currentTab == TAB_VIDEO) && activityVisible) {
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
        showBanner("Менеджер KernelSU не найден. Установите KernelSU v3.3.1 или KernelSU-Next.", 1);
    }

    // -------------------------------------------------------------------------
    // Tab 0: Overview (Live Hardware Telemetry & Game Mode Status)
    // -------------------------------------------------------------------------

    private void buildOverviewTab(LinearLayout parent) {
        // Title row
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(titleText(this, "Обзор системы"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ovStatePill = monoDataText(this, "Ожидание", 12, INK_SECONDARY);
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
        ovActivePkg.setText("Игровой режим в ожидании");
        ovActivePkg.setTextColor(INK_PRIMARY);
        ovActivePkg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        ovActivePkg.setTypeface(SANS_BOLD);
        heroTop.addView(ovActivePkg);

        ovActiveDetail = bodyText(this,
                "Игры на Unity, UE, Godot, DXVK и из ручного списка переводятся на ядра 4-7 автоматически.");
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
        swLbl.setText("Авто-режим ядра");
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

        ovReclaimBtn = primaryButton(this, "Сжать фон в ZSTD");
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
        addPanelHeader(leftCol, "Процессор и графика");
        ovCpu0   = addMetricRow(leftCol, "Кластер E (0-3)", "...");
        ovCpu4   = addMetricRow(leftCol, "Кластер Big (4-6)", "...");
        ovCpu7   = addMetricRow(leftCol, "Ядро Prime (7)", "...");
        ovGpu    = addMetricRow(leftCol, "Adreno 640", "...");
        ovAdreno = addMetricRow(leftCol, "AdrenoBoost", "...");
        ovBus    = addMetricRow(leftCol, "LPDDR4X / GPUBW", "...");

        LinearLayout rightCol = surfacePanel(this);
        addPanelHeader(rightCol, "Память и термоконтроль");
        ovRam        = addMetricRow(rightCol, "Доступно ОЗУ", "...");
        ovZram       = addMetricRow(rightCol, "ZRAM", "...");
        ovReclaimed  = addMetricRow(rightCol, "Сжато в фоне", "...");
        ovBoard      = addMetricRow(rightCol, "Плата / порог", "...");
        ovBattery    = addMetricRow(rightCol, "Батарея", "...");
        ovGamesCount = addMetricRow(rightCol, "Ручной список игр", "...");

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

        parent.addView(grid);
    }

    private void addPanelHeader(LinearLayout panel, String heading) {
        TextView h = sectionHeading(this, heading);
        h.setPadding(dp(this, 18), dp(this, 14), dp(this, 18), dp(this, 12));
        panel.addView(h);
        panel.addView(hairline(this, true));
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
        row.addView(k, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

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
        parent.addView(titleText(this, "Игры и приложения"));

        TextView sub = bodyText(this,
                "Игры на Unity, Unreal, Godot, SDL2 и DXVK определяются автоматически. " +
                "Отметьте нужные приложения ниже или добавьте имя пакета вручную для принудительной изоляции на ядрах 4-7.");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(this, 6);
        slp.bottomMargin = dp(this, 16);
        parent.addView(sub, slp);

        // Search & Filter row
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(isWideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);

        EditText searchInput = buildInput("Поиск по названию или пакету");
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

        filterAllBtn = buildSegmentChip("Все", !showOnlySelected);
        filterSelBtn = buildSegmentChip("Выбраны (" + selectedGames.size() + ")", showOnlySelected);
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
        manualLbl.setText("Добавить пакет вручную");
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

        manualPkgInput = buildInput("Например: com.miHoYo.GenshinImpact");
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

        TextView addBtn = primaryButton(this, "Добавить");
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
        filterSelBtn.setText("Выбраны (" + selectedGames.size() + ")");
        styleSegmentChip(filterSelBtn, showOnlySelected);
    }

    private void addManualPackage(String raw) {
        String pkg = raw == null ? "" : raw.trim();
        if (!KernelBridge.isValidPackageName(pkg)) {
            if (manualErrText != null) {
                manualErrText.setText("Введите корректный идентификатор пакета с точкой, например com.studio.game");
                manualErrText.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (manualErrText != null) manualErrText.setVisibility(View.GONE);
        selectedGames.add(pkg);
        if (manualPkgInput != null) manualPkgInput.setText("");
        persistGameList("Пакет добавлен: " + pkg);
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
                    ? "В ручном списке пока нет выбранных приложений. Переключите фильтр на «Все» или введите пакет выше."
                    : "По запросу «" + searchQuery + "» приложения не найдены.");
            msg.setGravity(Gravity.CENTER);
            empty.addView(msg);

            if (KernelBridge.isValidPackageName(searchQuery)) {
                TextView quickAdd = secondaryButton(this, "Добавить «" + searchQuery + "»");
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
        name.setText(entry.installed ? entry.label : entry.pkg + " (вручную)");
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
            persistGameList(checked ? "Добавлено в игровой режим: " + entry.label
                    : "Удалено из списка: " + entry.label);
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
                else showBanner("Сохранено локально, но запись в /sys/kernel/nabu_super/game_list не удалась", 1);
            });
        });
    }

    // -------------------------------------------------------------------------
    // Tab 2: Kernel Engine Tuning
    // -------------------------------------------------------------------------

    private void buildTuningTab(LinearLayout parent) {
        parent.addView(titleText(this, "Параметры игрового режима"));

        TextView sub = bodyText(this,
                "Управление встроенным движком NabuSuper v2.0. Все параметры применяются напрямую к планировщику и шине памяти ядра.");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(this, 6);
        slp.bottomMargin = dp(this, 18);
        parent.addView(sub, slp);

        // Switches panel
        LinearLayout swPanel = surfacePanel(this);
        addPanelHeader(swPanel, "Изоляция и память");
        swEnabled = addSwitchRow(swPanel, "Автоматический игровой режим",
                "Отслеживает активные игры и применяет профиль производительности",
                checked -> toggleKernelBool("enabled", KernelBridge.KEY_ENABLED, checked));
        swPanel.addView(hairline(this, true));
        swIsolation = addSwitchRow(swPanel, "Изоляция ядер 4-7 для игр",
                "Игровые потоки привязываются к Big и Prime (CPU 4-7), фоновые приложения выносятся на E-ядра (CPU 0-2)",
                checked -> toggleKernelBool("core_isolation", KernelBridge.KEY_CORE_ISOLATION, checked));
        swPanel.addView(hairline(this, true));
        swTopBoost = addSwitchRow(swPanel, "Разгон Big, Prime и DDR 7980 в играх",
                "Удерживает 2.42 / 2.96 ГГц и шину памяти 7980 MB/s при температуре ниже порога",
                checked -> toggleKernelBool("top_boost", KernelBridge.KEY_TOP_BOOST, checked));
        swPanel.addView(hairline(this, true));
        swBgReclaim = addSwitchRow(swPanel, "Сжатие фона в ZSTD при старте игры",
                "Автоматически выгружает неактивные приложения в ZRAM для стабильного 1% Low FPS",
                checked -> toggleKernelBool("bg_reclaim", KernelBridge.KEY_BG_RECLAIM, checked));

        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.bottomMargin = dp(this, 16);
        parent.addView(swPanel, swLp);

        // Hardware floors & thermal ceiling panel
        LinearLayout hwPanel = surfacePanel(this);
        addPanelHeader(hwPanel, "Частоты и термоконтроль");

        // DDR floor segments
        ddrSegBtns.clear();
        final int[] ddrValues = {0, 5472, 6881, 7980};
        final String[] ddrLabels = {"Авто", "5472", "6881", "7980"};
        addSegmentedRow(hwPanel, "Порог шины LPDDR4X вне игр (MB/s)",
                ddrLabels, ddrSegBtns, idx -> {
                    int val = ddrValues[idx];
                    KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_DDR_FLOOR, val).apply();
                    lastSnap.ddrFloor = val;
                    updateSegmentSelection(ddrSegBtns, idx);
                    ioExec.execute(() -> {
                        boolean ok = KernelBridge.writeNabuNode("ddr_floor", String.valueOf(val));
                        mainHandler.post(() -> showBanner(ok
                                ? "Порог LPDDR4X обновлён: " + ddrLabels[idx]
                                : "Не удалось изменить порог LPDDR4X", ok ? 0 : 2));
                    });
                });
        hwPanel.addView(hairline(this, true));

        // AdrenoBoost segments
        adrenoSegBtns.clear();
        final String[] abLabels = {"Выкл", "Низкий", "Средний", "Макс"};
        addSegmentedRow(hwPanel, "Уровень AdrenoBoost (Adreno 640)",
                abLabels, adrenoSegBtns, idx -> {
                    KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_ADRENOBOOST, idx).apply();
                    lastSnap.adrenoBoost = idx;
                    updateSegmentSelection(adrenoSegBtns, idx);
                    ioExec.execute(() -> {
                        boolean ok = KernelBridge.writeSysfs(
                                "/sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost", String.valueOf(idx));
                        mainHandler.post(() -> showBanner(ok
                                ? "AdrenoBoost установлен: " + abLabels[idx]
                                : "Не удалось изменить AdrenoBoost", ok ? 0 : 2));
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
        tTitle.setText("Температурный предел платы");
        tTitle.setTextColor(INK_PRIMARY);
        tTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tTitle.setTypeface(SANS_MEDIUM);
        thermTop.addView(tTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tempReadout = monoDataText(this, "48 °C", 14, ACCENT);
        thermTop.addView(tempReadout);
        thermRow.addView(thermTop);

        TextView tDesc = bodyText(this,
                "При достижении порога ядро временно снимает верхний разгон ядер до остывания на 3 °C.");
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
                            ? "Температурный предел: " + c + " °C"
                            : "Не удалось обновить температурный предел", ok ? 0 : 2));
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
        tuningReclaimBtn = secondaryButton(this, "Сжать фоновые процессы сейчас");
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

        TactileSwitch sw = new TactileSwitch(this);
        sw.setOnToggleListener(checked -> {
            if (suppressControlCallbacks) return;
            onToggle.onToggle(checked);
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
        header.addView(titleText(this, "Видео и 4K Эко"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        vidStatePill = monoDataText(this, "Обычный режим", 12, INK_SECONDARY);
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
        vidHeroTitle.setText("Экономичный просмотр видео до 4K60 HDR");
        vidHeroTitle.setTextColor(INK_PRIMARY);
        vidHeroTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        vidHeroTitle.setTypeface(SANS_BOLD);
        heroTop.addView(vidHeroTitle);

        vidHeroDesc = bodyText(this,
                "Декодирование VP9, HEVC и H.264 4K60 выполняется аппаратным блоком Qualcomm Venus VPU. " +
                "Эко-режим снимает принудительный порог DDR 6881, снижает частоту экрана и ограничивает пики CPU и GPU.");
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

        TextView ecoLbl = new TextView(this);
        ecoLbl.setText("Эко-режим видео 4K");
        ecoLbl.setTextColor(INK_PRIMARY);
        ecoLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        ecoLbl.setTypeface(SANS_MEDIUM);
        heroAct.addView(ecoLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        vidPowerChip = monoDataText(this, "... Вт", 12, INK_SECONDARY);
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
        addPanelHeader(leftCol, "Энергия и экран");
        vidWatts    = addMetricRow(leftCol, "Потребление батареи", "...");
        vidHzRow    = addMetricRow(leftCol, "Частота экрана", "...");
        addMetricRow(leftCol, "Поддержка HDR", "HDR10 · HLG · DV");
        vidVenusRow = addMetricRow(leftCol, "Venus VPU (HW 4K)", "...");

        LinearLayout rightCol = surfacePanel(this);
        addPanelHeader(rightCol, "Лимиты видеопрофиля");
        vidCpuCapRow = addMetricRow(rightCol, "Лимит Big / Prime", "...");
        vidGpuCapRow = addMetricRow(rightCol, "Лимит Adreno 640", "...");
        vidDdrRow    = addMetricRow(rightCol, "Шина LPDDR4X", "...");
        addMetricRow(rightCol, "Аппаратные кодеки", "VP9 4K139 · HEVC · AVC");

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
        addPanelHeader(ctlPanel, "Параметры воспроизведения");

        vidHzSegBtns.clear();
        final String[] hzLabels = {"60 Гц", "Авто 60-120", "120 Гц"};
        addSegmentedRow(ctlPanel, "Частота обновления экрана", hzLabels, vidHzSegBtns, idx -> {
            updateSegmentSelection(vidHzSegBtns, idx);
            if (lastSnap.videoEcoActive) {
                KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_VIDEO_HZ_MODE, idx).apply();
            } else {
                KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_PRE_VIDEO_HZ, idx).apply();
            }
            ioExec.execute(() -> {
                boolean ok = KernelBridge.setRefreshRateMode(idx);
                mainHandler.post(() -> {
                    showBanner(ok ? "Частота экрана: " + hzLabels[idx]
                            : "Не удалось переключить частоту экрана", ok ? 0 : 2);
                    refreshSnapshot(false);
                });
            });
        });
        ctlPanel.addView(hairline(this, true));

        vidProfSegBtns.clear();
        final String[] profLabels = {"Эко 4K", "Баланс 4K", "Макс. эко"};
        addSegmentedRow(ctlPanel, "Профиль лимитов для Эко-режима", profLabels, vidProfSegBtns, idx -> {
            KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_VIDEO_PROFILE, idx).apply();
            updateSegmentSelection(vidProfSegBtns, idx);
            if (lastSnap.videoEcoActive) {
                int hz = KernelBridge.prefs(this).getInt(KernelBridge.KEY_VIDEO_HZ_MODE, 0);
                ioExec.execute(() -> {
                    boolean ok = KernelBridge.applyVideoEcoMode(MainActivity.this, true, idx, hz);
                    mainHandler.post(() -> {
                        showBanner(ok ? "Применён видеопрофиль: " + profLabels[idx]
                                : "Ошибка применения видеопрофиля", ok ? 0 : 2);
                        refreshSnapshot(false);
                    });
                });
            } else {
                showBanner("Выбран профиль: " + profLabels[idx] + " (включите Эко-режим выше)", 0);
            }
        });
        ctlPanel.addView(hairline(this, true));

        vidColorSegBtns.clear();
        final String[] vcLabels = {"Стандарт", "Кино D65", "HDR Яркий", "Ночной"};
        addSegmentedRow(ctlPanel, "Цветовой профиль видео (HWC)", vcLabels, vidColorSegBtns, idx -> {
            int[] p = VIDEO_COLOR_PRESETS[idx];
            lastSnap.kcalR = p[0]; lastSnap.kcalG = p[1]; lastSnap.kcalB = p[2];
            lastSnap.kcalSat = p[3]; lastSnap.kcalCont = p[4]; lastSnap.kcalVal = p[5];
            updateSegmentSelection(vidColorSegBtns, idx);
            applyKcalNow("Цветовой профиль видео: " + vcLabels[idx]);
        });

        LinearLayout.LayoutParams cplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cplp.bottomMargin = dp(this, 16);
        parent.addView(ctlPanel, cplp);

        // Browser 4K HW Eco Optimizer panel
        LinearLayout broPanel = surfacePanel(this);
        addPanelHeader(broPanel, "Браузер: 4K и экономия заряда");
        vidBrowserName   = addMetricRow(broPanel, "Браузер", "...");
        vidBrowserStatus = addMetricRow(broPanel, "Состояние флагов", "...");
        broPanel.addView(hairline(this, true));

        TextView broDesc = bodyText(this,
                "Включает zero-copy видео, GPU-растеризацию, снятие блокировки Adreno 640, HTTP/3 QUIC, " +
                "параллельную буферизацию и 60 Гц тик основного потока. Вкладки, история и аккаунт сохраняются.");
        broDesc.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));
        broPanel.addView(broDesc);

        broPanel.addView(hairline(this, true));

        LinearLayout broFoot = new LinearLayout(this);
        broFoot.setOrientation(isWideLayout ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        broFoot.setGravity(Gravity.END);
        broFoot.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));

        vidBroResetBtn = secondaryButton(this, "Сбросить флаги");
        vidBroResetBtn.setOnClickListener(v -> runBrowserVideoOpt(false));
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (isWideLayout) brlp.rightMargin = dp(this, 10);
        else brlp.bottomMargin = dp(this, 10);
        broFoot.addView(vidBroResetBtn, brlp);

        vidBroOptBtn = primaryButton(this, "Настроить браузер на 4K Эко");
        vidBroOptBtn.setOnClickListener(v -> runBrowserVideoOpt(true));
        broFoot.addView(vidBroOptBtn, new LinearLayout.LayoutParams(
                isWideLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        broPanel.addView(broFoot);
        parent.addView(broPanel);
    }

    private void toggleVideoEco(final boolean enable) {
        if (enable && !lastSnap.videoEcoActive) {
            int curHzMode = KernelBridge.inferRefreshMode(lastSnap.refreshMinHz, lastSnap.refreshPeakHz);
            KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_PRE_VIDEO_HZ, curHzMode).apply();
        }
        final int profileIdx = KernelBridge.prefs(this).getInt(KernelBridge.KEY_VIDEO_PROFILE, 0);
        final int hzMode = KernelBridge.prefs(this).getInt(KernelBridge.KEY_VIDEO_HZ_MODE, 0);
        ioExec.execute(() -> {
            boolean ok = KernelBridge.applyVideoEcoMode(MainActivity.this, enable, profileIdx, hzMode);
            mainHandler.post(() -> {
                showBanner(ok
                        ? (enable ? "Эко-режим видео 4K включён (60 Гц, DDR Авто, Venus HW)"
                                  : "Эко-режим видео выключен, полная мощность восстановлена")
                        : "Не удалось переключить Эко-режим видео", ok ? 0 : 2);
                refreshSnapshot(false);
            });
        });
    }

    private void runBrowserVideoOpt(final boolean enable) {
        final String pkg = lastSnap.detectedBrowserPkg;
        if (TextUtils.isEmpty(pkg)) {
            showBanner("Поддерживаемый Chromium-браузер не найден", 1);
            return;
        }
        if (vidBroOptBtn != null) { vidBroOptBtn.setEnabled(false); vidBroOptBtn.setAlpha(0.55f); }
        if (vidBroResetBtn != null) { vidBroResetBtn.setEnabled(false); vidBroResetBtn.setAlpha(0.55f); }
        ioExec.execute(() -> {
            boolean ok = KernelBridge.configureBrowserVideoOpt(MainActivity.this, pkg, enable);
            mainHandler.post(() -> {
                showBanner(ok
                        ? (enable ? "Браузер настроен на 4K Эко (перезапущен для применения)"
                                  : "Флаги браузера сброшены на стандартные")
                        : "Не удалось обновить конфигурацию браузера", ok ? 0 : 2);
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
        parent.addView(titleText(this, "Дисплей и питание"));

        TextView sub = bodyText(this,
                "Аппаратная калибровка цвета HWC/PCC в реальном времени, обход зарядки во время игр и автоприменение настроек.");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(this, 6);
        slp.bottomMargin = dp(this, 18);
        parent.addView(sub, slp);

        // KCAL Panel
        LinearLayout kcalPanel = surfacePanel(this);
        addPanelHeader(kcalPanel, "Калибровка цвета (HWC / KCAL)");

        kcalNotice = bodyText(this, "Для калибровки цвета требуется доступ root.");
        kcalNotice.setTextColor(STATE_WARN);
        kcalNotice.setPadding(dp(this, 18), dp(this, 10), dp(this, 18), dp(this, 4));
        kcalNotice.setVisibility(View.GONE);
        kcalPanel.addView(kcalNotice);

        kcalPresetBtns.clear();
        final String[] presetLabels = {"Стандарт", "Насыщенный", "Тёплый", "Холодный"};
        addSegmentedRow(kcalPanel, "Профили экрана", presetLabels, kcalPresetBtns, idx -> {
            int[] p = KCAL_PRESETS[idx];
            lastSnap.kcalR = p[0]; lastSnap.kcalG = p[1]; lastSnap.kcalB = p[2];
            lastSnap.kcalSat = p[3]; lastSnap.kcalCont = p[4]; lastSnap.kcalVal = p[5];
            updateSegmentSelection(kcalPresetBtns, idx);
            syncKcalSlidersFromSnap();
            applyKcalNow("Профиль экрана: " + presetLabels[idx]);
        });
        kcalPanel.addView(hairline(this, true));

        LinearLayout slidersWrap = new LinearLayout(this);
        slidersWrap.setOrientation(LinearLayout.VERTICAL);
        slidersWrap.setPadding(dp(this, 18), dp(this, 10), dp(this, 18), dp(this, 10));

        tvKcalR = new TextView(this); sbKcalR = addKcalSlider(slidersWrap, "Красный (R)", 100, 256, tvKcalR);
        tvKcalG = new TextView(this); sbKcalG = addKcalSlider(slidersWrap, "Зелёный (G)", 100, 256, tvKcalG);
        tvKcalB = new TextView(this); sbKcalB = addKcalSlider(slidersWrap, "Синий (B)", 100, 256, tvKcalB);
        tvKcalSat = new TextView(this); sbKcalSat = addKcalSlider(slidersWrap, "Насыщенность", 128, 355, tvKcalSat);
        tvKcalCont = new TextView(this); sbKcalCont = addKcalSlider(slidersWrap, "Контраст", 224, 320, tvKcalCont);
        tvKcalVal = new TextView(this); sbKcalVal = addKcalSlider(slidersWrap, "Яркость матрицы", 224, 320, tvKcalVal);
        kcalPanel.addView(slidersWrap);

        kcalPanel.addView(hairline(this, true));
        LinearLayout kFoot = new LinearLayout(this);
        kFoot.setOrientation(LinearLayout.HORIZONTAL);
        kFoot.setGravity(Gravity.END);
        kFoot.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));
        kcalResetBtn = secondaryButton(this, "Сбросить калибровку");
        kcalResetBtn.setOnClickListener(v -> {
            lastSnap.kcalR = 256; lastSnap.kcalG = 256; lastSnap.kcalB = 256;
            lastSnap.kcalSat = 255; lastSnap.kcalCont = 255; lastSnap.kcalVal = 255;
            updateSegmentSelection(kcalPresetBtns, 0);
            syncKcalSlidersFromSnap();
            applyKcalNow("Калибровка цвета сброшена");
        });
        kFoot.addView(kcalResetBtn);
        kcalPanel.addView(kFoot);

        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        klp.bottomMargin = dp(this, 16);
        parent.addView(kcalPanel, klp);

        // Power & Boot Panel
        LinearLayout pwrPanel = surfacePanel(this);
        addPanelHeader(pwrPanel, "Питание и автозапуск");

        tvBatPowerInfo = monoDataText(this, "Батарея: ...", 12.5f, INK_SECONDARY);
        tvBatPowerInfo.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 4));
        pwrPanel.addView(tvBatPowerInfo);

        swInputSuspend = addSwitchRow(pwrPanel, "Обход зарядки от адаптера",
                "Останавливает заряд батареи при работе от сети (input_suspend), снижая нагрев в долгих сессиях",
                checked -> {
                    int v = checked ? 1 : 0;
                    KernelBridge.prefs(this).edit().putInt(KernelBridge.KEY_INPUT_SUSPEND, v).apply();
                    lastSnap.inputSuspend = v;
                    ioExec.execute(() -> {
                        boolean ok = KernelBridge.writeSysfs(
                                "/sys/class/power_supply/battery/input_suspend", String.valueOf(v));
                        mainHandler.post(() -> showBanner(ok
                                ? (checked ? "Обход зарядки включён" : "Обычная зарядка восстановлена")
                                : "Не удалось изменить input_suspend", ok ? 0 : 2));
                    });
                });

        pwrPanel.addView(hairline(this, true));

        swBootApply = addSwitchRow(pwrPanel, "Применять при загрузке системы",
                "Восстанавливает ручной список игр, пороги DDR, AdrenoBoost и калибровку цвета после перезагрузки",
                checked -> {
                    KernelBridge.prefs(this).edit().putBoolean(KernelBridge.KEY_BOOT_APPLY, checked).apply();
                    showBanner(checked ? "Автоприменение при загрузке включено"
                            : "Автоприменение при загрузке отключено", 0);
                });

        pwrPanel.addView(hairline(this, true));

        LinearLayout pFoot = new LinearLayout(this);
        pFoot.setOrientation(LinearLayout.HORIZONTAL);
        pFoot.setGravity(Gravity.END);
        pFoot.setPadding(dp(this, 18), dp(this, 12), dp(this, 18), dp(this, 12));
        applyAllBtn = primaryButton(this, "Применить все настройки");
        applyAllBtn.setOnClickListener(v -> {
            applyAllBtn.setEnabled(false);
            applyAllBtn.setAlpha(0.55f);
            ioExec.execute(() -> {
                boolean ok = KernelBridge.applySavedConfig(MainActivity.this);
                mainHandler.post(() -> {
                    applyAllBtn.setEnabled(lastSnap.hasRoot);
                    applyAllBtn.setAlpha(lastSnap.hasRoot ? 1.0f : 0.42f);
                    showBanner(ok ? "Все сохранённые настройки применены"
                            : "Ошибка применения настроек", ok ? 0 : 2);
                    refreshSnapshot(false);
                });
            });
        });
        pFoot.addView(applyAllBtn);
        pwrPanel.addView(pFoot);

        parent.addView(pwrPanel);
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
                applyKcalNow("Калибровка цвета применена");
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
            mainHandler.post(() -> showBanner(ok ? okMsg : "Не удалось применить калибровку цвета", ok ? 0 : 2));
        });
    }

    // -------------------------------------------------------------------------
    // Kernel Actions & Snapshot Binding
    // -------------------------------------------------------------------------

    private void toggleKernelBool(final String node, final String prefKey, final boolean checked) {
        KernelBridge.prefs(this).edit().putBoolean(prefKey, checked).apply();
        ioExec.execute(() -> {
            boolean ok = KernelBridge.writeNabuNode(node, checked ? "1" : "0");
            mainHandler.post(() -> {
                if (!ok) showBanner("Не удалось обновить /sys/kernel/nabu_super/" + node, 2);
                refreshSnapshot(false);
            });
        });
    }

    private void triggerReclaim(final TextView btn) {
        final CharSequence orig = btn.getText();
        btn.setEnabled(false);
        btn.setAlpha(0.55f);
        btn.setText("Сжатие...");
        ioExec.execute(() -> {
            int count = KernelBridge.triggerReclaimNow();
            mainHandler.post(() -> {
                btn.setEnabled(true);
                btn.setAlpha(1.0f);
                btn.setText(orig);
                if (count >= 0) {
                    showBanner("Фоновые задачи сжаты в ZSTD: " + count + " процессов", 0);
                    refreshSnapshot(false);
                } else {
                    showBanner("Не удалось выполнить сжатие ZSTD (нужен root и ядро v2.0)", 2);
                }
            });
        });
    }

    private void refreshSnapshot(final boolean syncGameListFromKernel) {
        ioExec.execute(() -> {
            final KernelBridge.Snapshot s = KernelBridge.readSnapshot(MainActivity.this);
            mainHandler.post(() -> {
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
                        KernelBridge.saveConfigIfUninitialized(MainActivity.this, s);
                    }
                    if (bannerBox != null && bannerBox.getVisibility() == View.VISIBLE
                            && bannerText.getText().toString().contains("root")) {
                        bannerBox.setVisibility(View.GONE);
                    }
                } else if (!TextUtils.isEmpty(s.errorMessage)) {
                    showBanner(s.errorMessage, s.hasRoot ? 1 : 2);
                }
                applySnapshotToVisibleTab();
            });
        });
    }

    private void applySnapshotToVisibleTab() {
        KernelBridge.Snapshot s = lastSnap;
        boolean gaming = "GAME".equalsIgnoreCase(s.state);

        // Update chrome status
        if (railStatusSub != null) {
            if (!s.hasRoot) {
                railStatusSub.setText("нет root");
                railStatusSub.setTextColor(STATE_ERR);
            } else if (!s.hasV2Kernel) {
                railStatusSub.setText("ядро < v2.0");
                railStatusSub.setTextColor(STATE_WARN);
            } else {
                railStatusSub.setText(gaming ? "v2.0 · игра" : (s.enabled ? "v2.0 · активно" : "v2.0 · выкл"));
                railStatusSub.setTextColor(gaming ? ACCENT : (s.enabled ? STATE_OK : INK_MUTED));
            }
        }
        if (railFooterInfo != null) {
            String kShort = TextUtils.isEmpty(s.kernelRelease) ? "Xiaomi Pad 5 (nabu)" : s.kernelRelease;
            if (s.hasRoot) {
                String tempStr = s.boardTempMc > 0
                        ? String.format(Locale.US, "%.1f °C", s.boardTempMc / 1000.0)
                        : String.format(Locale.US, "%.1f °C", s.batTempDeciC / 10.0);
                railFooterInfo.setText(kShort + "\nПлата " + tempStr + " · Заряд " + s.batLevel + "%");
            } else {
                railFooterInfo.setText(kShort + "\nТребуется доступ su");
            }
        }
        if (topBarBadge != null) {
            topBarBadge.setText(!s.hasRoot ? "нет root" : (gaming ? "ИГРА" : (s.enabled ? "АВТО" : "ВЫКЛ")));
            topBarBadge.setTextColor(!s.hasRoot ? STATE_ERR : (gaming ? ACCENT : (s.enabled ? STATE_OK : INK_MUTED)));
        }

        suppressControlCallbacks = true;
        try {
            if (currentTab == TAB_OVERVIEW && ovStatePill != null) {
                boolean ready = s.hasRoot && s.hasV2Kernel;
                if (!ready) {
                    ovStatePill.setText(s.hasRoot ? "Ядро < v2.0" : "Ожидание root");
                    ovStatePill.setTextColor(INK_MUTED);
                    ovStatePill.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 99));
                } else if (gaming) {
                    ovStatePill.setText("Игровой режим активен");
                    ovStatePill.setTextColor(ACCENT);
                    ovStatePill.setBackground(roundRect(this, ACCENT_SUBTLE, ACCENT_BORDER, 99));
                } else if (s.enabled) {
                    ovStatePill.setText("Ожидание игры");
                    ovStatePill.setTextColor(STATE_OK);
                    ovStatePill.setBackground(roundRect(this, STATE_OK_BG, STATE_OK_BORDER, 99));
                } else {
                    ovStatePill.setText("Выключено");
                    ovStatePill.setTextColor(INK_MUTED);
                    ovStatePill.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 99));
                }

                if (gaming && !"none".equals(s.activePkg)) {
                    ovActivePkg.setText(s.activePkg);
                    ovActiveDetail.setText(String.format(Locale.US,
                            "PID %d · TOP_TID %d -> CPU 7 · GFX_TID %d -> CPU 6 · Boost %s",
                            s.activePid, s.topTid, s.gfxTid, s.boostActive ? "ВКЛ" : "лимит нагрева"));
                } else {
                    ovActivePkg.setText(s.enabled ? "Игровой режим в ожидании" : "Авто-режим остановлен");
                    ovActiveDetail.setText(
                            "Игры на Unity, UE, Godot, DXVK и из ручного списка переводятся на ядра 4-7 автоматически.");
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
                    ovAdreno.setText("Уровень " + s.adrenoBoost);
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
                    ovReclaimed.setText(s.reclaimedProcs + " проц.");
                    double bdC = s.boardTempMc > 0 ? s.boardTempMc / 1000.0 : s.batTempDeciC / 10.0;
                    ovBoard.setText(String.format(Locale.US, "%.1f °C / %d °C", bdC, s.maxBoardTempC));
                    String stLabel = translateBatStatus(s.batStatus);
                    ovBattery.setText(TextUtils.isEmpty(stLabel)
                            ? String.format(Locale.US, "%d%% · %.1f °C", s.batLevel, s.batTempDeciC / 10.0)
                            : String.format(Locale.US, "%d%% · %.1f °C · %s", s.batLevel, s.batTempDeciC / 10.0, stLabel));
                } else {
                    ovCpu0.setText(s.cpu0MHz > 0 ? (s.cpu0MHz + " / 1785 MHz") : "нужен root");
                    ovCpu4.setText(s.cpu4MHz > 0 ? (s.cpu4MHz + " / 2419 MHz") : "нужен root");
                    ovCpu7.setText(s.cpu7MHz > 0 ? (s.cpu7MHz + " / 2956 MHz") : "нужен root");
                    ovGpu.setText("нужен root");
                    ovAdreno.setText("нужен root");
                    ovBus.setText(s.hasV2Kernel ? ("порог " + s.ddrFloor + " MB/s") : "нужен root");
                    ovRam.setText(s.memTotalKb > 0 ? ((s.memAvailKb / 1024) + " / " + (s.memTotalKb / 1024) + " MB") : "нужен root");
                    ovZram.setText("zstd");
                    ovReclaimed.setText(s.hasV2Kernel ? (s.reclaimedProcs + " проц.") : "нужен root");
                    ovBoard.setText(s.boardTempMc > 0
                            ? String.format(Locale.US, "%.1f °C / %d °C", s.boardTempMc / 1000.0, s.maxBoardTempC)
                            : "нужен root");
                    ovBattery.setText("нужен root");
                }
                ovGamesCount.setText(selectedGames.size() + " в списке");
            } else if (currentTab == TAB_GAMES) {
                updateGamesFilterVisual();
            } else if (currentTab == TAB_TUNING && swEnabled != null) {
                boolean ready = s.hasRoot && s.hasV2Kernel;
                swEnabled.setChecked(s.enabled, false); swEnabled.setEnabled(ready);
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
                String hzLabel = hzMode == 0 ? "60 Гц" : (hzMode == 1 ? "Авто 60-120 Гц" : "120 Гц");

                if (!ready) {
                    vidStatePill.setText("Нужен root");
                    vidStatePill.setTextColor(INK_MUTED);
                    vidStatePill.setBackground(roundRect(this, BG_ELEVATED, BORDER_SUBTLE, 99));
                } else if (s.videoEcoActive) {
                    vidStatePill.setText("Эко 4K активен");
                    vidStatePill.setTextColor(STATE_OK);
                    vidStatePill.setBackground(roundRect(this, STATE_OK_BG, STATE_OK_BORDER, 99));
                } else {
                    vidStatePill.setText("Обычный режим");
                    vidStatePill.setTextColor(INK_SECONDARY);
                    vidStatePill.setBackground(roundRect(this, BG_SURFACE, BORDER_SUBTLE, 99));
                }

                swVideoEco.setChecked(s.videoEcoActive, false);
                swVideoEco.setEnabled(ready);

                if (ready) {
                    double watts = Math.abs((double) s.batCurrentUa * (double) s.batVoltageUv) / 1e12;
                    int ma = Math.abs(s.batCurrentUa) / 1000;
                    String pDir = s.batCurrentUa < 0 ? "Заряд +" : "";
                    vidWatts.setText(String.format(Locale.US, "%s%.2f Вт · %d мА", pDir, watts, ma));
                    vidPowerChip.setText(String.format(Locale.US, "%.1f Вт · %s", watts,
                            hzMode == 0 ? "60 Гц" : (hzMode == 1 ? "Авто" : "120 Гц")));
                    vidHzRow.setText(hzLabel);
                    vidVenusRow.setText(s.venusDdrCur > 0
                            ? ("активен · " + s.venusDdrCur + " MB/s")
                            : "ожидание · HW 4K60");
                    vidCpuCapRow.setText(s.cpu4ScaleMaxMHz + " / " + s.cpu7ScaleMaxMHz + " MHz");
                    vidGpuCapRow.setText(s.gpuMaxMHz + " MHz · Boost " + s.adrenoBoost);
                    vidDdrRow.setText(s.ddrCur + " MB/s (порог " + (s.ddrFloor == 0 ? "Авто" : String.valueOf(s.ddrFloor)) + ")");
                } else {
                    vidWatts.setText("нужен root");
                    vidPowerChip.setText("нет root");
                    vidHzRow.setText("нужен root");
                    vidVenusRow.setText("нужен root");
                    vidCpuCapRow.setText("нужен root");
                    vidGpuCapRow.setText("нужен root");
                    vidDdrRow.setText("нужен root");
                }

                updateSegmentSelection(vidHzSegBtns, hzMode);
                for (TextView b : vidHzSegBtns) { b.setEnabled(ready); b.setAlpha(a); }

                int profIdx = KernelBridge.prefs(this).getInt(KernelBridge.KEY_VIDEO_PROFILE, 0);
                updateSegmentSelection(vidProfSegBtns, clamp(profIdx, 0, 2));
                for (TextView b : vidProfSegBtns) { b.setEnabled(ready); b.setAlpha(a); }

                updateSegmentSelection(vidColorSegBtns, matchVideoColorPreset());
                for (TextView b : vidColorSegBtns) { b.setEnabled(ready); b.setAlpha(a); }

                boolean hasBro = ready && !TextUtils.isEmpty(s.detectedBrowserPkg);
                vidBrowserName.setText(hasBro ? s.detectedBrowserName : (ready ? "Не обнаружен" : "нужен root"));
                if (!ready) {
                    vidBrowserStatus.setText("нужен root");
                    vidBrowserStatus.setTextColor(INK_MUTED);
                } else if (!hasBro) {
                    vidBrowserStatus.setText("Chromium-браузер не найден");
                    vidBrowserStatus.setTextColor(INK_MUTED);
                } else if (s.browserVideoOptEnabled) {
                    vidBrowserStatus.setText("Оптимизирован · 7 флагов 4K HW");
                    vidBrowserStatus.setTextColor(STATE_OK);
                } else {
                    vidBrowserStatus.setText("По умолчанию");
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

                if (s.hasRoot) {
                    String stLabel = translateBatStatus(s.batStatus);
                    tvBatPowerInfo.setText(String.format(Locale.US,
                            "Заряд %d%% · Температура %.1f °C · %s",
                            s.batLevel, s.batTempDeciC / 10.0, stLabel));
                } else {
                    tvBatPowerInfo.setText("Для чтения телеметрии питания требуется доступ root");
                }
                swInputSuspend.setChecked(s.inputSuspend == 1, false);
                swInputSuspend.setEnabled(s.hasRoot);
                boolean bootOn = KernelBridge.prefs(this).getBoolean(KernelBridge.KEY_BOOT_APPLY, true);
                swBootApply.setChecked(bootOn, false);
            }
        } finally {
            suppressControlCallbacks = false;
        }
    }

    private static String translateBatStatus(String st) {
        if (st == null) return "неизвестно";
        switch (st) {
            case "Charging":     return "Зарядка";
            case "Discharging":  return "Разрядка";
            case "Not charging": return "Без зарядки";
            case "Full":         return "Заряжено";
            default:             return st;
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
