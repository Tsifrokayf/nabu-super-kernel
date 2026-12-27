package com.nabusuper.control;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * Unified Operate-mode design tokens & component primitives for NabuSuper Control.
 * Palette: cool obsidian neutrals + single warm hardware amber accent.
 * Radius scale: 12dp panels, 8dp controls, 999dp pills/switches.
 */
public final class DesignTokens {

    private DesignTokens() {}

    // Neutral surface hierarchy (off-black obsidian, tinted cool slate)
    public static final int BG_CANVAS        = 0xFF0D1014;
    public static final int BG_RAIL          = 0xFF12161C;
    public static final int BG_SURFACE       = 0xFF171C24;
    public static final int BG_ELEVATED      = 0xFF1E2530;
    public static final int BG_PRESSED       = 0xFF252E3C;

    // Hairline borders
    public static final int BORDER_SUBTLE    = 0xFF262F3D;
    public static final int BORDER_STRONG    = 0xFF39465A;

    // Typography ink ramp (all >= 4.5:1 on BG_SURFACE #171C24)
    public static final int INK_PRIMARY      = 0xFFEEF1F6; // ~15.4:1
    public static final int INK_SECONDARY    = 0xFFA6B2C2; // ~8.0:1
    public static final int INK_MUTED        = 0xFF8895A8; // ~5.6:1 (WCAG AA compliant)

    // Single locked hardware accent (warm amber, saturation restrained)
    public static final int ACCENT           = 0xFFE87A24;
    public static final int ACCENT_INK       = 0xFF140D07; // ~7.3:1 on ACCENT
    public static final int ACCENT_SUBTLE    = 0xFF291C12;
    public static final int ACCENT_BORDER    = 0xFF6B3B16;
    public static final int ACCENT_RIPPLE    = 0x33E87A24;

    // Semantic state palette
    public static final int STATE_OK         = 0xFF38B27A;
    public static final int STATE_OK_BG      = 0xFF12271E;
    public static final int STATE_OK_BORDER  = 0xFF21543C;

    public static final int STATE_WARN       = 0xFFD99B26;
    public static final int STATE_WARN_BG    = 0xFF292112;
    public static final int STATE_WARN_BORDER= 0xFF634B19;

    public static final int STATE_ERR        = 0xFFE05A5A;
    public static final int STATE_ERR_BG     = 0xFF2B1517;
    public static final int STATE_ERR_BORDER = 0xFF6B282B;

    // Radii & spacing tokens (dp)
    public static final int RADIUS_PANEL_DP   = 12;
    public static final int RADIUS_CONTROL_DP = 8;

    // Motion tokens (exponential ease-out, responsive < 250ms)
    public static final Interpolator EASE_OUT = new PathInterpolator(0.23f, 1.0f, 0.32f, 1.0f);
    public static final int MOTION_PRESS_MS   = 90;
    public static final int MOTION_STATE_MS   = 180;

    // Typeface presets
    public static final Typeface SANS_REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    public static final Typeface SANS_MEDIUM  = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static final Typeface SANS_BOLD    = Typeface.create("sans-serif", Typeface.BOLD);
    public static final Typeface MONO_DATA    = Typeface.MONOSPACE;

    public static int dp(Context ctx, int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }

    public static float dpf(Context ctx, float dp) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics());
    }

    public static boolean isReducedMotion(Context ctx) {
        try {
            float scale = Settings.Global.getFloat(
                    ctx.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            return scale == 0f;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static GradientDrawable roundRect(Context ctx, int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dpf(ctx, radiusDp));
        d.setColor(fillColor);
        if (strokeColor != 0) {
            d.setStroke(dp(ctx, 1), strokeColor);
        }
        return d;
    }

    public static Drawable rippleSurface(Context ctx, int fillColor, int strokeColor, int rippleColor, int radiusDp) {
        GradientDrawable bg = roundRect(ctx, fillColor, strokeColor, radiusDp);
        GradientDrawable mask = roundRect(ctx, Color.WHITE, 0, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), bg, mask);
    }

    public static View hairline(Context ctx, boolean horizontal) {
        View v = new View(ctx);
        v.setBackgroundColor(BORDER_SUBTLE);
        LinearLayout.LayoutParams lp = horizontal
                ? new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 1))
                : new LinearLayout.LayoutParams(dp(ctx, 1), LinearLayout.LayoutParams.MATCH_PARENT);
        v.setLayoutParams(lp);
        return v;
    }

    /** Instant tactile pointer-down press feedback (Apple directness + Emil scale(0.975)). */
    public static void attachTactilePress(final View v) {
        v.setOnTouchListener((view, event) -> {
            if (!view.isEnabled()) return false;
            int action = event.getActionMasked();
            if (isReducedMotion(view.getContext())) return false;
            if (action == MotionEvent.ACTION_DOWN) {
                view.animate().cancel();
                view.animate()
                        .scaleX(0.975f)
                        .scaleY(0.975f)
                        .setDuration(MOTION_PRESS_MS)
                        .setInterpolator(EASE_OUT)
                        .start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                view.animate().cancel();
                view.animate()
                        .scaleX(1.0f)
                        .scaleY(1.0f)
                        .setDuration(MOTION_STATE_MS)
                        .setInterpolator(EASE_OUT)
                        .start();
            }
            return false;
        });
    }

    public static TextView titleText(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(INK_PRIMARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        tv.setTypeface(SANS_BOLD);
        tv.setLetterSpacing(-0.02f);
        return tv;
    }

    public static TextView sectionHeading(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(INK_PRIMARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(SANS_MEDIUM);
        tv.setLetterSpacing(-0.01f);
        return tv;
    }

    public static TextView bodyText(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(INK_SECONDARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(SANS_REGULAR);
        tv.setLineSpacing(dpf(ctx, 2), 1.0f);
        return tv;
    }

    public static TextView monoDataText(Context ctx, String text, float sp, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(MONO_DATA);
        tv.setFontFeatureSettings("tnum");
        return tv;
    }

    public static TextView primaryButton(Context ctx, String label) {
        TextView btn = new TextView(ctx);
        btn.setText(label);
        btn.setTextColor(ACCENT_INK);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setTypeface(SANS_MEDIUM);
        btn.setGravity(Gravity.CENTER);
        btn.setMinHeight(dp(ctx, 44));
        btn.setPadding(dp(ctx, 18), dp(ctx, 10), dp(ctx, 18), dp(ctx, 10));
        btn.setBackground(rippleSurface(ctx, ACCENT, 0, 0x33000000, RADIUS_CONTROL_DP));
        btn.setClickable(true);
        btn.setFocusable(true);
        attachTactilePress(btn);
        return btn;
    }

    public static TextView secondaryButton(Context ctx, String label) {
        TextView btn = new TextView(ctx);
        btn.setText(label);
        btn.setTextColor(INK_PRIMARY);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setTypeface(SANS_MEDIUM);
        btn.setGravity(Gravity.CENTER);
        btn.setMinHeight(dp(ctx, 44));
        btn.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10));
        btn.setBackground(rippleSurface(ctx, BG_ELEVATED, BORDER_STRONG, ACCENT_RIPPLE, RADIUS_CONTROL_DP));
        btn.setClickable(true);
        btn.setFocusable(true);
        attachTactilePress(btn);
        return btn;
    }

    public static LinearLayout surfacePanel(Context ctx) {
        LinearLayout panel = new LinearLayout(ctx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundRect(ctx, BG_SURFACE, BORDER_SUBTLE, RADIUS_PANEL_DP));
        return panel;
    }

    public static void styleSeekBar(Context ctx, SeekBar sb) {
        sb.setSplitTrack(false);
        int trackH = dp(ctx, 6);
        GradientDrawable trackBg = roundRect(ctx, BG_ELEVATED, BORDER_SUBTLE, 99);
        GradientDrawable trackFill = roundRect(ctx, ACCENT, 0, 99);

        android.graphics.drawable.ClipDrawable progressClip =
                new android.graphics.drawable.ClipDrawable(trackFill, Gravity.START,
                        android.graphics.drawable.ClipDrawable.HORIZONTAL);
        LayerDrawable layers = new LayerDrawable(new Drawable[]{trackBg, progressClip});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        layers.setLayerHeight(0, trackH);
        layers.setLayerHeight(1, trackH);
        layers.setLayerGravity(0, Gravity.CENTER_VERTICAL | Gravity.FILL_HORIZONTAL);
        layers.setLayerGravity(1, Gravity.CENTER_VERTICAL | Gravity.FILL_HORIZONTAL);
        sb.setProgressDrawable(layers);

        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setColor(INK_PRIMARY);
        thumb.setStroke(dp(ctx, 2), ACCENT);
        thumb.setSize(dp(ctx, 20), dp(ctx, 20));
        sb.setThumb(thumb);
        sb.setThumbOffset(dp(ctx, 10));
        sb.setMinimumHeight(dp(ctx, 36));
        sb.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8));
    }

    /** Custom consistent hardware toggle switch (no OEM theme drift across HyperOS / AOSP). */
    public static final class TactileSwitch extends FrameLayout {
        public interface OnToggleListener {
            void onToggle(boolean checked);
        }

        private boolean checked;
        private final View track;
        private final View thumb;
        private final int travelPx;
        private OnToggleListener listener;

        public TactileSwitch(Context ctx) {
            super(ctx);
            int w = dp(ctx, 48);
            int h = dp(ctx, 28);
            int thumbSz = dp(ctx, 20);
            int pad = dp(ctx, 4);
            this.travelPx = w - thumbSz - pad * 2;

            setMinimumWidth(w);
            setMinimumHeight(dp(ctx, 44));
            setClickable(true);
            setFocusable(true);

            track = new View(ctx);
            FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(w, h, Gravity.CENTER);
            addView(track, tlp);

            thumb = new View(ctx);
            GradientDrawable thumbBg = new GradientDrawable();
            thumbBg.setShape(GradientDrawable.OVAL);
            thumbBg.setColor(INK_PRIMARY);
            thumb.setBackground(thumbBg);
            FrameLayout.LayoutParams klp = new FrameLayout.LayoutParams(thumbSz, thumbSz, Gravity.CENTER_VERTICAL | Gravity.START);
            klp.leftMargin = pad;
            addView(thumb, klp);

            applyVisual(false, false);

            setOnClickListener(v -> {
                if (!isEnabled()) return;
                setChecked(!checked, true);
                if (listener != null) listener.onToggle(checked);
            });
            attachTactilePress(this);
        }

        public void setOnToggleListener(OnToggleListener l) {
            this.listener = l;
        }

        public boolean isChecked() {
            return checked;
        }

        public void setChecked(boolean value, boolean animate) {
            this.checked = value;
            applyVisual(value, animate && !isReducedMotion(getContext()));
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            setAlpha(enabled ? 1.0f : 0.42f);
        }

        private void applyVisual(boolean on, boolean animate) {
            Context ctx = getContext();
            track.setBackground(roundRect(ctx,
                    on ? ACCENT : BG_ELEVATED,
                    on ? ACCENT : BORDER_STRONG,
                    99));
            float targetX = on ? travelPx : 0f;
            if (animate) {
                thumb.animate().cancel();
                thumb.animate()
                        .translationX(targetX)
                        .setDuration(MOTION_STATE_MS)
                        .setInterpolator(EASE_OUT)
                        .start();
            } else {
                thumb.setTranslationX(targetX);
            }
        }
    }
}
