package net.yanmaani.snatchlock.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoreTest {

    private fun peakBuffer() = RingBuffer().apply {
        var t = 0.0
        repeat(400) { add(Sample(t, 0.0, 0.0, 9.8)); t += 20.0 }
    }

    @Test
    fun quantileNearestRank() {
        val s = DoubleArray(100) { it.toDouble() } // 0..99
        assertEquals(50.0, quantile(s, 0.5))   // 0.5*99+0.5 = 50.0 -> idx 50
        assertEquals(0.0, quantile(s, 0.0))
        assertEquals(99.0, quantile(s, 1.0))
        // 0.44*99+0.5=44.06 -> idx44=44 passed above; 0.94*99+0.5=93.56 -> int()=93
        assertEquals(93.0, quantile(s, 0.94))
        // 0.51*99+0.5 = 50.99 -> int() truncates to 50
        assertEquals(50.0, quantile(s, 0.51))
    }

    @Test
    fun ringBufferDropsNonMonotonicAndEvicts() {
        val rb = RingBuffer()
        assertTrue(rb.add(Sample(0.0, 0.0, 0.0, 9.8)))
        assertFalse(rb.add(Sample(0.0, 0.0, 0.0, 9.8)))       // dup
        assertFalse(rb.add(Sample(-1.0, 0.0, 0.0, 9.8)))      // older
        assertEquals(2, rb.droppedNonMonotonic)
        rb.add(Sample(8000.0, 0.0, 0.0, 9.8))                  // evicts t=0 (horizon 7000)
        assertEquals(1, rb.size)
        assertEquals(8000.0, rb.firstT)
    }

    @Test
    fun resamplerRampExactness() {
        // Linear ramp sampled at 50 Hz must reproduce exactly on the 10 ms grid.
        val rs = Resampler()
        var t = 0.0
        repeat(101) { rs.add(Sample(t, t * 2.0, 1.0, 0.0)); t += 20.0 } // 0..2000ms
        // grid points at 10, 20, ..., 2000
        assertEquals(200, rs.size)
        for (i in 0 until rs.size) {
            val g = rs.t(i)
            assertEquals(10.0 * (i + 1), g, 1e-9)
            assertEquals(g * 2.0, rs.x(i), 1e-9)      // x = 2 ms/s ramp
            assertEquals(1.0, rs.y(i), 1e-9)
        }
    }

    @Test
    fun resamplerGridOffOrigin() {
        // Raw samples not aligned to the grid: first grid point is next
        // multiple of 10 after the first raw sample.
        val rs = Resampler()
        rs.add(Sample(3.0, 0.0, 0.0, 0.0))
        rs.add(Sample(23.0, 10.0, 0.0, 0.0))
        assertEquals(2, rs.size)                      // 10, 20
        assertEquals(3.5, rs.x(0), 1e-9)              // (10-3)/20*10=3.5 between (3,0)-(23,10)
        assertEquals(8.5, rs.x(1), 1e-9)
    }

    @Test
    fun featuresRestVector() {
        // A perfectly still phone at (0,0,9.81): RMS/max ~9.81, meanZ=9.81,
        // jerks ~0, planar deviation ~0, arc = 0.
        val rs = Resampler()
        var t = 0.0
        repeat(2001) { rs.add(Sample(t, 0.0, 0.0, 9.81)); t += 1.0 } // 1000 Hz for grid density
        val f = Features.extract(rs, 0, rs.size)
        assertEquals(9.81, f["max"]!!, 1e-9)
        assertEquals(9.81, f["RMS"]!!, 1e-9)
        assertEquals(9.81, f["meanZ"]!!, 1e-9)
        assertEquals(0.0, f["meanJerk"]!!, 1e-9)
        assertEquals(0.0, f["maxJerk"]!!, 1e-9)
        assertEquals(0.0, f["Q94"]!!, 1e-9)
        assertEquals(0.0, f["arc"]!!, 1e-9)
        // rangeNorm: span=0 < floor -> 0.0
        assertEquals(0.0, f["rangeNorm"]!!, 1e-9)
    }

    @Test
    fun featuresWalkLikeSignal() {
        // Constant-magnitude rotation: mags constant, so jerk 0 and |Δ‖a‖| 0;
        // planar deviation large; sanity-only (no reference values exist).
        val rs = Resampler()
        var t = 0.0
        val w = 2.0 * Math.PI * 3.7 // non-integer stride multiple, radius 9.81
        repeat(2001) {
            val x = 9.81 * kotlin.math.cos(w * t / 1000.0)
            val z = 9.81 * kotlin.math.sin(w * t / 1000.0)
            rs.add(Sample(t, x, 0.0, z)); t += 1.0
        }
        val f = Features.extract(rs, 0, rs.size)
        assertEquals(9.81, f["max"]!!, 1e-6)
        assertEquals(9.81, f["RMS"]!!, 1e-6)
        assertTrue(f["PCA2var"]!! > 10.0, "planar variance on a circle should be large")
        assertTrue(f["Q94"]!! > 5.0)
        assertEquals(66.6, f["arc"]!!, 0.1, "3.7Hz circle: 50ms stride spans 66.6 degrees")
        assertEquals(0.0, f["meanJerk"]!!, 1e-9)
        assertEquals(0.0, f["rangeNorm"]!!, 1e-9)
    }

    @Test
    fun arcUsesWindowLocalInterpolatedGridAndStopsAtBounds() {
        val rs = Resampler()
        // A changing rotation rate makes starting at the first grid point
        // observably different from sampling the actual window boundary.
        var t = 0.0
        repeat(501) {
            val phase = 2.0 * Math.PI * (1.5 * t / 1000.0 + 2.0 * (t / 1000.0) * (t / 1000.0))
            rs.add(Sample(t, 9.81 * kotlin.math.cos(phase), 0.0, 9.81 * kotlin.math.sin(phase)))
            t += 10.0
        }
        val from = rs.firstIndexAtOrAfter(103.0)
        val until = rs.firstIndexAtOrAfter(903.0)
        val f = Features.extract(rs, from, until, 103.0, 903.0)

        // Reproduce the former implementation: start at `from`, then advance
        // five 10 ms grid indices at a time.
        var oldSum = 0.0
        var oldN = 0
        var i = from
        while (i + 5 < until) {
            val dot = (rs.x(i) * rs.x(i + 5) + rs.z(i) * rs.z(i + 5)) /
                (kotlin.math.hypot(rs.x(i), rs.z(i)) * kotlin.math.hypot(rs.x(i + 5), rs.z(i + 5)))
            oldSum += Math.toDegrees(kotlin.math.acos(dot.coerceIn(-1.0, 1.0)))
            oldN++
            i += 5
        }
        val oldFiveIndexStride = oldSum / oldN
        assertTrue(kotlin.math.abs(f["arc"]!! - oldFiveIndexStride) > 0.1,
            "window-local=${f["arc"]}, old 5-index=$oldFiveIndexStride")
    }

    @Test
    fun arcCountsUndefinedZeroMagnitudeAnglesAsZero() {
        val rs = Resampler()
        rs.add(Sample(0.0, 0.0, 0.0, 0.0))
        rs.add(Sample(60.0, 0.0, 0.0, 0.0))
        rs.add(Sample(110.0, 1.0, 0.0, 0.0))
        rs.add(Sample(160.0, 0.0, 1.0, 0.0))
        val f = Features.extract(rs, 0, rs.size, 10.0, 160.0)
        // 10→60ms and 60→110ms contribute 0°; 110→160ms contributes 90°.
        assertEquals(30.0, f["arc"]!!, 1e-9)
    }

    @Test
    fun arcPreservesSmallNonzeroVectors() {
        val rs = Resampler()
        rs.add(Sample(0.0, 1e-9, 0.0, 0.0))
        rs.add(Sample(100.0, 0.0, 1e-9, 0.0))
        val f = Features.extract(rs, 0, rs.size, 20.0, 70.0)
        assertEquals(Math.toDegrees(kotlin.math.atan2(0.7, 0.3) - kotlin.math.atan2(0.2, 0.8)), f["arc"]!!, 1e-9)
    }

    @Test
    fun arcGridStartsAtActualWindowBoundary() {
        val rs = Resampler()
        rs.add(Sample(0.0, 1.0, 0.0, 0.0))
        rs.add(Sample(100.0, 0.0, 1.0, 0.0))
        val f = Features.extract(rs, 0, rs.size, 13.0, 63.0)
        // Compare interpolation at the actual edges (13, 63), not grid points (10, 60).
        val expected = Math.toDegrees(kotlin.math.atan2(0.63, 0.37) - kotlin.math.atan2(0.13, 0.87))
        assertEquals(expected, f["arc"]!!, 1e-9)
    }

    @Test
    fun featuresJerkAndDiffs() {
        // Step 9.8->19.8 at raw t=1000, raw at 50 Hz (0..2000 ms).
        // The 10 ms grid transits over two points: 9.8 -> 14.8 -> 19.8.
        // maxJerk = 5/10 = 0.5; meanJerk = (5+5)/199 ~= 0.0503.
        val rs = Resampler()
        var t = 0.0
        repeat(101) {
            rs.add(Sample(t, 0.0, 0.0, if (t < 1000.0) 9.8 else 19.8))
            t += 20.0
        }
        val f = Features.extract(rs, 0, rs.size)
        assertEquals(200, rs.size)
        assertTrue(abs(f["meanJerk"]!! - 0.0503) < 0.001, "meanJerk=${f["meanJerk"]}")
        assertEquals(0.5, f["maxJerk"]!!, 1e-9)
        assertEquals(19.8, f["max"]!!, 1e-9)
        // rangeNorm = sum|dMag| / axis span = 10/10 = 1
        assertEquals(1.0, f["rangeNorm"]!!, 1e-9)
    }
    @Test
    fun gapAndInvalidSamplesAreBounded() {
        val rs = Resampler()
        rs.add(Sample(0.0, 1.0, 0.0, 0.0))
        rs.add(Sample(20.0, 1.0, 0.0, 0.0))
        rs.add(Sample(Double.NaN, 1.0, 0.0, 0.0))
        rs.add(Sample(1_000_000.0, 1.0, 0.0, 0.0))
        assertEquals(0, rs.size)
        rs.add(Sample(1_000_020.0, 1.0, 0.0, 0.0))
        assertEquals(2, rs.size)
    }

}
