package io.github.andymantell.thermostat.model

import java.time.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The shadow JSON formats in docs/aws-link-design.md. The firmware must read and write the same. */
object ShadowJson {
    const val SCHEMA = 1

    class UnsupportedFormat(message: String) : IllegalArgumentException(message)

    fun time(minute: Int) = "%02d:%02d".format(java.util.Locale.ROOT, minute / 60, minute % 60)

    private fun minute(time: String): Int {
        val (h, m) = time.split(":").map(String::toInt)
        require(h in 0..23 && m in 0..59) { "Bad time $time" }
        return h * 60 + m
    }

    private fun day(day: Day): JsonArray = buildJsonArray {
        for (e in day) addJsonArray {
            add(time(e.minute))
            add(e.temp)
            if (e.bed) add("bed")
        }
    }

    private fun day(json: JsonElement): Day = json.jsonArray.map {
        val e = it.jsonArray
        Entry(minute(e[0].jsonPrimitive.content), e[1].jsonPrimitive.int, e.getOrNull(2)?.jsonPrimitive?.content == "bed")
    }

    fun encode(change: Change): JsonObject = buildJsonObject {
        change.heatingOn?.let { put("mode", if (it) "auto" else "off") }
        change.fallback?.let { put("fallback", it) }
        change.week?.let { week -> put("week", JsonArray(week.map(::day))) }
        change.dates?.let { dates ->
            put("dates", JsonArray(dates.toSortedMap().map { (date, day) ->
                JsonArray(listOf(JsonPrimitive(date.toString()), day(day)))
            }))
        }
        change.override?.let {
            putJsonObject("override") {
                put("target", it.target)
                put("until", it.until)
                put("setAt", it.setAt)
                put("by", it.by)
            }
        }
        change.away?.let {
            putJsonObject("away") {
                put("target", it.target)
                put("until", it.until)
            }
        }
    }

    fun encode(s: Settings): JsonObject = JsonObject(
        mapOf("schema" to JsonPrimitive(SCHEMA)) +
            encode(Change(s.heatingOn, s.fallback, s.week, s.dates, s.override, s.away)),
    )

    fun settings(json: JsonObject): Settings {
        val schema = json.getValue("schema").jsonPrimitive.int
        if (schema != SCHEMA) throw UnsupportedFormat("Settings format $schema")
        val override = json.getValue("override").jsonObject
        val away = json.getValue("away").jsonObject
        return Settings(
            heatingOn = json.getValue("mode").jsonPrimitive.content != "off",
            fallback = json.getValue("fallback").jsonPrimitive.int,
            week = json.getValue("week").jsonArray.map(::day),
            dates = json.getValue("dates").jsonArray.associate {
                LocalDate.parse(it.jsonArray[0].jsonPrimitive.content) to day(it.jsonArray[1])
            },
            override = Override(
                override.getValue("target").jsonPrimitive.int,
                override.getValue("until").jsonPrimitive.long,
                override.getValue("setAt").jsonPrimitive.long,
                override.getValue("by").jsonPrimitive.content,
            ),
            away = Away(away.getValue("target").jsonPrimitive.int, away.getValue("until").jsonPrimitive.long),
        )
    }

    fun encode(s: Status): JsonObject = buildJsonObject {
        put("temp", s.temp?.let(::JsonPrimitive) ?: JsonNull)
        put("humidity", s.humidity?.let(::JsonPrimitive) ?: JsonNull)
        put("target", s.target?.let(::JsonPrimitive) ?: JsonNull)
        put("source", s.source.wire)
        put("calling", s.calling)
        put("error", s.error)
        put("cold", s.cold)
        put("uptime", s.uptime)
        put("rssi", s.rssi)
        put("fw", s.firmware)
    }

    // A shadow drops fields that are set to null, so a missing field and a null mean the same.
    private fun JsonObject.intOrNull(key: String) =
        (get(key) as? JsonPrimitive)?.contentOrNull?.toInt()

    fun status(json: JsonObject) = Status(
        temp = json.intOrNull("temp"),
        humidity = json.intOrNull("humidity"),
        target = json.intOrNull("target"),
        source = json.getValue("source").jsonPrimitive.content.let { wire -> Source.entries.first { it.wire == wire } },
        calling = json.getValue("calling").jsonPrimitive.boolean,
        error = json["error"]?.jsonPrimitive?.content.orEmpty(),
        cold = json.intOrNull("cold") ?: 0,
        uptime = json.getValue("uptime").jsonPrimitive.long,
        rssi = json.intOrNull("rssi") ?: 0,
        firmware = json["fw"]?.jsonPrimitive?.content.orEmpty(),
    )

    fun encode(h: History): JsonObject = buildJsonObject {
        put("schema", SCHEMA)
        put("start", h.readings.firstOrNull()?.time ?: 0)
        put("step", h.step)
        put("temp", h.readings.joinToString(",") { it.temp?.toString().orEmpty() })
        put("humidity", h.readings.joinToString(",") { it.humidity?.toString().orEmpty() })
    }

    fun history(json: JsonObject): History {
        val schema = json.getValue("schema").jsonPrimitive.int
        if (schema != SCHEMA) throw UnsupportedFormat("History format $schema")
        val start = json.getValue("start").jsonPrimitive.long
        val step = json.getValue("step").jsonPrimitive.long
        fun values(key: String) =
            json.getValue(key).jsonPrimitive.content.let { if (it.isEmpty()) emptyList() else it.split(",") }
                .map { it.trim().toIntOrNull() }
        val temps = values("temp")
        val humidities = values("humidity")
        return History(step, temps.mapIndexed { i, t -> Reading(start + i * step, t, humidities.getOrNull(i)) })
    }
}
