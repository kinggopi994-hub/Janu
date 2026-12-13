package ai.janu.app.engine

import android.content.Context
import android.util.Base64
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class JanuSettings(
    val provider: String = "openai",           // "openai" (any OpenAI-compatible endpoint) | "anthropic"
    val baseUrl: String = "https://api.openai.com/v1",
    val model: String = "",
    val confirmEveryStep: Boolean = false,
    val theme: String = "system",              // "system" | "dark" | "light"
)

private val Context.dataStore by preferencesDataStore("janu_settings")

class SettingsRepo(private val ctx: Context) {
    private object K {
        val provider = stringPreferencesKey("provider")
        val baseUrl = stringPreferencesKey("base_url")
        val model = stringPreferencesKey("model")
        val confirmAll = booleanPreferencesKey("confirm_every_step")
        val theme = stringPreferencesKey("theme")
    }

    val flow: Flow<JanuSettings> = ctx.dataStore.data.map { p ->
        val d = JanuSettings()
        JanuSettings(p[K.provider] ?: d.provider, p[K.baseUrl] ?: d.baseUrl, p[K.model] ?: d.model,
            p[K.confirmAll] ?: d.confirmEveryStep, p[K.theme] ?: d.theme)
    }

    suspend fun update(provider: String? = null, baseUrl: String? = null, model: String? = null, confirmEveryStep: Boolean? = null, theme: String? = null) {
        ctx.dataStore.edit { p ->
            provider?.let { p[K.provider] = it }
            baseUrl?.let { p[K.baseUrl] = it }
            model?.let { p[K.model] = it }
            confirmEveryStep?.let { p[K.confirmAll] = it }
            theme?.let { p[K.theme] = it }
        }
    }
}

/** API keys are encrypted with an Android Keystore key (AES-GCM). The key material never leaves secure hardware where available. */
class SecretStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("janu_secrets", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun put(name: String, value: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val blob = c.iv + c.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(name, Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
    }

    fun get(name: String): String? = runCatching {
        val raw = Base64.decode(prefs.getString(name, null) ?: return null, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12))) }
        String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
    }.getOrNull()

    fun has(name: String) = prefs.contains(name)
    fun remove(name: String) { prefs.edit().remove(name).apply() }

    companion object {
        const val PROVIDER_KEY = "provider_api_key"
        private const val ALIAS = "janu_secret_key"
    }
}
