package net.yanmaani.snatchlock

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import net.yanmaani.snatchlock.core.LuaEngine
import net.yanmaani.snatchlock.model.ModelStore

class ModelsActivity : ToolbarPrefsActivity() {
    override fun createFragment() = ModelsFragment()
    override fun titleRes() = R.string.models_title
}

// Model management as a dynamically-built preference screen: one row per
// model (tap = select, long-press = delete), declared params as editable
// rows for the selected model, plus add/reset/done actions.
class ModelsFragment : PreferenceFragmentCompat() {

    private val store by lazy { ModelStore(requireContext()) }
    private var lastImportError = ""

    private val filePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> import(uri) }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        rebuild()
    }

    override fun onResume() {
        super.onResume()
        rebuild()
    }

    private fun rebuild() {
        val ctx = requireContext()
        val screen = preferenceManager.createPreferenceScreen(ctx)
        val selected = store.selectedSlug

        val models = PreferenceCategory(ctx)
        models.title = ctx.getString(R.string.models_title)
        screen.addPreference(models)
        for (slug in store.listSlugs()) {
            val m = try { withSelection(slug) { store.load() } } catch (_: Exception) { null }
            val p = Preference(ctx).apply {
                key = "model_$slug"
                title = m?.name ?: slug
                summary = "$slug, ${m?.hash ?: "?"}" +
                    if (slug == ModelStore.DEFAULT_SLUG) "  ·  ${ctx.getString(R.string.model_default_badge)}" else ""
                isPersistent = false
                setOnPreferenceClickListener { select(slug); true }
            }
            models.addPreference(p)
        }

        // Selected model's parameters as editable rows.
        val m = try { store.load() } catch (_: Exception) { null }
        if (m != null) {
            if (m.params.isEmpty()) {
                val none = Preference(ctx).apply {
                    key = "no_params"
                    title = ctx.getString(R.string.model_no_params)
                    isEnabled = false
                    isPersistent = false
                }
                models.addPreference(none)
            } else {
                val params = PreferenceCategory(ctx)
                params.title = m.name
                screen.addPreference(params)
                for (p in m.params) {
                    val cur = store.paramsFor(m)[p.slug] ?: p.default
                    params.addPreference(Preference(ctx).apply {
                        key = "param_${p.slug}"
                        title = "${p.name}: $cur"
                        summary = p.desc
                        isPersistent = false
                        setOnPreferenceClickListener { editParam(m, p); true }
                    })
                }
                if (store.isNonDefaultParams(m.slug)) {
                    params.addPreference(Preference(ctx).apply {
                        key = "params_reset"
                        title = ctx.getString(R.string.model_params_reset)
                        isPersistent = false
                        setOnPreferenceClickListener {
                            AlertDialog.Builder(ctx)
                                .setMessage(ctx.getString(R.string.model_params_reset_confirm_unnamed, m.name))
                                .setPositiveButton(android.R.string.ok) { _, _ ->
                                    store.resetParams(m.slug); rebuild()
                                }
                                .setNegativeButton(android.R.string.cancel, null)
                                .show()
                            true
                        }
                    })
                }
            }
        }

        if (selected != ModelStore.DEFAULT_SLUG) {
            val del = PreferenceCategory(ctx)
            del.title = ctx.getString(R.string.settings_models)
            screen.addPreference(del)
            del.addPreference(Preference(ctx).apply {
                key = "model_delete"
                title = ctx.getString(R.string.model_delete, selected)
                isPersistent = false
                setOnPreferenceClickListener { maybeDelete(selected, selected); true }
            })
        }

        val actions = PreferenceCategory(ctx)
        screen.addPreference(actions)
        actions.addPreference(Preference(ctx).apply {
            key = "models_add"
            title = ctx.getString(R.string.models_add_new)
            isPersistent = false
            setOnPreferenceClickListener { filePicker.launch(arrayOf("*/*")); true }
        })
        if (selected != ModelStore.DEFAULT_SLUG) {
            actions.addPreference(Preference(ctx).apply {
                key = "models_reset_default"
                title = ctx.getString(R.string.models_reset_default)
                isPersistent = false
                setOnPreferenceClickListener { store.selectedSlug = ModelStore.DEFAULT_SLUG; rebuild(); true }
            })
        }
        actions.addPreference(Preference(ctx).apply {
            key = "models_done"
            title = ctx.getString(R.string.models_done)
            isPersistent = false
            setOnPreferenceClickListener { requireActivity().finish(); true }
        })

        preferenceScreen = screen
    }

    private fun withSelection(slug: String, block: () -> ModelStore.Loaded): ModelStore.Loaded {
        val prev = store.selectedSlug
        store.selectedSlug = slug
        return try { block() } finally { store.selectedSlug = prev }
    }

    private fun select(slug: String) {
        store.selectedSlug = slug
        rebuild()
    }

    private fun maybeDelete(slug: String, selected: String): Boolean {
        val ctx = requireContext()
        AlertDialog.Builder(ctx)
            .setMessage(slug)
            .setPositiveButton(android.R.string.ok) { _, _ -> store.delete(slug); rebuild() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        return true
    }

    private fun import(uri: android.net.Uri?) {
        if (uri == null) return
        lastImportError = ""
        val slug = try { store.import(uri) } catch (e: Exception) { lastImportError = e.message ?: ""; null }
        if (slug == null) {
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.models_title)
                .setMessage(getString(R.string.model_import_invalid_title,
                    lastImportError.ifEmpty { getString(R.string.model_import_invalid_generic) }))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        store.selectedSlug = slug
        rebuild()
    }

    private fun editParam(m: ModelStore.Loaded, p: LuaEngine.ParamDecl) {
        val input = android.widget.EditText(requireContext()).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText((store.paramsFor(m)[p.slug] ?: p.default).toString())
        }
        AlertDialog.Builder(requireContext())
            .setTitle(p.name)
            .setMessage(p.desc)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val v = input.text.toString().toDoubleOrNull() ?: return@setPositiveButton
                store.setParam(m.slug, p.slug, v.coerceIn(p.min, p.max))
                rebuild()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
