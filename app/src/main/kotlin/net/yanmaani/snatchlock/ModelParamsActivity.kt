package net.yanmaani.snatchlock

import android.os.Bundle
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import net.yanmaani.snatchlock.core.LuaEngine
import net.yanmaani.snatchlock.model.ModelStore

class ModelParamsActivity : ToolbarPrefsActivity() {
    companion object { const val EXTRA_SLUG = "slug" }

    override fun createFragment(): androidx.fragment.app.Fragment {
        val slug = intent?.getStringExtra(EXTRA_SLUG) ?: ""
        return ModelParamsFragment().apply {
            arguments = Bundle().apply { putString(ModelParamsFragment.EXTRA_SLUG, slug) }
        }
    }
    override fun titleRes() = R.string.models_params_title
}

// Per-model parameter editor, one row per parameter; values persist in the
// model store.
class ModelParamsFragment : PreferenceFragmentCompat() {

    companion object { const val EXTRA_SLUG = "slug" }

    private val store by lazy { ModelStore(requireContext()) }
    private val slug get() = requireArguments().getString(EXTRA_SLUG)!!

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        rebuild()
    }

    private fun loaded(): ModelStore.Loaded {
        return store.load(slug = slug)
    }

    private fun rebuild() {
        val ctx = requireContext()
        val screen = preferenceManager.createPreferenceScreen(ctx)
        val m = try { loaded() } catch (_: Exception) { null }
        if (m == null) {
            preferenceScreen = screen
            return
        }
        val values = store.paramsFor(m)
        for (p in m.params) {
            screen.addPreference(Preference(ctx).apply {
                key = "param_${p.slug}"
                title = "${p.name}: ${values[p.slug] ?: p.default}"
                summary = p.desc
                isPersistent = false
                setOnPreferenceClickListener { editParam(m, p); true }
            })
        }
        screen.addPreference(Preference(ctx).apply {
            key = "params_reset"
            title = ctx.getString(R.string.model_params_reset)
            isEnabled = store.isNonDefaultParams(m.slug)
            isPersistent = false
            setOnPreferenceClickListener {
                AlertDialog.Builder(ctx)
                    .setMessage(ctx.getString(R.string.model_params_reset_confirm_unnamed, m.name))
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        store.resetParams(m.slug); rearm(); rebuild()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                true
            }
        })
        preferenceScreen = screen
        screen.clearIconSpace()
    }

    private fun rearm() {
        if (store.selectedSlug == slug) requireContext().startService(
            android.content.Intent(requireContext(), LockService::class.java).setAction(LockService.ACTION_REARM))
    }

    private fun editParam(m: ModelStore.Loaded, p: LuaEngine.ParamDecl) {
        val values = store.paramsFor(m)
        val input = EditText(requireContext()).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            setText((values[p.slug] ?: p.default).toString())
        }
        AlertDialog.Builder(requireContext())
            .setTitle(p.name)
            .setMessage(p.desc)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val v = input.text.toString().toDoubleOrNull() ?: return@setPositiveButton
                if (!v.isFinite()) return@setPositiveButton
                store.setParam(m.slug, p.slug, v.coerceIn(p.min, p.max))
                rearm()
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
