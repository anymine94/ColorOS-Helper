package com.zhang.coloroshelper.quick;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.Toast;
import com.zhang.coloroshelper.display.ScreenSwitchHelper;

public final class ActionDispatcher {
    static final String TAG = "CQAssistant";
    private static boolean torchOn = false;

    public static boolean unlocked(Context c) {
        PowerManager p = c.getSystemService(PowerManager.class);
        KeyguardManager k = c.getSystemService(KeyguardManager.class);
        return p != null && p.isInteractive() && k != null && !k.isKeyguardLocked();
    }

    public static boolean dispatchConfigured(Context c) {
        return dispatch(
            c,
            QuickPrefs.action(c),
            QuickPrefs.pkg(c),
            QuickPrefs.cls(c),
            QuickPrefs.url(c),
            QuickPrefs.customAction(c),
            QuickPrefs.customData(c),
            QuickPrefs.customExtras(c),
            QuickPrefs.taskerTask(c)
        );
    }

    public static boolean circle(Context c) {
        CircleTriggerEngine.TriggerResult res = CircleTriggerEngine.trigger(
            c,
            QuickPrefs.vibrate(c),
            QuickPrefs.allowMictsFallback(c)
        );
        if (!res.ok) {
            return fail(c, "圈定即搜触发失败：请确认 Google 已设为默认助理应用");
        }
        return true;
    }

    public static boolean dispatch(
        Context c,
        String action,
        String pkg,
        String cls,
        String url,
        String customAction,
        String customData,
        String customExtras,
        String taskerTask
    ) {
        if (!unlocked(c)) return fail(c, "请先解锁手机");
        switch (action) {
            case "circle":
                return circle(c);
            case "assist":
                return start(c, new Intent(Intent.ACTION_ASSIST));
            case "screenshot":
                return fail(c, "普通应用权限无法直接系统级截屏，请使用系统三指截屏或电源+音量下");
            case "flashlight":
                return toggleFlashlight(c);
            case "camera":
                return start(c, new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA));
            case "wechat_scan":
                return launchPublicWechat(c, "扫一扫");
            case "wechat_pay":
                return launchPublicWechat(c, "收付款");
            case "wechat_qr":
                return launchPublicWechat(c, "我的二维码");
            case "alipay_scan":
                return start(c, new Intent(Intent.ACTION_VIEW, Uri.parse("alipays://platformapi/startapp?saId=10000007")));
            case "alipay_pay":
                return start(c, new Intent(Intent.ACTION_VIEW, Uri.parse("alipays://platformapi/startapp?saId=20000056")));
            case "app": {
                Intent launch = c.getPackageManager().getLaunchIntentForPackage(pkg);
                return launch != null ? start(c, launch) : fail(c, "应用没有可见启动入口: " + pkg);
            }
            case "shortcut":
                return launchAppShortcutOrMain(c, pkg, cls);
            case "component":
                if (pkg.isEmpty() || cls.isEmpty()) return fail(c, "请填写包名和 Activity");
                return start(c, new Intent(Intent.ACTION_MAIN).setClassName(pkg, cls.startsWith(".") ? pkg + cls : cls));
            case "custom_intent":
                return launchCustomIntent(c, customAction, customData, customExtras, pkg, cls);
            case "tasker":
                return launchTasker(c, taskerTask);
            case "link": {
                Uri u = Uri.parse(url);
                if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null) {
                    return fail(c, "仅支持 HTTPS 链接");
                }
                return start(c, new Intent(Intent.ACTION_VIEW, u));
            }
            case "screen_switch": {
                final Context appCtx = c.getApplicationContext();
                new Thread(() -> {
                    kotlin.Pair<Boolean, String> res = ScreenSwitchHelper.INSTANCE.toggleOuterScreen();
                    new Handler(Looper.getMainLooper()).post(() ->
                        Toast.makeText(appCtx, res.getSecond(), Toast.LENGTH_SHORT).show()
                    );
                }).start();
                return true;
            }
            case "none":
                return true;
            default:
                return fail(c, "未选择有效动作: " + action);
        }
    }

    private static boolean toggleFlashlight(Context c) {
        try {
            CameraManager cm = c.getSystemService(CameraManager.class);
            if (cm == null) return fail(c, "无法获取相机服务");
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Boolean hasFlash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer lens = cc.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(hasFlash) && lens != null && lens == CameraCharacteristics.LENS_FACING_BACK) {
                    torchOn = !torchOn;
                    cm.setTorchMode(id, torchOn);
                    CircleTriggerEngine.recordDiag("TORCH=" + torchOn);
                    return true;
                }
            }
            return fail(c, "未找到后置闪光灯");
        } catch (Throwable t) {
            return fail(c, "手电筒切换失败: " + t.getClass().getSimpleName());
        }
    }

    private static boolean launchPublicWechat(Context c, String label) {
        Intent i = c.getPackageManager().getLaunchIntentForPackage("com.tencent.mm");
        if (i == null) return fail(c, "未安装微信");
        Toast.makeText(c, "微信未公开第三方直达「" + label + "」接口，已启动微信主界面", Toast.LENGTH_SHORT).show();
        return start(c, i);
    }

    private static boolean launchAppShortcutOrMain(Context c, String pkg, String cls) {
        if (!pkg.isEmpty() && !cls.isEmpty()) {
            return start(c, new Intent(Intent.ACTION_MAIN).setClassName(pkg, cls.startsWith(".") ? pkg + cls : cls));
        }
        if (!pkg.isEmpty()) {
            Intent launch = c.getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) return start(c, launch);
        }
        return fail(c, "请先选择应用或公开快捷方式组件");
    }

    private static boolean launchCustomIntent(
        Context c,
        String action,
        String data,
        String extrasRaw,
        String pkg,
        String cls
    ) {
        if (action.isEmpty() && (pkg.isEmpty() || cls.isEmpty())) {
            return fail(c, "请填写 Intent Action 或包名+类名");
        }
        Intent intent = action.isEmpty() ? new Intent() : new Intent(action);
        if (!data.isEmpty()) intent.setData(Uri.parse(data));
        if (!pkg.isEmpty() && !cls.isEmpty()) {
            intent.setClassName(pkg, cls.startsWith(".") ? pkg + cls : cls);
        } else if (!pkg.isEmpty()) {
            intent.setPackage(pkg);
        }
        if (!extrasRaw.isEmpty()) {
            for (String line : extrasRaw.split("\\r?\\n")) {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    String k = line.substring(0, eq).trim();
                    String v = line.substring(eq + 1).trim();
                    if (!k.isEmpty()) intent.putExtra(k, v);
                }
            }
        }
        return start(c, intent);
    }

    private static boolean launchTasker(Context c, String taskName) {
        Intent i = new Intent("net.dinglisch.android.tasker.ACTION_TASK");
        i.setPackage("net.dinglisch.android.taskerm");
        if (!taskName.isEmpty()) i.putExtra("task_name", taskName);
        if (i.resolveActivity(c.getPackageManager()) != null) {
            return start(c, i);
        }
        Intent launch = c.getPackageManager().getLaunchIntentForPackage("net.dinglisch.android.taskerm");
        return launch != null ? start(c, launch) : fail(c, "未找到 Tasker 公开入口");
    }

    private static boolean start(Context c, Intent intent) {
        if (!unlocked(c)) return fail(c, "请先解锁手机");
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(intent);
            Log.i(TAG, "launch requested: " + intent);
            CircleTriggerEngine.recordDiag("LAUNCH_OK " + intent.getAction());
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "launch failed: " + e.getClass().getSimpleName());
            CircleTriggerEngine.recordDiag("LAUNCH_FAIL " + e.getClass().getSimpleName());
            return fail(c, "无法启动：请确认目标应用支持或系统权限");
        }
    }

    static boolean fail(Context c, String msg) {
        Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
        return false;
    }
}
