package app.glider.agent.wake

import android.content.Context
import app.glider.core.llm.Http
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

/**
 * The small speech models "Hey Glider" can listen with (Vosk, Apache 2.0, from alphacephei.com).
 * Each is pinned to its published size and SHA-256 and checked before use.
 */
enum class WakeModel(
    val title: String,
    val folder: String,
    val sizeBytes: Long,
    val sha256: String,
    val hindi: Boolean,
) {
    ENGLISH_INDIA("English (India)", "vosk-model-small-en-in-0.4", 37_573_330, "20663dcac4d5cb783a579c54d98339344a688e4ec6e1b4a4b059fd1235454cc7", false),
    HINDI("Hindi", "vosk-model-small-hi-0.22", 44_458_845, "7c50a10866889f0ac21d912c20537a055a597ed09fc1d3e5bcd798f9f0017e48", true),
    ;

    val url: String get() = "https://alphacephei.com/vosk/models/$folder.zip"
    val sizeText: String get() = "%d MB".format(sizeBytes / 1_000_000)

    companion object {
        fun of(id: String): WakeModel = entries.firstOrNull { it.name == id } ?: ENGLISH_INDIA
    }
}

sealed interface WakeModelState {
    data object Missing : WakeModelState
    data class Downloading(val done: Long, val total: Long) : WakeModelState
    data object Unpacking : WakeModelState
    data object Ready : WakeModelState
    data class Failed(val message: String) : WakeModelState
}

object WakeModels {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<WakeModel, Job>()
    private val _states = MutableStateFlow<Map<WakeModel, WakeModelState>>(emptyMap())
    val states: StateFlow<Map<WakeModel, WakeModelState>> = _states

    private fun root(context: Context) = File(context.filesDir, "wake")
    fun dir(context: Context, m: WakeModel) = File(root(context), m.folder)
    private fun marker(context: Context, m: WakeModel) = File(root(context), "${m.folder}.verified")

    fun isReady(context: Context, m: WakeModel) = marker(context, m).isFile && File(dir(context, m), "am").isDirectory

    fun state(context: Context, m: WakeModel): WakeModelState =
        _states.value[m] ?: if (isReady(context, m)) WakeModelState.Ready else WakeModelState.Missing

    private fun set(m: WakeModel, s: WakeModelState) {
        _states.value = _states.value + (m to s)
    }

    /** Downloads, checks and unpacks [m] in the background; [states] reports progress. */
    fun download(context: Context, m: WakeModel) {
        if (jobs[m]?.isActive == true) return
        val app = context.applicationContext
        jobs[m] = scope.launch {
            val zip = File(root(app), "${m.folder}.zip.download")
            try {
                root(app).mkdirs()
                fetch(m, zip)
                set(m, WakeModelState.Unpacking)
                unzip(zip, root(app), m.folder)
                marker(app, m).writeText(m.sha256)
                set(m, WakeModelState.Ready)
            } catch (e: kotlinx.coroutines.CancellationException) {
                set(m, WakeModelState.Missing)
                throw e
            } catch (e: Exception) {
                dir(app, m).deleteRecursively()
                set(m, WakeModelState.Failed(e.message ?: "The download failed."))
            } finally {
                zip.delete()
            }
        }
    }

    fun cancel(m: WakeModel) {
        jobs.remove(m)?.cancel()
    }

    fun delete(context: Context, m: WakeModel) {
        cancel(m)
        marker(context, m).delete()
        dir(context, m).deleteRecursively()
        set(m, WakeModelState.Missing)
    }

    private suspend fun fetch(m: WakeModel, out: File) {
        val request = Request.Builder().url(m.url).build()
        Http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw Exception("The model server answered ${response.code}. Try again later.")
            val body = response.body ?: throw Exception("The model server sent nothing.")
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            var lastReport = 0L
            body.byteStream().use { input ->
                out.outputStream().use { file ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        file.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        if (done - lastReport > 512 * 1024) {
                            lastReport = done
                            set(m, WakeModelState.Downloading(done, m.sizeBytes))
                        }
                        if (done > m.sizeBytes) throw Exception("The download is larger than expected, so Glider did not use it.")
                    }
                }
            }
            if (done != m.sizeBytes) throw Exception("The download stopped early. Try again.")
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            if (hex != m.sha256) throw Exception("The download did not match the published model, so Glider deleted it.")
        }
    }

    /** Unpacks only entries under [folder], refusing any path that would leave [into]. */
    private suspend fun unzip(zip: File, into: File, folder: String) {
        val base = into.canonicalFile
        File(into, folder).deleteRecursively()
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                coroutineContext.ensureActive()
                val entry = z.nextEntry ?: break
                val target = File(into, entry.name).canonicalFile
                if (!target.path.startsWith(base.path + File.separator) || !entry.name.startsWith("$folder/")) continue
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { z.copyTo(it) } // also creates empty files
                }
            }
        }
    }
}
