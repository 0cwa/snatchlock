package net.yanmaani.snatchlock.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SensorRegistrationIntentTest {
    @Test
    fun screenOffInvalidatesQueuedArmWithoutCancelingPendingVerdictSession() {
        val intent = SensorRegistrationIntent()
        val verdicts = VerdictLockGate()
        val session = verdicts.startSession()

        val queuedArm = intent.requestArm()
        intent.requestDisarm()

        assertFalse(intent.mayRegister(queuedArm), "queued screen-on arm must not register after screen-off")
        assertTrue(verdicts.isCurrent(session), "screen-off must preserve a pending verdict session")
    }

    @Test
    fun screenOnAfterQueuedCleanupRestoresRegistrationIntent() {
        val intent = SensorRegistrationIntent()
        val queuedArm = intent.requestArm()
        val screenOffCleanup = intent.requestDisarm()
        val screenOnArm = intent.requestArm()

        assertFalse(intent.mayRegister(queuedArm), "the pre-screen-off arm is stale")
        assertTrue(screenOffCleanup < screenOnArm, "screen-off cleanup precedes the newer arm request")
        assertTrue(intent.mayRegister(screenOnArm), "the latest screen-on arm may register")
    }
}
