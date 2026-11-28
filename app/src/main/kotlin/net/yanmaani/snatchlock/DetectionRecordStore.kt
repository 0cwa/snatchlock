package net.yanmaani.snatchlock

import android.content.Context
import org.json.JSONObject
import net.yanmaani.snatchlock.core.Candidate
import net.yanmaani.snatchlock.core.Sample
import net.yanmaani.snatchlock.model.ModelStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Detection records per SPEC-v1.1 §D.6: on every lock, one JSONL file with
// the capture window + feature vector + params + model identity. Keeps only
// the latest record, deletes anything older than 24 h, default OFF.
class DetectionRecordStore(private val context: Context) {

    companion object {
        val consentLock = Any()
        private val ioLock = Any()
        private const val DIR = "records"
        private const val MAX_AGE_MS = 24 * 3600 * 1000.0
        val TS_FORMAT = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US)
    }

    private val dir: File get() = File(context.filesDir, DIR).apply { mkdirs() }

    fun purgeExpired() = synchronized(ioLock) {
        val now = System.currentTimeMillis()
        for (f in dir.listFiles() ?: emptyArray()) {
            if (f.name == "record.tmp" || now - f.lastModified() >= MAX_AGE_MS) f.delete()
        }
        val record = File(dir, "record.jsonl")
        if (record.exists()) scheduleCleanup(record.lastModified() + MAX_AGE_MS.toLong())
    }

    private fun scheduleCleanup(at: Long) {
        val intent = android.content.Intent(context, RecordCleanupReceiver::class.java)
        val pending = android.app.PendingIntent.getBroadcast(context, 0, intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
        alarm.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP,
            at, pending)
    }

    fun clear() = synchronized(ioLock) {
        for (f in dir.listFiles() ?: emptyArray()) f.delete()
    }

    fun record(
        model: ModelStore.Loaded,
        params: Map<String, Double>,
        candidate: Candidate,
        features: Map<String, Double>,
        capture: List<Sample>,
    ) = synchronized(ioLock) {
        val staged = File(dir, "record.tmp")
        try {
            // purge old first
            val now = System.currentTimeMillis()
            for (f in dir.listFiles() ?: emptyArray()) {
                if (now - f.lastModified() > MAX_AGE_MS) f.delete()
            }
            val out = File(dir, "record.jsonl")
            staged.writer().use { w ->
                w.write("{\"kind\":\"meta\",\"t\":" + System.currentTimeMillis() +
                    ",\"model\":" + JSONObject.quote(model.slug + ":" + model.hash) + "}\n")
                w.write("{\"kind\":\"candidate\",\"t_peak\":" + candidate.tPeak +
                    ",\"peakMag\":" + candidate.peakMag +
                    ",\"d1\":" + candidate.maxFirstDeriv +
                    ",\"d2min\":" + candidate.minSecondDeriv +
                    ",\"d2max\":" + candidate.maxSecondDeriv + "}\n")
                for ((k, v) in params) {
                    w.write("{\"kind\":\"param\",\"k\":${JSONObject.quote(k)},\"v\":$v}\n")
                }
                for ((k, v) in features) {
                    w.write("{\"kind\":\"feature\",\"k\":${JSONObject.quote(k)},\"v\":$v}\n")
                }
                for (s in capture) {
                    w.write("{\"kind\":\"sample\",\"t\":" + s.t + ",\"x\":" + s.x + ",\"y\":" + s.y + ",\"z\":" + s.z + "}\n")
                }
            }
            synchronized(consentLock) {
                if (!context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("records", false)) return
                if (!staged.renameTo(out)) return
            }
            scheduleCleanup(out.lastModified() + MAX_AGE_MS.toLong())
            // only latest kept
            for (f in dir.listFiles() ?: emptyArray()) {
                if (f != out) f.delete()
            }

        } catch (_: Exception) {
            // Diagnostics must not interfere with protection.
        } finally {
            staged.delete()
        }
    }
}

class RecordCleanupReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        val pending = goAsync()
        Thread {
            try { DetectionRecordStore(context.applicationContext).purgeExpired() }
            finally { pending.finish() }
        }.start()
    }
}
