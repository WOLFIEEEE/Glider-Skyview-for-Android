package app.glider.agent.local

import android.content.Context
import android.os.SystemClock
import android.util.Log
import app.glider.agent.BuildConfig
import app.glider.core.llm.LlmException
import app.glider.core.llm.LlmProvider
import app.glider.core.llm.LlmRequest
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.LogSeverity
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps one on-phone model loaded. Loading takes several seconds, so it stays loaded between
 * tasks and is released after a few idle minutes, or when the model is deleted. It tries the
 * graphics chip first and falls back to the processor; if the graphics chip once crashed Glider
 * while loading, later loads skip it.
 */
object OnDeviceEngine {
    private const val TAG = "GliderLocal"
    private const val IDLE_RELEASE_MS = 3 * 60_000L

    /** Room for the compact prompt, about 60 screen elements, one screenshot and the reply. */
    private const val MAX_TOKENS = 4096

    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var engine: Engine? = null
    private var loaded: LocalModel? = null
    private var idle: Job? = null

    /** "graphics chip" or "processor", once a model is loaded. */
    @Volatile var backend: String = ""
        private set

    init {
        runCatching { Engine.setNativeMinLogSeverity(if (BuildConfig.DEBUG) LogSeverity.WARNING else LogSeverity.ERROR) }
    }

    /**
     * The loaded engine for [model], loading it if needed. Loading reads gigabytes and can take
     * minutes on a slow phone, so it always runs on a background thread, whoever calls it.
     */
    suspend fun acquire(context: Context, model: LocalModel): Engine = withContext(Dispatchers.IO) { acquireLocked(context, model) }

    private suspend fun acquireLocked(context: Context, model: LocalModel): Engine = lock.withLock {
        idle?.cancel()
        engine?.let { if (loaded == model) return@withLock it }
        closeLocked()
        val path = ModelStore.file(model).path
        val prefs = context.getSharedPreferences("glider_models", Context.MODE_PRIVATE)
        val t0 = SystemClock.uptimeMillis()
        // A flag set during a graphics-chip load and cleared after it: if it is still set, that
        // load crashed the process, so this phone uses the processor.
        val gpuCrashed = prefs.getBoolean("gpu_loading", false)
        val onGpu: Engine? = if (!gpuCrashed) {
            prefs.edit().putBoolean("gpu_loading", true).commit()
            val gpu = runCatching { start(context, path, Backend.GPU()) }
            prefs.edit().putBoolean("gpu_loading", false).commit()
            gpu.onFailure { Log.w(TAG, "graphics chip unavailable, using the processor: ${it.message}") }
            gpu.getOrNull()?.also { backend = "graphics chip" }
        } else {
            null
        }
        val loadedEngine = onGpu ?: runCatching { start(context, path, Backend.CPU()) }
            .getOrElse { throw LlmException("Glider could not load ${model.title} on this phone: ${it.message}") }
            .also { backend = "processor" }
        if (BuildConfig.DEBUG) Log.d(TAG, "${model.title} loaded on the $backend in ${SystemClock.uptimeMillis() - t0} ms")
        engine = loadedEngine
        loaded = model
        loadedEngine
    }

    private fun start(context: Context, path: String, backend: Backend): Engine {
        val config = EngineConfig(
            modelPath = path,
            backend = backend,
            visionBackend = backend,
            maxNumTokens = MAX_TOKENS,
            maxNumImages = 1,
            cacheDir = context.cacheDir.path,
        )
        val e = Engine(config)
        try {
            e.initialize()
        } catch (t: Throwable) {
            runCatching { e.close() }
            throw t
        }
        return e
    }

    /** How fast [model] is on this phone: load time (when not loaded yet) and a short reply. */
    data class Speed(val loadMs: Long?, val replyMs: Long, val backend: String)

    suspend fun speedTest(context: Context, model: LocalModel): Speed = withContext(Dispatchers.IO) {
        val wasLoaded = lock.withLock { loaded == model && engine != null }
        val t0 = SystemClock.uptimeMillis()
        val e = acquire(context.applicationContext, model)
        val loadMs = if (wasLoaded) null else SystemClock.uptimeMillis() - t0
        val t1 = SystemClock.uptimeMillis()
        try {
            e.createConversation(ConversationConfig(maxOutputToken = 16)).use { it.sendMessage("Reply with one word: ready") }
        } finally {
            releaseLater()
        }
        Speed(loadMs, SystemClock.uptimeMillis() - t1, backend)
    }

    /** Loads [model] in the background, so the first step does not wait for it. */
    fun prepare(context: Context, model: LocalModel) {
        if (!ModelStore.isReady(model)) return
        scope.launch {
            runCatching { acquire(context.applicationContext, model) }
            releaseLater()
        }
    }

    /** Frees the memory after a few minutes without use. */
    fun releaseLater() {
        idle?.cancel()
        idle = scope.launch {
            delay(IDLE_RELEASE_MS)
            lock.withLock { closeLocked() }
        }
    }

    /** Frees the memory now if [model] is the loaded one (it is being deleted). */
    fun releaseIf(model: LocalModel) {
        scope.launch { lock.withLock { if (loaded == model) closeLocked() } }
    }

    private fun closeLocked() {
        runCatching { engine?.close() }
        engine = null
        loaded = null
    }
}

/**
 * Glider's model when it runs on the phone: each step is one conversation with the compact
 * prompt, the screenshot and the screen's elements. Greedy decoding, so the same screen gives the
 * same plan. Nothing is sent anywhere.
 */
class OnDeviceProvider(context: Context, private val model: LocalModel) : LlmProvider {
    private val app = context.applicationContext

    override val displayName: String = "${model.title} (on this phone)"
    override val host: String = "this phone"

    override fun warmUp() = OnDeviceEngine.prepare(app, model)

    override fun stream(request: LlmRequest): Flow<String> = flow {
        if (!ModelStore.isReady(model)) throw LlmException("${model.title} is not on this phone. Download it in Settings › Model.")
        val engine = OnDeviceEngine.acquire(app, model)
        try {
            val config = ConversationConfig(
                systemInstruction = Contents.of(request.system),
                samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 1.0),
                maxOutputToken = minOf(request.maxTokens, MAX_REPLY_TOKENS),
            )
            engine.createConversation(config).use { conversation ->
                val parts = buildList {
                    request.imageJpeg?.let { add(Content.ImageBytes(it)) }
                    add(Content.Text(request.text))
                }
                try {
                    conversation.sendMessageAsync(Contents.of(parts)).collect { message ->
                        val piece = textOf(message)
                        if (piece.isNotEmpty()) emit(piece)
                    }
                } catch (e: CancellationException) {
                    runCatching { conversation.cancelProcess() }
                    throw e
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            throw e
        } catch (e: Throwable) {
            throw LlmException("The on-phone model stopped: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            OnDeviceEngine.releaseLater()
        }
    }.flowOn(Dispatchers.IO)

    private fun textOf(message: Message): String =
        message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }

    companion object {
        /** A step is a few command lines; a cap keeps a confused small model from rambling. */
        const val MAX_REPLY_TOKENS = 384
    }
}
