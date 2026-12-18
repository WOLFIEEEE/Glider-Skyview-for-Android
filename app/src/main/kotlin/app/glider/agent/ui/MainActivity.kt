package app.glider.agent.ui

import app.glider.agent.wake.WakeService
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import app.glider.agent.GliderApp
import app.glider.agent.access.GliderAccessibilityService
import app.glider.agent.run.AgentController
import app.glider.agent.ui.theme.GliderTheme

/** Glider's screens, as a simple back stack. */
sealed interface Route {
    data object Welcome : Route
    data object OnboardModel : Route
    data object OnboardPrivacy : Route
    data object Home : Route
    data object AllTasks : Route
    data class Task(val id: Long) : Route
    data object Settings : Route
    data object Model : Route
    data object Checker : Route
    data object Shortcuts : Route
    data object Privacy : Route
    data object About : Route
    data object OnScreen : Route
    data object Apps : Route
    data object People : Route
    data object Wake : Route
    data object FamilyLock : Route
    data object Phrasebook : Route
    data class PhraseEdit(val index: Int, val kind: app.glider.core.phrases.Phrase.Kind, val prefill: String? = null) : Route
}

class MainActivity : ComponentActivity() {
    companion object {
        /** True while Glider's main screen is in front (the bubble stays hidden then). */
        @Volatile var inFront = false
            private set
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_ROUTE = "route"
    }

    private val stack = mutableStateOf<List<Route>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        stack.value = listOf(if (GliderApp.settings.onboarded) Route.Home else Route.Welcome)
        route(intent)
        setContent { GliderTheme { Screens() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        route(intent)
    }

    override fun onResume() {
        super.onResume()
        AgentController.prewarm()
        inFront = true
        // "Hey Glider" can start only while Glider is on screen: pick it up again after a restart.
        WakeService.start(this)
        GliderAccessibilityService.instance.value?.overlay?.appOpen(true)
    }

    override fun onPause() {
        super.onPause()
        inFront = false
        GliderAccessibilityService.instance.value?.overlay?.appOpen(false)
    }

    /** "View steps" from the finish message, or "Change" from the quick prompt. */
    private fun route(intent: Intent?) {
        val id = intent?.getLongExtra(EXTRA_TASK_ID, 0L) ?: 0L
        if (id != 0L) stack.value = listOf(Route.Home, Route.Task(id))
        when (intent?.getStringExtra(EXTRA_ROUTE)) {
            "model" -> stack.value = listOf(Route.Home, Route.Settings, Route.Model)
            "wake" -> stack.value = listOf(Route.Home, Route.Settings, Route.Wake)
        }
    }

    private fun push(r: Route) {
        stack.value = stack.value + r
    }

    private fun pop() {
        if (stack.value.size > 1) stack.value = stack.value.dropLast(1)
    }

    private fun reset(r: Route) {
        stack.value = listOf(r)
    }

    /** A task started: get out of the way so Glider sees the app the user wants. */
    private fun started() {
        moveTaskToBack(true)
    }

    @Composable
    private fun Screens() {
        val routes = stack.value
        BackHandler(enabled = routes.size > 1) { pop() }
        when (val r = routes.last()) {
            Route.Welcome -> WelcomeScreen(onContinue = { push(Route.OnboardModel) })
            Route.OnboardModel -> ModelScreen(onBack = { pop() }, onboarding = true, onContinue = { push(Route.OnboardPrivacy) })
            Route.OnboardPrivacy -> PrivacyScreen(onBack = { pop() }, onboarding = true, onDone = { reset(Route.Home) })
            Route.Home -> HomeScreen(
                onSettings = { push(Route.Settings) },
                onTask = { push(Route.Task(it)) },
                onAllTasks = { push(Route.AllTasks) },
                onStarted = { started() },
            )
            Route.AllTasks -> AllTasksScreen(onBack = { pop() }, onTask = { push(Route.Task(it)) })
            is Route.Task -> TaskScreen(r.id, onBack = { pop() }, onStarted = { started() })
            Route.Settings -> PinGate(onBack = { pop() }) {
                SettingsScreen(
                    onBack = { pop() },
                    onModel = { push(Route.Model) },
                    onChecker = { push(Route.Checker) },
                    onShortcuts = { push(Route.Shortcuts) },
                    onPrivacy = { push(Route.Privacy) },
                    onAbout = { push(Route.About) },
                    onOpen = { push(it) },
                )
            }
            Route.OnScreen -> OnScreenScreen(onBack = { pop() })
            Route.Apps -> AppsScreen(onBack = { pop() })
            Route.People -> PeopleScreen(onBack = { pop() })
            Route.Wake -> WakeScreen(onBack = { pop() })
            Route.FamilyLock -> FamilyLockScreen(onBack = { pop() })
            Route.Phrasebook -> PhrasebookScreen(onBack = { pop() }, onEdit = { i, k, text -> push(Route.PhraseEdit(i, k, text)) })
            is Route.PhraseEdit -> PhraseEditScreen(r.index, r.kind, r.prefill, onBack = { pop() })
            Route.Model -> ModelScreen(onBack = { pop() })
            Route.Checker -> CheckerScreen(onBack = { pop() })
            Route.Shortcuts -> ShortcutsScreen(onBack = { pop() })
            Route.Privacy -> PrivacyScreen(onBack = { pop() })
            Route.About -> AboutScreen(onBack = { pop() }, onStarted = { started() })
        }
    }
}
