package com.zhang.coloroshelper.quick;

import android.app.AlertDialog;
import android.app.StatusBarManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.zhang.coloroshelper.R;
import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;
import java.util.Arrays;
import java.util.List;

public final class QuickSettingsActivity extends AppCompatActivity {
    private static final String[] KEYS = {
        "circle", "assist", "screenshot", "flashlight", "camera",
        "wechat_scan", "wechat_pay", "wechat_qr",
        "alipay_scan", "alipay_pay",
        "app", "shortcut", "component", "custom_intent", "tasker", "link", "screen_switch", "none"
    };
    private static final String[] LABELS = {
        "Google 圈定即搜（独立 VIS 引擎，默认）",
        "Google 助理",
        "截屏（系统权限说明）",
        "手电筒（开关切换）",
        "相机",
        "微信扫一扫（公开入口）",
        "微信收付款（公开入口）",
        "微信我的二维码（公开入口）",
        "支付宝扫一扫",
        "支付宝付款码",
        "启动任意已安装应用",
        "应用公开快捷方式",
        "自定义包名与 Activity",
        "自定义 Intent（Action/Data/Extras）",
        "Tasker 公开任务入口",
        "HTTPS 链接",
        "一键切换内外屏（展开用外屏）",
        "恢复系统默认行为（无动作）"
    };

    private Spinner spinner;
    private EditText pkg, cls, url, customAction, customData, customExtras, taskerTask, winMs, delayMs;
    private MaterialSwitch doubleOn, vibrate, mictsFallback;
    private TextView lsposedStatusTv, diagTv;
    private volatile XposedService xposedService;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        root.setPadding(p, dp(24), p, dp(32));

        title(root, "快捷助手设置 (ColorOS 助手 V1.2.0)", 21, true);
        title(root, "电源键双击扩展 · 独立 Google 圈定即搜 · 磁贴 · 智能侧边栏", 12, false);

        lsposedStatusTv = title(root, "LSPosed 服务状态：正在检测 Modern Xposed API 101...", 12, false);
        Button reqScopeBtn = btn(root, "申请 LSPosed 全部作用域 (系统框架 system / 时钟 / 电话存储)");
        reqScopeBtn.setOnClickListener(v -> requestLspScope());

        section(root, "一、电源键双击设置（默认关闭，保留 SOS/长按/组合键）");
        doubleOn = sw(root, "启用电源键双击自定义动作（仅亮屏且已解锁时生效）", QuickPrefs.doubleEnabled(this));
        title(root, "安全提示：开启前请确认 LSPosed 已勾选「系统框架 (system)」并重启；绝不修改长按、SOS 5连按及音量+电源组合键。", 12, false);

        label(root, "双击动作选择");
        spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, LABELS));
        root.addView(spinner);

        winMs = field(root, "双击识别窗口 (150–500 ms，默认 330)", String.valueOf(QuickPrefs.windowMs(this)), true);
        delayMs = field(root, "圈搜触发延迟 (0–1500 ms，默认 0)", String.valueOf(QuickPrefs.circleDelayMs(this)), true);
        vibrate = sw(root, "触发时振动反馈（默认关闭）", QuickPrefs.vibrate(this));
        mictsFallback = sw(root, "独立 VIS 失败时允许回退 MiCTS 兼容桥接（默认开启）", QuickPrefs.allowMictsFallback(this));

        section(root, "二、目标应用 / 组件 / Intent 参数");
        pkg = field(root, "目标应用包名", QuickPrefs.pkg(this), false);
        cls = field(root, "目标 Activity 类名", QuickPrefs.cls(this), false);
        Button pickBtn = btn(root, "从已安装应用选择（带图标与名称）");
        pickBtn.setOnClickListener(v -> pickApp());

        url = field(root, "HTTPS 链接", QuickPrefs.url(this), false);
        customAction = field(root, "自定义 Intent Action", QuickPrefs.customAction(this), false);
        customData = field(root, "自定义 Intent Data URI", QuickPrefs.customData(this), false);
        customExtras = field(root, "自定义 Intent Extras（每行 key=value）", QuickPrefs.customExtras(this), false);
        customExtras.setSingleLine(false);
        customExtras.setMinLines(2);
        taskerTask = field(root, "Tasker 任务名称 (task_name)", QuickPrefs.taskerTask(this), false);

        Button saveBtn = btn(root, "保存全部配置");
        saveBtn.setOnClickListener(v -> { save(); toast("配置已保存并同步至 LSPosed 远程配置"); });
        Button testBtn = btn(root, "测试当前所选动作");
        testBtn.setOnClickListener(v -> { save(); ActionDispatcher.dispatchConfigured(this); });
        Button testCircleBtn = btn(root, "直接测试独立圈定即搜 (VIS)");
        testCircleBtn.setOnClickListener(v -> {
            save();
            CircleTriggerEngine.TriggerResult res = CircleTriggerEngine.trigger(
                this,
                QuickPrefs.vibrate(this),
                QuickPrefs.allowMictsFallback(this)
            );
            toast("触发结果 [" + res.mode + "]: " + res.detail);
            refreshDiag();
        });

        section(root, "三、状态栏磁贴与智能侧边栏（独立触发圈搜）");
        Button tileBtn = btn(root, "一键请求添加「圈定即搜」状态栏磁贴");
        tileBtn.setOnClickListener(v -> addTile());
        title(root, "• 状态栏磁贴：点击后自动收起通知栏并触发圈搜，不受电源键动作影响，无需后台常驻服务。\n• 智能侧边栏：请打开「设置 → 特色功能 → 智能侧边栏 → 编辑」，将「圈定即搜」图标加入侧边栏；本模块未修改任何系统侧边栏数据库。", 12, false);

        section(root, "四、配置导入导出与故障诊断");
        Button exportBtn = btn(root, "导出配置 JSON（复制到剪贴板）");
        exportBtn.setOnClickListener(v -> exportConfig());
        Button importBtn = btn(root, "导入配置 JSON");
        importBtn.setOnClickListener(v -> importConfigDialog());
        Button resetBtn = btn(root, "恢复默认配置");
        resetBtn.setOnClickListener(v -> { QuickPrefs.resetDefaults(this); loadValues(); saveRemoteOnly(); toast("已恢复默认配置"); });

        diagTv = title(root, "", 11, false);
        Button refreshDiagBtn = btn(root, "刷新诊断信息与日志");
        refreshDiagBtn.setOnClickListener(v -> refreshDiag());
        Button copyDiagBtn = btn(root, "复制诊断日志到剪贴板");
        copyDiagBtn.setOnClickListener(v -> {
            refreshDiag();
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("CQAssistantDiag", diagTv.getText()));
            toast("诊断日志已复制到剪贴板");
        });

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        loadValues();
        registerModernXposedService();
        refreshDiag();
    }

    private void registerModernXposedService() {
        try {
            XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
                @Override
                public void onServiceBind(XposedService service) {
                    xposedService = service;
                    saveRemoteOnly();
                    runOnUiThread(() -> {
                        lsposedStatusTv.setText(
                            "LSPosed 服务已连接: " + service.getFrameworkName()
                                + " " + service.getFrameworkVersion()
                                + " (API " + service.getApiVersion() + ")"
                        );
                        refreshDiag();
                    });
                }

                @Override
                public void onServiceDied(XposedService service) {
                    xposedService = null;
                    runOnUiThread(() -> {
                        lsposedStatusTv.setText("LSPosed 服务已断开（请在 LSPosed 管理器确认模块已启用）");
                        refreshDiag();
                    });
                }
            });
        } catch (Throwable t) {
            updateLegacyStatusText();
        }
        if (xposedService == null) {
            updateLegacyStatusText();
        }
    }

    private void updateLegacyStatusText() {
        if (QuickPrefs.isWorldReadableAvailable(this)) {
            lsposedStatusTv.setText("LSPosed 传统 API (New XSharedPreferences) 已激活，配置可正常生效");
        } else {
            lsposedStatusTv.setText("LSPosed 未激活（请在 LSPosed 管理器启用模块并勾选作用域后重启）");
        }
    }

    private void requestLspScope() {
        XposedService svc = xposedService;
        if (svc == null) {
            toast("未连接到 LSPosed 服务，请在 LSPosed 管理器手动勾选作用域");
            return;
        }
        try {
            svc.requestScope(
                Arrays.asList("system", "com.coloros.alarmclock", "com.android.providers.telephony"),
                new XposedService.OnScopeEventListener() {
                    @Override
                    public void onScopeRequestApproved(List<String> approved) {
                        runOnUiThread(() -> toast("作用域已授权: " + approved));
                    }

                    @Override
                    public void onScopeRequestFailed(String message) {
                        runOnUiThread(() -> toast("作用域申请失败: " + message));
                    }
                }
            );
        } catch (Throwable t) {
            toast("申请作用域异常: " + t.getMessage());
        }
    }

    private void loadValues() {
        String cur = QuickPrefs.action(this);
        int sel = 0;
        for (int i = 0; i < KEYS.length; i++) if (KEYS[i].equals(cur)) sel = i;
        spinner.setSelection(sel);
        doubleOn.setChecked(QuickPrefs.doubleEnabled(this));
        winMs.setText(String.valueOf(QuickPrefs.windowMs(this)));
        delayMs.setText(String.valueOf(QuickPrefs.circleDelayMs(this)));
        vibrate.setChecked(QuickPrefs.vibrate(this));
        mictsFallback.setChecked(QuickPrefs.allowMictsFallback(this));
        pkg.setText(QuickPrefs.pkg(this));
        cls.setText(QuickPrefs.cls(this));
        url.setText(QuickPrefs.url(this));
        customAction.setText(QuickPrefs.customAction(this));
        customData.setText(QuickPrefs.customData(this));
        customExtras.setText(QuickPrefs.customExtras(this));
        taskerTask.setText(QuickPrefs.taskerTask(this));
    }

    private void save() {
        int w = QuickPrefs.clamp(parseInt(winMs.getText().toString(), 330), 150, 500);
        int d = QuickPrefs.clamp(parseInt(delayMs.getText().toString(), 0), 0, 1500);
        winMs.setText(String.valueOf(w));
        delayMs.setText(String.valueOf(d));
        String actionKey = KEYS[spinner.getSelectedItemPosition()];
        QuickPrefs.get(this).edit()
            .putBoolean(QuickPrefs.DOUBLE_ENABLED, doubleOn.isChecked())
            .putString(QuickPrefs.ACTION, actionKey)
            .putInt(QuickPrefs.DOUBLE_WINDOW, w)
            .putInt(QuickPrefs.CIRCLE_DELAY, d)
            .putBoolean(QuickPrefs.VIBRATE, vibrate.isChecked())
            .putBoolean(QuickPrefs.ALLOW_MICTS_FALLBACK, mictsFallback.isChecked())
            .putString(QuickPrefs.PKG, pkg.getText().toString().trim())
            .putString(QuickPrefs.CLS, cls.getText().toString().trim())
            .putString(QuickPrefs.URL, url.getText().toString().trim())
            .putString(QuickPrefs.CUSTOM_ACTION, customAction.getText().toString().trim())
            .putString(QuickPrefs.CUSTOM_DATA, customData.getText().toString().trim())
            .putString(QuickPrefs.CUSTOM_EXTRAS, customExtras.getText().toString())
            .putString(QuickPrefs.TASKER_TASK, taskerTask.getText().toString().trim())
            .apply();
        saveRemoteOnly();
    }

    private void saveRemoteOnly() {
        final boolean enabled = QuickPrefs.doubleEnabled(this);
        try {
            Intent cfg = new Intent("com.zhang.coloroshelper.ACTION_UPDATE_POWER_CFG");
            cfg.putExtra("enabled", enabled);
            cfg.putExtra("window_ms", QuickPrefs.windowMs(this));
            sendBroadcast(cfg);
        } catch (Throwable ignored) {}

        new Thread(() -> {
            try {
                Process p = new ProcessBuilder(
                    "su",
                    "-c",
                    "settings put global coloros_helper_power_double " + (enabled ? "1" : "0")
                ).redirectErrorStream(true).start();
                p.waitFor();
            } catch (Throwable ignored) {}
            runOnUiThread(this::refreshDiag);
        }).start();

        XposedService svc = xposedService;
        if (svc == null) return;
        try {
            SharedPreferences rp = svc.getRemotePreferences(QuickPrefs.NAME);
            if (rp != null) {
                rp.edit()
                    .putBoolean(QuickPrefs.DOUBLE_ENABLED, QuickPrefs.doubleEnabled(this))
                    .putString(QuickPrefs.ACTION, QuickPrefs.action(this))
                    .putInt(QuickPrefs.DOUBLE_WINDOW, QuickPrefs.windowMs(this))
                    .putInt(QuickPrefs.CIRCLE_DELAY, QuickPrefs.circleDelayMs(this))
                    .putBoolean(QuickPrefs.VIBRATE, QuickPrefs.vibrate(this))
                    .apply();
            }
        } catch (Throwable ignored) {}
    }

    private void pickApp() {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> apps = pm.queryIntentActivities(
            new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        );
        apps.sort((a, b) -> a.loadLabel(pm).toString().compareToIgnoreCase(b.loadLabel(pm).toString()));

        ArrayAdapter<ResolveInfo> adapter = new ArrayAdapter<ResolveInfo>(this, android.R.layout.select_dialog_item, apps) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout row = new LinearLayout(QuickSettingsActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(8), dp(12), dp(8));

                ResolveInfo ri = getItem(position);
                ImageView iv = new ImageView(QuickSettingsActivity.this);
                int sz = dp(36);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(sz, sz);
                ilp.rightMargin = dp(12);
                iv.setLayoutParams(ilp);
                if (ri != null) {
                    Drawable icon = ri.loadIcon(pm);
                    iv.setImageDrawable(icon);
                }
                row.addView(iv);

                TextView tv = new TextView(QuickSettingsActivity.this);
                tv.setTextSize(14);
                tv.setTextColor(resolveThemeColor(android.R.attr.textColorPrimary, isNightMode() ? Color.WHITE : Color.BLACK));
                if (ri != null) {
                    tv.setText(ri.loadLabel(pm) + "\n" + ri.activityInfo.packageName);
                }
                row.addView(tv);
                return row;
            }
        };

        new AlertDialog.Builder(this)
            .setTitle("选择已安装应用")
            .setAdapter(adapter, (d, n) -> {
                ResolveInfo r = apps.get(n);
                pkg.setText(r.activityInfo.packageName);
                cls.setText(r.activityInfo.name);
                spinner.setSelection(10); // "app"
            })
            .show();
    }

    private void addTile() {
        save();
        if (Build.VERSION.SDK_INT >= 33) {
            StatusBarManager s = getSystemService(StatusBarManager.class);
            if (s != null) {
                try {
                    s.requestAddTileService(
                        new ComponentName(this, CircleTile.class),
                        "圈定即搜",
                        Icon.createWithResource(this, R.drawable.ic_search),
                        getMainExecutor(),
                        r -> toast("磁贴添加结果代码: " + r)
                    );
                    return;
                } catch (RuntimeException ignored) {}
            }
        }
        toast("请下拉状态栏，点击编辑图标手动添加「圈定即搜」磁贴");
    }

    private void exportConfig() {
        save();
        String json = QuickPrefs.exportJson(this);
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("CQAssistantConfig", json));
        new AlertDialog.Builder(this)
            .setTitle("配置 JSON（已复制到剪贴板）")
            .setMessage(json)
            .setPositiveButton("确定", null)
            .show();
    }

    private void importConfigDialog() {
        EditText input = new EditText(this);
        input.setHint("粘贴配置 JSON");
        input.setMinLines(4);
        new AlertDialog.Builder(this)
            .setTitle("导入配置 JSON")
            .setView(input)
            .setPositiveButton("导入", (d, w) -> {
                if (QuickPrefs.importJson(this, input.getText().toString())) {
                    loadValues();
                    saveRemoteOnly();
                    toast("配置导入成功");
                } else {
                    toast("JSON 格式无效");
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void refreshDiag() {
        StringBuilder sb = new StringBuilder();
        sb.append("设备: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
          .append(" (Android ").append(Build.VERSION.RELEASE).append(", API ").append(Build.VERSION.SDK_INT).append(")\n");
        String lspState = xposedService != null
            ? "API 101 已连接"
            : (QuickPrefs.isWorldReadableAvailable(this) ? "传统 API 已激活 (WorldReadable)" : "未激活");
        int gState = Settings.Global.getInt(getContentResolver(), "coloros_helper_power_double", -1);
        sb.append("LSPosed 状态: ").append(lspState).append('\n');
        sb.append("system_server 双击开关同步状态: ")
          .append(gState == 1 ? "已启用 (1)" : (gState == 0 ? "已关闭 (0)" : "待同步 (-1)"))
          .append('\n');
        sb.append("最近诊断日志:\n");
        String logs = CircleTriggerEngine.dumpDiag();
        sb.append(logs.isEmpty() ? "(暂无触发记录)" : logs);
        diagTv.setText(sb.toString());
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }
    private static int parseInt(String s, int def) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; } }

    private boolean isNightMode() {
        int uiMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return uiMode == Configuration.UI_MODE_NIGHT_YES;
    }

    private int resolveThemeColor(int attr, int fallback) {
        TypedValue tv = new TypedValue();
        if (getTheme().resolveAttribute(attr, tv, true)) {
            if (tv.resourceId != 0) {
                return getColor(tv.resourceId);
            }
            return tv.data;
        }
        return fallback;
    }

    private TextView title(LinearLayout root, String text, int sp, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        int primary = resolveThemeColor(android.R.attr.textColorPrimary, isNightMode() ? Color.WHITE : Color.BLACK);
        int secondary = resolveThemeColor(android.R.attr.textColorSecondary, isNightMode() ? Color.LTGRAY : Color.DKGRAY);
        tv.setTextColor(bold ? primary : secondary);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(4), 0, dp(4));
        root.addView(tv);
        return tv;
    }

    private void section(LinearLayout root, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(15);
        int accent = resolveThemeColor(com.google.android.material.R.attr.colorPrimary, Color.parseColor("#235FC4"));
        tv.setTextColor(accent);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(16), 0, dp(6));
        root.addView(tv);
    }

    private void label(LinearLayout root, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTextColor(resolveThemeColor(android.R.attr.textColorPrimary, isNightMode() ? Color.WHITE : Color.BLACK));
        tv.setPadding(0, dp(8), 0, dp(2));
        root.addView(tv);
    }

    private EditText field(LinearLayout root, String hint, String val, boolean num) {
        label(root, hint);
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(val);
        if (num) et.setInputType(InputType.TYPE_CLASS_NUMBER);
        root.addView(et);
        return et;
    }

    private MaterialSwitch sw(LinearLayout root, String text, boolean checked) {
        MaterialSwitch s = new MaterialSwitch(this);
        s.setText(text);
        s.setChecked(checked);
        s.setPadding(0, dp(8), 0, dp(8));
        root.addView(s);
        return s;
    }

    private Button btn(LinearLayout root, String text) {
        Button b = new Button(this);
        b.setText(text);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        root.addView(b);
        return b;
    }
}
