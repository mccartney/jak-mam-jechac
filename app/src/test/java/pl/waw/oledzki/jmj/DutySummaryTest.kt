// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DutySummaryTest {

    /** A trip calling at the given stops, "id@HH:MM" each. */
    private fun trip(varCode: String, vararg calls: String, line: String? = null) =
        Trip(null, "", varCode, calls.map { c -> c.split("@").let { (s, t) -> StopTime(s, t, t) } }, line = line)

    // 107/3 of 7 Dec 2026, shortened: empty pull-out, layovers of 11–29 min, empty pull-in.
    private val day = listOf(
        trip("TD-7ESP", "R@04:36", "E1@04:52"),
        trip("TP-WILS", "E1@04:55", "x@05:10", "W1@05:40"),
        trip("TP-ESP", "W2@05:51", "x@06:10", "E2@06:39"),
        trip("TP-WILS", "E1@06:50", "x@07:10", "W1@07:36"),
        trip("TP-ESP", "W2@08:05", "x@08:30", "E2@08:59"),
        trip("TP-WILS", "E1@09:19", "x@09:40", "W1@10:06"),
        trip("TZ-WIL7", "W1@10:10", "R@10:20"),
    )

    // 189/D34: PKP Włochy → Stegny → Os. Górczewska → Stegny → Rondo UE, the depot, then the afternoon peak.
    private val d34 = listOf(
        trip("TD-7", "R@06:04", "P@06:24"), trip("TU-S", "P@06:25", "S1@07:04"), trip("TU-G", "S2@07:11", "G1@08:12"),
        trip("TU-S", "G2@08:22", "S1@09:26"), trip("TU-R", "S2@09:40", "U@09:54"), trip("TZ-7", "U@09:55", "R@10:00"),
        trip("TD-7", "R@13:08", "U@13:13"), trip("TU-G", "U@13:14", "G1@13:55"), trip("TZ-7", "G1@20:12", "R@20:17"),
    )

    /**
     * Revenue runs "A>B" (or "128:A>B" on another line) of 10 min with 10 min layovers from [start]
     * ("HH:MM"); with [depot], an empty pull-out before (from 30 min earlier) and pull-in after.
     */
    private fun duty(vararg runs: String, start: String = "06:00", line: String? = null, depot: Boolean = true): List<Trip> {
        var t = hhmmToMinutes(start)
        fun hm() = "%02d:%02d".format(t / 60, t % 60).also { t += 10 }
        val legs = runs.map { r ->
            val (l, ab) = if (':' in r) r.split(":").let { it[0] to it[1] } else line to r
            val (a, b) = ab.split(">")
            trip("TP", "$a@${hm()}", "$b@${hm()}", line = l)
        }
        if (!depot) return legs
        t -= 5
        return listOf(trip("TD", "R@${hhmm(hhmmToMinutes(start) - 30)}", "${legs.first().stops.first().stopId}@${hhmm(hhmmToMinutes(start) - 10)}")) +
            legs + trip("TZ", "${legs.last().stops.last().stopId}@${hhmm(t)}", "R@${hhmm(t + 10)}")
    }

    /** The expanded card as text: "# " a shift's title, "## " a section, "• " an item. */
    private fun card(piece: DutyPiece, line: String, shifts: List<DutyPiece> = emptyList(), name: (String) -> String = { it }) =
        summaryLines(piece, shifts, line, name).joinToString("\n") {
            when (it) {
                is Line.Title -> "# ${it.text}"
                is Line.Heading -> "## ${it.text}"
                is Line.Item -> "• ${it.text}"
            }
        }

    private fun card(trips: List<Trip>, line: String) = card(wholeDuty(trips), line)
    private fun hhmm(min: Int) = "%02d:%02d".format(min / 60, min % 60)

    private val stopNames = mapOf(
        "E1" to "Esperanto", "E2" to "Esperanto", "W1" to "Metro Wilanowska", "W2" to "Metro Wilanowska",
        "P" to "PKP Włochy", "S1" to "Stegny", "S2" to "Stegny", "G1" to "Os. Górczewska", "G2" to "Os. Górczewska",
        "U" to "Rondo Unii Europejskiej", "R" to "Zajezdnia Woronicza",
    )
    private val name = { id: String -> stopNames[id] ?: id }

    @Test
    fun `there and straight back is a kółko, and a run more makes a half`() {
        assertEquals(
            """
            ## Wjazd
            • przejazd do Esperanto bez pasażerów
            ## Główna część
            • 2,5 kółka Esperanto ↔ Metro Wilanowska
            ## Zjazd
            • z pętli Metro Wilanowska do zajezdni
            """.trimIndent(),
            card(wholeDuty(day), "107", name = name),
        )
    }

    @Test
    fun `189 D34 A, part-routes before and after the kółko`() {
        val (a, _) = dutyPieces(d34, listOf(Shift("A", "05:49", "10:20"), Shift("B", "12:53", "20:37")))!!
        assertEquals(
            """
            ## Wjazd
            • przejazd do PKP Włochy bez pasażerów
            • potem do pętli Stegny
            ## Główna część
            • 1 kółko Stegny ↔ Os. Górczewska
            ## Zjazd
            • z pętli Stegny do Rondo Unii Europejskiej z pasażerami
            • potem do zajezdni
            """.trimIndent(),
            card(a, "189", name = name),
        )
    }

    @Test
    fun `a dodatek on Całość lists each peak as its own shift`() {
        assertEquals(
            """
            # Zmiana A · 06:04 – 10:00
            ## Wjazd
            • przejazd do PKP Włochy bez pasażerów
            • potem do pętli Stegny
            ## Główna część
            • 1 kółko Stegny ↔ Os. Górczewska
            ## Zjazd
            • z pętli Stegny do Rondo Unii Europejskiej z pasażerami
            • potem do zajezdni
            # Zmiana B · 13:08 – 20:17
            ## Wjazd
            • przejazd do Rondo Unii Europejskiej bez pasażerów
            ## Główna część
            • Rondo Unii Europejskiej → Os. Górczewska
            ## Zjazd
            • z Os. Górczewska do zajezdni
            """.trimIndent(),
            card(wholeDuty(d34), "189", name = name),
        )
    }

    @Test
    fun `a shift handed over on the road takes over and hands over in the main part`() {
        val shifts = dutyPieces(day, listOf(Shift("A", "04:21", "07:40"), Shift("B", "07:40", "10:35")))!!
        assertEquals(
            """
            ## Wjazd
            • przejazd do Esperanto bez pasażerów
            ## Główna część
            • 1,5 kółka Esperanto ↔ Metro Wilanowska
            • zmiana o 07:40, Metro Wilanowska
            """.trimIndent(),
            card(shifts[0], "107", name = name),
        )
        assertEquals(
            """
            ## Główna część
            • przejęcie o 07:40, Metro Wilanowska
            • 1 kółko Metro Wilanowska ↔ Esperanto
            ## Zjazd
            • z pętli Metro Wilanowska do zajezdni
            """.trimIndent(),
            card(shifts[1], "107", name = name),
        )
        // Całość lists the shifts at the end.
        assertTrue(card(wholeDuty(day), "107", shifts, name).endsWith(
            """
            ## Zmiany
            • A  04:36 – 07:40, Metro Wilanowska
            • B  07:40 – 10:20
            """.trimIndent(),
        ))
    }

    @Test
    fun `401 026, a morning of part-routes with different termini, then kółka`() {
        assertEquals(
            """
            # Zmiana A · 05:30 – 06:45
            ## Wjazd
            • przejazd do N bez pasażerów
            ## Główna część
            • N → W
            • W → U
            ## Zjazd
            • z U do zajezdni
            # Zmiana B · 13:30 – 15:25
            ## Wjazd
            • przejazd do U bez pasażerów
            ## Główna część
            • 2 kółka U ↔ W
            ## Zjazd
            • z pętli U do zajezdni
            """.trimIndent(),
            card(duty("N>W", "W>U") + duty("U>W", "W>U", "U>W", "W>U", start = "14:00"), "401"),
        )
    }

    @Test
    fun `shortened kółka are told apart from full ones`() {
        assertTrue(
            card(duty("A>C", "C>A", "A>B", "B>A", "A>B", "B>A", "A>B", "B>A"), "401")
                .contains("• 1 kółko A ↔ C\n• 3 kółka A ↔ B\n"),
        )
    }

    @Test
    fun `175 and 128 taken in turn all day read as one line`() {
        // 175/410: starts with 1,5 kółka of 128 from Szczęśliwice.
        val runs = arrayOf("128:S>P", "128:P>S", "128:S>P", "P>L", "L>P", "128:P>S", "128:S>P", "P>L", "L>P", "128:P>S", "128:S>P", "P>T")
        assertEquals(
            """
            ## Wjazd
            • przejazd do S bez pasażerów
            ## Główna część
            • na zmianę: linia 128, 3,5 kółka S ↔ P i 2 kółka P ↔ L
            ## Zjazd
            • z pętli P do T z pasażerami
            • potem do zajezdni
            """.trimIndent(),
            card(duty(*runs), "175"),
        )
    }

    @Test
    fun `runs on another line in the wjazd and zjazd say so at the end`() {
        // 331/700 A: out of the depot as 331, onto 175, a kółko of 128, back as 175.
        assertEquals(
            """
            ## Wjazd
            • przejazd do W bez pasażerów
            • potem do L
            • potem do pętli P (linia 175)
            ## Główna część
            • linia 128, 1 kółko P ↔ S
            ## Zjazd
            • z pętli P do T z pasażerami (linia 175)
            • potem do zajezdni
            """.trimIndent(),
            card(duty("W>L", "175:L>P", "128:P>S", "128:S>P", "175:P>T"), "331"),
        )
    }

    @Test
    fun `a loop via two termini is a kółko`() {
        // N32 at night: Centrum → Lotnisko Chopina → Przyloty → Centrum, twice; no depot runs in the feed.
        val n32 = duty("C>L", "L>Q", "Q>C", "C>L", "L>Q", "Q>C", line = "N32", depot = false)
        assertEquals("## Główna część\n• linia N32, 2 kółka C – L – Q", card(n32, "175"))
    }

    @Test
    fun `a kółko that changes line on the way names both`() {
        // 331/742: out to Wyczółki as 331, back as 165.
        assertTrue(card(duty("331:W>Y", "165:Y>W"), "165").contains("• linia 331/165, 1 kółko W ↔ Y\n"))
        assertTrue(card(duty("165:W>Y", "165:Y>W"), "331").contains("• linia 165, 1 kółko W ↔ Y\n"))
    }

    @Test
    fun `kółka are counted the Polish way`() {
        assertEquals(
            listOf("1 kółko", "2 kółka", "5 kółek", "12 kółek", "22 kółka", "0,5 kółka", "3,5 kółka"),
            listOf(2, 4, 10, 24, 44, 1, 7).map(::kolkaCount),
        )
    }

    @Test
    fun `the whole duty runs from the pull-out to the pull-in`() {
        val all = wholeDuty(day)
        assertEquals("04:36" to "10:20", all.start to all.end)
        assertEquals(16 + 45 + 48 + 46 + 54 + 47 + 10, all.driving)
    }

    @Test
    fun `a shift starting or ending on the road takes over and hands over at the shift times`() {
        val (a, b) = dutyPieces(day, listOf(Shift("A", "04:21", "07:40"), Shift("B", "07:40", "10:35")))!!
        assertEquals(0..3, a.legs)
        assertNull(a.takeOver)                                   // A starts with the pull-out…
        assertEquals("04:36" to "07:40", a.start to a.end)       // …and hands over in the layover
        assertEquals(4..6, b.legs)
        assertEquals("07:40" to "10:20", b.start to b.end)       // B takes over then, and pulls in
        assertNull(b.handOver)
    }

    @Test
    fun `a dodatek split at the depot is fixed by the timetable, one on the road is not`() {
        val dodatek = listOf(
            trip("TD-7", "R@06:04", "P@06:24"), trip("TU-S", "P@06:25", "S@07:04"), trip("TZ-7", "S@09:55", "R@10:00"),
            trip("TD-7", "R@13:08", "S@13:13"), trip("TU-G", "S@13:14", "G@13:55"), trip("TZ-7", "G@20:12", "R@20:17"),
        )
        assertTrue(dutyPieces(dodatek, listOf(Shift("A", "05:49", "10:20"), Shift("B", "12:53", "20:37")))!!.atDepot)
        assertFalse(dutyPieces(day, listOf(Shift("A", "04:21", "07:40"), Shift("B", "07:40", "10:35")))!!.atDepot)
    }

    @Test
    fun `durations read as hours and minutes`() {
        assertEquals(listOf("45 min", "2 h", "17 h 24 min"), listOf(45, 120, 1044).map(::duration))
    }
}
