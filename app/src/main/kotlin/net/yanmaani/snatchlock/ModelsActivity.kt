package net.yanmaani.snatchlock

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import net.yanmaani.snatchlock.model.ModelStore

class ModelsActivity : AppCompatActivity() {

    private lateinit var store: ModelStore
    private lateinit var listLayout: LinearLayout
    private lateinit var resetDefault: Button

    private var lastImportError = ""

    private val filePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> import(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ModelStore(this)
        val pad = (16 * resources.displayMetrics.density).toInt()
        listLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resetDefault = Button(this).apply {
            text = getString(R.string.models_reset_default)
            setOnClickListener { resetToDefault() }
        }
        val addNew = Button(this).apply {
            text = getString(R.string.models_add_new)
            setOnClickListener { filePicker.launch(arrayOf("*/*")) }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(listLayout)
            addView(addNew)
            addView(resetDefault)
        }
        setContentView(root)
        applySystemBarsInsets()
    }

    override fun onStart() {
        super.onStart(); refresh()
    }

    private fun refresh() {
        listLayout.removeAllViews()
        val selected = store.selectedSlug
        for (slug in store.listSlugs()) {
            val m = try { withSelection(slug) { store.load() } } catch (_: Exception) { null }
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            row.addView(TextView(this).apply {
                text = m?.name ?: slug
                textSize = 18f
                paint.isFakeBoldText = (slug == selected)
            })
            row.addView(TextView(this).apply {
                text = "$slug, ${m?.hash ?: "?"}" + if (slug == ModelStore.DEFAULT_SLUG) "  ·  ${getString(R.string.model_default_badge)}" else ""
                textSize = 12f
            })
            row.setOnClickListener { select(slug) }
            row.setOnLongClickListener { maybeDelete(slug, selected); true }
            listLayout.addView(row)
        }
        // per selected model: params + reset
        val m = try { store.load() } catch (_: Exception) { null }
        if (m != null && m.params.isNotEmpty()) {
            for (p in m.params) {
                val cur = store.paramsFor(m)[p.slug] ?: p.default
                listLayout.addView(TextView(this).apply {
                    text = "${p.name}: $cur\n${p.desc}"
                    textSize = 14f
                    setOnClickListener { editParam(m, p) }
                })
            }
            if (store.isNonDefaultParams(m.slug)) {
                listLayout.addView(Button(this).apply {
                    text = getString(R.string.model_params_reset)
                    setOnClickListener { 
                        AlertDialog.Builder(this@ModelsActivity)
                            .setMessage(getString(R.string.model_params_reset_confirm_unnamed, m.name))
                            .setPositiveButton(android.R.string.ok) { _, _ -> store.resetParams(m.slug); refresh() }
                            .setNegativeButton(android.R.string.cancel, null).show()
                    }
                })
            }
        } else if (m != null) {
            listLayout.addView(TextView(this).apply { text = getString(R.string.model_no_params) })
        }
        resetDefault.visibility = if (selected == ModelStore.DEFAULT_SLUG) View.GONE else View.VISIBLE
    }

    private fun withSelection(slug: String, block: () -> ModelStore.Loaded): ModelStore.Loaded {
        val prev = store.selectedSlug
        store.selectedSlug = slug
        return try { block() } finally { store.selectedSlug = prev }
    }

    private fun select(slug: String) {
        store.selectedSlug = slug
        refresh()
    }

    private fun maybeDelete(slug: String, selected: String) {
        if (slug == ModelStore.DEFAULT_SLUG) return
        if (slug == selected) {
            AlertDialog.Builder(this)
                .setMessage(getString(R.string.model_delete_hint))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setMessage(slug)
            .setPositiveButton(getString(android.R.string.ok)) { _, _ -> store.delete(slug); refresh() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun import(uri: android.net.Uri?) {
        if (uri == null) return
        val slug = try { store.import(uri) } catch (e: Exception) { lastImportError = e.message ?: ""; null }
        if (slug == null) {
            AlertDialog.Builder(this)
                .setMessage(getString(R.string.model_import_invalid_title,
                    (lastImportError.ifEmpty { "unreadable or invalid Lua" })))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        store.selectedSlug = slug
        refresh()
    }

    private fun editParam(m: ModelStore.Loaded, p: net.yanmaani.snatchlock.core.LuaEngine.ParamDecl) {
        val input = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText((store.paramsFor(m)[p.slug] ?: p.default).toString())
        }
        AlertDialog.Builder(this)
            .setTitle(p.name)
            .setMessage(p.desc)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val v = input.text.toString().toDoubleOrNull() ?: return@setPositiveButton
                store.setParam(m.slug, p.slug, v.coerceIn(p.min, p.max))
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun resetToDefault() {
        store.selectedSlug = ModelStore.DEFAULT_SLUG
        refresh()
    }
}
