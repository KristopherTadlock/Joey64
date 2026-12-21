package com.joeysretro.joey64.launcher.ingame

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

/** [s] with its <b>…</b> parts in [style]. */
fun boldParts(s: String, style: SpanStyle): AnnotatedString = buildAnnotatedString {
    var rest = s
    while (true) {
        val a = rest.indexOf("<b>"); val b = rest.indexOf("</b>", a + 3)
        if (a < 0 || b < 0) { append(rest); break }
        append(rest.substring(0, a))
        withStyle(style) { append(rest.substring(a + 3, b)) }
        rest = rest.substring(b + 4)
    }
}
