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

## v2.1 algorithm upgrades (all JVM-tested on synthetic data; none validated on a real phone)
| Feature | Method |
|---|---|
| Robust drain rates | Huber IRLS replaces plain least squares, so mislabelled intervals cannot drag the fit |
| Runtime range | 80 day-block bootstrap fits; range = 10th–90th percentile of simulated runtimes; confidence from relative width (previously a fixed heuristic) |
| Per-app drain | All intervals fitted together with non-negative ridge regression (top 12 apps); bootstrap range; recommendation needs the *lower* bound above 1.1× typical. Schema v2 table `sa` stores top-5 foreground ms per interval |
| Self-check | Rolling-origin backtest: predicts each ~3 h window from earlier data only; reports MAE, bias, skill vs a flat-rate guess |
| Change detection | CUSUM on standby-run rates (sustained shifts, not single spikes) |
| Plan ahead | Predicted level at your usual plug-in hour with range |
| Health trend | Theil–Sen capacity trend (needs 6+ sessions over 21+ days) and equivalent full cycles |
Known limits: the bootstrap is only ~87% calibrated vs the nominal 90% in the synthetic test; app attribution needs Usage access and about a week of use; trend and plan need charging history.

## v2.2 research-grade upgrades (see RESEARCH.md; JVM-tested on synthetic data only)
Model-driven Kalman/RTS level smoother with variance weights; weekday/weekend rhythm with shrinkage; brightness covariate (schema v3, manual brightness only); conformal-calibrated runtime range with held-out coverage; effective DC resistance + trend; first-order thermal model; information-driven sampling cadence; 30-day CSV export with full fidelity and an offline `ReplayTest`.

## v2.3 additions (JVM-tested on synthetic data; see RESEARCH.md items 10–16)
Self-experiments (randomised crossover + exact test, morning reminder), sensor audit with adaptive counter noise, OCV/voltage-window health index with fade outlook, false-alarm-budgeted alerts, Bayesian change-point probability, ageing-stress index, what-if sliders. The old CUSUM was removed.

## v2.4 / v2.5 additions
v2.4: fail-soft cached analysis, drift-following (forgetting) model, fuzz tests, CSV restore, cold-start prior, why-today explainer, unplug planner, charge-heat model, mobile-data and charger-quality cards, widget and tile, self-experiment on Batter's own cost.
v2.5: Android-reported state of health beside Batter's index (API 34+), time-at-full nudge, own-cost energy ceiling and analysis CPU, shareable report, welcome card, privacy card, F-Droid-style metadata (`fastlane/`), and Robolectric tests that run the real Android code (sampling, schema upgrade, CSV restore, widget text) on the JVM. Prior-art check in RESEARCH.md. Analysis cost: about 13 ms per run on a 480-sample history (JVM, warm); not measured on a phone.

## v2.6
Anonymised research export (raw sensor values, hours since start instead of dates, no app names or brightness) and a USB-power-meter check of the charge counter (counter energy vs meter Wh; efficiency must land in 60-100%). Both JVM-tested; the meter check has never been tried with a real meter. Also fixed a clock-dependent test.

## v2.7 / v2.8
v2.7: every card is guarded so one failure cannot close the app; plain Apps list; far fewer cards and no disclaimer text; UI smoke tests that build every screen from real database rows.
v2.8: collapsible Device tab, Apps with separate in-front and background (foreground-service) bars, self-experiments retry their Reliable-mode switch whenever the app is opened, and an end-to-end experiment test (a planted 15% effect comes out as -15%, a null stays "not clear").

## Not verified on device (be sceptical here)
- UI layout and rendering on real screens (no emulator available in the build environment).
- JobScheduler cadence on vivo/other OEM builds; app-standby-bucket throttling of jobs if the app is never opened (use Reliable mode if gaps appear).
- Whether `ACTION_POWER_CONNECTED/DISCONNECTED` manifest receivers are delivered on Android 15 (the job chain does not depend on them).
- `current_now` unit/sign heuristics across OEMs; charge-counter unit heuristic; rated capacity via the internal `PowerProfile` (best effort, may be blocked — manual entry exists).

## Ideas added beyond the PRD
Standby-run list (overnight report), charge-time ETA, time-of-day-aware runtime, signal-quality-aware CSV export, OEM-specific "allow background" tips, stable signing key so builds update in place.
