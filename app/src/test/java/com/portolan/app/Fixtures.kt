package com.portolan.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Loads the GeoPDF test fixtures from `src/test/resources/fixtures/`. */
object Fixtures {
    fun bytes(name: String): ByteArray {
        val stream = javaClass.getResourceAsStream("/fixtures/$name")
            ?: error("Missing fixture: $name")
        return stream.use { it.readBytes() }
    }

    /** `expected.json`, keyed by fixture file name. */
    val expected: JsonObject by lazy {
        Json.parseToJsonElement(bytes("expected.json").decodeToString()).jsonObject
    }
}
