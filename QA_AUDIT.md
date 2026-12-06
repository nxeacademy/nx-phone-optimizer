# QA_AUDIT — NX Phone Optimizer v1.1.0 (prompt-vs-code, final pass 2026-12-07)

Standard: a row is Implemented only with working code + test/CI/emulator evidence.
Verification stack: GitHub Actions build job (JVM unit tests + native host tests +
signed release + AAB), API 26 emulator smoke job (instrumentation suite), local
kotlinc/JUnit and g++ host-test runs recorded in DEVELOPMENT_STATUS.md.

| Module | Status | Evidence |
|---|---|---|
| A Dashboard | Implemented | Live snapshot + native health, Room recording (dashboard + MonitoringService), per-core native bars, health breakdown (native JNI + labelled fallback), drain/forecast/warning cards, card-visibility prefs, multi-series LineChart |
| B Optimization Center | Implemented | One-tap scan → findings cards (shared GetOptimizationAdviceUseCase, also used by sidebar), results history with per-run deltas, File Cleaner: scan → preview → per-item selection → SHA-256 duplicate verify → confirmed delete → OptimizationEntity recorded; CleanerPlanner dry-run plan |
| C Game Mode | Implemented | Launchable games, search, favorites/categories, profile editor persisted (Room via ManageGamesUseCase), usage-stats detection (CATEGORY_GAME), sessions recorded start→update (double-insert bug fixed), session history + SessionAnalytics, auto profile via GameAutoProfiler (thermal/low-battery override with stated reason) |
| D Floating Assistant | Implemented | Draggable edge rail + snap + persisted position, expandable panel: live metrics, session timer, real analysis (same use-case), profile cycling + auto-apply, brightness ±/restore, DND toggle w/ policy flow, screenshot via MediaProjection consent (ScreenshotService → Pictures/NX), opacity/size prefs via OverlayViewModel, sessions ≥30s recorded when usage access identifies the game. Call blocker: PLATFORM LIMITATION — Android allows call screening only for the default dialer role; documented in-app, never faked |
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
