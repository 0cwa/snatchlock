package net.yanmaani.snatchlock

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import net.yanmaani.snatchlock.model.ModelStore

class SettingsActivity : ToolbarPrefsActivity() {
    override fun createFragment() = SettingsFragment()
    override fun titleRes() = R.string.settings_title
}

class SettingsFragment : PreferenceFragmentCompat() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.pref_settings, rootKey)
        preferenceScreen.clearIconSpace()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val ctx = requireContext()
        val granted = PermChecks.rows(ctx).count { it.granted() }
        val total = PermChecks.rows(ctx).size
        findPreference<Preference>("settings_permissions")?.summary =
            ctx.getString(R.string.settings_permissions_count, granted, total)
        findPreference<Preference>("settings_permissions")?.setOnPreferenceClickListener {
            startActivity(Intent(ctx, OnboardingActivity::class.java).putExtra(ToolbarPrefsActivity.EXTRA_UP, true)); true
        }
        findPreference<Preference>("settings_models")?.setOnPreferenceClickListener {
            startActivity(Intent(ctx, ModelsActivity::class.java)); true
        }
        findPreference<Preference>("settings_sensor_check")?.setOnPreferenceClickListener {
            startActivity(Intent(ctx, SensorCheckActivity::class.java).putExtra(ToolbarPrefsActivity.EXTRA_UP, true)); true
        }
        findPreference<Preference>("settings_about")?.setOnPreferenceClickListener {
            AlertDialog.Builder(ctx)
                .setTitle(R.string.about_title)
                .setMessage(ctx.getString(R.string.about_body) + "\n\n" + ctx.getString(R.string.about_force_stop_note))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            true
        }
        // Detection records switch: persist to the legacy "settings"/"records"
        // prefs that LockService reads; suppress framework persistence.
        val records = findPreference<SwitchPreferenceCompat>("settings_records")
        if (records != null) {
            records.isPersistent = false
            records.isChecked = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean("records", false)
            records.setOnPreferenceChangeListener { _, newValue ->
                synchronized(DetectionRecordStore.consentLock) {
                    ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
                        .putBoolean("records", newValue == true).apply()
                }
                ctx.startForegroundService(Intent(ctx, LockService::class.java).setAction(LockService.ACTION_REARM))
                true
            }
        }
    }
}
