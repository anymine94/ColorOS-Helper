package com.zhang.coloroshelper.quick;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

public final class PowerActionReceiver extends BroadcastReceiver {
    public static final String ACTION_POWER_DOUBLE_PRESS =
        "com.zhang.coloroshelper.ACTION_POWER_DOUBLE_PRESS";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!ACTION_POWER_DOUBLE_PRESS.equals(intent.getAction())) return;

        int delay = QuickPrefs.circleDelayMs(context);
        String action = QuickPrefs.action(context);
        if ("circle".equals(action) && delay > 0) {
            new Handler(Looper.getMainLooper()).postDelayed(
                () -> ActionDispatcher.dispatchConfigured(context.getApplicationContext()),
                delay
            );
        } else {
            ActionDispatcher.dispatchConfigured(context.getApplicationContext());
        }
    }
}
