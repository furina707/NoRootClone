package com.furina.norootclone;

import android.app.Application;

import com.furina.norootclone.manager.LogCollector;
import com.furina.norootclone.sandbox.SlotRuntime;

/** 宿主与所有槽位进程共用的 Application 入口。 */
public class CloneApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        int slot = SlotRuntime.currentSlot(this);
        if (slot >= 0) {
            LogCollector.i("CloneApp", "槽位进程启动 :p" + slot + " pid="
                    + android.os.Process.myPid());
            SlotRuntime.initSlotProcess(this, slot);
        } else {
            LogCollector.i("CloneApp", "宿主进程启动，免 root 多进程虚拟化引擎 uid="
                    + android.os.Process.myUid());
        }
    }
}
