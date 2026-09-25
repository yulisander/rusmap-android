package com.alex.rusmap.core.data.style

import com.alex.rusmap.core.domain.model.LabelLanguage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Rewrites label expressions of a MapLibre style so place names follow [LabelLanguage].
 *
 * OpenMapTiles-schema tiles (OpenFreeMap) carry `name`, `name:ru`, `name:ko`, `name:latin`, ….
 * In [LabelLanguage.RUSSIAN_WITH_LOCAL] mode a point label shows the Russian name with the original
 * (e.g. Korean) name below it; line labels (streets) show a single name to stay readable.
 * Only `text-field`s that reference name fields are changed — road numbers (`ref`) etc. are kept.
 */
object StyleLocalizer {
    private val json = Json { ignoreUnknownKeys = true }

    fun localize(styleJson: String, language: LabelLanguage): String {
        if (language == LabelLanguage.LATIN) return styleJson
        // Invalid input is returned unchanged; the map then shows the provider's default labels.
        val root = runCatching { json.parseToJsonElement(styleJson) }.getOrNull() as? JsonObject ?: return styleJson
        val layers = root["layers"] as? JsonArray ?: return styleJson
        var changed = false
        val newLayers = layers.map { element ->
            val layer = element as? JsonObject ?: return@map element
            val replaced = localizeLayer(layer, language)
            if (replaced !== layer) changed = true
            replaced
        }
        if (!changed) return styleJson
        return JsonObject(root + ("layers" to JsonArray(newLayers))).toString()
    }

    private fun localizeLayer(layer: JsonObject, language: LabelLanguage): JsonObject {
        if (layer["type"]?.jsonPrimitive?.contentOrNull != "symbol") return layer
        val layout = layer["layout"] as? JsonObject ?: return layer
        val textField = layout["text-field"] ?: return layer
        if (!referencesName(textField)) return layer
        val placement = (layout["symbol-placement"] as? JsonPrimitive)?.contentOrNull
        val singleLine = placement == "line" || placement == "line-center"
        val expression = labelExpression(language, singleLine)
        return JsonObject(layer + ("layout" to JsonObject(layout + ("text-field" to expression))))
    }

    /** True if the value is/contains a name field reference: "name", "name:xx", "name_en", "{name…}". */
    internal fun referencesName(element: JsonElement): Boolean = when (element) {
        is JsonPrimitive -> element.isString && element.content.let { value ->
            value == "name" || value.startsWith("name:") || value.startsWith("name_") || value.contains("{name")
        }
        is JsonArray -> element.any { referencesName(it) }
        is JsonObject -> element.values.any { referencesName(it) }
    }

    internal fun labelExpression(language: LabelLanguage, singleLine: Boolean): JsonElement {
        val local = get("name")
        val fallback = arr("coalesce", get("name"), get("name:latin"), JsonPrimitive(""))
        return when (language) {
            LabelLanguage.LOCAL -> fallback
            LabelLanguage.LATIN -> arr("coalesce", get("name:latin"), get("name"), JsonPrimitive(""))
            LabelLanguage.RUSSIAN_WITH_LOCAL -> if (singleLine) {
                arr("coalesce", get("name:ru"), get("name"), get("name:latin"), JsonPrimitive(""))
            } else {
                arr(
                    "case",
                    arr(
                        "all",
                        arr("has", JsonPrimitive("name:ru")),
                        arr("has", JsonPrimitive("name")),
                        arr("!=", get("name:ru"), local),
                    ),
                    arr(
                        "format",
                        get("name:ru"), JsonObject(emptyMap()),
                        JsonPrimitive("\n"), JsonObject(emptyMap()),
                        local, JsonObject(mapOf("font-scale" to JsonPrimitive(0.8))),
                    ),
                    arr("format", arr("coalesce", get("name:ru"), get("name"), get("name:latin"), JsonPrimitive("")), JsonObject(emptyMap())),
                )
            }
        }
    }

    private fun get(field: String) = arr("get", JsonPrimitive(field))

    private fun arr(op: String, vararg args: JsonElement) = JsonArray(listOf(JsonPrimitive(op)) + args)
}
