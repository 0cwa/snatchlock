package net.yanmaani.snatchlock

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.preference.Preference

class OnboardingActivity : ToolbarPrefsActivity() {
    override fun createFragment() = OnboardingFragment()
    override fun titleRes() = R.string.onboarding_title
}

// First-run onboarding (§C.2): permission rows as preferences; admin is
// required, so Continue stays disabled until it is granted.
class OnboardingFragment : PermsFragmentBase() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.pref_onboarding, rootKey)
        refreshRows()
    }

    override fun onResume() {
        super.onResume()
        refreshRows()
    }

    override fun onRowsRefreshed(allOk: Boolean) {
        val ctx = requireContext()
        val cont = findPreference<Preference>("onboarding_continue")
        cont?.isEnabled = PermChecks.adminActive(ctx)
        cont?.setOnPreferenceClickListener {
            if (!PermChecks.adminActive(ctx)) return@setOnPreferenceClickListener true
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putBoolean("onboarded", true).apply()
            startActivity(Intent(ctx, ModelsActivity::class.java).putExtra(ModelsActivity.EXTRA_FLOW_ONBOARDING, true))
            requireActivity().finish()
            true
        }
    }
}
