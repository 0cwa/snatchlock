package net.yanmaani.snatchlock

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import androidx.lifecycle.Lifecycle
import net.yanmaani.snatchlock.core.LuaEngine
import net.yanmaani.snatchlock.model.ModelStore

class ModelsActivity : ToolbarPrefsActivity() {
    companion object { const val EXTRA_FLOW_ONBOARDING = "flow_onboarding" }
    override fun createFragment() = ModelsFragment()
    override fun titleRes() = R.string.models_title
}

// Model management: radio selection (tap = select, long-press = delete,
// built-ins undeletable), Add new below the list, selected model's
// parameters in a subpage so the layout does not shift.
class ModelsFragment : PreferenceFragmentCompat() {

    private val store by lazy { ModelStore(requireContext()) }
    private val modelExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var generation = 0
    private var lifecycleGeneration = 0
    private var importCancellation: ModelStore.ImportCancellation? = null
    private var pendingImport: Pair<Int, Result<String?>>? = null
    private data class Row(val slug: String, val model: ModelStore.Loaded?)

    private val filePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> import(uri) }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
    }

    override fun onResume() {
        super.onResume()
        rebuild()
        pendingImport?.let { (request, result) ->
            pendingImport = null
            finishImport(request, result)
        }
    }

    private fun rebuild() {
        val request = ++generation
        val context = requireContext().applicationContext
        modelExecutor.execute {
            val local = ModelStore(context)
            val result = runCatching {
                val selected = local.selectedSlug
                val results = local.listSlugs().associateWith { slug -> runCatching { local.load(slug = slug) } }
                val rows = results.map { (slug, result) -> Row(slug, result.getOrNull()) }
                fun load(slug: String) = results[slug] ?: runCatching { local.load(slug = slug) }
                val effective = runCatching {
                    val chosen = load(selected)
                    chosen.fold(
                        onSuccess = { ModelStore.SelectedModel(it, null) },
                        onFailure = { error ->
                            if (selected == ModelStore.DEFAULT_SLUG) throw error
                            ModelStore.SelectedModel(load(ModelStore.DEFAULT_SLUG).getOrThrow(),
                                "Could not load $selected: ${error.message ?: "invalid model"}")
                        }
                    )
                }
                Triple(selected, rows, effective)
            }
            activity?.runOnUiThread {
                if (!isAdded || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || request != generation) return@runOnUiThread
                result.onSuccess { (selected, rows, effective) -> render(selected, rows, effective) }
                    .onFailure { Toast.makeText(requireContext(), it.message ?: "Could not load models", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun render(selected: String, rows: List<Row>, effective: Result<ModelStore.SelectedModel>) {
        val ctx = requireContext()
        val screen = preferenceManager.createPreferenceScreen(ctx)
        val models = PreferenceCategory(ctx)
        models.title = ctx.getString(R.string.models_title)
        screen.addPreference(models)
        for ((slug, m) in rows) {
            models.addPreference(RadioPreference(ctx).apply {
                key = "model_$slug"
                title = m?.name ?: slug
                summary = "$slug, ${m?.hash ?: "?"}" +
                    if (slug == ModelStore.DEFAULT_SLUG) ctx.getString(R.string.models_default_suffix) else ""
                checked = slug == selected
                setOnPreferenceClickListener { select(slug); true }
                if (!store.isBuiltin(slug)) onLongClick = { maybeDelete(slug); true }
            })
        }
        models.addPreference(Preference(ctx).apply {
            key = "models_add"
            title = ctx.getString(R.string.models_add_new)
            isPersistent = false
            setOnPreferenceClickListener { filePicker.launch(arrayOf("*/*")); true }
        })
        if (requireActivity().intent.getBooleanExtra(ModelsActivity.EXTRA_FLOW_ONBOARDING, false)) {
            // end of the onboarding flow: finish here instead of a back arrow
            screen.addPreference(Preference(ctx).apply {
                key = "models_continue"
                title = ctx.getString(R.string.onboarding_continue)
                isPersistent = false
                setOnPreferenceClickListener { requireActivity().finish(); true }
            })
        }
        screen.addPreference(Preference(ctx).apply {
            key = "models_info"
            summary = ctx.getString(R.string.onboarding_model_intro)
            isSelectable = false
            isPersistent = false
        })

        // Selected model's parameters live in a subpage (no layout shift).
        val selectedModel = effective.getOrNull()
        val failure = selectedModel?.fallbackReason ?: effective.exceptionOrNull()?.message
        if (failure != null) screen.addPreference(Preference(ctx).apply {
            title = "Model unavailable"
            summary = if (selectedModel != null) "$failure. Using ${selectedModel.model.name}." else failure
            isSelectable = false
            isPersistent = false
        })
        val m = selectedModel?.model
        if (m != null && m.params.isNotEmpty()) {
            screen.addPreference(Preference(ctx).apply {
                key = "model_params"
                title = ctx.getString(R.string.models_params_title)
                summary = m.name
                isPersistent = false
                setOnPreferenceClickListener {
                    startActivity(Intent(ctx, ModelParamsActivity::class.java)
                        .putExtra(ModelParamsActivity.EXTRA_SLUG, m.slug)
                        .putExtra(ToolbarPrefsActivity.EXTRA_UP, true))
                    true
                }
            })
        } else {
            screen.addPreference(Preference(ctx).apply {
                key = "no_params"
                title = ctx.getString(R.string.model_no_params)
                isEnabled = false
                isPersistent = false
            })
        }
        screen.addPreference(Preference(ctx).apply {
            key = "detection_settings"
            title = ctx.getString(R.string.detection_settings_title)
            isPersistent = false
            setOnPreferenceClickListener {
                startActivity(Intent(ctx, DetectionSettingsActivity::class.java)
                    .putExtra(ToolbarPrefsActivity.EXTRA_UP, true))
                true
            }
        })

        preferenceScreen = screen
        screen.clearIconSpace()
    }

    private fun select(slug: String) {
        val context = requireContext().applicationContext
        val request = ++generation
        modelExecutor.execute {
            val result = runCatching { ModelStore(context).load(slug = slug) }
            activity?.runOnUiThread {
                if (!isAdded || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || request != generation) return@runOnUiThread
                val error = result.exceptionOrNull()
                if (error != null) {
                    Toast.makeText(requireContext(), error.message ?: "Invalid model", Toast.LENGTH_LONG).show()
                } else {
                    store.selectedSlug = slug
                    requireContext().startService(Intent(requireContext(), LockService::class.java).setAction(LockService.ACTION_REARM))
                    rebuild()
                }
            }
        }
    }

    private fun maybeDelete(slug: String): Boolean {
        if (store.isBuiltin(slug)) {
            Toast.makeText(requireContext(), R.string.model_builtin_undeletable, Toast.LENGTH_SHORT).show()
            return true
        }
        AlertDialog.Builder(requireContext())
            .setMessage(getString(R.string.model_delete_confirm, slug))
            .setPositiveButton(android.R.string.ok) { _, _ -> store.delete(slug); rebuild() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        return true
    }

    private fun import(uri: android.net.Uri?) {
        if (uri == null || importThread?.isAlive == true) return
        val context = requireContext().applicationContext
        val cancellation = ModelStore.ImportCancellation()
        importCancellation = cancellation
        val request = lifecycleGeneration
        val task = Thread {
            val result = runCatching { ModelStore(context).import(uri, cancellation) }
            activity?.runOnUiThread {
                if (!isAdded || request != lifecycleGeneration) return@runOnUiThread
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) finishImport(request, result)
                else pendingImport = request to result
            }
        }
        importThread = task
        task.start()
    }

    private fun finishImport(request: Int, result: Result<String?>) {
        if (!isAdded || request != lifecycleGeneration) return
        val slug = result.getOrNull()
        if (slug == null) {
            AlertDialog.Builder(requireContext()).setTitle(R.string.model_import_invalid_title)
                .setMessage(result.exceptionOrNull()?.message ?: getString(R.string.model_import_invalid_generic))
                .setPositiveButton(android.R.string.ok, null).show()
        } else select(slug)
    }

    private var importThread: Thread? = null
    private fun cancelImport() {
        importThread?.interrupt()
        importCancellation?.let { cancellation -> Thread { runCatching { cancellation.cancel() } }.start() }
        importCancellation = null
    }
    override fun onPause() {
        generation++
        lifecycleGeneration++
        pendingImport = null
        cancelImport()
        super.onPause()
    }

    override fun onDestroy() {
        generation++
        modelExecutor.shutdownNow()
        cancelImport()
        super.onDestroy()
    }
}
