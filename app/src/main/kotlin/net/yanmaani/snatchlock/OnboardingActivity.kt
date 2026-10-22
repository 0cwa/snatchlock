package net.yanmaani.snatchlock

import android.Manifest
import android.app.AlarmManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import net.yanmaani.snatchlock.receivers.AdminReceiver

// First-run onboarding, SPEC-v1.1 §C.2: one permissions screen listing every
// row with rationale; admin required (Continue disabled), others skippable.
// Step 2 (model) reuses ModelsActivity; step 3 lands on MainActivity.
class OnboardingActivity : AppCompatActivity() {

    private lateinit var continueButton: Button
    private lateinit var statusView: TextView
    private lateinit var rowsLayout: LinearLayout

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    private val adminIntent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    private val batteryIntent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    private val alarmIntent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        statusView = TextView(this)
        rowsLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        continueButton = Button(this).apply {
            text = getString(R.string.onboarding_continue)
            setOnClickListener { onContinue() }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(TextView(this@OnboardingActivity).apply {
                text = getString(R.string.onboarding_title)
                textSize = 20f
            })
            addView(statusView)
            addView(rowsLayout)
            addView(continueButton, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = pad })
        }
        setContentView(root)
    }

    override fun onStart() {
        super.onStart(); refresh()
    }

    private fun rows(): List<Triple<String, String, () -> Unit>> {
        val out = mutableListOf<Triple<String, String, () -> Unit>>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            out.add(Triple(
                getString(R.string.settings_notifications),
                getString(R.string.onboarding_permissions_rationale_notifications)
            ) { notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) })
        }
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isAdminActive(ComponentName(this, AdminReceiver::class.java))) {
            out.add(Triple(
                getString(R.string.settings_admin),
                getString(R.string.onboarding_permissions_rationale_admin)
            ) {
                adminIntent.launch(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(this@OnboardingActivity, AdminReceiver::class.java))
                    putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.onboarding_permissions_rationale_admin))
                })
            })
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            out.add(Triple(
                getString(R.string.settings_battery),
                getString(R.string.onboarding_permissions_rationale_restrictions)
            ) {
                batteryIntent.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            })
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!am.canScheduleExactAlarms()) {
                out.add(Triple(
                    getString(R.string.settings_alarms),
                    getString(R.string.onboarding_permissions_rationale_restrictions)
                ) {
                    alarmIntent.launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                })
            }
        }
        return out
    }

    private fun adminOk() =
        (getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager)
            .isAdminActive(ComponentName(this, AdminReceiver::class.java))

    private fun refresh() {
        val missing = rows()
        rowsLayout.removeAllViews()
        for ((title, rationale, action) in missing) {
            rowsLayout.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 8, 0, 8)
                addView(Button(this@OnboardingActivity).apply {
                    text = title
                    setOnClickListener { action() }
                })
                addView(TextView(this@OnboardingActivity).apply { text = rationale; textSize = 12f })
            })
        }
        val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val hasAccel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
        statusView.text = if (hasAccel) "" else getString(R.string.main_no_accelerometer)
        statusView.setTextColor(0xFFCC0000.toInt())
        // admin required: Continue disabled until granted; skip path for others
        continueButton.isEnabled = adminOk()
    }

    private fun onContinue() {
        if (!adminOk()) return
        // "done" marker; next launch skips onboarding
        getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().putBoolean("onboarded", true).apply()
        // step 2: model selection
        startActivity(Intent(this, ModelsActivity::class.java))
        finish()
    }
}
