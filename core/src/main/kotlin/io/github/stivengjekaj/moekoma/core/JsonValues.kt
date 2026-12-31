package io.github.stivengjekaj.moekoma.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// The values of a JSON text that a source made. A value of another kind does not stop the read.

/** The text of a string. A number is not a text. */
internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

/** The text of a string or of a number. */
internal fun JsonElement?.content(): String? = (this as? JsonPrimitive)?.contentOrNull

/** The strings of a list. */
internal fun JsonElement?.strings(): List<String> = (this as? JsonArray).orEmpty().mapNotNull { it.text() }

/** The objects of a list. */
internal fun JsonElement?.objects(): List<JsonObject> = (this as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
