# Privacy — NX Phone Optimizer

- All data (metrics, benchmarks, audits, game library, settings) is stored **locally** in a Room
  database and DataStore on the device. There is no backend, account, analytics, or telemetry.
- Internet is used only for user-triggered network diagnostics. No data leaves the device.
- Permissions are minimal and requested only when their feature is used:
  INTERNET, ACCESS_NETWORK_STATE, VIBRATE, POST_NOTIFICATIONS (API 33+), FOREGROUND_SERVICE
  (special-use, for the user-enabled floating assistant). Overlay and usage-access are special
  permissions granted by the user in system settings, from inside the app, with a skip path.
- NX does **not** request QUERY_ALL_PACKAGES, MANAGE_EXTERNAL_STORAGE, WRITE_SECURE_SETTINGS,
  READ_LOGS, or root access.
- Deletion is always preview-first and user-confirmed. Nothing is silently deleted.
- Security audits are heuristic warnings only — NX is not an antivirus and never labels an app
  malware based on permission requests alone.
