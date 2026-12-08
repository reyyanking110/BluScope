package kotlinx.serialization.json

/**
 * Minimal kotlinx-serialization-json stand-in, used only by tools/verify/run_core_tests.sh.
 *
 * Android builds pull the real artifact from Maven Central. It is unavailable in this
 * sandbox, so this reimplementation covers exactly the surface JsonExporter uses:
 * a JSON tree model, `buildJsonObject`/`buildJsonArray`, `put*` extensions, and
 * pretty printing. It is not a general-purpose serializer.
 *
 * Fidelity matters only in ways the tests assert on: null emission, number formatting
 * equivalent to the real library, and correct string escaping.
 */
public sealed class JsonElement {
    public companion object
}

public object JsonNull : JsonElement() {
    override fun toString(): String = "null"
}

/** Mirrors kotlinx's behaviour: Int/Long stay integral, Double keeps its fraction. */
private fun numberToString(value: Number): String = when (value) {
    is Int, is Long, is Short, is Byte -> value.toLong().toString()
    else -> value.toString()
}

public class JsonPrimitive(private val raw: String, public val isString: Boolean = true) : JsonElement() {
    public constructor(value: Number) : this(numberToString(value), isString = false)
    public constructor(value: Boolean) : this(value.toString(), isString = false)

    public val content: String get() = raw
    override fun toString(): String = if (isString) quote(raw) else raw

    private fun quote(text: String): String {
        val out = StringBuilder("\"")
        text.forEach { char ->
            when (char) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (char < ' ') out.append("\\u%04x".format(char.code)) else out.append(char)
            }
        }
        return out.append('"').toString()
    }
}

/**
 * Real kotlinx `JsonObject` implements `Map<String, JsonElement>`, and its `entries` is the
 * map's entry set rather than the backing map. Mirroring both matters: call sites legitimately
 * use `mapValues`/`forEach` directly on a `JsonObject`. The backing map is [content].
 */
public class JsonObject(
    public val content: Map<String, JsonElement>,
) : JsonElement(), Map<String, JsonElement> by content {
    override fun toString(): String =
        content.entries.joinToString(",", "{", "}") { (k, v) -> "${JsonPrimitive(k)}$v" }
}

public class JsonArray(public val elements: List<JsonElement>) : JsonElement() {
    override fun toString(): String = elements.joinToString(",", "[", "]")
}

public class JsonObjectBuilder {
    private val map = LinkedHashMap<String, JsonElement>()
    public fun put(key: String, element: JsonElement) { map[key] = element }
    public fun put(key: String, value: String) { map[key] = JsonPrimitive(value) }
    internal fun build(): JsonObject = JsonObject(map)
}

public class JsonArrayBuilder {
    private val list = MutableList<JsonElement>(0) { JsonNull }
    public fun add(element: JsonElement) { list.add(element) }
    public fun add(value: String) { list.add(JsonPrimitive(value)) }
    internal fun build(): JsonArray = JsonArray(list)
}

public fun buildJsonObject(block: JsonObjectBuilder.() -> Unit): JsonObject =
    JsonObjectBuilder().apply(block).build()

public fun buildJsonArray(block: JsonArrayBuilder.() -> Unit): JsonArray =
    JsonArrayBuilder().apply(block).build()

// --- put extensions mirroring the real DSL ---------------------------------------

public fun JsonObjectBuilder.put(key: String, element: JsonElement?) { put(key, element ?: JsonNull) }
public fun JsonObjectBuilder.put(key: String, value: String?) {
    put(key, if (value == null) JsonNull else JsonPrimitive(value))
}
public fun JsonObjectBuilder.put(key: String, value: Boolean?) {
    put(key, if (value == null) JsonNull else JsonPrimitive(value))
}
public fun JsonObjectBuilder.put(key: String, value: Number?) {
    put(key, if (value == null) JsonNull else JsonPrimitive(value))
}

public fun JsonObjectBuilder.putJsonObject(key: String, block: JsonObjectBuilder.() -> Unit) {
    put(key, buildJsonObject(block))
}

public fun JsonObjectBuilder.putJsonArray(key: String, block: JsonArrayBuilder.() -> Unit) {
    put(key, buildJsonArray(block))
}

// --- accessors -------------------------------------------------------------------

public val JsonElement.jsonPrimitive: JsonPrimitive
    get() = this as? JsonPrimitive
        ?: throw IllegalArgumentException("Expected a primitive but was ${this::class.simpleName}")

public val JsonElement.jsonObject: JsonObject
    get() = this as? JsonObject
        ?: throw IllegalArgumentException("Expected an object but was ${this::class.simpleName}")

/**
 * Serializer placeholder for a `JsonElement`. The real library exposes this only as the
 * internal `JsonElementSerializer` object plus the public `JsonElement.serializer()`
 * companion extension, so mirror that shape: call sites must use `.serializer()`.
 */
public class JsonElementSerializer

/** Mirrors the real `JsonElement.Companion.serializer()` entry point. */
public val JsonElement.Companion.serializer: JsonElementSerializer
    get() = JsonElementSerializer()

/** Configuration object matching the real library's `Json { }` builder shape. */
public class JsonConfiguration {
    public var prettyPrint: Boolean = false
    public var prettyPrintIndent: String = "  "
    public var encodeDefaults: Boolean = false
    public var ignoreUnknownKeys: Boolean = false
}

public class Json private constructor(private val configuration: JsonConfiguration) {

    public constructor(block: JsonConfiguration.() -> Unit) : this(JsonConfiguration().apply(block))

    private val prettyPrint: Boolean get() = configuration.prettyPrint
    private val indent: String get() = configuration.prettyPrintIndent

    public fun encodeToString(serializer: JsonElementSerializer, element: JsonElement): String =
        if (prettyPrint) pretty(element, 0) else element.toString()

    public fun parseToJsonElement(text: String): JsonElement = MiniParser(text).parse()

    @Suppress("UNUSED_PARAMETER")
    private fun pretty(element: JsonElement, depth: Int): String = when (element) {
        is JsonNull -> "null"
        is JsonPrimitive -> element.toString()
        is JsonArray -> {
            if (element.elements.isEmpty()) "[]" else {
                val pad = indent.repeat(depth + 1)
                element.elements.joinToString(",\n", "[\n", "\n${indent.repeat(depth)}]") {
                    pad + pretty(it, depth + 1)
                }
            }
        }
        is JsonObject -> {
            if (element.content.isEmpty()) "{}" else {
                val pad = indent.repeat(depth + 1)
                element.content.entries.joinToString(",\n", "{\n", "\n${indent.repeat(depth)}}") { (k, v) ->
                    pad + JsonPrimitive(k) + ": " + pretty(v, depth + 1)
                }
            }
        }
    }
}

/** Recursive-descent JSON reader; enough to round-trip what this shim writes. */
private class MiniParser(private val text: String) {
    private var index = 0

    fun parse(): JsonElement {
        skipWhitespace()
        val element = readValue()
        skipWhitespace()
        return element
    }

    private fun readValue(): JsonElement {
        skipWhitespace()
        return when (val char = peek()) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> JsonPrimitive(readString())
            't' -> { expect("true"); JsonPrimitive(true) }
            'f' -> { expect("false"); JsonPrimitive(false) }
            'n' -> { expect("null"); JsonNull }
            else -> {
                if (char == '-' || char.isDigit()) readNumber() else {
                    throw IllegalArgumentException("Unexpected character '$char' at $index")
                }
            }
        }
    }

    private fun readObject(): JsonObject {
        index++ // {
        val builder = JsonObjectBuilder()
        skipWhitespace()
        if (peek() == '}') { index++; return builder.build() }
        while (true) {
            skipWhitespace()
            val key = readString()
            skipWhitespace()
            require(peek() == ':') { "Expected ':' at $index" }
            index++
            builder.put(key, readValue())
            skipWhitespace()
            when (peek()) {
                ',' -> index++
                '}' -> { index++; return builder.build() }
                else -> throw IllegalArgumentException("Expected ',' or '}' at $index")
            }
        }
    }

    private fun readArray(): JsonArray {
        index++ // [
        val builder = JsonArrayBuilder()
        skipWhitespace()
        if (peek() == ']') { index++; return builder.build() }
        while (true) {
            builder.add(readValue())
            skipWhitespace()
            when (peek()) {
                ',' -> index++
                ']' -> { index++; return builder.build() }
                else -> throw IllegalArgumentException("Expected ',' or ']' at $index")
            }
        }
    }

    private fun readString(): String {
        require(peek() == '"') { "Expected string at $index" }
        index++
        val out = StringBuilder()
        while (true) {
            val char = text[index++]
            when (char) {
                '"' -> return out.toString()
                '\\' -> {
                    when (val escape = text[index++]) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'u' -> {
                            out.append(text.substring(index, index + 4).toInt(16).toChar())
                            index += 4
                        }
                        else -> throw IllegalArgumentException("Bad escape \\$escape")
                    }
                }
                else -> out.append(char)
            }
        }
    }

    private fun readNumber(): JsonPrimitive {
        val start = index
        while (index < text.length && (text[index].isDigit() || text[index] in "-+.eE")) index++
        val raw = text.substring(start, index)
        // Preserve integer-ness so `schemaVersion: 1` round-trips as "1", not "1.0".
        return if (raw.none { it == '.' || it == 'e' || it == 'E' }) {
            JsonPrimitive(raw.toLong())
        } else {
            JsonPrimitive(raw.toDouble())
        }
    }

    private fun peek(): Char = text[index]

    private fun skipWhitespace() {
        while (index < text.length && text[index].isWhitespace()) index++
    }

    private fun expect(token: String) {
        require(text.startsWith(token, index)) { "Expected $token at $index" }
        index += token.length
    }
}
