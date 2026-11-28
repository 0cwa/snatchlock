package net.yanmaani.snatchlock.core

import kotlin.math.abs
import kotlin.math.sqrt

// A Model consumes the §D.2 feature table; params come from per-model storage.
fun interface Model {
    fun evaluate(f: Map<String, Double>, p: Map<String, Double>): Boolean
}

data class Candidate(
    val tPeak: Double,
    val peakMag: Double,
    val maxFirstDeriv: Double = 0.0,
    val minSecondDeriv: Double = 0.0,
    val maxSecondDeriv: Double = 0.0,
)

object PipelineConfig {
    const val PEAK_THRESHOLD = 29.4      // ~3 g [CR]
    const val SCAN_WAIT_MS = 1000.0
    const val TRIGGER_COOLDOWN_MS = 1000.0
    const val PRE_START_MS = 3015.0      // window edges per v1.0 §7.2
    const val PRE_END_MS = 1015.0
    const val POST_START_MS = 15.0
    const val POST_END_MS = 1985.0
    const val EVAL_AT_MS = 3000.0        // t_peak + 3000, event-driven readiness
    const val MIN_RESAMPLED = 100        // §7.2 gates
    const val MAX_RESAMPLED = 220
    const val CV_GATE = 0.35             // [CR] rate-regularity
    const val FIRST_DERIV_GATE = 0.75    // §7.1 peak gate (OR semantics)
    const val MIN_SECOND_DERIV_GATE = -0.12
    const val MAX_SECOND_DERIV_GATE = 0.10
    const val SCAN_RANGE_BEFORE_MS = 20.0
    const val SCAN_RANGE_AFTER_MS = 1000.0
}

fun peakBucket(m: Double): Double =
    if (m <= 150) 150.0 else if (m <= 250) 250.0 else if (m <= 350) 350.0 else 500.0

// Detection pipeline per v1.0 §7, event-driven: all scheduling resolved at
// sample-delivery time (the Android layer feeds samples on its detector
// thread). onVerdict receives (candidate, features, accepted); the model is
// invoked only when all gates pass.
class Pipeline(
    private val model: Model,
    private val params: Map<String, Double> = emptyMap(),
    private val schedule: (deadlineMs: Double, task: () -> Unit) -> Unit = { _, _ -> },
    private val onVerdict: (Candidate, Map<String, Double>, Boolean, List<Sample>) -> Unit,
) {
    val raw = RingBuffer()
    val res = Resampler()

    var samples = 0; var triggers = 0; var scans = 0; var candidates = 0
    var cvDiscards = 0; var verdicts = 0

    // Debug logging hook (Android layer forwards to logcat); off by default.
    var debugLog: ((String) -> Unit)? = null

    // Trigger knobs, default per PipelineConfig, user-tunable via Detection
    // settings.
    var peakThreshold: Double = PipelineConfig.PEAK_THRESHOLD

    private fun dbg(s: String) { debugLog?.invoke(s) }
    private var lastTriggerT = Double.NEGATIVE_INFINITY
    private val armed = ArrayDeque<Candidate>()   // phase A: awaiting scan
    private val pendingEvaluations = mutableSetOf<Candidate>()
    private var screenOff = false

    fun onSample(s: Sample) {
        if (!raw.add(s)) return // non-monotonic dropped, counter in buffer
        res.add(s)
        samples++

        // Phase B: scan armed triggers once >= SCAN_WAIT_MS has elapsed.
        val armedNow = armed.toList()
        armed.clear()
        for (c in armedNow) {
            val last = raw.samples.lastOrNull()?.t ?: c.tPeak
            if (last - c.tPeak >= PipelineConfig.SCAN_WAIT_MS) {
                val scannedC = scan(c)
                scans++
                if (scannedC != null) {
                    candidates++; pendingEvaluations.add(scannedC)
                    schedule(scannedC.tPeak + PipelineConfig.EVAL_AT_MS) {
                        evaluateAtDeadline(scannedC, scannedC.tPeak + PipelineConfig.EVAL_AT_MS)
                    }
                    dbg("scan ok: peak=${fmt(c.peakMag)} maxD1=${fmt(scannedC.maxFirstDeriv)} minD2=${fmt(scannedC.minSecondDeriv)} maxD2=${fmt(scannedC.maxSecondDeriv)}")
                } else {
                    dbg("scan reject: peak=${fmt(c.peakMag)} maxD1=${fmt(c.maxFirstDeriv)} minD2=${fmt(c.minSecondDeriv)} maxD2=${fmt(c.maxSecondDeriv)}")
                }
            } else armed.add(c)
        }

        // Phase A: arm triggers under cooldown.
        if (s.mag > peakThreshold &&
            s.t - lastTriggerT > PipelineConfig.TRIGGER_COOLDOWN_MS
        ) {
            armed.add(Candidate(tPeak = s.t, peakMag = s.mag))
            lastTriggerT = s.t
            triggers++
            dbg("trigger armed: peak=${fmt(s.mag)} (gate ${fmt(peakThreshold)})")
        }

    }

    private fun evaluateAtDeadline(c: Candidate, deadline: Double) {
        if (c !in pendingEvaluations) return
        val last = raw.samples.lastOrNull()?.t ?: Double.NEGATIVE_INFINITY
        val tail = c.tPeak + PipelineConfig.POST_END_MS
        if (last < tail && deadline < c.tPeak + PipelineConfig.EVAL_AT_MS + 1000.0) {
            schedule(minOf(deadline + 20.0, c.tPeak + PipelineConfig.EVAL_AT_MS + 1000.0)) {
                evaluateAtDeadline(c, deadline + 20.0)
            }
            return
        }
        pendingEvaluations.remove(c)
        if (last < tail) {
            dbg("eval reject: POST tail missing (last=${fmt(last)} tail=${fmt(tail)})")
            verdict(false, c, emptyMap())
        } else {
            evaluate(c)
        }
        clearAfterScreenOffIfDone()
    }

    // §7.1 derivative scan over raw samples in [t-20, t+1000].
    private fun scan(c: Candidate): Candidate? {
        val inRange = raw.samples.filter {
            it.t >= c.tPeak - PipelineConfig.SCAN_RANGE_BEFORE_MS &&
                it.t <= c.tPeak + PipelineConfig.SCAN_RANGE_AFTER_MS
        }
        if (inRange.size < 3) return null
        val d1 = DoubleArray(inRange.size - 1)
        val d2 = DoubleArray(inRange.size - 2)
        var maxD1 = Double.NEGATIVE_INFINITY
        var minD2 = Double.POSITIVE_INFINITY
        var maxD2 = Double.NEGATIVE_INFINITY
        for (i in d1.indices) {
            d1[i] = (inRange[i + 1].mag - inRange[i].mag) / (inRange[i + 1].t - inRange[i].t)
            if (d1[i] > maxD1) maxD1 = d1[i]
        }
        for (i in 0 until d1.size - 1) {
            d2[i] = (d1[i + 1] - d1[i]) / (inRange[i + 2].t - inRange[i + 1].t)
            if (d2[i] < minD2) minD2 = d2[i]
            if (d2[i] > maxD2) maxD2 = d2[i]
        }
        val pass = maxD1 >= PipelineConfig.FIRST_DERIV_GATE ||
            minD2 <= PipelineConfig.MIN_SECOND_DERIV_GATE ||
            maxD2 >= PipelineConfig.MAX_SECOND_DERIV_GATE
        if (!pass) return null
        return c.copy(maxFirstDeriv = maxD1, minSecondDeriv = minD2, maxSecondDeriv = maxD2)
    }

    // §7.2 gates + §7.3 features + model.
    private fun evaluate(c: Candidate) {
        val t = c.tPeak
        // raw buffer must reach back to PRE start
        val first = raw.firstT
        if (first == null || first > t - PipelineConfig.PRE_START_MS) {
            dbg("eval reject: pre-window missing (firstT=${fmt(first ?: 0.0)})")
            verdict(false, c, emptyMap()); return
        }

        val preFrom = res.firstIndexAtOrAfter(t - PipelineConfig.PRE_START_MS)
        val preEndIdx = res.firstIndexAtOrAfter(t - PipelineConfig.PRE_END_MS) // pre ends at t-1015
        val postFrom = res.firstIndexAtOrAfter(t - PipelineConfig.POST_START_MS)
        val postTo = res.firstIndexAtOrAfter(t + PipelineConfig.POST_END_MS + 1e-9)
        val preN = (preEndIdx + 1).coerceAtMost(res.size) - preFrom
        val postN = postTo.coerceAtMost(res.size) - postFrom
        if (preFrom >= res.size || postFrom >= res.size ||
            preN < PipelineConfig.MIN_RESAMPLED || postN < PipelineConfig.MIN_RESAMPLED ||
            preN > PipelineConfig.MAX_RESAMPLED || postN > PipelineConfig.MAX_RESAMPLED
        ) {
            dbg("eval reject: resampled pre=$preN post=$postN (need ${PipelineConfig.MIN_RESAMPLED}..${PipelineConfig.MAX_RESAMPLED})")
            verdict(false, c, emptyMap()); return
        }

        // CV gate on raw intervals across the full candidate span [CR].
        val span = raw.samples.filter { it.t >= t - PipelineConfig.PRE_START_MS && it.t <= t + PipelineConfig.POST_END_MS }
        if (span.size < 3) {
            dbg("eval reject: cv span too short")
            verdict(false, c, emptyMap()); return
        }
        val dts = DoubleArray(span.size - 1) { span[it + 1].t - span[it].t }
        var sum = 0.0
        for (d in dts) sum += d
        val mean = sum / dts.size
        var sq = 0.0
        for (d in dts) sq += (d - mean) * (d - mean)
        val cv = sqrt(sq / (dts.size - 1)) / mean
        if (cv > PipelineConfig.CV_GATE) {
            cvDiscards++
            dbg("eval reject: cv=${fmt(cv)} (gate ${fmt(PipelineConfig.CV_GATE)})")
            verdict(false, c, emptyMap()); return
        }

        val preStart = t - PipelineConfig.PRE_START_MS
        val preEnd = t - PipelineConfig.PRE_END_MS
        val postStart = t - PipelineConfig.POST_START_MS
        val postEnd = t + PipelineConfig.POST_END_MS
        val pre = Features.extract(res, preFrom, preFrom + preN, preStart, preEnd)
        val post = Features.extract(res, postFrom, postFrom + postN, postStart, postEnd)
        val f = HashMap<String, Double>()
        for ((k, v) in pre) f["PRE.$k"] = v
        for ((k, v) in post) f["POST.$k"] = v
        f["DIFF.dRMS"] = (post["RMS"] ?: 0.0) - (pre["RMS"] ?: 0.0)
        f["peakBucket"] = peakBucket(c.peakMag)
        f["peakMaxFirstDeriv"] = c.maxFirstDeriv
        f["peakMinSecondDeriv"] = c.minSecondDeriv
        f["peakMaxSecondDeriv"] = c.maxSecondDeriv
        f["t_peak"] = t

        val accept = try {
            model.evaluate(f, params)
        } catch (e: Exception) {
            dbg("model error: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
        dbg("verdict: ${if (accept) "ACCEPT" else "reject"} peak=${fmt(c.peakMag)} " +
            f.entries.joinToString(" ") { "${it.key}=${fmt(it.value)}" })
        verdict(accept, c, f)
    }

    private fun fmt(v: Double): String = String.format("%.2f", v)

    private fun verdict(accept: Boolean, c: Candidate, f: Map<String, Double>) {
        verdicts++
        // capture window for detection records (v1.1 §D.6)
        val cap = raw.samples.filter {
            it.t >= c.tPeak - PipelineConfig.PRE_START_MS && it.t <= c.tPeak + PipelineConfig.POST_END_MS
        }
        onVerdict(c, f, accept, cap)
    }

    // Screen-off arrives after the sensor listener is unregistered, so no
    // later sample can advance an armed trigger. Use the buffered samples to
    // finish a complete scan; an incomplete scan is an explicit rejection.
    // Any accepted scan still gets its bounded evaluation deadline.
    private val hasPending get() = armed.isNotEmpty() || pendingEvaluations.isNotEmpty()
    fun onDisarm(preservePending: Boolean = false): Boolean {
        if (!preservePending) {
            armed.clear()
            pendingEvaluations.clear()
            raw.clear()
            res.clear()
            screenOff = false
            return true
        }

        screenOff = true
        val armedNow = armed.toList()
        armed.clear()
        val last = raw.samples.lastOrNull()?.t ?: Double.NEGATIVE_INFINITY
        for (c in armedNow) {
            scans++
            if (last - c.tPeak < PipelineConfig.SCAN_WAIT_MS) {
                dbg("scan reject: incomplete at screen-off")
                verdict(false, c, emptyMap())
                continue
            }
            val scannedC = scan(c)
            if (scannedC == null) {
                dbg("scan reject at screen-off: peak=${fmt(c.peakMag)}")
            } else {
                candidates++
                pendingEvaluations.add(scannedC)
                schedule(scannedC.tPeak + PipelineConfig.EVAL_AT_MS) {
                    evaluateAtDeadline(scannedC, scannedC.tPeak + PipelineConfig.EVAL_AT_MS)
                }
            }
        }
        clearAfterScreenOffIfDone()
        return !hasPending
    }

    private fun clearAfterScreenOffIfDone() {
        if (screenOff && !hasPending) {
            raw.clear()
            res.clear()
        }
    }
}

/** Session validity and the shared final gate between verdicts and device locking. */
class VerdictLockGate {
    private var generation = 0L

    @Synchronized
    fun startSession(): Long = ++generation

    @Synchronized
    fun cancelSession() { generation++ }

    @Synchronized
    fun isCurrent(session: Long): Boolean = generation == session

    @Synchronized
    fun shouldIntervene(
        session: Long,
        accepted: Boolean,
        adminActive: Boolean,
        deviceSecure: Boolean,
        deviceLocked: Boolean,
    ): Boolean = accepted && generation == session && adminActive && deviceSecure && !deviceLocked
}
