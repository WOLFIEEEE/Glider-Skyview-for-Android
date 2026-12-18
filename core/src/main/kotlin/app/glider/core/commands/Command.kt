package app.glider.core.commands

/**
 * One line the planner wrote, parsed. Coordinates are pixels in the screenshot
 * the model saw (origin top-left); the device maps them to the screen.
 */
sealed interface Command {
    /** The line as the model wrote it, for logs and the next turn's history. */
    val source: String

    /** A command that posts input or changes what is on the device. Every one passes the safety gate. */
    sealed interface Acting : Command

    data class Tap(val at: Target, override val source: String) : Acting
    data class LongPress(val at: Target, override val source: String) : Acting
    data class DoubleTap(val at: Target, override val source: String) : Acting
    data class Swipe(
        val x1: Int,
        val y1: Int,
        val x2: Int,
        val y2: Int,
        val durationMs: Long,
        override val source: String,
    ) : Acting

    data class Scroll(val direction: Direction, val element: Int?, override val source: String) : Acting

    /** Replaces the text of field [element], or of the focused field when null. */
    data class Type(val text: String, val element: Int?, override val source: String) : Acting
    data class Clear(val element: Int, override val source: String) : Acting

    /** The keyboard's action key (search, go, next, send). */
    data class Enter(override val source: String) : Acting
    data class Global(val action: GlobalAction, override val source: String) : Acting

    /** An app by name or package, or a URL. */
    data class Open(val target: String, override val source: String) : Acting

    /**
     * A call to a contact, by the name the user used. [via] is the app the model named, or null
     * for the user's preference. [contact] is filled in once Glider has found the person.
     */
    data class Call(
        val name: String,
        val video: Boolean,
        val via: CallVia?,
        override val source: String,
        val contact: Contact? = null,
    ) : Acting

    /** A phone control Glider works directly, with no screen to tap: volume, torch, brightness. */
    data class Device(val action: DeviceAction, override val source: String) : Acting

    /** Glider says the time or the date, worked out on the phone. */
    data class Tell(val what: TellWhat, override val source: String) : Command

    /** Opens a chat with a contact with [text] written in, ready to send; sending is a separate tap. */
    data class Message(
        val name: String,
        val text: String,
        val via: MessageVia?,
        override val source: String,
        val contact: Contact? = null,
    ) : Acting

    data class Wait(val ms: Long, override val source: String) : Command
    data class Say(val text: String, override val source: String) : Command

    /** A question for the user, spoken and shown; their answer comes back in the next turn. */
    data class Ask(val text: String, override val source: String) : Command
    data class Note(val text: String, override val source: String) : Command
    data class Done(val summary: String, override val source: String) : Command
}

sealed interface Target {
    data class Point(val x: Int, val y: Int) : Target
    data class Ref(val id: Int) : Target
}

enum class Direction { UP, DOWN, LEFT, RIGHT }

enum class GlobalAction { BACK, HOME, RECENTS, NOTIFICATIONS, QUICK_SETTINGS }

enum class DeviceAction { VOLUME_UP, VOLUME_DOWN, TORCH_ON, TORCH_OFF, BRIGHTER, DIMMER }

enum class TellWhat { TIME, DATE }

/** How a call is placed. */
enum class CallVia(val title: String) { PHONE("a normal phone call"), WHATSAPP("WhatsApp") }

/** Which app a message is written in. */
enum class MessageVia(val title: String) { WHATSAPP("WhatsApp"), SMS("Messages (SMS)") }

/** A person in the phone's contacts. Glider reads them when needed and keeps no copy. */
data class Contact(val id: String, val name: String, val nicknames: List<String> = emptyList())
