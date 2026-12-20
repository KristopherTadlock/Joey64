package com.joeysretro.joey64.platform

/**
 * The small key-value stores behind SharedPreferences, mirrored 1:1 so the
 * semantics callers rely on survive exactly: editor batches are atomic in
 * memory, apply() is memory-now/disk-async, commit() is synchronous and
 * durable, putString(key, null) removes, clear() in an editor applies
 * before that editor's puts, contains() distinguishes never-set from a
 * default, and a type-mismatched get throws. Read-modify-write is not
 * atomic and no locking is added: that is today's behaviour. File names
 * and keys pass through untouched, so Android's shared_prefs/<name>.xml
 * files are byte-identical.
 */
interface KeyValueStore {
    fun getString(key: String, default: String?): String?
    fun getBoolean(key: String, default: Boolean): Boolean
    fun getInt(key: String, default: Int): Int
    fun getLong(key: String, default: Long): Long
    fun getFloat(key: String, default: Float): Float
    fun getStringSet(key: String, default: Set<String>?): Set<String>?
    fun contains(key: String): Boolean
    fun all(): Map<String, Any?>
    fun edit(): Editor

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun putInt(key: String, value: Int): Editor
        fun putLong(key: String, value: Long): Editor
        fun putFloat(key: String, value: Float): Editor
        fun putStringSet(key: String, value: Set<String>?): Editor
        fun remove(key: String): Editor
        fun clear(): Editor
        fun apply()
        fun commit(): Boolean
    }
}

fun interface KeyValueStores {
    fun open(name: String): KeyValueStore
}
