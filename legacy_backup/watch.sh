#!/system/bin/sh
# USB 网络共享守护 —— 设备侧常驻脚本（不需要 APK，也不受手机管家后台管控影响）。
#
# 装到 /data/adb/service.d/usbtether-watch.sh，KernelSU 开机会以 root 异步执行它；
# 它降权到 shell(uid=2000) 跑 TetherCtl.dex 的 watch 循环：
#   USB 主机在位 且 共享没开 -> 调 TetheringManager.startTethering(TETHERING_USB)
# 只有 shell uid 带着 android.permission.TETHER_PRIVILEGED，所以必须 su 2000。
#
# 手动控制（在电脑上）：
#   adb shell su -c 'sh /data/adb/service.d/usbtether-watch.sh start'
#   adb shell su -c 'sh /data/adb/service.d/usbtether-watch.sh stop'
#   adb shell su -c 'sh /data/adb/service.d/usbtether-watch.sh status'
#   adb shell su -c 'tail -f /data/local/tmp/usbtether/watch.log'
#
# 和 App 里的"插线守护"二选一，别同时开，避免两个守护互相抢着 startTethering。

DEX=/data/local/tmp/usbtether/TetherCtl.dex
DIR=/data/local/tmp/usbtether
LOG=$DIR/watch.log
PID=$DIR/watch.pid
MAIN=cn.qoder.usbtether.TetherCtl
INTERVAL=${USBTETHER_INTERVAL:-15}

start() {
    if [ -f "$PID" ] && kill -0 "$(cat "$PID")" 2>/dev/null; then
        echo "already-running pid=$(cat "$PID")"
        return 0
    fi
    [ -f "$DEX" ] || { echo "missing-dex $DEX"; return 1; }
    mkdir -p "$DIR"
    chown -R 2000:2000 "$DIR" 2>/dev/null
    chmod 771 "$DIR" 2>/dev/null
    chmod 644 "$DEX" 2>/dev/null
    restorecon "$DIR" "$DEX" 2>/dev/null
    # setsid + nohup：从 adb 拉起来时不能随 adbd 一起死。
    su 2000 -c "setsid nohup env CLASSPATH=$DEX app_process / $MAIN watch $INTERVAL >> $LOG 2>&1 &" >/dev/null 2>&1
    sleep 1
    pid=$(su 2000 -c "pgrep -f 'app_process.*$MAIN watch'" 2>/dev/null | head -1)
    if [ -n "$pid" ]; then
        echo "$pid" > "$PID"
        echo "started pid=$pid interval=${INTERVAL}s"
    else
        echo "start-failed（看 $LOG）"
        return 1
    fi
}

stop() {
    if [ -f "$PID" ]; then
        kill "$(cat "$PID")" 2>/dev/null
        rm -f "$PID"
    fi
    for p in $(su 2000 -c "pgrep -f 'app_process.*$MAIN watch'" 2>/dev/null); do
        kill "$p" 2>/dev/null
    done
    echo stopped
}

status() {
    if [ -f "$PID" ] && kill -0 "$(cat "$PID")" 2>/dev/null; then
        echo "watch=running pid=$(cat "$PID")"
    else
        echo "watch=stopped"
    fi
    su 2000 -c "CLASSPATH=$DEX app_process / $MAIN status" 2>&1
}

case "${1:-boot}" in
    start|boot|"") start ;;
    stop) stop ;;
    status) status ;;
    restart) stop; start ;;
    *) echo "usage: $0 {start|stop|restart|status}"; exit 2 ;;
esac
