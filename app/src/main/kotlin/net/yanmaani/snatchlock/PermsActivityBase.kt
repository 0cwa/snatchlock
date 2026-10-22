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
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import net.yanmaani.snatchlock.receivers.AdminReceiver

// Shared permission-row logic for Onboarding and Settings (§C.2/§C.3).
// Rows are STATIC: always shown, state reflected by enable/disable + status
// suffix, never added/removed.
abstract class PermsActivityBase : AppCompatActivity() {

    protected lateinit var rowsLayout: LinearLayout
    protected lateinit var continueButton: Button
    protected lateinit var statusView: TextView

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    private val adminIntent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    private val batteryIntent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    private val alarmIntent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    protected data class Row(
        val title: String,
        val rationale: String,
        val granted: () -> Boolean,
        val action: () -> Unit,
    )

    protected open fun rows(): List<Row> = listOf(
        Row(getString(R.string.settings_notifications),
            getString(R.string.onboarding_permissions_rationale_notifications),
            { ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED }) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        },
        Row(getString(R.string.settings_admin),
            getString(R.string.onboarding_permissions_rationale_admin),
            { adminActive() }) { requestAdmin() },
        Row(getString(R.string.settings_battery),
            getString(R.string.onboarding_permissions_rationale_restrictions),
            { (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName) }) {
            batteryIntent.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        },
        Row(getString(R.string.settings_alarms),
            getString(R.string.onboarding_permissions_rationale_restrictions),
        { if (Build.VERSION.SDK_INT >= 31) (getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms() else true }) {
            alarmIntent.launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
        },
    )

    protected fun adminActive() =
        (getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager)
            .isAdminActive(ComponentName(this, AdminReceiver::class.java))

    // SDK 34+: ACTION_ADD_DEVICE_ADMIN is a no-op for targetSdk>=34 apps;
    // fall back to Security settings where the user enables it by hand.
    private fun requestAdmin() {
        if (Build.VERSION.SDK_INT < 34) {
            adminIntent.launch(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(this@PermsActivityBase, AdminReceiver::class.java))
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.onboarding_permissions_rationale_admin))
            })
        } else {
            android.widget.Toast.makeText(this, R.string.admin_enable_hint, android.widget.Toast.LENGTH_LONG).show()
            adminIntent.launch(Intent(Settings.ACTION_SECURITY_SETTINGS))
        }
    }

    protected fun buildStaticRows() {
        rowsLayout.removeAllViews()
        for (r in rows()) {
            val b = Button(this).apply {
                text = r.title
                setOnClickListener { r.action() }
                tag = r.title
            }
            rowsLayout.addView(b)
            rowsLayout.addView(TextView(this).apply {
                text = r.rationale
                textSize = 12f
            })
        }
        refresh()
    }

    protected fun refresh() {
        if (!this::rowsLayout.isInitialized) return
        for (row in rows()) {
            val b = findRowButton(row.title) ?: continue
            val ok = row.granted()
            b.isEnabled = !ok
            b.text = if (ok) "${row.title} — ${getString(R.string.chip_granted)}" else row.title
        }
        val allOk = rows().all { it.granted() }
        val accel = hasAccel()
        statusView.text = when {
            !accel -> getString(R.string.main_no_accelerometer)
            allOk -> getString(R.string.perms_all_granted)
            else -> getString(R.string.perms_missing_some)
        }
        statusView.setTextColor(if (!accel) 0xFFCC0000.toInt() else 0xFF888888.toInt())
        onRowsRefreshed(allOk)
    }

    private fun findRowButton(title: String): Button? {
        for (i in 0 until rowsLayout.childCount) {
            val c = rowsLayout.getChildAt(i)
            if (c is Button && c.tag == title) return c
        }
        return null
    }

    protected fun hasAccel() =
        (getSystemService(Context.SENSOR_SERVICE) as SensorManager)
            .getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null

    protected open fun onRowsRefreshed(allOk: Boolean) {}
}
