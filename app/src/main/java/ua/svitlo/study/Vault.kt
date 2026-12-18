package ua.svitlo.study

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** All methods that touch AndroidKeyStore run on a worker thread. */
class Vault(context: Context) {
    private val prefs = context.getSharedPreferences("vault", Context.MODE_PRIVATE)
    val configured get() = prefs.contains("record")
    private val alias = "svitlo.access.v1"
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey {
        val stored = store().getKey(alias, null) as? SecretKey
        if (stored != null) return stored
        check(create)
        val spec = KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    fun save(access: Access) = synchronized(lock) {
        access.validate()
        val plain = JSONObject().put("endpoint", access.endpoint).put("secret", access.secret)
            .toString().toByteArray()
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(true))
            check(cipher.iv.size == 12)
            val sealed = cipher.iv + cipher.doFinal(plain)
            check(prefs.edit().putString("record", Base64.encodeToString(sealed, Base64.NO_WRAP)).commit())
        } finally { plain.fill(0) }
    }

    fun read(): Access = synchronized(lock) {
        val data = Base64.decode(checkNotNull(prefs.getString("record", null)), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, data, 0, 12))
        val bytes = cipher.doFinal(data, 12, data.size - 12)
        try {
            val obj = JSONObject(String(bytes, Charsets.UTF_8))
            Access(obj.getString("endpoint"), obj.getString("secret")).validate()
        } finally { bytes.fill(0) }
    }

    fun clear() = synchronized(lock) {
        store().deleteEntry(alias)
        check(prefs.edit().clear().commit())
    }

    companion object { private val lock = Any() }
}
