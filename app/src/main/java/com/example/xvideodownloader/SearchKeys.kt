package com.example.xvideodownloader

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

class SearchKeys(context: Context, private val forX: Boolean = false) {
    private val prefs =
        context.getSharedPreferences(if (forX) "x_oauth" else "image_search", Context.MODE_PRIVATE)
    private val alias = if (forX) "tualo_x_oauth" else "tualo_search_credentials"

    private fun key(): SecretKey {
        val provider = "AndroidKeyStore"
        val store = KeyStore.getInstance(provider).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let {
            return it
        }
        return KeyGenerator.getInstance("AES", provider)
            .apply {
                init(
                    KeyGenParameterSpec.Builder(
                            alias,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build()
                )
            }
            .generateKey()
    }

    fun save(values: Map<String, String>) {
        if (values.values.all { it.isBlank() }) {
            prefs.edit().clear().apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(JSONObject(values).toString().toByteArray())
        prefs.edit().putString("credentials", Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
    }

    fun read(): Map<String, String> {
        val raw = prefs.getString("credentials", null) ?: return emptyMap()
        val bytes = Base64.decode(raw, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        val json = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
        return (if (forX) json.keys().asSequence().toList() else listOf("SerpApi", "SauceNAO"))
            .associateWith { json.optString(it) }
    }
}
