# Changelog

All notable changes to **MultiSpace** are documented here.

## [0.8.0-alpha] - 2026-11-28

### Added & Hardened — Systematic Proactive Virtualization Engine Audit (Android 7–17 & OEM ROMs)
- **Dynamic `IServiceManager` Universal Java AIDL Interceptor (`SystemServicesSanitizerProxy`)**:
  - Hooks `ServiceManager.sServiceManager` (`getService`, `checkService`, and Android 15/16 `getService2`/`checkService2` `ServiceWithMetadata`) to automatically discover and sanitize **any** Java AIDL system service (`<descriptor>$Stub` present) on first access — covering future Android 15/16/17 services and OEM-specific HyperOS/ColorOS/OriginOS/OneUI/HarmonyOS Java services automatically while leaving specialized proxies and low-level native C++ Binders completely untouched.
  - Expanded pre-hooked system service coverage to 110+ services, wrapped pre-cached `AudioManager.sService`, `ActivityThread.sPermissionManager`, and `WifiManager.mService`, and sanitized `WifiInfo` exposed via Android 12+ `ConnectivityManager` `NetworkCapabilities.getTransportInfo()`.
- **Complete Multi-Process, Service, `onNewIntent`, `PendingIntent`, Broadcast & URI Grant Virtualization**:
  - Fixed multi-process identity collision (`TargetAppLoader`, `ActivityManagerProxy`): `:p0` maps to `targetPkg` (main process) while `:p1..:p9` map to `<targetPkg>:pN` with matching process-scoped `ContentProvider` eager installation so child processes do not race with main-process init/SQLite locks.
  - Hardened `StubService` & `ActivityManagerProxy`: dedicated `ContextImpl` per virtual `Service`, target `ClassLoader` propagation on `Intent` extras (`Parcelable` safe), `stopService` virtual dispatch, `setServiceForeground` `ComponentName` + Android 14+ `foregroundServiceType` sanitization, and `foregroundServiceType="dataSync|mediaPlayback|location|specialUse"` declared on `StubService$P0..P9`.
  - Unwrapped `NewIntentItem` (`ReferrerIntent` / `Intent`) in `HCallbackHook` and `InstrumentationHook.callActivityOnNewIntent`, plus attached target `ClassLoader` to `Activity` intents and `savedInstanceState` bundles to eliminate `BadParcelableException`.
  - Rewrote target Activity/Service/Broadcast `Intent[]` arrays inside `getIntentSender*` (`PendingIntent`), stripped target-private broadcast permissions (`registerReceiver*` / `broadcastIntent*`), locally dispatched explicit target static `<receiver>`s, and stripped cross-UID URI grant flags when starting external activities with target-owned `content://` URIs.
  - Completed `StubProvider` (`getOrInstallProviderByAuthority`, `openFile`, `openAssetFile`, `openTypedAssetFile`, `bulkInsert`, `applyBatch`) and `PackageManagerProxy` (`sPermissionManager`, `getComponentEnabledSetting`, `getApplicationEnabledSetting`, `checkSignatures`, `queryContentProviders`, `queryIntentContentProviders`).
- **Live Hardware-to-Virtual Location Hot-Switch (`LocationManagerProxy`, `VirtualCore`)**:
  - Tracks `LocationListener`s registered while virtual location was off so enabling virtual coordinates on an already-running clone immediately detaches hardware updates and begins virtual 1Hz delivery without restarting.
- **Full 48-Syscall POSIX Native & Java IO Redirection (`io_redirect.cpp`, `elf_got_hook.cpp`, `LibcoreOsHook`, `VirtualEnvStore`)**:
  - Added `chmod`/`fchmodat`, `chown`/`lchown`/`fchownat`, `truncate`/`truncate64`, `statfs`/`statfs64`, `statvfs`/`statvfs64`, `symlink`/`symlinkat`, `link`/`linkat`, `creat`/`creat64`, `freopen`/`freopen64`, expanded `LibcoreOsHook` NIO/POSIX methods, and redirected `/Android/obb/<target>` & `/Android/media/<target>`.
- **Proactive Compatibility & Unit Test Suite (`ContainerEngineUnitTest`, `target-test-app`)**:
  - Added JVM unit tests for `container-engine` (`ContainerEngineUnitTest`) and expanded `target-test-app` with an automatic 10-point Android 12–16 virtualization compatibility self-check scorecard (`S1..S10`).

## [0.7.7-alpha] - 2026-11-28

### Fixed — `IAppWidgetService` & Broad System Service Cross-UID Hardening
- **Added `IAppWidgetService` + 30 More System Binder Services (`SystemServicesSanitizerProxy`)**:
  - Hooks `appwidget` (`IAppWidgetService$Stub`), `launcherapps`, `wallpaper`, `companiondevice`, `nfc`, `usb`, `media_projection`, `wifip2p`, `wifirtt`, `wifiaware`, `isms`, `imms`, `carrier_config`, `app_search`, `slice`, `people`, `permission_checker`, `domain_verification`, `restrictions`, `print`, `backup`, `tethering`, `servicediscovery`, `vcn_management`, `color_display`, `app_hibernation`, `blob_store`, `file_integrity`, and `font` (75+ total system services).
  - Returns empty `int[0]` cleanly for `getAppWidgetIds(ComponentName)` targeting the cloned app, fixing Android 16 `SecurityException: Package <target> does not belong to <shellUid>` thrown by desktop-widget background tasks.
- **`ComponentName` Argument Rewriting & Cross-UID Graceful Degradation (`SystemServicesSanitizerProxy`)**:
  - Rewrites `ComponentName` arguments targeting `targetPkg` to `shellPkg` across generic system services, and gracefully degrades nested-Parcelable cross-UID `SecurityException`s to empty typed defaults (`int[0]`, `emptyList()`, `ParceledListSlice.emptyList()`, etc.) so background SDK workers never crash the foreground clone.

## [0.7.6-alpha] - 2026-11-28

### Fixed — Real-Device Hybrid Location SDK Override (Cell Tower, Wi-Fi BSSID, GNSS/NMEA & Cross-Process Hot Reload)
- **Automatic Cell Tower & Wi-Fi BSSID Shielding While Virtual Location Is Active (`TelephonyAndIdProxy`, `WifiAndDeviceProxy`)**:
  - Shields `ITelephony.getAllCellInfo`, `getAllCellInfoUsingSubId`, `getNeighboringCellInfo`, `getCellLocation`, `requestCellInfoUpdate`, and strips `ITelephonyRegistry` cell listeners (`LISTEN_CELL_INFO` / `LISTEN_CELL_LOCATION`) whenever virtual location is enabled, stopping hybrid location SDKs from triangulating real 4G/5G towers.
  - Automatically shields `IWifiManager.getScanResults()` and masks connected `WifiInfo.mBSSID` whenever virtual location is enabled (even without toggling Wi-Fi Protect separately), preventing nearby Wi-Fi router BSSID databases from overriding virtual GPS.
- **Full Android 12–16 GNSS / NMEA / Satellite Fidelity (`LocationManagerProxy`)**:
  - Intercepts `registerGnssNmeaCallback` / `addNmeaListener` (synthesizing matching `$GPGGA` NMEA sentences), blocks raw hardware `registerGnssMeasurementsCallback` / `registerGnssStatusCallback` / `registerLocationPendingIntent` leaks, attaches realistic `satellites=12` / `meanCn0` extras to virtual `Location` fixes, extracts providers from `LocationRequest`, and patches pre-cached `LocationManager.mService`.
- **Instant Cross-Process Config Hot-Reload (`VirtualEnvStore`)**:
  - Checks `instance_profile.json` `lastModified()` across sandbox child processes (`:p0..:p9`) every 400ms so location changes pushed via `ShellBridgeProvider` take effect immediately even if OEM background policies delay cross-process broadcasts.

## [0.7.5-alpha] - 2026-11-28

### Fixed — In-App Click & Navigation Crashes (`IContentService`, Deep-Links, `JobInfo`, Component State)
- **Full In-Container `IContentService` Proxy (`ContentServiceProxy`)**:
  - Hooks `ServiceManager["content"]` and `ContentResolver.sContentService` to intercept `registerContentObserver`, `unregisterContentObserver`, and `notifyChange` for target-owned `ContentProvider` URIs inside a local observer registry, eliminating cross-UID `SecurityException: Permission Denial: opening provider ... not exported from UID <hostTargetUid>` crashes when interacting with tabs/widgets/login-state observers on Android 12–16.
- **In-Container Deep-Link & Implicit Intent Routing (`ActivityManagerProxy`, `VirtualPackageParser`)**:
  - Resolves implicit deep-link / custom-scheme `startActivity` intents (`component == null`, `package == null`) that target the cloned app so in-app navigation stays inside the clone rather than escaping to the host app.
  - Also wraps implicit `startService` / `bindService` intents targeting `targetPkg` into `StubService`.
- **Additional In-App Binder Guards (`SystemServicesSanitizerProxy`, `PackageManagerProxy`, `ActivityManagerProxy`)**:
  - Rewrites `JobInfo.service` targeting `targetPkg` to `StubJobService` for `IJobScheduler` / AndroidX `WorkManager`.
  - Safeguards `setComponentEnabledSetting` / `setApplicationEnabledSetting` targeting `targetPkg` in `PackageManagerProxy` and blocks cross-UID host `getContentProvider` fallback on target-owned authorities.

## [0.7.4-alpha] - 2026-11-28

### Fixed — `Theme.AppCompat` Crash, `Instrumentation.mThread`, Giant-App Activity Resolution & Lazy ContentProviders
- **`Theme.AppCompat` & Activity Resource Preservation (`InstrumentationHook`, `TargetAppLoader`)**:
  - Preserves an Activity's already-valid target `Resources` (avoiding clobbering per-Activity Display/Configuration or dynamic plugin resource loaders) instead of unconditionally replacing `mResources`.
  - Clears BOTH `mTheme` AND `mThemeResource` before calling `activity.setTheme(themeRes)` so AOSP `ContextThemeWrapper.setTheme()` never skips `initializeTheme()` when `mThemeResource == resid`, and falls back to the authentic target Activity/Application theme whenever a shell default theme is detected.
  - Populates `LoadedApk.mSharedLibraries` during target registration.
- **On-Demand Single-Component `PackageManager` Fallback (`VirtualPackageParser`)**:
  - Adds direct single-component Binder fallbacks (`pm.getActivityInfo`, `getServiceInfo`, `getReceiverInfo`, `getProviderInfo`, `resolveContentProvider`) whenever full-package `GET_ACTIVITIES` / `GET_PROVIDERS` queries exceed Android's 1MB Binder transaction limit on massive apps (2,000+ Activities).
- **System `Instrumentation` Field Propagation (`InstrumentationHook`)**:
  - Copies `mThread`, `mMessageQueue`, `mInstrContext`, `mAppContext`, and `mComponent` from the system `Instrumentation` into `InstrumentationHook`, fixing `Uninitialized ActivityThread, disabling AppComponentFactory` warnings when DEX packers invoke `mInstrumentation.newApplication()`.
- **On-Demand Target `ContentProvider` Instantiation (`TargetAppLoader`, `ActivityManagerProxy`)**:
  - Lazily instantiates and pre-registers target-owned `ContentProvider`s on first `getContentProvider` query (e.g., when a packer's `attachBaseContext()` queries an internal provider before `installLocalProviders()` finishes), eliminating cross-UID `Permission Denial` errors against the host target app.

## [0.7.3-alpha] - 2026-11-27

### Fixed — Missing `<uses-library>` / `org.apache.http.legacy` (`ClassNotFoundException`) on Android 9–16
- **Target Shared Library ClassLoader Chain (`TargetAppLoader`, `VirtualPackageParser`, `sandbox-shell`)**:
  - Added `PackageManager.GET_SHARED_LIBRARY_FILES` when resolving target `ApplicationInfo` in `VirtualPackageParser`.
  - Mounted all target `sharedLibraryFiles` / `sharedLibraryInfos` (including `/system/framework/org.apache.http.legacy.jar`, `androidx.window.extensions`, `android.test.base`, and OEM shared libraries) into a parent `PathClassLoader` ahead of target APK loading, matching AOSP `LoadedApk` classloader semantics.
  - Declared optional `<uses-library>` entries (`org.apache.http.legacy`, `android.test.base`, `androidx.window.extensions`, `androidx.window.sidecar`, all `required="false"`) in `sandbox-shell/AndroidManifest.xml` for full Android 14–16 SELinux/linker visibility.

## [0.7.2-alpha] - 2026-11-27

### Fixed — Android 16 (API 36) `Activity.attach()` / `SettingsProvider` Crash
- **Pre-Cached `Settings.*` & `ActivityThread.mProviderMap` `IContentProvider` Wrapping (`ActivityManagerProxy`)**:
  - Pre-warms and dynamically scans all `Settings.Global` / `Settings.Secure` / `Settings.System` / `Settings.Config` (plus OEM Settings classes) `ContentProviderHolder` / `NameValueCache` caches AND `ActivityThread.mProviderMap` records at hook installation, post-target-bind, and pre-`Activity.attach()` (`InstrumentationHook.newActivity`).
  - Also intercepts `IActivityManager.getContentProviderExternal` alongside `getContentProvider`.
  - Resolves real-device Android 16 (API 36) `SecurityException: Package <target> does not belong to <shellUid>` thrown during `Activity.attach() -> PhoneWindow.<init>() -> Settings.Global.getInt() -> ContentProviderProxy.call()`.
- **Official Public-API `AttributionSource.Builder` Sanitization (`AndroidVersionCompat`, `SystemServicesSanitizerProxy`)**:
  - Replaces `AttributionSource` Binder arguments with freshly constructed `AttributionSource.Builder(myUid()).setPackageName(shellPkg)` instances (preserving `attributionTag`, `pid`, `deviceId`, and recursively sanitized `next` chains) in addition to in-place `mAttributionSourceState` mutation, and patches `ContextImpl.mContentResolver.mPackageName`.
- **Expanded System Service & Pre-Cached Singleton Coverage (`SystemServicesSanitizerProxy`, `NotificationAndWindowProxy`, `WifiAndDeviceProxy`, `LocationManagerProxy`, `TelephonyAndIdProxy`)**:
  - Expanded universal package/`AttributionSource`/`WorkSource` sanitization across 45+ Android system services (`accessibility`, `uimode`, `netstats`, `network_management`, `media_metrics`, `statusbar`, `biometric`, `fingerprint`, `locale`, `grammatical_inflection`, `role`, `game`, `sensor_privacy`, `textservices`, `dropbox`, `webviewupdate`, `crossprofileapps`, `virtualdevice`, `isub`, `telephony.registry`, OEM `security`) plus pre-cached static singletons (`DisplayManagerGlobal.sInstance.mDm`, `AccessibilityManager.sInstance.mService`, `InputMethodManager.sInstance.mService`, `ConnectivityManager.sService`).

## [0.7.1-alpha] - 2026-11-27

### Fixed — Android 12–16 Real-Device Clone Launch Stability & 16KB Compliance
- **100% Native 16KB Page-Size Compliance (`shell-arm64.apk`)**:
  - Upgraded `org.lsposed.hiddenapibypass:hiddenapibypass` from `4.3` to `6.1` (fixing Android 15/16 ART `ArtMethod` layout bypass failures).
  - Upgraded `com.bytedance:bytehook` from `1.0.9` to `1.1.1` (replacing 4KB-aligned `libbytehook.so` with `0x4000` 16KB-aligned `libbytehook.so` + `libshadowhook.so`).
  - Switched `container-engine` native STL from `c++_shared` to `c++_static`, eliminating 4KB-aligned `libc++_shared.so` from clone shells and shrinking clone APK size (~1 MB saved). Verified every `.so` inside `shell-arm64.apk` is `0x4000` aligned via `llvm-readelf -l`.
- **Legacy `PackageInfo.signatures` Population & Split `getPackageInfo` Calls (`VirtualPackageParser`)**:
  - Always populates both `PackageInfo.signingInfo` AND legacy `PackageInfo.signatures[]` on Android 9+ (fixing fatal `NullPointerException` / JNI `GetObjectArrayElement(null)` aborts in native SDKs and integrity checks).
  - Splits large `PackageManager.getPackageInfo()` queries into per-category Binder calls (`fetchSplitPackageInfo`) to eliminate 1MB `TransactionTooLargeException` crashes on large apps.
- **Universal System Service Identity & `AttributionSource` Sanitizer (`SystemServicesSanitizerProxy`, `ActivityTaskManagerProxy`, `ActivityManagerProxy`, `ActivityClientControllerProxy`)**:
  - Sanitizes `targetPkg -> shellPkg`, recursive `AttributionSource` chains (`getNext()`), `WorkSource`, and `/Android/data|obb|media/<targetPkg>` `IStorageManager.mkdirs()` paths across 24+ system Binder services (`appops`, `alarm`, `jobscheduler`, `connectivity`, `audio`, `media_session`, `clipboard`, `input_method`, `autofill`, `mount`, `power`, `user`, `account`, `shortcut`, `credential`, `permissionmgr`, `uri_grants`, `graphicsstats`, `device_policy`, `usagestats`, `display`, `search`, `vibrator_manager`, `bluetooth_manager`, `media_router`).
  - Sanitizes empty/target calling package in `IActivityManager.getIntentSender*` (fixing AndroidX `WorkManager` `ForceStopRunnable` `SecurityException`).
  - Handles `VersionedPackage` in `PackageManagerProxy.getPackageInfoVersioned` and empty/shell package `ComponentName` in `PackageManagerProxy.getProviderInfo` (fixing `androidx.startup.InitializationProvider` `NameNotFoundException`).
- **Authentic ClassLoader, Resources & ActivityThread Binding (`TargetAppLoader`, `HCallbackHook`, `InstrumentationHook`, `VirtualProcessManager`)**:
  - Replaced anonymous `PathClassLoader` subclass and removed re-entrant `Runtime.nativeLoad()` (preventing duplicate `JNI_OnLoad` crashes and ART `Unsupported class loader` issues).
  - Uses OS-managed `PackageManager.getResourcesForApplication(targetPkg)` in `REFERENCE` mode to preserve Split APKs, `TrichromeLibrary`/shared libraries, and OEM RRO overlays.
  - Binds `mBoundApplication.info`/`appInfo`/`processName`, `mInitialApplication`, `mOuterContext`, and `mBasePackageName` inside `:p0..:p9`, supports non-zero multi-user profile paths in `VirtualEnvStore`/`VirtualCore`, slims parceled `ActivityInfo` metadata, and adds an Android 15/16/17 `mLaunchingActivities` sweep safety net.

### Added
- **Built-in Clone Crash Diagnostic Recorder (`VirtualCore`, `ShellLauncherActivity`, `ShellBridgeProvider`)**: Captures uncaught exceptions inside clone processes to `ms_config/last_crash.txt`, exposes `CMD_GET_LAST_CRASH`, and displays a scrollable crash stack trace with one-tap copy when a clone crashes immediately on launch.

## [0.7.0-alpha] - 2026-11-27

### Added
- **Multi-Waypoint Route Simulator (`RoutePlannerActivity` & `RouteSimulatorService`)**: Full-screen Amap/OSM multi-waypoint planner with live polyline rendering, one-tap 1.4km closed loop generator, 4 speed presets (walk/run/bike/drive), 3 loop modes (round-trip/closed-loop/once), and Haversine distance/bearing 1Hz container GNSS playback.
- **Full 18+ Field Device & Network Profiles (`TelephonyAndIdProxy`, `WifiAndDeviceProxy`, `FeaturePanelsUi`)**: Luhn-valid `IMEI`/`IMEI2`/`MEID` (including virtual Telephony binder synthesis on Wi-Fi tablets/emulators), `ANDROID_ID`, `MAC` (with Native `/sys/class/net/wlan0/address` IO redirect), Default Gateway/IP/Netmask/DNS, Hardware Serial (`Build.SERIAL` + `ro.serialno` + `device_identifiers`), Fingerprint, Manufacturer, Brand, Model, Device, Product, Board, Hardware, Android Release, Display/Build ID, Incremental, Security Patch, Carrier Name, and 6 flagship presets.
- **Wi-Fi Privacy Protection Mode**: Hides real surrounding Wi-Fi scan lists (`getScanResults`) and saved networks (`getConfiguredNetworks` / `ParceledListSlice`-safe) while serving container-configured SSID/BSSID/IP/Gateway/DNS.
- **Camera Privacy Shield (`StubCameraProxyActivity`)**: Intercepts container `ACTION_IMAGE_CAPTURE` requests without requiring real camera permission, returning a user-selected local gallery photo (bounds-checked anti-OOM downsampling) or built-in privacy shield bitmap with live interception counter.
- **Container Step Counter Modifier (`StepCounterProxy`)**: Virtual `TYPE_STEP_COUNTER` sensor proxy supporting Fixed, Multiplier, and Auto-Walk modes across per-Activity `SystemSensorManager` instances, even on devices lacking hardware pedometers.
- **In-Container Ad Hygiene (`AdBlockEngine`)**: Intercepts/auto-dismisses known third-party ad SDK splash & interstitial components with live blocked count telemetry.
- **Selectable Sandbox Kernels (`SandboxKernelMode`)**: Home & Toolkit kernel switcher with **Standard 16KB v2**, **HarmonyOS/EMUI Anti-Crash Compat** (auto-recommended on Huawei/Honor hosts with OEM partition whitelists and safe `mBoundApplication` guard), and **Android 15/16/17 Forward-Compat** (API 35–37 `ClientTransaction`/`LaunchActivityItem` token reflection).
- **2×4 Flagship Home Quick-Action Matrix**: Direct first-screen access to Map Picker, Route Planner, Full Device Profile, Wi-Fi Protect, Camera Protect, Step Modifier, Ad Hygiene, and Xposed Manager.

### Fixed & Hardened
- Hardened `elf_got_hook.cpp` with `e_machine` architecture check, `.odex`/`.oat`/`.vdex`/`libhoudini`/`libhilog`/`libmaple` exclusions, and full `/proc/self/maps` readability bounds checks.
- Strict host-only `SignatureGuard`, collision-free clone sequence allocation (`CloneFactory.allocateNextSequence`), explicit Room v1→v2→v3→v4 migrations with exported schemas, atomic `VirtualEnvStore` writes with Zip Slip protection, and Android 14+ `specialUse` foreground service compliance.
- Resolved Android Lint `MissingSuperCall` in `LockOverlayActivity` using modern `OnBackPressedCallback`.

## [0.6.0-alpha] - 2026-11-27

### Added
- **Interactive Full-Screen Map Picker (`MapPickerActivity`)**: Pure-Compose tile map engine supporting Amap Standard (`GCJ-02`), Amap Satellite, and OpenStreetMap (`WGS-84`) with automatic bidirectional `WGS-84 <-> GCJ-02` projection, landmark search, real-device GPS sampling (`定位到当前设备真实位置`), directional `±50m` micro-tuning, and one-tap「选点并开摇杆」launch.
- **Xposed 16KB Compatibility Engine (`XposedModulesActivity` & `de.robv.android.xposed.*`)**: Non-root per-clone module scope management, external Xposed APK scanner (`xposedmodule=true` + `assets/xposed_init`), 3 instant built-in modules (`FLAG_SECURE` removal, Activity lifecycle tracer, Xposed self-check), and live container log viewer over signature-verified `ShellBridgeProvider`.
- **Flagship Light Material 3 UI**: Redesigned Home with gradient hero header, 5 pastel quick-action badges, 1-tap「速建」clone creation, color-coded clone status pills, live Amap map preview card, and collapsible advanced parameters.
- **Notification, Toast & Window Compatibility (`NotificationAndWindowProxy`)**: Intercepts `INotificationManager`, `Toast.sService`, `IWindowManager`, and `IWindowSession` to sanitize `LayoutParams.packageName` on Android 11–16.

### Improved
- Authentic AOSP startup sequence in `TargetAppLoader` (`attach` -> `installLocalProviders` -> `XposedRuntime` -> `Application.onCreate`).
- Full `PackageManagerProxy` resolution for Receivers, Providers, Services, UIDs, and authentic store installer metadata.
- Zero main-thread I/O on Home & EnvLocation tabs (async icon decoding cache, async real-device snapshot, concurrent IPC status queries, `RGB_565` tile decoding with `trimMemory` on map exit).

## [0.5.0-alpha] - 2026-11-27
- Default **1:1 Real-Device Environment Mirroring** (`HostDeviceSnapshot`) + **Based-on-Host Fine-Tuning** (preserving real hardware Build fields while subtly tweaking `ANDROID_ID` tail and Wi-Fi `BSSID` tail).
- Built-in isolated `:browser` process **Privacy Browser** (zero ANR, auto process destruction on exit) and Room-backed **Private Notes**.
- Desktop pinned clone shortcuts (`ShortcutManagerCompat`), one-tap cache cleaner, and instant simulated incoming call.

## [0.4.0-alpha] - 2026-11-26
- **Android 15/16 16KB Page Size Alignment**: `libms_iohook.so` linked with `-Wl,-z,max-page-size=16384`; `ApkRepackager` aligns all STORED `.so` entries to `16384` bytes; embedded non-debuggable Release `arm64`/`arm32` shell templates.
- Zero-copy `REFERENCE` mode fast-path (~35ms cold prepare) and APK-inline ELF GOT/PLT patching (`elf_got_hook.cpp`).
- 1Hz continuous virtual GNSS streaming (`LocationManagerProxy`) and live Floating Virtual Joystick (`FloatingBallService`).

---

### Known Limitations & Pre-v1.0 Roadmap (Before Public Stable Release)
- [ ] Optional 16KB-compiled ART full-method inline hook backend (e.g., 16KB LSPlant/Pine build) for external Xposed modules that hook arbitrary app-internal methods beyond Framework/Lifecycle hooks.
- [ ] Broader commercial packed/hardened app compatibility (e.g., custom native packers, Play Integrity / SafetyNet-gated apps, Google Play Services multi-account sign-in).
- [ ] Shizuku silent `IPackageInstaller` session commit for zero-prompt batch cloning.
- [x] Multi-waypoint route planner & automated route playback (`RoutePlannerActivity` + `RouteSimulatorService`).
- [ ] GPX file import/export and offline map tile caching controls.
- [ ] End-to-end instrumentation tests across physical Android 13 / 14 / 15 / 16 devices (ARM64 + 16KB page size kernels).
