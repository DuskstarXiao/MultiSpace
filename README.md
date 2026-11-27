# MultiSpace

<p align="center">
  <b>简体中文</b> | <a href="README_EN.md">English</a>
</p>

> **干净实现、免 Root 的 Android 独立分身多开、隐私沙箱与可配置测试容器**
>
> 原生支持 Android 15/16 16KB 页大小 · 零广告 · 零埋点上报 · 独立 UID 系统级隔离

[![Android CI](https://img.shields.io/badge/CI-GitHub%20Actions-blue)](.github/workflows/android-ci.yml)
[![Android 版本](https://img.shields.io/badge/Android-7.0%2B%20(API%2024--37)-3DDC84)](#)
[![16KB 对齐](https://img.shields.io/badge/16KB%20Page%20Size-Compliant-success)](#)
[![开源协议](https://img.shields.io/badge/License-Apache%202.0-orange)](LICENSE)

> **当前版本状态（`v0.7.0-alpha`）**：已完成双层 16KB 虚拟化引擎、多内核系统兼容切换（含鸿蒙/EMUI 防闪退兼容核与 Android 15/16/17 前瞻适配核）、18+ 项全维度机型与网络环境仿真、高德/OSM 交互式地图选点与多航点线路模拟自动跑图、拍照保护、Wi-Fi 隐私保护、容器内步数修改器、分身广告净化以及 16KB 安全 Xposed 兼容层。当前仍处于公开 `v1.0` 正式版前的持续打磨阶段，详见 [CHANGELOG.md](CHANGELOG.md)。

---

## 核心特性

### 1. 独立壳分身多开架构与沙箱内核切换（操作系统级 UID 隔离）
- **每个分身独立包名与独立 Linux UID**：支持端侧纯 JVM 二进制 `AndroidManifest.xml`（AXML）无损重写、自定义角标桌面图标合成、16KB 页对齐 ZIP 重打包与 APK Signature Scheme v1/v2/v3 签名（`:repackager-core`）。
- **三档沙箱内核按需切换**：
  - **双层 16KB 标准内核 v2**：ByteHook + 自研直写 ELF GOT/PLT 双引擎零拷贝秒启（约 `35ms`），全面覆盖 28+ POSIX IO 符号与系统属性 Hook，均衡兼容 Android 7–16。
  - **鸿蒙 / OEM 防闪退兼容内核**：自动识别 HarmonyOS / EMUI / MagicOS 宿主，启用系统 OEM 分区路径白名单（`/hw_product`、`/odm`、`/my_product`、`/cust`、`/chip_prod` 等）、安全 `mBoundApplication` 保护与 `libhilog`/`libmaple` 规避策略，预防加载闪退。
  - **Android 15/16/17 前瞻适配内核**：增强 API 35–37 `ClientTransaction` / `LaunchActivityItem` Token 反射容错、只读 DCL 策略与严格 16KB ELF/ZIP 对齐规范。
- **完整系统框架虚拟化（`:container-engine`）**：覆盖 `IActivityManager`、`IActivityTaskManager`、`IActivityClientController`、`IPackageManager`、`ILocationManager`、`IWifiManager`、`ITelephony`、`IPhoneSubInfo`、`IDeviceIdentifiersPolicyService`、`SensorManager`、`INotificationManager`、`IWindowSession` 与 `Libcore.os`。

### 2. 本机真实环境 1:1 克隆、微调与全 18+ 项机型仿真
- **默认 1:1 克隆当前本机真实环境**：自动采集设备真实的 `Build.*`、`ANDROID_ID`、Wi-Fi `SSID`/`BSSID`、内网 IP/默认网关/子网掩码/DNS 与真实 GPS 定位；支持「基于本机微调」保留真实硬件与路由器 OUI 一致性。
- **全项机型与系统标识仿真（18+ 字段）**：完整支持自定义 `IMEI`（内置 Luhn 校验算法随机生成）、`IMEI2/MEID`、`ANDROID_ID`、`MAC`（同步重定向 Native `/sys/class/net/wlan0/address`）、默认网关、硬件序列号（`Build.SERIAL` + `ro.serialno` + `device_identifiers`）、系统指纹码（`FINGERPRINT`）、厂商、品牌、型号、代号、产品、主板、硬件、Android 版本、系统版本号/安全补丁与运营商名称，并内置 6 款旗舰机型预设。

### 3. 全屏交互式地图选点、多航点线路模拟与悬浮摇杆
- **纯 Jetpack Compose 瓦片地图引擎（`MapPickerActivity`）**：内置 **高德标准地图（`GCJ-02`）**、**高德卫星影像** 与 **OpenStreetMap（`WGS-84`）**，支持双指缩放、在线地标搜索、自动 `WGS-84 <-> GCJ-02` 纠偏、本机真实位置定位与 dp 自适应悬浮摇杆（`10m`/`30m`/`100m` 步长与长按连移）。
- **多航点线路模拟自动跑图（`RoutePlannerActivity` + `RouteSimulatorService`）**：支持在地图上连续添加 N 个自定义航点、实时绘制闭合/折线轨迹、「一键生成 1.4km 环线」、步行/跑步/骑行/驾车 4 档速度及循环往返/闭环绕圈/单程停驻 3 种跑图模式，基于 Haversine 球面大圆距离与实时航向角（Bearing）向容器内连续推送 GNSS 坐标流，无需开启系统模拟位置。

### 4. 容器级安全防护与实用增强套件
- **Wi-Fi 保护与自定义 Wi-Fi**：独立配置 `SSID`、`BSSID`、`MAC`、内网 `IPv4`、**默认网关（Gateway）**、子网掩码与 `DNS`；开启隐私保护模式后自动拦截周边真实热点扫描结果与已保存网络列表，防止反推真实位置。
- **拍照保护（自定义相机内容）**：拦截容器内 `ACTION_IMAGE_CAPTURE` 拍照请求（即便未授予系统真实相机权限亦可安全运行），投递用户从相册指定的本地图片或内置隐私护盾图并记录保护次数。
- **步数修改器**：通过容器级 `TYPE_STEP_COUNTER` 传感器代理注入固定步数、倍率放大或自动走路递增（在无物理计步传感器的设备/模拟器上亦可正常工作）。
- **分身广告净化**：在组件启动与生命周期层拦截常见第三方广告 SDK 开屏/插屏组件并实时统计净化次数。

### 5. 免 Root Xposed 兼容层（16KB 安全）
- 提供标准 `de.robv.android.xposed.*` API（`IXposedHookLoadPackage`、`XC_MethodHook`、`XC_MethodReplacement`、`XposedHelpers`、`XposedBridge`），完整覆盖 Activity 全部生命周期（`onCreate/onStart/onResume/onPause/onStop/onDestroy/onNewIntent`）。
- 自动扫描设备已安装的外部 Xposed 模块 APK，内置 3 个开箱即用的模块（解除 `FLAG_SECURE` 截屏限制、Activity 生命周期路由追踪、Xposed 注入自检），并通过严格宿主签名校验的 IPC 桥实时回传日志。

### 6. 内置隐私安全工具箱
- **硬件 Keystore AES-256-GCM 隐私保险箱**、**独立进程无痕浏览器（`:browser`）**、**应用锁与通知隐藏**、**桌面计算器真伪装**、**私密记事本**、**本地模拟来电**、**桌面分身快捷方式** 与 **一键清缓存**。

---

## 模块架构

```text
MultiSpace/
├── common-protocol/     # CloneConfig JSON 协议、HostBridgeContract IPC 契约、SignatureGuard 签名鉴权
├── repackager-core/     # 纯 JVM AXML 二进制改写器、16KB 对齐 ZIP 打包器、v1/v2/v3 APK 签名引擎
├── container-engine/    # C++17 ByteHook/ELF GOT IO+属性 Hook、Android Framework 代理、Xposed 兼容运行时
├── sandbox-shell/       # 轻量级 16KB 非调试 Release 分身壳（arm64 与 arm32 双风味）
├── app/                 # Jetpack Compose Material 3 主控应用、地图选点器、Xposed 管理器、隐私工具箱
└── target-test-app/     # 自研 T1–T8 全维度隔离验证测试靶机（Activity/Service/数据库/Native IO/18项机型/步数/拍照保护/广告净化）
```

---

## 快速构建指南

### 环境要求
- **JDK 17**（如 Eclipse Temurin / OpenJDK 17）
- **Android SDK 34**（`platforms;android-34`、`build-tools;34.0.0`）
- **Android NDK `26.1.10909125`** 与 **CMake `3.22.1`**

### 构建与测试命令

```bash
# 1. 配置本地 Android SDK 路径
echo "sdk.dir=/path/to/android-sdk" > local.properties

# 2. 编译 16KB Release 独立分身壳模板并同步到 :app/src/main/assets/
./gradlew :sandbox-shell:assembleArm64Release :sandbox-shell:assembleArm32Release :app:syncShellTemplates

# 3. 运行白盒单元测试（AXML/ZIP 16KB 对齐、坐标纠偏算法、本机环境微调逻辑）
./gradlew :repackager-core:test :app:testDebugUnitTest

# 4. 构建 MultiSpace 主程序 Debug APK
./gradlew :app:assembleDebug
```

> **Android 15/16 16KB 页大小合规说明**：`:container-engine` 产出的原生库 `libms_iohook.so` 在 CMake 中显式启用 `-Wl,-z,max-page-size=16384`，同时 `:repackager-core` 将分身壳内所有未压缩 `.so` 条目严格按 `16384` 字节对齐，确保在 Android 15/16 16KB 内核设备上正常安装与加载。

---

## 相关文档
- 更新日志与 `v1.0` 前路线图：[CHANGELOG.md](CHANGELOG.md)
- 参与贡献与开发规范：[CONTRIBUTING.md](CONTRIBUTING.md)
- 安全架构与漏洞反馈：[SECURITY.md](SECURITY.md)
- 开源协议（Apache-2.0）：[LICENSE](LICENSE)

---

## 合规与免责声明

本项目（MultiSpace）采用完全独立洁净室（Clean-Room）设计与实现，仅面向合法合规的个人多账号数据隔离、日常隐私保护以及经授权的移动应用测试与安全研究用途。使用者应严格遵守所在地区的法律法规及第三方软件服务条款，不得将本项目用于任何非法或违规用途。详见 [SECURITY.md](SECURITY.md) 与 [LICENSE](LICENSE)。
