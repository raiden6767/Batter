# Batter: methods and evaluation protocol

Goal: personalised battery forecasting, drain attribution and health tracking with **O(n) / small-matrix maths only**, no model files, no network, no resident process. Everything below runs in milliseconds on a phone and is covered by JVM tests on synthetic data (`app/src/test`).

## Model
Drain over an interval of `h` hours is `drop = r_off·h_off + r_on(B)·h_on + noise`, with screen-on fraction from UsageStats and brightness `B` when the manual setting is readable. All rates are percentage points of full charge per hour.

| # | Method | Why it is here | Cost |
|---|---|---|---|
| 1 | **Model-driven Kalman + RTS smoother** on level: predict with the learned context rate, process noise `(0.25·rate·dt)²`; measurements are the integer level (uniform quantisation, var 1/12) and the charge counter. Output: sub-percent level and a posterior variance | Integer levels make short intervals useless; the learned drain model is the prior | O(n) scalar |
| 2 | **Heteroscedastic Huber IRLS** for `r_on, r_off`; weight = 1/(posterior var + (0.25·expected drop)²). Expected, not observed drop, otherwise the weighting biases rates downward (found and fixed during development) | Robust to mislabelled intervals, short intervals count less | 2×2 normal equations |
| 3 | **Non-negative ridge regression** for per-app rates and the brightness slope, with a day-block bootstrap (60–80 refits) for 10/90% ranges | Apps used together share the drain; days are the resampling unit because neighbouring intervals are dependent | coordinate descent |
| 4 | **Weekday/weekend × hour screen profile** with empirical-Bayes shrinkage (2 pseudo-hours toward the pooled hour) | Weekends differ, but sparse cells must not swing the forecast | 3×24 table |
| 5 | **Rolling-origin backtest** and **split-conformal calibration** of the *displayed quantity* (hours to burn 15 points): signed relative errors, 10/90% conformal quantiles, newest 30% of origins held out to report real coverage | Ranges are calibrated on this phone's own forecast errors, not assumed | O(origins × fit) |
| 6 | **CUSUM** on standby-run rates; **Theil–Sen** capacity trend; **median/MAD** anomaly | Sustained shifts, not spikes; trends robust to outliers | O(n), O(n²) with n ≤ 150 |
| 7 | **Effective DC resistance** `ΔV/ΔI` from sample pairs at the same charge level with different current (plug/unplug steps), median, daily Theil–Sen trend | Ageing signal independent of capacity estimation | O(n) |
| 8 | **First-order thermal model** `dT/dt = c − kT + hP` by OLS on diagnostic data: time constant, heating per watt | Predicts how hot charging gets | 3×3 solve |
| 9 | **Information-driven sampling**: one sample's information about the rate is `x²/(s²+κ²x²)`, `x` = expected drop; sample when it reaches 80% of its ceiling, i.e. after `2s/κ ≈ 3.3` points of drop. 15–120 min | Spend wake-ups where they are informative; idle phone sleeps longer | O(1) |

| 10 | **Randomised crossover self-experiments (N-of-1)**: day pairs, coin-flip order, day outcome = actual drain / drain expected from that day's screen mix, exact sign-flip randomisation test (p = fraction of 2^n sign patterns at least as extreme) | Causal answer to "did this setting help me?" instead of confounded before/after | O(2^n), n ≤ 16 |
| 11 | **Adaptive measurement noise** for the charge counter (robust Sage-Husa: residual to the level-only smoothed state, minus state variance) and a current-vs-counter consistency ratio | Per-phone sensor trust instead of fixed guesses; exposes wrong units | O(n) |
| 12 | **Passive voltage-window capacity**: isotonic (PAV) OCV curve from standby samples with IR removed; charge-counter mAh added while the IR-corrected voltage crosses the learned 30%→80% voltages, interpolated between bracketing samples; health index = recent/initial | Capacity trend from partial charges only (cf. incremental-capacity / differential-voltage analysis in lab work) | O(n) |
| 13 | **Shiryaev-Roberts e-detector alerts**: R_t = (1+R_{t-1})·mean_δ exp(δz − δ²/2); alarm at R ≥ 40 ⇒ average run length ≥ 40 tested runs under no change | A stated false-alarm budget instead of a fixed threshold re-tested forever | O(1) per run |
| 14 | **Bayesian online change-point detection** (Normal-Gamma, Student-t predictive, constant hazard) on log standby rates | Probability that the baseline moved, and when | O(n·cap) |
| 15 | **Capacity-fade outlook**: h = a − b√t by Theil-Sen on √t, bootstrap range for time to 90% | Calendar-ageing law, explicit uncertainty | O(n²), n small |
| 16 | **Ageing-stress index**: hours × exp(1.5(SoC−0.5)) × 2^((T−25)/10), with counterfactual shares (capped at 80% / 30 °C); and **what-if runtime** by re-simulating with changed brightness / screen time / one app's share | Habit-level explanations | O(n) |

## Evaluation protocol
* **Ablation** (in-app Self-check): MAE of 3-hour drop forecasts for flat rate → on/off split → + hour rhythm → + weekday/weekend, always fitted on strictly earlier data.
* **Calibration**: held-out empirical coverage of the nominal 80% band.
* **Replay**: `BATTER_CSV=export.csv gradle testDebugUnitTest --tests '*ReplayTest*' -i` runs a real 30-day export (Device → Export) through the exact app pipeline and prints the same metrics.

## Results so far (synthetic data only)
* Smoother: RMSE of interval drops 0.46 → 0.14 points against ground truth.
* Pipeline replay of a synthetic 12-day trace: rates recovered 11.99 / 0.70 (truth 12 / 0.7); hour rhythm cuts forecast MAE 8.7 → 3.8 points (skill 0.57); conformal band held out coverage 0.74–1.0 against 0.80 nominal (small n, so noisy).
* Brightness: slope found only when brightness varied; absent when constant; not found when unrelated.
* Block-bootstrap rate intervals: 87% empirical coverage for a nominal 90%.

* E-detector: 240 false alarms in 40,000 null runs against a budget of 1,000 (conservative by design); a +3σ shift is caught within 5 runs.
* Change-point: P(recent change) 0.07 on stable series vs 0.97 after a 2× shift.
* Self-experiments: exact test size 5.0% under the null (500 simulations); power 72% to detect a 12% drain reduction with 8 pairs and 8% day-to-day noise.
* Voltage-window capacity recovered an 8% simulated fade exactly (92.0 vs 92.0); counter-noise estimator orders 0.1 / 0.5 / 2.0-point sensors correctly; fade outlook within 1% of truth on a √t simulation.

## Threats to validity (read before quoting any number)
1. **No real-device validation yet.** All results are on simulated users whose generative model resembles the fitted one.
2. Conformal exchangeability is violated by time structure; stride-3 h origins and a chronological hold-out reduce but do not remove it.
3. Targets are the OS integer level; the counter, current sign and unit conventions differ across OEMs (heuristics, learned at read time).
4. Brightness reads the manual setting; adaptive brightness is invisible, so the feature is dormant for many users.
5. Resistance includes polarisation and charger behaviour; use the trend, not the absolute value.
6. Batter's own energy cost is unmeasured.
7. Self-experiments rely on the user following the instruction (confirmed per day, per-protocol); carry-over between days is assumed small. 6 pairs can reach p = 0.03 only if all differences point the same way.
8. The stress-index constants are heuristics; the voltage-window index is relative to when Batter started and assumes similar temperature and charger across sessions.
9. The e-detector guarantee assumes standard-normal-like scores; real standby rates are autocorrelated, so the budget is approximate.

## Next experiments
Collect exports from several phones/OEMs, report ablation and coverage per device; measure overhead with a controlled A/B; add an OCV-based state-of-charge correction at rest; fleet-free personalisation priors from screen/profile structure.

## v2.4: robustness and capability

- **Fail-soft cache:** analysis is cached by data revision and never throws into the UI; errors are counted and shown on the Device tab.
- **Drift tracking:** exponential forgetting (10-day half-life, 45-day window) so a persistently changed phone is followed, not averaged. Short episodes are still treated as outliers.
- **Fuzz tests and CSV restore:** random chaotic histories must never crash or yield NaN; an export can be re-imported into an empty database.
- **Cold-start prior:** a typical-phone rate, scaled by capacity, blended in with 3 pseudo-hours and fading as data arrives.
- **Explainer:** Oaxaca–Blinder decomposition of the last 24 h against a typical day; parts sum exactly to the gap. Descriptive, not causal.
- **Unplug planner:** the charge level that covers the usual stretch to the next typical charge hour, using the conformal margin.
- **Charge-heat model:** the thermal RC fit predicts temperature after charging at the usual power.
- **Mobile-data covariate and charger quality:** extra drain by connection type; delivered watts per charger type with a drop flag.
- **Self-experiment:** the N-of-1 engine measures Batter's own cost by toggling Reliable mode.
- **Widget and quick tile.**

All verified on the JVM with synthetic data only; nothing is validated on a device.

## Prior-art check (v2.5)

A quick web search per claim, not a systematic review. Findings:

| Piece | What exists | Verdict |
|---|---|---|
| Per-app drain from coarse samples | Carat (Oliner et al., SenSys 2013) correlates energy-rate distributions with running apps across many phones. PowerTutor and others model per-component power. | Per-app attribution is **not novel**. Batter's differences are on-device only, a non-negative ridge fit with block bootstrap, and no server. |
| Kalman/RTS smoothing of battery state | Kalman filters for state of charge are standard in battery management; a UKF paper smooths smartphone data (arXiv 2110.03534). | **Not novel** as a technique. The use here, smoothing the fuel-gauge level with a learned counter-noise term to weight drain fits, I could not find elsewhere. |
| Conformal intervals | Several 2022–2026 papers apply conformal prediction to battery life and state of health. | **Not novel**. Calibrating time-to-burn-15-points on a phone, with held-out coverage reported, is a narrow use I did not find. |
| Shiryaev–Roberts e-detector | E-detectors are from Shin, Ramdas and Rinaldo (arXiv 2203.03532). I found no battery application. | Method is theirs; the **battery application appears new**, but my search was shallow. |
| Voltage-window health from partial charges | Partial-charge and incremental-voltage methods exist, including smartphone work (V-Health, He and Shin 2023; Hoque and Tarkoma 2015). | **Not novel**. Batter's version is a simple, uncalibrated index. |
| N-of-1 randomised crossover on your own phone | N-of-1 trials are standard in medicine, and smartphone-run ones exist for health outcomes. I found none for phone energy use. | Method is old; **the application to a phone's own battery settings appears new**, but absence in a few searches is weak evidence. |
| Oaxaca–Blinder explainer, forgetting-factor drift, BOCPD, isotonic, Theil–Sen | All standard in statistics and econometrics. | **Not novel**; used as off-the-shelf parts. |

Honest summary: the individual parts are known. The defensible contribution is the engineering combination (all of it running on-device in about 90 KB with no network) and the self-experiment framing, not any single algorithm. Nothing here has been validated on real phones, so no accuracy claim is made.

Sources: [Carat, SenSys 2013](https://amplab.cs.berkeley.edu/publication/carat-sensys); [UKF for smartphone battery parameters](https://arxiv.org/pdf/2110.03534); [E-detectors](https://arxiv.org/pdf/2203.03532); [V-Health](https://rtcl.eecs.umich.edu/rtclweb/assets/publications/2023/eenergy23-he.pdf); [conformal SOH forecasting](https://arxiv.org/pdf/2603.24475).
