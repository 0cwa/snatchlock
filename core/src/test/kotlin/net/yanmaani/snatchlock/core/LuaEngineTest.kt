package net.yanmaani.snatchlock.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue

class LuaEngineTest {

    private fun restVector(): MutableMap<String, Double> {
        val v = mutableMapOf<String, Double>()
        for (k in FeatureKeys.WINDOW) { v["PRE.$k"] = 0.0; v["POST.$k"] = 0.0 }
        v["PRE.RMS"] = 9.8; v["PRE.max"] = 9.8; v["PRE.meanZ"] = 9.8
        v["DIFF.dRMS"] = 0.0
        v["peakBucket"] = 150.0
        v["peakMaxFirstDeriv"] = 0.0
        v["peakMinSecondDeriv"] = 0.0
        v["peakMaxSecondDeriv"] = 0.0
        return v
    }

    @Test
    fun selfContainedModelMetadataAndVerdicts() {
        val source = """
            slug='fixture'; name='Fixture'
            params={{slug='threshold', name='Threshold', desc='Test threshold', default=2, min=-3, max=4}}
            function evaluate(f,p) return f.value > (p.threshold or 2) end
        """.trimIndent()
        val model = LuaEngine.create().load(source, "fixture")
        assertEquals("fixture", model.slug)
        assertEquals(-3.0, model.params.single().min)
        assertEquals(false, model.evaluate(mapOf("value" to 1.0), emptyMap()))
        assertEquals(true, model.evaluate(mapOf("value" to 3.0), emptyMap()))
    }

    @Test
    fun replacementAssetLoads() {
        val asset = File("../snatchlock_baseline.lua")
        assertTrue(asset.isFile, "Baseline model asset is missing")
        val model = LuaEngine.create().load(asset.readText(), "baseline")
        assertEquals("snatchlock-baseline", model.slug)
        assertEquals("Experimental baseline", model.name)
        assertTrue(model.params.isEmpty())
    }

    @Test
    fun invalidModelsRejected() {
        val e = LuaEngine.create()
        assertFails { e.load("x = 1", "t") }                       // no slug
        assertFails { e.load("slug = 'a'", "t") }                  // no name/evaluate
        assertFails { e.load("slug = 1 name = 'b'", "t") }         // slug not string
        assertFails {
            e.load("function evaluate(f, p) error('boom') end\nslug='a'\nname='b'", "t")
                .evaluate(restVector(), emptyMap())                 // runtime error surfaces
        }
    }

    @Test
    fun sandboxProbes() {
        // Probes go through a model chunk: file-scope code runs at load time.
        val e = LuaEngine.create()
        // os/io/load/string/table/luajava must be unreachable -> load fails,
        // because indexing nil throws at chunk evaluation.
        for (bad in listOf(
            "os.exit(1)", "io.open('x')", "load('return 1')",
            "string.rep('a',2)", "table.concat({'a'})",
            "luajava.newInstance('java.lang.String')", "require('x')", "dofile('x')"
        )) {
            val src = "$bad\nslug='a'\nname='b'\nfunction evaluate(f,p) return true end"
            assertFails("expected sandbox rejection for: $bad") { e.load(src, "t") }
        }
        // allowed: math, tonumber, pcall
        val m = e.load(
            "assert(math.floor(1.5) == 1)\n" +
                "assert(tonumber('2') == 2)\n" +
                "assert(pcall(function() error('x') end) == false)\n" +
                "slug='a'\nname='b'\nfunction evaluate(f,p) return true end",
            "t"
        )
        assertEquals(true, m.evaluate(restVector(), emptyMap()))
        // math.random removed
        assertFails {
            e.load("math.random(1)\nslug='a'\nname='b'\nfunction evaluate(f,p) return true end", "t")
        }
    }
    @Test
    fun modelEnvironmentsAndInstructionBudget() {
        val engine = LuaEngine.create()
        val first = engine.load("slug='one'; name='One'; x=1; function evaluate(f,p) return x==1 end", "one")
        engine.load("slug='two'; name='Two'; x=2; function evaluate(f,p) return true end", "two")
        assertTrue(first.evaluate(emptyMap(), emptyMap()))
        assertFails { engine.load("slug='bad'; name='Bad'; for i=1,2000000 do local x=i end; function evaluate(f,p) return true end", "budget") }
        val slow = engine.load("slug='slow'; name='Slow'; function evaluate(f,p) local x=0; for i=1,2000000 do x=x+i end; return true end", "slow")
        assertFails { slow.evaluate(emptyMap(), emptyMap()) }
    }

}
