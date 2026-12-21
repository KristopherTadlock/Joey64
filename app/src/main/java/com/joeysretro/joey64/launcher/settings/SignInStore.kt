package com.joeysretro.joey64.launcher.settings

import com.joeysretro.joey64.JLog
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Same file/path as the old preferencesDataStore delegate, via shared PlatformStores (item 4).

/**
 * Keeps the sign-in key encrypted with the Android Keystore (plan, Phase 0): an AES-256/GCM key
 * that never leaves the device's keystore encrypts the token, and only the ciphertext is stored.
 * Its own DataStore file, so it can be left out of backups on its own.
 *
 * A token restored onto another device (or after the app's keys were wiped) can't be decrypted;
 * [load] then answers null and the user signs in again.
 */
class SignInStore(context: Context) {
    private val store = com.joeysretro.joey64.platform.PlatformStores.get(
        com.joeysretro.joey64.platform.AndroidAppDirs(context), "signin", "sign-in settings")

    suspend fun save(signIn: SignIn) {
        val sealed = KeystoreBox.seal(signIn.token.toByteArray(Charsets.UTF_8))
        store.edit {
            it[USER] = signIn.user
            it[TOKEN] = sealed
        }
    }

    suspend fun load(): SignIn? {
        val p = store.data.first()
        val user = p[USER] ?: return null
        val token = p[TOKEN]?.let(KeystoreBox::open) ?: return null
        return SignIn(user, String(token, Charsets.UTF_8))
    }

    suspend fun clear() { store.edit { it.clear() } }

    private companion object {
        val USER = stringPreferencesKey("user")
        val TOKEN = stringPreferencesKey("token_sealed")
    }
}

/** AES/GCM with a key held by the Android Keystore. Sealed form: base64 of version byte, 12-byte IV, ciphertext + tag. */
internal object KeystoreBox : com.joeysretro.joey64.platform.CredentialStore {
    private val box = com.joeysretro.joey64.platform.GcmBox(VERSION, ::key)
    override fun seal(plain: ByteArray): String = box.seal(plain)
    override fun open(sealed: String): ByteArray? = box.open(sealed)
    private const val ALIAS = "joey64_signin"
    private const val VERSION: Byte = 1
    private const val TAG = "joey64signin"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

}
