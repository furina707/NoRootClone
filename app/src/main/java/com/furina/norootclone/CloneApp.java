package com.furina.norootclone;

import android.app.Application;

import com.furina.norootclone.manager.LogCollector;

/** 宿主进程入口，仅做全局日志初始化；所有沙箱钩子在启动分身时按需安装。 */
public class CloneApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        LogCollector.i("CloneApp", "NoRootClone 启动，运行在普通用户态进程 uid="
                + android.os.Process.myUid());
    }
}
