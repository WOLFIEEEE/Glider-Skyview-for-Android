package app.glider.agent

import android.app.Application
import app.glider.agent.run.TaskHistory
import app.glider.agent.settings.SettingsStore
import app.glider.agent.voice.Voice

class GliderApp : Application() {
    companion object {
        lateinit var settings: SettingsStore
            private set
        lateinit var history: TaskHistory
            private set
        lateinit var voice: Voice
            private set
    }

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        history = TaskHistory(this)
        voice = Voice(this)
    }
}
