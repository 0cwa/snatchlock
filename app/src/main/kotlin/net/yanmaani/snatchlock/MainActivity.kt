package net.yanmaani.snatchlock

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import net.yanmaani.snatchlock.model.ModelStore

// AOSP-Settings-style shell: toolbar + preference fragment.
open class ToolbarPrefsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_prefs)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.title = getString(titleRes())
        if (intent.getBooleanExtra(EXTRA_UP, false)) {
            supportActionBar?.setDisplayHomeAsUpEnabled(true)
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.container, createFragment())
            .commit()
    }

    protected open fun createFragment(): androidx.fragment.app.Fragment = MainFragment()
    protected open fun titleRes() = R.string.app_name

    companion object { const val EXTRA_UP = "up" }
}

class MainActivity : ToolbarPrefsActivity() {
    override fun createFragment() = MainFragment()
    override fun titleRes() = R.string.app_name
}

// Status dashboard as a preference screen (AOSP pattern: home screen is also
// preferences; the framework owns all row styling).
class MainFragment : PreferenceFragmentCompat() {

    private val store by lazy { ModelStore(requireContext()) }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.pref_main, rootKey)
    }

    override fun onStart() {
        super.onStart()
        val prefs = requireContext().getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("onboarded", false)) {
            startActivity(Intent(requireContext(), OnboardingActivity::class.java))
            requireActivity().finish()
            return
        }
        requireContext().startForegroundService(
            Intent(requireContext(), LockService::class.java))
        refresh()
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        val ctx = requireContext()
        findPreference<Preference>("main_status")?.summary = when {
            !PermChecks.hasAccel(ctx) -> ctx.getString(R.string.main_status_inactive, ctx.getString(R.string.main_no_accelerometer))
            !PermChecks.adminActive(ctx) -> ctx.getString(R.string.main_status_inactive, ctx.getString(R.string.main_status_reason_admin))
            else -> ctx.getString(R.string.main_status_active)
        }
        val warn = !PermChecks.rows(ctx).all { it.granted() }
        findPreference<Preference>("main_warning")?.isVisible = warn
        if (warn) {
            findPreference<Preference>("main_warning")?.setOnPreferenceClickListener {
                startActivity(Intent(ctx, OnboardingActivity::class.java)); true
            }
        }
        val m = try { store.load() } catch (_: Exception) { null }
        findPreference<Preference>("main_model")?.summary = m?.name ?: "—"
        findPreference<Preference>("main_model")?.setOnPreferenceClickListener {
            startActivity(Intent(ctx, ModelsActivity::class.java).putExtra(ToolbarPrefsActivity.EXTRA_UP, true)); true
        }
        findPreference<Preference>("main_lock")?.setOnPreferenceClickListener { confirmLock(); true }
        findPreference<Preference>("main_settings")?.setOnPreferenceClickListener {
            startActivity(Intent(ctx, SettingsActivity::class.java).putExtra(ToolbarPrefsActivity.EXTRA_UP, true)); true
        }
    }

    private fun confirmLock() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.main_lock_confirm_title)
            .setMessage(R.string.main_lock_confirm_body)
            .setPositiveButton(R.string.main_lock_now) { _, _ -> doTestLock() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun doTestLock() {
        if (!PermChecks.hasAccel(requireContext())) {
            // accel-less device: allowed for debugging, but warn first (§C.2)
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.main_no_accelerometer_warn_title)
                .setMessage(R.string.main_no_accelerometer_warn_body)
                .setPositiveButton(android.R.string.ok) { _, _ -> realLock() }
                .show()
            return
        }
        realLock()
    }

    private fun realLock() {
        requireContext().startForegroundService(
            Intent(requireContext(), LockService::class.java).apply { action = LockService.ACTION_TEST_LOCK })
        // failure reasons surface as a toast from the service; screen locks on success
    }
}
