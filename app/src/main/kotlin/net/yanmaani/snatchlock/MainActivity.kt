package net.yanmaani.snatchlock

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.SensorManager
import android.hardware.Sensor
import net.yanmaani.snatchlock.receivers.AdminReceiver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import net.yanmaani.snatchlock.model.ModelStore

class MainActivity : AppCompatActivity() {

    private lateinit var store: ModelStore
    private lateinit var statusView: TextView
    private lateinit var modelView: TextView
    private lateinit var warnView: TextView
    private lateinit var lockButton: Button

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ModelStore(this)
        val pad = (16 * resources.displayMetrics.density).toInt()
        statusView = TextView(this)
        modelView = TextView(this)
        warnView = TextView(this)
        lockButton = Button(this).apply { text = getString(R.string.main_lock_now) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(statusView)
            addView(modelView)
            addView(warnView)
            addView(lockButton, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = pad })
        }
        setContentView(root)
        applySystemBarsInsets()
        warnView.setTextColor(0xFFFF8800.toInt())

        lockButton.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.main_lock_confirm_title)
                .setMessage(R.string.main_lock_confirm_body)
                .setPositiveButton(R.string.main_lock_now) { _, _ -> doTestLock() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    override fun onStart() {
        super.onStart()
        // first launch: onboarding; skip when marked done
        val prefs = getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("onboarded", false)) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }
        refresh()
        startForegroundService(Intent(this, LockService::class.java))
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(R.string.menu_settings)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        startActivity(Intent(this, SettingsActivity::class.java))
        return true
    }

    private fun status(): Triple<String, Boolean, Boolean> {
        // (status text, hasAccel, permsMissing)
        val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val hasAccel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val adminOk = dpm.isAdminActive(ComponentName(this, AdminReceiver::class.java))
        val notifOk = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryOk = pm.isIgnoringBatteryOptimizations(packageName)
        val alarmsOk = if (Build.VERSION.SDK_INT >= 31) {
            (getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager).canScheduleExactAlarms()
        } else true
        val text = when {
            !hasAccel -> getString(R.string.main_status_inactive, getString(R.string.main_no_accelerometer))
            !adminOk -> getString(R.string.main_status_inactive, getString(R.string.main_status_reason_admin))
            else -> getString(R.string.main_status_active)
        }
        val warn = !notifOk || !batteryOk || !alarmsOk
        return Triple(text, hasAccel, warn)
    }

    private fun refresh() {
        val (text, hasAccel, warn) = status()
        statusView.text = getString(R.string.main_status_prefix) + " " + text
        val m = try { store.load() } catch (_: Exception) { null }
        modelView.text = getString(R.string.main_model_prefix) + " " + (m?.name ?: "?")
        warnView.text = if (warn) getString(R.string.main_warning_permissions) else ""
        warnView.visibility = if (warn) android.view.View.VISIBLE else android.view.View.GONE
        lockButton.isEnabled = hasAccel || lockButton.isEnabled // per §C.2: clickable but warns on accel-less devices
    }

    private fun doTestLock() {
        val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        if (sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) == null) {
            AlertDialog.Builder(this)
                .setTitle(R.string.main_no_accelerometer_warn_title)
                .setMessage(R.string.main_no_accelerometer_warn_body)
                .setPositiveButton(android.R.string.ok) { _, _ -> realLock() }
                .show()
            return
        }
        realLock()
    }

    private fun realLock() {
        startForegroundService(Intent(this, LockService::class.java).apply { action = LockService.ACTION_TEST_LOCK })
        // failure reasons surface as a toast from the service; screen locks on success
    }

    companion object {
        // Launch helpers used by onboarding/settings to re-check state.
        fun start(ctx: Context) = ctx.startActivity(Intent(ctx, MainActivity::class.java))
    }
}
