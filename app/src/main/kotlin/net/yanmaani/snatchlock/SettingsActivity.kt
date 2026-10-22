package net.yanmaani.snatchlock

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog

class SettingsActivity : PermsActivityBase() {

    private lateinit var recordsStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        statusView = TextView(this)
        rowsLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val permsButton = Button(this).apply {
            text = getString(R.string.settings_setup_permissions)
            setOnClickListener {
                AlertDialog.Builder(this@SettingsActivity)
                    .setMessage(getString(R.string.onboarding_permissions_rationale_notifications))
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        startActivity(Intent(this@SettingsActivity, OnboardingActivity::class.java))
                    }
                    .show()
            }
        }
        val modelsButton = Button(this).apply {
            text = getString(R.string.settings_models)
            setOnClickListener { startActivity(Intent(this@SettingsActivity, ModelsActivity::class.java)) }
        }
        val recordsToggle = Button(this).apply {
            text = getString(R.string.records_title)
            setOnClickListener {
                val sp = getSharedPreferences("settings", Context.MODE_PRIVATE)
                sp.edit().putBoolean("records", !sp.getBoolean("records", false)).apply()
                refresh()
            }
        }
        recordsStatus = TextView(this)
        val aboutButton = Button(this).apply {
            text = getString(R.string.settings_about)
            setOnClickListener {
                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle(R.string.about_title)
                    .setMessage(getString(R.string.about_body) + "\n\n" + getString(R.string.about_force_stop_note))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(sectionLabel(getString(R.string.settings_section_setup)))
            addView(statusView)
            addView(permsButton)
            addView(rowsLayout)
            addView(sectionLabel(getString(R.string.settings_section_detection)))
            addView(modelsButton)
            addView(recordsToggle)
            addView(recordsStatus)
            addView(aboutButton)
        }
        setContentView(root)
        applySystemBarsInsets()
        buildStaticRows()
    }

    private fun sectionLabel(label: String) = TextView(this).apply {
        setText(label)
        textSize = 14f
        setPadding(0, (12 * resources.displayMetrics.density).toInt(), 0, 0)
    }

    override fun onRowsRefreshed(allOk: Boolean) {
        recordsStatus.text = getString(
            if (getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("records", false))
                R.string.records_state_on else R.string.records_state_off)
    }


}
