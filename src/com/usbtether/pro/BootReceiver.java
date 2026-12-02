package com.usbtether.pro;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机 / 应用更新后尝试拉起前台服务（尽力而为，失败等待用户打开应用）。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (action == null) {
            return;
        }
        if (!Prefs.autoEnable() && !Prefs.keepAlive()) {
            return;
        }
        TetherService.start(context);
        // 开机时如果 USB 已连接，服务启动后会通过 sticky 广播感知并自动执行
    }
}
