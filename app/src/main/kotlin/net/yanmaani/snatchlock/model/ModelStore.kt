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
        const val DEFAULT_SLUG = "snatchlock-baseline"
        private val BUILTIN_ASSETS = mapOf(DEFAULT_SLUG to "snatchlock_baseline.lua")
        private val RETIRED = setOf("google-20250206", "google-20240820")
        private const val MAX_BYTES = 1024 * 1024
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
        for ((slug, asset) in BUILTIN_ASSETS) {
            val bytes = context.assets.open(asset).use { it.readBytes() }
            val out = fileFor(slug)
            if (!out.exists() || !out.readBytes().contentEquals(bytes)) {
                val tmp = File.createTempFile("builtin", ".tmp", dir)
                try {
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(out)) throw java.io.IOException("Could not install bundled model")
                } finally { tmp.delete() }
            }
        }
    }

    class ImportCancellation {
        private val signal = android.os.CancellationSignal()
        private val stream = java.util.concurrent.atomic.AtomicReference<java.io.InputStream?>()
        private val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        fun cancel() {
            cancelled.set(true)
            // Provider cancellation and stream closure must not block one another.
            Thread { runCatching { stream.getAndSet(null)?.close() } }.start()
            signal.cancel()
        }
        internal fun open(context: Context, uri: android.net.Uri): java.io.InputStream {
            val descriptor = context.contentResolver.openAssetFileDescriptor(uri, "r", signal)
                ?: throw java.io.IOException("Cannot open document")
            val input = try { descriptor.createInputStream() } catch (e: Exception) {
                descriptor.close()
                throw e
            }
            stream.set(input)
            if (cancelled.get() || signal.isCanceled) {
                stream.getAndSet(null)?.close()
                throw java.io.InterruptedIOException("Import cancelled")
            }
            return input
        }
        internal fun clear() { stream.set(null) }
    }

    // Cancellation requests provider cancellation and closes any open stream.
    fun import(uri: android.net.Uri, cancellation: ImportCancellation = ImportCancellation()): String? {
        val tmp = File.createTempFile("import", ".tmp", dir)
        try {
            val input = cancellation.open(context, uri)
            input.use { source -> tmp.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("Import cancelled")
                    val n = source.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) throw LuaModelException("Model exceeds size limit")
                    output.write(buffer, 0, n)
                }
            } }
            return store(tmp)
        } finally { cancellation.clear(); tmp.delete() }
    }

    @Throws(LuaModelException::class)
    fun store(file: File): String {
        val staged = File.createTempFile("model", ".tmp", dir)
        try {
            file.inputStream().use { input -> staged.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("Import cancelled")
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) throw LuaModelException("Model exceeds size limit")
                    output.write(buffer, 0, n)
                }
            } }
            val source = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(staged.readBytes())).toString()
            val loaded = engine.load(source, "import")
            engine.smokeEvaluation(loaded)
            val dest = fileFor(loaded.slug)
            if (dest.exists()) throw LuaModelException("slug already in use: ${loaded.slug}")
            if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("Import cancelled")
            if (!staged.renameTo(dest)) throw java.io.IOException("Could not install model")
            return loaded.slug
        } finally { staged.delete() }
    }

    fun fileFor(slug: String): File {
        require(LuaEngine.validSlug(slug)) { "Invalid model slug" }
        val root = dir.canonicalFile
        val file = File(root, "$slug.lua").canonicalFile
        require(file.parentFile == root) { "Invalid model path" }
        return file
    }

    fun listSlugs(): List<String> {
        ensureBuiltins()
        return dir.listFiles { f -> f.name.endsWith(".lua") }
            ?.map { it.name.removeSuffix(".lua") }
            ?.filter { LuaEngine.validSlug(it) && it !in RETIRED }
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
        get() = (prefs.getString(KEY_SELECTED, null) ?: DEFAULT_SLUG).let { if (it in RETIRED || !LuaEngine.validSlug(it)) DEFAULT_SLUG else it }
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
    fun load(t: net.yanmaani.snatchlock.core.LuaEngine = engine, slug: String = selectedSlug): Loaded {
        ensureBuiltins()
        val f = fileFor(slug)
        if (!f.exists()) {
            if (slug != DEFAULT_SLUG) {
                throw InvalidModel("selected model file missing: $slug")
            }
            throw InvalidModel("default model file missing") // broken install
        }
        if (f.length() > MAX_BYTES) throw InvalidModel("model exceeds size limit")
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
        if (model.slug != slug) throw InvalidModel("model slug does not match file")
        return Loaded(model.slug, model.name, model.params, hash, model)
    }

    data class SelectedModel(val model: Loaded, val fallbackReason: String?)

    // Never changes the stored selection; callers can report the fallback to the user.
    fun loadSelected(): SelectedModel {
        val selected = selectedSlug
        return try {
            SelectedModel(load(slug = selected), null)
        } catch (e: Exception) {
            if (selected == DEFAULT_SLUG) throw e
            SelectedModel(load(slug = DEFAULT_SLUG), "Could not load $selected: ${e.message ?: "invalid model"}")
        }
    }

    // Per-model parameter storage: declared defaults overridden by saved values.
    fun paramsFor(m: Loaded): Map<String, Double> {
        val out = HashMap<String, Double>()
        for (p in m.params) {
            val v = prefs.getFloat("$KEY_PARAM_PREFIX${m.slug}.${p.slug}", Float.NaN).toDouble()
            out[p.slug] = if (v.isFinite() && v in p.min..p.max) v else p.default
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
