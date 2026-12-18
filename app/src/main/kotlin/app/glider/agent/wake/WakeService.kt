package app.glider.agent.wake

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import app.glider.agent.BuildConfig
import app.glider.agent.GliderApp
import app.glider.agent.R
import app.glider.agent.access.GliderAccessibilityService
import app.glider.agent.run.AgentController
import app.glider.agent.ui.ListenActivity
import app.glider.agent.ui.MainActivity
import app.glider.core.wake.WakeWords
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer

/**
 * "Hey Glider". While the user has it on, this foreground service listens for Glider's name with
 * a small speech model on the phone. The recognizer only knows the name's phrases (everything
 * else is "unknown"), audio stays in memory a tenth of a second at a time, and nothing is kept or
 * sent. When it hears the name it frees the microphone and opens Glider's visible listening
 * screen, exactly like the Volume Up shortcut.
 *
 * It listens only while its notification shows, and pauses during calls, with the screen off or
 * locked, while Glider itself listens, talks or works. It starts only from Glider's own screen
 * (Android allows a microphone service to start only then), so after a restart the user opens
 * Glider once.
 */
class WakeService : Service() {
    companion object {
        private const val TAG = "GliderWake"
        private const val CHANNEL = "wake"
        private const val NOTE_ID = 41
        private const val ACTION_STOP = "app.glider.agent.wake.STOP"
        private const val RATE = 16_000
        private const val COOLDOWN_MS = 4_000L

        /** True while the "Hey Glider" screen records or tests the name; it needs the microphone. */
        @Volatile var setupInProgress = false

        private val _status = MutableStateFlow(Status.OFF)
        val status: StateFlow<Status> = _status

        /** Starts listening. Call only from a visible Glider screen. */
        fun start(context: Context) {
            val s = GliderApp.settings
            if (!s.wakeWordOn || !WakeModels.isReady(context, WakeModel.of(s.wakeModel))) return
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            runCatching { context.startForegroundService(Intent(context, WakeService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeService::class.java))
        }
    }

    enum class Status { OFF, LISTENING, PAUSED }

    @Volatile private var running = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var thread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            GliderApp.settings.wakeWordOn = false
            stopSelf()
            return START_NOT_STICKY
        }
        runCatching { startForeground(NOTE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
            .onFailure {
                // Android refused (started from the background): stay off until Glider is opened.
                stopSelf()
                return START_NOT_STICKY
            }
        if (!running) {
            running = true
            thread = Thread(::listen, "glider-wake").apply { isDaemon = true; start() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        thread?.interrupt()
        _status.value = Status.OFF
        super.onDestroy()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Listening for Glider’s name", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown the whole time “Hey Glider” is on."
                setShowBadge(false)
            },
        )
        val name = GliderApp.settings.wakeName
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "wake"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, WakeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_glider_plane)
            .setContentTitle("Listening for “Hey $name”")
            .setContentText("On this phone only. Nothing is recorded or sent.")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Turn off", stop).build())
            .build()
    }

    /** Why listening should pause right now, or null to listen. */
    private fun pauseReason(): String? {
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        val audio = getSystemService(AudioManager::class.java)
        return when {
            !GliderApp.settings.wakeWordOn -> "turned off"
            !power.isInteractive -> "screen off"
            keyguard.isKeyguardLocked -> "locked"
            audio.mode != AudioManager.MODE_NORMAL -> "in a call"
            ListenActivity.active -> "Glider is listening"
            AgentController.state.value.running -> "Glider is working"
            GliderApp.voice.speaking -> "Glider is talking"
            GliderAccessibilityService.instance.value == null -> "Glider is off in Accessibility"
            setupInProgress -> "setting up the name"
            else -> null
        }
    }

    @SuppressLint("MissingPermission") // checked in start()
    private fun listen() {
        val s = GliderApp.settings
        val m = WakeModel.of(s.wakeModel)
        runCatching { LibVosk.setLogLevel(LogLevel.WARNINGS) }
        val model = runCatching { Model(WakeModels.dir(this, m).path) }.getOrElse {
            Log.w(TAG, "model did not load: ${it.message}")
            stopSelf()
            return
        }
        val phrases = WakeWords.phrases(s.wakeName, s.wakeHeard, m.hindi)
        val minConf = WakeWords.minConfidence(s.wakeSensitivity)
        val recognizer = Recognizer(model, RATE.toFloat(), WakeWords.grammar(phrases)).apply { setWords(true) }
        val bufSize = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE / 5 * 2)
        val chunk = ShortArray(RATE / 10)
        var record: AudioRecord? = null
        var quietUntil = 0L
        try {
            while (running) {
                val why = pauseReason() ?: if (SystemClock.uptimeMillis() < quietUntil) "just woke" else null
                if (why != null) {
                    if (record != null) {
                        record.stop()
                        record.release()
                        record = null
                        recognizer.reset()
                    }
                    _status.value = Status.PAUSED
                    Thread.sleep(400)
                    continue
                }
                if (record == null) {
                    record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
                    if (record.state != AudioRecord.STATE_INITIALIZED) {
                        record.release()
                        record = null
                        Thread.sleep(1_000)
                        continue
                    }
                    record.startRecording()
                    _status.value = Status.LISTENING
                }
                val n = record.read(chunk, 0, chunk.size)
                if (n <= 0) continue
                if (!recognizer.acceptWaveForm(chunk, n)) continue
                val heard = WakeWords.detect(recognizer.result, phrases, minConf) ?: continue
                if (BuildConfig.DEBUG) Log.d(TAG, "heard \"$heard\"")
                // Free the microphone first: the listening screen needs it.
                record.stop()
                record.release()
                record = null
                recognizer.reset()
                quietUntil = SystemClock.uptimeMillis() + COOLDOWN_MS
                GliderAccessibilityService.instance.value?.let { svc -> main.post { svc.startListening("wake word") } }
            }
        } catch (_: InterruptedException) {
            // stopping
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            runCatching { recognizer.close() }
            runCatching { model.close() }
            _status.value = Status.OFF
        }
    }
}
