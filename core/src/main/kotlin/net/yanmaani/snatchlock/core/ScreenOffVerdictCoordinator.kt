package net.yanmaani.snatchlock.core

/** Coordinates pending screen-off pipeline work with the service's final lock gate. */
class ScreenOffVerdictCoordinator {
    private val gate = VerdictLockGate()

    @Synchronized
    fun startSession(): Long = gate.startSession()

    /** Invalidate verdicts immediately when disarming, except for screen-off's pending verdict. */
    @Synchronized
    fun requestDisarm(preservePending: Boolean) {
        if (!preservePending) gate.cancelSession()
    }

    /** Called on the detector thread after the service has stopped sensor delivery. */
    fun finishDisarm(pipeline: Pipeline?, preservePending: Boolean): Boolean =
        pipeline?.onDisarm(preservePending) ?: true

    @Synchronized
    fun isCurrent(session: Long): Boolean = gate.isCurrent(session)

    @Synchronized
    fun shouldIntervene(
        session: Long,
        accepted: Boolean,
        adminActive: Boolean,
        deviceSecure: Boolean,
        deviceLocked: Boolean,
    ): Boolean = gate.shouldIntervene(session, accepted, adminActive, deviceSecure, deviceLocked)
}
