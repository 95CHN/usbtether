package com.usbtether.pro;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

/**
 * 运行日志：内存环形缓冲 + 轻量持久化（最多 200 条）。
 * 主页面底部日志框的数据源。
 */
public final class LogStore {

    public enum Level { INFO, OK, WARN, ERR }

    public static final class Entry {
        public final long time;
        public final Level level;
        public final String text;

        Entry(long time, Level level, String text) {
            this.time = time;
            this.level = level;
            this.text = text;
        }

        public String formatted() {
            return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(time)) + "  " + text;
        }
    }

    public interface Listener {
        void onLogChanged();
    }

    private static final int MAX = 200;
    private static final String PREF = "usbtether_logs";
    private static final String K_LINES = "lines";

    private static LogStore sInstance;

    public static synchronized void init(Context ctx) {
        if (sInstance == null) {
            sInstance = new LogStore(ctx.getApplicationContext());
        }
    }

    public static LogStore get() {
        synchronized (LogStore.class) {
            if (sInstance == null) {
                throw new IllegalStateException("LogStore 未初始化");
            }
            return sInstance;
        }
    }

    public static boolean ready() {
        return sInstance != null;
    }

    private final LinkedList<Entry> lines = new LinkedList<>();
    private final List<Listener> listeners = new ArrayList<>();
    private final SharedPreferences sp;
    private final SimpleDateFormat stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);

    private LogStore(Context ctx) {
        sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        load();
    }

    private void load() {
        String raw = sp.getString(K_LINES, "");
        if (raw == null || raw.isEmpty()) {
            return;
        }
        String[] parts = raw.split("\n");
        for (String p : parts) {
            if (p.isEmpty()) {
                continue;
            }
            int i = p.indexOf('|');
            int j = p.indexOf('|', i + 1);
            if (i < 0 || j < 0) {
                continue;
            }
            try {
                long t = Long.parseLong(p.substring(0, i));
                Level lv = Level.valueOf(p.substring(i + 1, j));
                lines.add(new Entry(t, lv, p.substring(j + 1)));
            } catch (Throwable ignored) {
            }
        }
        while (lines.size() > MAX) {
            lines.removeFirst();
        }
    }

    private void persist() {
        StringBuilder sb = new StringBuilder();
        synchronized (lines) {
            for (Entry e : lines) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(e.time).append('|').append(e.level.name()).append('|').append(e.text.replace('\n', ' '));
            }
        }
        sp.edit().putString(K_LINES, sb.toString()).apply();
    }

    public void add(Level level, String text) {
        Entry e = new Entry(System.currentTimeMillis(), level, text);
        synchronized (lines) {
            lines.add(e);
            while (lines.size() > MAX) {
                lines.removeFirst();
            }
        }
        persist();
        notifyListeners();
    }

    public void info(String t) { add(Level.INFO, t); }
    public void ok(String t) { add(Level.OK, t); }
    public void warn(String t) { add(Level.WARN, t); }
    public void err(String t) { add(Level.ERR, t); }

    public List<Entry> snapshot() {
        synchronized (lines) {
            return new ArrayList<>(lines);
        }
    }

    public void clear() {
        synchronized (lines) {
            lines.clear();
        }
        persist();
        notifyListeners();
    }

    public void register(Listener l) {
        synchronized (listeners) {
            if (!listeners.contains(l)) {
                listeners.add(l);
            }
        }
    }

    public void unregister(Listener l) {
        synchronized (listeners) {
            listeners.remove(l);
        }
    }

    private void notifyListeners() {
        List<Listener> copy;
        synchronized (listeners) {
            copy = new ArrayList<>(listeners);
        }
        for (Listener l : copy) {
            try {
                l.onLogChanged();
            } catch (Throwable ignored) {
            }
        }
    }

    public String dump() {
        StringBuilder sb = new StringBuilder();
        for (Entry e : snapshot()) {
            sb.append(stamp.format(new Date(e.time))).append(" [").append(e.level)
                    .append("] ").append(e.text).append('\n');
        }
        return sb.toString();
    }
}
