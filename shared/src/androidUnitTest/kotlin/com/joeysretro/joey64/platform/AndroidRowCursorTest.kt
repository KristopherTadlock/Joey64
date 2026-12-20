package com.joeysretro.joey64.platform

import android.database.Cursor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.lang.reflect.Proxy

/**
 * SQL NULL through the Android cursor adapter: getString must pass null
 * through, not throw the intrinsic null-check NPE the old non-null
 * interface inserted (knownFiles/libraryGames read nullable columns).
 */
class AndroidRowCursorTest {
    private fun cursor(values: Map<Int, String?>): Cursor =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Cursor::class.java)) { _, method, args ->
            when (method.name) {
                "getString" -> values[args[0] as Int]
                "isNull" -> values[args[0] as Int] == null
                "getLong" -> 0L
                "getInt" -> 0
                "moveToFirst", "moveToNext" -> true
                "close" -> null
                else -> throw UnsupportedOperationException(method.name)
            }
        } as Cursor

    @Test fun nullColumnPassesThrough() {
        val c = AndroidRowCursor(cursor(mapOf(0 to "uri", 1 to null, 2 to "header")))
        assertEquals("uri", c.getString(0))
        assertNull(c.getString(1))
        assertEquals("header", c.getString(2))
    }
}
