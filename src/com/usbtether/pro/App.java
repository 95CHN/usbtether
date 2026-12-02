package com.usbtether.pro;

import android.app.Application;

/** 应用入口：初始化日志与配置。 */
public class App extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        Prefs.init(this);
        LogStore.init(this);
        LogStore.get().add(LogStore.Level.INFO, "应用启动");
    }
}
