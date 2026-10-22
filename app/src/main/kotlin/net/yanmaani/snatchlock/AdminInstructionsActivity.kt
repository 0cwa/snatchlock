package net.yanmaani.snatchlock

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment

class AdminInstructionsActivity : ToolbarPrefsActivity() {
    override fun createFragment() = AdminInstructionsFragment()
    override fun titleRes() = R.string.settings_admin
}

// Step-by-step screen for enabling device admin by hand (SDK 34+ ships no
// programmatic admin dialog; Google's restrictions). Step 1's button opens
// Security & privacy.
class AdminInstructionsFragment : Fragment() {

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, saved: Bundle?
    ): View = inflater.inflate(R.layout.fragment_admin_instructions, container, false)

    override fun onViewCreated(view: View, saved: Bundle?) {
        view.findViewById<View>(R.id.admin_open).setOnClickListener {
            startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
        }
    }
}
