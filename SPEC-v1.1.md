# SnatchLock — SPEC v1.1 (delta over SPEC.md)

This document amends `SPEC.md` (v1.0). Everything not amended there remains in
force. Where v1.0 and v1.1 disagree, v1.1 wins.

Provenance legend ([RE]/[REF]/[CR]) as in v1.0.

---

## §A Project identity

- Package: `net.yanmaani.snatchlock`.
- `minSdk` 26 (forced by the 4-argument batching `registerListener`; going
  lower buys nothing), `targetSdk` 35, `compileSdk` 35. Kotlin, single APK,
  two Gradle modules (§B). `versionName 1.0`.
- Goal device: current GrapheneOS. No legacy API use; if old devices happen to
  work, fine — no compat gating for its own sake.

## §B Architecture

Two modules, one APK:

- `core` — plain Kotlin/JVM. Ring buffer, resampler (§6/§7.2 of v1.0),
  feature extraction (§7.3), model loading/evaluation (§D), pipeline
  scheduling. **No Android imports.** Clock is injected. Unit-testable on the
  JVM; replay harness feeds recorded sensor logs through the whole pipeline.
- `app` — Android layer: `LockService`, receivers, notification, settings UI,
  device policy, storage of model files and detection records.

Threading: the sensor callback only enqueues samples into a bounded queue; the
single detector thread (created in `onCreate`) performs ingestion, eviction,
phase-A trigger, phase-B scan, resampler extension, feature extraction,
evaluation, buffer clears, and disarm bookkeeping. There is one writer; the
v1.0 §7.6 race machinery ("defer the buffer clear while an evaluation is
pending") becomes ordinary sequencing on this thread.

## §C UI

General: platform Material components (Material 3, default styling), no custom
styling, no status cards, no app-name header. Strings: see `strings` section
of this delta (complete listing inline below where changed; v1.0 §9 strings
superseded).

### C.1 Main screen

A single screen, no tabs:

```
Status: active                       (or "not active (<reason>)")
Model: Tree (Google Play)            (display name only)
NB! Some permissions are not enabled - the app may silently stop
working with no warning.             (only when applicable)

[ Lock now ]                         (button; confirmation dialog first)
```

- Toolbar overflow menu: "Settings".
- `Status:` values: `active`, or `not active (no accelerometer)` /
  `not active (device admin not enabled)` / `not active (protection turned
  off)` — first match wins, same closed set reused by the FGS notification.
  Missing notification permission does NOT make status inactive (the service
  still runs); it only triggers the NB! line.
- "Lock now" runs the v1.0 §8 intervention path verbatim (admin-active,
  isDeviceSecure, isDeviceLocked checks, haptic, `lockNow()`), preceded by a
  confirmation dialog — it really locks. Failures (admin inactive etc.) are
  reported in the dialog, not silently.

### C.2 Onboarding (first launch; 3 steps)

1. **Permissions** — one screen listing all permission rows (notifications,
   device admin, battery optimization, exact alarms) with rationale prose
   (§C.5) and grant buttons. Device admin is required: "Continue" stays
   disabled until it is granted (no skip path); notifications may be skipped.
   If the device has no accelerometer, say so on this screen
   ("The device does not have an accelerometer."); "Continue" remains
   clickable but warns first: the app will not do anything — this exists so
   the UI/model loading can be exercised in an emulator.
2. **Model** — the models list UI (§C.4) embedded; default suggestion
   preselected. Intro sentence (§C.5).
3. **Done** → main screen.

### C.3 Settings

```
Initial setup
  Set up permissions            → re-runs onboarding step 1

Detection
  Models                        → model list (§C.4)

About                           → dialog:
    <about prose — placeholder: "SnatchLock locks your device when it is
     yanked rapidly. To test it, hold your phone still for a few seconds,
     then make a sudden movement.">
    If you force-stop SnatchLock from Android settings, protection is off
    until the next reboot or manual launch.
```

No footer, no debug-counter toggle, no "arm when screen turns on" user
setting (`armOnScreenOn` stays a build constant, default true, per v1.0 §4.2).

### C.4 Models screen

List of models; current selection marked. Rows show:

```
Tree (Google Play)
google-20250206, deadbeef          (slug, first 8 hex of SHA-256 of file)
```

- Tapping a row selects it (per-model parameters are retained; switching
  models never resets parameters).
- Long-press → delete. Deleting the currently selected model is disabled
  (long-press shows a hint to select another model first). Built-ins cannot
  be deleted.
- "Add new model…" → SAF file picker → file is COPIED into app-private
  storage (original untouched) → validation (§D.4). Invalid → error dialog:
  "Not a valid model file: <reason>".
- "Reset to default model" — only visible when the selected model is not the
  default; switches selection to Tree, keeps parameters.
- Selecting a model shows its parameter rows (§D.3): each declared param gets
  a numeric field, clamped to [min, max]. "Reset model parameters to default"
  row, only visible when any param is non-default.

Model count is unbounded.

### C.5 Rationale prose (verbatim)

- Notifications: "Android requires apps that keep a service running to show
  an ongoing notification. It is also used to tell you why the device was
  locked, so a false positive is not confusing."
- Device admin: "Used to lock the device. Without this the app cannot perform
  its core function." (Continue disabled until granted.)
- Battery optimization / exact alarms: "Used to keep the service running.
  Without these the app may be disarmed unintentionally."
- Model screen intro: "The default model Tree is recommended. If you want to
  set a custom threshold, use Box. You can also load a custom model."

### C.6 Notifications

- Foreground status: title "SnatchLock"; body per state: "Watching for sudden
  movement" / "Not watching (screen off)" / "Not active: <reason>" / "No
  accelerometer on this device". No counters line (debug counters dropped).
- Lock event: "Device was locked owing to sudden motion" /
  "Model: Tree (Google Play) (google-20250206, deadbeef)".
  No trigger-reason line (§D.6).

## §D Model system

### D.1 Model file format (Lua)

A model is a single Lua source file defining, at file scope:

```lua
slug = "google-20250206"        -- machine id, e.g. shown as "google-20250206, deadbeef"
name = "Tree (Google Play)"     -- display name

params = {                      -- optional; may be empty or absent
  { slug = "sensitivity", name = "Sensitivity",
    desc = "The higher, the easier the device locks. The default is 1.0.",
    default = 1.0, min = 0.1, max = 10.0 },
}

function evaluate(f, p)         -- required; f = features table, p = params table
  ...
  return true                   -- boolean; anything non-boolean coerces per Lua
end
```

- Features reach `evaluate` as ONE table keyed by canonical feature name
  (table §D.2). Params reach it as ONE table keyed by param slug.
- `evaluate` returns a boolean. No trigger-reason or diagnostic output —
  diagnostics come from detection records (§D.6).
- Numbers only for params (floats). `min`/`max` are required; the UI clamps.
- Loader validation (at import and at every load): chunk compiles under the
  sandbox; `slug` is a non-empty string; `name` is a non-empty string;
  `params` (if present) is a table of well-formed declarations (unique slugs,
  numeric default/min/max, min ≤ default ≤ max); `evaluate` is a function;
  one smoke evaluation runs against a synthetic all-zeros feature vector and
  all-default params under the instruction budget — errors during smoke
  evaluation are NOT fatal (a nil-indexing model may legitimately error on
  zeros) but are logged; the model must still be callable. Runtime evaluation
  errors are caught and count as REJECT.

### D.2 Canonical feature keys (33)

Same names as v1.0 §7.3/§7.4/§7.5. PRE/POST prefixes name the window;
`DIFF.dRMS` and the four `peak*` scalars are windowless.

```
PRE.max       PRE.RMS      PRE.rangeNorm  PRE.meanY     PRE.meanZ
PRE.meanJerk  PRE.maxJerk  PRE.PCA2var    PRE.Q44       PRE.Q75
PRE.Q94       PRE.qRatio94 PRE.qRatio75   PRE.arc
POST.max      POST.RMS     POST.rangeNorm POST.meanY    POST.meanZ
POST.meanJerk POST.maxJerk POST.PCA2var   POST.Q44      POST.Q75
POST.Q94      POST.qRatio94 POST.qRatio75 POST.arc
DIFF.dRMS
peakBucket    peakMaxFirstDeriv  peakMinSecondDeriv  peakMaxSecondDeriv
```

The tree model uses 24 of these (all but `PRE.meanJerk`); the contract is
still: all 33 keys are always present in `f` for a valid candidate.

### D.3 Parameters, storage, selection

- Parameters are stored **per model** (keyed by model slug), never reset by
  model switching. "Reset to default model" keeps parameters; "Reset model
  parameters to default" resets only the selected model's own params.
- Missing params at evaluation time (e.g. first run): the model should
  tolerate absent keys (see Box: `if s == nil then s = 1.0 end`); the loader
  additionally passes all declared defaults.
- Hash: SHA-256 over the exact model file bytes; display = first 8 hex.
  Parameter changes do not alter the hash.

### D.4 Sandboxing (LuaJ)

- Globals whitelist: `math` only (minus `random`/`randomseed` — models are
  deterministic), plus `tostring`, `tonumber`, `pcall`, `error`. No
  `string`, no `table` library, no `os`, no `io`, no `load`/`loadstring`/
  `dofile`/`require`/`package`, no `luajava`.
- Instruction budget: debug hook, 1,000,000 instructions per `evaluate` call;
  exceeding it aborts the call and counts as REJECT (self-DoS only).
- `LuaError` of any kind → REJECT + counter, never propagated to the
  detector thread.
- Models are data: they cannot register receivers, touch storage, or affect
  anything outside their return value.

### D.5 Built-in models

Shipped as assets, loaded through the same pipeline as custom models:

- `google-20250206` — "Tree (Google Play)" — default. No params. Generated
  from `decision_tree_compact.txt` (22 rules, 162 clauses); the generated
  file is the appendix artifact, not hand-maintained.
- `google-20240820` — "Box (Google Play)" — one param `sensitivity`
  (default 1.0, min 0.1, max 10.0). Semantics in Appendix B.

### D.6 Detection records (debug)

- Setting "**Save detection records**", default **OFF**.
- If ON: on every lock event, write one JSONL file (app-private storage):
  raw ring buffer window (t−3015…t+1985), the full feature vector, params as
  passed to `evaluate`, model slug+hash, verdict, timestamps. Keep only the
  most recent record; delete records older than 24 h; logcat (tag
  `SnatchLock`) notes that a record was written. If OFF: nothing is written
  anywhere (logcat beyond standard lifecycle logs included).

---

## Appendix A — google-20250206 (generated)

See `google_20250206.lua` in the repository root, generated by
`tools/gen_tree_lua.py` from `decision_tree_compact.txt`. Validated: 22
rules, 162 clauses, edge-inclusive semantics spot-checked under Lua 5.4.

## Appendix B — google-20240820 (Box), sensitivity semantics

See `google_20240820.lua`. Intervals from v1.0 §7.4, widened per bound at
evaluation time from `sensitivity` (s):

- **Anchored intervals** (physical lower anchor stays put, upper bound grows
  from it multiplicatively):
  - `PRE.max`: `[9.82, 9.82 + (19 − 9.82)·s]` — 9.82 ≈ rest gravity.
  - `DIFF.dRMS`: `[6, 6 + (350 − 6)·s]` — 6 m/s² is the minimum genuine
    change.
- **All other intervals**: midpoint expansion,
  `lo' = m − (m−lo)·s`, `hi' = m + (hi−m)·s`, `m = (lo+hi)/2`. No clamping;
  intervals may cross zero at high s (vacuous ranges accept more — intended:
  higher sensitivity = more accepts).

Known quirk [CR]: `DIFF.dRMS` uses the anchored rule, so its lower bound
never drops below 6 regardless of s — raising sensitivity widens only the
upper side. This is deliberate (6 is the "genuine change" floor); revisit if
field tuning disagrees.

## Appendix C — decisions log (v1.1)

1. Pure `core` + thin `app`; single detector thread (§B).
2. Models as Lua data files; tables for features/params; positional args
   rejected (§D.1); sandbox per §D.4; 1M-instruction budget.
3. UI per §C (main screen minimal, onboarding 3 steps, settings 3 sections).
4. "Test lock" = "Lock now" on main screen with confirmation; simulate-snatch
   path dropped; About carries the "how to test" sentence.
5. Debug counters dropped from notification; detection records (default off)
   replace them for debugging.
6. Per-model param storage; long-press delete; active model not deletable;
   SAF import copies into app storage; hash = first 8 hex of file SHA-256.
7. minSdk 26 / target 35; package `net.yanmaani.snatchlock`.
8. Deferred to v2: sensitivity policy layer, early-verdict tier, haptic grace
   period, false-positive capture loop, notification trigger-reason line.
