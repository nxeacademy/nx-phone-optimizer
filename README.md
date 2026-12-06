# NX Phone Optimizer

**UNLOCK YOUR DEVICE. OPTIMIZE YOUR EXPERIENCE.**

A genuine, non-root Android utility: real device measurements, safe user-confirmed cleanup,
game mode with per-game profiles and a floating assistant, heuristic security audits, and a
C++17 native engine (JNI/CMake/NDK) for metric math, health scoring and benchmarks.
No fake RAM cleaning, no fake antivirus, no invented FPS — unsupported measurements show **N/A**.

- Package: `com.nx.optimizer` · Version 1.0.0 · Android 8–16 (min SDK 26, target/compile SDK 36)
- Kotlin + Jetpack Compose + Material 3 · Room · DataStore · Coroutines + WorkManager
- Architecture: Presentation → Domain → Data → Android APIs / Native Engine (MVVM + Clean Architecture)
- Offline-first. No backend. No analytics or telemetry.

## Build (Linux/macOS/Windows)
Requires JDK 17, Android SDK 36, NDK 27.x, CMake 3.22.1.

```
./gradlew testDebugUnitTest
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # release signing via keystore properties — never commit keys
./gradlew bundleRelease
```

Native host tests (no device needed):
```
g++ -std=c++17 -I app/src/main/cpp/include native-tests/native_tests.cpp \
  app/src/main/cpp/src/*.cpp -o native_tests && ./native_tests
```
(cpp/jni excluded on host — JNI bridge is Android-only.)

## Project layout
Root folder `NXPhoneOptimizer/` inside `~/workspace/nx-phone-optimizer/` is the Android Studio project root.
See DEVELOPMENT_STATUS.md for verified phase status, CHANGELOG.md and PRIVACY.md.
