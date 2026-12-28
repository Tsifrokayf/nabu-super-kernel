package com.nabusuper.control;

import android.content.Context;

import java.util.Locale;

/**
 * Lightweight runtime bilingual helper (Russian / English) with System Auto detection
 * and instant live switching without recreating the Activity.
 */
public final class I18n {

    public static final String KEY_APP_LANG = "app_lang_mode";
    public static final String MODE_AUTO = "auto";
    public static final String MODE_RU   = "ru";
    public static final String MODE_EN   = "en";

    private static volatile String currentMode = MODE_AUTO;
    private static volatile boolean english = false;

    private I18n() {}

    public static void init(Context ctx) {
        if (ctx != null) {
            currentMode = KernelBridge.prefs(ctx).getString(KEY_APP_LANG, MODE_AUTO);
        }
        recompute();
    }

    public static String getMode() {
        return currentMode;
    }

    public static int getModeIndex() {
        if (MODE_RU.equals(currentMode)) return 1;
        if (MODE_EN.equals(currentMode)) return 2;
        return 0;
    }

    public static void setMode(Context ctx, String mode) {
        if (!MODE_RU.equals(mode) && !MODE_EN.equals(mode)) {
            mode = MODE_AUTO;
        }
        currentMode = mode;
        if (ctx != null) {
            KernelBridge.prefs(ctx).edit().putString(KEY_APP_LANG, mode).apply();
        }
        recompute();
    }

    public static void setModeIndex(Context ctx, int idx) {
        if (idx == 1) setMode(ctx, MODE_RU);
        else if (idx == 2) setMode(ctx, MODE_EN);
        else setMode(ctx, MODE_AUTO);
    }

    public static boolean isEn() {
        return english;
    }

    public static void recompute() {
        if (MODE_EN.equals(currentMode)) {
            english = true;
        } else if (MODE_RU.equals(currentMode)) {
            english = false;
        } else {
            String lang = Locale.getDefault().getLanguage();
            english = !"ru".equalsIgnoreCase(lang);
        }
    }

    /** Returns English or Russian string based on active language. */
    public static String t(String ru, String en) {
        return english ? en : ru;
    }

    /** Formats English or Russian template with Locale.US numeric formatting. */
    public static String tf(String ruFmt, String enFmt, Object... args) {
        return String.format(Locale.US, english ? enFmt : ruFmt, args);
    }
}
