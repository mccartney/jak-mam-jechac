// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Grzegorz Olędzki

package pl.waw.oledzki.jmj

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MapStyleTest {
    @Test fun hexLosesSaturationKeepsHueAndLightness() =
        assertEquals(""""hsla(0.0, 30.0%, 50.0%, 1.000)"""", mutedStyle(""""#ff0000""""))

    @Test fun shortHexAndRgbaAndHsl() = assertEquals(
        """["hsla(120.0, 30.0%, 50.0%, 1.000)","hsla(240.0, 30.0%, 50.0%, 0.500)","hsla(30.0, 15.0%, 40.0%, 1.000)"]""",
        mutedStyle("""["#0f0","rgba(0, 0, 255, 0.5)","hsl(30, 50%, 40%)"]"""),
    )

    @Test fun greysAndNonColoursUntouchedInMeaning() = assertEquals(
        """{"text-field":"{name}","c":"hsla(0.0, 0.0%, 50.2%, 1.000)","id":"#notacolour"}""",
        mutedStyle("""{"text-field":"{name}","c":"#808080","id":"#notacolour"}"""),
    )
}
