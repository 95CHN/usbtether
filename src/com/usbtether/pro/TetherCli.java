package com.usbtether.pro;

import java.io.File;
import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * app_process 入口：以 shell(uid=2000) 身份反射调用系统 TetheringManager。
 *
 * 为什么需要它：普通应用没有 TETHER_PRIVILEGED 权限，无法调用 startTethering；
 * 而 shell 身份持有该权限。App 通过 root 执行：
 *   su 2000 -c "CLASSPATH=<apk> /system/bin/app_process / com.usbtether.pro.TetherCli enable"
 *
 * 本类必须完全自包含（不依赖 App/LogStore 等 Android 组件），才能在 app_process 环境加载。
 */
public final class TetherCli {

    private static final String TAG = "TetherCli";
    private static Object sContext;

    private TetherCli() {}

    public static void main(String[] args) {
        String cmd = args != null && args.length > 0 ? args[0] : "status";
        int code = 1;
        try {
            try {
                Class.forName("android.os.Looper").getMethod("prepareMainLooper").invoke(null);
            } catch (Throwable ignored) {
            }
            out("UID=" + androidUid());
            Object system = systemContext();
            sContext = shellContext(system);
            out("CTX=" + packageNameOf(sContext));
            if ("enable".equals(cmd)) {
                code = enable(sContext);
            } else {
                code = status(sContext);
            }
        } catch (Throwable t) {
            out("ERROR " + rootCause(t));
            out("RESULT=failed:exception " + rootCause(t));
            code = 3;
        }
        System.out.flush();
        System.exit(code);
    }

    private static int status(Object ctx) throws Exception {
        Object mgr = tetheringManager(ctx);
        String[] ifaces = tetheredIfaces(mgr);
        out("IFACES=" + Arrays.toString(ifaces));
        boolean active = isTetheredFor(ifaces, "usb");
        out("RESULT=" + (active ? "active" : "inactive"));
        return active ? 0 : 1;
    }

    private static int enable(Object ctx) throws Exception {
        Object mgr = tetheringManager(ctx);
        String[] ifaces = tetheredIfaces(mgr);
        out("IFACES=" + Arrays.toString(ifaces));
        if (isTetheredFor(ifaces, "usb")) {
            out("RESULT=already-active");
            return 0;
        }
        Object request = buildRequest(typeOf(mgr, "usb"));
        String r;
        try {
            r = startViaCallback(mgr, request);
        } catch (Throwable t) {
            out("RESULT=failed:" + rootCause(t) + " " + explain(rootCause(t)));
            return 2;
        }
        if (r.startsWith("error")) {
            out("RESULT=failed:" + r + " " + explain(r));
            return 2;
        }
        out("RESULT=ok " + r);
        return 0;
    }

    // ------------------------------------------------------------ tethering

    private static Object tetheringManager(Object ctx) throws Exception {
        Object m = ctx.getClass().getMethod("getSystemService", String.class).invoke(ctx, "tethering");
        if (m == null) {
            throw new IllegalStateException("no tethering service");
        }
        return m;
    }

    private static int typeOf(Object mgr, String kind) {
        String field = "usb".equals(kind) ? "TETHERING_USB"
                : ("wifi".equals(kind) ? "TETHERING_WIFI" : "TETHERING_BLUETOOTH");
        int fallback = "usb".equals(kind) ? 0 : ("wifi".equals(kind) ? 1 : 2);
        try {
            return mgr.getClass().getField(field).getInt(null);
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static String[] tetheredIfaces(Object mgr) {
        try {
            Object r = mgr.getClass().getMethod("getTetheredIfaces").invoke(mgr);
            if (r instanceof String[]) {
                return (String[]) r;
            }
        } catch (Throwable ignored) {
        }
        return new String[0];
    }

    private static boolean isTetheredFor(String[] ifaces, String kind) {
        for (String raw : ifaces) {
            if (raw == null) {
                continue;
            }
            String s = raw.toLowerCase();
            if ("usb".equals(kind)) {
                if (s.startsWith("rndis") || s.startsWith("usb") || s.startsWith("ncm")) {
                    return true;
                }
            } else if ("wifi".equals(kind)) {
                if (s.startsWith("wlan") || s.startsWith("ap") || s.startsWith("softap")) {
                    return true;
                }
            } else if (s.startsWith("bt-pan")) {
                return true;
            }
        }
        return false;
    }

    private static Object buildRequest(int type) throws Exception {
        Class<?> b = Class.forName("android.net.TetheringManager$TetheringRequest$Builder");
        Object builder = b.getConstructor(int.class).newInstance(type);
        builder = setIfPresent(builder, "setShouldAutoShutdown", false);
        builder = setIfPresent(builder, "setExemptFromEntitlementCheck", true);
        builder = setIfPresent(builder, "setShowProvisioningErrorUi", false);
        Object request = b.getMethod("build").invoke(builder);
        try {
            request.getClass().getMethod("setPackageName", String.class).invoke(request, "com.android.shell");
        } catch (Throwable ignored) {
        }
        return request;
    }

    private static Object setIfPresent(Object obj, String name, boolean v) {
        try {
            Object r = obj.getClass().getMethod(name, boolean.class).invoke(obj, v);
            if (r != null && r.getClass() == obj.getClass()) {
                return r;
            }
        } catch (Throwable ignored) {
        }
        return obj;
    }

    private static String startViaCallback(Object mgr, Object request) throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final StringBuilder result = new StringBuilder();
        Class<?> cbCls = Class.forName("android.net.TetheringManager$StartTetheringCallback");
        InvocationHandler handler = (proxy, method, args) -> {
            String name = method.getName();
            if ("onTetheringStarted".equals(name)) {
                result.append("ok");
            } else if ("onTetheringFailed".equals(name)) {
                result.append("error=").append(args != null && args.length > 0 ? args[0] : "?");
            } else {
                return null;
            }
            latch.countDown();
            return null;
        };
        Object callback = Proxy.newProxyInstance(cbCls.getClassLoader(), new Class<?>[]{cbCls}, handler);
        Executor executor = Runnable::run;
        Method start = find3Arg(mgr.getClass(), request.getClass(), cbCls);
        if (start == null) {
            throw new NoSuchMethodException("startTethering(request, executor, callback)");
        }
        try {
            start.invoke(mgr, request, executor, callback);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("startTethering threw: " + rootCause(e), e);
        }
        latch.await(15, TimeUnit.SECONDS);
        String r = result.length() == 0 ? "no-callback" : result.toString();
        if (r.startsWith("error")) {
            return r;
        }
        // 等待接口就绪
        long end = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < end) {
            String[] ifaces = tetheredIfaces(mgr);
            if (ifaces.length > 0) {
                return r + "(ifaces=" + Arrays.toString(ifaces) + ")";
            }
            Thread.sleep(400);
        }
        return r + "(" + "no-iface-yet" + ")";
    }

    private static Method find3Arg(Class<?> cls, Class<?> reqCls, Class<?> cbCls) {
        for (Method m : cls.getMethods()) {
            if (!"startTethering".equals(m.getName())) {
                continue;
            }
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 3 && p[0].isAssignableFrom(reqCls) && p[2].isAssignableFrom(cbCls)) {
                return m;
            }
        }
        return null;
    }

    private static String errorName(Class<?> cls, String s) {
        try {
            int code = Integer.parseInt(s.substring(s.indexOf('=') + 1).trim().split("[^0-9-]")[0]);
            ArrayList<String> names = new ArrayList<>();
            for (Field f : cls.getFields()) {
                if (f.getName().startsWith("TETHER_ERROR") && f.getType() == int.class && f.getInt(null) == code) {
                    names.add(f.getName());
                }
            }
            return names.isEmpty() ? "" : "(" + names.get(0) + ")";
        } catch (Throwable t) {
            return "";
        }
    }

    private static String explain(String s) {
        if (s == null) {
            return "";
        }
        if (s.contains("=14")) {
            return "(TETHER_ERROR_NO_CHANGE_TETHERING_PERMISSION: 调用身份缺少 TETHER_PRIVILEGED)";
        }
        if (s.contains("=18")) {
            return "(已存在 pending 的共享请求，先停再开)";
        }
        if (s.contains("=3")) {
            return "(设备/运营商不支持 USB 共享)";
        }
        if (s.contains("=8")) {
            return "(权限不足：调用身份不是 shell/root)";
        }
        if (s.contains("=10")) {
            return "(provisioning 未配置)";
        }
        return "";
    }

    private static String rootCause(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) {
            c = c.getCause();
        }
        return c.getClass().getName() + ": " + c.getMessage();
    }

    // --------------------------------------------------------------- context

    private static Object systemContext() throws Exception {
        try {
            Class.forName("android.os.Looper").getMethod("prepareMainLooper").invoke(null);
        } catch (Throwable ignored) {
        }
        Class<?> at = Class.forName("android.app.ActivityThread");
        Object thread = at.getMethod("systemMain").invoke(null);
        return at.getMethod("getSystemContext").invoke(thread);
    }

    private static Object shellContext(Object system) {
        Object c = tryShellAppContext(system, "com.android.shell");
        if (c != null && "com.android.shell".equals(packageNameOf(c))) {
            return c;
        }
        out("WARN: 无法构造 shell context，回退 systemContext");
        return system;
    }

    private static Object tryShellAppContext(Object system, String pkg) {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = at.getMethod("currentActivityThread").invoke(null);
            Object pm = null;
            for (String m : new String[]{"getPackageManager", "getPM"}) {
                try {
                    pm = at.getMethod(m).invoke(null);
                    break;
                } catch (Throwable t) {
                    try {
                        Method dm = at.getDeclaredMethod(m);
                        dm.setAccessible(true);
                        pm = dm.invoke(null);
                        break;
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (pm == null) {
                return null;
            }
            Object ai = tryCall(pm.getClass(), pm, "getApplicationInfo", new Object[]{pkg, 0L, 0});
            if (ai == null) {
                return null;
            }
            Object compat = null;
            try {
                compat = Class.forName("android.content.res.CompatibilityInfo")
                        .getField("DEFAULT_COMPATIBILITY_INFO").get(null);
            } catch (Throwable ignored) {
            }
            Object loaded = compat == null
                    ? tryCall(at, thread, "getPackageInfoNoCheck", new Object[]{ai})
                    : tryCall(at, thread, "getPackageInfoNoCheck", new Object[]{ai, compat});
            if (loaded == null) {
                return null;
            }
            Class<?> ci = Class.forName("android.app.ContextImpl");
            Object ctx = tryCall(ci, null, "createAppContext", new Object[]{thread, loaded, pkg});
            if (ctx == null) {
                ctx = tryCall(ci, null, "createAppContext", new Object[]{thread, loaded});
            }
            if (ctx != null) {
                return ctx;
            }
            if (setField(system, "mPackageInfo", loaded)
                    && setField(system, "mBasePackageName", pkg)
                    && pkg.equals(packageNameOf(system))) {
                return system;
            }
            return null;
        } catch (Throwable t) {
            out("WARN: shell context 异常 " + rootCause(t));
            return null;
        }
    }

    private static Object tryCall(Class<?> cls, Object target, String name, Object[] args) {
        Method candidate = null;
        Method[] methods;
        try {
            ArrayList<Method> all = new ArrayList<>();
            Collections.addAll(all, cls.getMethods());
            Collections.addAll(all, cls.getDeclaredMethods());
            methods = all.toArray(new Method[0]);
        } catch (Throwable t) {
            methods = cls.getMethods();
        }
        for (Method m : methods) {
            if (m.getName().equals(name) && m.getParameterTypes().length == args.length) {
                if (java.lang.reflect.Modifier.isPublic(m.getModifiers())) {
                    candidate = m;
                    break;
                }
                if (candidate == null) {
                    candidate = m;
                }
            }
        }
        if (candidate == null) {
            return null;
        }
        Class<?>[] p = candidate.getParameterTypes();
        Object[] converted = new Object[p.length];
        for (int i = 0; i < p.length; i++) {
            converted[i] = adapt(p[i], args[i]);
            if (converted[i] == null && p[i].isPrimitive()) {
                return null;
            }
        }
        try {
            candidate.setAccessible(true);
            return candidate.invoke(target, converted);
        } catch (Throwable t) {
            out("WARN: " + name + " 失败 " + rootCause(t));
            return null;
        }
    }

    private static Object adapt(Class<?> cls, Object v) {
        if (v == null) {
            return null;
        }
        if (cls.isInstance(v)) {
            return v;
        }
        if (cls == String.class) {
            return String.valueOf(v);
        }
        if (v instanceof Number) {
            Number n = (Number) v;
            if (cls == long.class || cls == Long.class) return n.longValue();
            if (cls == int.class || cls == Integer.class) return n.intValue();
            if (cls == short.class) return n.shortValue();
            if (cls == byte.class) return n.byteValue();
        }
        try {
            return cls.cast(v);
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean setField(Object obj, String name, Object value) {
        for (Class<?> c = obj.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                f.set(obj, value);
                return true;
            } catch (NoSuchFieldException e) {
                // next
            } catch (Throwable t) {
                return false;
            }
        }
        return false;
    }

    private static String packageNameOf(Object ctx) {
        try {
            try {
                return String.valueOf(ctx.getClass().getMethod("getOpPackageName").invoke(ctx));
            } catch (Throwable t) {
                return String.valueOf(ctx.getClass().getMethod("getPackageName").invoke(ctx));
            }
        } catch (Throwable t) {
            return "?";
        }
    }

    private static String androidUid() {
        try {
            return String.valueOf(Class.forName("android.os.Process").getMethod("myUid").invoke(null));
        } catch (Throwable t) {
            return "?";
        }
    }

    private static void out(String s) {
        System.out.println(s);
        System.out.flush();
    }

    // 保留但不使用的辅助（便于调试时读取 sysfs）
    @SuppressWarnings("unused")
    private static String readFirst(String path) {
        try {
            File f = new File(path);
            if (f.isDirectory()) {
                return f.getAbsolutePath();
            }
            BufferedReader r = new BufferedReader(new FileReader(f));
            String line = r.readLine();
            r.close();
            return line == null ? null : line.trim();
        } catch (Throwable t) {
            return null;
        }
    }
}
