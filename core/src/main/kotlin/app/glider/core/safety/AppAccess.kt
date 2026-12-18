package app.glider.core.safety

import app.glider.core.commands.CallVia
import app.glider.core.commands.MessageVia

/**
 * The apps Glider may use, when the user limits it to a few. [packages] null means every app.
 * The app side fills in which allowed app is the phone, WhatsApp and the SMS app, because their
 * package names differ between phones.
 */
data class AppAccess(
    val packages: Set<String>? = null,
    /** The allowed apps' names, for messages and the prompt. */
    val names: List<String> = emptyList(),
    val phone: Boolean = false,
    val whatsapp: Boolean = false,
    val sms: Boolean = false,
) {
    val limited: Boolean get() = packages != null

    /** The allowed apps as words, e.g. "YouTube, WhatsApp and Phone". */
    val list: String
        get() = when (names.size) {
            0 -> "no apps"
            1 -> names[0]
            else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
        }

    /** True when Glider may act on a screen of [pkg]. Android's own permission dialogs always count. */
    fun allows(pkg: String): Boolean = packages == null || pkg in packages || pkg in SYSTEM_DIALOGS

    /** True when `open "[target]"` names an allowed app (by name or package). Web pages are not. */
    fun allowsOpen(target: String): Boolean {
        if (packages == null) return true
        val t = target.trim()
        return t in packages || names.any { it.equals(t, ignoreCase = true) }
    }

    fun allowsCall(via: CallVia): Boolean = packages == null || if (via == CallVia.PHONE) phone else whatsapp

    fun allowsMessage(via: MessageVia): Boolean = packages == null || if (via == MessageVia.WHATSAPP) whatsapp else sms

    companion object {
        val ALL = AppAccess()

        /** Android's permission and "open with" dialogs, which appear over an allowed app. */
        val SYSTEM_DIALOGS = setOf("android", "com.android.permissioncontroller", "com.google.android.permissioncontroller")
    }
}
