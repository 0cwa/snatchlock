package net.yanmaani.snatchlock.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScreenOffCoordinationTest {
    @Test
    fun screenOffRejectsAnArmedTriggerAndClearsBufferedSamples() {
        val verdicts = mutableListOf<Boolean>()
        val pipeline = Pipeline(Model { _, _ -> true }) { _, _, accepted, _ ->
            verdicts += accepted
        }

        var t = 0.0
        while (t <= 3000.0) {
            pipeline.onSample(Sample(t, 0.0, 0.0, 9.8))
            t += 20.0
        }
        pipeline.onSample(Sample(t, 35.0, 0.0, 0.0)) // armed, still waiting for scan samples

        val cleared = pipeline.onDisarm(preservePending = true)

        assertEquals(listOf(false), verdicts, "screen-off must reject a trigger whose scan window is incomplete")
        assertTrue(cleared, "screen-off must leave no buffered or pending detector data")
        assertEquals(0, pipeline.raw.size)
    }

    @Test
    fun screenOffCompletesPendingPositiveVerdictThroughLockGate() {
        val harness = Harness()
        harness.feedThroughPostTail()

        assertTrue(!harness.screenOff(), "service screen-off coordination must preserve the pending evaluation")
        harness.runPending()

        assertEquals(listOf(true), harness.verdicts)
        assertEquals(1, harness.lockRequests, "an eligible positive verdict from the preserved session may lock")
        assertEquals(0, harness.pipeline.raw.size, "screen-off completion must clear buffered samples")
        assertEquals(0, harness.pipeline.res.size)
    }

    @Test
    fun rearmCancelsPendingPositiveVerdictAtLockGate() {
        val harness = Harness()
        harness.feedThroughPostTail()
        harness.screenOff()
        harness.rearm()

        harness.runPending()

        assertEquals(listOf(true), harness.verdicts, "the pending detector result is still positive")
        assertEquals(0, harness.lockRequests, "a result from the canceled session must not reach the lock action")
    }

    @Test
    fun lockGateRequiresAdminSecureUnlockedDevice() {
        val gate = VerdictLockGate()
        val session = gate.startSession()

        assertFalse(gate.shouldIntervene(session, accepted = false, adminActive = true, deviceSecure = true, deviceLocked = false))
        assertFalse(gate.shouldIntervene(session, accepted = true, adminActive = false, deviceSecure = true, deviceLocked = false))
        assertFalse(gate.shouldIntervene(session, accepted = true, adminActive = true, deviceSecure = false, deviceLocked = false))
        assertFalse(gate.shouldIntervene(session, accepted = true, adminActive = true, deviceSecure = true, deviceLocked = true))
    }

    @Test
    fun missingPostTailAtDeadlineRejectsWithoutEvaluatingModel() {
        val tasks = ArrayDeque<() -> Unit>()
        val verdicts = mutableListOf<Boolean>()
        var modelCalls = 0
        val pipeline = Pipeline(
            Model { _, _ -> modelCalls++; true },
            schedule = { _, task -> tasks.addLast(task) },
        ) { _, _, accepted, _ -> verdicts += accepted }

        var t = 0.0
        while (t <= 3000.0) {
            pipeline.onSample(Sample(t, 0.0, 0.0, 9.8))
            t += 20.0
        }
        pipeline.onSample(Sample(t, 35.0, 0.0, 0.0))
        pipeline.peakThreshold = 1000.0
        t += 20.0
        while (t <= 4020.0) {
            val a = 2.0 * Math.PI * 7.0 * (t - 3020.0) / 1000.0
            pipeline.onSample(Sample(t, 35.0 * kotlin.math.cos(a), 25.0 * kotlin.math.sin(a), 25.0))
            t += 20.0
        }

        pipeline.onDisarm(preservePending = true)
        while (tasks.isNotEmpty()) tasks.removeFirst().invoke()

        assertEquals(listOf(false), verdicts, "an incomplete POST window is a reject")
        assertEquals(0, modelCalls, "the model must not see an incomplete POST window")
        assertEquals(0, pipeline.raw.size, "the timed out screen-off pipeline must clear its raw buffer")
        assertEquals(0, pipeline.res.size)
    }

    private class Harness {
        private val coordinator = ScreenOffVerdictCoordinator()
        private val session = coordinator.startSession()
        private val tasks = ArrayDeque<() -> Unit>()
        val verdicts = mutableListOf<Boolean>()
        var lockRequests = 0
        val pipeline = Pipeline(
            Model { _, _ -> true },
            schedule = { _, task -> tasks.addLast(task) },
        ) { _, _, accepted, _ ->
            verdicts += accepted
            if (coordinator.shouldIntervene(
                    session = session,
                    accepted = accepted,
                    adminActive = true,
                    deviceSecure = true,
                    deviceLocked = false,
                )) lockRequests++
        }

        fun feedThroughPostTail() {
            var t = 0.0
            while (t <= 3000.0) {
                pipeline.onSample(Sample(t, 0.0, 0.0, 9.8))
                t += 20.0
            }
            val trigger = Sample(t, 35.0, 0.0, 0.0)
            pipeline.onSample(trigger)
            pipeline.peakThreshold = 1000.0
            t += 20.0
            while (t <= 5020.0) {
                val a = 2.0 * Math.PI * 7.0 * (t - 3020.0) / 1000.0
                pipeline.onSample(Sample(t, 35.0 * kotlin.math.cos(a), 25.0 * kotlin.math.sin(a), 25.0))
                t += 20.0
            }
        }

        // These are the same two calls LockService makes on ACTION_SCREEN_OFF:
        // invalidate the service session only for a non-preserving disarm, then
        // finish pipeline disarm on the detector thread.
        fun screenOff(): Boolean {
            coordinator.requestDisarm(preservePending = true)
            return coordinator.finishDisarm(pipeline, preservePending = true)
        }

        fun rearm() {
            coordinator.requestDisarm(preservePending = false)
            coordinator.startSession()
        }

        fun runPending() {
            while (tasks.isNotEmpty()) tasks.removeFirst().invoke()
        }
    }
}
