# Contributing to MultiSpace

Thank you for your interest in contributing to **MultiSpace**!

## Development Prerequisites
- **JDK 17** (e.g., Temurin / OpenJDK 17)
- **Android SDK 34** + **Build Tools 34.0.0**
- **Android NDK 26.1.10909125** + **CMake 3.22.1**
- Android device or emulator running **Android 7.0 (API 24) – Android 16**

## Building Locally
1. Create a `local.properties` file in the repository root pointing to your Android SDK:
   ```properties
   sdk.dir=/path/to/your/android-sdk
   ```
2. Build the 16KB Release standalone shell templates and sync them into `:app`:
   ```bash
   ./gradlew :sandbox-shell:assembleArm64Release :sandbox-shell:assembleArm32Release :app:syncShellTemplates
   ```
3. Run all white-box unit tests:
   ```bash
   ./gradlew :repackager-core:test :app:testDebugUnitTest
   ```
4. Build the host APK:
   ```bash
   ./gradlew :app:assembleDebug
   ```

## Architectural Rules & Guardrails
- **Clean-room only**: Never copy decompiled code, binary blobs, or proprietary assets from closed-source apps.
- **Strict 16KB Alignment**: Any native `.so` bundled into `:sandbox-shell` MUST be compiled with `-Wl,-z,max-page-size=16384` and verified with `llvm-readelf -l` (`LOAD` align `0x4000`).
- **Legitimate Use Only**: Pull requests designed to bypass app authentication, anti-fraud checks, attendance verification, DRM, or platform access controls will not be accepted.
- **No Secrets**: Never commit `.jks`, `.keystore`, `local.properties`, or personal machine paths.
