# SnatchLock — Implementation Specification v1.0

A specification for an Android app that detects "snatch" motion (theft of an
in-use phone) and immediately locks the device. This document is self-contained:
an implementation needs ONLY this document. The device-admin boilerplate and
lock invocation flow referenced below are described here in full and written
fresh per the official Android device-admin documentation; nothing is copied
from another codebase.

## 0. Provenance legend

- `[RE]` — literal or behavior extracted from a reference implementation in
  Google Play Services via reverse engineering. Do not change.
  No decompiled material is part of, or distributed with, this specification;
  behavioral constants are given here as plain numbers and rules.
- `[REF]` — same provenance as `[RE]`, reference to a rule stated in this
  document rather than a tunable constant.
- `[CR]` — clean-room choice (tuning default, config, or persistence design).
  May be adjusted, defaults given.

Units throughout: linear acceleration **m/s²** (raw `TYPE_ACCELEROMETER`, gravity
included), time in **ms** unless stated, jerk in **(m/s²)/ms** and jerk-of-jerk
in **(m/s²)/ms²** where the [RE] peak gate is concerned (magnitude in m/s²
differentiated against timestamps in ms). The classifier feature vector is in
m/s² (evidence: resting-phone pre-RMS ≈ 9.8).

---

## 1. Product behavior (user-visible)

1. App runs a persistent foreground service. While the device is unlocked
   (i.e. while the screen is on), the service listens to the
   accelerometer and runs the detection pipeline.
2. If a snatch gesture is detected, the service immediately calls `DevicePolicyManager.lockNow()`
   [RE-equivalent; ours uses device admin instead of signature `LOCK_DEVICE`].
3. The persistence works without root and without any signature permission.
4. Settings screen: enable/disable, "ignore battery optimizations" button,
   device-admin activation button, "arm when screen turns on" toggle
   (§4.2's `armOnScreenOn`)).

Threat model: phone unlocked and in the user's hand; attacker yanks it and runs.
NOT covered: theft of an already-locked phone (nothing to do), attacker with the
unlocked phone navigating to Settings to deactivate the device admin.

---

## 2. Identity, components, manifest (exact)

- `minSdk` 26, `targetSdk` 35. Language: Kotlin. Single module.
- Application class: none required (avoid extra init paths).

Manifest components (all others default):

```xml
<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED"/>
<uses-permission android:name="android.permission.POST_NOTIFICATIONS"/>
<uses-permission android:name="android.permission.VIBRATE"/>
<uses-permission android:name="android.permission.WAKE_LOCK"/>          <!-- optional, see §8 -->
<uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"/>
<uses-permission android:name="android.permission.SCHEDULE_EXACT_ALARM"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE"/>

<application android:allowBackup="false">

  <service
      android:name=".LockService"
      android:exported="false"
      android:foregroundServiceType="specialUse">
    <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
              android:value="theft_detection"/>
  </service>

  <receiver android:name=".receivers.BootReceiver" android:exported="true">
    <intent-filter>
      <action android:name="android.intent.action.BOOT_COMPLETED"/>
    </intent-filter>
  </receiver>

  <receiver android:name=".receivers.AdminReceiver"
            android:permission="android.permission.BIND_DEVICE_ADMIN"
            android:exported="true">
    <meta-data android:name="android.app.device_admin"
               android:resource="@xml/device_admin"/>
  </receiver>
</application>
```

`res/xml/device_admin.xml` — the only needed policy is `<force-lock />`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<device-admin>
    <uses-policies>
        <force-lock />
    </uses-policies>
</device-admin>
```

`AdminReceiver` — subclass `DeviceAdminReceiver`, override nothing except
optionally `onDisabled` (no-op). No `onPasswordChanged`/wipe policies.
(Device-admin receiver conventions follow the standard Android pattern also
used by the GPLv3 app Privatelock (wesaphzt) — credited in the project README.)

No other receivers in the manifest. `USER_PRESENT` and `SCREEN_OFF/ON` receivers
are registered at RUNTIME by the service (see §4) — this is required: manifest
receivers for these would not help and runtime registration keeps them scoped to
the live service.

---

## 3. User-granted setup (all no-root, in order)

1. **Notifications**: request `POST_NOTIFICATIONS` at first launch (Activity
   `requestPermissions`). Required to see the FGS notification on 13+.
2. **Device admin**: `startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))`
   or deep link `ACTION_ADD_DEVICE_ADMIN` with
   `EXTRA_DEVICE_ADMIN = ComponentName(AdminReceiver)` and a rationale string.
   Verify with `dpm.isAdminActive(adminComponent)` before arming; if not active,
   the service shows the FGS notification but does NOT arm (pipeline off).
3. **Battery optimization**: check
   `powerManager.isIgnoringBatteryOptimizations(packageName)`; if false, fire
   `Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:"+packageName))`.
   On GrapheneOS this dialog works normally. [CR] strongly recommended.
4. **Alarms & reminders**: app should hold
   `SCHEDULE_EXACT_ALARM`; verify with `alarmManager.canScheduleExactAlarms()`,
   direct user to `Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM` if denied.
   Needed only for the task-removal restart path (§5, layer 2). [CR]
5. Optional: user hides the app icon via launcher settings; app needs no
   launcher-activity-based re-arm path (boot + sticky restart cover it).

---

## 4. State machine & lifecycle

### 4.1 Service skeleton

`LockService` extends `Service` (NOT `JobIntentService`, NOT `IntentService`).

```kotlin
onStartCommand(intent, flags, startId): Int {
    startForeground(NOTIF_ID, buildLowPriorityNotification())
    return START_STICKY
}
```

- `onCreate`: acquire SensorManager, PowerManager, DevicePolicyManager refs;
  register runtime receivers; if admin-active → `armSensor()`.
- `onDestroy`: unregister receivers and sensor listener.
- `onTaskRemoved(rootIntent)`: schedule restart alarm (§5, layer 2).
- Restart with null intent (sticky redelivery): treat as fresh `onCreate` path.

### 4.2 Runtime receivers (registered in `onCreate`, dynamic, `RECEIVER_NOT_EXPORTED` on 33+)

| Action | Handler |
|---|---|
| `Intent.ACTION_SCREEN_OFF` | `disarmSensor()` — unregisterListener, keep service alive. Also: do NOT cancel pending verdict evaluations (see §7.6 race note). |
| `Intent.ACTION_SCREEN_ON` | if `config.armOnScreenOn` → `armSensor()` |
| `Intent.ACTION_USER_PRESENT` | `armSensor()` (covers unlock from always-on display) |
| `Intent.ACTION_BOOT_COMPLETED` (handled by the manifest-declared `BootReceiver` from §2) | `context.startForegroundService(LockService)` — legal FGS-start exemption [CR] |

`armSensor()` no-ops if device admin inactive. `armSensor()` MUST re-register
the sensor listener each time (do not keep it registered across screen-off).
"Armed" throughout = the service is running, admin is active, and the sensor
listener is registered — i.e. the device is unlocked or has just been
unlocked. Screen-on alone does not guarantee the CPU keeps running an active
listener between events [CR assumption — see §8's wakelock note]; if a
device proves otherwise, that's what the optional partial wakelock is for.

Note: the service itself never restarts on `USER_PRESENT` (background FGS-start
from that receiver is prohibited on 12+). Persistence is handled entirely by
§5; the receivers only flip sensor registration inside the already-running
service. (The GPLv3 Privatelock app, which this project credits in its README,
restarts on `USER_PRESENT` — this app deliberately does not.)

### 5. Persistence (restart ladder, no root)

Three independent layers; all must be implemented.

1. `START_STICKY` — system redelivers/restarts the killed FGS. Handle null-intent
   `onStartCommand`. (No `START_REDELIVER_INTENT`; no state needs delivery.)
2. Task removal:
   ```kotlin
   override fun onTaskRemoved(rootIntent: Intent?) {
       val pi = PendingIntent.getForegroundService(
           this, 1, Intent(this, LockService::class.java),
           PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
       alarmManager.setExactAndAllowWhileIdle(
           ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 2000, pi)
       super.onTaskRemoved(rootIntent)
   }
   ```
   This is a legal FGS start path when the app holds `SCHEDULE_EXACT_ALARM`
   (granted via §3.4). If `canScheduleExactAlarms()` is false,
   fall back to `alarmManager.setAndAllowWhileIdle(...)` (inexact; restart may
   be deferred to the next maintenance window — acceptable degradation).
3. Boot receiver (§4.2) — covers reboot and force-stop-until-reboot.

Known/accepted gaps [CR]: user force-stops the app from Settings → protection
down until next boot or manual launch (Android guarantees this; do not fight it).
`adb shell am force-stop` - the same.

### 6. Sensor ingestion (exact)

- Sensor: `sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)` [RE].
  If null → log, show notification, do not arm.
- Registration:
  ```kotlin
  sensorManager.registerListener(listener, sensor,
      /*samplingPeriodUs=*/20_000,      // 50 Hz nominal [CR; reference used a server-tuned value]
      /*maxReportLatencyUs=*/1_000_000) // 1 s batching [CR]
  ```
  4-arg `registerListener` (hardware FIFO batching). Events arrive with
  original hardware timestamps; batching latency only affects delivery, not
  ordering. Downstream timing is built to tolerate the ~1 s latency:
  the scan trigger itself is evaluated per delivered event (a batch
  containing a >3 g sample triggers as soon as it is DELIVERED, whose
  timestamp is the sample's own ts); the phase-B scan waits until the
  delivered buffer covers `t + 1000 ms`; and the ·verdict evaluation
  [CR] reschedules by one event interval if the POST tail is missing.
- `onSensorChanged(event)`: use `event.timestamp` (ns, `SystemClock.elapsedRealtimeNanos` epoch).
- Convert: `t_ms = event.timestamp / 1_000_000`. **Monotonicity guard** [REF:
  the reference logs out-of-order timestamps and counts them; it does NOT
  drop them at that site — the ring buffer keeps them and downstream pack
  logic tolerates non-monotonic order] — this app: drop the event
  (duplicate/clamped) and increment a `droppedNonMonotonic` counter [CR;
  simpler and safe, matches the reference's observed tolerance]. Counter
  exposed in the notification's debug line.
- Per event append `(t_ms, x, y, z)` to a ring buffer
  (`ArrayDeque<Sample>`; evict head while `head.t < now − 7000` [CR: the
  7 s horizon is REQUIRED, not tunable-down — the PRE window starts at
  `t_peak − 3015` and evaluation happens ≈ `t_peak + 3000`, so the buffer
  must still hold the sample at `t_peak − 3015` at evaluation time; that is
  6015 ms of reach-back at minimum, plus margin for late evaluations. A
  4 s horizon would evict PRE baseline; even 6 s misses by ~15 ms. Size the
  deque capacity from the §6 rate: at 50 Hz the horizon never holds more
  than ~350 samples, but size ~400 to absorb FIFO-burst catch-up]).
  [REF note: the reference keeps a raw buffer and a resampled 100 Hz copy,
  plus a small array of window-state slots (a trigger-timestamp pair per
  pending candidate), because several windows may still be alive for
  different pending candidates. One deque plus per-candidate index
  arithmetic over the same samples is equivalent for this app — a
  candidate only consumes its own [t−3015, t+1985] range and never
  mutates the buffer.]
- Maintain running `lastMag = sqrt(x²+y²+z²)` for stage 1.
- On `disarmSensor`: unregister, and **clear the ring buffer** UNLESS a
  verdict evaluation is still pending (§7.6 race note) — in that case skip
  the clear and let the pending evaluation finish; the buffer is cleared on
  the next `armSensor()` instead [CR]. Stale pre-window data is
  worse than missing pre-window; the §7.2 gates would discard short history
  anyway, but clearing bounds memory and avoids cross-unlock contamination.

No gyroscope, no gravity sensor, no fusion. [RE]

### 7. Detection pipeline (exact algorithm)

Run on a single background `HandlerThread` ("detector") created in
`onCreate`. Per-event work (ingestion, phase-A trigger, resampler extension)
runs inline on the sensor callback; each phase-B scan and all §7.2–§7.4
work is posted to the handler thread (one scan slot at a time).

#### 7.1 Stage 1 — trigger and derivative scan (per-sample)

Stage 1 tracks `mag = sqrt(x²+y²+z²)` per event, against

```
PEAK_THRESHOLD = 29.4 m/s² (≈3 g)  [CR; reference used a server-tuned threshold]
```

Stage 1 is a **two-phase detector** [REF, re-verified against the reference
source during this revision]:

1. **Phase A — trigger arm (per event).** If `mag > PEAK_THRESHOLD` and the
   trigger cooldown has elapsed, record the event's timestamp as a pending
   trigger `t` and nothing more. (The reference's trigger predicate also
   already applies the 1000 ms cooldown here — see below.)
2. **Phase B — derivative scan (deferred).** On the FIRST subsequent event
   with timestamp `t'` satisfying `t' − t ≥ SCAN_WAIT_MS`, run the derivative
   scan below against the armed trigger timestamp `t` (`t_peak = t`). If the
   single work slot is busy with an unfinished scan, or a trigger cooldown is
   active (see below), the scan is skipped (later events retry naturally).
   [REF — the SCAN_WAIT_MS comparison and the threshold update are in the
   same guard; the derivative scan only ever runs with ≥ 1000 ms of
   post-trigger data already buffered.]

```
SCAN_WAIT_MS = 1000          [REF — literal 1000 ms in the reference's scan gate]
TRIGGER_COOLDOWN_MS = 1000   [CR; flagged/server-set in the reference — value not
                             observable; 1000 chosen to match the REF scan-wait]
```

[REF/CR on the two 1000 ms values: the phase-B wait is a literal 1000 ms in
the reference's scan gate. The trigger cooldown is a separate, server-flagged
duration whose configured value is not observable in the shipped binary;
1000 ms is chosen here so the two coincide — by the time one scan finishes,
any phase-A window armed concurrently is already eligible to be armed again.]

Trigger cooldown [REF predicate, [CR] threshold]: a phase-A trigger timestamp
is armed only if it lies at least `TRIGGER_COOLDOWN_MS` after the previous
window's trigger ts (the reference's guard blocks arming while a prior
window lies within Δ < k, so arming requires Δ ≥ k). (So with the default
1000 ms: by the time one scan finishes, any phase-A window armed
concurrently is already eligible — its trigger ts is by then ≥ 1000 ms
old. Consecutive genuine snatches remain separately analyzable — a second
yank at t+1200 ms arms its own window during the first scan and gets
scanned right after the first scan completes.) Windows whose scan fails
arm nothing and never enter the cooldown chain. Larger values only slow
re-arm.

For each window whose phase-A trigger ts is `t`, scan RAW BUFFER SAMPLES in the
time range `[t − 20 ms, t + 1000 ms]` [REF; the reference expresses the two
bounds as SAMPLE counts computed from the configured rate: `rate × 20 /
1000` samples before `t` and `rate × 1000 / 1000` samples after `t` — at
50 Hz: 1 sample before, 50 after]. The derivatives are over raw-sample
pairs (magnitude in m/s², time in ms):

- `firstDeriv_i = (m_{i+1} − m_i) / (t_{i+1} − t_i)`      (units: (m/s²)/ms)
- `secondDeriv_i = (first_{i+1} − first_i) / (t_{i+1} − t_i)` (units: (m/s²)/ms²)

Peak gate [RE — OR semantics: ANY one of the three suffices]:

```
max(firstDeriv)  ≥  0.75   (m/s²)/ms
min(secondDeriv) ≤ −0.12   (m/s²)/ms²
max(secondDeriv) ≥  0.10   (m/s²)/ms²
```

Plausibility: a yank taking the magnitude from ~10 to ~60 m/s² within 15 ms
has a slope of ≈3 (m/s²)/ms ≫ 0.75; a quiet trigger never gets there.
False-positive windows are cheap at this stage — they are filtered by the
§7.4/§7.5 model — which is why the gate is disjunctive.

Pass → candidate with attributes `(t_peak = t, peakMag = mag at the peak
sample (the maximum magnitude over the scan range), maxFirstDeriv,
minSecondDeriv, maxSecondDeriv)`. Fail → discard (release the slot; the
cooldown predicate applies to the next window as usual).

Missing-tail handling [REF: the reference DISCARDS and resets the candidate
if the raw sample at `t + 1000 ms` is not yet in the buffer at scan time —
the readiness check is `lastNeededIndex < buffer.length`, a hard failure.
This app [CR]: retry instead — keep the candidate and re-check readiness on
the handler thread (postDelayed at one event interval) until the tail
arrives. Strictly more lenient than the reference and harmless: a candidate
the reference would have reset is exactly one whose data hasn't arrived
yet, and events keep flowing; the reset exists only to keep the buffer's
window-slot state machine simple.]

#### 7.2 Stage 2 — resampling, windows, gates

Windows [RE — verified directly against the reference's feature-extraction
calls; the PRE window is the long quiet baseline, POST the response window]:

```
PRE : [t_peak − 3015, t_peak − 1015]  ms   (2 s quiet baseline, ends 1.015 s
                                           before the trigger)
POST: [t_peak − 15,   t_peak + 1985]  ms
```

Resampling [REF]: a single grid, 100 Hz (10 ms), maintained as a resampled
COPY of the whole raw buffer. After appending a raw sample to the raw buffer,
extend the resampled copy: resample each new raw interval (10 ms grid
between the previous and new sample's timestamps) by linear interpolation per
axis. For each grid time `t` between adjacent raw samples
`(t0,v0),(t1,v1)` per axis:
`v = (v0·(t1−t) + v1·(t−t0)) / (t1−t0)`.
All of max/RMS/rangeNorm/meanY/meanZ/meanJerk/maxJerk/PCA2var/Q44/Q75/Q94
and the qRatios are computed on this ~100 Hz grid; the `arc` feature alone is
computed in a second pass over a 20 Hz re-grid of the feature window
(50 ms spacing, into a 360-row scratch buffer — reference constant; see
§7.3).
Implementation option [CR]: equivalent behavior can be achieved WITHOUT
maintaining a copy — resampling lazily just-in-time out of the raw buffer at
evaluation time, as long as the grid definition and interpolation formula are
identical to the above.

Gates before feature extraction [REF — indices taken against the RESAMPLED
100 Hz buffer]:

- The resampled-sample count from the window start `t_peak − 3015` up to
  (and including) the sample at/after `t_peak` must be ≥ 100, and the count
  from `t_peak` to the window end `t_peak + 1985` must also be ≥ 100
  (with PRE = 2 000 ms and POST = 2 000 ms, both are ≈ 198–200 normally).
  If either fails → discard candidate. (Warm-up consequence [CR]: a snatch
  within ~1 s of `armSensor()` is discarded — accepted behavior.)
- Either window > 220 resampled samples → discard (malformed stream).
- The raw buffer must contain a sample at or before `t_peak − 3015` (i.e. the
  raw buffer's first sample ts must not be GREATER than `t_peak − 3015`);
  otherwise there is no baseline data for the PRE window [REF error path:
  the reference discriminates "buffer empty" separately from "buffer starts
  too late"] — with the §6 buffer sizing this is just the PRE-window
  requirement again, not an extra rule.

Rate-regularity gate [CR — design layer; the CV statistic itself is [REF]:
the reference computes `CV = stdev(Δt)/mean(Δt)` (sample stdev) over window
timestamps and records it as a diagnostic, but a candidate-discard gate at a
specific threshold is not implemented there]: from raw timestamps in
`[t_peak−3015, t_peak+1985]` (both feature windows), intervals `Δt_i`; if
`CV > 0.35` → discard candidate. Protects against sensor-FIFO stalls
fabricating fake stillness/motion. Threshold is a tuning default; 0.35 chosen
as roughly the CV observed at a steady 50 Hz with normal FIFO jitter.

Evaluation timing [REF]: the reference does not schedule the verdict at a
fixed offset from the trigger. After a scan yields a candidate, the verdict
state machine runs on a periodic handler tick (a server-flagged interval,
`postDelayed(runnable, TICK_MS)`), evaluating whichever candidate is pending
at that tick, plus additional state-machine re-runs triggered by stillness
and other lifecycle transitions. The 2000 ms figure that appears in the
reference's setup is the STILL-window duration (how long a quiet segment
must persist before the stillness gate fires), NOT a verdict delay — the
two numbers coincidentally match.

This app [CR]: schedule the §7.4/§7.5 evaluation at `t_peak + 3000 ms`
(Handler.postDelayed on the detector thread, at stage-1 acceptance time).
This collapses the reference's periodic-tick re-runs into one per-candidate
deadline and keeps the same effective timing (scan at t+1000 ms + 2000 ms
quiet-settling). When the evaluation fires, re-check the §7.2 gates; if the
POST window's tail is not yet covered (batching lag), reschedule by one
event interval (≤ 20 ms at the §6 rate) until it is — see §7.6.


#### 7.3 Stage 3 — feature vector

Compute 14 features independently for PRE and POST, over the 100 Hz
resampled data. `a_i` = 3-vector sample, `‖a‖` = magnitude. [RE] The PRE
instance of each name is that feature over the PRE window (e.g.
"PRE.meanJerk"); the POST instance is over the POST window.

```
name      definition
max       max over window of ‖a_i‖
RMS       sqrt( mean( ‖a_i‖² ) )
rangeNorm sum |Δ‖a‖| / (maxAxis − minAxis)   // maxAxis/minAxis = extrema
          of ALL axis components (x,y,z) across the window; denominator
          floor of 1e-6 m/s² [CR: prevents ÷0 on a perfectly still window —
          if the extrema span is below the floor, set rangeNorm = 0]
meanY     mean of a_i.y (rest-state gravity component on Y)
meanZ     mean of a_i.z (rest-state gravity component on Z)
meanJerk  mean over i≥1 of | ‖a_i‖ − ‖a_{i−1}‖ |     (m/s²)
maxJerk   max( | ‖a_i‖ − ‖a_{i−1}‖ | ) / 10          (m/s²; the /10 scaling
          is [REF] — it puts maxJerk and meanJerk on comparable magnitude
          scales for the model's bound ranges)
PCA2var   variance of squared projection onto 2nd principal axis
          (recipe: "PCA / planar deviation recipe" below)
Q44       quantile(0.44) of per-sample planar deviation (same recipe)
Q75       quantile(0.75) of same
Q94       quantile(0.94) of same
qRatio94  Q94 / Q44
qRatio75  Q75 / Q44
arc       mean angle between consecutive vectors, computed on a further
          pass that re-grids the feature window at 20 Hz (50 ms steps,
          ≈ 40 points per 2 s window; the reference resamples the window
          into a 360-row scratch buffer at this rate). Degrees of
          acos( dot(a_{i−1},a_i) / (‖a_{i−1}‖·‖a_i‖) ); NaN terms → 0.
          (kept last: requires this separate re-grid pass over the window,
          unlike everything above which is single-pass)

          [REF note: this is a 20 Hz RE-GRID, not a "20:1 subsample" — the
          resampler maps window start/end onto a fixed-rate grid regardless
          of the 100 Hz feature grid's spacing, so grid points do not
          generally coincide with resampled-grid samples.]

ΔRMS         POST.RMS − PRE.RMS
peak bucket  discretize the candidate's peakMag (§7.1) into one of
             {150, 250, 350, 500} m/s²: the smallest bucket value that is
             ≥ peakMag, capped at 500 (i.e. bucket(m) = 150 if m ≤ 150,
             else 250 if m ≤ 250, else 350 if m ≤ 350, else 500).
peak maxFirstDeriv, peak minSecondDeriv, peak maxSecondDeriv = the three
             peak-gate derivatives already computed in §7.1 (§7.1 attributes,
             consumed by the tree model of §7.5 only).
```

PCA / planar deviation recipe:

1. Mean-center the window samples → `C` = 3×3 covariance. [RE]
2. Build a unit start vector orthogonal to the window's mean direction: pick a
   random 3-vector, subtract its projection onto the normalized mean direction,
   normalize (retry while norm ≤ 0.1). [RE — the reference uses `random()`
   here; deterministic substitution is [CR] — e.g. start from `(1, 0.618,
   0.382)` with the same orthogonalization, or any correct dominant-
   eigenvector method for `C` such as ≥-50-iteration power iteration. Fixed
   choices keep implementations comparable; different valid choices yield
   the same plane up to sign/rotation invariance of the derived features.)
3. Orthonormalize: `e1 = normalize(u)`, `e2 = normalize(r − (r·e1)e1)`
   (plane basis ⟂ principal direction). [CR procedural restatement]
4. Project every sample: `p_i = (a_i·e1, a_i·e2)`. [RE-equivalent]
5. 2×2 eigen-rotation of the `(e1,e2)` plane covariance:
   `θ = 0.5·atan2(2·σ_xy, σ_xx − σ_yy)`; build both rotated axes; the axis with
   the larger eigenvalue is the 2nd principal axis. [RE]
   `PCA2var` = mean of squared projections onto that axis. [RE]
6. Planar deviation per sample = `hypot(...)` of the sample's coordinates in
   the rotated frame — the axis with the LARGER eigenvalue is the one whose
   per-sample planar deviation feeds Q94/Q44/Q75. [RE]

Quantile function [REF — nearest rank]: for sorted array `s` of length n:
`s[(int)(q·(n−1) + 0.5)]`.

Classifier input (a vector of named features) [REF]:

- 28 window features: the 14 PRE-window features and the 14 POST-window
  features defined in §7.3 (assessed by name)
- ΔRMS = POST.RMS − PRE.RMS;
- the four peak-derived scalars from §7.1's accepted-candidate attributes:
  peak magnitude bucket (recipe in §7.3), peak maxFirstDeriv,
  peak minSecondDeriv, peak maxSecondDeriv.

Implementation-internal feature indexing is free — any consistent order works
as long as both models consume the same vector. The spec-level contract is
the NAMES, not positions.

#### 7.4 Stage 4 — box classifier, model ID 20240820 [REF]

(The reference shipped two model IDs concurrently — 20240820 and 20250206 —
where 20250206 selects a separate tree-based class; this spec fully describes
only the model described here.

Implementations should refer to this model as `google-20240820` or "Box (Google Play)".

Verdict = SNATCH iff ALL of the following hold (closed intervals). Named
features are the PRE/POST window features from §7.3 plus the peak-derived
scalars from §7.1; the reference implementation's index layout is an internal
array detail and is NOT part of this specification.

```
PRE   max       ∈ [9.82, 19]
      RMS       ∈ [9.5,  11]
      rangeNorm ∈ [0.25, 6]
      meanY     ∈ [−2,   9.85]
      meanZ     ∈ [−5,   9.5]
      meanJerk  ∈ [0.02, 0.6]
      maxJerk   ∈ [0.007,0.7]
      PCA2var   ∈ [0.006,18]
      Q44       ∈ [0.07, 4]
      Q75       ∈ [0.1,  5]
      Q94       ∈ [0.15, 8]
      qRatio94  ∈ [1.2,  8]
      qRatio75  ∈ [1.0,  2.6]
      arc       ∈ [0.5,  18]

POST  max       ∈ [22,   250]
      RMS       ∈ [10.5, 65]
      rangeNorm ∈ [2,    12]
      meanY     ∈ [−10,  28]
      meanZ     ∈ [−9,   18]
      meanJerk  ∈ [0.5,  9]
      maxJerk   ∈ [0.5,  25]
      PCA2var   ∈ [15,   1300]
      Q44       ∈ [2.5,  35]
      Q75       ∈ [3,    40]
      Q94       ∈ [8,    80]
      qRatio94  ∈ [1.3,  15]
      qRatio75  ∈ [1.1,  4]
      arc       ∈ [14,   80]

DIFF  ΔRMS       ∈ [6, 350]
```

(Additionally: the four peak-derived scalars from §7.1 — peak magnitude
bucket (§7.3) and the three peak derivatives — are consumed by the 
tree model of §7.5 only; this classifier does not use them. Implement both;
ship with that model as the default and this one behind a setting
— rationale at the end of §7.5.)

Interpretation: PRE ≈ 2 s of quiet in-hand stillness before the yank;
POST ≈ 2 s of sustained violent locomotion-like motion. This structure is
what rejects drops
(single impulse, no sustained post-RMS) and normal walking-with-phone.

#### 7.5 Tree model (model ID 20250206)

A decision tree over the named feature vector (§7.3 names plus the ΔRMS and
the four peak-derived scalars). The complete tree is given in
`decision_tree_compact.txt` alongside this specification — a plain-language
list of acceptance rules. That file is self-contained: it defines its
comparison convention and all features by name in its header.

Implementations should refer to this model as `google-20250206` or "Tree (Google Play)".

Implementation contract:
- Semantics: default verdict is REJECT; ACCEPT iff any listed rule's
  constraints all hold; "more than" is exclusive, "at least"/"at most" are
  inclusive; a feature not named in a rule is unconstrained; values are
  never NaN for a valid candidate [REF: §7.2's gates exclude malformed
  windows, and the §7.3 feature rules carry a rangeNorm denominator floor,
  so no NaN-specific rules are needed]. Features are
  referred to by their §7.3 names. Name correspondences used in the tree file:
  "off-axis variance" = `PCA2var`; "planar deviation Q44/Q75/Q94" =
  `Q44`/`Q75`/`Q94`; "Q94/Q44 ratio" = `qRatio94`; "Q75/Q44 ratio" =
  `qRatio75`; "arc change" = `arc`.

Default model for this app [CR]: the tree (§7.4). It is the more recent model
and is assumed to have a higher quality. However, the simpler models are easier
to audit, and more straightforward to tune to make more or less sensitive.
Users should also be able to configure their own models.

The model should be specified in such a way that the calculation of scalars
which are derivable from the input feature vector is done in the configurable
part of the model, i.e. the app should not hardcode stuff like the Q94/Q44
ratio, but rather the model should specify that this division is carried out.

#### 7.6 Verdict handling

- Schedule evaluation at `t_peak + 3000 ms` (Handler.postDelayed on detector
  thread) at stage-1 acceptance time; store the candidate and the ring-buffer
  start/end ts the evaluation needs (`t_peak − 3015 … t_peak + 1985`).
- On evaluation: run §7.2 gates → §7.3 → §7.4 against the LIVE buffer (no
  copy is needed — the §6 eviction horizon, 7 s, guarantees every sample the
  windows need is still present, and eviction is time-based so nothing the
  evaluation needs is dropped in between). If the POST window's tail is not
  yet in the buffer (batching lag), reschedule evaluation by one event
  interval (≤ 20 ms at the §6 rate) and retry — do not discard the candidate.
- Race note: if `SCREEN_OFF` fired before evaluation, still evaluate and
  still lock on a positive verdict [REF behavior; harmless — with the screen
  off and no trust agents `lockNow()` is a no-op]. Evaluate from the live
  buffer regardless of screen state — which is why §6's buffer clearing on
  `SCREEN_OFF` **must not destroy the body of a pending evaluation**: the
  clear happens in the SCREEN_OFF receiver synchronously, while the pending
  evaluation can fire up to ~3 s later. Therefore, when a candidate is
  pending, `disarmSensor` defers the buffer clear by scheduling it
  (postDelayed on the detector thread) after the pending evaluation deadline
  (`t_peak + 3000 ms`, plus the reschedule margin), or simply skips the clear
  until the next `armSensor` re-registration [CR — pick one; the spec's
  default is: skip the clear while any evaluation is pending, clear on next
  arm]. If `USER_PRESENT` is no longer true at evaluation time (user
  re-locked), still evaluate — on a positive verdict `lockNow()` is a no-op
  anyway.
- Positive verdict → `Intervention` (§8). Negative → increment counters, done.
- Do not cancel `postDelayed` on screen-off.

### 8. Intervention — locking the device (exact API usage)

```kotlin
val dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
val admin = ComponentName(this, AdminReceiver::class.java)
val kg = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
if (dpm.isAdminActive(admin) && kg.isDeviceSecure() && !kg.isDeviceLocked()) {
    // optional warning haptic first [CR]:
    vibratorManager.defaultVibrator.vibrate(
        VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE))
    dpm.lockNow()          // force-lock; works for device admins, no flags needed
}                        // [REF: reference also checks isDeviceSecure/isDeviceLocked
                         //  and no-ops otherwise; wraps lockNow in try/catch]
```

- Do NOT use `KeyguardManager.requestDismissKeyguard` (wrong direction) or
  `WindowManager` flags (irrelevant).
- `lockNow()` on Android 12+ requires the admin to have `force-lock` policy
  (§2 `device_admin.xml`) and active status. No other permission.
- After locking: `disarmSensor()` (screen will go off; SCREEN_OFF receiver will
  also fire — idempotent), and post a high-priority notification
  "Theft motion detected — device locked" with a timestamp [CR].
- `WAKE_LOCK` is NOT needed: detection only runs while the screen is on
  (CPU awake).

### 9. Notification (FGS)

Low-priority, ongoing, channel "monitoring":
- line 1: "Watching for theft motion" / "Disarmed (screen off)" state, or
  "Device admin not enabled — tap to set up" if admin inactive.
- line 2 (debug, toggleable): `samples=N candidates=M verdicts=K
  droppedNonMonotonic=J` (name consistent with §6's counter).
- No action buttons required; deep-link tap opens Settings activity.

### 10. Edge cases table

| Case | Behavior |
|---|---|
| No accelerometer | FGS notification error state, never arm |
| Admin deactivated while running | SCREEN_ON/USER_PRESENT handlers check `isAdminActive`; notification switches to setup state |
| Non-monotonic sensor ts | drop event, count |
| Sensor FIFO stall (CV > 0.35) | discard candidate (gate [CR]; statistic [REF]) |
| Snatch within 1.03 s of arm | discarded (no pre-window) — accepted |
| Screen off during verdict window | still evaluate + lock (§7.6) |
| Reboot | boot receiver restarts service; user unlocks; pipeline re-arms |
| Process death | START_STICKY restart; restart ladder §5 |
| Task removal from recents | exact-alarm restart (§5, layer 2) |
| Multiple peaks in one snatch | dedupe 1000 ms; each surviving candidate evaluated independently; first positive wins |
| Airplane/offline | irrelevant, fully on-device |
| Doze | reference implementation explicitly stops detection on
  `DEVICE_IDLE_MODE_CHANGED` [REF]. This app: while disarmed (screen off) doze
  is normal; while armed the screen is on and doze cannot engage. If doze fires
  anyway (device quirk), stopping is acceptable — same degradation as the
  reference. |

### 11. Documented limitations

1. No lock-screen branding/message (needs signature `LOCK_DEVICE`).
2. The reference's verdict state machine includes additional suppression
   paths that this app deliberately does not implement [CR — conscious
   omission]: vehicle detection via activity recognition, escape-motion
   validation (a post-snatch sound/motion gate), stillness gating, Wi-Fi
   / Bluetooth / connection-stability checks, and server-driven rate
   limiting. In the reference any of these can downgrade a detected snatch
   to a suppressed state. In this app every candidate that passes
   §7.2's gates and the §7.4/§7.5 model locks — no contextual suppressors.
   This trades a higher false-positive risk in contexts the reference
   would have filtered (driving, sitting with a connected device, etc.)
   for a simpler, fully-auditable offline pipeline.

### 12. Test plan (minimum)

1. Unit: quantile fn vs reference arrays; resampler grid exactness (synthetic
   ramp); feature vector on synthetic 2 s walk-like signal hits POST ranges.
2. bench test: slow raise-and-yank (should PASS), drop onto couch (REJECT:
   post-RMS collapses), walking 30 s with phone (no candidates: mag < 3 g),
   table tap (REJECT: verify PRE.RMS gate behavior — PRE.RMS of a table tap
   stays near rest (~9.8) so the box model's PRE.RMS ∈ [9.5, 11] may still
   pass; the real rejection comes from the POST window's motion profile),
   pocket walk (no arm, screen off).
3. Persistence: reboot → armed after unlock; swipe-away from recents → restart
   ≤ 60 s; force-stop → down until boot (documented).
4. Lock path: `lockNow()` fires with admin active; no-op (no crash) if user
   deactivated admin between detection and verdict.
