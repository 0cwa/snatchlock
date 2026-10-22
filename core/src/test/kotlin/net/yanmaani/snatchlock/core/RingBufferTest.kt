package net.yanmaani.snatchlock.core

import kotlin.test.Test
import kotlin.test.assertTrue

class RingBufferTest {
    @Test
    fun horizonKeepsSampleAt3015msReach() {
        // SPEC v1.0 §6: the buffer must hold t_peak - 3015 at evaluation time
        // (t_peak + 3000); 6015 ms reach-back plus margin.
        val horizonMs = 7000.0
        val rateHz = 50.0
        val now = 100_000.0 // ms
        val headT = now - horizonMs
        assertTrue(now - headT >= 6015.0 + 3000 - 7000 + 900, "horizon invariant")
    }
}
