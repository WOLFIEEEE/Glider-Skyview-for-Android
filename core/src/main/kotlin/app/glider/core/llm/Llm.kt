package app.glider.core.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One planner call: a system prompt, this turn's text and screenshot. */
class LlmRequest(
    val system: String,
    val text: String,
    val imageJpeg: ByteArray?,
    val maxTokens: Int = 16_000,
)

/** A model that streams text. Cancelling the collecting coroutine cancels the HTTP call. */
interface LlmProvider {
    /** For logs and the disclosure screen, e.g. "Anthropic (claude-opus-5-5)". */
    val displayName: String

    /** The host that receives the screen and the task, for the disclosure. */
    val host: String

    fun stream(request: LlmRequest): Flow<String>

    /** Opens the connection (DNS, TLS) ahead of the first request. Sends no key and no data. */
    fun warmUp() {}
}

class LlmException(
    message: String,
    val status: Int? = null,
    val retryable: Boolean = false,
) : Exception(message)

internal val json = Json { ignoreUnknownKeys = true }

internal val JSON_MEDIA = "application/json".toMediaType()

fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(90, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .build()

/** One client for the whole app, so every task and the done check reuse warm connections. */
object Http {
    val client: OkHttpClient by lazy { defaultHttpClient() }

    /** A HEAD request to the server's root, answered or not, leaves a ready connection in the pool. */
    fun warm(baseUrl: String, client: OkHttpClient = this.client) {
        val url = runCatching { baseUrl.toHttpUrl().newBuilder().encodedPath("/").query(null).build() }.getOrNull() ?: return
        client.newCall(Request.Builder().url(url).head().build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: java.io.IOException) = Unit
            override fun onResponse(call: Call, response: Response) = response.close()
        })
    }
}

internal fun JsonObject.toBody() = toString().toRequestBody(JSON_MEDIA)

/** A server-sent event. */
data class SseEvent(val event: String?, val data: String)

/** Line-by-line server-sent-events parser. */
class SseParser {
    private var event: String? = null
    private val data = StringBuilder()
    private var hasData = false

    /** Feed one line (without its newline); returns an event when a blank line ends one. */
    fun feedLine(line: String): SseEvent? {
        if (line.isEmpty()) return flush()
        if (line.startsWith(":")) return null
        val colon = line.indexOf(':')
        val field = if (colon < 0) line else line.substring(0, colon)
        var value = if (colon < 0) "" else line.substring(colon + 1)
        if (value.startsWith(" ")) value = value.substring(1)
        when (field) {
            "event" -> event = value
            "data" -> {
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
            }
        }
        return null
    }

    fun flush(): SseEvent? {
        val out = if (hasData) SseEvent(event, data.toString()) else null
        event = null
        data.setLength(0)
        hasData = false
        return out
    }
}

/** POSTs [request] and emits its server-sent events; HTTP errors become [LlmException] with secrets scrubbed. */
internal fun OkHttpClient.sse(request: Request, secrets: List<String>): Flow<SseEvent> = flow {
    val call = newCall(request)
    val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
    try {
        call.execute().use { response ->
            if (!response.isSuccessful) {
                val body = runCatching { response.peekBody(4_096).string() }.getOrDefault("")
                throw LlmException(
                    "HTTP ${response.code}: ${scrub(errorMessage(body), secrets)}",
                    status = response.code,
                    retryable = response.code == 429 || response.code >= 500,
                )
            }
            val source = response.body.source()
            val parser = SseParser()
            while (true) {
                val line = source.readUtf8Line() ?: break
                parser.feedLine(line)?.let { emit(it) }
            }
            parser.flush()?.let { emit(it) }
        }
    } finally {
        handle?.dispose()
    }
}.flowOn(Dispatchers.IO)

/** Runs a call without blocking a thread; cancelling the coroutine cancels the call. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: java.io.IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}

/** The provider's own error message from a JSON error body, else the body itself. */
internal fun errorMessage(body: String): String {
    val parsed = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return body.take(300)
    val err = parsed["error"]
    val msg = when (err) {
        is JsonObject -> (err["message"] ?: err["type"])?.let { primitiveOrNull(it) }
        null -> null
        else -> primitiveOrNull(err)
    } ?: (parsed["message"])?.let { primitiveOrNull(it) }
    return (msg ?: body).take(300)
}

internal fun primitiveOrNull(e: JsonElement): String? = runCatching { e.jsonPrimitive.content }.getOrNull()

internal fun scrub(text: String, secrets: List<String>): String =
    secrets.filter { it.length >= 8 }.fold(text) { acc, s -> acc.replace(s, "[key]") }
