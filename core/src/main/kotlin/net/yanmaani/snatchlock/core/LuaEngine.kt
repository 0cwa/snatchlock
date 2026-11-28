package net.yanmaani.snatchlock.core

import org.luaj.vm2.Globals
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.LuaError
import org.luaj.vm2.lib.DebugLib
import org.luaj.vm2.lib.jse.JsePlatform

// Each loaded model has its own restricted interpreter and instruction counter.
class LuaEngine private constructor(internal val globals: Globals, private val budget: Budget) {
    private class Budget : DebugLib() {
        var remaining = 0
        override fun onInstruction(pc: Int, v: Varargs, top: Int) {
            if (--remaining < 0) throw LuaError("model instruction budget exceeded")
            super.onInstruction(pc, v, top)
        }
    }

    private inline fun <T> bounded(block: () -> T): T {
        budget.remaining = 1_000_000
        return block()
    }

    // Compiled chunk wrapper: anonymous chunk variables (slug, name, params,
    // evaluate) survive in the chunk closure via setmetatable trickery is
    // unnecessary — LuaJ assigns them into _G per Lua 5.1 semantics after
    // setfenv; we capture them right after the call.
    // LuaJ is NOT thread-safe: all calls on one Globals share a single call
    // stack, so every interpreter entry point serializes on the engine.
    class Loaded(
        private val engine: LuaEngine,
        val slug: String,
        val name: String,
        val params: List<ParamDecl>,
        private val evaluateFn: LuaValue,
    ) {
        fun evaluate(features: Map<String, Double>, params: Map<String, Double>): Boolean =
            synchronized(engine) {
                engine.bounded { evaluateFn.call(toLuaTable(features), toLuaTable(params)).toboolean() }
            }

        companion object {
            fun toLuaTable(m: Map<String, Double>): LuaValue {
                val t = LuaValue.tableOf()
                for ((k, v) in m) t.set(k, LuaValue.valueOf(v))
                return t
            }
        }
    }

    data class ParamDecl(
        val slug: String,
        val name: String,
        val desc: String,
        val default: Double,
        val min: Double,
        val max: Double,
    )

    companion object {
        fun validSlug(slug: String) = slug.length in 1..64 && slug.matches(Regex("[a-z0-9]+(?:-[a-z0-9]+)*"))

        fun create(): LuaEngine {
            val g = JsePlatform.debugGlobals() // no luajava binding
            val budget = Budget()
            g.load(budget)
            val keep = setOf(
                "_G", "math", "tostring", "tonumber", "pcall", "error",
                "ipairs", "pairs", "assert", "_VERSION", "type", "select", "rawget",
                "rawset", "setmetatable", "getmetatable", "next"
            )
            for (k in g.checktable().keys()) {
                if (k.tojstring() !in keep) g.set(k, LuaValue.NIL)
            }
            val math = g.get("math").checktable()
            for (k in math.keys()) {
                if (k.tojstring() == "random" || k.tojstring() == "randomseed") {
                    math.set(k, LuaValue.NIL)
                }
            }
            return LuaEngine(g, budget)
        }
    }

    @Synchronized fun load(source: String, chunkName: String): Loaded {
        val isolated = create()
        return isolated.loadIsolated(source, chunkName)
    }

    private fun loadIsolated(source: String, chunkName: String): Loaded = bounded {
        val fn = globals.load(source, chunkName).checkfunction()
        // Execute the chunk so its top-level assignments land in _G.
        fn.call()
        val g = globals.get("_G")
        val slugField = g.rawget("slug")
        val nameField = g.rawget("name")
        val paramsField = g.rawget("params")
        val evaluateFn = g.rawget("evaluate")

        if (!slugField.isstring()) throw LuaModelException("slug must be a string")
        if (!nameField.isstring()) throw LuaModelException("name must be a string")
        if (!evaluateFn.isfunction()) throw LuaModelException("evaluate must be a function")
        if (!validSlug(slugField.tojstring())) throw LuaModelException("invalid model slug")
        if (nameField.tojstring().isBlank() || nameField.tojstring().length > 128) throw LuaModelException("invalid model name")
        val params = if (paramsField.isnil()) emptyList() else parseParams(paramsField)
        // Wipe chunk fields so a later failed load can't see stale globals.
        for (k in listOf("slug", "name", "params", "evaluate")) g.set(k, LuaValue.NIL)
        Loaded(this, slugField.tojstring(), nameField.tojstring(), params, evaluateFn)
    }

    private fun parseParams(v: LuaValue): List<ParamDecl> {
        val out = ArrayList<ParamDecl>()
        val t = v.checktable()
        val seen = HashSet<String>()
        var i: LuaValue = LuaValue.valueOf(1)
        while (true) {
            val e = t.rawget(i)
            if (e.isnil()) break
            val d = e.checktable()
            val slug = d.rawget("slug")
            val name = d.rawget("name")
            val desc = d.rawget("desc")
            val def = d.rawget("default")
            val min = d.rawget("min")
            val max = d.rawget("max")
            if (!slug.isstring()) throw LuaModelException("param slug must be a string")
            if (!name.isstring()) throw LuaModelException("param name must be a string")
            if (!desc.isstring()) throw LuaModelException("param desc must be a string")
            if (!def.isnumber()) throw LuaModelException("param default must be a number")
            if (!min.isnumber()) throw LuaModelException("param min must be a number")
            if (!max.isnumber()) throw LuaModelException("param max must be a number")
            if (out.size >= 64) throw LuaModelException("too many parameters")
            val slugS = slug.tojstring()
            if (!validSlug(slugS) || name.tojstring().isBlank() || name.tojstring().length > 128 || desc.tojstring().length > 1024) throw LuaModelException("invalid parameter metadata")
            if (!seen.add(slugS)) throw LuaModelException("duplicate param slug: $slugS")
            val dV = def.todouble(); val minV = min.todouble(); val maxV = max.todouble()
            if (!dV.isFinite() || !minV.isFinite() || !maxV.isFinite() || dV < minV || dV > maxV) throw LuaModelException("invalid parameter bounds: $slugS")
            if (minV > maxV) throw LuaModelException("param min > max: $slugS")
            out.add(ParamDecl(slugS, name.tojstring(), desc.tojstring(), dV, minV, maxV))
            i = i.add(1).arg1()  // keep LuaValue type across integer add
        }
        return out
    }

    // §D.1 smoke evaluation: run once against an all-zeros feature vector
    // with default params. An erroring model is NOT fatal (real models may
    // nil-index on zeros), but must run under the same rules as production.
    @Synchronized fun smokeEvaluation(m: Loaded): Boolean? = try {
        val zeros = buildMap<String, Double> {
            for (k in FeatureKeys.ALL) put(k, 0.0)
            put("peakBucket", 150.0)
        }
        val defaults = m.params.associate { it.slug to it.default }
        m.evaluate(zeros, defaults)
    } catch (_: Exception) {
        null
    }
}

class LuaModelException(message: String) : RuntimeException(message)
