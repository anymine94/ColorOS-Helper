package com.zhang.coloroshelper.quick;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import org.lsposed.hiddenapibypass.HiddenApiBypass;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class CircleTriggerEngine {
    static final String TAG = "CQAssistant";
    static final String MICTS_PKG = "com.parallelc.micts";
    static final String MICTS_ACT = "com.parallelc.micts.ui.activity.MainActivity";

    private static final List<String> DIAG_RING = new ArrayList<>();
    private static final int MAX_DIAG = 40;

    public static final class TriggerResult {
        public final boolean ok;
        public final String mode;
        public final String detail;
        TriggerResult(boolean ok, String mode, String detail) {
            this.ok = ok;
            this.mode = mode;
            this.detail = detail;
        }
    }

    public static synchronized void recordDiag(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
        if (DIAG_RING.size() >= MAX_DIAG) DIAG_RING.remove(0);
        DIAG_RING.add(ts + " " + msg);
    }

    public static synchronized String dumpDiag() {
        StringBuilder sb = new StringBuilder();
        for (String line : DIAG_RING) sb.append(line).append('\n');
        return sb.toString();
    }

    @SuppressLint("PrivateApi")
    public static TriggerResult trigger(Context c, boolean vibrate, boolean allowMictsFallback) {
        try {
            Bundle bundle = new Bundle();
            bundle.putLong("invocation_time_ms", SystemClock.elapsedRealtime());
            bundle.putInt("omni.entry_point", 1);

            Class<?> iVimsClass = Class.forName("com.android.internal.app.IVoiceInteractionManagerService");
            IBinder vis = (IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class)
                .invoke(null, "voiceinteraction");
            if (vis == null) {
                recordDiag("VIS_UNAVAILABLE: voiceinteraction service is null");
            } else {
                Object vims = Class.forName("com.android.internal.app.IVoiceInteractionManagerService$Stub")
                    .getMethod("asInterface", IBinder.class)
                    .invoke(null, vis);
                Object resObj = HiddenApiBypass.invoke(
                    iVimsClass,
                    vims,
                    "showSessionFromSession",
                    null,
                    bundle,
                    7,
                    "hyperOS_home"
                );
                boolean ok = resObj instanceof Boolean && (Boolean) resObj;
                recordDiag("VIS_CALL ok=" + ok);
                Log.i(TAG, "VIS showSessionFromSession -> " + ok);
                if (ok) {
                    if (vibrate) performClickVibration(c);
                    return new TriggerResult(true, "VIS_INDEPENDENT", "VIS showSessionFromSession=true");
                }
            }
        } catch (Throwable t) {
            String err = t.getClass().getSimpleName() + ": " + t.getMessage();
            recordDiag("VIS_ERROR " + err);
            Log.w(TAG, "VIS trigger failed: " + err);
        }

        if (allowMictsFallback) {
            try {
                Intent micts = new Intent(Intent.ACTION_MAIN)
                    .setClassName(MICTS_PKG, MICTS_ACT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(micts);
                recordDiag("MICTS_FALLBACK_OK");
                if (vibrate) performClickVibration(c);
                return new TriggerResult(true, "MICTS_FALLBACK", "Launched MiCTS bridge");
            } catch (Throwable t) {
                recordDiag("MICTS_FALLBACK_FAIL: " + t.getClass().getSimpleName());
            }
        }
        return new TriggerResult(false, "FAILED", "VIS failed and MiCTS fallback unavailable");
    }

    private static void performClickVibration(Context c) {
        try {
            Vibrator v = c.getSystemService(Vibrator.class);
            if (v == null) return;
            AudioAttributes attr = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .setFlags(128)
                .build();
            v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK), attr);
        } catch (Throwable ignored) {}
    }
}
