# SnatchLock — Implementation Specification v1.0

Complete clean-room specification for an Android app that detects "snatch" motion
(theft of an in-use phone) and immediately locks the device. This document is
self-contained: an implementation needs ONLY this document. The device-admin
boilerplate and lock invocation flow referenced below are described here in
full and written fresh per the official Android device-admin documentation;
nothing is copied from another codebase.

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
      <action android:name="android.intent.action.LOCKED_BOOT_COMPLETED"/>
    </intent-filter>
  </receiver>

  <receiver android:name=".receivers.AdminReceiver"
            android:permission="android.permission.BIND_DEVICE_ADMIN"
            android:exported="true">
    <meta-data android:name="android.app.device_admin"
               android:resource="@xml/device_admins"/>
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
4. **Alarms & reminders** (GrapheneOS settings): app should hold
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
   (granted via §3.4 on GrapheneOS). If `canScheduleExactAlarms()` is false,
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
  4-arg `registerListener` (hardware FIFO batching). Events arrive with original
  hardware timestamps; batching latency only affects delivery, not ordering.
- `onSensorChanged(event)`: use `event.timestamp` (ns, `SystemClock.elapsedRealtimeNanos` epoch).
- Convert: `t_ms = event.timestamp / 1_000_000`. **Monotonicity guard** [REF:
  the reference logs out-of-order timestamps and counts them; it does NOT
  drop them at that site — the ring buffer keeps them and downstream pack
  logic tolerates non-monotonic order] — this app: drop the event
  (duplicate/clamped) and increment a `droppedNonMonotonic` counter [CR;
  simpler and safe, matches the reference's observed tolerance]. Counter
  exposed in the notification's debug line.
- Per event append `(t_ms, x, y, z)` to a ring buffer
  (`ArrayDeque<Sample>`, capacity 480 ≈ 4 s at ~120 Hz worst case; evict head
  while `head.t < now - 4000`). [CR; reference retains a longer sliding
  window, needs ≥ 3015 ms reach-back per §7.2]
- Maintain running `lastMag = sqrt(x²+y²+z²)` for stage 1.
- On `disarmSensor`: unregister, **clear the ring buffer** (stale pre-window is
  worse than missing pre-window; the §7.2 gates would discard short history
  anyway, but clearing bounds memory and avoids cross-unlock contamination)
  [CR].

No gyroscope, no gravity sensor, no fusion. [RE]

### 7. Detection pipeline (exact algorithm)

Run entirely on a single background `HandlerThread` ("detector") created in
`onCreate`; stage-1 work runs inline per event (it is O(1)); stages 2–4 are
posted to the handler thread.

#### 7.1 Stage 1 — candidate peak (per-sample)

`mag = sqrt(x²+y²+z²)`. Candidate iff `mag > PEAK_THRESHOLD`.

```
PEAK_THRESHOLD = 29.4 m/s²   (≈3 g)  [CR; reference: server flag, value not observed]
DEDUPE_MS      = 1000                [CR; reference: the pipeline only begins a new
                                       peak scan once ≥ 1000 ms elapsed since the
                                       previous candidate's timestamp — same effect]
```

For each candidate at `t`, scan raw buffer samples within ±20 samples of
`t` (sample count, not ms — the reference scales this by the configured
sampling rate) and over consecutive pairs compute derivatives of magnitude
(magnitude in m/s², time in ms):

- `firstDeriv_i = (m_{i+1} − m_i) / (t_{i+1} − t_i)`      (units: (m/s²)/ms)
- `secondDeriv_i = (first_{i+1} − first_i) / (t_{i+1} − t_i)` (units: (m/s²)/ms²)

Peak gate [RE — OR semantics: ANY one of the three suffices]:

```
max(firstDeriv)  ≥  0.75   (m/s²)/ms
min(secondDeriv) ≤ −0.12   (m/s²)/ms²
max(secondDeriv) ≥  0.10   (m/s²)/ms²
```

Plausibility: a yank taking the magnitude from ~10 to ~60 m/s² within 15 ms
has a slope of ≈3 (m/s²)/ms ≫ 0.75; a quiet candidate never gets there.
False-positive candidates are cheap at this stage — they are filtered by the
§7.4/§7.5 model — which is why the gate is disjunctive.

Pass → candidate with attributes `(t_peak, peakMag, maxFirstDeriv,
minSecondDeriv, maxSecondDeriv)`. Fail → discard.
If the `+20 samples` data isn't in the buffer yet, post stage 1 completion to
the handler with a 25 ms delay.

#### 7.2 Stage 2 — windows, resampling, gates

Windows [RE]:

```
PRE : [t_peak − 1015, t_peak − 15]  ms
POST: [t_peak − 15,   t_peak + 1985] ms
EVALUATION SCHEDULED AT: t_peak + 2000 ms  [REF — 2000 ms window length; the
                         reference derives it from server flags, with the
                         same 2000 ms default]
```

Resample both windows to exactly **100 Hz** (10 ms grid) by linear interpolation
per axis [REF — the reference's feature extractor runs the whole window at a
single time-grid but computes different features on different grids: window
features over a native ~100 Hz 10 ms grid, and the `arc` angle feature over
a further 20:1-downsampled pass with a 360-row intermediate buffer]. For each
grid time `g` between adjacent raw samples `(t0,v0),(t1,v1)` per axis:
`v = (v0·(t1−g) + v1·(g−t0)) / (t1−t0)` [REF].

Gates before feature extraction [RE]:

- The raw-sample count BEFORE the peak index must be ≥ 100, and the raw-sample
  count AFTER the peak must also be ≥ 100 (the POST window will contain ~198
  normally). If either fails → discard candidate. (Consequence: for ~1.03 s
  after `armSensor()`, candidates are discarded — accepted behavior.)
- Either window > 220 samples → discard (malformed stream).
- Buffer must reach back to `t_peak − 3015`; earlier start is an error
  ("not enough history"). The §6 ring buffer (4 s) covers this with margin.

Rate-regularity gate [CR — design layer; the CV statistic itself is [REF]:
the reference computes `CV = stdev(Δt)/mean(Δt)` (sample stdev) over window
timestamps and records it as a diagnostic, but a candidate-discard gate at a
specific threshold is not implemented there]: from raw timestamps in
`[t_peak−1015, t_peak+1985]`, intervals `Δt_i`; if `CV > 0.35` → discard
candidate. Protects against sensor-FIFO stalls fabricating fake
stillness/motion. Threshold is a tuning default; 0.35 chosen as roughly the
CV observed at a steady 50 Hz with normal FIFO jitter.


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
          of ALL axis components (x,y,z) across the window
meanY     mean of a_i.y (rest-state gravity component on Y)
meanZ     mean of a_i.z (rest-state gravity component on Z)
meanJerk  mean over i≥1 of | ‖a_i‖ − ‖a_{i−1}‖ |     (m/s²)
maxJerk   max( | ‖a_i‖ − ‖a_{i−1}‖ | ) / 10          (m/s²)
PCA2var   variance of squared projection onto 2nd principal axis (§7.4)
Q44       quantile(0.44) of per-sample planar deviation (§7.4)
Q75       quantile(0.75) of same
Q94       quantile(0.94) of same
qRatio94  Q94 / Q44
qRatio75  Q75 / Q44
arc       mean angle between consecutive vectors, computed on the window
          downsampled 20:1 (every 20th sample): degrees of
          acos( dot(a_{i−1},a_i) / (‖a_{i−1}‖·‖a_i‖) ); NaN terms → 0
          (kept last: requires the 20:1-downsampled pass over the window,
          unlike everything above which is single-pass)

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

#### 7.4 Stage 4 — hard-coded classifier, model ID 20240820 [REF]

(The reference shipped three model IDs concurrently — 20240122, 20240820,
20250206 — where 20250206 selects a separate tree-based class; this spec
describes only the two models described here. Implementations should report
the model ID in use, e.g. in the debug notification, by returning this
number from the model interface.)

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
bucket (§7.3) and the three peak derivatives — are consumed by the optional
tree model of §7.5 only; this classifier does not use them. Implement both;
ship with the hard-coded model as default and the tree behind a debug
setting.)

Interpretation: PRE ≈ phone carried in hand, quiet (~1 g RMS); POST ≈ 2 s of
sustained violent locomotion-like motion. This structure is what rejects drops
(single impulse, no sustained post-RMS) and normal walking-with-phone.

#### 7.5 Tree model (model ID 20250206)

A decision tree over the named feature vector (§7.3 names plus the ΔRMS and
the four peak-derived scalars). The complete tree is given in
`decision_tree_compact.txt` alongside this specification — a plain-language
list of acceptance rules. That file is self-contained: it defines its
comparison convention and all features by name in its header.

Implementation contract:
- Semantics: default verdict is REJECT; ACCEPT iff any listed rule's
  constraints all hold; "more than" is exclusive, "at least"/"at most" are
  inclusive; a feature not named in a rule is unconstrained; values are
  never NaN for a valid candidate, so no NaN rules are needed. Features are
  referred to by their §7.3 names. Name correspondences used in the tree file:
  "off-axis variance" = `PCA2var`; "planar deviation Q44/Q75/Q94" =
  `Q44`/`Q75`/`Q94`; "Q94/Q44 ratio" = `qRatio94`; "Q75/Q44 ratio" =
  `qRatio75`; "arc change" = `arc`.
- Two defensive re-tests present in the reference are unreachable (no input
  can satisfy a criterion already decided strictly earlier on the same
  path) and have been pruned; behavior is identical.

Which model is tunable: the tree (§7.5) or the simple classifier (§7.4). The
tree is the better default, since it's more advanced, but the simple classifier
is easier to follow, and offers empirical tuning knobs that matter on real
devices — `PEAK_THRESHOLD` (§7.1) and the CV gate (§7.2) feed both models equally.

#### 7.6 Verdict handling

- Schedule evaluation at `t_peak + 2000 ms` (Handler.postDelayed on detector
  thread) at stage-1 acceptance time. Store candidate + ring-buffer snapshot
  range; evaluate from the live buffer (do not copy).
- On evaluation: run §7.2 gates → §7.3 → §7.4.
- Race note: if `SCREEN_OFF` fired before evaluation, still evaluate and
  still lock on positive verdict [reference behavior; harmless and useful — if screen
  off with no trust agents it is a no-op]. If `USER_PRESENT` is no longer true
  at evaluation time (user re-locked), still evaluate — on a positive verdict
  `lockNow()` is a no-op anyway.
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
