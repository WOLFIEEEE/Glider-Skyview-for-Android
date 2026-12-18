package app.glider.core.input

/** How the Volume Up button starts Glider listening. */
enum class VolumeShortcut { OFF, HOLD, DOUBLE_PRESS }

/** What the app should do after a Volume Up event. */
enum class ShortcutEffect {
    /** Start listening for a task. */
    LISTEN,

    /** Raise the volume by one step, as the press would have done without Glider. */
    VOLUME_UP,
}

/**
 * The answer to one event: [consume] says whether Android should drop the key event (Glider
 * handles it), [effects] are what to do now, and [wakeAt] (uptime ms) asks for a [VolumeUpShortcut.wake]
 * call at that time, when a decision depends on nothing else happening first.
 */
data class KeyDecision(
    val consume: Boolean,
    val effects: List<ShortcutEffect> = emptyList(),
    val wakeAt: Long? = null,
)

/**
 * Turns Volume Up presses into "start listening" without taking the button away from the volume:
 *
 * * [VolumeShortcut.HOLD]: hold for [holdMs] to listen; a shorter press raises the volume once
 *   when released.
 * * [VolumeShortcut.DOUBLE_PRESS]: two presses within [doubleMs] to listen; a single press raises
 *   the volume once [doubleMs] after it is released; holding the first press raises the volume
 *   as it repeats, as usual.
 *
 * The app decides when the shortcut applies at all (screen on and unlocked, no call, no task
 * running); outside those times it calls [reset] and lets the event through. Pure logic, driven
 * by uptime timestamps, so it can be tested without a phone.
 */
class VolumeUpShortcut(
    private val mode: VolumeShortcut,
    private val holdMs: Long = 450,
    private val doubleMs: Long = 350,
) {
    private sealed interface State {
        data object Idle : State
        data class Holding(val since: Long) : State
        data object Fired : State
        data object FirstDown : State
        data object Ramping : State
        data class WaitingSecond(val firstUpAt: Long) : State
        data object SecondDown : State
    }

    private var state: State = State.Idle

    private val pass = KeyDecision(consume = false)

    /** Forgets any press in progress. */
    fun reset() {
        state = State.Idle
    }

    /** Volume Up went down; [repeat] is Android's repeat count (0 for the first event). */
    fun down(now: Long, repeat: Int): KeyDecision = when (mode) {
        VolumeShortcut.OFF -> pass
        VolumeShortcut.HOLD -> holdDown(now, repeat)
        VolumeShortcut.DOUBLE_PRESS -> doubleDown(now, repeat)
    }

    /** Volume Up came up. */
    fun up(now: Long): KeyDecision = when (mode) {
        VolumeShortcut.OFF -> pass
        VolumeShortcut.HOLD -> when (state) {
            is State.Holding -> {
                state = State.Idle
                KeyDecision(true, listOf(ShortcutEffect.VOLUME_UP))
            }
            State.Fired -> {
                state = State.Idle
                KeyDecision(true)
            }
            else -> {
                state = State.Idle
                pass
            }
        }
        VolumeShortcut.DOUBLE_PRESS -> when (state) {
            State.FirstDown -> {
                state = State.WaitingSecond(now)
                KeyDecision(true, wakeAt = now + doubleMs)
            }
            State.SecondDown, State.Ramping -> {
                state = State.Idle
                KeyDecision(true)
            }
            else -> {
                state = State.Idle
                pass
            }
        }
    }

    /** The time asked for in [KeyDecision.wakeAt] has come. */
    fun wake(now: Long): KeyDecision {
        val s = state
        return when {
            s is State.Holding && now - s.since >= holdMs -> {
                state = State.Fired
                KeyDecision(true, listOf(ShortcutEffect.LISTEN))
            }
            s is State.WaitingSecond && now - s.firstUpAt >= doubleMs -> {
                state = State.Idle
                KeyDecision(true, listOf(ShortcutEffect.VOLUME_UP))
            }
            else -> KeyDecision(true)
        }
    }

    private fun holdDown(now: Long, repeat: Int): KeyDecision {
        val s = state
        return when {
            repeat == 0 || s == State.Idle -> {
                state = State.Holding(now)
                KeyDecision(true, wakeAt = now + holdMs)
            }
            s is State.Holding && now - s.since >= holdMs -> {
                state = State.Fired
                KeyDecision(true, listOf(ShortcutEffect.LISTEN))
            }
            else -> KeyDecision(true)
        }
    }

    private fun doubleDown(now: Long, repeat: Int): KeyDecision {
        val s = state
        return when {
            repeat > 0 && (s == State.FirstDown || s == State.Ramping) -> {
                // Held like a normal volume press: let the volume keep rising.
                state = State.Ramping
                KeyDecision(true, listOf(ShortcutEffect.VOLUME_UP))
            }
            repeat > 0 -> KeyDecision(true)
            s is State.WaitingSecond && now - s.firstUpAt <= doubleMs -> {
                state = State.SecondDown
                KeyDecision(true, listOf(ShortcutEffect.LISTEN))
            }
            s is State.WaitingSecond -> {
                // Too slow for a double press: the first press was a volume press after all.
                state = State.FirstDown
                KeyDecision(true, listOf(ShortcutEffect.VOLUME_UP))
            }
            else -> {
                state = State.FirstDown
                KeyDecision(true)
            }
        }
    }
}
