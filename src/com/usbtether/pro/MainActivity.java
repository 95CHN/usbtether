package com.usbtether.pro;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** MIUIX 风格主界面。 */
public class MainActivity extends Activity implements TetherService.Listener {

    private ScrollView scroll;
    private View dot;
    private TextView statusTitle;
    private TextView statusDetail;
    private TextView statusDetail2;
    private TextView rootBadge;
    private TextView btnEnable;
    private Switch switchAuto;
    private Switch switchKeep;
    private TextView btnClear;
    private ScrollView logScroll;
    private TextView logText;

    private final Handler main = new Handler(Looper.getMainLooper());
    private TetherService service;
    private boolean bound;
    private boolean updatingSwitches = false;

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((TetherService.LocalBinder) binder).service();
            bound = true;
            if (service != null) {
                service.addListener(MainActivity.this);
                applySnapshot(service.getSnapshot());
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            bound = false;
        }
    };

    private final LogStore.Listener logListener = this::renderLogs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Prefs.init(this);
        LogStore.init(this);
        setContentView(R.layout.activity_main);

        scroll = findViewById(R.id.scroll);
        dot = findViewById(R.id.dot);
        statusTitle = findViewById(R.id.status_title);
        statusDetail = findViewById(R.id.status_detail);
        statusDetail2 = findViewById(R.id.status_detail2);
        rootBadge = findViewById(R.id.root_badge);
        btnEnable = findViewById(R.id.btn_enable);
        switchAuto = findViewById(R.id.switch_auto);
        switchKeep = findViewById(R.id.switch_keep);
        btnClear = findViewById(R.id.btn_clear);
        logScroll = findViewById(R.id.log_scroll);
        logText = findViewById(R.id.log_text);

        setupSwitches();
        setupButtons();

        TetherService.start(this);
        TetherCore.warmUpRoot();
        requestNotifPermission();
        renderLogs();
        refreshLocalState();
        refreshRootBadgeDelayed(1200);
    }

    @Override
    protected void onStart() {
        super.onStart();
        LogStore.get().register(logListener);
        try {
            bindService(new Intent(this, TetherService.class), conn, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) {
            LogStore.get().warn("绑定服务失败：" + t.getMessage());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshLocalState();
        if (service != null) {
            applySnapshot(service.getSnapshot());
            service.refreshState();
        }
        refreshRootBadgeDelayed(300);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        refreshLocalState();
    }

    @Override
    protected void onStop() {
        LogStore.get().unregister(logListener);
        if (bound) {
            try {
                if (service != null) {
                    service.removeListener(this);
                }
                unbindService(conn);
            } catch (Throwable ignored) {
            }
            bound = false;
            service = null;
        }
        super.onStop();
    }

    // ------------------------------------------------------------- 交互绑定

    private void setupSwitches() {
        updatingSwitches = true;
        switchAuto.setChecked(Prefs.autoEnable());
        switchKeep.setChecked(Prefs.keepAlive());
        updatingSwitches = false;

        switchAuto.setOnCheckedChangeListener((b, checked) -> {
            if (updatingSwitches) {
                return;
            }
            Prefs.setAutoEnable(checked);
            LogStore.get().info(checked ? "已开启：插线自动开启" : "已关闭：插线自动开启");
            if (checked && UsbState.hostConnected() && !UsbState.tetherActive()) {
                Toast.makeText(this, "检测到已插线，正在尝试开启…", Toast.LENGTH_SHORT).show();
                TetherService.requestEnable(this, "开启自动开关");
            }
        });

        switchKeep.setOnCheckedChangeListener((b, checked) -> {
            if (updatingSwitches) {
                return;
            }
            Prefs.setKeepAlive(checked);
            LogStore.get().info(checked ? "已开启后台保活" : "已关闭后台保活（服务可能被系统回收）");
            if (checked) {
                TetherService.start(this);
            } else {
                try {
                    stopService(new Intent(this, TetherService.class));
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private void setupButtons() {
        btnEnable.setOnClickListener(v -> {
            if (UsbState.tetherActive()) {
                Toast.makeText(this, R.string.toast_already, Toast.LENGTH_SHORT).show();
                if (service != null) {
                    service.refreshState();
                } else {
                    refreshLocalState();
                }
                return;
            }
            if (TetherCore.isBusy()) {
                Toast.makeText(this, "正在执行中，请稍候…", Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(this, R.string.toast_working, Toast.LENGTH_SHORT).show();
            if (service != null) {
                service.enable("主界面按钮");
            } else {
                TetherService.requestEnable(this, "主界面按钮");
            }
        });

        btnClear.setOnClickListener(v -> {
            LogStore.get().clear();
            Toast.makeText(this, "日志已清空", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_battery).setOnClickListener(v -> openBatteryWhitelist());
        findViewById(R.id.btn_autostart).setOnClickListener(v -> openAutoStartSettings());
        findViewById(R.id.btn_diag).setOnClickListener(v -> {
            Toast.makeText(this, "正在收集诊断信息…", Toast.LENGTH_SHORT).show();
            TetherCore.diagnoseAsync(this, (ok, already, msg) ->
                    main.post(() -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()));
        });
    }

    private void openBatteryWhitelist() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable t2) {
                Toast.makeText(this, "无法打开电池优化设置", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void openAutoStartSettings() {
        try {
            Intent i = new Intent().setComponent(new ComponentName("com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"));
            startActivity(i);
        } catch (Throwable t) {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Throwable t2) {
                Toast.makeText(this, "当前系统没有可用的自启动设置页", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void requestNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                try {
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // -------------------------------------------------------------- 状态渲染

    @Override
    public void onStateChanged(TetherService.Snapshot s) {
        runOnUiThread(() -> applySnapshot(s));
    }

    @Override
    public void onResult(boolean ok, boolean already, String message) {
        runOnUiThread(() -> {
            if (ok) {
                Toast.makeText(this, already ? R.string.toast_already : R.string.toast_ok,
                        Toast.LENGTH_SHORT).show();
            } else {
                lastFailure = message == null ? "" : message;
                Toast.makeText(this, getString(R.string.toast_fail) + "：" + message,
                        Toast.LENGTH_LONG).show();
            }
            if (ok) {
                lastFailure = "";
            }
            renderLogs();
        });
    }

    private void refreshLocalState() {
        updateStatus(UsbState.tetherActive(), UsbState.tetherIp(),
                UsbState.hostConnected(), TetherCore.isBusy());
        renderLogs();
        TetherCore.detectTetherStateAsync((on, ip) -> main.post(() ->
                updateStatus(on, ip, UsbState.hostConnected(), TetherCore.isBusy())));
    }

    private String lastFailure = "";

    private void applySnapshot(TetherService.Snapshot s) {
        if (s == null) {
            refreshLocalState();
            return;
        }
        updateStatus(s.tetherOn, s.ipv4, s.usbConnected && s.usbConfigured, s.busy);
    }

    private void updateStatus(boolean tetherOn, String ip, boolean usbOn, boolean busy) {
        Drawable dotBg = getDrawable(R.drawable.bg_dot);
        dotBg.setTint(getColor(tetherOn ? R.color.success : R.color.status_dot_off));
        dot.setBackground(dotBg);

        statusTitle.setText(tetherOn ? R.string.status_tether_on : R.string.status_tether_off);
        if (tetherOn) {
            statusDetail.setText("rndis0 · " + (ip == null ? "已就绪" : ip));
            statusDetail2.setText(usbOn ? "USB 已连接电脑 · 电脑可以上网" : "USB 状态未知 · 共享运行中");
        } else {
            if (usbOn) {
                statusDetail.setText("已连接电脑，等待开启共享");
                statusDetail2.setText("点击下方按钮立即开启");
            } else {
                statusDetail.setText("未检测到 USB 连接电脑");
                statusDetail2.setText("插上数据线后会自动检测");
            }
        }
        if (!tetherOn && lastFailure != null && !lastFailure.isEmpty()) {
            statusDetail2.setText("最近一次失败：" + lastFailure);
            statusDetail2.setTextColor(getColor(R.color.danger));
        } else {
            statusDetail2.setTextColor(getColor(R.color.text_secondary));
        }
        btnEnable.setEnabled(!busy);
        btnEnable.setAlpha(busy ? 0.6f : 1f);
        btnEnable.setText(busy ? R.string.btn_enabling : R.string.btn_enable);
    }

    private void refreshRootBadgeDelayed(long delay) {
        main.postDelayed(this::refreshRootBadge, delay);
    }

    private void refreshRootBadge() {
        int st = TetherCore.rootState();
        if (st == 1) {
            rootBadge.setText(R.string.status_root_ready);
            rootBadge.setTextColor(getColor(R.color.success));
        } else if (st == -1) {
            rootBadge.setText(R.string.status_root_missing);
            rootBadge.setTextColor(getColor(R.color.danger));
        } else {
            rootBadge.setText("Root 检测中…");
            rootBadge.setTextColor(getColor(R.color.text_secondary));
        }
    }

    private void renderLogs() {
        List<LogStore.Entry> lines = LogStore.get().snapshot();
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int colorInfo = getColor(R.color.log_text);
        int colorOk = getColor(R.color.log_ok);
        int colorWarn = getColor(R.color.log_warn);
        int colorErr = getColor(R.color.log_err);
        for (LogStore.Entry e : lines) {
            int start = sb.length();
            sb.append(e.formatted());
            int color = colorInfo;
            if (e.level == LogStore.Level.OK) {
                color = colorOk;
            } else if (e.level == LogStore.Level.WARN) {
                color = colorWarn;
            } else if (e.level == LogStore.Level.ERR) {
                color = colorErr;
            }
            sb.setSpan(new ForegroundColorSpan(color), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append('\n');
        }
        if (sb.length() == 0) {
            logText.setText(R.string.log_empty);
            logText.setTextColor(getColor(R.color.log_time));
        } else {
            logText.setText(sb);
        }
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }
}
