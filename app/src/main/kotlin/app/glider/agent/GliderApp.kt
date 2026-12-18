package app.glider.agent

import android.app.Application
import app.glider.agent.local.ModelStore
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

        /** The application, for components that outlive any screen (the on-phone model). */
        lateinit var instance: GliderApp
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = SettingsStore(this)
        ModelStore.init(this)
        history = TaskHistory(this)
        voice = Voice(this)
    }
}
