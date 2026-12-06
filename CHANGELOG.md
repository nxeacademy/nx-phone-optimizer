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
