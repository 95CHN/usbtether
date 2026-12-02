package com.usbtether.pro;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;

/** USB 连接状态的内存缓存（由前台服务写入，供 UI / 核心引擎读取）。 */
public final class UsbState {

    private static volatile boolean connected;
    private static volatile boolean configured;
    private static volatile long updatedAt;

    private UsbState() {}

    public static void update(boolean c, boolean cfg) {
        connected = c;
        configured = cfg;
        updatedAt = System.currentTimeMillis();
    }

    public static boolean connected() {
        return connected;
    }

    public static boolean configured() {
        return configured;
    }

    public static boolean hostConnected() {
        return connected && configured;
    }

    public static long updatedAt() {
        return updatedAt;
    }

    /** rndis0 接口的 IPv4 地址（没有则返回 null）。 */
    public static String rndisIpv4() {
        try {
            NetworkInterface ni = NetworkInterface.getByName("rndis0");
            if (ni == null) {
                return null;
            }
            List<InetAddress> addrs = Collections.list(ni.getInetAddresses());
            for (InetAddress a : addrs) {
                if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                    return a.getHostAddress();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static volatile boolean tetherOnCache;
    private static volatile String tetherIpCache;

    /** 由 root 命令检测后写入缓存。 */
    public static void setTetherState(boolean on, String ip) {
        tetherOnCache = on;
        tetherIpCache = ip;
    }

    /** 共享是否正在生效（以最近一次检测结果为准）。 */
    public static boolean tetherActive() {
        return tetherOnCache;
    }

    public static String tetherIp() {
        return tetherIpCache;
    }
}
