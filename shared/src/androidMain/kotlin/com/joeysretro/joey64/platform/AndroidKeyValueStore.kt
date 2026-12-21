package com.joeysretro.joey64.platform

import android.content.Context
import android.content.SharedPreferences

/**
 * The named key-value store on this context: a thin SharedPreferences
 * delegate, no caching of values or editors. Deliberately does not hop
 * through applicationContext: base code called getSharedPreferences on the
 * given context, and a device-protected-storage context must keep its own
 * file. (No leak either way: the store holds only the SharedPreferences.)
 */
fun Context.kv(name: String): KeyValueStore =
    AndroidKeyValueStore(getSharedPreferences(name, Context.MODE_PRIVATE))

class AndroidKeyValueStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun getString(key: String, default: String?): String? = prefs.getString(key, default)
    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)
    override fun getLong(key: String, default: Long): Long = prefs.getLong(key, default)
    override fun getFloat(key: String, default: Float): Float = prefs.getFloat(key, default)
    override fun getStringSet(key: String, default: Set<String>?): Set<String>? = prefs.getStringSet(key, default)
    override fun contains(key: String): Boolean = prefs.contains(key)
    override fun all(): Map<String, Any?> = prefs.all
    override fun edit(): KeyValueStore.Editor = AndroidEditor(prefs.edit())

    private class AndroidEditor(private val editor: SharedPreferences.Editor) : KeyValueStore.Editor {
        override fun putString(key: String, value: String?): KeyValueStore.Editor =
            apply { editor.putString(key, value) }
        override fun putBoolean(key: String, value: Boolean): KeyValueStore.Editor =
            apply { editor.putBoolean(key, value) }
        override fun putInt(key: String, value: Int): KeyValueStore.Editor =
            apply { editor.putInt(key, value) }
        override fun putLong(key: String, value: Long): KeyValueStore.Editor =
            apply { editor.putLong(key, value) }
        override fun putFloat(key: String, value: Float): KeyValueStore.Editor =
            apply { editor.putFloat(key, value) }
        override fun putStringSet(key: String, value: Set<String>?): KeyValueStore.Editor =
            apply { editor.putStringSet(key, value) }
        override fun remove(key: String): KeyValueStore.Editor = apply { editor.remove(key) }
        override fun clear(): KeyValueStore.Editor = apply { editor.clear() }
        override fun apply() = editor.apply()
        override fun commit(): Boolean = editor.commit()
    }
}
