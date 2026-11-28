package net.yanmaani.snatchlock.core

import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

// Nearest-rank quantile, v1.0 §7.3: s[(int)(q*(n-1)+0.5)].
fun quantile(sorted: DoubleArray, q: Double): Double {
    require(sorted.isNotEmpty())
    return sorted[((q * (sorted.size - 1) + 0.5).toInt()).coerceIn(0, sorted.size - 1)]
}

// The 14 window features of v1.0 §7.3, computed over a resampled-grid
// index range [from, until). Returns unprefixed names; caller adds PRE./POST.
object Features {
    const val RANGE_FLOOR = 1e-6
    const val ARC_STEP_MS = 50.0

    fun extract(g: Resampler, from: Int, until: Int, windowStart: Double = g.t(from), windowEnd: Double = g.t(until - 1)): Map<String, Double> {
        val n = until - from
        require(n > 0)

        val mags = DoubleArray(n)
        var sumSq = 0.0
        var meanY = 0.0; var meanZ = 0.0
        var minX = g.x(from); var maxX = minX
        var minY = g.y(from); var maxY = minY
        var minZ = g.z(from); var maxZ = minZ
        var meanX = 0.0
        for (i in 0 until n) {
            val x = g.x(from + i); val y = g.y(from + i); val z = g.z(from + i)
            val m = sqrt(x * x + y * y + z * z)
            mags[i] = m; sumSq += m * m
            meanX += x; meanY += y; meanZ += z
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
        }
        meanX /= n; meanY /= n; meanZ /= n
        val max = mags.max()
        val rms = sqrt(sumSq / n)

        // meanJerk, maxJerk (max/10 per v1.0 §7.3)
        var jerkSum = 0.0; var jerkMax = 0.0
        for (i in 1 until n) {
            val j = kotlin.math.abs(mags[i] - mags[i - 1])
            jerkSum += j; if (j > jerkMax) jerkMax = j
        }
        val meanJerk = if (n > 1) jerkSum / (n - 1) else 0.0
        val maxJerk = jerkMax / 10.0

        // rangeNorm: sum |Δ‖a‖| / axis span (all axes), floor 1e-6
        val span = maxOf(maxX - minX, maxY - minY, maxZ - minZ)
        val rangeNorm = if (span < RANGE_FLOOR) 0.0 else run {
            var s = 0.0
            for (i in 1 until n) s += kotlin.math.abs(mags[i] - mags[i - 1])
            s / span
        }

        // PCA / planar deviation recipe (v1.0 §7.3), deterministic start vector.
        // Covariance of mean-centered samples.
        var cxx = 0.0; var cyy = 0.0; var czz = 0.0
        var cxy = 0.0; var cxz = 0.0; var cyz = 0.0
        for (i in 0 until n) {
            val dx = g.x(from + i) - meanX
            val dy = g.y(from + i) - meanY
            val dz = g.z(from + i) - meanZ
            cxx += dx * dx; cyy += dy * dy; czz += dz * dz
            cxy += dx * dy; cxz += dx * dz; cyz += dy * dz
        }
        val inv = 1.0 / n
        cxx *= inv; cyy *= inv; czz *= inv; cxy *= inv; cxz *= inv; cyz *= inv

        // Mean direction; start vector orthogonalized against it until norm > 0.1.
        var mn = sqrt(meanX * meanX + meanY * meanY + meanZ * meanZ)
        if (mn < RANGE_FLOOR) mn = RANGE_FLOOR
        val nx = meanX / mn; val ny = meanY / mn; val nz = meanZ / mn
        val starts = listOf(
            doubleArrayOf(1.0, 0.618, 0.382),
            doubleArrayOf(0.382, 1.0, 0.618),
            doubleArrayOf(0.618, 0.382, 1.0)
        )
        var u = doubleArrayOf(0.0, 0.0, 0.0)
        for (cand in starts) {
            val d = cand[0] * nx + cand[1] * ny + cand[2] * nz
            u = doubleArrayOf(cand[0] - d * nx, cand[1] - d * ny, cand[2] - d * nz)
            val un = sqrt(u[0] * u[0] + u[1] * u[1] + u[2] * u[2])
            if (un > 0.1) { u[0] /= un; u[1] /= un; u[2] /= un; break }
        }
        val e1 = u
        // e2: orthogonal in-plane axis via a start not parallel to e1.
        var r = doubleArrayOf(0.618, 0.382, 1.0)
        val rd = r[0] * e1[0] + r[1] * e1[1] + r[2] * e1[2]
        r = doubleArrayOf(r[0] - rd * e1[0], r[1] - rd * e1[1], r[2] - rd * e1[2])
        var rn = sqrt(r[0] * r[0] + r[1] * r[1] + r[2] * r[2])
        if (rn < RANGE_FLOOR) { r = doubleArrayOf(1.0, 0.0, 0.0); rn = 1.0 }
        val e2 = doubleArrayOf(r[0] / rn, r[1] / rn, r[2] / rn)

        // Projections + planar deviation (hypot of in-plane coords).
        val devs = DoubleArray(n)
        var pxx = 0.0; var pyy = 0.0; var pxy = 0.0
        for (i in 0 until n) {
            val dx = g.x(from + i) - meanX
            val dy = g.y(from + i) - meanY
            val dz = g.z(from + i) - meanZ
            val a = dx * e1[0] + dy * e1[1] + dz * e1[2]
            val b = dx * e2[0] + dy * e2[1] + dz * e2[2]
            devs[i] = hypot(a, b)
            pxx += a * a; pyy += b * b; pxy += a * b
        }
        pxx *= inv; pyy *= inv; pxy *= inv
        // 2x2 eigen-rotation; PCA2var = variance on the larger-eigenvalue axis.
        val theta = 0.5 * atan2(2 * pxy, pxx - pyy)
        val r2 = sqrt(((pxx - pyy) / 2) * ((pxx - pyy) / 2) + pxy * pxy)
        val meanVar = (pxx + pyy) / 2
        val pca2var = meanVar + r2 // larger eigenvalue

        devs.sort()
        val q44 = quantile(devs, 0.44)
        val q75 = quantile(devs, 0.75)
        val q94 = quantile(devs, 0.94)

        // Arc uses a window-local 20 Hz grid. Interpolate the 100 Hz feature
        // grid at each 50 ms timestamp; do not anchor the grid to buffer origin.
        var arcSum = 0.0; var arcN = 0
        val arcStart = windowStart
        val arcEnd = windowEnd
        var t0 = arcStart
        var a = interpolated(g, from, until, t0)
        while (t0 + ARC_STEP_MS <= arcEnd + 1e-9) {
            val t1 = t0 + ARC_STEP_MS
            val b = interpolated(g, from, until, t1)
            val ax = a[0]; val ay = a[1]; val az = a[2]
            val bx = b[0]; val by = b[1]; val bz = b[2]
            val am = sqrt(ax * ax + ay * ay + az * az)
            val bm = sqrt(bx * bx + by * by + bz * bz)
            var deg = 0.0 // Undefined angles (including zero-magnitude vectors) contribute NaN → 0.
            if (am > 0.0 && bm > 0.0) {
                var dot = (ax * bx + ay * by + az * bz) / (am * bm)
                if (dot > 1.0) dot = 1.0 else if (dot < -1.0) dot = -1.0
                val angle = Math.toDegrees(acos(dot))
                if (!angle.isNaN()) deg = angle
            }
            arcSum += deg
            arcN++
            t0 = t1
            a = b
        }
        val arc = if (arcN > 0) arcSum / arcN else 0.0

        return mapOf(
            "max" to max, "RMS" to rms, "rangeNorm" to rangeNorm,
            "meanY" to meanY, "meanZ" to meanZ,
            "meanJerk" to meanJerk, "maxJerk" to maxJerk,
            "PCA2var" to pca2var,
            "Q44" to q44, "Q75" to q75, "Q94" to q94,
            "qRatio94" to if (q44 > 0) q94 / q44 else 0.0,
            "qRatio75" to if (q44 > 0) q75 / q44 else 0.0,
            "arc" to arc
        )
    }

    private fun interpolated(g: Resampler, from: Int, until: Int, t: Double): DoubleArray {
        var lo = from
        var hi = until
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (g.t(mid) < t) lo = mid + 1 else hi = mid
        }
        if (lo < until && g.t(lo) == t) return doubleArrayOf(g.x(lo), g.y(lo), g.z(lo))
        if (lo == 0 || lo >= until) return doubleArrayOf(0.0, 0.0, 0.0)
        val left = lo - 1
        val f = (t - g.t(left)) / (g.t(lo) - g.t(left))
        return doubleArrayOf(g.x(left) + (g.x(lo) - g.x(left)) * f,
            g.y(left) + (g.y(lo) - g.y(left)) * f,
            g.z(left) + (g.z(lo) - g.z(left)) * f)
    }
}
