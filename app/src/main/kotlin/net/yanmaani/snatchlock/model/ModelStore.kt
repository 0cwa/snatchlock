package net.yanmaani.snatchlock.model

import android.content.Context
import net.yanmaani.snatchlock.core.LuaEngine
import net.yanmaani.snatchlock.core.LuaModelException
import java.io.File
import java.security.MessageDigest

// Per SPEC-v1.1 §D: model files live in app-private storage, built-ins are
// copied from assets on first run. Selection + per-model params in a
// SharedPreferences file.
class ModelStore(private val context: Context) {

    companion object {
        const val DEFAULT_SLUG = "google-20250206"
        private val BUILTIN_ASSETS = mapOf(
            "google-20250206" to "google_20250206.lua",
            "google-20240820" to "google_20240820.lua",
        )
        private const val PREFS = "models"
        private const val KEY_SELECTED = "selected"
        private const val KEY_PARAM_PREFIX = "param:"
        private const val KEY_CUSTOM_PREFIX = "custom:"
        private const val KEY_BUILTINS_COPIED = "builtins_copied"
    }

    private val engine = LuaEngine.create()
    private val prefs get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val dir: File get() = File(context.filesDir, "models").apply { mkdirs() }

    // ---------- file management ----------

    fun ensureBuiltins() {
        if (prefs.getBoolean(KEY_BUILTINS_COPIED, false)) return
        for ((slug, asset) in BUILTIN_ASSETS) {
            val out = fileFor(slug)
            if (!out.exists()) {
                context.assets.open(asset).use { i ->
                    out.outputStream().use { o -> i.copyTo(o) }
                }
            }
        }
        prefs.edit().putBoolean(KEY_BUILTINS_COPIED, true).apply()
    }

    // SAF import: copy source into app storage, validate; returns slug or null.
    fun import(uri: android.net.Uri): String? {
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        } catch (_: Exception) {
            return null
        }
        val tmp = File.createTempFile("import", ".lua", context.cacheDir)
        try {
            tmp.writeBytes(bytes)
            return store(tmp)
        } catch (e: LuaModelException) {
            throw e // conflict/validation reasons reach the UI
        } catch (_: Exception) {
            return null
        } finally {
            tmp.delete()
        }
    }

    // Internal: validate + store a file. Throws with the validation reason.
    @Throws(LuaModelException::class)
    fun store(file: File): String {
        val loaded = engine.load(file.readText(), "import")
        engine.smokeEvaluation(loaded) // never fatal; see engine doc
        val dest = File(dir, "${loaded.slug}.lua")
        if (dest.exists() && dest.canonicalFile != file.canonicalFile) {
            throw LuaModelException("slug already in use: ${loaded.slug}")
        }
        file.copyTo(dest, overwrite = false)
        return loaded.slug
    }

    fun fileFor(slug: String): File = File(dir, "$slug.lua")

    fun listSlugs(): List<String> {
        ensureBuiltins()
        return dir.listFiles { f -> f.name.endsWith(".lua") }
            ?.map { it.name.removeSuffix(".lua") }
            ?.sorted()
            ?: emptyList()
    }

    fun delete(slug: String) {
        if (isBuiltin(slug)) return // built-ins undeletable
        fileFor(slug).delete()
        prefs.edit().apply {
            for (k in prefs.all.keys.filter { it.startsWith("$KEY_PARAM_PREFIX$slug.") }) remove(k)
            remove("$KEY_CUSTOM_PREFIX$slug")
            if (selectedSlug == slug) remove(KEY_SELECTED)
        }.apply()
    }

    fun isBuiltin(slug: String) = slug in BUILTIN_ASSETS.keys

    // ---------- selection ----------

    var selectedSlug: String
        get() = prefs.getString(KEY_SELECTED, null) ?: DEFAULT_SLUG
        set(v) = prefs.edit().putString(KEY_SELECTED, v).apply()

    // ---------- metadata + evaluation ----------

    data class Loaded(
        val slug: String,
        val name: String,
        val params: List<LuaEngine.ParamDecl>,
        val hash: String, // first 8 hex of SHA-256 of file bytes
        private val loaded: LuaEngine.Loaded,
    ) {
        fun evaluate(features: Map<String, Double>, params: Map<String, Double>) =
            loaded.evaluate(features, params)
    }

    class InvalidModel(reason: String) : Exception(reason)

    @Throws(InvalidModel::class)
    fun load(t: net.yanmaani.snatchlock.core.LuaEngine = engine): Loaded {
        ensureBuiltins()
        val slug = selectedSlug
        val f = fileFor(slug)
        if (!f.exists()) {
            if (slug != DEFAULT_SLUG) {
                selectedSlug = DEFAULT_SLUG // custom model file vanished
                return load()               // single retry; default must exist
            }
            throw InvalidModel("default model file missing") // broken install
        }
        val bytes = f.readBytes()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
            .take(4).joinToString("") { "%02x".format(it) }
        val src = bytes.decodeToString()
        val model = try {
            engine.load(src, slug)
        } catch (e: LuaModelException) {
            throw InvalidModel(e.message ?: "validation failed")
        } catch (e: Exception) {
            throw InvalidModel("Lua parse/execution error: ${e.message?.take(120)}")
        }
        return Loaded(model.slug, model.name, model.params, hash, model)
    }

    // Per-model parameter storage: declared defaults overridden by saved values.
    fun paramsFor(m: Loaded): Map<String, Double> {
        val out = HashMap<String, Double>()
        for (p in m.params) out[p.slug] = p.default
        for (k in prefs.all.keys) {
            if (!k.startsWith(KEY_PARAM_PREFIX)) continue
            val rest = k.removePrefix(KEY_PARAM_PREFIX)          // "<model>.<param>"
            val model = rest.substringBefore('.'); val param = rest.substringAfter('.')
            if (model == m.slug) {
                val v = prefs.getFloat(k, Float.NaN)
                if (!v.isNaN()) out[param] = v.toDouble()
            }
        }
        return out
    }

    fun setParam(slug: String, param: String, value: Double) {
        prefs.edit().putFloat("$KEY_PARAM_PREFIX$slug.$param", value.toFloat()).apply()
    }

    fun resetParams(slug: String) {
        prefs.edit().apply {
            for (k in prefs.all.keys.filter { it.startsWith("$KEY_PARAM_PREFIX$slug.") }) remove(k)
        }.apply()
    }

    fun isNonDefaultParams(slug: String): Boolean {
        return prefs.all.keys.any { it.startsWith("$KEY_PARAM_PREFIX$slug.") }
    }
}
