package com.joeysretro.joey64.launcher.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.joeysretro.joey64.Str
import com.joeysretro.joey64.launcher.components.Hint
import com.joeysretro.joey64.launcher.components.JoeyDialog
import com.joeysretro.joey64.launcher.components.PopupTitle
import com.joeysretro.joey64.launcher.components.initialFocus
import com.joeysretro.joey64.launcher.text.resString
import com.joeysretro.joey64.launcher.theme.JoeyTheme
import com.joeysretro.joey64.platform.padEvent
import kotlinx.coroutines.launch

/** The scrolling text box (licences, Settings › About › Send reports › What's sent): D-pad, L1 / R1 a page. */
@Composable
fun TextBoxPopup(title: String, subtitle: String?, text: String, onDismiss: () -> Unit) {
    val c = JoeyTheme.colors
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    // L1 / R1 a page up or down (pad buttons reach a popup only through onPadButton).
    JoeyDialog(onDismiss = onDismiss, hints = listOf(Hint("D-pad", resString(Str.hint_scroll)), Hint("B", resString(Str.hint_close))), width = 620.dp,
        onPadButton = { k ->
            if (k == com.joeysretro.joey64.platform.PadKey.BUTTON_R1) scope.launch { scroll.animateScrollBy(600f) }
            if (k == com.joeysretro.joey64.platform.PadKey.BUTTON_L1) scope.launch { scroll.animateScrollBy(-600f) }
        }) {
        Column {
            PopupTitle(title, subtitle)
            Box(
                Modifier
                    .padding(horizontal = JoeyTheme.spacing.rowPadH).padding(bottom = 4.dp)
                    .fillMaxWidth().height(250.dp)
                    .background(c.page, RoundedCornerShape(8.dp))
                    .drawWithContent {
                        drawContent()
                        val max = scroll.maxValue
                        if (max > 0 && max != Int.MAX_VALUE) {
                            val h = size.height * size.height / (size.height + max)
                            val y = (size.height - h) * scroll.value / max
                            drawRoundRect(c.textFaint, Offset(size.width - 5.dp.toPx(), y), Size(3.dp.toPx(), h), CornerRadius(2.dp.toPx()))
                        }
                    }
                    .initialFocus()
                    .onPreviewKeyEvent { ev ->
                        val step = when (ev.padEvent().code) {
                            com.joeysretro.joey64.platform.PadKey.DPAD_DOWN -> 120f
                            com.joeysretro.joey64.platform.PadKey.DPAD_UP -> -120f
                            com.joeysretro.joey64.platform.PadKey.DPAD_RIGHT -> 600f
                            com.joeysretro.joey64.platform.PadKey.DPAD_LEFT -> -600f
                            else -> return@onPreviewKeyEvent false
                        }
                        if (ev.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(step) }
                        true
                    }
                    .focusable()
                    .verticalScroll(scroll)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(text, style = JoeyTheme.type.small, color = c.textSecondary)
            }
        }
    }
}
