package net.yanmaani.snatchlock

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import android.content.BroadcastReceiver
import android.content.IntentFilter

// AOSP-Settings-style shell: toolbar + fragment container.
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

    // Toolbar up arrow closes the screen (default impl needs a parent name).
    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    protected open fun createFragment(): Fragment = MainFragment()
    protected open fun titleRes() = R.string.app_name

    companion object { const val EXTRA_UP = "up" }
}

class MainActivity : ToolbarPrefsActivity() {
    override fun createFragment() = MainFragment()
    override fun titleRes() = R.string.app_name

    // Settings gear as top app bar trailing icon (standard M3 placement).
    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.menu_settings) {
            startActivity(Intent(this, SettingsActivity::class.java).putExtra(EXTRA_UP, true))
            return true
        }
        return super.onOptionsItemSelected(item)
    }
}

// Main screen, App-info pattern: status hero as plain text, one big action
// button. Model name is read-only; Models lives inside Settings.
class MainFragment : Fragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?
    ): View = inflater.inflate(R.layout.fragment_main, container, false)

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
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { refresh() }
    }
    override fun onResume() {
        super.onResume()
        requireContext().registerReceiver(statusReceiver, IntentFilter(LockService.ACTION_STATUS), Context.RECEIVER_NOT_EXPORTED)
        refresh()
    }
    override fun onPause() { requireContext().unregisterReceiver(statusReceiver); super.onPause() }

    private fun refresh() {
        val v = view ?: return
        val ctx = requireContext()
        val status = LockService.detectorStatus
        v.findViewById<TextView>(R.id.main_hero_title).text = getString(
            if (status.armed && PermChecks.adminActive(ctx))
                R.string.main_hero_protected else R.string.main_hero_inactive)
        v.findViewById<TextView>(R.id.main_hero_sub).text = when {
            !PermChecks.hasAccel(ctx) -> ctx.getString(R.string.main_no_accelerometer)
            !PermChecks.adminActive(ctx) -> ctx.getString(R.string.main_status_reason_admin)
            status.message != null -> status.message
            status.armed -> ctx.getString(R.string.notif_status_active)
            else -> ctx.getString(R.string.detector_inactive)
        }
        val warn = !PermChecks.rows(ctx).all { it.granted() }
        val w = v.findViewById<TextView>(R.id.main_warning)
        w.isVisible = warn
        // missing device admin kills the core function; other perms only risk
        // silent disarming
        w.text = getString(
            if (!PermChecks.adminActive(ctx)) R.string.main_warning_admin
            else R.string.main_warning_permissions)
        if (warn) w.setOnClickListener {
            startActivity(Intent(ctx, OnboardingActivity::class.java))
        }
        v.findViewById<View>(R.id.main_lock).setOnClickListener { confirmLock() }
    }

    private fun confirmLock() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.main_lock_confirm_title)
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
