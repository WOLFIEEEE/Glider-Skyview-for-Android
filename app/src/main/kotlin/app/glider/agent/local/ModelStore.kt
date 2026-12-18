package app.glider.agent.local

import android.app.DownloadManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Where an on-phone model stands. */
sealed interface ModelState {
    data object Missing : ModelState

    /** [waitingForWifi]: Android holds the download until the phone is on Wi-Fi. */
    data class Downloading(val done: Long, val total: Long, val waitingForWifi: Boolean, val retrying: Boolean) : ModelState

    /** Checking the downloaded file against its published SHA-256. */
    data class Checking(val done: Long, val total: Long) : ModelState
    data object Ready : ModelState
    data class Failed(val message: String) : ModelState
}

/**
 * Downloads, checks and removes the on-phone models. Downloads go through Android's download
 * manager, Wi-Fi only, into Glider's own app storage (other apps cannot read it; uninstalling Glider
 * removes it). A model is used only after its SHA-256 matches the published one.
 */
object ModelStore {
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watcher: Job? = null
    private val _states = MutableStateFlow<Map<LocalModel, ModelState>>(emptyMap())

    val states: StateFlow<Map<LocalModel, ModelState>> = _states

    private val prefs by lazy { app.getSharedPreferences("glider_models", Context.MODE_PRIVATE) }
    private val downloads by lazy { app.getSystemService(DownloadManager::class.java) }

    fun init(context: Context) {
        app = context.applicationContext
        _states.value = LocalModel.entries.associateWith { m ->
            when {
                isReady(m) -> ModelState.Ready
                prefs.contains(key(m)) -> ModelState.Downloading(0, m.sizeBytes, waitingForWifi = false, retrying = false)
                else -> ModelState.Missing
            }
        }
        if (LocalModel.entries.any { prefs.contains(key(it)) }) watch()
    }

    private fun dir(): File = File(app.getExternalFilesDir(null) ?: app.filesDir, "models").apply { mkdirs() }
    fun file(m: LocalModel) = File(dir(), m.fileName)
    private fun part(m: LocalModel) = File(dir(), m.fileName + ".download")
    private fun marker(m: LocalModel) = File(dir(), m.fileName + ".verified")
    private fun key(m: LocalModel) = "download_${m.id}"

    /** The file is there, has the published size, and passed the SHA-256 check. */
    fun isReady(m: LocalModel): Boolean {
        val f = file(m)
        return f.isFile && f.length() == m.sizeBytes && runCatching { marker(m).readText() == m.sha256 }.getOrDefault(false)
    }

    fun state(m: LocalModel): ModelState = _states.value[m] ?: ModelState.Missing

    private fun set(m: LocalModel, s: ModelState) = _states.update { it + (m to s) }

    /** Starts (or restarts) the download over Wi-Fi; returns a problem to show instead, or null. */
    fun download(m: LocalModel): String? {
        if (isReady(m)) return null
        if (prefs.contains(key(m))) return null // already downloading
        if (!PhoneCheck.of(app).hasRoomFor(m)) return "Not enough free storage: ${m.title} needs ${m.sizeText} and some room to spare."
        part(m).delete()
        val request = DownloadManager.Request(Uri.parse(m.url))
            .setTitle("Glider: ${m.title}")
            .setDescription("On-phone model for Glider (${m.sizeText})")
            .setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI)
            .setAllowedOverMetered(false)
            .setAllowedOverRoaming(false)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationUri(Uri.fromFile(part(m)))
        val id = runCatching { downloads.enqueue(request) }.getOrElse { return "Android could not start the download: ${it.message}" }
        prefs.edit().putLong(key(m), id).apply()
        set(m, ModelState.Downloading(0, m.sizeBytes, waitingForWifi = false, retrying = false))
        watch()
        return null
    }

    fun cancel(m: LocalModel) {
        val id = prefs.getLong(key(m), -1)
        if (id >= 0) runCatching { downloads.remove(id) }
        prefs.edit().remove(key(m)).apply()
        part(m).delete()
        set(m, if (isReady(m)) ModelState.Ready else ModelState.Missing)
    }

    /** Removes the model from the phone. */
    fun delete(m: LocalModel) {
        cancel(m)
        OnDeviceEngine.releaseIf(m)
        file(m).delete()
        marker(m).delete()
        set(m, ModelState.Missing)
    }

    /** Follows active downloads until they finish, then checks each file. */
    private fun watch() {
        if (watcher?.isActive == true) return
        watcher = scope.launch {
            while (isActive) {
                val active = LocalModel.entries.filter { prefs.contains(key(it)) }
                if (active.isEmpty()) break
                active.forEach { poll(it) }
                delay(700)
            }
        }
    }

    private suspend fun poll(m: LocalModel) {
        val id = prefs.getLong(key(m), -1)
        val cursor = runCatching { downloads.query(DownloadManager.Query().setFilterById(id)) }.getOrNull()
        if (cursor == null || !cursor.moveToFirst()) {
            cursor?.close()
            prefs.edit().remove(key(m)).apply()
            set(m, ModelState.Failed("The download was cancelled."))
            return
        }
        val status: Int
        val reason: Int
        val done: Long
        val total: Long
        cursor.use {
            status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
            done = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)).takeIf { t -> t > 0 } ?: m.sizeBytes
        }
        when (status) {
            DownloadManager.STATUS_SUCCESSFUL -> {
                prefs.edit().remove(key(m)).apply()
                verify(m)
            }
            DownloadManager.STATUS_FAILED -> {
                prefs.edit().remove(key(m)).apply()
                runCatching { downloads.remove(id) }
                part(m).delete()
                set(m, ModelState.Failed(failure(reason)))
            }
            DownloadManager.STATUS_PAUSED -> set(
                m,
                ModelState.Downloading(
                    done, total,
                    waitingForWifi = reason == DownloadManager.PAUSED_QUEUED_FOR_WIFI || reason == DownloadManager.PAUSED_WAITING_FOR_NETWORK,
                    retrying = reason == DownloadManager.PAUSED_WAITING_TO_RETRY,
                ),
            )
            // Pending: Android holds the download until there is Wi-Fi that works (not metered, and
            // its internet check passed). Say so, rather than showing a download stuck at 0.
            else -> set(m, ModelState.Downloading(done, total, waitingForWifi = status == DownloadManager.STATUS_PENDING && !hasWorkingWifi(), retrying = false))
        }
    }

    /** True when the phone is on a network the download may use: unmetered, with working internet. */
    private fun hasWorkingWifi(): Boolean = runCatching {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }.getOrDefault(true)

    /** Compares the file with the published SHA-256, then makes it the model file. */
    private suspend fun verify(m: LocalModel) = withContext(Dispatchers.IO) {
        val f = part(m)
        if (!f.isFile || f.length() != m.sizeBytes) {
            f.delete()
            set(m, ModelState.Failed("The download was incomplete. Try again."))
            return@withContext
        }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(4 * 1024 * 1024)
        var read = 0L
        var reported = 0L
        f.inputStream().use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                read += n
                if (read - reported > 64L * 1024 * 1024) {
                    reported = read
                    set(m, ModelState.Checking(read, m.sizeBytes))
                }
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        if (hex != m.sha256) {
            f.delete()
            set(m, ModelState.Failed("The download was damaged, so Glider deleted it. Try again."))
            return@withContext
        }
        file(m).delete()
        if (!f.renameTo(file(m))) {
            set(m, ModelState.Failed("Could not save the model. Try again."))
            return@withContext
        }
        marker(m).writeText(m.sha256)
        set(m, ModelState.Ready)
    }

    private fun failure(reason: Int): String = when (reason) {
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough free storage. Free some space and try again."
        DownloadManager.ERROR_CANNOT_RESUME, DownloadManager.ERROR_HTTP_DATA_ERROR -> "The connection broke off. Try again on Wi-Fi."
        DownloadManager.ERROR_DEVICE_NOT_FOUND, DownloadManager.ERROR_FILE_ERROR -> "Android could not save the file. Try again."
        in 400..599 -> "The download server answered $reason. Try again later."
        else -> "The download failed. Try again on Wi-Fi."
    }
}
