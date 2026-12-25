package com.artvenn.app.qa

import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The QA media decode (debug only): every demo file the fixtures reference parses at the size the
 * fixtures declare, the feTurbulence grain overlays are left out rather than painted black, and the
 * displaced shape of stone-detail.svg is kept.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QaSvgTest {
    private val media = File("src/debug/assets/qa/media")

    private fun parse(name: String) = QaSvg.parse(File(media, name).readText())

    @Test
    fun `every QA medium parses at its declared size`() {
        val fixtures = QaFixtures.decode(
            File("src/debug/assets/qa/scenarios.json").readText(),
            File("src/debug/assets/qa/details.json").readText(),
            File("src/debug/assets/qa/search.json").readText(),
        )
        val declared = (
            fixtures.scenarios.catalogScenarios.values.flatMap { scenario -> scenario.records.mapNotNull { it.representativeMedia }.map { Triple(it.src, it.width, it.height) } } +
                fixtures.details.details.flatMap { detail -> detail.media.map { Triple(it.src, it.width, it.height) } }
            ).toSet()
        val files = media.listFiles()!!.map { it.name }.toSet()
        for ((src, width, height) in declared) {
            val name = src.substringAfterLast('/')
            if (name !in files) continue
            val svg = parse(name)
            assertEquals(name, width.toFloat(), svg.width)
            assertEquals(name, height.toFloat(), svg.height)
        }
        assertEquals(11, files.size)
    }

    @Test
    fun `noise overlays are left out and source-graphic filters draw unfiltered`() {
        val cliff = parse("cliff-gate.svg")
        assertEquals(1, cliff.omitted)
        assertEquals(8, cliff.elements.size)
        assertTrue(cliff.gradients.getValue("sky").stops.size == 2)
        val stone = parse("stone-detail.svg")
        assertEquals(0, stone.omitted)
        assertTrue(stone.gradients.getValue("r").radial)
        val rubbing = parse("inscription-rubbing.svg")
        val dashed = rubbing.elements.filterIsInstance<QaSvg.Shape>().last()
        assertEquals(listOf(52f, 12f, 20f, 9f), dashed.style.dashes)
        val ultrawide = parse("qa-visual-ultrawide.svg")
        val strokes = ultrawide.elements.filterIsInstance<QaSvg.Group>().single().children.filterIsInstance<QaSvg.Shape>()
        assertEquals(listOf(24f, 17f), strokes.map { it.style.strokeWidth })
        assertTrue(strokes.all { it.style.fill == QaSvg.Fill.None })
        assertEquals(0xFF2D2A25.toInt(), (strokes.first().style.stroke as QaSvg.Fill.Solid).argb)
    }

    @Test
    fun `each medium draws onto a canvas`() {
        for (file in media.listFiles()!!) {
            val svg = QaSvg.parse(file.readText())
            val bitmap = Bitmap.createBitmap(svg.width.toInt() / 4, svg.height.toInt() / 4, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.scale(0.25f, 0.25f)
            QaSvg.draw(svg, canvas)
        }
    }
}
