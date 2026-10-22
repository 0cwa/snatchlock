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
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import net.yanmaani.snatchlock.receivers.AdminReceiver

// Central permission state checks, shared by onboarding rows and settings
// summaries (AOSP pattern: one source of truth for row state).
object PermChecks {
    fun notifGranted(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun adminActive(ctx: Context) =
        (ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager)
            .isAdminActive(ComponentName(ctx, AdminReceiver::class.java))

    fun batteryGranted(ctx: Context) =
        (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .isIgnoringBatteryOptimizations(ctx.packageName)

    fun alarmsGranted(ctx: Context) =
        if (Build.VERSION.SDK_INT >= 31)
            (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
        else true

    fun hasAccel(ctx: Context) =
        (ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager)
            .getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null

    fun rows(ctx: Context) = listOf(
        PermRow(
            "row_notifications", ctx.getString(R.string.settings_notifications),
            ctx.getString(R.string.onboarding_permissions_rationale_notifications),
            { notifGranted(ctx) }) { it.launchNotif() },
        PermRow(
            "row_admin", ctx.getString(R.string.settings_admin),
            ctx.getString(R.string.onboarding_permissions_rationale_admin),
            { adminActive(ctx) }) { it.requestAdmin() },
        PermRow(
            "row_battery", ctx.getString(R.string.settings_battery),
            ctx.getString(R.string.onboarding_permissions_rationale_restrictions),
            { batteryGranted(ctx) }) { it.launchBattery() },
        PermRow(
            "row_alarms", ctx.getString(R.string.settings_alarms),
            ctx.getString(R.string.onboarding_permissions_rationale_restrictions),
            { alarmsGranted(ctx) }) { it.launchAlarms() },
    )

    fun allGranted(ctx: Context) = rows(ctx).all { it.granted() }
    fun missingCount(ctx: Context) = rows(ctx).count { !it.granted() }
}

class PermRow(
    val key: String,
    val title: String,
    val rationale: String,
    val granted: () -> Boolean,
    val action: (PermsFragmentBase) -> Unit,
)

// Onboarding permission rows as switches (AOSP pattern: toggles start off
// and flick on when the flow succeeds; granted rows stay on and inactive).
abstract class PermsFragmentBase : PreferenceFragmentCompat() {

    interface Host {
        fun launchNotif()
        fun requestAdmin()
        fun launchBattery()
        fun launchAlarms()
    }

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshRows() }
    private val adminIntent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refreshRows() }
    private val batteryIntent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refreshRows() }
    private val alarmIntent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refreshRows() }

    fun launchNotif() { notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
    fun requestAdmin() {
        val ctx = requireContext()
        if (Build.VERSION.SDK_INT < 34) {
            adminIntent.launch(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(ctx, AdminReceiver::class.java))
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, ctx.getString(R.string.onboarding_permissions_rationale_admin))
            })
        } else {
            // SDK 34+: the admin dialog is a no-op for targetSdk>=34 apps; send
            // the user to Security settings where they enable it by hand.
            android.widget.Toast.makeText(ctx, R.string.admin_enable_hint, android.widget.Toast.LENGTH_LONG).show()
            adminIntent.launch(Intent(Settings.ACTION_SECURITY_SETTINGS))
        }
    }
    fun launchBattery() {
        batteryIntent.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${requireContext().packageName}")))
    }
    fun launchAlarms() {
        alarmIntent.launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${requireContext().packageName}")))
    }

    protected fun refreshRows() {
        val ctx = requireContext()
        for (row in PermChecks.rows(ctx)) {
            val p = findPreference<SwitchPreferenceCompat>(row.key) ?: continue
            val ok = row.granted()
            p.isPersistent = false
            p.isChecked = ok
            p.isEnabled = !ok // granted rows tick on and stay put
            p.summary = row.rationale
            // Flicking launches the grant flow; the switch only turns on when
            // the state is actually granted (refreshed on resume).
            p.setOnPreferenceChangeListener { _, _ -> row.action(this); false }
        }
        val status = findPreference<Preference>("onboarding_status")
        if (status != null) {
            status.summary = when {
                !PermChecks.hasAccel(ctx) -> ctx.getString(R.string.main_no_accelerometer)
                PermChecks.allGranted(ctx) -> ctx.getString(R.string.perms_all_granted)
                else -> ctx.getString(R.string.perms_missing_some)
            }
        }
        onRowsRefreshed(PermChecks.allGranted(ctx))
    }

    protected open fun onRowsRefreshed(allOk: Boolean) {}
}
