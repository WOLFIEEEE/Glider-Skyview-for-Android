package app.glider.agent.people

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.ContactsContract
import android.provider.Telephony
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import app.glider.agent.GliderApp
import app.glider.agent.access.Apps
import app.glider.agent.settings.SettingsStore
import app.glider.core.agent.ExecResult
import app.glider.core.commands.CallVia
import app.glider.core.commands.Contact
import app.glider.core.commands.MessageVia
import app.glider.core.safety.AppAccess
import java.net.URLEncoder

/**
 * The phone's contacts, read when a call or message needs them. Glider keeps no copy: names
 * stay in Android's contacts, and only the user's own nicknames are stored by Glider.
 */
object Contacts {
    @Volatile private var cache: Pair<Long, List<Contact>>? = null

    fun allowed(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** The contacts read last, if any, without reading them again (for speech hints). */
    fun peek(): List<Contact>? = cache?.second

    /** Everyone with a phone number, with the user's nicknames; null without the permission. */
    fun all(context: Context): List<Contact>? {
        if (!allowed(context)) return null
        cache?.let { (at, list) -> if (SystemClock.uptimeMillis() - at < 30_000) return withNicknames(list) }
        val list = runCatching {
            context.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                "${ContactsContract.Contacts.HAS_PHONE_NUMBER} = 1", null, null,
            )?.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val name = c.getString(1)?.trim().orEmpty()
                        if (name.isNotEmpty()) add(Contact(c.getLong(0).toString(), name))
                    }
                }
            }
        }.getOrNull() ?: emptyList()
        cache = SystemClock.uptimeMillis() to list
        return withNicknames(list)
    }

    private fun withNicknames(list: List<Contact>): List<Contact> {
        val nicks = GliderApp.settings.nicknames.groupBy({ it.contactId }, { it.nick })
        return if (nicks.isEmpty()) list else list.map { c -> nicks[c.id]?.let { c.copy(nicknames = it) } ?: c }
    }

    /** The number to call or write to: the primary one, else a mobile, else the first. */
    fun number(context: Context, contactId: String): String? = runCatching {
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.TYPE,
            ),
            "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?", arrayOf(contactId), null,
        )?.use { c ->
            val rows = buildList { while (c.moveToNext()) add(Triple(c.getString(0), c.getInt(1) == 1, c.getInt(2))) }
            (rows.firstOrNull { it.second } ?: rows.firstOrNull { it.third == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE } ?: rows.firstOrNull())?.first
        }
    }.getOrNull()

    /** WhatsApp's own entry for this person ("Voice call +91…", "Video call +91…"), if it made one. */
    fun whatsappEntry(context: Context, contactId: String, video: Boolean): Long? = runCatching {
        val mime = if (video) WHATSAPP_VIDEO else WHATSAPP_VOICE
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data._ID),
            "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?", arrayOf(contactId, mime), null,
        )?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
    }.getOrNull()

    const val WHATSAPP = "com.whatsapp"
    const val WHATSAPP_VOICE = "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
    const val WHATSAPP_VIDEO = "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
}

/** Places calls and opens chats for the `call` and `message` commands, after the safety gate. */
object Calls {
    fun canCallDirectly(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    fun call(context: Context, contact: Contact, video: Boolean, via: CallVia): ExecResult {
        if (video || via == CallVia.WHATSAPP) return whatsappCall(context, contact, video)
        val number = Contacts.number(context, contact.id) ?: return ExecResult.fail("${contact.name} has no phone number")
        // With the phone permission the call starts at once (the user already said yes, or asked for
        // it); without it the dialer opens with the number and the user presses call.
        val direct = canCallDirectly(context)
        val intent = Intent(if (direct) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
        return start(context, intent, if (direct) "" else "the dialer shows ${contact.name}'s number: the user presses the call button")
    }

    private fun whatsappCall(context: Context, contact: Contact, video: Boolean): ExecResult {
        if (!installed(context, Contacts.WHATSAPP)) return ExecResult.fail("WhatsApp is not installed")
        val entry = Contacts.whatsappEntry(context, contact.id, video)
        if (entry != null) {
            val uri = ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, entry)
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, if (video) Contacts.WHATSAPP_VIDEO else Contacts.WHATSAPP_VOICE)
                .setPackage(Contacts.WHATSAPP)
            val started = start(context, intent, "")
            if (started.ok) return started
        }
        // No call entry from WhatsApp for this person: open their chat, where the call buttons are.
        val number = Contacts.number(context, contact.id) ?: return ExecResult.fail("${contact.name} has no phone number")
        val chat = whatsappLink(context, number, null) ?: return ExecResult.fail("${contact.name}'s number is not a full phone number")
        val what = if (video) "video call" else "voice call"
        return start(context, chat, "WhatsApp's chat with ${contact.name} is open: tap its $what button at the top")
    }

    fun message(context: Context, contact: Contact, text: String, via: MessageVia): ExecResult {
        val number = Contacts.number(context, contact.id) ?: return ExecResult.fail("${contact.name} has no phone number")
        val intent = when (via) {
            MessageVia.WHATSAPP -> {
                if (!installed(context, Contacts.WHATSAPP)) return ExecResult.fail("WhatsApp is not installed")
                whatsappLink(context, number, text) ?: return ExecResult.fail("${contact.name}'s number is not a full phone number")
            }
            MessageVia.SMS -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).putExtra("sms_body", text)
        }
        return start(context, intent, "the message to ${contact.name} is written in ${via.title}: tap Send to send it")
    }

    /** WhatsApp's link to a chat, with the number in international form. */
    private fun whatsappLink(context: Context, number: String, text: String?): Intent? {
        val iso = runCatching { context.getSystemService(TelephonyManager::class.java).networkCountryIso.ifBlank { null } }.getOrNull()
            ?: java.util.Locale.getDefault().country
        val e164 = PhoneNumberUtils.formatNumberToE164(number, iso.uppercase()) ?: number.takeIf { it.trim().startsWith("+") }
        val digits = e164?.filter { it.isDigit() }?.takeIf { it.length >= 8 } ?: return null
        val query = text?.let { "&text=" + URLEncoder.encode(it, "UTF-8").replace("+", "%20") }.orEmpty()
        return Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$digits$query")).setPackage(Contacts.WHATSAPP)
    }

    private fun start(context: Context, intent: Intent, detail: String): ExecResult = runCatching {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        ExecResult(true, detail)
    }.getOrElse { ExecResult.fail("could not start it: ${it.message}") }

    private fun installed(context: Context, pkg: String) =
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
}

/** Which apps are the phone, WhatsApp and SMS on this phone, and what the user allowed. */
object AppChoice {
    /** Screens a call shows that belong to the phone app, though their package differs. */
    private val CALL_SCREENS = setOf(
        "com.android.incallui", "com.samsung.android.incallui", "com.google.android.dialer",
        "com.android.server.telecom", "com.android.phone", "com.android.dialer",
    )

    fun dialer(context: Context): String? =
        runCatching { context.getSystemService(TelecomManager::class.java).defaultDialerPackage }.getOrNull()

    fun smsApp(context: Context): String? = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()

    /** The gate's view of [settings]: every app, or only the ones ticked (plus their call screens). */
    fun access(context: Context, settings: SettingsStore = GliderApp.settings): AppAccess {
        if (!settings.appsLimited) return AppAccess.ALL
        val chosen = settings.allowedApps
        val dialer = dialer(context)
        val phone = dialer != null && dialer in chosen
        val names = Apps.all(context).filter { it.packageName in chosen }.map { it.label }.sortedBy { it.lowercase() }
        return AppAccess(
            packages = if (phone) chosen + CALL_SCREENS + dialer!! else chosen,
            names = names,
            phone = phone,
            whatsapp = Contacts.WHATSAPP in chosen,
            sms = smsApp(context)?.let { it in chosen } == true,
        )
    }
}
