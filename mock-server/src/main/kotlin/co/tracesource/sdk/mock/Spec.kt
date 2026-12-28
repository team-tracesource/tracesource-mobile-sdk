package co.tracesource.sdk.mock

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.net.URLDecoder

/** The OpenAPI file. Addresses, required headers and shapes all come from here, never from code. */
class Spec(text: String) {
    private val root = toJson(Yaml(SafeConstructor(LoaderOptions())).load<Any>(text)).jsonObject
    val security: JsonElement? = root["security"]
    val shapes = SchemaCheck(this)

    val operations: List<Operation> = root.getValue("paths").jsonObject.flatMap { (template, item) ->
        item.jsonObject.filterKeys { it in METHODS }.map { (method, node) ->
            Operation(method.uppercase(), template, node.jsonObject, item.jsonObject["parameters"], this)
        }
    }

    fun resolve(node: JsonElement): JsonObject {
        val target = node.jsonObject["\$ref"]?.jsonPrimitive?.content ?: return node.jsonObject
        return resolve(target.removePrefix("#/").split("/").fold(root as JsonElement) { at, key -> at.jsonObject.getValue(key) })
    }

    private fun toJson(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is Map<*, *> -> JsonObject(value.entries.associate { it.key.toString() to toJson(it.value) })
        is List<*> -> JsonArray(value.map(::toJson))
        is Number -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        else -> JsonPrimitive(value.toString())
    }

    private companion object {
        val METHODS = setOf("get", "post", "put", "delete")
    }
}

class Operation(val method: String, val path: String, node: JsonObject, shared: JsonElement?, val spec: Spec) {
    val id: String = node.getValue("operationId").jsonPrimitive.content

    private val access: List<JsonObject> = (node["security"] ?: spec.security)?.jsonArray.orEmpty().map { it.jsonObject }
    val takesServerKey: Boolean = access.any { "serverKey" in it }

    /** Any one of these opens the call. Empty when no end-user token does. */
    val tokenScopes: List<List<String>> = access.mapNotNull { way -> way["endUserToken"]?.jsonArray?.map { it.jsonPrimitive.content } }

    val parameters: List<JsonObject> =
        (shared?.jsonArray.orEmpty() + node["parameters"]?.jsonArray.orEmpty()).map(spec::resolve)
    val body: JsonObject? = node["requestBody"]?.jsonObject?.jsonSchema()

    private val success = node.getValue("responses").jsonObject.entries.first { it.key.startsWith("2") }
    val status: Int = success.key.toInt()
    val answer: JsonObject? = spec.resolve(success.value).jsonSchema()

    /** The first example in the file, for calls the mock has no behaviour for. */
    val example: JsonElement? = spec.resolve(success.value)["content"]?.jsonObject?.values?.first()?.jsonObject?.let { content ->
        content["example"] ?: content["examples"]?.jsonObject?.values?.first()?.let { spec.resolve(it)["value"] }
    }

    private val names = Regex("\\{(.+?)\\}").findAll(path).map { it.groupValues[1] }.toList()
    private val pattern = Regex(path.split("/").joinToString("/") { if (it.startsWith("{")) "([^/]+)" else Regex.escape(it) })

    fun match(rawPath: String): Map<String, String>? = pattern.matchEntire(rawPath)?.groupValues?.drop(1)
        ?.map { URLDecoder.decode(it.replace("+", "%2B"), Charsets.UTF_8) }?.let { names.zip(it).toMap() }

    private fun JsonObject.jsonSchema() = this["content"]?.jsonObject?.values?.first()?.jsonObject?.get("schema")?.jsonObject
}

class Problem(val path: String, val code: String, val message: String)

/** Checks JSON against the part of JSON Schema the file uses. */
class SchemaCheck(private val spec: Spec) {
    fun check(value: JsonElement, schema: JsonElement, path: String = ""): List<Problem> {
        val rule = spec.resolve(schema)
        val nested = rule["allOf"]?.jsonArray.orEmpty().flatMap { check(value, it, path) }
        val types = when (val type = rule["type"]) {
            is JsonArray -> type.map { it.jsonPrimitive.content }
            is JsonPrimitive -> listOf(type.content)
            else -> emptyList()
        }
        if (types.isNotEmpty() && typeOf(value).none { it in types }) {
            return nested + Problem(path, "WRONG_TYPE", "Expected ${types.joinToString(" or ")}.")
        }
        val either = rule["oneOf"]?.jsonArray?.takeIf { ways -> ways.none { check(value, it, path).isEmpty() } }
            ?.let { Problem(path, "INVALID", "This value is not allowed.") }
        return nested + listOfNotNull(either) + when (value) {
            is JsonObject -> checkObject(value, rule, path)
            is JsonArray -> value.flatMapIndexed { i, item -> rule["items"]?.let { check(item, it, "$path[$i]") }.orEmpty() }
            is JsonPrimitive -> if (value is JsonNull) emptyList() else checkValue(value, rule, path)
        }
    }

    private fun checkObject(value: JsonObject, rule: JsonObject, path: String): List<Problem> {
        val fields = rule["properties"]?.jsonObject.orEmpty()
        fun at(name: String) = if (path.isEmpty()) name else "$path.$name"
        val needed = rule["required"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content } +
            rule["dependentRequired"]?.jsonObject.orEmpty().filterKeys { it in value }
                .values.flatMap { all -> all.jsonArray.map { it.jsonPrimitive.content } }
        return needed.filter { it !in value }.map { Problem(at(it), "REQUIRED", "This field is needed.") } +
            value.flatMap { (name, item) ->
                fields[name]?.let { check(item, it, at(name)) }
                    ?: if (rule["additionalProperties"] == JsonPrimitive(false)) {
                        listOf(Problem(at(name), "UNKNOWN_FIELD", "We do not know this field."))
                    } else {
                        emptyList()
                    }
            }
    }

    private fun checkValue(value: JsonPrimitive, rule: JsonObject, path: String): List<Problem> {
        val text = value.content
        val allowed = rule["enum"]?.jsonArray?.map { it.jsonPrimitive.contentOrNull }
        val ok = (allowed == null || text in allowed) &&
            (rule["const"]?.let { it == value } ?: true) &&
            (rule["exclusiveMinimum"]?.let { text.toDouble() > it.jsonPrimitive.content.toDouble() } ?: true) &&
            (rule["pattern"]?.let { Regex(it.jsonPrimitive.content).containsMatchIn(text) } ?: true) &&
            (rule["minLength"]?.let { text.length >= it.jsonPrimitive.content.toInt() } ?: true) &&
            (rule["maxLength"]?.let { text.length <= it.jsonPrimitive.content.toInt() } ?: true) &&
            (rule["minimum"]?.let { text.toDouble() >= it.jsonPrimitive.content.toDouble() } ?: true) &&
            (rule["maximum"]?.let { text.toDouble() <= it.jsonPrimitive.content.toDouble() } ?: true) &&
            when (rule["format"]?.jsonPrimitive?.content) {
                "date" -> runCatching { java.time.LocalDate.parse(text) }.isSuccess
                "date-time" -> DATE_TIME.matches(text) && runCatching { java.time.OffsetDateTime.parse(text) }.isSuccess
                else -> true
            }
        return if (ok) emptyList() else listOf(Problem(path, "INVALID", "This value is not allowed."))
    }

    private companion object {
        /** RFC 3339 needs seconds and an offset. Java alone is less strict. */
        val DATE_TIME = Regex("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d+)?(Z|[+-]\\d\\d:\\d\\d)")
    }

    private fun typeOf(value: JsonElement): List<String> = when (value) {
        is JsonNull -> listOf("null")
        is JsonObject -> listOf("object")
        is JsonArray -> listOf("array")
        is JsonPrimitive -> when {
            value.isString -> listOf("string")
            value.content == "true" || value.content == "false" -> listOf("boolean")
            value.content.toLongOrNull() != null -> listOf("integer", "number")
            else -> listOf("number")
        }
    }
}
