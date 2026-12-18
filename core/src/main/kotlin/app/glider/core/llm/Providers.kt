package app.glider.core.llm

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Base64

private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

/**
 * Any OpenAI-compatible Chat Completions server: OpenAI, OpenRouter,
 * DeepSeek, Ollama, LM Studio, vLLM. One thin HTTP client, no vendor SDK.
 */
class OpenAiCompatibleProvider(
    private val baseUrl: String,
    private val model: String,
    private val apiKey: String?,
    private val label: String,
    private val client: OkHttpClient = Http.client,
) : LlmProvider {
    override val displayName = "$label ($model)"
    override val host: String = runCatching { baseUrl.toHttpUrl().host }.getOrDefault(baseUrl)

    override fun warmUp() = Http.warm(baseUrl, client)

    override fun stream(request: LlmRequest): Flow<String> {
        val body = buildJsonObject {
            put("model", model)
            put("stream", true)
            // OpenAI's own API wants max_completion_tokens; most compatible servers still read max_tokens.
            put(if (host == "api.openai.com") "max_completion_tokens" else "max_tokens", request.maxTokens)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", request.system)
                }
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        request.imageJpeg?.let { img ->
                            addJsonObject {
                                put("type", "image_url")
                                putJsonObject("image_url") { put("url", "data:image/jpeg;base64," + b64(img)) }
                            }
                        }
                        addJsonObject {
                            put("type", "text")
                            put("text", request.text)
                        }
                    }
                }
            }
        }
        val http = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/chat/completions")
            .post(body.toBody())
            .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
            .build()
        return client.sse(http, listOfNotNull(apiKey))
            .transformWhile { ev ->
                if (ev.data.trim() == "[DONE]") return@transformWhile false
                textOf(ev.data)?.let { emit(it) }
                true
            }
    }

    companion object {
        /** The text delta in one Chat Completions stream chunk; throws on an error chunk. */
        fun textOf(data: String): String? {
            val obj = runCatching { json.parseToJsonElement(data) }.getOrNull() as? JsonObject ?: return null
            obj["error"]?.let { throw LlmException(errorMessage(data)) }
            val choice = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
            val delta = choice["delta"] as? JsonObject ?: return null
            val content = delta["content"] as? JsonPrimitive ?: return null
            return if (content.isString) content.content.ifEmpty { null } else null
        }
    }
}

/**
 * Anthropic Messages API over raw HTTP, like every other provider here.
 * API version 2026-10-21: no sampling parameters are sent.
 */
class AnthropicProvider(
    private val model: String,
    private val apiKey: String,
    private val baseUrl: String = "https://api.anthropic.com",
    private val effort: String = "low",
    private val client: OkHttpClient = Http.client,
) : LlmProvider {
    override val displayName = "Anthropic ($model)"
    override val host: String = runCatching { baseUrl.toHttpUrl().host }.getOrDefault(baseUrl)

    override fun warmUp() = Http.warm(baseUrl, client)

    override fun stream(request: LlmRequest): Flow<String> {
        val fallback = SERVER_FALLBACK_MODELS.any { model == it }
        val http = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/messages")
            .header("x-api-key", apiKey)
            .header("anthropic-version", API_VERSION)
            .apply { if (fallback) header("anthropic-beta", "server-side-fallback-2026-07-01") }
            .post(body(request).toBody())
            .build()
        return client.sse(http, listOf(apiKey)).mapNotNull { textOf(it) }
    }

    /** The Messages request body. */
    fun body(request: LlmRequest) = buildJsonObject {
            put("model", model)
            put("max_tokens", request.maxTokens)
            put("stream", true)
            put("system", request.system)
            // A phone planner wants short, fast turns: low effort, and thinking off where the model allows it.
            if (EFFORT_MODELS.containsMatchIn(model)) putJsonObject("output_config") { put("effort", effort) }
            thinkingOff(model)?.let { mode -> putJsonObject("thinking") { put("type", mode) } }
            if (SERVER_FALLBACK_MODELS.any { model == it }) put("fallbacks", "default")
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        request.imageJpeg?.let { img ->
                            addJsonObject {
                                put("type", "image")
                                putJsonObject("source") {
                                    put("type", "base64")
                                    put("media_type", "image/jpeg")
                                    put("data", b64(img))
                                }
                            }
                        }
                        addJsonObject {
                            put("type", "text")
                            put("text", request.text)
                        }
                    }
                }
            }
        }

    companion object {
        const val API_VERSION = "2026-10-21"

        /**
         * How to turn thinking off, for models that allow it at low effort: Haiku 5.5, Opus 5 and
         * Sonnet 5 take "disabled", Sonnet 5.5 takes "between_tools". Opus 5.5 and Fable always
         * think, so they are left to adaptive thinking at low effort.
         */
        fun thinkingOff(model: String): String? = when (model) {
            "claude-haiku-5-5", "claude-opus-5", "claude-sonnet-5" -> "disabled"
            "claude-sonnet-5-5" -> "between_tools"
            else -> null
        }
        private val EFFORT_MODELS = Regex("""^claude-(?:opus|sonnet|haiku|fable|mythos)-5""")

        /** Models that accept `fallbacks: "default"` (server-side refusal fallback). */
        private val SERVER_FALLBACK_MODELS = listOf(
            "claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-5", "claude-fable-5-2", "claude-fable-5-1",
        )

        /** Text from one Messages stream event; throws on an error event or a refusal. */
        fun textOf(ev: SseEvent): String? {
            val obj = runCatching { json.parseToJsonElement(ev.data) }.getOrNull() as? JsonObject ?: return null
            when (primitiveOrNull(obj["type"] ?: return null)) {
                "content_block_delta" -> {
                    val delta = obj["delta"] as? JsonObject ?: return null
                    if (delta["type"]?.let { primitiveOrNull(it) } != "text_delta") return null
                    return delta["text"]?.let { primitiveOrNull(it) }?.ifEmpty { null }
                }
                "message_delta" -> {
                    val stop = (obj["delta"] as? JsonObject)?.get("stop_reason")?.let { primitiveOrNull(it) }
                    if (stop == "refusal") throw LlmException("The model declined this request (refusal).")
                    return null
                }
                "error" -> {
                    val err = obj["error"] as? JsonObject
                    val type = err?.get("type")?.let { primitiveOrNull(it) }
                    val msg = err?.get("message")?.let { primitiveOrNull(it) } ?: "stream error"
                    throw LlmException(msg, retryable = type == "overloaded_error" || type == "api_error")
                }
                else -> return null
            }
        }
    }
}

/** Google Gemini, streamGenerateContent over SSE. */
class GeminiProvider(
    private val model: String,
    private val apiKey: String,
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
    private val client: OkHttpClient = Http.client,
) : LlmProvider {
    override val displayName = "Google Gemini ($model)"
    override val host: String = runCatching { baseUrl.toHttpUrl().host }.getOrDefault(baseUrl)

    override fun warmUp() = Http.warm(baseUrl, client)

    override fun stream(request: LlmRequest): Flow<String> {
        val body = buildJsonObject {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") { addJsonObject { put("text", request.system) } }
            }
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        request.imageJpeg?.let { img ->
                            addJsonObject {
                                putJsonObject("inlineData") {
                                    put("mimeType", "image/jpeg")
                                    put("data", b64(img))
                                }
                            }
                        }
                        addJsonObject { put("text", request.text) }
                    }
                }
            }
            putJsonObject("generationConfig") { put("maxOutputTokens", request.maxTokens) }
        }
        val http = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/models/$model:streamGenerateContent?alt=sse")
            .header("x-goog-api-key", apiKey)
            .post(body.toBody())
            .build()
        return client.sse(http, listOf(apiKey)).mapNotNull { textOf(it.data) }
    }

    companion object {
        fun textOf(data: String): String? {
            val obj = runCatching { json.parseToJsonElement(data) }.getOrNull() as? JsonObject ?: return null
            obj["error"]?.let { throw LlmException(errorMessage(data)) }
            val cand = (obj["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
            val parts = ((cand["content"] as? JsonObject)?.get("parts") as? JsonArray) ?: return null
            val text = parts.mapNotNull { p ->
                val po = p as? JsonObject ?: return@mapNotNull null
                if (po["thought"]?.let { primitiveOrNull(it) } == "true") return@mapNotNull null
                po["text"]?.let { primitiveOrNull(it) }
            }.joinToString("")
            return text.ifEmpty { null }
        }
    }
}

/**
 * Replies from a script, one per call, in small chunks: a fixed list, or a
 * function of the call number and the request (so a test can read the
 * element table like a model would). For tests, the no-key demo and the
 * on-device self-test.
 */
class ScriptedProvider(
    private val script: (call: Int, request: LlmRequest) -> String,
    private val chunkDelayMs: Long = 15,
    override val displayName: String = "Demo (scripted, offline)",
    /** Simulated time to the first word, like a real model. */
    private val firstWordMs: Long = 0,
) : LlmProvider {
    constructor(replies: List<String>, chunkDelayMs: Long = 15, displayName: String = "Demo (scripted, offline)") :
        this({ n, _ -> replies.getOrElse(n) { "done \"nothing left in the script\"" } }, chunkDelayMs, displayName)

    override val host: String = "this phone"
    var calls = 0
        private set
    val requests = mutableListOf<LlmRequest>()

    override fun stream(request: LlmRequest): Flow<String> = flow {
        val reply = script(calls, request)
        calls++
        requests += request
        if (firstWordMs > 0) delay(firstWordMs)
        reply.chunked(7).forEach {
            if (chunkDelayMs > 0) delay(chunkDelayMs)
            emit(it)
        }
    }

    companion object {
        /** One reply per turn: the planner ends a turn after `open`, as it does for a real model. */
        fun demo() = ScriptedProvider(
            listOf(
                "say \"Demo mode: no model connected. Watch me open Settings and scroll.\"\nopen \"Settings\"",
                "scroll down\nwait 700\nscroll up",
                "done \"Demo finished. Add a model and key in Glider to run real tasks.\"",
            ),
            chunkDelayMs = 20,
        )

        private val ELEMENT = Regex("""^#(\d+) (\w+) "([^"]*)"""", RegexOption.MULTILINE)

        /** The first element in this turn's table whose label contains [word]. */
        fun find(request: LlmRequest, word: String, role: String? = null): Int? =
            ELEMENT.findAll(request.text).firstOrNull { m ->
                m.groupValues[3].contains(word, ignoreCase = true) && (role == null || m.groupValues[2] == role)
            }?.groupValues?.get(1)?.toInt()

        /** The self-test's done check: "no" until the dialer has been opened and closed again, then "yes". */
        fun selfTestDoneCheck(firstWordMs: Long = 0) = ScriptedProvider(
            { _, req ->
                val afterDialer = req.text.substringAfter("ok: open \"tel:5550100\"", "")
                if (afterDialer.contains("ok: back")) {
                    "YES Self-test passed: open, tap, type, back and ask all worked (confirmed by the done check)."
                } else {
                    "NO"
                }
            },
            chunkDelayMs = 5,
            displayName = "Self-test done check",
            firstWordMs = firstWordMs,
        )

        /**
         * Developer self-test on a device (type "selftest" with Demo): open, element tap, typing,
         * back, a confirmation card and done. It reads the element table, so it works on any phone.
         */
        fun selfTest(firstWordMs: Long = 0): ScriptedProvider {
            var step = 0
            var looks = 0
            return ScriptedProvider(
                { _, req ->
                    when (step) {
                        0 -> { step = 1; "open \"Settings\"" }
                        1 -> {
                            val search = find(req, "search")
                            when {
                                search != null -> { step = 2; "tap #$search" }
                                ++looks <= 3 -> "scroll up\nscroll up"
                                else -> { step = 4; "say \"Self-test: no search box found, skipping typing.\"" }
                            }
                        }
                        2 -> {
                            step = 3
                            (find(req, "", role = "field")?.let { "type #$it \"display\"" } ?: "type \"display\"") + "\nwait 800\nback"
                        }
                        3 -> { step = 4; "back" }
                        4 -> {
                            step = 5
                            "say \"Self-test: Glider asks before risky steps. Tap Continue to open the dialer (no call is made).\"\nopen \"tel:5550100\""
                        }
                        5 -> { step = 6; "back" }
                        else -> "done \"Self-test passed: open, tap, type, back and ask all worked.\""
                    }
                },
                chunkDelayMs = 10,
                displayName = "Self-test (scripted, offline)",
                firstWordMs = firstWordMs,
            )
        }

        /**
         * The offline question self-test: Glider asks what to search for, then opens Settings and
         * types the answer into its search box, so the question screen and the answer path can be
         * checked with no model.
         */
        fun selfTestQuestion(): ScriptedProvider {
            var step = 0
            var answer = ""
            return ScriptedProvider(
                { _, req ->
                    when (step) {
                        0 -> { step = 1; "ask \"What should I search for in Settings?\"" }
                        1 -> {
                            answer = Regex("""the user said "([^"]*)"""").find(req.text)?.groupValues?.get(1).orEmpty()
                            step = 2
                            "open \"Settings\""
                        }
                        2 -> find(req, "search")?.let { step = 3; "tap #$it" } ?: "scroll up"
                        3 -> {
                            step = 4
                            (find(req, "", role = "field")?.let { "type #$it \"$answer\"" } ?: "type \"$answer\"") + "\nwait 800"
                        }
                        else -> "done \"I searched Settings for $answer.\""
                    }
                },
                chunkDelayMs = 10,
                displayName = "Self-test (scripted, offline)",
            )
        }
    }
}

/**
 * The providers Glider offers and their defaults. Defaults are fast models: a phone task takes
 * several model calls, so time to first word matters more than peak reasoning. [fastModel] also
 * answers the "is the task done?" check that runs alongside each step (null: no check).
 */
enum class ProviderKind(
    val id: String,
    val title: String,
    val defaultModel: String,
    val defaultBaseUrl: String,
    val needsKey: Boolean,
    val suggestions: List<String>,
    val fastModel: String?,
) {
    ANTHROPIC(
        "anthropic", "Anthropic", "claude-haiku-5-5", "https://api.anthropic.com", true,
        listOf("claude-haiku-5-5", "claude-sonnet-5-5", "claude-opus-5-5"), "claude-haiku-5-5",
    ),
    OPENAI(
        "openai", "OpenAI", "gpt-6-luna", "https://api.openai.com/v1", true,
        listOf("gpt-6-luna"), "gpt-6-luna",
    ),
    GEMINI(
        "gemini", "Google Gemini", "gemini-3.1-flash-lite", "https://generativelanguage.googleapis.com/v1beta", true,
        listOf("gemini-3.1-flash-lite"), "gemini-3.1-flash-lite",
    ),
    OPENROUTER(
        "openrouter", "OpenRouter", "anthropic/claude-haiku-5.5", "https://openrouter.ai/api/v1", true,
        listOf("anthropic/claude-haiku-5.5", "anthropic/claude-opus-5.5", "google/gemini-3.1-flash-lite"),
        "anthropic/claude-haiku-5.5",
    ),
    OLLAMA(
        "ollama", "Ollama or LM Studio (your own server)", "qwen3-vl", "http://192.168.1.10:11434/v1", false,
        emptyList(), null,
    ),
    COMPATIBLE(
        "compatible", "Other OpenAI-compatible server", "", "https://", false,
        emptyList(), null,
    ),
    /**
     * A small model that runs on the phone itself (Gemma 4 through LiteRT-LM). The app builds it,
     * because it needs Android; it has no done check, so the phone does one model call per step.
     */
    ON_DEVICE("on-device", "On this phone (beta)", "gemma-4-e2b", "", false, listOf("gemma-4-e2b", "gemma-4-e4b"), null),
    DEMO("demo", "Demo (offline, scripted)", "demo", "", false, emptyList(), null);

    /** Runs without sending anything off the phone. */
    val offline: Boolean get() = this == DEMO || this == ON_DEVICE

    companion object {
        fun of(id: String): ProviderKind = entries.firstOrNull { it.id == id } ?: DEMO
    }
}

data class ProviderConfig(
    val kind: ProviderKind,
    val model: String,
    val apiKey: String?,
    val baseUrl: String,
)

object ProviderFactory {
    fun create(cfg: ProviderConfig, client: OkHttpClient = Http.client): LlmProvider {
        val model = cfg.model.ifBlank { cfg.kind.defaultModel }
        val base = cfg.baseUrl.ifBlank { cfg.kind.defaultBaseUrl }
        val key = cfg.apiKey?.trim()?.ifEmpty { null }
        if (cfg.kind.needsKey && key == null) throw LlmException("Add your ${cfg.kind.title} API key first.")
        if (cfg.kind == ProviderKind.ON_DEVICE) throw LlmException("The on-phone model is started by the app, not here.")
        if (cfg.kind != ProviderKind.DEMO) {
            val url = runCatching { base.toHttpUrl() }.getOrNull()
                ?: throw LlmException("\"$base\" is not a valid server address.")
            if (!url.isHttps && !isPrivateHost(url.host)) {
                throw LlmException("Glider only uses http:// for a server on your own network. Use https:// for ${url.host}.")
            }
        }
        return when (cfg.kind) {
            ProviderKind.ANTHROPIC -> AnthropicProvider(model, key!!, base, client = client)
            ProviderKind.GEMINI -> GeminiProvider(model, key!!, base, client = client)
            ProviderKind.DEMO -> ScriptedProvider.demo()
            else -> OpenAiCompatibleProvider(base, model, key, cfg.kind.title, client)
        }
    }

    /** The fast model that answers the "is it done?" check, or null when this provider has none. */
    fun doneChecker(cfg: ProviderConfig, client: OkHttpClient = Http.client): LlmProvider? {
        val fast = cfg.kind.fastModel ?: return null
        return runCatching { create(cfg.copy(model = fast), client) }.getOrNull()
    }

    /** Loopback, private IPv4 ranges, Tailscale's CGNAT range and .local names. */
    fun isPrivateHost(host: String): Boolean {
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || h == "::1" || h.endsWith(".local") || h.endsWith(".localhost")) return true
        val p = h.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return false
        return p[0] == 127 || p[0] == 10 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31) ||
            (p[0] == 100 && p[1] in 64..127) || (p[0] == 169 && p[1] == 254)
    }
}
