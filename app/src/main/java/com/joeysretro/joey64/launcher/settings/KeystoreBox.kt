package com.joeysretro.joey64.launcher.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * AES/GCM with a key held by the Android Keystore (the sign-in token's
 * seal; SignInStore itself is shared, item 12). Sealed form: base64 of
 * version byte, 12-byte IV, ciphertext + tag — unchanged from before.
 */
object KeystoreBox : com.joeysretro.joey64.platform.CredentialStore {
    private val box = com.joeysretro.joey64.platform.GcmBox(VERSION, ::key)
    override fun seal(plain: ByteArray): String = box.seal(plain)
    override fun open(sealed: String): ByteArray? = box.open(sealed)
    private const val ALIAS = "joey64_signin"
    private const val VERSION: Byte = 1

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
