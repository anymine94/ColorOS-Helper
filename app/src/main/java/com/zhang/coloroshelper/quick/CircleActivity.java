package com.zhang.coloroshelper.quick;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

public final class CircleActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean launched;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        overridePendingTransition(0, 0);
        int delay = QuickPrefs.circleDelayMs(this);
        if (delay <= 0) {
            triggerAndFinish();
        } else {
            handler.postDelayed(this::triggerAndFinish, delay);
        }
    }

    private void triggerAndFinish() {
        if (launched || isFinishing()) return;
        launched = true;
        ActionDispatcher.circle(this);
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
