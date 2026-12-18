package app.glider.agent.settings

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

    fun providerConfig(kind: ProviderKind = providerKind) =
        ProviderConfig(kind, model(kind), apiKey(kind), baseUrl(kind))
}

/** When Glider talks back. */
enum class TalkBack {
    /** When the task was spoken (a shortcut, the bubble, a mic button). */
    WHEN_SPOKEN,
    ALWAYS,
    OFF,
}
