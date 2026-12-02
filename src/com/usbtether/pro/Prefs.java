package com.usbtether.pro;

import android.content.Context;
import android.content.SharedPreferences;

/** 轻量配置存储。 */
public final class Prefs {

    private static final String FILE = "usbtether_prefs";
    private static final String K_AUTO = "auto_enable";
    private static final String K_KEEP = "keep_alive";
    private static final String K_LAST_OK = "last_ok";
    private static final String K_THEME = "theme_mode";

    private static SharedPreferences sp;

    private Prefs() {}

    public static synchronized void init(Context ctx) {
        if (sp == null) {
            sp = ctx.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
        }
    }

    private static SharedPreferences sp() {
        return sp;
    }

    public static boolean autoEnable() {
        return sp().getBoolean(K_AUTO, true);
    }

    public static void setAutoEnable(boolean v) {
        sp().edit().putBoolean(K_AUTO, v).apply();
    }

    public static boolean keepAlive() {
        return sp().getBoolean(K_KEEP, true);
    }

    public static void setKeepAlive(boolean v) {
        sp().edit().putBoolean(K_KEEP, v).apply();
    }

    /** 深色模式：0=跟随系统 1=深色 2=浅色 */
    public static int themeMode() {
        return sp().getInt(K_THEME, 0);
    }

    public static void setThemeMode(int v) {
        sp().edit().putInt(K_THEME, v).apply();
    }

    /** 最近一次成功开启的时间戳（用于磁贴/通知展示）。 */
    public static long lastOkTime() {
        return sp().getLong(K_LAST_OK, 0L);
    }

    public static void setLastOkTime(long t) {
        sp().edit().putLong(K_LAST_OK, t).apply();
    }
}
