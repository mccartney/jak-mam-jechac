// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HintsTest {

    /** hints/render.py's golden output (hints/tests/expected, on the test classpath). */
    private val golden = parseHints(javaClass.getResource("/hints/hints.json")!!.readText())

    @Test
    fun `every hint the pipeline writes is read, drawing and all`() {
        val count = Regex("\"min\"").findAll(javaClass.getResource("/hints/hints.json")!!.readText()).count()
        assertEquals(count, golden.size)
        val places = golden.first { it.to == "999901" && it.lines == setOf("10") }
        assertEquals("10 przy samej wysepce", places.title)
        assertEquals(136, places.height)
        assertTrue(places.drawing.any { it is HintText && it.text == "E-1" })
        assertTrue(places.drawing.any { it is HintPath && it.fill == "route" && it.nodes.isNotEmpty() })
        val lane = golden.first { it.from == "999903" }
        assertTrue(lane.drawing.any { it is HintGroup && it.items.isNotEmpty() })
        assertEquals(0, golden.first { it.to == "999902" }.drawing.size)
    }

    @Test
    fun `a hint for a newer app, or a broken one, is left out alone`() {
        fun hint(to: String, more: String = "", min: Int = 1) = """{"min":$min,"to":"$to","title":"t"$more}"""
        val json = """{"hints":[${hint("A", min = 2)},${hint("B", ""","height":9,"items":[{"blob":1}]""")},{"min":1},${hint("C", ""","new":1""")}]}"""
        assertEquals(listOf("C"), parseHints(json).map { it.to })
    }

    private fun hint(to: String, from: String? = null, vararg lines: String) =
        Hint(from, to, lines.toSet().ifEmpty { null }, "$from-$to $lines", 0, emptyList())

    // 193 to Bokserska: Jadźwingów, then 04, then the terminus 71.
    private val stops = listOf("326501", "326601", "326704", "326771")

    @Test
    fun `a terminus hint shows from the last stop of another name until the trip's end`() {
        val h = hint("326771", null, "193")
        val hints = listOf(hint("326771", null, "174"), h)
        assertEquals(listOf(null, null, h, h), stops.indices.map { hints.at("193", stops, it, terminusStart = 2, nearTerminus = true) })
        assertNull(hints.at("193", stops, 3, 2, nearTerminus = false))
        assertNull(hints.at("138", stops, 3, 2, true))
    }

    @Test
    fun `a trip that only passes, or ends at another post, has no terminus hint`() {
        val hints = listOf(hint("326771"))
        assertNull(hints.at("193", stops.dropLast(1), 2, 2, true))
        assertNull(hints.at("193", stops + "999999", 3, 4, true))
    }

    @Test
    fun `a lane hint shows between its two stops only, in that order`() {
        val h = hint("326601", from = "326501")
        assertEquals(listOf(null, h, null, null), stops.indices.map { listOf(h).at("N36", stops, it, 2, true) })
        assertNull(listOf(hint("326501", from = "326601")).at("N36", stops, 1, 2, true))
        assertNull(listOf(hint("326601", "326501", "172")).at("193", stops, 1, 2, true))
    }
}
