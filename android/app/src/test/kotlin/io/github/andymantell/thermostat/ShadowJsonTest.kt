package io.github.andymantell.thermostat

import io.github.andymantell.thermostat.model.Away
import io.github.andymantell.thermostat.model.Change
import io.github.andymantell.thermostat.model.History
import io.github.andymantell.thermostat.model.Override
import io.github.andymantell.thermostat.model.Reading
import io.github.andymantell.thermostat.model.ShadowJson
import io.github.andymantell.thermostat.model.Source
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The JSON here is copied from docs/aws-link-design.md, which the firmware follows too. */
class ShadowJsonTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private val example = """
        {
          "schema": 1,
          "mode": "auto",
          "fallback": 160,
          "week": [
            [["06:30", 200], ["08:30", 170], ["17:00", 205], ["22:30", 160, "bed"]],
            [["06:30", 200], ["08:30", 170], ["17:00", 205], ["22:30", 160, "bed"]],
            [["06:30", 200], ["08:30", 170], ["17:00", 205], ["22:30", 160, "bed"]],
            [["06:30", 200], ["08:30", 170], ["17:00", 205], ["22:30", 160, "bed"]],
            [["06:30", 200], ["08:30", 170], ["17:00", 205], ["23:00", 160, "bed"]],
            [["08:00", 200], ["23:00", 160, "bed"]],
            [["08:00", 200], ["22:30", 160, "bed"]]
          ],
          "dates": [
            ["2026-12-31", [["08:00", 200], ["17:00", 210], ["23:45", 160, "bed"]]]
          ],
          "override": { "target": 210, "until": 1798221600, "setAt": 1798214400, "by": "app" },
          "away": { "target": 150, "until": 0 }
        }"""

    @Test
    fun `settings match the design's example both ways`() {
        val settings = ShadowJson.settings(json(example))
        assertEquals(WORKDAY, settings.week[0])
        assertEquals(day("08:00 200", "17:00 210", "23:45 160 bed"), settings.dates[LocalDate.of(2026, 12, 31)])
        assertEquals(Override(210, 1798221600, 1798214400, "app"), settings.override)
        assertEquals(json(example), ShadowJson.encode(settings))
    }

    @Test
    fun `a change only contains what changed`() {
        assertEquals(json("""{"away":{"target":150,"until":9}}"""), ShadowJson.encode(Change(away = Away(150, 9))))
        // An emptied list has to be sent, or AWS would keep the old one.
        assertEquals(json("""{"dates":[]}"""), ShadowJson.encode(Change(dates = emptyMap())))
    }

    @Test
    fun `an unknown format is refused`() {
        assertThrows(ShadowJson.UnsupportedFormat::class.java) {
            ShadowJson.settings(json(example.replace("\"schema\": 1", "\"schema\": 2")))
        }
    }

    @Test
    fun `status matches the design's example`() {
        val status = ShadowJson.status(
            json(
                """{"temp":193,"humidity":47,"target":205,"source":"schedule","calling":true,
                "error":"","cold":0,"uptime":86400,"rssi":-61,"fw":"0.1.0"}""",
            ),
        )
        assertEquals(193, status.temp)
        assertEquals(Source.Schedule, status.source)
        assertEquals(status, ShadowJson.status(ShadowJson.encode(status)))
    }

    @Test
    fun `a failed sensor has no temperature`() {
        val status = ShadowJson.status(json("""{"source":"fault","calling":false,"error":"sensor","uptime":9}"""))
        assertEquals(null, status.temp)
        assertEquals(null, status.target)
    }

    @Test
    fun `history keeps its gaps`() {
        val history = ShadowJson.history(
            json("""{"schema":1,"start":1798041600,"step":600,"temp":"193,194,195,,,,188,189","humidity":"47,47,48,,,,52,52"}"""),
        )
        assertEquals(8, history.readings.size)
        assertEquals(Reading(1798041600 + 1800, null, null), history.readings[3])
        assertEquals(Reading(1798041600 + 3600, 188, 52), history.readings[6])
        assertEquals(history, ShadowJson.history(ShadowJson.encode(history)))
        assertEquals(0, ShadowJson.history(ShadowJson.encode(History(600, emptyList()))).readings.size)
    }
}
