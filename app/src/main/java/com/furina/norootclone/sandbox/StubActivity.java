package com.furina.norootclone.sandbox;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

/**
 * Manifest 占坑 Activity。正常情况下 Instrumentation 会在实例化阶段替换为
 * 目标 APK 的真实 Activity；只有钩子失效时才会进入本类的 onCreate 显示诊断信息。
 */
public class StubActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView tv = new TextView(this);
        tv.setText("占坑兜底：Instrumentation 钩子未生效，请查看诊断日志。");
        tv.setPadding(32, 32, 32, 32);
        setContentView(tv);
    }
}
