package com.furina.norootclone.sandbox;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** 预留给后续版本的 Service 占坑组件。 */
public class StubService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
