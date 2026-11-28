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
    fun treeModelVerdicts() {
        val e = LuaEngine.create()
        val m = e.load(File("../google_20250206.lua").readText(), "tree")
        // rest -> reject
        assertEquals(false, m.evaluate(restVector(), emptyMap()))
        // rule 15 shape -> accept
        val f = restVector()
        f["PRE.meanZ"] = 0.0; f["PRE.PCA2var"] = 0.0; f["PRE.qRatio94"] = 3.1
        f["PRE.meanY"] = 1.0
        f["POST.meanY"] = 0.7; f["POST.RMS"] = 13.9; f["POST.PCA2var"] = 19.2
        f["POST.Q94"] = 14.0
        assertEquals(true, m.evaluate(f, emptyMap()))
    }

    @Test
    fun boxModelSensitivityBounds() {
        val e = LuaEngine.create()
        val m = e.load(File("../google_20240820.lua").readText(), "box")
        val base = mapOf(
            "PRE.max" to 10.5, "PRE.RMS" to 9.9, "PRE.rangeNorm" to 1.0, "PRE.meanY" to 0.5,
            "PRE.meanZ" to 9.0, "PRE.meanJerk" to 0.05, "PRE.maxJerk" to 0.1, "PRE.PCA2var" to 1.0,
            "PRE.Q44" to 0.5, "PRE.Q75" to 1.0, "PRE.Q94" to 2.0, "PRE.qRatio94" to 2.0,
            "PRE.qRatio75" to 1.5, "PRE.arc" to 5.0,
            "POST.max" to 80.0, "POST.RMS" to 30.0, "POST.rangeNorm" to 6.0, "POST.meanY" to 5.0,
            "POST.meanZ" to 3.0, "POST.meanJerk" to 2.0, "POST.maxJerk" to 5.0, "POST.PCA2var" to 200.0,
            "POST.Q44" to 10.0, "POST.Q75" to 15.0, "POST.Q94" to 30.0, "POST.qRatio94" to 3.0,
            "POST.qRatio75" to 2.0, "POST.arc" to 40.0,
            "DIFF.dRMS" to 20.0
        )
        assertEquals(true, m.evaluate(base, mapOf("sensitivity" to 1.0)))
        // anchored PRE.max upper: 19 at s=1, 28.18 at s=2
        assertEquals(false, m.evaluate(base + ("PRE.max" to 25.0), mapOf("sensitivity" to 1.0)))
        assertEquals(true, m.evaluate(base + ("PRE.max" to 25.0), mapOf("sensitivity" to 2.0)))
        // anchored bounds never move
        assertEquals(false, m.evaluate(base + ("PRE.max" to 9.5), mapOf("sensitivity" to 10.0)))
        assertEquals(false, m.evaluate(base + ("DIFF.dRMS" to 3.0), mapOf("sensitivity" to 10.0)))
        // missing param falls back to 1.0 inside the model
        assertEquals(true, m.evaluate(base, emptyMap()))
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
