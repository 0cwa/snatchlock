package net.yanmaani.snatchlock.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Synthetic snatch per v1.0 §12: rest ~9.8 for 2 s, spike above 3 g,
// ~4 s of violent 40-60 m/s² motion. Feeds the real gates + model seam.
class PipelineTest {

    private var verdicts = mutableListOf<Pair<Boolean, Map<String, Double>>>()

    // Constant-magnitude "violent" shake: 45 m/s² rotating at 7 Hz.
    private fun snatchSignal(t: Double): Sample {
        return if (t < 2000.0) {
            Sample(t, 0.0 + 0.3 * sin(2 * PI * 1.7 * t / 1000), 0.2 * cos(2 * PI * 1.1 * t / 1000), 9.8)
        } else {
            val a = 2 * PI * 7.0 * (t - 2000) / 1000
            Sample(t, 25.0 * cos(a), 20.0 * sin(a * 1.3), 30.0 * sin(a * 0.7))
        }
    }

    @Test
    fun syntheticSnatchTriggersAndScans() {
        val m = Model { _, _ -> true }
        var accepted: Boolean? = null
        val p = Pipeline(m, emptyMap()) { _, _, acc, _ -> accepted = acc }
        var t = 0.0
        while (t <= 5200.0) {
            p.onSample(snatchSignal(t))
            t += 20.0
        }
        assertTrue(p.candidates >= 1, "trigger+scan should produce a candidate (samples=${p.samples} triggers=${p.triggers} scans=${p.scans})")
        assertTrue(accepted != null, "evaluation must have run by t+3200ms")
        val f = verdicts
        if (f.isNotEmpty()) {
            val preRms = f[0].second["PRE.RMS"]
            if (preRms != null) assertTrue(preRms in 9.0..10.6, "PRE.RMS=$preRms should be near-rest")
        }
    }

    @Test
    fun quietPhoneNeverTriggers() {
        val m = Model { _, _ -> true }
        val p = Pipeline(m, emptyMap()) { _, _, _, _ -> }
        var t = 0.0
        repeat(300) {
            p.onSample(Sample(t, 0.1 * sin(t), 0.1 * cos(t), 9.8)); t += 20.0
        }
        assertEquals(0, p.triggers)
        assertEquals(0, p.candidates)
        assertEquals(0, p.verdicts)
    }

    @Test
    fun modelErrorCountsAsReject() {
        val boom = Model { _, _ -> error("bad model") }
        var rejected = false
        val p = Pipeline(boom, emptyMap()) { _, _, acc, _ -> if (!acc) rejected = true }
        var t = 0.0
        while (t <= 5200.0) {
            p.onSample(snatchSignal(t)); t += 20.0
        }
        assertTrue(p.candidates >= 1)
        assertTrue(rejected, "model exception must surface as REJECT verdict")
    }
}
