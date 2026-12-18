package app.glider.agent.settings

import app.glider.core.phrases.Phrase
import org.json.JSONObject
import org.json.JSONArray
import app.glider.core.commands.MessageVia
import app.glider.core.commands.CallVia
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.glider.core.llm.ProviderConfig
import app.glider.core.input.VolumeShortcut
import app.glider.core.llm.ProviderKind
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts API keys with an AES key that never leaves the Android Keystore. */
class KeyVault {
    private val alias = "glider_api_keys"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    fun decrypt(stored: String): String? = runCatching {
        val all = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all.copyOfRange(0, 12)))
        String(c.doFinal(all.copyOfRange(12, all.size)), Charsets.UTF_8)
    }.getOrNull()
}

/** What runs the "is it done?" check (and, for Jev, the extra safety check). */
enum class CheckerChoice(val id: String, val title: String) {
    FAST_MODEL("fast", "Your provider's fast model (default)"),
    JEV_OPENROUTER("jev_openrouter", "Jev, through OpenRouter"),
    JEV_TYPESAFE("jev_typesafe", "Jev, through TypeSafe"),
    ;

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: FAST_MODEL
    }
}

/** Glider's settings. API keys are stored encrypted, one per provider. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("glider", Context.MODE_PRIVATE)
    private val vault = KeyVault()

    var providerKind: ProviderKind
        get() = ProviderKind.of(prefs.getString("provider", ProviderKind.DEMO.id)!!)
        set(v) = prefs.edit().putString("provider", v.id).apply()

    fun model(kind: ProviderKind): String = prefs.getString("model_${kind.id}", null) ?: kind.defaultModel
    fun setModel(kind: ProviderKind, model: String) = prefs.edit().putString("model_${kind.id}", model.trim()).apply()

    fun baseUrl(kind: ProviderKind): String = prefs.getString("base_${kind.id}", null) ?: kind.defaultBaseUrl
    fun setBaseUrl(kind: ProviderKind, url: String) = prefs.edit().putString("base_${kind.id}", url.trim()).apply()

    fun hasKey(kind: ProviderKind): Boolean = prefs.contains("key_${kind.id}")
    fun apiKey(kind: ProviderKind): String? = prefs.getString("key_${kind.id}", null)?.let { vault.decrypt(it) }
    fun setApiKey(kind: ProviderKind, key: String?) {
        val k = key?.trim().orEmpty()
        prefs.edit().apply {
            if (k.isEmpty()) remove("key_${kind.id}") else putString("key_${kind.id}", vault.encrypt(k))
        }.apply()
    }

    /** Other secrets (the TypeSafe key), encrypted like the provider keys. */
    fun hasSecret(name: String): Boolean = prefs.contains("secret_$name")
    fun secret(name: String): String? = prefs.getString("secret_$name", null)?.let { vault.decrypt(it) }
    fun setSecret(name: String, value: String?) {
        val v = value?.trim().orEmpty()
        prefs.edit().apply { if (v.isEmpty()) remove("secret_$name") else putString("secret_$name", vault.encrypt(v)) }.apply()
    }

    var checker: CheckerChoice
        get() = CheckerChoice.of(prefs.getString("checker", null))
        set(v) = prefs.edit().putString("checker", v.id).apply()

    /** The Jev model; blank means the endpoint's default. */
    var jevModel: String
        get() = prefs.getString("jev_model", "")!!
        set(v) = prefs.edit().putString("jev_model", v.trim()).apply()

    /** Ask before sending, deleting, paying and calling. Passwords and payments apps always ask. */
    /** Ask before sending messages and posts. Off: send when the user's own task asked to. */
    var askBeforeMessages: Boolean
        get() = prefs.getBoolean("ask_messages", prefs.getBoolean("confirmations", true))
        set(v) = prefs.edit().putBoolean("ask_messages", v).apply()

    /** Ask before calls and video calls. Off: call when the user's own task asked to. */
    var askBeforeCalls: Boolean
        get() = prefs.getBoolean("ask_calls", prefs.getBoolean("confirmations", true))
        set(v) = prefs.edit().putBoolean("ask_calls", v).apply()

    /** When Glider speaks its replies, questions and results. */
    var talkBack: TalkBack
        get() = runCatching { TalkBack.valueOf(prefs.getString("talk_back", null) ?: TalkBack.WHEN_SPOKEN.name) }.getOrDefault(TalkBack.WHEN_SPOKEN)
        set(v) = prefs.edit().putString("talk_back", v.name).apply()

    /** The language Glider listens for and answers in (a BCP 47 tag); blank is the phone's language. */
    var speechLanguage: String
        get() = prefs.getString("speech_language", "") ?: ""
        set(v) = prefs.edit().putString("speech_language", v).apply()

    /** Speech rate for Glider's voice: 1 is normal. */
    var voiceSpeed: Float
        get() = prefs.getFloat("voice_speed", 1f)
        set(v) = prefs.edit().putFloat("voice_speed", v).apply()

    /** How Volume Up starts listening; holding it is the default. */
    var volumeShortcut: VolumeShortcut
        get() = runCatching { VolumeShortcut.valueOf(prefs.getString("volume_shortcut", null) ?: VolumeShortcut.HOLD.name) }
            .getOrDefault(VolumeShortcut.HOLD)
        set(v) = prefs.edit().putString("volume_shortcut", v.name).apply()

    /** The first-run screens were completed or skipped. */
    var onboarded: Boolean
        get() = prefs.getBoolean("onboarded", false)
        set(v) = prefs.edit().putBoolean("onboarded", v).apply()

    var maxTurns: Int
        get() = prefs.getInt("max_turns", 25)
        set(v) = prefs.edit().putInt("max_turns", v.coerceIn(3, 60)).apply()

    /** Hosts the user agreed may receive their screen. */
    fun consented(host: String): Boolean = host in prefs.getStringSet("consent_hosts", emptySet())!!
    fun setConsented(host: String, yes: Boolean) {
        val set = prefs.getStringSet("consent_hosts", emptySet())!!.toMutableSet()
        if (yes) set += host else set -= host
        prefs.edit().putStringSet("consent_hosts", set).apply()
    }

    // --- On screen ------------------------------------------------------------------------------

    /** Glider's floating bubble on every screen. */
    var showBubble: Boolean
        get() = prefs.getBoolean("show_bubble", true)
        set(v) = prefs.edit().putBoolean("show_bubble", v).apply()

    /** Android's accessibility button (and shortcut) for Glider. */
    var showAccessibilityButton: Boolean
        get() = prefs.getBoolean("show_a11y_button", true)
        set(v) = prefs.edit().putBoolean("show_a11y_button", v).apply()

    // --- Apps Glider may use --------------------------------------------------------------------

    /** True when Glider may use only [allowedApps]. */
    var appsLimited: Boolean
        get() = prefs.getBoolean("apps_limited", false)
        set(v) = prefs.edit().putBoolean("apps_limited", v).apply()

    /** Package names of the apps Glider may use when [appsLimited]. */
    var allowedApps: Set<String>
        get() = prefs.getStringSet("allowed_apps", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("allowed_apps", v).apply()

    // --- People and calls ------------------------------------------------------------------------

    /** How a voice call goes: a normal phone call (default) or WhatsApp. Video calls use WhatsApp. */
    var callVia: CallVia
        get() = runCatching { CallVia.valueOf(prefs.getString("call_via", null) ?: CallVia.PHONE.name) }.getOrDefault(CallVia.PHONE)
        set(v) = prefs.edit().putString("call_via", v.name).apply()

    /** Which app messages go through; null lets Glider follow the task. */
    var messageVia: MessageVia?
        get() = prefs.getString("message_via", null)?.let { runCatching { MessageVia.valueOf(it) }.getOrNull() }
        set(v) = prefs.edit().apply { if (v == null) remove("message_via") else putString("message_via", v.name) }.apply()

    /** Names the user calls people by ("beta", "doctor sahab"), each tied to a contact. Kept on the phone only. */
    var nicknames: List<Nickname>
        get() = runCatching {
            val arr = JSONArray(prefs.getString("nicknames", "[]"))
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> Nickname(o.getString("nick"), o.getString("id"), o.getString("name")) } }
        }.getOrDefault(emptyList())
        set(v) {
            val arr = JSONArray()
            v.forEach { arr.put(JSONObject().put("nick", it.nick).put("id", it.contactId).put("name", it.contactName)) }
            prefs.edit().putString("nicknames", arr.toString()).apply()
        }

    // --- Phrasebook -------------------------------------------------------------------------------

    /** The person's own requests and words, written by their family. Kept on the phone only. */
    var phrases: List<Phrase>
        get() = PhraseJson.read(prefs.getString("phrases", "[]") ?: "[]")
        set(v) = prefs.edit().putString("phrases", PhraseJson.write(v)).apply()

    /** True once the Marwari starter list was offered, so deleting it does not bring it back. */
    var marwariStarterAdded: Boolean
        get() = prefs.getBoolean("marwari_starter", false)
        set(v) = prefs.edit().putBoolean("marwari_starter", v).apply()

    /** Adds [said] as another way of saying the request that means [meaning] (after a yes to "did you mean…?"). */
    fun learnPhrase(said: String, meaning: String) {
        val list = phrases
        val i = list.indexOfFirst { it.kind == Phrase.Kind.REQUEST && it.means == meaning }
        if (i < 0 || said.isBlank() || said in list[i].said) return
        phrases = list.toMutableList().also { it[i] = it[i].copy(said = (it[i].said + said.trim()).takeLast(10)) }
    }

    /** Spoken sentences the phrasebook did not know, most asked first: for the family to teach. On the phone only. */
    var unknown: List<Unknown>
        get() = runCatching {
            val arr = JSONArray(prefs.getString("unknown", "[]"))
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> Unknown(o.getString("text"), o.optInt("count", 1), o.optLong("last"), o.optString("result")) } }
        }.getOrDefault(emptyList())
        set(v) {
            val arr = JSONArray()
            v.forEach { arr.put(JSONObject().put("text", it.text).put("count", it.count).put("last", it.lastAt).put("result", it.result)) }
            prefs.edit().putString("unknown", arr.toString()).apply()
        }

    /** Counts [text]; a sentence much like one already kept counts for that one. Keeps the 40 most asked. */
    fun noteUnknown(text: String, result: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val list = unknown.toMutableList()
        val i = list.indexOfFirst { app.glider.core.phrases.Phrasebook.alike(it.text, t) >= 0.9 }
        val now = System.currentTimeMillis()
        if (i >= 0) list[i] = list[i].copy(count = list[i].count + 1, lastAt = now, result = result.take(160))
        else list += Unknown(t.take(200), 1, now, result.take(160))
        unknown = list.sortedWith(compareByDescending<Unknown> { it.count }.thenByDescending { it.lastAt }).take(40)
    }

    /** Counts a use of the request the planner understood, so the most used come first. */
    fun recordPhraseUse(said: String, meaning: String) {
        val list = phrases
        val i = list.indexOfFirst { it.kind == Phrase.Kind.REQUEST && it.means == meaning }
        if (i < 0) return
        phrases = list.toMutableList().also { it[i] = it[i].copy(uses = it[i].uses + 1, lastUsed = System.currentTimeMillis()) }
    }

    // --- Listening -------------------------------------------------------------------------------

    /** Waits longer before deciding the user has finished speaking: for people who pause mid-sentence. */
    var patientListening: Boolean
        get() = prefs.getBoolean("patient_listening", false)
        set(v) = prefs.edit().putBoolean("patient_listening", v).apply()

    /** "Hey Glider": listen for the name, on the phone only, while this is on. Off by default. */
    var wakeWordOn: Boolean
        get() = prefs.getBoolean("wake_on", false)
        set(v) = prefs.edit().putBoolean("wake_on", v).apply()

    /** The name Glider answers to, as the user typed it. */
    var wakeName: String
        get() = prefs.getString("wake_name", "Glider") ?: "Glider"
        set(v) = prefs.edit().putString("wake_name", v.trim().ifEmpty { "Glider" }).apply()

    /** How the recognizer heard the user say the name, from their recordings; also listened for. */
    var wakeHeard: Set<String>
        get() = prefs.getStringSet("wake_heard", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("wake_heard", v).apply()

    /** 0 (wakes only when sure) to 2 (wakes more easily). */
    var wakeSensitivity: Int
        get() = prefs.getInt("wake_sensitivity", 1)
        set(v) = prefs.edit().putInt("wake_sensitivity", v.coerceIn(0, 2)).apply()

    /** Which speech model listens for the name (see WakeModel). */
    var wakeModel: String
        get() = prefs.getString("wake_model", "") ?: ""
        set(v) = prefs.edit().putString("wake_model", v).apply()

    // --- Family lock -----------------------------------------------------------------------------

    /** A PIN that guards Glider's settings, set by whoever looks after the phone. Stored as a salted hash. */
    val settingsLocked: Boolean get() = prefs.getString("pin_hash", null) != null

    fun setSettingsPin(pin: String?) {
        if (pin == null) {
            prefs.edit().remove("pin_hash").remove("pin_salt").apply()
            return
        }
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        prefs.edit()
            .putString("pin_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("pin_hash", pinHash(pin, salt))
            .apply()
    }

    fun checkSettingsPin(pin: String): Boolean {
        val hash = prefs.getString("pin_hash", null) ?: return true
        val salt = Base64.decode(prefs.getString("pin_salt", "") ?: "", Base64.NO_WRAP)
        return java.security.MessageDigest.isEqual(hash.toByteArray(), pinHash(pin, salt).toByteArray())
    }

    private fun pinHash(pin: String, salt: ByteArray): String {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)
        val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return Base64.encodeToString(key, Base64.NO_WRAP)
    }

    fun providerConfig(kind: ProviderKind = providerKind) =
        ProviderConfig(kind, model(kind), apiKey(kind), baseUrl(kind))
}

/** A spoken sentence the phrasebook did not know, how often it was said, and what Glider did. */
data class Unknown(val text: String, val count: Int, val lastAt: Long, val result: String)

/** A name the user calls someone by, tied to a contact. */
data class Nickname(val nick: String, val contactId: String, val contactName: String)

/** When Glider talks back. */
enum class TalkBack {
    /** When the task was spoken (a shortcut, the bubble, a mic button). */
    WHEN_SPOKEN,
    ALWAYS,
    OFF,
}

/** The phrasebook as JSON: for storage, and to share or import it as text. */
object PhraseJson {
    fun write(list: List<Phrase>): String = JSONArray().apply {
        list.forEach { p ->
            put(
                JSONObject()
                    .put("said", JSONArray(p.said))
                    .put("means", p.means)
                    .put("kind", p.kind.name)
                    .put("note", p.note)
                    .put("starter", p.starter)
                    .put("uses", p.uses)
                    .put("last", p.lastUsed),
            )
        }
    }.toString()

    /** Reads a phrasebook; entries it cannot read are skipped. */
    fun read(text: String): List<Phrase> = runCatching {
        val arr = JSONArray(text.trim())
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                val said = o.getJSONArray("said").let { a -> (0 until a.length()).map { a.getString(it).trim() } }.filter { it.isNotEmpty() }
                val means = o.optString("means").trim()
                if (said.isEmpty() || means.isEmpty()) return@mapNotNull null
                Phrase(
                    said = said.take(10).map { it.take(200) },
                    means = means.take(300),
                    kind = runCatching { Phrase.Kind.valueOf(o.optString("kind")) }.getOrDefault(Phrase.Kind.REQUEST),
                    note = o.optString("note").take(120),
                    starter = o.optBoolean("starter", false),
                    uses = o.optInt("uses", 0),
                    lastUsed = o.optLong("last", 0),
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())
}
