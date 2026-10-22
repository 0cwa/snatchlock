package net.yanmaani.snatchlock

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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

class SettingsActivity : AppCompatActivity() {

    private lateinit var permsButton: Button
    private lateinit var modelsButton: Button
    private lateinit var permsStatus: TextView
    private lateinit var recordsStatus: TextView

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    private val batteryIntent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    private val adminIntent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    private val alarmIntent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        permsStatus = TextView(this)
        permsButton = Button(this).apply { text = getString(R.string.settings_setup_permissions) }
        modelsButton = Button(this).apply { text = getString(R.string.settings_models) }
        val recordsToggle = Button(this).apply {
            text = getString(R.string.records_title)
            setOnClickListener {
                val sp = getSharedPreferences("settings", Context.MODE_PRIVATE)
                sp.edit().putBoolean("records", !sp.getBoolean("records", false)).apply()
                refresh()
            }
        }
        val aboutButton = Button(this).apply { text = getString(R.string.settings_about) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(TextView(this@SettingsActivity).apply {
                text = getString(R.string.settings_section_setup)
                textSize = 14f
            })
            addView(permsStatus)
            addView(permsButton)
            addView(TextView(this@SettingsActivity).apply {
                text = getString(R.string.settings_section_detection)
                textSize = 14f
            })
            addView(modelsButton)
            addView(recordsToggle)
            addView(aboutButton)
            recordsStatus = TextView(this@SettingsActivity)
            addView(recordsStatus)
        }
        setContentView(root)

        permsButton.setOnClickListener { runPermissionFlow() }
        modelsButton.setOnClickListener { startActivity(Intent(this, ModelsActivity::class.java)) }
        aboutButton.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.about_title)
                .setMessage(getString(R.string.about_body) + "\n\n" + getString(R.string.about_force_stop_note))
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    override fun onStart() {
        super.onStart(); refresh()
    }

    private fun permState(): List<Pair<String, () -> Unit>> {
        val out = mutableListOf<Pair<String, () -> Unit>>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            out.add(Pair("notifications") {
                notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            })
        }
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (!dpm.isAdminActive(ComponentName(this, AdminReceiver::class.java))) {
            out.add(Pair("device admin") {
                adminIntent.launch(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(this@SettingsActivity, AdminReceiver::class.java))
                    putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.onboarding_permissions_rationale_admin))
                })
            })
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            out.add(Pair("battery optimization") {
                batteryIntent.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            })
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!am.canScheduleExactAlarms()) {
                out.add(Pair("exact alarms") {
                    alarmIntent.launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                })
            }
        }
        return out
    }

    private fun refresh() {
        if (this::recordsStatus.isInitialized) {
            recordsStatus.text = if (getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("records", false))
                "on" else "off"
        }
        val missing = permState()
        permsStatus.text = if (missing.isEmpty()) "" else "Missing: " + missing.joinToString(", ") { it.first }
        permsButton.isEnabled = true
    }

    // Re-runnable permission flow: walks each missing permission, then returns.
    private fun runPermissionFlow() {
        val missing = permState()
        if (missing.isEmpty()) return
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.onboarding_permissions_rationale_notifications))
            .setPositiveButton(android.R.string.ok) { _, _ -> missing.forEach { it.second() } }
            .show()
    }
}
