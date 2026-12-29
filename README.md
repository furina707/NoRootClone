# NoRootClone Engine · 免 Root / 免 ADB 多进程虚拟化引擎

一个**纯用户态、不需要 root、不需要 ADB、不需要 Shizuku / Xposed / LSPosed** 的 Android 应用虚拟化引擎。
目标 APK 不安装到系统，由宿主复制到私有目录后在宿主声明的**多进程槽位**中运行，各分身拥有独立的数据空间。

面向 **Android 8–10**（同时尽力兼容更高版本），不做指纹伪造、不做反检测、不做系统级隔离。

## 为什么是这套架构

在「无 root + 无 ADB + Android 10 以下」条件下：

- 系统多用户 / Work Profile 需要 `pm create-user` / `pm install-existing` 等 shell 权限，只能靠 root 或 ADB；Shizuku 在 Android 11 以下必须先连电脑用 ADB 启动（无线调试是 Android 11 才引入的）→ **不可行**
- 厂商自带「应用分身」第三方 App 无法程序化调用 → **不可行**
- **进程内/多进程槽位虚拟化**：只需普通应用权限；Android 5–10 是 VirtualApp / DroidPlugin 类技术最成熟的区间 → **唯一可行**

## 架构

```
宿主进程 (com.furina.norootclone)
  ├─ CloneManager          解析/复制已安装第三方 APK（base + split）
  ├─ ComponentRouter       解析目标 APK 组件声明的 processName → 映射宿主槽位 :p0..:p3
  ├─ SlotRuntime           startComponent 前同步绑定 :pN 对应的实例上下文
  └─ SandboxCore           HiddenApi(JNI) + VfsRedirect(GOT Hook) + DexInjector

槽位进程 :p0 / :p1 / :p2 / :p3（CloneApp.onCreate → SlotRuntime.initSlotProcess）
  ├─ DexInjector           合并目标 dexElements + AssetManager.addAssetPath
  ├─ VfsRedirect           进程内 libc open/openat/stat 路径重定向到分身私有目录
  ├─ SandboxInstrumentation
  │    ├─ 替换 ActivityThread.mInstrumentation
  │    ├─ execStartActivity 全量占坑路由（目标应用内跳转）
  │    └─ newActivity 还原真实 Activity + 注入 SandboxContext
  ├─ SandboxContext        Context 级数据隔离 + Service/Broadcast 路由
  └─ StubActivity_pN_x / StubService_pN / StubProvider_pN / StubReceiver_pN
       └─ 代理目标 APK 对应组件的生命周期
```

### 进程映射规则

`ComponentRouter.buildProcessSlots(PackageInfo)` 读取目标 APK 的 `ActivityInfo.processName` /
`ServiceInfo.processName` / `ProviderInfo.processName`（`PackageManager.getPackageArchiveInfo`），
将目标默认进程映射为 `:p0`、其余独立进程依次映射为 `:p1`、`:p2`、`:p3`。
**同一目标进程的所有组件始终落在同一宿主槽位进程**，保证目标应用内部跨组件状态一致，
且不同目标进程不会互相污染；多个分身实例共享槽位进程但各自拥有独立虚拟数据目录。

### 数据隔离

- `SandboxContext` 将 `files` / `cache` / `databases` / `shared_prefs` / `openFileOutput` /
  `getExternalFilesDir` 映射到 `<宿主>/files/virtual/users/<实例ID>/<目标包名>/`
- `XmlSharedPreferences` 独立读写隔离目录中的 XML
- `VfsRedirect`（`vfs_hook.c`）在进程内 Hook libc 的 `open/openat/fopen/stat/access/mkdir/unlink/rename`，
  把命中 `/data/user/0/<目标包名>`、`/data/data/<目标包名>` 的原生路径重定向到同一虚拟目录
- `HiddenApi`（`vcore_jni.cpp`）通过 JNI `GetMethodID` 豁免 Android 9+ 隐藏 API 限制（无需 root）

## 功能

- 选择第三方已安装应用创建分身，自动复制 base/split APK 并设为只读（满足 Android 14 可写 dex 限制）
- 支持创建多个实例，每实例独立数据与进程槽位
- 四大组件代理：Activity / Service / Provider / Receiver（含进程内动态广播总线）
- 桌面与内置诊断日志，启动初始化在后台线程执行，避免点击后主线程输入 ANR
- GitHub Actions 自动构建 Debug APK 与 Release

## 构建

JDK 17 + Android SDK 34 + NDK 25.2.9519653 + CMake 3.22.1：

```bash
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

## 已知限制（重要）

1. **静态 ContentProvider 权限/URI**：宿主 Manifest 只声明固定槽位 authority（`.stub_pN`），目标 APK 静态 Provider 的原始 authority 未被系统注册，跨 authority `ContentResolver` 调用需要进一步做 authority→桩 URI 重写。
2. **静态 BroadcastReceiver**：目标 Manifest 中声明的静态接收器不会被系统自动拉起；动态注册的接收器由 `SandboxContext` 的进程内广播总线分发。
3. **Android 11+**：隐藏 API 与 Binder 结构更严格，VFS GOT Hook / `ServiceManager` 访问可能需按版本适配；首发目标仍是 Android 8–10。
4. **单宿主进程组**：所有分身共享宿主 UID 与槽位进程，签名校验 / Play Integrity / 反虚拟机检测（如闲鱼的 `u4proc` + Flutter Boost 强校验）可能拒绝服务；不做指纹伪造与反检测。
5. **同时运行实例**：每实例可占用最多 4 个槽位进程，建议 1–3 个分身并行，避免内存过大。

## 法律与合规声明

仅供个人学习、安全研究与合法的数据隔离用途。请勿用于欺诈、规避风控或侵犯他人权益的行为。

## License

MIT
