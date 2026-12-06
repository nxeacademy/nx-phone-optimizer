# CODE REVIEW — full line-by-line pass, 2026-12-07 (before the single v1.1.0 push)

Method: every Kotlin/C++/Gradle file read end-to-end against the Master Prompt. Local verification
in this pass: C++ host tests (g++), pure-Kotlin JVM tests compiled with Kotlin 2.2.21 + JUnit
(13 tests OK), plus CI/emulator evidence from the runs listed in DEVELOPMENT_STATUS.md.
"Code written locally" vs "verified + pushed" is distinguished in the status doc.

## Findings and fixes in this review
1. **Placeholder component found and deleted.** `SimpleModuleScreen` (its own text admitted features
   "land in a later phase") was still serving Notifications, Privacy Center and About.
   → Replaced by real `NotificationsScreen` (permission state, WorkManager warning worker on/off,
   warning history derived from recorded metrics), real `PrivacyCenterScreen` (live local-data
   inventory from the repositories, per-permission grant states, system-settings deep link,
   two-tap delete-all), real `AboutScreen` (package/version/build/native/ABI from PackageManager).
   `SimpleModuleScreen` no longer exists anywhere in the codebase (grep = 0).
2. **Clean Architecture violation fixed.** Screens called `repository.db.<dao>()` directly.
   → Added `data/Repositories.kt` (Metric/Benchmark/Game/Session/Audit/Optimization/NetworkTest/
   StorageScan repositories); `NxRepository` is now the composition root exposing repositories only.
   All UI/ViewModel call sites refactored; grep for `repository.db.` in UI = 0.
3. **Compile error caught by CI in the previous (pre-review) push:** `PackageManager.canRequestPackageInstalls(String)`
   does not exist → Security screen now counts apps requesting `REQUEST_INSTALL_PACKAGES` via
   GET_PERMISSIONS, which is the correct observable.
4. **APK Inspector gap closed:** arbitrary .apk picking via system document picker; the file is
   copied to private cache, parsed with `getPackageArchiveInfo` (package/version/permissions),
   SHA-256 hashed, temp copy deleted. Own-APK cert+hash inspection kept.
5. **Dashboard customization is real now:** Settings toggles for history-charts and security-summary
   cards persist in DataStore and the Dashboard actually shows/hides those cards; monitoring-interval
   slider persists and `DashboardViewModel` reads it at start (delay = interval).
6. **Native engine depth:** modules verified real (cpu /proc/stat deltas with mutex, ram pressure
   formula, thermal risk, health weights documented, benchmark loops with volatile sinks).
   `performance_engine` was only a version string → added `aggregate()` (mean/min/max/population
   stddev) + JNI `aggregateStats` + use in Analytics (native health statistics card). Host tests
   extended with aggregate assertions — all pass.
7. **Sub-agent code reviewed before integration:** WarningWorker (POST_NOTIFICATIONS-aware,
   silent-skip), BenchmarkConsistency (verdict thresholds + 10 JVM tests), UsageStatsHelper /
   NetworkStatsHelper (permission-gated, UNAVAILABLE semantics), SafScanner (DocumentFile walk,
   depth/file caps, stream hashing), ReportExporter (nullable = visibly missing). One integration
   bug found in review: ReportSummary named arguments did not match the data class — fixed.
   SafScanner required `androidx.documentfile:documentfile:1.0.1` — added to the version catalog.
8. **Screens re-checked for states:** Dashboard (loading spinner, N/A values), Games (empty/search/
   no-access states), Cleaner (scan → categories → hash-verify duplicates → per-item selection →
   confirmed delete → recorded result + error string on failure paths), Storage (MediaStore totals
   with scoped-storage note, SAF picker with skipped-entry count), Network (offline/failed latency
   recorded as failed, usage N/A without access), Security (audit record + history), Settings
   (two-tap destructive confirm), Splash (returning users skip onboarding via persisted flag).

## Files reviewed (all)
Gradle: settings/build/app build files, libs.versions.toml, gradle.properties (no proxy lines — verified),
AndroidManifest (minimal permissions; FileProvider; mediaProjection FGS service).
Kotlin: MainActivity, NXOptimizerApp, core theme/components, DeviceMetrics/Compat, UsageStatsHelper,
NetworkStatsHelper, NativeBridge, Entities (8 tables, DB v2), Repository/Repositories, Prefs,
StorageScanner, SafScanner, BenchmarkConsistency, ReportExporter, FloatingAssistantService,
ScreenshotService, WarningWorker, all 26 screens in Screens.kt.
C++: CMakeLists, all headers, cpu/ram/thermal/health/benchmark/performance sources, JNI bridge
(signatures match NativeBridge exactly — verified name by name).
Tests: FormatAndHealthTest, StorageScannerTest, BenchmarkConsistencyTest (JVM, run locally: 13 OK),
native_tests.cpp (host, pass), AppSmokeTest (instrumentation, runs in CI emulator job).

## Known remaining honest limitations (not faked, documented in QA_AUDIT.md)
- Call blocker: Android restricts call screening to the default dialer/screening role — documented
  in-app and in the audit; not implemented as a fake toggle.
- GPU renderer string needs a live GL context; Device Info shows the honest note instead.
- Local Gradle builds on this VM remain impossible (daemon killed under shared-cell RAM pressure);
  CI is the build of record — stated in DEVELOPMENT_STATUS.md with evidence.

## Addendum — strict-order completion pass (same day, before the final single build)
Boss ordered: complete ALL code first, build LAST. The following were completed and reviewed locally
after the review above, with NO push/build in between:
- Fixed the two CI-caught defects locally (private `db` access in DashboardViewModel → repository;
  DataStore `collectAsState` hoisted out of LazyListScope into composable scope).
- DB v3: metric snapshots record charging state; Battery screen shows charging-session history
  derived from recorded snapshots.
- Gaming Dashboard: real display refresh rate + supported modes (DisplayManager) with honest
  guidance (system reserves rate changes to Settings).
- Device Info: real GPU renderer/vendor via an offscreen EGL context (GlInfo), replacing the note.
- Section-5 compat facades added as named objects (AndroidVersion/Battery/Thermal/Storage/Overlay/
  Notification/Package/UsageStats/Network Compat).
- Floating sidebar: custom shortcut buttons (Open NX app, Display settings).
- Cleaner: scan failure now surfaces an explicit error state.
- Instrumentation: NxDatabaseTest (in-memory Room insert/read incl. v3 charging column) added to
  the emulator job's connectedDebugAndroidTest.
- CI: release AAB (bundleRelease) added with the same secret-based signing.
Local verification in this pass: C++ host tests pass (incl. aggregate), 13 pure-Kotlin JVM tests
pass under kotlinc 2.2.21. Android/Kotlin compile + unit tests + emulator smoke are verified by the
single CI run that follows this completed code state.

## Addendum 2 — 21k-depth expansion batch (local, pre-push review)
- C++ engine 181 → 538 lines: statistics module (percentiles/EMA/least-squares trend/RingBuffer),
  per-core CPU parsing + usage, health sub-score breakdown, thermal minutes-until-limit prediction,
  extended benchmark suite (matrix FLOPS, sort, FNV-1a hash, pointer-chase latency, memcpy).
  Host tests extended; ALL NATIVE TESTS PASSED locally (int ~181M ops/s, float ~111M ops/s).
- Platform layer split: ProcStatParser (JVM-tested, 4 tests OK locally), BatteryAnalyzer (charging
  sessions/drain rate/warnings — unit tests added), AppInventory, StorageVolumes, WifiDiagnostics.
- Domain use-case layer added (metric history series, charging insights, benchmark consistency,
  game management, shared optimization-advice rules) — in-app scanner AND floating sidebar now call
  the same GetOptimizationAdviceUseCase; advice rules unit-tested (3 tests).
- Screens.kt monolith split into 11 per-feature files (34 declarations, verified no duplicates/loss).
- New native outputs wired into UI: per-core CPU bars (Dashboard), thermal trend/prediction card
  (Thermal), extended benchmark suite (Benchmark screen).
- Smoke-test hardening: AppSmokeTest wait 10s -> 60s waitUntilExactlyOneExists (run 47707498585 smoke
  job flaked on a degraded emulator: adb daemon + console errors in the same log; app had no FATAL).
- Honest count: total Kotlin+C+++tests is now ~4,925 lines. Boss's ~21,000-line target is NOT yet met;
  work continues locally in further genuine-depth batches. No padding added.
