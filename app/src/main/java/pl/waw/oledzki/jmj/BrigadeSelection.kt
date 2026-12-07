// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import java.io.Serializable
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * ZTM surface-network day-type, as it appears in the mkuran feed's service_id
 * suffix. [of] is only the weekday fallback for dates outside the feed's window; within it
 * the feed's calendar gives the day-type (holidays included, see [BrigadeIndex.dayType]).
 */
enum class ServiceDay(val code: String) {
    PcS("PcS"),   // poniedziałek–czwartek (Mon–Thu)
    PtS("PtS"),   // piątek (Friday)
    SbS("SbS"),   // sobota (Saturday)
    NdS("NdS");   // niedziela / święta (Sunday & holidays)

    companion object {
        fun of(date: LocalDate): ServiceDay = when (date.dayOfWeek) {
            DayOfWeek.FRIDAY -> PtS
            DayOfWeek.SATURDAY -> SbS
            DayOfWeek.SUNDAY -> NdS
            else -> PcS
        }
    }
}

/**
 * What the driver picks before navigating: a line's brigade on a given date, and optionally one
 * driver's [shift] of it ("A", "B", "C"; null for the whole duty). Serializable so it survives
 * activity recreation in saved state.
 */
data class BrigadeSelection(
    val line: String,
    val brigade: String,
    val date: LocalDate,
    val shift: String? = null,
) : Serializable {
    /** "504/8", or "504/8A" for one shift: how the tab and the run picker name the duty. */
    val label: String get() = "$line/$brigade${shift.orEmpty()}"
}
