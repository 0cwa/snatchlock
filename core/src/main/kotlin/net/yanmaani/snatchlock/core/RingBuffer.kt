package net.yanmaani.snatchlock.core

import kotlin.math.floor
import kotlin.math.sqrt

// Horizon per v1.0 §6: evaluation at ~t_peak+3000 needs samples back to
// t_peak-3015, i.e. 6015 ms reach-back; 7 s + capacity margin.
const val HORIZON_MS = 7000.0

data class Sample(val t: Double, val x: Double, val y: Double, val z: Double) {
    val mag = sqrt(x * x + y * y + z * z)
}

// Single-writer time-ordered ring buffer. add() drops non-monotonic events
// (v1.0 §6) and evicts by time horizon. The count cap is only a runaway
// guard: real accelerometers often deliver faster than the requested 50 Hz
// (100–500 Hz is common), so the cap must cover 7 s at high rates, else the
// buffer becomes count-bound and the pre-window reach-back fails.
class RingBuffer(private val capacity: Int = 4000) {
    private val q = ArrayDeque<Sample>()
    private var lastT = Double.NEGATIVE_INFINITY
    private var dropped = 0

    val size: Int get() = q.size
    val samples: List<Sample> get() = q.toList()
    val firstT: Double? get() = q.firstOrNull()?.t
    val droppedNonMonotonic: Int get() = dropped

    fun add(s: Sample): Boolean {
        if (!s.t.isFinite() || !s.x.isFinite() || !s.y.isFinite() || !s.z.isFinite() || s.t <= lastT) { dropped++; return false }
        q.addLast(s)
        val cutoff = s.t - HORIZON_MS
        while (q.isNotEmpty() && (q.first().t < cutoff || q.size > capacity)) q.removeFirst()
        lastT = s.t
        return true
    }

    fun clear() { q.clear(); lastT = Double.NEGATIVE_INFINITY }
}

// Appends samples to a 100 Hz grid copy of the raw buffer, linear
// interpolation per axis between consecutive raw samples (v1.0 §7.2).
// Grid points are multiples of stepMs strictly after the previous raw
// sample and up to+including the new one.
class Resampler(private val stepMs: Double = 10.0) {
    private val ts = ArrayList<Double>()
    private val xs = ArrayList<Double>()
    private val ys = ArrayList<Double>()
    private val zs = ArrayList<Double>()
    private var lastRaw: Sample? = null

    val size: Int get() = ts.size

    fun add(s: Sample) {
        if (!s.t.isFinite() || !s.x.isFinite() || !s.y.isFinite() || !s.z.isFinite()) return
        val prev = lastRaw
        if (prev != null && s.t <= prev.t) return
        lastRaw = s
        if (prev == null) return
        if (s.t - prev.t > HORIZON_MS) {
            ts.clear(); xs.clear(); ys.clear(); zs.clear()
            return
        }
        var g = floor(prev.t / stepMs + 1.0) * stepMs
        while (g <= s.t) {
            val f = (g - prev.t) / (s.t - prev.t)
            ts.add(g)
            xs.add(prev.x + (s.x - prev.x) * f)
            ys.add(prev.y + (s.y - prev.y) * f)
            zs.add(prev.z + (s.z - prev.z) * f)
            val next = g + stepMs
            if (next <= g) break
            g = next
        }
        val cutoff = s.t - HORIZON_MS
        var i = 0
        while (i < ts.size && ts[i] < cutoff) i++
        if (i > 0) {
            ts.subList(0, i).clear(); xs.subList(0, i).clear()
            ys.subList(0, i).clear(); zs.subList(0, i).clear()
        }
    }

    // Index of first grid point >= t, and window accessors.
    fun firstIndexAtOrAfter(t: Double): Int {
        var lo = 0; var hi = ts.size
        while (lo < hi) { val m = (lo + hi) / 2; if (ts[m] < t) lo = m + 1 else hi = m }
        return lo
    }

    fun t(i: Int) = ts[i]
    fun x(i: Int) = xs[i]; fun y(i: Int) = ys[i]; fun z(i: Int) = zs[i]

    fun clear() {
        ts.clear(); xs.clear(); ys.clear(); zs.clear()
        lastRaw = null
    }
}
