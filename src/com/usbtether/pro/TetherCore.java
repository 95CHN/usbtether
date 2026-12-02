package com.usbtether.pro;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * USB 网络共享执行引擎。
 *
 * 开启策略（按顺序）：
 *  1. 已开启（rndis0 有 IPv4）→ 直接成功，不打扰系统；
 *  2. 主路径：以 shell(uid=2000) 身份运行 app_process 加载 TetherCli，
 *     反射调用 TetheringManager.startTethering(TETHERING_USB)；
 *  3. 兜底：root 执行 svc usb setFunctions rndis,adb，触发系统重新枚举并自愈。
 *
 * 所有命令串行执行，避免并发重复调用。
 */
public final class TetherCore {

    public interface Callback {
        /**
         * @param ok      是否成功
         * @param already 是否本来就已经开启
         * @param message 简短结果描述
         */
        void onResult(boolean ok, boolean already, String message);
    }

    public interface Progress {
        void onProgress(String line);
    }

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tether-core");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);
    private static volatile int sRootState = 0; // 0 未知 1 可用 -1 不可用

    private TetherCore() {}

    public static boolean isBusy() {
        return BUSY.get();
    }

    /** 0=未知 1=可用 -1=不可用 */
    public static int rootState() {
        return sRootState;
    }

    public static void warmUpRoot() {
        EXEC.execute(() -> {
            String out = runRoot("id", 40);
            if (out != null && out.contains("uid=0")) {
                if (sRootState != 1) {
                    LogStore.get().ok("Root 权限就绪（KernelSU）");
                }
                sRootState = 1;
            } else {
                sRootState = -1;
                LogStore.get().warn("Root 检测输出: " + oneLine(out));
                LogStore.get().warn("Root 权限暂不可用，请在弹出的 KernelSU 授权框中允许本应用");
            }
        });
    }

    public interface TetherStateCallback {
        void onState(boolean on, String ip);
    }

    /** 用 root 命令检测 rndis0 是否已拿到 IPv4（即共享生效），结果写入 UsbState 缓存。 */
    public static void detectTetherStateAsync(TetherStateCallback cb) {
        new Thread(() -> {
            String ip = detectTetherNow();
            if (cb != null) {
                cb.onState(ip != null, ip);
            }
        }, "tether-detect").start();
    }

    /** 同步检测（后台线程使用）：返回 IPv4 地址，未开启返回 null。 */
    public static String detectTetherNow() {
        String out = runRoot("ip -4 -br addr show rndis0 2>/dev/null", 15);
        String ip = null;
        if (out != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3})").matcher(out);
            if (m.find()) {
                ip = m.group(1);
            }
        }
        UsbState.setTetherState(ip != null, ip);
        return ip;
    }

    public static void enableAsync(Context ctx, Callback cb) {
        enableAsync(ctx, cb, null);
    }

    public static void enableAsync(Context ctx, Callback cb, Progress progress) {
        final Context app = ctx.getApplicationContext();
        if (!BUSY.compareAndSet(false, true)) {
            cb.onResult(false, false, "正在执行中，请稍候");
            return;
        }
        EXEC.execute(() -> {
            try {
                doEnable(app, cb, progress);
            } catch (Throwable t) {
                LogStore.get().err("执行异常：" + t.getClass().getSimpleName() + ": " + t.getMessage());
                cb.onResult(false, false, "执行异常：" + t.getMessage());
            } finally {
                BUSY.set(false);
            }
        });
    }

    /** 只读诊断：异步采集状态文本。 */
    public static void diagnoseAsync(Context ctx, Callback cb) {
        final Context app = ctx.getApplicationContext();
        EXEC.execute(() -> {
            LogStore log = LogStore.get();
            log.info("开始收集诊断信息");
            log.info("USB: connected=" + UsbState.connected() + " configured=" + UsbState.configured());
            String ip = UsbState.tetherIp();
            log.info("rndis0 IPv4: " + (ip == null ? "无" : ip));
            String id = runRoot("id", 30);
            log.info("root id: " + oneLine(id));
            String fn = runRoot("svc usb getFunctions", 15);
            log.info("svc usb getFunctions: " + oneLine(fn));
            String rnd = runRoot("ip -br addr show rndis0", 15);
            log.info("ip rndis0: " + oneLine(rnd));
            String tet = runRoot("dumpsys tethering | grep -E 'Tether state|rndis0|Upstream' | head -8", 20);
            log.info("tethering: " + oneLine(tet));
            cb.onResult(true, false, "诊断完成，详见日志");
        });
    }

    
    private static void emit(Progress p, String line) {
        if (p != null) {
            try {
                p.onProgress(line);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void doEnable(Context ctx, Callback cb, Progress progress) {
        LogStore log = LogStore.get();
        long t0 = System.currentTimeMillis();
        log.info("──────── 开始开启 USB 网络共享 ────────");

        // 0. 已开启则直接成功
        String ip0 = detectTetherNow();
        if (ip0 != null) {
            String ip = ip0;
            log.ok("检测到共享已开启（rndis0 " + ip + "），无需重复操作");
            Prefs.setLastOkTime(System.currentTimeMillis());
            cb.onResult(true, true, "共享已开启（" + ip + "）");
            return;
        }

        // 1. Root 检查
        emit(progress, "检查 Root 权限");
        log.info("检查 Root 权限…");
        String id = runRoot("id", 40);
        if (id == null) {
            log.err("执行 su 失败：无法启动 su 进程");
            cb.onResult(false, false, "无法执行 su");
            return;
        }
        if (!id.contains("uid=0")) {
            sRootState = -1;
            log.err("未取得 Root：请在弹出的 KernelSU 授权框点“允许”");
            cb.onResult(false, false, "Root 未授权");
            return;
        }
        sRootState = 1;
        log.ok("Root 权限正常");

        // 2. USB 连接提示
        if (!UsbState.hostConnected()) {
            log.warn("当前未检测到 USB 已连接电脑，仍会尝试执行（插上后会自动重试）");
        }

        // 3. 主路径：app_process + TetheringManager
        emit(progress, "调用 TetheringManager.startTethering(TETHERING_USB)");
        String apk = ctx.getPackageCodePath();
        String cli = "CLASSPATH=" + apk + " /system/bin/app_process / " + TetherCli.class.getName() + " enable";
        log.info("主路径：su 2000 -> app_process TetherCli enable");
        String out = runRoot("su 2000 -c '" + cli + "'", 60);
        String result = findResult(out);
        if (out != null) {
            for (String line : out.split("\n")) {
                String s = line.trim();
                if (!s.isEmpty()) {
                    emit(progress, s);
                }
            }
        }
        boolean mainOk = result != null && (result.startsWith("RESULT=ok") || result.startsWith("RESULT=already"));
        if (mainOk) {
            log.ok("主路径返回：" + result);
            if (waitActive(8000)) {
                Prefs.setLastOkTime(System.currentTimeMillis());
                log.ok("开启成功，耗时 " + (System.currentTimeMillis() - t0) + " ms，rndis0=" + UsbState.tetherIp());
                cb.onResult(true, false, "开启成功");
                return;
            }
            log.warn("主路径已返回成功，但 rndis0 尚未就绪，继续验证…");
        } else {
            String why = result == null ? "无输出（可能超时）" : result;
            log.warn("主路径未成功：" + why);
        }

        // 4. 兜底：重新设置 USB functions，让系统重新枚举并触发 tethering 自愈
        emit(progress, "兜底：svc usb setFunctions rndis,adb");
        log.info("兜底：svc usb setFunctions rndis,adb");
        String fb = runRoot("svc usb setFunctions rndis,adb", 30);
        if (fb != null && !fb.trim().isEmpty()) {
            log.info("兜底输出：" + oneLine(fb));
        }
        if (waitActive(10000)) {
            Prefs.setLastOkTime(System.currentTimeMillis());
            log.ok("兜底路径成功，rndis0=" + UsbState.tetherIp());
            cb.onResult(true, false, "开启成功（兜底路径）");
            return;
        }

        // 5. 失败
        String msg;
        if (result != null && result.startsWith("RESULT=failed")) {
            msg = result.substring("RESULT=".length());
        } else {
            msg = "未能开启共享，请查看日志或尝试在系统设置中手动开启一次";
        }
        log.err("开启失败：" + msg);
        cb.onResult(false, false, msg);
    }

    private static boolean waitActive(long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            if (detectTetherNow() != null) {
                return true;
            }
            try {
                Thread.sleep(600);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return detectTetherNow() != null;
    }

    public static String findResult(String out) {
        if (out == null) {
            return null;
        }
        String last = null;
        for (String line : out.split("\n")) {
            String s = line.trim();
            if (s.startsWith("RESULT=")) {
                last = s;
            }
        }
        return last;
    }

    public static String oneLine(String s) {
        if (s == null) {
            return "(null)";
        }
        String t = s.replace('\n', ' ').trim();
        if (t.length() > 300) {
            t = t.substring(0, 300) + "…";
        }
        return t;
    }

    // ---------------------------------------------------------------- shell

    /** 以 root 身份执行一条 shell 命令，返回合并的 stdout/stderr（失败返回 null）。 */
    public static String runRoot(String command, int timeoutSec) {
        return run(new String[]{"su", "-c", command}, timeoutSec);
    }

    public static String run(String[] cmd, int timeoutSec) {
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            p = pb.start();
            final StringBuilder sb = new StringBuilder();
            final Process fp = p;
            Thread reader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(fp.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line).append('\n');
                    }
                } catch (Throwable ignored) {
                }
            }, "tether-shell-reader");
            reader.setDaemon(true);
            reader.start();
            boolean done = p.waitFor(timeoutSec, TimeUnit.SECONDS);
            if (!done) {
                p.destroyForcibly();
                reader.join(1500);
                return sb.length() == 0 ? null : sb.toString();
            }
            reader.join(3000);
            return sb.toString();
        } catch (Throwable t) {
            if (p != null) {
                p.destroyForcibly();
            }
            return "EXEC_ERROR " + t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }
}
