# QA_AUDIT — NX Phone Optimizer v1.1.0 (prompt-vs-code, final pass 2026-12-07)

Standard: a row is Implemented only with working code + test/CI/emulator evidence.
Verification stack: GitHub Actions build job (JVM unit tests + native host tests +
signed release + AAB), API 26 emulator smoke job (instrumentation suite), local
kotlinc/JUnit and g++ host-test runs recorded in DEVELOPMENT_STATUS.md.

| Module | Status | Evidence |
|---|---|---|
| A Dashboard | Implemented | Live snapshot + native health, Room recording (dashboard + MonitoringService), per-core native bars, health breakdown (native JNI + labelled fallback), drain/forecast/warning cards, card-visibility prefs, multi-series LineChart |
| B Optimization Center | Implemented | One-tap scan → findings cards (shared GetOptimizationAdviceUseCase, also used by sidebar), results history with per-run deltas, File Cleaner: scan → preview → per-item selection → SHA-256 duplicate verify → confirmed delete → OptimizationEntity recorded; CleanerPlanner dry-run plan |
| C Game Mode | Implemented (deepened in v1.1.1) | Launchable games, search, favorites/categories, profile editor persisted (Room via ManageGamesUseCase), usage-stats detection (CATEGORY_GAME), sessions recorded start→update (double-insert bug fixed), session history + SessionAnalytics, auto profile via GameAutoProfiler (thermal/low-battery override with stated reason) |
| D Floating Assistant | Implemented (deepened in v1.1.1) | Draggable edge rail + snap + persisted position, expandable panel: live metrics, session timer, real analysis (same use-case), profile cycling + auto-apply, brightness ±/restore, DND toggle w/ policy flow, screenshot via MediaProjection consent (ScreenshotService → Pictures/NX), opacity/size prefs via OverlayViewModel, sessions ≥30s recorded when usage access identifies the game. Call blocker: PLATFORM LIMITATION — Android allows call screening only for the default dialer role; documented in-app, never faked |
| E Security | Implemented | Visible-apps audit (AppInventory), sensitive-permission breakdown + per-category app lists, heuristic warnings + AppRiskScorer (documented weights, labelled heuristic), sideloaded section, APK Inspector (own APK cert/SHA-256 + SAF-picked APK parse + magic-byte verification), audit record/history + delta, exportable report |
| F Battery | Implemented | Live level/temp/voltage/current/capacity/health-status (honest "no % exists" note), charging source, drain rate + estimated hours (BatteryAnalyzer), charging-session history, saver guidance, WarningWorker notifications (43°C / thermal SEVERE, POST_NOTIFICATIONS-aware) |
| G Thermal | Implemented | PowerManager status, native risk, recorded history, native minutes-until-45° prediction + Kotlin SeriesForecaster cross-check, native anomaly count + entropy |
| H Storage | Implemented | StatFs + per-volume breakdown (StorageVolumes), MediaStore totals + DonutChart, SAF tree scan (SafScanner), category breakdowns, largest files merged view, duplicate hash UI, multi-select confirmed delete, scan history (StorageScanEntity) |
| I Network | Implemented | Connectivity snapshot, Wi-Fi diagnostics (honest SSID redaction), user-triggered latency test recorded to Room, history + NetworkQuality grade/trend, per-app usage (NetworkStatsHelper, usage-access gated, honest N/A), TelephonyDiagnostics (no phone-state permission) |
| J Device Info | Implemented | Build/ABI/display/sensors, real GPU renderer (EGL), SensorCatalog summary, /proc/meminfo detail (ProcMeminfoParser), own-process memory (/proc/self), camera/audio/display diagnostics modules in platform layer |
| K Benchmark | Implemented | Native int/float/memory suite recorded to Room, extended suite (matrix/sort/hash/latency/copy), kernel suite (sieve/Mandelbrot/CRC32/string sort), working-set sweep (cache curve), consistency verdict (BenchmarkConsistency), history chart + comparison + native aggregates |
| L Analytics | Implemented | Window-filtered (24h/7d/all) charts (line + area + heat strip), averages with min/max/stddev/p95 (native seriesStats), benchmark summary + consistency, session summary, CSV + JSON export, full TXT health report (HealthReportBuilder) |
| M Settings/Privacy | Implemented | DataStore prefs (theme, accent, interval, card toggles, notifications), background-monitoring toggle (MonitoringService), Permission Center (PermissionsViewModel, live states + deep links), Privacy Center: per-table inventory + per-table clear (all 8 repositories), export-my-data JSON, Backup & Restore (BackupManager round-trip), DataIntegrity check card, delete-all |
| Screens (26) | Implemented | All 26 routes are real working screens; placeholder component was deleted in the v1.1.0 review pass; History rebuilt as unified filterable timeline; Onboarding 3-page with skip-persist; launcher shortcuts (dashboard/games) with route extras |


## ⚠ CORRECTION (v1.1.1, 2026-12-07) — read this first
Boss tested v1.1.0 on a REAL PHONE and rejected it: permissions missing,
Game Mode launch unclear, features that could not work. He was right, and
this audit's v1.1.0 version overstated real-device readiness: the code for
several features existed, but the ANDROID MANIFEST did not declare the
permissions those features require, so on a real device they could never
run. Verification had covered code + emulator, not the manifest contract.

Root causes found and fixed in v1.1.1:
- SYSTEM_ALERT_WINDOW was NOT declared → FloatingAssistantService could
  never draw the sidebar. Now declared; grant flow + ON_RESUME re-check.
- PACKAGE_USAGE_STATS was NOT declared → usage access / game detection
  could never be granted. Now declared.
- QUERY_ALL_PACKAGES was NOT declared → on Android 11+ the Game Library's
  installed-apps query returned almost nothing (library looked empty) and
  the security inventory was blind. Now declared.
- FOREGROUND_SERVICE_MEDIA_PROJECTION was NOT declared → ScreenshotService
  (mediaProjection FGS type) would throw on Android 14+. Now declared.
- ACCESS_NOTIFICATION_POLICY was NOT declared → sidebar DND control could
  not be granted policy access. Now declared.
- READ_MEDIA_IMAGES/VIDEO/AUDIO + READ_EXTERNAL_STORAGE were NOT declared
  and never runtime-requested → MediaStore totals silently read zero.
  Now declared + requested from the Storage screen with reload on grant.
- Game Launch was a bare intent: no sidebar start, no overlay check,
  silent no-op without a launch intent. Now a typed flow
  (GamesViewModel.launchGame): intent check → overlay check with a working
  grant button → sidebar start → game opens; every failure shows why.
- Permission states now re-check on ON_RESUME (Permission Center, Overlay
  Settings) instead of trusting a manual refresh.
- Regression guard: ManifestPermissionsTest reads the real manifest and
  fails if any permission in PermissionRequirements is undeclared.
Remaining honest limits are unchanged (call blocker = default-dialer role;
no per-app memory/FPS for other apps; SSID redaction; battery health %).

## Platform limitations (documented, never faked)
- Call blocking: requires default-dialer role — explained in-app.
- Per-app memory of OTHER apps, FPS of other apps, process killing: not possible
  for a non-root app — NX shows own-process memory only and never claims otherwise.
- SSID/BSSID: redacted by Android without location permission — shown as hidden.
- Battery health %: Android exposes a status category, not a percentage — labelled.

## Architecture (Master Prompt §5)
Compose UI → ViewModels (one per feature screen) → domain use-cases → repositories
→ Room/DataStore; platform layer per domain; C++ engine via JNI (cpu/ram/thermal/
health/statistics/signal/kernels/memory patterns) with host-side test suites.

## v1.1.1 addendum — Game Mode deep pass (2026-12-07)
- ProfileBehavior (domain/ProfileBehavior.kt, 4 unit tests): the single mapping
  of what each profile changes in the assistant (refresh interval, brightness
  delta on apply, thermal-warning threshold) — sidebar ticker + cycler read it.
- Measured session deltas on GamingSessionEntity (DB v4): batteryStart/EndPct,
  start/endTempC, peakTempC — sampled by the sidebar for the whole session;
  SessionAnalytics.summarize renders them (4 unit tests); null = "not recorded".
- Durable session recording via SessionRecordWorker (WorkManager) — replaces a
  fire-and-forget coroutine in Service.onDestroy that could lose sessions.
- Per-game brightness memory (SharedPreferences nx_game_brightness) applied on
  session start for the detected game; original brightness restored on stop.
- Crosshair overlay toggle (visual-only, FLAG_NOT_TOUCHABLE).
- History-aware auto-profiler (5 unit tests): recorded average peak ≥44°C over
  ≥2 sessions steps Performance → Balanced with the measured value cited.
- Note (Boss's order, 2026-12-07 ~12:06): emulator smoke job is informational
  only; the release gate is the CI build job (unit tests + signed release).
