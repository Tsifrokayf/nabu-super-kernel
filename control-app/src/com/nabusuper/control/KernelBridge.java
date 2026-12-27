package com.nabusuper.control;

import android.content.Context;
import android.content.SharedPreferences;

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

    public static final String DEFAULT_GAMES =
            "org.fouc.pcport,com.tinybuild.restory,com.tellusim.GravityMark";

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
        public String kernelRelease = "";
        public String engineVersion = "";

        // /sys/kernel/nabu_super/status
        public String state = "IDLE";
        public String activePkg = "none";
        public int activePid = 0;
        public int topTid = 0;
        public int gfxTid = 0;
        public boolean boostActive = false;
        public int reclaimedProcs = 0;
        public int boardTempMc = 0;

        // Tunables
        public boolean enabled = true;
        public boolean coreIsolation = true;
        public boolean topBoost = true;
        public boolean bgReclaim = true;
        public int ddrFloor = 6881;
        public int maxBoardTempC = 48;
        public int adrenoBoost = 2;
        public String gameListRaw = DEFAULT_GAMES;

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
        public int inputSuspend = 0;
        public boolean hasKcal = false;
        public int kcalR = 256, kcalG = 256, kcalB = 256;
        public int kcalSat = 255, kcalCont = 255, kcalVal = 255;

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
        return runSuArgs(new String[]{"su", "-M", "-c", script});
    }

    private static ExecResult runSuArgs(String[] args) {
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
            boolean finished = p.waitFor(4, TimeUnit.SECONDS);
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
                "echo BATLVL=$(cat /sys/class/power_supply/battery/capacity 2>/dev/null)\n" +
                "echo BATTMP=$(cat /sys/class/power_supply/battery/temp 2>/dev/null)\n" +
                "echo BATCUR=$(cat /sys/class/power_supply/battery/current_now 2>/dev/null)\n" +
                "echo BATVLT=$(cat /sys/class/power_supply/battery/voltage_now 2>/dev/null)\n" +
                "echo BATST=$(cat /sys/class/power_supply/battery/status 2>/dev/null)\n" +
                "echo INPSUSP=$(cat /sys/class/power_supply/battery/input_suspend 2>/dev/null)\n" +
                "echo MINHZ=$(settings get system min_refresh_rate 2>/dev/null)\n" +
                "echo PEAKHZ=$(settings get system peak_refresh_rate 2>/dev/null)\n" +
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
                case "ENGVER":    s.engineVersion = v; break;
                case "STATE":     s.state = v; break;
                case "PKG":       s.activePkg = v; break;
                case "PID":       s.activePid = parseInt(v, 0); break;
                case "TOP_TID":   s.topTid = parseInt(v, 0); break;
                case "GFX_TID":   s.gfxTid = parseInt(v, 0); break;
                case "BOOST":     s.boostActive = "1".equals(v); break;
                case "RECLAIMED": s.reclaimedProcs = parseInt(v, 0); break;
                case "BOARD_MC":  s.boardTempMc = parseInt(v, 0); break;
                case "T_EN":      s.enabled = "1".equals(v); break;
                case "T_ISO":     s.coreIsolation = "1".equals(v); break;
                case "T_BST":     s.topBoost = "1".equals(v); break;
                case "T_REC":     s.bgReclaim = "1".equals(v); break;
                case "T_DDR":     s.ddrFloor = parseInt(v, 6881); break;
                case "T_TMP":     s.maxBoardTempC = Math.max(38, Math.min(56, parseInt(v, 48000) / 1000)); break;
                case "T_GL":      s.gameListRaw = v; break;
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
                case "ABST":      s.adrenoBoost = parseInt(v, 2); break;
                case "DDRCUR":    s.ddrCur = parseInt(v, 0); break;
                case "GPUBW":     s.gpubwCur = parseInt(v, 0); break;
                case "VENUSDDR":  s.venusDdrCur = parseInt(v, 0); break;
                case "ZALGO":     s.zramAlgo = extractActiveAlgo(v); break;
                case "ZSTAT":     parseZramStat(v, s); break;
                case "MEMT":      s.memTotalKb = parseLong(v, 0); break;
                case "MEMA":      s.memAvailKb = parseLong(v, 0); break;
                case "BATLVL":    s.batLevel = parseInt(v, 0); break;
                case "BATTMP":    s.batTempDeciC = parseInt(v, 0); break;
                case "BATCUR":    s.batCurrentUa = parseInt(v, 0); break;
                case "BATVLT":    s.batVoltageUv = parseInt(v, 0); break;
                case "BATST":     s.batStatus = v; break;
                case "INPSUSP":   s.inputSuspend = parseInt(v, 0); break;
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
        s.videoEcoActive = s.cpu7ScaleMaxMHz > 0 && s.cpu7ScaleMaxMHz <= 2100
                && s.gpuMaxMHz > 0 && s.gpuMaxMHz <= 510 && s.ddrFloor == 0;
        if (!s.hasV2Kernel) {
            s.errorMessage = "Узел /sys/kernel/nabu_super не найден. Прошейте ядро NabuSuper v2.0.";
        }
        return s;
    }

    public static boolean writeSysfs(String path, String value) {
        String safeVal = value.replace("'", "");
        String safePath = path.replace("'", "");
        ExecResult r = runSu("printf '%s' '" + safeVal + "' > '" + safePath + "'");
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
        if (enable) {
            if (!p.getBoolean(KEY_VIDEO_ECO, false)) {
                int curDdr = p.getInt(KEY_DDR_FLOOR, 6881);
                int curAb = p.getInt(KEY_ADRENOBOOST, 2);
                if (curDdr > 0) p.edit().putInt(KEY_PRE_VIDEO_DDR, curDdr).apply();
                p.edit().putInt(KEY_PRE_VIDEO_AB, curAb).apply();
            }
            int cpu4Max, cpu7Max, gpuMax;
            if (profileIdx == 1) {
                cpu4Max = 1804800; cpu7Max = 2016000; gpuMax = 499200000;
            } else if (profileIdx == 2) {
                cpu4Max = 1171200; cpu7Max = 1286400; gpuMax = 257000000;
            } else {
                cpu4Max = 1497600; cpu7Max = 1612800; gpuMax = 345000000;
            }
            p.edit()
                    .putBoolean(KEY_VIDEO_ECO, true)
                    .putInt(KEY_VIDEO_PROFILE, profileIdx)
                    .putInt(KEY_VIDEO_HZ_MODE, hzMode)
                    .apply();
            String cmd =
                    "echo " + cpu4Max + " > /sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 2>/dev/null || true\n" +
                    "echo " + cpu7Max + " > /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq 2>/dev/null || true\n" +
                    "echo " + gpuMax + " > /sys/class/kgsl/kgsl-3d0/max_gpuclk 2>/dev/null || true\n" +
                    "[ -f /sys/kernel/nabu_super/ddr_floor ] && echo 0 > /sys/kernel/nabu_super/ddr_floor 2>/dev/null || true\n" +
                    "[ -f /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost ] && echo 0 > /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost 2>/dev/null || true\n" +
                    "true\n";
            boolean ok = runSu(cmd).code == 0;
            boolean hzOk = setRefreshRateMode(hzMode);
            return ok && hzOk;
        } else {
            int restoreDdr = p.getInt(KEY_PRE_VIDEO_DDR, p.getInt(KEY_DDR_FLOOR, 6881));
            if (restoreDdr == 0) restoreDdr = 6881;
            int restoreAb = p.getInt(KEY_PRE_VIDEO_AB, 2);
            int restoreHz = p.getInt(KEY_PRE_VIDEO_HZ, 2);
            p.edit()
                    .putBoolean(KEY_VIDEO_ECO, false)
                    .putInt(KEY_DDR_FLOOR, restoreDdr)
                    .putInt(KEY_ADRENOBOOST, restoreAb)
                    .apply();
            String cmd =
                    "C4=$(cat /sys/devices/system/cpu/cpufreq/policy4/cpuinfo_max_freq 2>/dev/null); [ -n \"$C4\" ] && echo \"$C4\" > /sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 2>/dev/null || true\n" +
                    "C7=$(cat /sys/devices/system/cpu/cpufreq/policy7/cpuinfo_max_freq 2>/dev/null); [ -n \"$C7\" ] && echo \"$C7\" > /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq 2>/dev/null || true\n" +
                    "echo 692000000 > /sys/class/kgsl/kgsl-3d0/max_gpuclk 2>/dev/null || true\n" +
                    "[ -f /sys/kernel/nabu_super/ddr_floor ] && echo " + restoreDdr + " > /sys/kernel/nabu_super/ddr_floor 2>/dev/null || true\n" +
                    "[ -f /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost ] && echo " + restoreAb + " > /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost 2>/dev/null || true\n" +
                    "true\n";
            boolean ok = runSu(cmd).code == 0;
            boolean hzOk = setRefreshRateMode(restoreHz);
            return ok && hzOk;
        }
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
        if (p.contains(KEY_DDR_FLOOR)) {
            if (!p.contains(KEY_GAME_LIST) && s.gameListRaw != null && !s.gameListRaw.isEmpty()) {
                p.edit().putString(KEY_GAME_LIST, s.gameListRaw).apply();
            }
            return;
        }
        p.edit()
                .putBoolean(KEY_ENABLED, s.enabled)
                .putBoolean(KEY_CORE_ISOLATION, s.coreIsolation)
                .putBoolean(KEY_TOP_BOOST, s.topBoost)
                .putBoolean(KEY_BG_RECLAIM, s.bgReclaim)
                .putInt(KEY_DDR_FLOOR, s.ddrFloor)
                .putInt(KEY_MAX_TEMP_C, s.maxBoardTempC)
                .putInt(KEY_ADRENOBOOST, s.adrenoBoost)
                .putString(KEY_GAME_LIST, s.gameListRaw)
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
        int en = p.getBoolean(KEY_ENABLED, true) ? 1 : 0;
        int iso = p.getBoolean(KEY_CORE_ISOLATION, true) ? 1 : 0;
        int bst = p.getBoolean(KEY_TOP_BOOST, true) ? 1 : 0;
        int rec = p.getBoolean(KEY_BG_RECLAIM, true) ? 1 : 0;
        int ddr = p.getInt(KEY_DDR_FLOOR, 6881);
        int tmp = p.getInt(KEY_MAX_TEMP_C, 48) * 1000;
        int ab = p.getInt(KEY_ADRENOBOOST, 2);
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
                "fi\n" +
                "if [ -f /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost ]; then\n" +
                "  echo " + ab + " > /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost\n" +
                "fi\n" +
                "if [ -f /sys/class/power_supply/battery/input_suspend ]; then\n" +
                "  echo " + susp + " > /sys/class/power_supply/battery/input_suspend\n" +
                "fi\n" +
                "true\n";
        boolean ok = runSu(cmd).code == 0;
        boolean kcalOk = writeKcal(kr, kg, kb, ks, kc, kv);
        if (p.getBoolean(KEY_VIDEO_ECO, false)) {
            int vp = p.getInt(KEY_VIDEO_PROFILE, 0);
            int vhz = p.getInt(KEY_VIDEO_HZ_MODE, 0);
            ok = ok && applyVideoEcoMode(ctx, true, vp, vhz);
        }
        return ok && kcalOk;
    }

    private static int parseInt(String v, int def) {
        try { return Integer.parseInt(v.trim()); } catch (Throwable t) { return def; }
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
