# Changelog

## 1.1.0 — in verification (single reviewed push)
- Full A-to-Z feature pass per QA_AUDIT.md + CODE_REVIEW.md: repository layer, real Notifications/Privacy/About screens (placeholder component deleted), APK file picker, SAF folder scan, usage-stats detection, NetworkStats usage, native aggregate stats, dashboard customization, onboarding persistence, warning worker, benchmark consistency.

## 1.0.0
- Initial build: project scaffold, design system, navigation for all 26 screens, native C++17
  engine with JNI bridge, real dashboard/battery/thermal/storage/network/device-info/benchmark/
  security measurements, Room history. See DEVELOPMENT_STATUS.md for the verified state per phase.

## 1.1.0 — 2026-12-07
- Complete feature depth for all modules A–M and all 26 screens (see QA_AUDIT.md).
- Native engine expanded: statistics, signal analysis, benchmark kernels, memory
  patterns, per-core CPU, health breakdown, thermal prediction (all host-tested).
- Architecture: per-screen ViewModels, domain use-case layer, repository completion
  (prune/clearAll/count on every table), charts library.
- New: background MonitoringService (opt-in), backup & restore (JSON round-trip),
  data-integrity checker, cleanup planner, network quality grading, automatic game
  profile selection with safety overrides, launcher shortcuts.
- Fixes: gaming-session double-insert; sidebar sessions now recorded; smoke-test
  threading/timing hardening.

## 1.1.1 — 2026-12-07 (CORRECTION + Game Mode deep pass)
- CRITICAL real-phone fixes: the manifest now declares the permissions the
  features always required — SYSTEM_ALERT_WINDOW (sidebar), PACKAGE_USAGE_STATS
  (game detection), QUERY_ALL_PACKAGES (Game Library visibility),
  ACCESS_NOTIFICATION_POLICY (DND), FOREGROUND_SERVICE_MEDIA_PROJECTION
  (screenshot service), READ_MEDIA_* / READ_EXTERNAL_STORAGE (media totals,
  now also runtime-requested from the Storage screen with reload on grant).
  In v1.1.0 these features could not work on a real device; sorry, Boss.
- Game launch is a real flow: launch-intent check → overlay-permission check
  with working grant button → sidebar starts → game opens; failures explain
  themselves. Permission screens re-check grants on return from Settings.
- ManifestPermissionsTest guards the permission contract in CI.
- Profiles now DO things (domain/ProfileBehavior, single source of truth):
  Performance = 1s metric refresh + thermal warnings at 40°C; Balanced = 2s/43°C;
  Battery Saver = 4s refresh + one-step dim on apply + warnings at 45°C.
  Still no overclock/FPS claims — the mapping documents exactly what changes.
- Sidebar sampler now runs the whole session: records MEASURED session deltas
  on the session row (battery start→end, start/end temp, peak temp; DB v4).
- Session recording is durable: WorkManager SessionRecordWorker replaces the
  fire-and-forget onDestroy coroutine that could lose sessions on process death.
- Per-game brightness memory: manual brightness set during a game is remembered
  per package and re-applied on the next session for that game; original
  brightness still restored when the assistant stops.
- Crosshair overlay toggle in the sidebar panel (visual-only, NOT_TOUCHABLE).
- Auto-profiler is now history-aware: a game whose recorded sessions average
  ≥44°C peaks (≥2 sessions) is stepped from Performance to Balanced with the
  measured figure cited in the reason.
- Screenshot button deep-links to Floating Assistant Settings (nx_route).
- Real bug fix carried over: GamesViewModel one-shot queries run on
  Dispatchers.IO (were blocking the main thread during composition).
- Session history rows show the measured summary (duration · drain · peak temp)
  for sidebar-recorded sessions; unmeasured fields honestly say "not recorded".
