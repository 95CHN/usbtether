package com.usbtether.pro;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.service.quicksettings.TileService;

import java.util.ArrayList;
import java.util.List;

/**
 * 常驻前台服务：
 *  - 维持进程，动态监听 USB 插拔广播（事件驱动，不轮询）；
 *  - 检测到“插上电脑”时按设置自动开启共享；
 *  - 维护通知（点击回到首页）；
 *  - 给主界面/磁贴提供状态与执行入口。
 */
public class TetherService extends Service {

    public static final String ACTION_ENABLE = "com.usbtether.pro.action.ENABLE";
    public static final String ACTION_START = "com.usbtether.pro.action.START";
    public static final String ACTION_REFRESH = "com.usbtether.pro.action.REFRESH";
    public static final String EXTRA_SOURCE = "source";

    private static final String CHANNEL_ID = "tether_status";
    private static final int NOTIF_ID = 1001;
    private static final long AUTO_DEBOUNCE_MS = 12000L;

    /** 状态快照（UI/磁贴读取）。 */
    public static final class Snapshot {
        public boolean serviceRunning;
        public boolean usbConnected;
        public boolean usbConfigured;
        public boolean tetherOn;
        public boolean busy;
        public String ipv4;
        public String lastMessage = "";
        public long lastOk;
    }

    public interface Listener {
        void onStateChanged(Snapshot s);

        void onResult(boolean ok, boolean already, String message);
    }

    public final class LocalBinder extends Binder {
        public TetherService service() {
            return TetherService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private final Snapshot snapshot = new Snapshot();

    private BroadcastReceiver usbReceiver;
    private long lastAutoAttempt = 0L;
    private volatile boolean resumed = false;

    // ------------------------------------------------------------ lifecycle

    @Override
    public void onCreate() {
        super.onCreate();
        Prefs.init(this);
        LogStore.init(this);
        snapshot.serviceRunning = true;
        createChannel();
        startForegroundCompat(buildNotification(notificationText()));
        registerUsbReceiver();
        refreshState(true);
        TetherCore.warmUpRoot();
        LogStore.get().info("前台服务已启动" + (isBatteryWhitelisted() ? "（已加入电池白名单）" : ""));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_ENABLE.equals(action)) {
            String src = intent.getStringExtra(EXTRA_SOURCE);
            enable(src == null ? "外部请求" : src);
        } else if (ACTION_REFRESH.equals(action)) {
            refreshState(true);
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        if (usbReceiver != null) {
            try {
                unregisterReceiver(usbReceiver);
            } catch (Throwable ignored) {
            }
            usbReceiver = null;
        }
        snapshot.serviceRunning = false;
        LogStore.get().warn("前台服务被销毁");
        super.onDestroy();
    }

    // ----------------------------------------------------------------- 公共

    public Snapshot getSnapshot() {
        return snapshot;
    }

    public void addListener(Listener l) {
        synchronized (listeners) {
            if (!listeners.contains(l)) {
                listeners.add(l);
            }
        }
        l.onStateChanged(snapshot);
    }

    public void removeListener(Listener l) {
        synchronized (listeners) {
            listeners.remove(l);
        }
    }

    public void refreshState() {
        refreshState(false);
    }

    public void enable(String source) {
        if (TetherCore.isBusy()) {
            LogStore.get().warn("已有任务在执行中，忽略本次请求");
            return;
        }
        LogStore.get().info("收到开启请求（来源：" + source + "）");
        snapshot.busy = true;
        notifyState();
        updateNotification("正在开启…");
        TetherCore.enableAsync(this, (ok, already, msg) -> main.post(() -> {
            snapshot.busy = false;
            snapshot.lastMessage = msg;
            if (ok) {
                if (!already) {
                    LogStore.get().ok("开启流程结束：成功");
                }
                lastFailure = "";
                snapshot.lastOk = System.currentTimeMillis();
            } else {
                lastFailure = msg == null ? "" : msg;
                LogStore.get().err("开启流程结束：失败 - " + msg);
            }
            refreshState(true);
            notifyResult(ok, already, msg);
            updateNotification(notificationText());
        }));
    }

    public void clearLog() {
        LogStore.get().clear();
    }

    // ------------------------------------------------------------- usb 广播

    private void registerUsbReceiver() {
        usbReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (action == null) {
                    return;
                }
                if (action.equals("android.hardware.usb.action.USB_STATE")) {
                    boolean c = intent.getBooleanExtra("connected", false);
                    boolean cfg = intent.getBooleanExtra("configured", false);
                    UsbState.update(c, cfg);
                    snapshot.usbConnected = c;
                    snapshot.usbConfigured = cfg;
                    LogStore.get().info("USB 状态变化：connected=" + c + " configured=" + cfg);
                    refreshState(false);
                    if (c && cfg && Prefs.autoEnable()) {
                        maybeAutoEnable();
                    }
                } else if (action.equals(Intent.ACTION_POWER_CONNECTED)) {
                    LogStore.get().info("电源已连接，检查 USB 状态");
                    refreshState(false);
                    if (UsbState.hostConnected() && Prefs.autoEnable()) {
                        maybeAutoEnable();
                    }
                } else if (action.equals(Intent.ACTION_POWER_DISCONNECTED)) {
                    LogStore.get().info("电源已断开");
                    refreshState(false);
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction("android.hardware.usb.action.USB_STATE");
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        Intent sticky = null;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                sticky = registerReceiver(usbReceiver, f, Context.RECEIVER_EXPORTED);
            } else {
                sticky = registerReceiver(usbReceiver, f);
            }
        } catch (Throwable t) {
            LogStore.get().warn("注册 USB 广播失败：" + t.getMessage());
        }
        if (sticky != null) {
            boolean c = sticky.getBooleanExtra("connected", false);
            boolean cfg = sticky.getBooleanExtra("configured", false);
            UsbState.update(c, cfg);
            snapshot.usbConnected = c;
            snapshot.usbConfigured = cfg;
            LogStore.get().info("当前 USB 状态（sticky）：connected=" + c + " configured=" + cfg);
            if (c && cfg && Prefs.autoEnable()) {
                maybeAutoEnable();
            }
        }
    }

    private void maybeAutoEnable() {
        if (!Prefs.autoEnable()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastAutoAttempt < AUTO_DEBOUNCE_MS) {
            return;
        }
        if (TetherCore.isBusy() || UsbState.tetherActive()) {
            return;
        }
        lastAutoAttempt = now;
        LogStore.get().info("插线自动开启：准备执行");
        enable("插线自动");
    }

    // ---------------------------------------------------------------- 状态

    private volatile boolean refreshing = false;

    private void refreshState(boolean updateUi) {
        main.post(() -> {
            snapshot.usbConnected = UsbState.connected();
            snapshot.usbConfigured = UsbState.configured();
            snapshot.tetherOn = UsbState.tetherActive();
            snapshot.ipv4 = UsbState.tetherIp();
            snapshot.lastOk = Prefs.lastOkTime();
            snapshot.serviceRunning = true;
            notifyState();
        });
        if (refreshing) {
            return;
        }
        refreshing = true;
        TetherCore.detectTetherStateAsync((on, ip) -> main.post(() -> {
            refreshing = false;
            snapshot.tetherOn = on;
            snapshot.ipv4 = ip;
            snapshot.lastOk = Prefs.lastOkTime();
            if (updateUi) {
                updateNotification(notificationText());
                requestTileUpdate();
            }
            notifyState();
        }));
    }

    private void notifyState() {
        List<Listener> copy;
        synchronized (listeners) {
            copy = new ArrayList<>(listeners);
        }
        for (Listener l : copy) {
            try {
                l.onStateChanged(snapshot);
            } catch (Throwable ignored) {
            }
        }
    }

    private void notifyResult(boolean ok, boolean already, String msg) {
        List<Listener> copy;
        synchronized (listeners) {
            copy = new ArrayList<>(listeners);
        }
        for (Listener l : copy) {
            try {
                l.onResult(ok, already, msg);
            } catch (Throwable ignored) {
            }
        }
    }

    private void requestTileUpdate() {
        try {
            TileService.requestListeningState(this,
                    new ComponentName(this, TetherTileService.class));
        } catch (Throwable ignored) {
        }
    }

    // --------------------------------------------------------------- 通知

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                getString(R.string.notif_channel_name), NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(getString(R.string.notif_channel_desc));
        ch.setShowBadge(false);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
    }

    private volatile String lastFailure = "";

    private String notificationText() {
        if (snapshot.busy) {
            return getString(R.string.notif_starting);
        }
        if (snapshot.tetherOn) {
            String ip = snapshot.ipv4;
            return getString(R.string.notif_on) + (ip == null ? "" : " · " + ip);
        }
        if (lastFailure != null && !lastFailure.isEmpty()) {
            return getString(R.string.notif_failed);
        }
        return getString(R.string.notif_off);
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE);
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        try {
            nm.notify(NOTIF_ID, buildNotification(text));
        } catch (Throwable ignored) {
        }
    }

    private void startForegroundCompat(Notification n) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable t) {
            LogStore.get().err("启动前台服务失败：" + t);
            try {
                startForeground(NOTIF_ID, n);
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean isBatteryWhitelisted() {
        try {
            android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------- 静态入口

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, TetherService.class).setAction(ACTION_START);
        startSafely(ctx, i);
    }

    public static void requestEnable(Context ctx, String source) {
        Intent i = new Intent(ctx, TetherService.class)
                .setAction(ACTION_ENABLE)
                .putExtra(EXTRA_SOURCE, source);
        startSafely(ctx, i);
    }

    private static void startSafely(Context ctx, Intent i) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable t) {
            LogStore.get().warn("启动服务失败（可能被系统后台限制）：" + t.getClass().getSimpleName());
        }
    }
}
