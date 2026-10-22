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

// Detection knobs that are not part of any model (v1.1 §D user-tunable):
// raw-acceleration trigger gate and trigger cooldown. Changes poke the
// running service to re-arm so they apply immediately.
class DetectionSettingsFragment : PreferenceFragmentCompat() {

    companion object {
        const val KEY_TRIGGER_GATE = "trigger_gate"
        const val KEY_COOLDOWN = "trigger_cooldown"
        const val DEFAULT_GATE = 29.4     // m/s^2, ~3 g
        const val DEFAULT_COOLDOWN = 1000.0 // ms
        private const val MIN_GATE = 9.9
        private const val MAX_GATE = 200.0
        private const val MIN_COOLDOWN = 100.0
        private const val MAX_COOLDOWN = 10000.0
    }

    private fun prefs() = requireContext().getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun gate() = prefs().getFloat(KEY_TRIGGER_GATE, DEFAULT_GATE.toFloat()).toDouble()
    private fun cooldown() = prefs().getFloat(KEY_COOLDOWN, DEFAULT_COOLDOWN.toFloat()).toDouble()
        private fun allDefault() =
        kotlin.math.abs(gate() - DEFAULT_GATE) < 1e-3 &&
        kotlin.math.abs(cooldown() - DEFAULT_COOLDOWN) < 1e-3

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        rebuild()
    }

    private fun rebuild() {
        val ctx = requireContext()
        val screen = preferenceManager.createPreferenceScreen(ctx)
        screen.addPreference(Preference(ctx).apply {
            key = "trigger_gate"
            title = "${ctx.getString(R.string.detection_trigger_gate)}: %.1f".format(gate())
            summary = ctx.getString(R.string.detection_trigger_gate_desc)
            isPersistent = false
            setOnPreferenceClickListener {
                numberDialog(ctx.getString(R.string.detection_trigger_gate),
                    ctx.getString(R.string.detection_trigger_gate_desc), gate()) { v ->
                    store(KEY_TRIGGER_GATE, v.coerceIn(MIN_GATE, MAX_GATE))
                }
                true
            }
        })
        screen.addPreference(Preference(ctx).apply {
            key = "trigger_cooldown"
            title = "${ctx.getString(R.string.detection_cooldown)}: %.0f".format(cooldown())
            summary = ctx.getString(R.string.detection_cooldown_desc)
            isPersistent = false
            setOnPreferenceClickListener {
                numberDialog(ctx.getString(R.string.detection_cooldown),
                    ctx.getString(R.string.detection_cooldown_desc), cooldown()) { v ->
                    store(KEY_COOLDOWN, v.coerceIn(MIN_COOLDOWN, MAX_COOLDOWN))
                }
                true
            }
        })
        if (!allDefault()) {
            screen.addPreference(Preference(ctx).apply {
                key = "detection_reset"
                title = ctx.getString(R.string.model_params_reset)
                isPersistent = false
                setOnPreferenceClickListener {
                    prefs().edit().remove(KEY_TRIGGER_GATE).remove(KEY_COOLDOWN).apply()
                    rearm()
                    rebuild()
                    true
                }
            })
        }
        preferenceScreen = screen
        screen.clearIconSpace()
    }

    private fun numberDialog(title: String, desc: String, current: Double, onOk: (Double) -> Unit) {
        val ctx = requireContext()
        val input = EditText(ctx).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText("%.1f".format(current))
        }
        AlertDialog.Builder(ctx)
            .setTitle(title)
            .setMessage(desc)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val v = input.text.toString().toDoubleOrNull() ?: return@setPositiveButton
                onOk(v)
                rearm()
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun store(key: String, v: Double) {
        prefs().edit().putFloat(key, v.toFloat()).apply()
    }

    private fun rearm() {
        requireContext().startForegroundService(
            Intent(requireContext(), LockService::class.java).apply { action = LockService.ACTION_REARM })
    }
}
