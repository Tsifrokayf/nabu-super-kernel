package com.nabusuper.control;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Restores user-saved NabuSuper game list, thermal/DDR tunables, and KCAL profile on boot.
 */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)) {
            return;
        }
        if (!KernelBridge.prefs(context).getBoolean(KernelBridge.KEY_BOOT_APPLY, true)) {
            return;
        }
        final PendingResult pr = goAsync();
        final Context appCtx = context.getApplicationContext();
        new Thread(() -> {
            try {
                KernelBridge.applySavedConfig(appCtx);
            } finally {
                pr.finish();
            }
        }).start();
    }
}
