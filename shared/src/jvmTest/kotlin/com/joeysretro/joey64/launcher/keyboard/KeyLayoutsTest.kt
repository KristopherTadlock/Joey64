package com.joeysretro.joey64.launcher.keyboard

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KeyLayoutsTest {
    private class Field(var value: TextFieldValue = TextFieldValue("")) {
        var done = false
        var cancelled = false
        fun session(kind: TextSession.Kind = TextSession.Kind.Text, max: Int? = null) = TextSession(
            kind, { value }, { value = it },
            onDone = { done = true }, onCancel = { cancelled = true }, maxLength = max,
        )
    }

    @Test fun layoutsRows() {
        assertEquals(4, KeyLayouts.letters.size)
        assertEquals(10, KeyLayouts.letters[0].size)
        assertEquals(OskKey.Shift, KeyLayouts.letters[2].first())
        assertEquals(OskKey.Backspace, KeyLayouts.letters[2].last())
        assertEquals(OskLayout.Code, KeyLayouts.startLayout(TextSession.Kind.Code))
        assertTrue(KeyLayouts.code.flatten().contains(OskKey.NewLine))
        // No Chinese input in the first release: Latin, digits, symbols.
        val chars = (KeyLayouts.letters + KeyLayouts.symbols).flatten()
            .filterIsInstance<OskKey.Char>().map { it.ch }
        assertTrue(chars.all { it.code < 128 })
    }

    @Test fun shiftOnceAndLocked() {
        val f = Field()
        val c = OskController(f.session())
        c.press(OskKey.Shift)
        c.press(OskKey.Char('a'))
        c.press(OskKey.Char('b'))
        assertEquals("Ab", f.value.text)
        c.press(OskKey.Shift); c.press(OskKey.Shift)
        c.press(OskKey.Char('c')); c.press(OskKey.Char('d'))
        assertEquals("AbCD", f.value.text)
        c.press(OskKey.Shift)
        c.press(OskKey.Char('e'))
        assertEquals("AbCDe", f.value.text)
    }

    @Test fun codeLayoutUpperAndNewLine() {
        val f = Field()
        val c = OskController(f.session(TextSession.Kind.Code))
        assertEquals(OskLayout.Code, c.layout)
        for (ch in "8018ED10") c.press(OskKey.Char(ch))
        c.press(OskKey.Space)
        c.press(OskKey.NewLine)
        assertEquals("8018ED10 \n", f.value.text)
    }

    @Test fun backspaceAtCursorAndMaxLength() {
        val f = Field(TextFieldValue("abc", TextRange(2)))
        val c = OskController(f.session())
        c.backspace()
        assertEquals("ac", f.value.text)
        assertEquals(1, f.value.selection.start)
        val g = Field(TextFieldValue("ab", TextRange(2)))
        val c2 = OskController(g.session(max = 2))
        c2.type('c')
        assertEquals("ab", g.value.text)
    }

    @Test fun moveWrapsAndUpLeaves() {
        val f = Field()
        val c = OskController(f.session())
        assertTrue(c.move(0, -1))
        c.move(-1, 0)
        assertEquals(KeyLayouts.letters[0].lastIndex, c.col)
        c.move(1, 0)
        assertEquals(0, c.col)
    }

    @Test fun passwordSessionRecordsNothing() {
        // The controller keeps no copy: typing writes through to the
        // session only, and its state holds no text.
        val f = Field()
        val entry = SharedTextEntry()
        entry.open(f.session(TextSession.Kind.Password))
        val c = entry.controller!!
        c.press(OskKey.Char('s')); c.press(OskKey.Char('3'))
        assertEquals("s3", f.value.text)
        assertEquals(OskLayout.Letters, c.layout)
    }
}
