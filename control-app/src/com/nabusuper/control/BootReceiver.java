package com.nabusuper.control;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Restores user-saved NabuSuper game list, thermal/DDR tunables, and HWC/KCAL profile on boot.
 */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }
        final Context appCtx = context.getApplicationContext();
        try {
            if (!KernelBridge.prefs(appCtx).getBoolean(KernelBridge.KEY_BOOT_APPLY, true)) {
                return;
            }
        } catch (Throwable ignored) {
            return;
        }
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try {
                if (!KernelBridge.applySavedConfig(appCtx)) {
                    Thread.sleep(2000);
                    KernelBridge.applySavedConfig(appCtx);
                }
            } catch (Throwable ignored) {
            } finally {
                pr.finish();
            }
        }).start();
    }
}
