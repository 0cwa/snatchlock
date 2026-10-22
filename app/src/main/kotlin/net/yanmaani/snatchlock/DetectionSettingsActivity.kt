package net.yanmaani.snatchlock

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen

class DetectionSettingsActivity : ToolbarPrefsActivity() {
    override fun createFragment() = DetectionSettingsFragment()
    override fun titleRes() = R.string.detection_settings_title
}

// Detection knobs that are not part of any model (v1.1 §D user-tunable).
// Currently: the raw-acceleration trigger gate.
class DetectionSettingsFragment : SnatchLockPrefsFragment() {

    companion object {
        const val KEY_TRIGGER_GATE = "trigger_gate"
        const val DEFAULT_GATE = 29.4 // m/s^2, ~3 g
        private const val MIN_GATE = 9.9   // just above gravity: at rest never triggers
        private const val MAX_GATE = 200.0
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        rebuild()
    }

    private fun gate(ctx: Context): Double =
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getFloat(KEY_TRIGGER_GATE, DEFAULT_GATE.toFloat()).toDouble()

    private fun rebuild() {
        val ctx = requireContext()
        val screen = preferenceManager.createPreferenceScreen(ctx)
        screen.addPreference(Preference(ctx).apply {
            key = "trigger_gate"
            title = "${ctx.getString(R.string.detection_trigger_gate)}: %.1f".format(gate(ctx))
            summary = ctx.getString(R.string.detection_trigger_gate_desc)
            isPersistent = false
            setOnPreferenceClickListener { editGate(); true }
        })
        preferenceScreen = screen
        screen.clearIconSpace()
    }

    private fun editGate() {
        val ctx = requireContext()
        val input = EditText(ctx).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(gate(ctx).toString())
        }
        AlertDialog.Builder(ctx)
            .setTitle(R.string.detection_trigger_gate)
            .setMessage(R.string.detection_trigger_gate_desc)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val v = input.text.toString().toDoubleOrNull() ?: return@setPositiveButton
                ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
                    .putFloat(KEY_TRIGGER_GATE, v.coerceIn(MIN_GATE, MAX_GATE).toFloat()).apply()
                // apply on the running detector without waiting for the next unlock
                ctx.startForegroundService(
                    Intent(ctx, LockService::class.java).apply { action = LockService.ACTION_REARM })
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
