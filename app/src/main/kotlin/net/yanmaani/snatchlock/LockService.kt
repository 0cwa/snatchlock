package net.yanmaani.snatchlock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.app.admin.DevicePolicyManager
import net.yanmaani.snatchlock.receivers.AdminReceiver
import android.content.ComponentName
import android.util.Log
import net.yanmaani.snatchlock.core.Pipeline
import net.yanmaani.snatchlock.core.Sample
import net.yanmaani.snatchlock.core.SensorRegistrationIntent
import net.yanmaani.snatchlock.core.ScreenOffVerdictCoordinator
import net.yanmaani.snatchlock.model.ModelStore

class LockService : Service() {

    companion object {
        const val TAG = "SnatchLock"
        const val NOTIF_ID = 1
        const val CHANNEL_STATUS = "status"
        const val CHANNEL_ALERT = "alert"
        const val ACTION_TEST_LOCK = "net.yanmaani.snatchlock.TEST_LOCK"
        const val ACTION_STATUS = "net.yanmaani.snatchlock.STATUS"
        const val ACTION_REARM = "net.yanmaani.snatchlock.REARM"

        // Live diagnostics for the sensor-check screen (same process).
        data class DetectorStatus(val armed: Boolean, val message: String?)
        @Volatile var detectorStatus = DetectorStatus(false, null)
            private set
        // Capture runs only while the sensor-check screen is in the foreground.
        @Volatile var debugCapture: Boolean = false
        private val debugBuf = ArrayDeque<String>()
        fun debugSnapshot(): List<String> = synchronized(debugBuf) { debugBuf.toList() }
        fun debugClear() = synchronized(debugBuf) { debugBuf.clear() }
        private fun pushDebug(s: String) {
            synchronized(debugBuf) {
                if (!debugCapture) return
                debugBuf.addLast(s)
                while (debugBuf.size > 14) debugBuf.removeFirst()
            }
        }
        const val SAMPLING_PERIOD_US = 20_000 // 50 Hz [CR]
        const val MAX_REPORT_LATENCY_US = 1_000_000 // 1 s batching [CR]
    }

    private lateinit var sensorManager: SensorManager
    private lateinit var dpm: DevicePolicyManager
    private lateinit var store: ModelStore
    private lateinit var adminComponent: android.content.ComponentName

    private lateinit var detectorThread: HandlerThread
    private lateinit var detectorHandler: Handler
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionLock = Any()
    private val verdictCoordinator = ScreenOffVerdictCoordinator()
    private val registrationIntent = SensorRegistrationIntent()
    // Accessed only on the detector thread.
    private var registeredRequest: Long? = null
    @Volatile private var sampleCount = 0L
    private var rateWindowStart = 0L
    @Volatile private var pipeline: Pipeline? = null
    private var recordStore: DetectionRecordStore? = null
    @Volatile private var logEnabled = false

    // Detection records doubles as the log switch: off = nothing written to
    // the system log.
    private fun log(msg: String) { if (getSharedPreferences("settings", MODE_PRIVATE).getBoolean("records", false)) Log.i(TAG, msg) }
    private fun logErr(msg: String, e: Exception? = null) { if (getSharedPreferences("settings", MODE_PRIVATE).getBoolean("records", false)) Log.e(TAG, msg, e) }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> disarm(preservePending = true)
                Intent.ACTION_SCREEN_ON -> arm()
                Intent.ACTION_USER_PRESENT -> arm()
            }
        }
    }

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            // Sensor callbacks already run on the detector HandlerThread (the
            // Handler passed to registerListener), so pipeline mutation stays
            // single-writer without a hand-off queue.
            if (!detectorStatus.armed) return
            sampleCount++
            if (sampleCount % 500 == 0L) {
                val now = android.os.SystemClock.elapsedRealtime()
                val dt = (now - rateWindowStart) / 1000.0
                rateWindowStart = now
                log("alive: 500 samples in %.2fs (~%.0f Hz)".format(dt, if (dt > 0) 500.0 / dt else 0.0))
            }
            pipeline?.onSample(Sample(
                event.timestamp / 1_000_000.0,
                event.values[0].toDouble(),
                event.values[1].toDouble(),
                event.values[2].toDouble()
            ))
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        dpm = getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager
        adminComponent = ComponentName(this, AdminReceiver::class.java)
        store = ModelStore(this)
        detectorThread = HandlerThread("detector").apply { start() }
        detectorHandler = Handler(detectorThread.looper)
        logEnabled = getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("records", false)
        recordStore = DetectionRecordStore(this)
        recordExecutor.execute { recordStore?.purgeExpired() }
        startForeground(NOTIF_ID, buildNotification())
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }, RECEIVER_NOT_EXPORTED)
        // Boot/start racing the screen state: arm right away if already on.
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (pm.isInteractive) arm()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, buildNotification())
        logEnabled = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("records", false)
        if (!logEnabled) recordExecutor.execute { recordStore?.clear() }
        if (intent?.action == ACTION_REARM) {
            disarm()
            if ((getSystemService(POWER_SERVICE) as PowerManager).isInteractive) arm()
        }
        if (intent?.action == ACTION_TEST_LOCK) {
            val reason = testLock()
            if (reason != null) {
                log("test lock: $reason")
                android.widget.Toast.makeText(this, reason, android.widget.Toast.LENGTH_LONG).show()
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // restart ladder, v1.0 §5 layer 2: exact alarm restart
        val am = getSystemService(ALARM_SERVICE) as android.app.AlarmManager
        val pi = android.app.PendingIntent.getForegroundService(
            this, 1, Intent(this, LockService::class.java),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_ONE_SHOT)
        val trigger = android.os.SystemClock.elapsedRealtime() + 2000
        if (android.os.Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pi)
        } else {
            am.setExactAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pi)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        disarm()
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        detectorHandler.post { recordExecutor.shutdown() }
        detectorThread.quitSafely()
        super.onDestroy()
    }

    // ---------- arm/disarm ----------

    private fun arm() {
        if (detectorStatus.armed) return
        val (session, registrationRequest) = synchronized(sessionLock) {
            verdictCoordinator.startSession() to registrationIntent.requestArm()
        }
        detectorHandler.post {
            if (!isCurrent(session) || !registrationIntent.mayRegister(registrationRequest)) return@post
            if (!getSharedPreferences("settings", MODE_PRIVATE).getBoolean("onboarded", false) ||
                !dpm.isAdminActive(adminComponent)) { publish(session, registrationRequest, false, null); return@post }
            val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (accel == null) { publish(session, registrationRequest, false, getString(R.string.notif_status_no_sensor)); return@post }
            val selected = try { store.ensureBuiltins(); store.loadSelected() } catch (e: Exception) {
                publish(session, registrationRequest, false, getString(R.string.detector_model_error)); return@post
            }
            if (!isCurrent(session) || !registrationIntent.mayRegister(registrationRequest)) return@post
            val model = selected.model
            val params = store.paramsFor(model)
            lateinit var next: Pipeline
            next = Pipeline({ f, p -> model.evaluate(f, p) }, params,
                schedule = { deadlineMs, task ->
                    val delayMs = (deadlineMs - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0.0)
                    val wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:verdict")
                    // Keep the CPU awake through the elapsedRealtime deadline callback, with
                    // a small bounded margin for Handler dispatch. The pipeline's final retry
                    // is capped at one second after its nominal deadline (§7.6).
                    wakeLock.acquire((delayMs.toLong() + 250L).coerceIn(250L, 4_500L))
                    val posted = detectorHandler.postDelayed({
                        try { if (pipeline === next) task() }
                        finally { if (wakeLock.isHeld) wakeLock.release() }
                    }, delayMs.toLong())
                    if (!posted && wakeLock.isHeld) wakeLock.release()
                }) { candidate, f, accepted, capture ->
                if (accepted) {
                    synchronized(sessionLock) {
                        val kg = getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager
                        if (verdictCoordinator.shouldIntervene(
                                session = session,
                                accepted = true,
                                adminActive = dpm.isAdminActive(adminComponent),
                                deviceSecure = kg.isDeviceSecure,
                                deviceLocked = kg.isDeviceLocked,
                            ) && pipeline === next) intervene(model)
                    }
                    if (isCurrent(session) && getSharedPreferences("settings", MODE_PRIVATE).getBoolean("records", false)) {
                        val samples = capture.toList()
                        recordExecutor.execute {
                            if (getSharedPreferences("settings", MODE_PRIVATE).getBoolean("records", false))
                                recordStore?.record(model, params, candidate, f, samples)
                        }
                    }
                }
            }.also {
                it.debugLog = { s -> log(s); pushDebug(s) }
                it.peakThreshold = getSharedPreferences("settings", MODE_PRIVATE).getFloat(
                    DetectionSettingsFragment.KEY_TRIGGER_GATE, DetectionSettingsFragment.DEFAULT_GATE.toFloat()).toDouble()
            }
            pipeline = next
            sampleCount = 0
            rateWindowStart = android.os.SystemClock.elapsedRealtime()
            val registered = sensorManager.registerListener(sensorListener, accel, SAMPLING_PERIOD_US,
                MAX_REPORT_LATENCY_US, detectorHandler)
            registeredRequest = if (registered) registrationRequest else null
            if (!isCurrent(session) || !registrationIntent.mayRegister(registrationRequest)) {
                sensorManager.unregisterListener(sensorListener)
                registeredRequest = null
                pipeline = null
                return@post
            }
            if (!registered) pipeline = null
            publish(session, registrationRequest, registered, if (registered) selected.fallbackReason?.let { getString(R.string.detector_fallback, model.name) } else getString(R.string.detector_sensor_error))
        }
    }

    private val recordExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private fun isCurrent(session: Long) = verdictCoordinator.isCurrent(session)
    private fun publish(session: Long, registrationRequest: Long, active: Boolean, reason: String?) {
        synchronized(sessionLock) {
            if (!verdictCoordinator.isCurrent(session) || !registrationIntent.mayRegister(registrationRequest)) return
            detectorStatus = DetectorStatus(active, reason)
        }
        mainHandler.post { updateNotification(); sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName)) }
    }

    private fun disarm(preservePending: Boolean = false) {
        val registrationRequest = synchronized(sessionLock) {
            verdictCoordinator.requestDisarm(preservePending)
            detectorStatus = DetectorStatus(false, null)
            registrationIntent.requestDisarm()
        }
        detectorHandler.post {
            // Remove the registration that predates this disarm. A newer
            // screen-on request may already be queued, but FIFO handler order
            // lets that request register again after cleanup.
            if (registeredRequest != null && registeredRequest!! < registrationRequest) {
                sensorManager.unregisterListener(sensorListener)
                registeredRequest = null
            }
            val cleared = verdictCoordinator.finishDisarm(pipeline, preservePending)
            if (!preservePending || cleared) pipeline = null
        }
        updateNotification()
        sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName))
    }

    // ---------- intervention (v1.0 §8) ----------

    private fun intervene(model: ModelStore.Loaded) {
        if (!dpm.isAdminActive(adminComponent)) return
        val kg = getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager
        if (!kg.isDeviceSecure || kg.isDeviceLocked) return
        try {
            val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE))
            dpm.lockNow()
            log("locked: snatch verdict accepted")
            alertNotification(model)
        } catch (e: Exception) {
            logErr("lockNow failed", e)
        }
    }

    fun testLock(): String? {
        // Returns null on success, else a user-facing failure reason.
        if (!dpm.isAdminActive(adminComponent)) return getString(R.string.test_lock_admin_missing)
        val kg = getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager
        if (!kg.isDeviceSecure) return getString(R.string.test_lock_not_secure)
        if (kg.isDeviceLocked) return getString(R.string.test_lock_already_locked)
        try {
            val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE))
            dpm.lockNow()
        } catch (e: Exception) {
            return getString(R.string.test_lock_error, e.message ?: "unknown")
        }
        return null
    }

    // ---------- notification ----------

    private fun buildNotification(): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, getString(R.string.notif_channel_status_name), NotificationManager.IMPORTANCE_MIN)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERT, getString(R.string.notif_channel_lock_name), NotificationManager.IMPORTANCE_HIGH)
        )
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val status = detectorStatus
        val text = when {
            sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) == null ->
                getString(R.string.notif_status_no_sensor)
            !dpm.isAdminActive(adminComponent) ->
                getString(R.string.notif_status_inactive, getString(R.string.main_status_reason_admin))
            status.message != null -> status.message
            else -> if (status.armed) getString(R.string.notif_status_active) else getString(R.string.notif_status_disarmed)
        }
        return Notification.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(android.R.drawable.ic_secure)
            .setContentTitle(getString(R.string.notif_status_title))
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun alertNotification(model: ModelStore.Loaded) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val n = Notification.Builder(this, CHANNEL_ALERT)
            .setSmallIcon(android.R.drawable.ic_secure)
            .setContentTitle(getString(R.string.notif_lock_title))
            .setContentText(
                getString(R.string.notif_lock_text,
                    model.name, model.slug, model.hash)
            )
            .build()
        nm.notify(2, n)
    }

    private fun updateNotification() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification())
    }
}
