package com.joeysretro.joey64.launcher.settings

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.joeysretro.joey64.platform.AppDirs
import com.joeysretro.joey64.platform.CredentialStore
import com.joeysretro.joey64.platform.OnlineEnv
import com.joeysretro.joey64.platform.PlatformStores
import kotlinx.coroutines.flow.first

// Same file/path as the old preferencesDataStore delegate, via shared PlatformStores (item 4).

/**
 * Keeps the sign-in key sealed with the platform credential store (plan,
 * Phase 0; item 4): Android's Keystore key, Linux's file key in no_backup.
 * Only the ciphertext is stored, in its own DataStore file, so it can be
 * left out of backups on its own. A token restored onto another device
 * (or after the keys were wiped) can't be opened; [load] then answers
 * null and the user signs in again. The password is never kept.
 */
class SignInStore(dirs: AppDirs, private val credentials: CredentialStore) {
    constructor(env: OnlineEnv) : this(env.dirs, env.parts.credentials)

    private val store = PlatformStores.get(dirs, "signin", "sign-in settings")

    suspend fun save(signIn: SignIn) {
        val sealed = credentials.seal(signIn.token.toByteArray(Charsets.UTF_8))
        store.edit {
            it[USER] = signIn.user
            it[TOKEN] = sealed
        }
    }

    suspend fun load(): SignIn? {
        val p = store.data.first()
        val user = p[USER] ?: return null
        val token = p[TOKEN]?.let(credentials::open) ?: return null
        return SignIn(user, String(token, Charsets.UTF_8))
    }

    suspend fun clear() { store.edit { it.clear() } }

    private companion object {
        val USER = stringPreferencesKey("user")
        val TOKEN = stringPreferencesKey("token_sealed")
    }
}
