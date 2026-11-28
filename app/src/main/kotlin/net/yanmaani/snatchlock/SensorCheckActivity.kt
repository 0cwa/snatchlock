package net.yanmaani.snatchlock

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import kotlin.math.sqrt

class SensorCheckActivity : ToolbarPrefsActivity() {
    override fun createFragment() = SensorCheckFragment()
    override fun titleRes() = R.string.sensor_check_title
}

// Debug screen: live accelerometer values, sampled only while visible.
// Purpose: prove the sensor delivers, and show how big a yank actually is
// against the 3 g trigger gate (29.4 m/s²).
class SensorCheckFragment : Fragment() {

    private lateinit var sensorManager: SensorManager
    private val handler = Handler(Looper.getMainLooper())
    private var text: TextView? = null

    private var samples = 0L
    private var peak = 0.0
    private var last = FloatArray(3)

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            samples++
            last = e.values
            val mag = sqrt(
                e.values[0].toDouble() * e.values[0] +
                    e.values[1].toDouble() * e.values[1] +
                    e.values[2].toDouble() * e.values[2])
            if (mag > peak) peak = mag
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val ticker = object : Runnable {
        override fun run() {
            val sb = StringBuilder()
            sb.append(String.format(
                "x = %8.2f m/s²\ny = %8.2f m/s²\nz = %8.2f m/s²\n|a| = %8.2f m/s²\n\npeak since opening: %6.2f m/s² (%.1f g)\nsamples: %d",
                last[0], last[1], last[2],
                sqrt(last[0]*last[0] + last[1]*last[1] + last[2]*last[2].toDouble()).toFloat(),
                peak, peak / 9.81, samples))
            sb.append("\n\nservice: ")
                .append(if (LockService.detectorStatus.armed) "armed" else "NOT armed")
                .append("\npipeline log:\n")
            for (line in LockService.debugSnapshot()) sb.append(line).append('\n')
            text?.text = sb.toString()
            handler.postDelayed(this, 100)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?
    ): View = inflater.inflate(R.layout.fragment_sensor_check, container, false)

    override fun onViewCreated(view: View, saved: Bundle?) {
        text = view.findViewById(R.id.sensor_text)
    }

    override fun onResume() {
        super.onResume()
        LockService.debugCapture = true
        LockService.debugClear()
        sensorManager = requireContext().getSystemService(Context.SENSOR_SERVICE) as SensorManager
        samples = 0; peak = 0.0
        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (accel == null) {
            text?.text = getString(R.string.main_no_accelerometer)
            return
        }
        sensorManager.registerListener(listener, accel, LockService.SAMPLING_PERIOD_US)
        ticker.run()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
        LockService.debugCapture = false
        sensorManager.unregisterListener(listener)
    }
}
