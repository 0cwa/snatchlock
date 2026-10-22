package net.yanmaani.snatchlock

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

// First-run onboarding, SPEC-v1.1 §C.2; rows stay visible, granted rows
// disable + show a status chip (no disappearing buttons).
class OnboardingActivity : PermsActivityBase() {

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
        applySystemBarsInsets()
        buildStaticRows()
    }

    override fun onRowsRefreshed(allOk: Boolean) {
        // admin required: Continue disabled until granted
        continueButton.isEnabled = adminActive()
    }

    private fun onContinue() {
        if (!adminActive()) return
        getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().putBoolean("onboarded", true).apply()
        startActivity(Intent(this, ModelsActivity::class.java))
        finish()
    }
}
