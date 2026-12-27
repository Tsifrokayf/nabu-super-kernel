package com.nabusuper.control;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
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

    public static final String DEFAULT_GAMES =
            "org.fouc.pcport,com.tinybuild.restory,com.tellusim.GravityMark";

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
        public String batStatus = "";
        public int inputSuspend = 0;
        public boolean hasKcal = false;
        public int kcalR = 256, kcalG = 256, kcalB = 256;
        public int kcalSat = 255, kcalCont = 255, kcalVal = 255;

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
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder("su", "-c", script);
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
    public static Snapshot readSnapshot() {
        Snapshot s = new Snapshot();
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
                "echo GPUCUR=$(cat /sys/class/kgsl/kgsl-3d0/gpuclk 2>/dev/null)\n" +
                "echo GPUMAX=$(cat /sys/class/kgsl/kgsl-3d0/max_gpuclk 2>/dev/null)\n" +
                "echo ABST=$(cat /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost 2>/dev/null)\n" +
                "echo DDRCUR=$(cat /sys/class/devfreq/soc:qcom,cpu-llcc-ddr-bw/cur_freq 2>/dev/null)\n" +
                "echo GPUBW=$(cat /sys/class/devfreq/soc:qcom,gpubw/cur_freq 2>/dev/null)\n" +
                "echo ZALGO=$(cat /sys/block/zram0/comp_algorithm 2>/dev/null)\n" +
                "echo ZSTAT=$(cat /sys/block/zram0/mm_stat 2>/dev/null)\n" +
                "echo MEMT=$(awk '/^MemTotal:/{print $2}' /proc/meminfo 2>/dev/null)\n" +
                "echo MEMA=$(awk '/^MemAvailable:/{print $2}' /proc/meminfo 2>/dev/null)\n" +
                "echo BATLVL=$(cat /sys/class/power_supply/battery/capacity 2>/dev/null)\n" +
                "echo BATTMP=$(cat /sys/class/power_supply/battery/temp 2>/dev/null)\n" +
                "echo BATST=$(cat /sys/class/power_supply/battery/status 2>/dev/null)\n" +
                "echo INPSUSP=$(cat /sys/class/power_supply/battery/input_suspend 2>/dev/null)\n" +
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
                case "GPUCUR":    s.gpuCurMHz = (int) (parseLong(v, 0) / 1000000L); break;
                case "GPUMAX":    s.gpuMaxMHz = (int) (parseLong(v, 0) / 1000000L); break;
                case "ABST":      s.adrenoBoost = parseInt(v, 2); break;
                case "DDRCUR":    s.ddrCur = parseInt(v, 0); break;
                case "GPUBW":     s.gpubwCur = parseInt(v, 0); break;
                case "ZALGO":     s.zramAlgo = extractActiveAlgo(v); break;
                case "ZSTAT":     parseZramStat(v, s); break;
                case "MEMT":      s.memTotalKb = parseLong(v, 0); break;
                case "MEMA":      s.memAvailKb = parseLong(v, 0); break;
                case "BATLVL":    s.batLevel = parseInt(v, 0); break;
                case "BATTMP":    s.batTempDeciC = parseInt(v, 0); break;
                case "BATST":     s.batStatus = v; break;
                case "INPSUSP":   s.inputSuspend = parseInt(v, 0); break;
                case "KCAL_OK":   s.hasKcal = "1".equals(v); break;
                case "KR":        s.kcalR = parseInt(v, 256); break;
                case "KG":        s.kcalG = parseInt(v, 256); break;
                case "KB":        s.kcalB = parseInt(v, 256); break;
                case "KS":        s.kcalSat = parseInt(v, 255); break;
                case "KC":        s.kcalCont = parseInt(v, 255); break;
                case "KV":        s.kcalVal = parseInt(v, 255); break;
            }
        }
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
        String cmd =
                "P=/sys/module/msm_drm/parameters\n" +
                "[ -f \"$P/kcal_red\" ] || exit 1\n" +
                "echo " + r + " > \"$P/kcal_red\"\n" +
                "echo " + g + " > \"$P/kcal_green\"\n" +
                "echo " + b + " > \"$P/kcal_blue\"\n" +
                "echo " + sat + " > \"$P/kcal_sat\"\n" +
                "echo " + cont + " > \"$P/kcal_cont\"\n" +
                "echo " + val + " > \"$P/kcal_val\"\n";
        return runSu(cmd).code == 0;
    }

    public static int triggerReclaimNow() {
        ExecResult r = runSu(
                "echo 1 > /sys/kernel/nabu_super/reclaim_now 2>/dev/null && " +
                "grep '^RECLAIMED=' /sys/kernel/nabu_super/status 2>/dev/null | cut -d= -f2");
        if (r.code != 0) return -1;
        return parseInt(r.out.trim(), 0);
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

    public static void saveConfigFromSnapshot(Context ctx, Snapshot s) {
        prefs(ctx).edit()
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
                "[ -f /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost ] && echo " + ab + " > /sys/class/kgsl/kgsl-3d0/devfreq/adrenoboost\n" +
                "if [ -f /sys/module/msm_drm/parameters/kcal_red ]; then\n" +
                "  echo " + kr + " > /sys/module/msm_drm/parameters/kcal_red\n" +
                "  echo " + kg + " > /sys/module/msm_drm/parameters/kcal_green\n" +
                "  echo " + kb + " > /sys/module/msm_drm/parameters/kcal_blue\n" +
                "  echo " + ks + " > /sys/module/msm_drm/parameters/kcal_sat\n" +
                "  echo " + kc + " > /sys/module/msm_drm/parameters/kcal_cont\n" +
                "  echo " + kv + " > /sys/module/msm_drm/parameters/kcal_val\n" +
                "fi\n" +
                "[ -f /sys/class/power_supply/battery/input_suspend ] && echo " + susp + " > /sys/class/power_supply/battery/input_suspend\n";
        return runSu(cmd).code == 0;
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
