# Batter 2.0 — implementation status against PRD v3.0

AS-IS and TO-BE are kept separate on purpose (PRD §4.6). "Verified" means a test or build demonstrates it; "Not verified on device" means it compiles, passes lint and was code-reviewed but has never run on a physical phone.

## Design choices that keep it light
| Choice | Why |
|---|---|
| Passive mode has **no resident process**: one chained `JobScheduler` job (alternating ids, persisted), adaptive 15–120 min delay, plus free system broadcasts (plug/unplug, low battery, boot, app update) | The old app held a foreground service + permanent notification forever. |
| Optional **Reliable mode**: event-driven foreground service (screen on/off, whole-percent changes). No timers, no polling. The passive job acts as its watchdog | Addresses "monitoring sometimes stops" (§4.5-10) without polling. |
| **Diagnostic mode**: user-started 15/30/60 min, 20 s sampling, visible notification, stops itself | §10.1 |
| **Live mode**: only while the Now tab is visible (battery broadcast + 3 s refresh of current) | §10.1 |
| Plain SQLite, zero runtime libraries, no `INTERNET` permission, Java | §16.1, §2.7. Room was not needed. Release APK ≈ 55 KB. |

## Phase-by-phase
| PRD phase | State | Evidence / notes |
|---|---|---|
| 0 Reliability foundation | Done | Full reset (`Db.reset` + prefs + jobs + notifications); monotonic `elapsedRealtime` + boot count for all durations; all DB/UsageStats work off the UI thread; CPU/wall/rows counters per mode; no sensitive data logged. Unit tests for the maths. Monitoring interruptions are **recorded as gap events** rather than reproduced; real-device soak is still needed. |
| 1 Measurement & persistence | Done | `s` table keeps raw values + wall + monotonic + boot id + mode; unavailable/implausible readings stored as NULL, never zero; units and current sign learned at read time; capability screen; sessions table outlives raw-sample retention; retention purge; gap events. Room migrations N/A (SQLite helper, schema v1). |
| 2 Battery mathematics | Done | Screen-on/off drain by constrained least squares over mixed intervals; charge-counter-refined level; rhythm-aware runtime with a data-quantity-based range; MAD/robust-z; capacity from charge-counter session spans with range. *Unit-tested on synthetic data* (`AnalyticsTest`, `PipelineTest`). Not validated against a controlled external reference (PRD §19.5). |
| 3 Personal behaviour | Done (basic) | Learning gates (6 h / 8 standby runs), hour-of-day screen rhythm, charging habits, context separated (on/off/charging). Weekday/weekend split, gaming/video/nav contexts: **not implemented**. |
| 4 App intelligence | Done (basic) | Dominant-foreground-app association per interval, "associated with" wording, importance stars, risk text. No per-app background-activity indicator exists for ordinary apps, so none is claimed. |
| 5 Adaptive monitoring & overhead | Done (basic) | Adaptive cadence policy, modes, own CPU/wall/rows/DB-size accounting. **Energy overhead is not measured** (not possible for an ordinary app); needs the §18.2 controlled experiment on a real device. |
| 6 Optimisation policy & evaluation | Done (Level 1 + settings routes) | Evidence/confidence/risk on every recommendation, Android settings deep-links, decision log, before/after outcome with explicit "uncontrolled comparison" wording. No Level-2 programmatic changes (none exist for third-party apps). |
| 7 Post-update adaptation | Done (basic) | Build fingerprint change → event, 3-day alert hold-back, pre/post standby comparison. |

## Not verified on device (be sceptical here)
- UI layout and rendering on real screens (no emulator available in the build environment).
- JobScheduler cadence on vivo/other OEM builds; app-standby-bucket throttling of jobs if the app is never opened (use Reliable mode if gaps appear).
- Whether `ACTION_POWER_CONNECTED/DISCONNECTED` manifest receivers are delivered on Android 15 (the job chain does not depend on them).
- `current_now` unit/sign heuristics across OEMs; charge-counter unit heuristic; rated capacity via the internal `PowerProfile` (best effort, may be blocked — manual entry exists).

## Ideas added beyond the PRD
Standby-run list (overnight report), charge-time ETA, time-of-day-aware runtime, signal-quality-aware CSV export, OEM-specific "allow background" tips, stable signing key so builds update in place.
