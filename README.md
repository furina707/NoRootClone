# NoRootClone · 普通手机免 Root 分身沙箱

一个**不依赖 Root、不依赖 Xposed/LSPosed、不修改系统分区**的 Android 应用分身（多开）原型实现。
宿主 App 把目标 APK 复制到自己的私有目录，在**同一进程内**完成 Dex/资源加载、占坑组件还原、数据目录隔离与指纹代理，
从而让普通未 root 的手机也能运行独立数据、独立指纹的应用分身。

> 与本机 `Root指纹隔离分身`（面向 KernelSU/LSPosed root 设备）不同，本项目专门面向**无 root 普通手机**。

## 原理

```
用户点击「启动分身」
   │
   ├─ 1. VfsRedirect (进程内 ELF GOT Hook)
   │     把 /data/user/0/<目标包名> 等 libc 路径重定向到
   │     /data/user/0/<宿主包名>/virtual/users/<id>/<目标包名>
   │
   ├─ 2. HiddenApi (JNI GetMethodID 豁免隐藏 API 限制)
   │
   ├─ 3. BuildPropOverride + ServiceManagerProxy
   │     替换进程内 ServiceManager.sCache 的 Binder 代理：
   │     settings → Android ID，telephony → IMEI/IMSI，
   │     wifi → MAC，location → GPS，package → 目标 PackageInfo
   │
   ├─ 4. DexInjector
   │     PathClassLoader 合并目标 APK 的 dexElements + AssetManager.addAssetPath
   │
   ├─ 5. SandboxInstrumentation.install()
   │     替换 ActivityThread.mInstrumentation
   │
   └─ 6. startActivity(StubActivity)
         系统只校验 Manifest 中声明的 StubActivity（AMS 通过），
         Instrumentation.newActivity() 将其实例化为目标 APK 的真实 Activity，
         callActivityOnCreate() 注入隔离 SandboxContext 与目标 Application。
```

所有修改都局限在**宿主进程内存**中，不触碰系统文件或其它 App 进程，因此不需要 root。

## 功能

- 从手机已安装应用中选择目标，自动复制 base.apk / split apk 到宿主私有空间
- 创建任意数量分身实例，每个实例拥有独立的：
  - 数据目录（`files` / `cache` / `databases` / `shared_prefs` / `Android/data`）
  - 指纹配置（BRAND / MODEL / Android ID / IMEI / IMSI / Wi-Fi MAC / GPS）
- 一键随机指纹与手动编辑
- 诊断日志面板（无需 adb 即可查看沙箱初始化状态）
- GitHub Actions 自动构建 Debug APK

## 构建

需要 JDK 17 + Android SDK（platform 34、NDK 25.2.9519653、CMake 3.22.1）：

```bash
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

也可以直接拉取 GitHub Actions 的 `NoRootClone-debug` artifact 或 Release 中的 APK。

## 已知限制（重要）

这是一个可编译、结构完整的**用户态虚拟化原型**，并非商用的全兼容容器：

1. **应用内二次跳转 Activity**：v1 仅替换入口 Activity 的启动；目标 App 内部再 `startActivity()` 到未在本宿主 Manifest 声明的组件时，会被 AMS 拒绝。完整方案需要继续挂钩 `Instrumentation.execStartActivity` 做全量占坑路由（以及 Service / Provider / Receiver 占坑）。
2. **强校验应用**：带签名校验、Play Integrity、设备完整性检测或反虚拟机检测的应用可能无法运行或无法登录；免 root 沙箱无法绕过这类服务端风控。
3. **系统 Android 版本**：GOT Hook、Hidden API 豁免与 `ServiceManager.sCache` 结构在 Android 15+ 可能变化，需要按版本适配。首次在真机使用时请看「诊断日志」。
4. **指纹真实性**：IMEI / MAC 等是进程内对查询返回值的代理替换，并非真实修改了基带或网卡；`SystemProperties.get()` 等 native 读取不在 v1 拦截范围内。
5. **仅 arm64 / x86_64**：`vfs_hook.c` 实现了这两个架构的 ELF 重定位类型。

## 路线图

- [ ] `execStartActivity` 全量占坑路由（应用内 Activity / Service / Provider / Receiver）
- [ ] `SystemProperties` 与 libc `getprop` 拦截
- [ ] 按 Android 15/16 适配 Binder 与 Hidden API
- [ ] 分身导入/导出与指纹配置模板

## 法律与合规声明

本项目仅供个人学习、安全研究与合法的账号/数据隔离用途。请勿用于欺诈、规避风控、批量营销或侵犯他人权益的行为。

## License

MIT
