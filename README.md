# NoRootClone Lite · 免 Root / 免 ADB 应用分身

一个**纯 Java、无 native Hook、不需要 root、不需要 ADB、不需要 Shizuku / Xposed / LSPosed** 的 Android 应用分身原型。

面向 **Android 8–10**（也面向更高版本做尽力兼容），只做一件事：把已安装应用的 APK 复制到宿主私有目录，在宿主进程内加载运行，并为每个分身分配独立的数据目录。不做指纹伪造、不做反检测、不做系统级隔离。

## 为什么是这套架构

在「无 root + 无 ADB + Android 10 以下」三个条件下：

- 系统多用户 / Work Profile 需要 `pm create-user` / `pm install-existing` 等 shell 权限，只能靠 root 或 ADB；Shizuku 在 Android 11 以下也必须先连电脑用 ADB 启动（无线调试是 Android 11 才引入的）→ **不可行**
- 厂商自带「应用分身」第三方 App 无法程序化调用 → **不可行**
- **进程内虚拟化（占坑 + ClassLoader + 沙箱 Context）** 只需要普通应用权限，且 Android 5–10 正是 VirtualApp / DroidPlugin 类技术最成熟的区间（隐藏 API 限制从 Android 9 才有，Android 9/10 用 Java 反射即可豁免）→ **唯一可行**

## 原理

```
用户点击「启动分身」
   │
   ├─ 1. HiddenApi.unseal()  (Android 9/10 Java 反射豁免隐藏 API；Android 8 自动跳过)
   │
   ├─ 2. DexInjector
   │     合并目标 APK 的 dexElements 到宿主 ClassLoader + AssetManager.addAssetPath
   │
    ├─ 3. SandboxInstrumentation.install()
    │     从 ContextImpl.mMainThread 获取 ActivityThread 并替换 mInstrumentation
    │
    └─ 4. 后台线程 startActivity(StubActivity)
          系统只校验 Manifest 中声明的 StubActivity（AMS 通过），
          Instrumentation.newActivity() 将其实例化为真实目标 Activity，
          execStartActivity() 全量占坑路由目标应用内部跳转，
          callActivityOnCreate() 注入 SandboxContext 与目标 Application。
```

`SandboxContext` 将 `getFilesDir()` / `getCacheDir()` / `getDatabasePath()` /
`getSharedPreferences()` / `openFileOutput()` / `getExternalFilesDir()` 全部映射到
`<宿主>/files/virtual/users/<实例ID>/<目标包名>/`，实现各分身之间与主应用之间的数据分离。

## 功能

- 选择已安装应用创建分身（自动复制 base.apk 与 split apk）
- 支持创建多个实例，每个实例拥有独立 `files` / `cache` / `databases` / `shared_prefs`
- 实例信息查看、删除（含隔离数据清理）
- 诊断日志面板（无需 adb 即可排查启动问题）
- GitHub Actions 自动构建 Debug APK，无需 NDK / CMake

## 构建

只需 JDK 17 + Android SDK（platform 34、build-tools 34.0.0），**不需要 NDK**：

```bash
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

也可直接下载 GitHub Actions 的 `NoRootClone-Lite-debug` artifact 或 Release 中的 APK。

## 已知限制

1. **只做 Java 层数据目录隔离**：目标代码若直接使用硬编码绝对路径 `/data/data/<目标包名>`（不走 Context API），不会自动重定向；v2 完整版曾有 native GOT Hook，本 Lite 版为免 NDK/免 ADB 已移除。
2. **不做指纹隔离**：Android ID、IMEI、MAC、GPS、Build 均与主设备一致，因此不适合对抗账号风控或多设备指纹场景。
3. **应用内二次跳转 Activity**：已补齐 `execStartActivity` 占坑路由，同进程内跳转可还原；但目标 App 声明了独立 `:remote` 进程时，其组件仍被强制拉进宿主进程，需要多进程桩才能完全兼容（如闲鱼的 `u4proc`/Flutter Boost 多进程架构）。
4. **单进程共享**：多个分身共享宿主进程堆、GC 与线程池，一个分身崩溃会影响同进程的其他分身；建议同时运行 1–3 个实例。
5. **Android 11+ 尽力兼容**：更高版本对隐藏 API 与反射的限制更严，需用 JNI `GetMethodID` 等方案适配（可参考 Git 历史中的完整版）。

## 法律与合规声明

仅供个人学习、安全研究与合法的数据隔离用途。请勿用于欺诈、规避风控或侵犯他人权益的行为。

## License

MIT
