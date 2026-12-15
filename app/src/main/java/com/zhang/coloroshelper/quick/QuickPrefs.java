package com.zhang.coloroshelper.quick;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONObject;

public final class QuickPrefs {
    public static final String NAME = "prefs";
    public static final String ACTION = "action";
    public static final String PKG = "pkg";
    public static final String CLS = "cls";
    public static final String URL = "url";
    public static final String CUSTOM_ACTION = "custom_action";
    public static final String CUSTOM_DATA = "custom_data";
    public static final String CUSTOM_EXTRAS = "custom_extras";
    public static final String TASKER_TASK = "tasker_task";
    public static final String DOUBLE_ENABLED = "power_double_enabled";
    public static final String DOUBLE_WINDOW = "double_window_ms";
    public static final String CIRCLE_DELAY = "circle_delay_ms";
    public static final String VIBRATE = "vibrate";
    public static final String ALLOW_MICTS_FALLBACK = "allow_micts_fallback";

    @SuppressWarnings("deprecation")
    public static boolean isWorldReadableAvailable(Context c) {
        try {
            c.getSharedPreferences(NAME, Context.MODE_WORLD_READABLE);
            return true;
        } catch (SecurityException ignored) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    public static SharedPreferences get(Context c) {
        try {
            return c.getSharedPreferences(NAME, Context.MODE_WORLD_READABLE);
        } catch (SecurityException ignored) {
            return c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
        }
    }

    public static String action(Context c) { return get(c).getString(ACTION, "circle"); }
    public static String pkg(Context c) { return get(c).getString(PKG, ""); }
    public static String cls(Context c) { return get(c).getString(CLS, ""); }
    public static String url(Context c) { return get(c).getString(URL, ""); }
    public static String customAction(Context c) { return get(c).getString(CUSTOM_ACTION, ""); }
    public static String customData(Context c) { return get(c).getString(CUSTOM_DATA, ""); }
    public static String customExtras(Context c) { return get(c).getString(CUSTOM_EXTRAS, ""); }
    public static String taskerTask(Context c) { return get(c).getString(TASKER_TASK, ""); }
    public static boolean doubleEnabled(Context c) { return get(c).getBoolean(DOUBLE_ENABLED, false); }
    public static int windowMs(Context c) { return clamp(get(c).getInt(DOUBLE_WINDOW, 330), 150, 500); }
    public static int circleDelayMs(Context c) { return clamp(get(c).getInt(CIRCLE_DELAY, 0), 0, 1500); }
    public static boolean vibrate(Context c) { return get(c).getBoolean(VIBRATE, false); }
    public static boolean allowMictsFallback(Context c) { return get(c).getBoolean(ALLOW_MICTS_FALLBACK, true); }

    public static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }

    public static void resetDefaults(Context c) {
        get(c).edit()
            .putBoolean(DOUBLE_ENABLED, false)
            .putString(ACTION, "circle")
            .putInt(DOUBLE_WINDOW, 330)
            .putInt(CIRCLE_DELAY, 0)
            .putBoolean(VIBRATE, false)
            .putBoolean(ALLOW_MICTS_FALLBACK, true)
            .putString(PKG, "")
            .putString(CLS, "")
            .putString(URL, "")
            .putString(CUSTOM_ACTION, "")
            .putString(CUSTOM_DATA, "")
            .putString(CUSTOM_EXTRAS, "")
            .putString(TASKER_TASK, "")
            .apply();
    }

    public static String exportJson(Context c) {
        try {
            SharedPreferences p = get(c);
            JSONObject o = new JSONObject();
            o.put(DOUBLE_ENABLED, p.getBoolean(DOUBLE_ENABLED, false));
            o.put(ACTION, p.getString(ACTION, "circle"));
            o.put(DOUBLE_WINDOW, p.getInt(DOUBLE_WINDOW, 330));
            o.put(CIRCLE_DELAY, p.getInt(CIRCLE_DELAY, 0));
            o.put(VIBRATE, p.getBoolean(VIBRATE, false));
            o.put(ALLOW_MICTS_FALLBACK, p.getBoolean(ALLOW_MICTS_FALLBACK, true));
            o.put(PKG, p.getString(PKG, ""));
            o.put(CLS, p.getString(CLS, ""));
            o.put(URL, p.getString(URL, ""));
            o.put(CUSTOM_ACTION, p.getString(CUSTOM_ACTION, ""));
            o.put(CUSTOM_DATA, p.getString(CUSTOM_DATA, ""));
            o.put(CUSTOM_EXTRAS, p.getString(CUSTOM_EXTRAS, ""));
            o.put(TASKER_TASK, p.getString(TASKER_TASK, ""));
            return o.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    public static boolean importJson(Context c, String json) {
        try {
            JSONObject o = new JSONObject(json);
            get(c).edit()
                .putBoolean(DOUBLE_ENABLED, o.optBoolean(DOUBLE_ENABLED, false))
                .putString(ACTION, o.optString(ACTION, "circle"))
                .putInt(DOUBLE_WINDOW, clamp(o.optInt(DOUBLE_WINDOW, 330), 150, 500))
                .putInt(CIRCLE_DELAY, clamp(o.optInt(CIRCLE_DELAY, 0), 0, 1500))
                .putBoolean(VIBRATE, o.optBoolean(VIBRATE, false))
                .putBoolean(ALLOW_MICTS_FALLBACK, o.optBoolean(ALLOW_MICTS_FALLBACK, true))
                .putString(PKG, o.optString(PKG, ""))
                .putString(CLS, o.optString(CLS, ""))
                .putString(URL, o.optString(URL, ""))
                .putString(CUSTOM_ACTION, o.optString(CUSTOM_ACTION, ""))
                .putString(CUSTOM_DATA, o.optString(CUSTOM_DATA, ""))
                .putString(CUSTOM_EXTRAS, o.optString(CUSTOM_EXTRAS, ""))
                .putString(TASKER_TASK, o.optString(TASKER_TASK, ""))
                .apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
