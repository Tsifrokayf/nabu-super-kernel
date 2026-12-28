package com.nabusuper.control;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Rooted sysfs & persistent preference bridge for NabuSuper v2.0 kernel engine.
 * Batches telemetry reads into a single su invocation for low latency and zero CPU overhead.
 */
public final class KernelBridge {

    private static final String PREFS = "nabu_super_prefs";

    public static final String KEY_BOOT_APPLY      = "boot_apply";
    public static final String KEY_ENABLED         = "gm_enabled";
    public static final String KEY_CORE_ISOLATION  = "gm_core_isolation";
    public static final String KEY_TOP_BOOST       = "gm_top_boost";
    public static final String KEY_BG_RECLAIM      = "gm_bg_reclaim";
    public static final String KEY_DDR_FLOOR       = "gm_ddr_floor";
    public static final String KEY_MAX_TEMP_C      = "gm_max_temp_c";
    public static final String KEY_ADRENOBOOST     = "adrenoboost";
    public static final String KEY_GAME_LIST       = "gm_game_list";
    public static final String KEY_VIDEO_LIST      = "gm_video_list";
    public static final String KEY_AUTO_ENGINES    = "gm_auto_detect_engines";
    public static final String KEY_ADAPTIVE_BOOST  = "gm_adaptive_boost";
    public static final String KEY_DEEP_SLEEP      = "gm_deep_sleep";
    public static final String KEY_KCAL_R          = "kcal_r";
    public static final String KEY_KCAL_G          = "kcal_g";
    public static final String KEY_KCAL_B          = "kcal_b";
    public static final String KEY_KCAL_SAT        = "kcal_sat";
    public static final String KEY_KCAL_CONT       = "kcal_cont";
    public static final String KEY_KCAL_VAL        = "kcal_val";
    public static final String KEY_INPUT_SUSPEND   = "input_suspend";
    public static final String KEY_VIDEO_ECO       = "video_eco_enabled";
    public static final String KEY_VIDEO_PROFILE   = "video_eco_profile";
    public static final String KEY_VIDEO_HZ_MODE   = "video_hz_mode";
    public static final String KEY_PRE_VIDEO_DDR   = "pre_video_ddr";
    public static final String KEY_PRE_VIDEO_AB    = "pre_video_ab";
    public static final String KEY_PRE_VIDEO_HZ    = "pre_video_hz";
    public static final String KEY_V3_MIGRATED     = "v3_migrated";
    public static final String KEY_CAL_ACTIVE      = "bat_cal_active";
    public static final String KEY_CAL_STAGE       = "bat_cal_stage";
    public static final String KEY_CAL_BASE_FULL   = "bat_cal_base_full";
    public static final String KEY_CAL_BASE_SOH    = "bat_cal_base_soh";
    public static final String KEY_CAL_START_MS    = "bat_cal_start_ms";

    public static final String DEFAULT_GAMES =
            "org.fouc.pcport,com.tinybuild.restory,com.tellusim.GravityMark";
    public static final String DEFAULT_VIDEOS =
            "com.yandex.browser.alpha,com.yandex.browser,com.google.android.youtube," +
            "app.revanced.android.youtube,org.videolan.vlc,com.mxtech.videoplayer.ad," +
            "xyz.anilabx.app,ru.kinopoisk";

    /** Verified Chromium 4K hardware-decode + zero-copy + 60Hz main-frame eco flags. */
    public static final String[] BROWSER_4K_ECO_FLAGS = {
            "ignore-gpu-blocklist",
            "enable-gpu-rasterization@1",
            "enable-zero-copy@1",
            "enable-quic@1",
            "enable-parallel-downloading@1",
            "throttle-main-thread-to-60hz@1",
            "smooth-scrolling@1"
    };

    private static final String[][] SUPPORTED_BROWSERS = {
            {"com.yandex.browser.alpha", "app_chromium/Local State", "Яндекс Браузер Alpha"},
            {"com.yandex.browser",       "app_chromium/Local State", "Яндекс Браузер"},
            {"com.android.chrome",       "app_chrome/Local State",   "Google Chrome"},
            {"com.brave.browser",        "app_chrome/Local State",   "Brave"},
            {"com.kiwibrowser.browser",  "app_chrome/Local State",   "Kiwi Browser"},
            {"com.vivaldi.browser",      "app_chrome/Local State",   "Vivaldi"}
    };

    private KernelBridge() {}

    public static final class Snapshot {
        public boolean hasRoot;
        public boolean hasV2Kernel;
        public boolean hasV3Kernel;
        public String kernelRelease = "";
        public String engineVersion = "";

        // /sys/kernel/nabu_super/status
        public String state = "NORMAL";
        public String activePkg = "none";
        public int activePid = 0;
        public int topTid = 0;
        public int gfxTid = 0;
        public boolean boostActive = false;
        public int reclaimedProcs = 0;
        public int boardTempMc = 0;
        public int cpuLoadPct = 0;
        public int gpuLoadPct = 0;
        public int activeBigCores = 0;
        public int activePrimeCores = 0;

        // Tunables
        public boolean enabled = true;
        public boolean autoDetectEngines = false;
        public boolean coreIsolation = true;
        public boolean topBoost = true;
        public boolean bgReclaim = true;
        public boolean adaptiveBoost = true;
        public boolean deepSleep = true;
        public boolean videoForce = false;
        public int videoProfile = 0;
        public int ddrFloor = 0;
        public int maxBoardTempC = 48;
        public int adrenoBoost = 2;
        public int liveAdrenoBoost = 0;
        public String gameListRaw = DEFAULT_GAMES;
        public String videoListRaw = DEFAULT_VIDEOS;

        // Hardware telemetry
        public int cpu0MHz = 0;
        public int cpu4MHz = 0;
        public int cpu7MHz = 0;
        public int cpu0MaxMHz = 1785;
        public int cpu4MaxMHz = 2419;
        public int cpu7MaxMHz = 2956;
        public int gpuCurMHz = 0;
        public int gpuMaxMHz = 0;
        public int ddrCur = 0;
        public int gpubwCur = 0;
        public String zramAlgo = "";
        public long zramOrigBytes = 0;
        public long zramComprBytes = 0;
        public long zramMemBytes = 0;
        public long memAvailKb = 0;
        public long memTotalKb = 0;

        // Battery & Display
        public int batLevel = 0;
        public int batTempDeciC = 0;
        public int batCurrentUa = 0;
        public int batVoltageUv = 0;
        public String batStatus = "";
        public String batHealth = "";
        public String batTech = "";
        public int batChargeFullUah = 0;
        public int batChargeDesignUah = 0;
        public int batSohPct = 0;
        public int batCycleCount = -1;
        public int batResistanceUohm = 0;
        public int batCapacityRaw = -1;
        public int batVoltageOcvUv = 0;
        public String batChargeType = "";
        public int batCurrentAvgUa = 0;
        public int batChargeCounterUah = 0;
        public int batChargerTempDeciC = 0;
        public int batChargeCtrlLimit = -1;
        public int batChargeCtrlLimitMax = 0;
        public int batConstChgCurrMaxUa = 0;
        public int batTimeToFullSec = 0;
        public int batTimeToEmptySec = 0;
        public int usbOnline = 0;
        public int usbVoltageUv = 0;
        public int usbInputCurrNowUa = 0;
        public int usbInputCurrSettledUa = 0;
        public int usbCurrMaxUa = 0;
        public int usbVoltMaxUv = 0;
        public int usbPdActive = 0;
        public int usbQuickChargeType = 0;
        public String usbRealType = "";
        public int cpChargingEnabled = 0;
        public int cpBusVoltRaw = 0;
        public int cpBusCurrRaw = 0;
        public int cpDieTempRaw = 0;
        public int screenBrightness = -1;
        public int inputSuspend = 0;
        public boolean hasKcal = false;
        public int kcalR = 256, kcalG = 256, kcalB = 256;
        public int kcalSat = 255, kcalCont = 255, kcalVal = 255;

        // Memory & UFS Storage Health
        public long swapTotalKb = 0;
        public long swapFreeKb = 0;
        public String ufsVendor = "";
        public String ufsModel = "";
        public String ufsRev = "";
        public int ufsLifeA = -1;
        public int ufsLifeB = -1;
        public int ufsEol = -1;
        public int ufsIoErr = -1;
        public long storageTotalKb = 0;
        public long storageAvailKb = 0;
        public long f2fsLifetimeWriteKb = -1;

        // Video & Browser 4K Eco telemetry
        public int cpu4ScaleMaxMHz = 2419;
        public int cpu7ScaleMaxMHz = 2956;
        public int venusDdrCur = 0;
        public int refreshMinHz = 120;
        public int refreshPeakHz = 120;
        public boolean videoEcoActive = false;
        public String detectedBrowserPkg = "";
        public String detectedBrowserName = "";
        public boolean browserVideoOptEnabled = false;

        public String errorMessage = "";
    }

    public static final class ExecResult {
        public final int code;
        public final String out;

        public ExecResult(int code, String out) {
            this.code = code;
            this.out = out;
        }
    }

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static ExecResult runSu(String script) {
        return runSuArgs(new String[]{"su", "-M", "-c", script}, 4);
    }

    public static ExecResult runSuLong(String script, int timeoutSec) {
        return runSuArgs(new String[]{"su", "-M", "-c", script}, timeoutSec);
    }

    private static ExecResult runSuArgs(String[] args, int timeoutSec) {
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(args);
            pb.redirectErrorStream(true);
            p = pb.start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            boolean finished = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                return new ExecResult(-2, "timeout");
            }
            return new ExecResult(p.exitValue(), sb.toString().trim());
        } catch (Throwable t) {
            return new ExecResult(-1, t.getMessage() != null ? t.getMessage() : "exec error");
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    /** Single-fork full telemetry + config snapshot. */
    public static Snapshot readSnapshot(Context ctx) {
        Snapshot s = new Snapshot();
        if (ctx != null) {
            SharedPreferences p = prefs(ctx);
            s.kcalR = p.getInt(KEY_KCAL_R, 256);
            s.kcalG = p.getInt(KEY_KCAL_G, 256);
            s.kcalB = p.getInt(KEY_KCAL_B, 256);
            s.kcalSat = p.getInt(KEY_KCAL_SAT, 255);
            s.kcalCont = p.getInt(KEY_KCAL_CONT, 255);
            s.kcalVal = p.getInt(KEY_KCAL_VAL, 255);
            try {
                float minHz = Settings.System.getFloat(ctx.getContentResolver(), "min_refresh_rate", 120f);
                float peakHz = Settings.System.getFloat(ctx.getContentResolver(), "peak_refresh_rate", 120f);
                s.refreshMinHz = Math.round(minHz);
                s.refreshPeakHz = Math.round(peakHz);
            } catch (Throwable ignored) {}
            try {
                s.screenBrightness = Settings.System.getInt(
                        ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, -1);
            } catch (Throwable ignored) {}
        }
        String cmd =
                "echo ROOT=1\n" +
                "echo KREL=$(uname -r)\n" +
                "if [ -d /sys/kernel/nabu_super ]; then\n" +
                "  echo HAS_V2=1\n" +
                "  echo ENGVER=$(cat /sys/kernel/nabu_super/version 2>/dev/null)\n" +
                "  cat /sys/kernel/nabu_super/status 2>/dev/null\n" +
                "  echo T_EN=$(cat /sys/kernel/nabu_super/enabled 2>/dev/null)\n" +
                "  echo T_ISO=$(cat /sys/kernel/nabu_super/core_isolation 2>/dev/null)\n" +
                "  echo T_BST=$(cat /sys/kernel/nabu_super/top_boost 2>/dev/null)\n" +
                "  echo T_REC=$(cat /sys/kernel/nabu_super/bg_reclaim 2>/dev/null)\n" +
                "  echo T_DDR=$(cat /sys/kernel/nabu_super/ddr_floor 2>/dev/null)\n" +
                "  echo T_TMP=$(cat /sys/kernel/nabu_super/max_board_temp_mc 2>/dev/null)\n" +
                "  echo T_GL=$(cat /sys/kernel/nabu_super/game_list 2>/dev/null)\n" +
                "  if [ -f /sys/kernel/nabu_super/video_list ]; then\n" +
                "    echo HAS_V3=1\n" +
                "    echo T_VL=$(cat /sys/kernel/nabu_super/video_list 2>/dev/null)\n" +
                "    echo T_AENG=$(cat /sys/kernel/nabu_super/auto_detect_engines 2>/dev/null)\n" +
                "    echo T_ADAPT=$(cat /sys/kernel/nabu_super/adaptive_boost 2>/dev/null)\n" +
                "    echo T_DSLP=$(cat /sys/kernel/nabu_super/deep_sleep 2>/dev/null)\n" +
                "    echo T_VFRC=$(cat /sys/kernel/nabu_super/video_force 2>/dev/null)\n" +
                "    echo T_VPRF=$(cat /sys/kernel/nabu_super/video_profile 2>/dev/null)\n" +
                "    echo T_GAB=$(cat /sys/kernel/nabu_super/game_adrenoboost 2>/dev/null)\n" +
                "  else\n" +
                "    echo HAS_V3=0\n" +
                "  fi\n" +
                "else\n" +
                "  echo HAS_V2=0\n" +
                "fi\n" +
                "echo CPU0=$(cat /sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq 2>/dev/null)\n" +
                "echo CPU4=$(cat /sys/devices/system/cpu/cpufreq/policy4/scaling_cur_freq 2>/dev/null)\n" +
                "echo CPU7=$(cat /sys/devices/system/cpu/cpufreq/policy7/scaling_cur_freq 2>/dev/null)\n" +
                "echo CPU0MAX=$(cat /sys/devices/system/cpu/cpufreq/policy0/cpuinfo_max_freq 2>/dev/null)\n" +
                "echo CPU4MAX=$(cat /sys/devices/system/cpu/cpufreq/policy4/cpuinfo_max_freq 2>/dev/null)\n" +
                "echo CPU7MAX=$(cat /sys/devices/system/cpu/cpufreq/policy7/cpuinfo_max_freq 2>/dev/null)\n" +
                "echo CPU4SMAX=$(cat /sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 2>/dev/null)\n" +
                "echo CPU7SMAX=$(cat /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq 2>/dev/null)\n" +
                "echo GPUCUR=$(cat /sys/class/kgsl/kgsl-3d0/gpuclk 2>/dev/null)\n" +
                "echo GPUMAX=$(cat /sys/class/kgsl/kgsl-3d0/max_gpuclk 2>/dev/null)\n" +
                "echo ABST=$(cat /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost 2>/dev/null)\n" +
                "echo DDRCUR=$(cat /sys/class/devfreq/soc:qcom,cpu-llcc-ddr-bw/cur_freq 2>/dev/null)\n" +
                "echo GPUBW=$(cat /sys/class/devfreq/soc:qcom,gpubw/cur_freq 2>/dev/null)\n" +
                "echo VENUSDDR=$(cat /sys/class/devfreq/aa00000.qcom,vidc:venus_bus_ddr/cur_freq 2>/dev/null)\n" +
                "echo \"ZALGO=$(cat /sys/block/zram0/comp_algorithm 2>/dev/null)\"\n" +
                "echo \"ZSTAT=$(cat /sys/block/zram0/mm_stat 2>/dev/null)\"\n" +
                "echo MEMT=$(awk '/^MemTotal:/{print $2}' /proc/meminfo 2>/dev/null)\n" +
                "echo MEMA=$(awk '/^MemAvailable:/{print $2}' /proc/meminfo 2>/dev/null)\n" +
                "echo SWAPT=$(awk '/^SwapTotal:/{print $2}' /proc/meminfo 2>/dev/null)\n" +
                "echo SWAPF=$(awk '/^SwapFree:/{print $2}' /proc/meminfo 2>/dev/null)\n" +
                "echo BATLVL=$(cat /sys/class/power_supply/battery/capacity 2>/dev/null)\n" +
                "echo BATTMP=$(cat /sys/class/power_supply/battery/temp 2>/dev/null)\n" +
                "echo BATCUR=$(cat /sys/class/power_supply/battery/current_now 2>/dev/null)\n" +
                "echo BATVLT=$(cat /sys/class/power_supply/battery/voltage_now 2>/dev/null)\n" +
                "echo BATST=$(cat /sys/class/power_supply/battery/status 2>/dev/null)\n" +
                "echo BATHLT=$(cat /sys/class/power_supply/battery/health 2>/dev/null)\n" +
                "echo BATTECH=$(cat /sys/class/power_supply/battery/technology 2>/dev/null)\n" +
                "BFULL=$(cat /sys/class/power_supply/battery/charge_full 2>/dev/null); [ -z \"$BFULL\" ] && BFULL=$(cat /sys/class/power_supply/bms/charge_full 2>/dev/null)\n" +
                "BDES=$(cat /sys/class/power_supply/battery/charge_full_design 2>/dev/null); [ -z \"$BDES\" ] && BDES=$(cat /sys/class/power_supply/bms/charge_full_design 2>/dev/null)\n" +
                "BCYC=$(cat /sys/class/power_supply/battery/cycle_count 2>/dev/null); [ -z \"$BCYC\" ] && BCYC=$(cat /sys/class/power_supply/bms/cycle_count 2>/dev/null)\n" +
                "echo BATFULL=$BFULL\n" +
                "echo BATDES=$BDES\n" +
                "echo BATCYC=$BCYC\n" +
                "echo BATSOH=$(cat /sys/class/power_supply/bms/soh 2>/dev/null)\n" +
                "echo BATRES=$(cat /sys/class/power_supply/bms/resistance 2>/dev/null)\n" +
                "echo BATRAW=$(cat /sys/class/power_supply/bms/capacity_raw 2>/dev/null)\n" +
                "echo BATOCV=$(cat /sys/class/power_supply/bms/voltage_ocv 2>/dev/null)\n" +
                "echo BATCHGT=$(cat /sys/class/power_supply/battery/charge_type 2>/dev/null)\n" +
                "echo BATCAVG=$(cat /sys/class/power_supply/bms/current_avg 2>/dev/null)\n" +
                "echo BATCCNT=$(cat /sys/class/power_supply/battery/charge_counter 2>/dev/null)\n" +
                "echo CHGTMP=$(cat /sys/class/power_supply/battery/charger_temp 2>/dev/null)\n" +
                "echo CHGLIM=$(cat /sys/class/power_supply/battery/charge_control_limit 2>/dev/null)\n" +
                "echo CHGLMAX=$(cat /sys/class/power_supply/battery/charge_control_limit_max 2>/dev/null)\n" +
                "echo CHGIMAX=$(cat /sys/class/power_supply/battery/constant_charge_current_max 2>/dev/null)\n" +
                "echo TTFNOW=$(cat /sys/class/power_supply/bms/time_to_full_now 2>/dev/null)\n" +
                "echo TTEAVG=$(cat /sys/class/power_supply/bms/time_to_empty_avg 2>/dev/null)\n" +
                "echo USBON=$(cat /sys/class/power_supply/usb/online 2>/dev/null)\n" +
                "echo USBV=$(cat /sys/class/power_supply/usb/voltage_now 2>/dev/null)\n" +
                "echo USBIN=$(cat /sys/class/power_supply/usb/input_current_now 2>/dev/null)\n" +
                "echo USBISET=$(cat /sys/class/power_supply/usb/input_current_settled 2>/dev/null)\n" +
                "UCM=$(cat /sys/class/power_supply/usb/pd_current_max 2>/dev/null); [ -z \"$UCM\" ] || [ \"$UCM\" -le 0 ] 2>/dev/null && UCM=$(cat /sys/class/power_supply/usb/current_max 2>/dev/null)\n" +
                "UVM=$(cat /sys/class/power_supply/usb/pd_voltage_max 2>/dev/null); [ -z \"$UVM\" ] || [ \"$UVM\" -le 0 ] 2>/dev/null && UVM=$(cat /sys/class/power_supply/usb/voltage_max 2>/dev/null)\n" +
                "echo USBCMAX=$UCM\n" +
                "echo USBVMAX=$UVM\n" +
                "echo USBPD=$(cat /sys/class/power_supply/usb/pd_active 2>/dev/null)\n" +
                "echo USBQC=$(cat /sys/class/power_supply/usb/quick_charge_type 2>/dev/null)\n" +
                "echo USBRTYPE=$(cat /sys/class/power_supply/usb/real_type 2>/dev/null)\n" +
                "if [ -d /sys/class/power_supply/bq2597x-standalone ]; then\n" +
                "  echo CPEN=$(cat /sys/class/power_supply/bq2597x-standalone/charging_enabled 2>/dev/null)\n" +
                "  echo CPBV=$(cat /sys/class/power_supply/bq2597x-standalone/ti_bus_voltage 2>/dev/null)\n" +
                "  echo CPBC=$(cat /sys/class/power_supply/bq2597x-standalone/ti_bus_current 2>/dev/null)\n" +
                "  echo CPDT=$(cat /sys/class/power_supply/bq2597x-standalone/ti_die_temperature 2>/dev/null)\n" +
                "fi\n" +
                "echo INPSUSP=$(cat /sys/class/power_supply/battery/input_suspend 2>/dev/null)\n" +
                "echo \"UFSVEND=$(cat /sys/block/sda/device/vendor 2>/dev/null | tr -d '\\n')\"\n" +
                "echo \"UFSMOD=$(cat /sys/block/sda/device/model 2>/dev/null | tr -d '\\n')\"\n" +
                "echo \"UFSREV=$(cat /sys/block/sda/device/rev 2>/dev/null | tr -d '\\n')\"\n" +
                "echo UFSERR=$(cat /sys/block/sda/device/ioerr_cnt 2>/dev/null)\n" +
                "UFS_HD=/sys/devices/platform/soc/1d84000.ufshc/health_descriptor\n" +
                "if [ -d \"$UFS_HD\" ]; then\n" +
                "  echo UFSLIFA=$(cat \"$UFS_HD/life_time_estimation_a\" 2>/dev/null)\n" +
                "  echo UFSLIFB=$(cat \"$UFS_HD/life_time_estimation_b\" 2>/dev/null)\n" +
                "  echo UFSEOL=$(cat \"$UFS_HD/eol_info\" 2>/dev/null)\n" +
                "fi\n" +
                "echo \"DFDATA=$(df -k /data 2>/dev/null | tail -n 1)\"\n" +
                "F2WR=$(cat /sys/fs/f2fs/dm-*/lifetime_write_kbytes /sys/fs/f2fs/sda*/lifetime_write_kbytes 2>/dev/null | head -n 1)\n" +
                "echo F2FSWR=$F2WR\n" +
                "BPATH=\"\"\n" +
                "if [ -f '/data/data/com.yandex.browser.alpha/app_chromium/Local State' ]; then\n" +
                "  BPKG=com.yandex.browser.alpha; BPATH='/data/data/com.yandex.browser.alpha/app_chromium/Local State'\n" +
                "elif [ -f '/data/data/com.yandex.browser/app_chromium/Local State' ]; then\n" +
                "  BPKG=com.yandex.browser; BPATH='/data/data/com.yandex.browser/app_chromium/Local State'\n" +
                "elif [ -f '/data/data/com.android.chrome/app_chrome/Local State' ]; then\n" +
                "  BPKG=com.android.chrome; BPATH='/data/data/com.android.chrome/app_chrome/Local State'\n" +
                "elif [ -f '/data/data/com.brave.browser/app_chrome/Local State' ]; then\n" +
                "  BPKG=com.brave.browser; BPATH='/data/data/com.brave.browser/app_chrome/Local State'\n" +
                "elif [ -f '/data/data/com.kiwibrowser.browser/app_chrome/Local State' ]; then\n" +
                "  BPKG=com.kiwibrowser.browser; BPATH='/data/data/com.kiwibrowser.browser/app_chrome/Local State'\n" +
                "elif [ -f '/data/data/com.vivaldi.browser/app_chrome/Local State' ]; then\n" +
                "  BPKG=com.vivaldi.browser; BPATH='/data/data/com.vivaldi.browser/app_chrome/Local State'\n" +
                "fi\n" +
                "if [ -n \"$BPATH\" ]; then\n" +
                "  echo BRO_PKG=$BPKG\n" +
                "  if grep -q 'enable-zero-copy@1' \"$BPATH\" 2>/dev/null && grep -q 'throttle-main-thread-to-60hz@1' \"$BPATH\" 2>/dev/null; then\n" +
                "    echo BRO_OPT=1\n" +
                "  else\n" +
                "    echo BRO_OPT=0\n" +
                "  fi\n" +
                "fi\n" +
                "if [ -f /sys/module/msm_drm/parameters/kcal_red ]; then\n" +
                "  echo KCAL_OK=1\n" +
                "  echo KR=$(cat /sys/module/msm_drm/parameters/kcal_red 2>/dev/null)\n" +
                "  echo KG=$(cat /sys/module/msm_drm/parameters/kcal_green 2>/dev/null)\n" +
                "  echo KB=$(cat /sys/module/msm_drm/parameters/kcal_blue 2>/dev/null)\n" +
                "  echo KS=$(cat /sys/module/msm_drm/parameters/kcal_sat 2>/dev/null)\n" +
                "  echo KC=$(cat /sys/module/msm_drm/parameters/kcal_cont 2>/dev/null)\n" +
                "  echo KV=$(cat /sys/module/msm_drm/parameters/kcal_val 2>/dev/null)\n" +
                "else\n" +
                "  echo KCAL_OK=0\n" +
                "fi\n";

        ExecResult res = runSu(cmd);
        if (res.code != 0 || !res.out.contains("ROOT=1")) {
            s.hasRoot = false;
            readPublicSysfsFallback(s);
            s.errorMessage = "Нет прав root (su) для записи настроек. Нажмите «Открыть KernelSU» и выдайте доступ NabuSuper.";
            return s;
        }
        s.hasRoot = true;

        String[] lines = res.out.split("\n");
        for (String line : lines) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq).trim();
            String v = line.substring(eq + 1).trim();
            switch (k) {
                case "KREL":      s.kernelRelease = v; break;
                case "HAS_V2":    s.hasV2Kernel = "1".equals(v); break;
                case "HAS_V3":    s.hasV3Kernel = "1".equals(v); break;
                case "ENGVER":    s.engineVersion = v; break;
                case "STATE":     s.state = v; break;
                case "PKG":       s.activePkg = v; break;
                case "PID":       s.activePid = parseInt(v, 0); break;
                case "TOP_TID":   s.topTid = parseInt(v, 0); break;
                case "GFX_TID":   s.gfxTid = parseInt(v, 0); break;
                case "BOOST":     s.boostActive = "1".equals(v); break;
                case "RECLAIMED": s.reclaimedProcs = parseInt(v, 0); break;
                case "BOARD_MC":  s.boardTempMc = parseInt(v, 0); break;
                case "CPU_LOAD":  s.cpuLoadPct = parseInt(v, 0); break;
                case "GPU_LOAD":  s.gpuLoadPct = parseInt(v, 0); break;
                case "ACTIVE_BIG":   s.activeBigCores = parseInt(v, 0); break;
                case "ACTIVE_PRIME": s.activePrimeCores = parseInt(v, 0); break;
                case "T_EN":      s.enabled = "1".equals(v); break;
                case "T_ISO":     s.coreIsolation = "1".equals(v); break;
                case "T_BST":     s.topBoost = "1".equals(v); break;
                case "T_REC":     s.bgReclaim = "1".equals(v); break;
                case "T_AENG":    s.autoDetectEngines = "1".equals(v); break;
                case "T_ADAPT":   s.adaptiveBoost = "1".equals(v); break;
                case "T_DSLP":    s.deepSleep = "1".equals(v); break;
                case "T_VFRC":    s.videoForce = "1".equals(v); break;
                case "T_VPRF":    s.videoProfile = parseInt(v, 0); break;
                case "T_GAB":     s.adrenoBoost = parseInt(v, 2); break;
                case "T_DDR":     s.ddrFloor = parseInt(v, 0); break;
                case "T_TMP":     s.maxBoardTempC = Math.max(38, Math.min(56, parseInt(v, 48000) / 1000)); break;
                case "T_GL":      s.gameListRaw = v; break;
                case "T_VL":      s.videoListRaw = v; break;
                case "CPU0":      s.cpu0MHz = parseInt(v, 0) / 1000; break;
                case "CPU4":      s.cpu4MHz = parseInt(v, 0) / 1000; break;
                case "CPU7":      s.cpu7MHz = parseInt(v, 0) / 1000; break;
                case "CPU0MAX":   if (parseInt(v, 0) > 0) s.cpu0MaxMHz = parseInt(v, 0) / 1000; break;
                case "CPU4MAX":   if (parseInt(v, 0) > 0) s.cpu4MaxMHz = parseInt(v, 0) / 1000; break;
                case "CPU7MAX":   if (parseInt(v, 0) > 0) s.cpu7MaxMHz = parseInt(v, 0) / 1000; break;
                case "CPU4SMAX":  if (parseInt(v, 0) > 0) s.cpu4ScaleMaxMHz = parseInt(v, 0) / 1000; break;
                case "CPU7SMAX":  if (parseInt(v, 0) > 0) s.cpu7ScaleMaxMHz = parseInt(v, 0) / 1000; break;
                case "GPUCUR":    s.gpuCurMHz = (int) (parseLong(v, 0) / 1000000L); break;
                case "GPUMAX":    s.gpuMaxMHz = (int) (parseLong(v, 0) / 1000000L); break;
                case "ABST":
                    s.liveAdrenoBoost = parseInt(v, 0);
                    if (!s.hasV3Kernel) s.adrenoBoost = s.liveAdrenoBoost;
                    break;
                case "DDRCUR":    s.ddrCur = parseInt(v, 0); break;
                case "GPUBW":     s.gpubwCur = parseInt(v, 0); break;
                case "VENUSDDR":  s.venusDdrCur = parseInt(v, 0); break;
                case "ZALGO":     s.zramAlgo = extractActiveAlgo(v); break;
                case "ZSTAT":     parseZramStat(v, s); break;
                case "MEMT":      s.memTotalKb = parseLong(v, 0); break;
                case "MEMA":      s.memAvailKb = parseLong(v, 0); break;
                case "SWAPT":     s.swapTotalKb = parseLong(v, 0); break;
                case "SWAPF":     s.swapFreeKb = parseLong(v, 0); break;
                case "BATLVL":    s.batLevel = parseInt(v, 0); break;
                case "BATTMP":    s.batTempDeciC = parseInt(v, 0); break;
                case "BATCUR":    s.batCurrentUa = parseInt(v, 0); break;
                case "BATVLT":    s.batVoltageUv = parseInt(v, 0); break;
                case "BATST":     s.batStatus = v; break;
                case "BATHLT":    s.batHealth = v; break;
                case "BATTECH":   s.batTech = v; break;
                case "BATFULL":   s.batChargeFullUah = parseInt(v, 0); break;
                case "BATDES":    s.batChargeDesignUah = parseInt(v, 0); break;
                case "BATCYC":    if (!v.isEmpty()) s.batCycleCount = parseInt(v, -1); break;
                case "BATSOH":    s.batSohPct = parseInt(v, 0); break;
                case "BATRES":    s.batResistanceUohm = parseInt(v, 0); break;
                case "BATRAW":    if (!v.isEmpty()) s.batCapacityRaw = parseInt(v, -1); break;
                case "BATOCV":    s.batVoltageOcvUv = parseInt(v, 0); break;
                case "BATCHGT":   s.batChargeType = v; break;
                case "BATCAVG":   s.batCurrentAvgUa = parseInt(v, 0); break;
                case "BATCCNT":   s.batChargeCounterUah = parseInt(v, 0); break;
                case "CHGTMP":    s.batChargerTempDeciC = parseInt(v, 0); break;
                case "CHGLIM":    if (!v.isEmpty()) s.batChargeCtrlLimit = parseInt(v, -1); break;
                case "CHGLMAX":   s.batChargeCtrlLimitMax = parseInt(v, 0); break;
                case "CHGIMAX":   s.batConstChgCurrMaxUa = parseInt(v, 0); break;
                case "TTFNOW":    s.batTimeToFullSec = parseInt(v, 0); break;
                case "TTEAVG":    s.batTimeToEmptySec = parseInt(v, 0); break;
                case "USBON":     s.usbOnline = parseInt(v, 0); break;
                case "USBV":      s.usbVoltageUv = parseInt(v, 0); break;
                case "USBIN":     s.usbInputCurrNowUa = parseInt(v, 0); break;
                case "USBISET":   s.usbInputCurrSettledUa = parseInt(v, 0); break;
                case "USBCMAX":   if (parseInt(v, 0) > 0) s.usbCurrMaxUa = parseInt(v, 0); break;
                case "USBVMAX":   if (parseInt(v, 0) > 0) s.usbVoltMaxUv = parseInt(v, 0); break;
                case "USBPD":     s.usbPdActive = parseInt(v, 0); break;
                case "USBQC":     s.usbQuickChargeType = parseInt(v, 0); break;
                case "USBRTYPE":  s.usbRealType = v; break;
                case "CPEN":      s.cpChargingEnabled = parseInt(v, 0); break;
                case "CPBV":      s.cpBusVoltRaw = parseInt(v, 0); break;
                case "CPBC":      s.cpBusCurrRaw = parseInt(v, 0); break;
                case "CPDT":      s.cpDieTempRaw = parseInt(v, 0); break;
                case "SCRBR":     if (!v.isEmpty() && !"null".equalsIgnoreCase(v)) s.screenBrightness = parseInt(v, -1); break;
                case "INPSUSP":   s.inputSuspend = parseInt(v, 0); break;
                case "UFSVEND":   s.ufsVendor = v.trim(); break;
                case "UFSMOD":    s.ufsModel = v.trim(); break;
                case "UFSREV":    s.ufsRev = v.trim(); break;
                case "UFSERR":    s.ufsIoErr = parseHexOrInt(v, -1); break;
                case "UFSLIFA":   s.ufsLifeA = parseHexOrInt(v, -1); break;
                case "UFSLIFB":   s.ufsLifeB = parseHexOrInt(v, -1); break;
                case "UFSEOL":    s.ufsEol = parseHexOrInt(v, -1); break;
                case "DFDATA":    parseDfLine(v, s); break;
                case "F2FSWR":    if (!v.isEmpty()) s.f2fsLifetimeWriteKb = parseLong(v, -1); break;
                case "MINHZ":     s.refreshMinHz = parseHz(v, 120); break;
                case "PEAKHZ":    s.refreshPeakHz = parseHz(v, 120); break;
                case "BRO_PKG":
                    s.detectedBrowserPkg = v;
                    s.detectedBrowserName = browserDisplayName(v);
                    break;
                case "BRO_OPT":   s.browserVideoOptEnabled = "1".equals(v); break;
                case "KCAL_OK":   s.hasKcal = true; break;
                case "KR":        s.kcalR = parseInt(v, s.kcalR); break;
                case "KG":        s.kcalG = parseInt(v, s.kcalG); break;
                case "KB":        s.kcalB = parseInt(v, s.kcalB); break;
                case "KS":        s.kcalSat = parseInt(v, s.kcalSat); break;
                case "KC":        s.kcalCont = parseInt(v, s.kcalCont); break;
                case "KV":        s.kcalVal = parseInt(v, s.kcalVal); break;
            }
        }
        s.videoEcoActive = s.hasV3Kernel
                ? ("VIDEO".equalsIgnoreCase(s.state) || s.videoForce)
                : (s.cpu7ScaleMaxMHz > 0 && s.cpu7ScaleMaxMHz <= 2100
                    && s.gpuMaxMHz > 0 && s.gpuMaxMHz <= 510 && s.ddrFloor == 0);
        if (!s.hasV2Kernel) {
            s.errorMessage = "Узел /sys/kernel/nabu_super не найден. Прошейте ядро NabuSuper v3.0.";
        }
        return s;
    }

    public static boolean writeSysfs(String path, String value) {
        String safeVal = value.replace("'", "");
        String safePath = path.replace("'", "");
        ExecResult r = runSu("printf '%s\\n' '" + safeVal + "' > '" + safePath + "'");
        return r.code == 0;
    }

    public static boolean writeNabuNode(String node, String value) {
        return writeSysfs("/sys/kernel/nabu_super/" + node, value);
    }

    public static boolean writeKcal(int r, int g, int b, int sat, int cont, int val) {
        String sfCmd;
        if (r == 256 && g == 256 && b == 256 && sat == 255 && cont == 255 && val == 255) {
            sfCmd = "service call SurfaceFlinger 1015 i32 0 >/dev/null 2>&1";
        } else {
            double kr = Math.max(0.2, Math.min(1.0, r / 256.0));
            double kg = Math.max(0.2, Math.min(1.0, g / 256.0));
            double kb = Math.max(0.2, Math.min(1.0, b / 256.0));
            double s  = Math.max(0.0, Math.min(2.0, 1.0 + (sat - 255) / 128.0));
            double c  = Math.max(0.4, Math.min(1.8, 1.0 + (cont - 255) / 128.0));
            double v  = Math.max(-0.35, Math.min(0.35, (val - 255) / 256.0));

            double lr = 0.2126, lg = 0.7152, lb = 0.0722;
            double invS = 1.0 - s;

            // Column-major 4x4 matrix for Android SurfaceFlinger 1015 (HWC SDM hardware PCC)
            double m0  = c * kr * (invS * lr + s);
            double m1  = c * kg * (invS * lr);
            double m2  = c * kb * (invS * lr);
            double m4  = c * kr * (invS * lg);
            double m5  = c * kg * (invS * lg + s);
            double m6  = c * kb * (invS * lg);
            double m8  = c * kr * (invS * lb);
            double m9  = c * kg * (invS * lb);
            double m10 = c * kb * (invS * lb + s);
            double m12 = (0.5 * (1.0 - c) + v) * kr;
            double m13 = (0.5 * (1.0 - c) + v) * kg;
            double m14 = (0.5 * (1.0 - c) + v) * kb;

            sfCmd = String.format(java.util.Locale.US,
                    "service call SurfaceFlinger 1015 i32 1 " +
                    "f %.4f f %.4f f %.4f f 0.0 " +
                    "f %.4f f %.4f f %.4f f 0.0 " +
                    "f %.4f f %.4f f %.4f f 0.0 " +
                    "f %.4f f %.4f f %.4f f 1.0 >/dev/null 2>&1",
                    m0, m1, m2, m4, m5, m6, m8, m9, m10, m12, m13, m14);
        }
        String cmd =
                sfCmd + "\n" +
                "SF_RC=$?\n" +
                "P=/sys/module/msm_drm/parameters\n" +
                "if [ -f \"$P/kcal_red\" ]; then\n" +
                "  echo " + r + " > \"$P/kcal_red\" 2>/dev/null || true\n" +
                "  echo " + g + " > \"$P/kcal_green\" 2>/dev/null || true\n" +
                "  echo " + b + " > \"$P/kcal_blue\" 2>/dev/null || true\n" +
                "  echo " + sat + " > \"$P/kcal_sat\" 2>/dev/null || true\n" +
                "  echo " + cont + " > \"$P/kcal_cont\" 2>/dev/null || true\n" +
                "  echo " + val + " > \"$P/kcal_val\" 2>/dev/null || true\n" +
                "fi\n" +
                "exit $SF_RC\n";
        return runSu(cmd).code == 0;
    }

    public static int triggerReclaimNow() {
        ExecResult r = runSu(
                "echo 1 > /sys/kernel/nabu_super/reclaim_now 2>/dev/null && " +
                "grep '^RECLAIMED=' /sys/kernel/nabu_super/status 2>/dev/null | cut -d= -f2");
        if (r.code != 0) return -1;
        return parseInt(r.out.trim(), 0);
    }

    /** Cleanly resets Android batterystats and ensures normal charging (input_suspend=0). */
    public static boolean resetBatteryStats(boolean ensureCharge) {
        String cmd =
                (ensureCharge
                        ? "[ -f /sys/class/power_supply/battery/input_suspend ] && echo 0 > /sys/class/power_supply/battery/input_suspend 2>/dev/null || true\n"
                        : "") +
                "dumpsys batterystats --reset >/dev/null 2>&1\n";
        return runSu(cmd).code == 0;
    }

    /** mode: 0 = 60 Hz, 1 = Adaptive 60-120 Hz, 2 = 120 Hz. */
    public static boolean setRefreshRateMode(int mode) {
        String minHz = (mode == 2) ? "120.0" : "60.0";
        String peakHz = (mode == 0) ? "60.0" : "120.0";
        String userHz = (mode == 0) ? "60" : "120";
        String cmd =
                "settings put system min_refresh_rate " + minHz + "\n" +
                "settings put system peak_refresh_rate " + peakHz + "\n" +
                "settings put system user_refresh_rate " + userHz + "\n" +
                "settings put secure miui_refresh_rate " + userHz + " 2>/dev/null || true\n" +
                "true\n";
        return runSu(cmd).code == 0;
    }

    public static int inferRefreshMode(int minHz, int peakHz) {
        if (peakHz <= 65) return 0;
        if (minHz <= 65) return 1;
        return 2;
    }

    /**
     * Video 4K Eco hardware profile: shifts decoding onto Qualcomm Venus VPU (4K60 VP9/HEVC HDR)
     * while capping idle/UI CPU & GPU rails, releasing DDR floor, and lowering refresh rate.
     * profileIdx: 0 = Eco 4K, 1 = Balanced 4K, 2 = Max Battery.
     */
    public static boolean applyVideoEcoMode(Context ctx, boolean enable, int profileIdx, int hzMode) {
        SharedPreferences p = prefs(ctx);
        p.edit()
                .putBoolean(KEY_VIDEO_ECO, enable)
                .putInt(KEY_VIDEO_PROFILE, profileIdx)
                .putInt(KEY_VIDEO_HZ_MODE, hzMode)
                .apply();
        int targetHz = enable ? hzMode : p.getInt(KEY_PRE_VIDEO_HZ, 1);
        String minHz = (targetHz == 2) ? "120.0" : "60.0";
        String peakHz = (targetHz == 0) ? "60.0" : "120.0";
        String userHz = (targetHz == 0) ? "60" : "120";
        String cmd =
                "if [ -f /sys/kernel/nabu_super/video_force ]; then\n" +
                "  echo " + profileIdx + " > /sys/kernel/nabu_super/video_profile\n" +
                "  echo " + (enable ? 1 : 0) + " > /sys/kernel/nabu_super/video_force\n" +
                "else\n" +
                (enable
                    ? ("  echo " + (profileIdx == 1 ? 1804800 : (profileIdx == 2 ? 1171200 : 1497600)) + " > /sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 2>/dev/null || true\n" +
                       "  echo " + (profileIdx == 1 ? 2016000 : (profileIdx == 2 ? 1286400 : 1612800)) + " > /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq 2>/dev/null || true\n" +
                       "  echo " + (profileIdx == 1 ? 499200000 : (profileIdx == 2 ? 257000000 : 345000000)) + " > /sys/class/kgsl/kgsl-3d0/max_gpuclk 2>/dev/null || true\n" +
                       "  [ -f /sys/kernel/nabu_super/ddr_floor ] && echo 0 > /sys/kernel/nabu_super/ddr_floor 2>/dev/null || true\n" +
                       "  [ -f /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost ] && echo 0 > /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost 2>/dev/null || true\n")
                    : ("  C4=$(cat /sys/devices/system/cpu/cpufreq/policy4/cpuinfo_max_freq 2>/dev/null); [ -n \"$C4\" ] && echo \"$C4\" > /sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 2>/dev/null || true\n" +
                       "  C7=$(cat /sys/devices/system/cpu/cpufreq/policy7/cpuinfo_max_freq 2>/dev/null); [ -n \"$C7\" ] && echo \"$C7\" > /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq 2>/dev/null || true\n" +
                       "  echo 692000000 > /sys/class/kgsl/kgsl-3d0/max_gpuclk 2>/dev/null || true\n")) +
                "fi\n" +
                "settings put system min_refresh_rate " + minHz + "\n" +
                "settings put system peak_refresh_rate " + peakHz + "\n" +
                "settings put system user_refresh_rate " + userHz + "\n" +
                "settings put secure miui_refresh_rate " + userHz + " 2>/dev/null || true\n" +
                "true\n";
        return runSu(cmd).code == 0;
    }

    /** Safely patches Chromium Local State enabled_labs_experiments for 4K HW Eco playback. */
    public static boolean configureBrowserVideoOpt(Context ctx, String pkg, boolean enable) {
        String relPath = browserLocalStateRel(pkg);
        if (relPath == null) return false;
        String target = "/data/data/" + pkg + "/" + relPath;
        String safeTarget = target.replace("'", "");
        String safePkg = pkg.replace("'", "");

        ExecResult read = runSu("cat '" + safeTarget + "'");
        if (read.code != 0 || read.out.isEmpty()) return false;

        try {
            JSONObject root = new JSONObject(read.out);
            JSONObject browser = root.optJSONObject("browser");
            if (browser == null) {
                browser = new JSONObject();
                root.put("browser", browser);
            }
            JSONArray cur = browser.optJSONArray("enabled_labs_experiments");
            Set<String> flags = new LinkedHashSet<>();
            if (cur != null) {
                for (int i = 0; i < cur.length(); i++) {
                    String item = cur.optString(i, "");
                    if (!item.isEmpty()) flags.add(item);
                }
            }
            List<String> managed = Arrays.asList(BROWSER_4K_ECO_FLAGS);
            if (enable) {
                flags.addAll(managed);
            } else {
                flags.removeAll(managed);
                flags.remove("enable-hardware-overlays@1");
                flags.remove("enable-command-line-on-non-rooted-devices@1");
            }
            JSONArray next = new JSONArray();
            for (String f : flags) next.put(f);
            browser.put("enabled_labs_experiments", next);

            File tmp = new File(ctx.getCacheDir(), "bro_local_state.tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
            String tmpPath = tmp.getAbsolutePath().replace("'", "");
            String applyCmd =
                    "am force-stop '" + safePkg + "' 2>/dev/null || true\n" +
                    "sleep 0.3\n" +
                    "OWN=$(stat -c '%u:%g' '" + safeTarget + "')\n" +
                    "cp '" + tmpPath + "' '" + safeTarget + "'\n" +
                    "chown \"$OWN\" '" + safeTarget + "'\n" +
                    "chmod 600 '" + safeTarget + "'\n" +
                    "restorecon '" + safeTarget + "' 2>/dev/null || true\n" +
                    "rm -f '" + tmpPath + "'\n";
            boolean ok = runSu(applyCmd).code == 0;
            tmp.delete();
            return ok;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String browserLocalStateRel(String pkg) {
        if (pkg == null) return null;
        for (String[] b : SUPPORTED_BROWSERS) {
            if (b[0].equals(pkg)) return b[1];
        }
        return null;
    }

    private static String browserDisplayName(String pkg) {
        if (pkg == null) return "";
        for (String[] b : SUPPORTED_BROWSERS) {
            if (b[0].equals(pkg)) return b[2];
        }
        return pkg;
    }

    private static int parseHz(String raw, int def) {
        if (raw == null) return def;
        String s = raw.trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)) return def;
        try { return Math.round(Float.parseFloat(s)); } catch (Throwable t) { return def; }
    }

    public static Set<String> parseGameList(String raw) {
        Set<String> set = new LinkedHashSet<>();
        if (raw == null) return set;
        for (String part : raw.split("[,\\s]+")) {
            String trimmed = part.trim();
            if (trimmed.length() > 2) {
                set.add(trimmed);
            }
        }
        return set;
    }

    public static String joinGameList(Set<String> pkgs) {
        StringBuilder sb = new StringBuilder();
        for (String p : pkgs) {
            if (p == null) continue;
            String clean = p.trim();
            if (clean.isEmpty()) continue;
            if (sb.length() + clean.length() + 1 >= 2000) break;
            if (sb.length() > 0) sb.append(',');
            sb.append(clean);
        }
        return sb.toString();
    }

    public static boolean isValidPackageName(String pkg) {
        if (pkg == null) return false;
        String s = pkg.trim();
        if (s.length() < 4 || s.length() > 120 || !s.contains(".")) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-';
            if (!ok) return false;
        }
        return !s.startsWith(".") && !s.endsWith(".") && !s.contains("..");
    }

    public static void saveConfigIfUninitialized(Context ctx, Snapshot s) {
        SharedPreferences p = prefs(ctx);
        if (s.hasV3Kernel && !p.getBoolean(KEY_V3_MIGRATED, false)) {
            SharedPreferences.Editor ed = p.edit()
                    .putBoolean(KEY_V3_MIGRATED, true)
                    .putInt(KEY_DDR_FLOOR, 0)
                    .putBoolean(KEY_AUTO_ENGINES, s.autoDetectEngines)
                    .putBoolean(KEY_ADAPTIVE_BOOST, s.adaptiveBoost)
                    .putBoolean(KEY_DEEP_SLEEP, s.deepSleep);
            if (!p.contains(KEY_VIDEO_LIST) && s.videoListRaw != null && !s.videoListRaw.isEmpty()) {
                ed.putString(KEY_VIDEO_LIST, s.videoListRaw);
            }
            ed.apply();
        }
        if (p.contains(KEY_DDR_FLOOR)) {
            if (!p.contains(KEY_GAME_LIST) && s.gameListRaw != null && !s.gameListRaw.isEmpty()) {
                p.edit().putString(KEY_GAME_LIST, s.gameListRaw).apply();
            }
            if (!p.contains(KEY_VIDEO_LIST) && s.videoListRaw != null && !s.videoListRaw.isEmpty()) {
                p.edit().putString(KEY_VIDEO_LIST, s.videoListRaw).apply();
            }
            return;
        }
        p.edit()
                .putBoolean(KEY_V3_MIGRATED, s.hasV3Kernel)
                .putBoolean(KEY_ENABLED, s.enabled)
                .putBoolean(KEY_AUTO_ENGINES, s.autoDetectEngines)
                .putBoolean(KEY_CORE_ISOLATION, s.coreIsolation)
                .putBoolean(KEY_TOP_BOOST, s.topBoost)
                .putBoolean(KEY_BG_RECLAIM, s.bgReclaim)
                .putBoolean(KEY_ADAPTIVE_BOOST, s.adaptiveBoost)
                .putBoolean(KEY_DEEP_SLEEP, s.deepSleep)
                .putInt(KEY_DDR_FLOOR, s.ddrFloor)
                .putInt(KEY_MAX_TEMP_C, s.maxBoardTempC)
                .putInt(KEY_ADRENOBOOST, s.adrenoBoost)
                .putString(KEY_GAME_LIST, s.gameListRaw)
                .putString(KEY_VIDEO_LIST, s.videoListRaw)
                .putInt(KEY_VIDEO_PROFILE, s.videoProfile)
                .putInt(KEY_KCAL_R, s.kcalR)
                .putInt(KEY_KCAL_G, s.kcalG)
                .putInt(KEY_KCAL_B, s.kcalB)
                .putInt(KEY_KCAL_SAT, s.kcalSat)
                .putInt(KEY_KCAL_CONT, s.kcalCont)
                .putInt(KEY_KCAL_VAL, s.kcalVal)
                .putInt(KEY_INPUT_SUSPEND, s.inputSuspend)
                .apply();
    }

    /** Applies all persisted settings in one atomic su call (used on boot and manual apply). */
    public static boolean applySavedConfig(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String games = p.getString(KEY_GAME_LIST, DEFAULT_GAMES).replace("'", "");
        String videos = p.getString(KEY_VIDEO_LIST, DEFAULT_VIDEOS).replace("'", "");
        int en = p.getBoolean(KEY_ENABLED, true) ? 1 : 0;
        int aeng = p.getBoolean(KEY_AUTO_ENGINES, false) ? 1 : 0;
        int iso = p.getBoolean(KEY_CORE_ISOLATION, true) ? 1 : 0;
        int bst = p.getBoolean(KEY_TOP_BOOST, true) ? 1 : 0;
        int rec = p.getBoolean(KEY_BG_RECLAIM, true) ? 1 : 0;
        int adapt = p.getBoolean(KEY_ADAPTIVE_BOOST, true) ? 1 : 0;
        int dslp = p.getBoolean(KEY_DEEP_SLEEP, true) ? 1 : 0;
        int ddr = p.getInt(KEY_DDR_FLOOR, 0);
        int tmp = p.getInt(KEY_MAX_TEMP_C, 48) * 1000;
        int ab = p.getInt(KEY_ADRENOBOOST, 2);
        int vp = p.getInt(KEY_VIDEO_PROFILE, 0);
        int vfrc = p.getBoolean(KEY_VIDEO_ECO, false) ? 1 : 0;
        int kr = p.getInt(KEY_KCAL_R, 256);
        int kg = p.getInt(KEY_KCAL_G, 256);
        int kb = p.getInt(KEY_KCAL_B, 256);
        int ks = p.getInt(KEY_KCAL_SAT, 255);
        int kc = p.getInt(KEY_KCAL_CONT, 255);
        int kv = p.getInt(KEY_KCAL_VAL, 255);
        int susp = p.getInt(KEY_INPUT_SUSPEND, 0);

        String cmd =
                "if [ -d /sys/kernel/nabu_super ]; then\n" +
                "  echo " + en + " > /sys/kernel/nabu_super/enabled\n" +
                "  echo " + iso + " > /sys/kernel/nabu_super/core_isolation\n" +
                "  echo " + bst + " > /sys/kernel/nabu_super/top_boost\n" +
                "  echo " + rec + " > /sys/kernel/nabu_super/bg_reclaim\n" +
                "  echo " + ddr + " > /sys/kernel/nabu_super/ddr_floor\n" +
                "  echo " + tmp + " > /sys/kernel/nabu_super/max_board_temp_mc\n" +
                "  printf '%s' '" + games + "' > /sys/kernel/nabu_super/game_list\n" +
                "  if [ -f /sys/kernel/nabu_super/video_list ]; then\n" +
                "    echo " + aeng + " > /sys/kernel/nabu_super/auto_detect_engines\n" +
                "    echo " + adapt + " > /sys/kernel/nabu_super/adaptive_boost\n" +
                "    echo " + dslp + " > /sys/kernel/nabu_super/deep_sleep\n" +
                "    echo " + vp + " > /sys/kernel/nabu_super/video_profile\n" +
                "    echo " + vfrc + " > /sys/kernel/nabu_super/video_force\n" +
                "    echo " + ab + " > /sys/kernel/nabu_super/game_adrenoboost\n" +
                "    printf '%s' '" + videos + "' > /sys/kernel/nabu_super/video_list\n" +
                "  elif [ -f /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost ]; then\n" +
                "    echo " + ab + " > /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost\n" +
                "  fi\n" +
                "fi\n" +
                "if [ -f /sys/class/power_supply/battery/input_suspend ]; then\n" +
                "  echo " + susp + " > /sys/class/power_supply/battery/input_suspend\n" +
                "fi\n" +
                "true\n";
        boolean ok = runSu(cmd).code == 0;
        boolean kcalOk = writeKcal(kr, kg, kb, ks, kc, kv);
        if (vfrc == 1) {
            setRefreshRateMode(p.getInt(KEY_VIDEO_HZ_MODE, 0));
        }
        return ok && kcalOk;
    }

    private static int parseInt(String v, int def) {
        try { return Integer.parseInt(v.trim()); } catch (Throwable t) { return def; }
    }

    private static int parseHexOrInt(String v, int def) {
        if (v == null) return def;
        String s = v.trim();
        if (s.isEmpty()) return def;
        try {
            if (s.startsWith("0x") || s.startsWith("0X")) {
                return Integer.parseInt(s.substring(2), 16);
            }
            return Integer.parseInt(s);
        } catch (Throwable t) {
            return def;
        }
    }

    private static void parseDfLine(String raw, Snapshot s) {
        if (raw == null) return;
        String[] parts = raw.trim().split("\\s+");
        if (parts.length >= 4) {
            s.storageTotalKb = parseLong(parts[1], 0);
            s.storageAvailKb = parseLong(parts[3], 0);
        }
    }

    private static long parseLong(String v, long def) {
        try { return Long.parseLong(v.trim()); } catch (Throwable t) { return def; }
    }

    private static String extractActiveAlgo(String raw) {
        int a = raw.indexOf('[');
        int b = raw.indexOf(']');
        if (a >= 0 && b > a) return raw.substring(a + 1, b);
        return raw.trim();
    }

    private static void parseZramStat(String raw, Snapshot s) {
        String[] parts = raw.trim().split("\\s+");
        if (parts.length >= 3) {
            s.zramOrigBytes = parseLong(parts[0], 0);
            s.zramComprBytes = parseLong(parts[1], 0);
            s.zramMemBytes = parseLong(parts[2], 0);
        }
    }

    private static String readFileQuiet(String path) {
        try (BufferedReader br = new BufferedReader(new java.io.FileReader(path))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
            return sb.toString().trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** Safe read-only fallback for world-readable kernel nodes before root is granted. */
    private static void readPublicSysfsFallback(Snapshot s) {
        String ver = readFileQuiet("/sys/kernel/nabu_super/version");
        if (!ver.isEmpty()) {
            s.hasV2Kernel = true;
            s.engineVersion = ver;
            String st = readFileQuiet("/sys/kernel/nabu_super/status");
            for (String line : st.split("\n")) {
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String k = line.substring(0, eq).trim();
                String v = line.substring(eq + 1).trim();
                switch (k) {
                    case "STATE":     s.state = v; break;
                    case "PKG":       s.activePkg = v; break;
                    case "PID":       s.activePid = parseInt(v, 0); break;
                    case "TOP_TID":   s.topTid = parseInt(v, 0); break;
                    case "GFX_TID":   s.gfxTid = parseInt(v, 0); break;
                    case "BOOST":     s.boostActive = "1".equals(v); break;
                    case "RECLAIMED": s.reclaimedProcs = parseInt(v, 0); break;
                    case "BOARD_MC":  s.boardTempMc = parseInt(v, 0); break;
                    case "DDR_FLOOR": s.ddrFloor = parseInt(v, 6881); break;
                }
            }
            s.enabled = "1".equals(readFileQuiet("/sys/kernel/nabu_super/enabled"));
            s.coreIsolation = "1".equals(readFileQuiet("/sys/kernel/nabu_super/core_isolation"));
            s.topBoost = "1".equals(readFileQuiet("/sys/kernel/nabu_super/top_boost"));
            s.bgReclaim = "1".equals(readFileQuiet("/sys/kernel/nabu_super/bg_reclaim"));
            s.maxBoardTempC = Math.max(38, Math.min(56,
                    parseInt(readFileQuiet("/sys/kernel/nabu_super/max_board_temp_mc"), 48000) / 1000));
            String gl = readFileQuiet("/sys/kernel/nabu_super/game_list");
            if (!gl.isEmpty()) s.gameListRaw = gl;
        }
        String krel = readFileQuiet("/proc/sys/kernel/osrelease");
        if (!krel.isEmpty()) s.kernelRelease = krel;
        s.cpu0MHz = parseInt(readFileQuiet("/sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq"), 0) / 1000;
        s.cpu4MHz = parseInt(readFileQuiet("/sys/devices/system/cpu/cpufreq/policy4/scaling_cur_freq"), 0) / 1000;
        s.cpu7MHz = parseInt(readFileQuiet("/sys/devices/system/cpu/cpufreq/policy7/scaling_cur_freq"), 0) / 1000;
        String mem = readFileQuiet("/proc/meminfo");
        for (String line : mem.split("\n")) {
            if (line.startsWith("MemTotal:")) {
                String[] p = line.trim().split("\\s+");
                if (p.length >= 2) s.memTotalKb = parseLong(p[1], 0);
            } else if (line.startsWith("MemAvailable:")) {
                String[] p = line.trim().split("\\s+");
                if (p.length >= 2) s.memAvailKb = parseLong(p[1], 0);
            }
        }
    }
}
