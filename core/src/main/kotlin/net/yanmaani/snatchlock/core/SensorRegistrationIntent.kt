package net.yanmaani.snatchlock.core

/** Tracks sensor registration requests independently of pending verdict sessions. */
class SensorRegistrationIntent {
    private var generation = 0L
    private var wanted = false

    @Synchronized
    fun requestArm(): Long {
        wanted = true
        return ++generation
    }

    @Synchronized
    fun requestDisarm(): Long {
        wanted = false
        return ++generation
    }

    @Synchronized
    fun mayRegister(request: Long): Boolean = wanted && generation == request

}
