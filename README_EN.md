# MultiSpace

<p align="center">
  <a href="README.md">简体中文</a> | <b>English</b>
</p>

> **Clean-room, non-root Android Standalone-Shell App Cloner, Privacy Sandbox & Configurable Test Container**
>
> 16KB Page-Size Ready (Android 15/16) · Zero Ads · Zero Telemetry · Per-Clone UID Isolation

[![Android CI](https://img.shields.io/badge/CI-GitHub%20Actions-blue)](.github/workflows/android-ci.yml)
[![Min SDK](https://img.shields.io/badge/Android-7.0%2B%20(API%2024--37)-3DDC84)](#)
[![16KB Aligned](https://img.shields.io/badge/16KB%20Page%20Size-Compliant-success)](#)
[![License](https://img.shields.io/badge/License-Apache%202.0-orange)](LICENSE)

> **Status (`v0.7.0-alpha`)**: Dual-layer 16KB virtualization, selectable sandbox kernels (including HarmonyOS/EMUI anti-crash compatibility & Android 15/16/17 forward-compatibility), full 18+ field device & gateway profiles, Amap/OSM interactive map picker & multi-waypoint route simulator, camera privacy shield, Wi-Fi protection, container step counter modifier, ad hygiene, and 16KB-safe Xposed compatibility engine are implemented and verified. See [CHANGELOG.md](CHANGELOG.md) for the pre-`v1.0` checklist.

---

## Key Features

### 1. Standalone-Shell Multi-Open Architecture & Selectable Sandbox Kernels
- **Independent Package & UID per Clone**: On-device binary `AndroidManifest.xml` (AXML) editing, custom badged launcher icon synthesis, 16KB-aligned ZIP repackaging, and APK Signature Scheme v1/v2/v3 signing (`:repackager-core`).
- **Three Selectable Sandbox Kernel Profiles**:
  - **Standard 16KB Kernel v2**: ByteHook (`1.0.9`) + guarded direct ELF GOT/PLT dual-engine covering 28+ POSIX IO & system property hooks with ~35ms zero-copy startup for Android 7–16.
  - **HarmonyOS / OEM Anti-Crash Kernel**: Auto-detects HarmonyOS / EMUI / MagicOS hosts, enables OEM partition path whitelists (`/hw_product`, `/odm`, `/my_product`, `/cust`, `/chip_prod`), safe `mBoundApplication` guards, and `libhilog`/`libmaple` exclusions.
  - **Android 15/16/17 Forward-Compat Kernel**: Hardened API 35–37 `ClientTransaction` / `LaunchActivityItem` token reflection, read-only DCL enforcement, and strict 16KB ELF/ZIP alignment.
- **Complete Framework Proxies (`:container-engine`)**: `IActivityManager`, `IActivityTaskManager`, `IActivityClientController`, `IPackageManager`, `ILocationManager`, `IWifiManager`, `ITelephony`, `IPhoneSubInfo`, `IDeviceIdentifiersPolicyService`, `SensorManager`, `INotificationManager`, `IWindowSession`, and `Libcore.os`.

### 2. Real-Device Mirroring, Micro-Tuning & Full 18+ Field Device Profiles
- **1:1 Real Host Mirroring (Default)**: Captures authentic `Build.*`, `ANDROID_ID`, Wi-Fi `SSID`/`BSSID`, LAN IP/Gateway/Netmask/DNS, and GPS coordinates; fine-tuning keeps real hardware & router OUI consistency.
- **Full 18+ Hardware & System Identity Profiles**: Configurable Luhn-valid `IMEI`/`IMEI2`/`MEID`, `ANDROID_ID`, `MAC` (with Native `/sys/class/net/wlan0/address` IO redirection), Default Gateway, Hardware Serial (`Build.SERIAL` + `ro.serialno` + `device_identifiers`), `FINGERPRINT`, Manufacturer, Brand, Model, Device, Product, Board, Hardware, Android Release, Display/Build ID, Incremental, Security Patch, and Carrier Name, plus 6 flagship presets.

### 3. Interactive Map Picker, Multi-Waypoint Route Simulator & Floating Joystick
- **Pure-Compose Tile Map Engine (`MapPickerActivity`)**: Amap Standard (`GCJ-02`), Amap Satellite, and OpenStreetMap (`WGS-84`) with pinch-zoom, online POI search, bidirectional `WGS-84 <-> GCJ-02` correction, real-device GPS sampling, and dp-scaled floating joystick (`10m`/`30m`/`100m` step + hold-to-move).
- **Multi-Waypoint Route Planner (`RoutePlannerActivity` + `RouteSimulatorService`)**: Place N custom waypoints with live polyline drawing, one-tap 1.4km closed loop generator, 4 speed presets (walk/run/bike/drive), 3 loop modes (round-trip/closed-loop/once), and Haversine distance/bearing 1Hz container GNSS streaming without system Developer Mock Locations.

### 4. Container-Scoped Privacy & Utility Guards
- **Wi-Fi Protection & Custom Wi-Fi**: Custom `SSID`, `BSSID`, `MAC`, IPv4, **Default Gateway**, Netmask, and DNS, plus Wi-Fi privacy mode hiding real surrounding scan results & saved networks.
- **Camera Privacy Protection**: Intercepts `ACTION_IMAGE_CAPTURE` inside clones (even without granting real Camera permission) and returns a user-selected local image or built-in privacy shield bitmap.
- **Step Counter Modifier**: Container-scoped `TYPE_STEP_COUNTER` virtual pedometer proxy supporting fixed steps, multiplier, and auto-walk modes even on devices without hardware step sensors.
- **In-Container Ad Hygiene**: Blocks/auto-dismisses common third-party ad SDK splash/interstitial components with live telemetry counters.

### 5. Non-Root Xposed Compatibility Layer (16KB-Safe)
- Standard `de.robv.android.xposed.*` API (`IXposedHookLoadPackage`, `XC_MethodHook`, `XC_MethodReplacement`, `XposedHelpers`, `XposedBridge`) with full Activity lifecycle dispatching (`onCreate/onStart/onResume/onPause/onStop/onDestroy/onNewIntent`).
- Auto-discovers installed external Xposed module APKs, ships 3 built-in modules (`FLAG_SECURE` removal, lifecycle tracer, self-check), and streams live logs over signature-guarded IPC.

### 6. Built-In Privacy Suite
- **Hardware Keystore AES-256-GCM Encrypted Vault**, **Process-Isolated Privacy Browser (`:browser`)**, **App Lock & Notification Hider**, **Desktop Calculator Camouflage**, **Private Notes**, **Local Simulated Call**, **Pinned Clone Shortcuts**, and **One-Tap Cache Cleaner**.

---

## Module Architecture

```text
MultiSpace/
├── common-protocol/     # CloneConfig JSON schema, HostBridgeContract, SignatureGuard
├── repackager-core/     # Pure-JVM AXML binary rewriter, 16KB-aligned ZIP packer, v1/v2/v3 APK signer
├── container-engine/    # Native C++17 ByteHook/ELF GOT IO+Prop hooks, Framework proxies, Xposed runtime
├── sandbox-shell/       # Lightweight 16KB non-debuggable Release clone shell (arm64 & arm32 flavors)
├── app/                 # Jetpack Compose Material 3 host app, Map Picker, Xposed Manager, Privacy Suite
└── target-test-app/     # Self-contained T1–T8 verification target (Activity/Service/DB/IO/18-field Env/Steps/Camera/AdBlock)
```

---

## Quick Build Guide

### Requirements
- JDK 17
- Android SDK 34 (`platforms;android-34`, `build-tools;34.0.0`)
- Android NDK `26.1.10909125` + CMake `3.22.1`

### Build & Test Commands
```bash
# 1. Configure Android SDK path
echo "sdk.dir=/path/to/android-sdk" > local.properties

# 2. Build 16KB Release clone shell templates and embed into :app assets
./gradlew :sandbox-shell:assembleArm64Release :sandbox-shell:assembleArm32Release :app:syncShellTemplates

# 3. Run white-box unit tests (AXML/ZIP 16KB alignment, coordinate math, fine-tuning logic)
./gradlew :repackager-core:test :app:testDebugUnitTest

# 4. Build host APK
./gradlew :app:assembleDebug
```

---

## Legal & Ethical Notice
MultiSpace is provided strictly for legitimate personal multi-account isolation, privacy protection, and authorized mobile software testing. Users are solely responsible for complying with applicable laws and third-party app Terms of Service. See [SECURITY.md](SECURITY.md) and [LICENSE](LICENSE).
