package com.diba.gateway.terminal.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Confirmation dialogs for actions that cannot be undone, and short toasts that say an action was done.
 * One instance lives with the settings screen; its sections reach it through [LocalFeedback].
 */
class Feedback {
    class Confirm(val title: String, val body: String, val action: String, val danger: Boolean, val onYes: () -> Unit)
    class Toast(val text: String, val good: Boolean, val id: Long = System.nanoTime())

    var confirm by mutableStateOf<Confirm?>(null)
    var toast by mutableStateOf<Toast?>(null)
    /** True while the Change PIN keypad is open over the settings. */
    var changePin by mutableStateOf(false)

    fun ask(title: String, body: String, action: String, danger: Boolean = true, onYes: () -> Unit) { confirm = Confirm(title, body, action, danger, onYes) }
    fun toast(text: String, good: Boolean = true) { toast = Toast(text, good) }
}

val LocalFeedback = staticCompositionLocalOf { Feedback() }

/** Draws the dialog and the toast over everything else in [this] box. */
@Composable
fun BoxScope.FeedbackLayer(fb: Feedback) {
    // toast: bottom of the screen, gone after a couple of seconds
    val t = fb.toast
    var shown by remember { mutableStateOf<Feedback.Toast?>(null) }
    LaunchedEffect(t?.id) { if (t != null) { shown = t; delay(2400); if (fb.toast?.id == t.id) fb.toast = null } }
    AnimatedVisibility(fb.toast != null, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp, start = 16.dp, end = 16.dp),
        enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
        val s = shown
        if (s != null) Row(Modifier.widthIn(max = 460.dp).clip(RoundedCornerShape(12.dp)).background(T.panel)
            .border(1.dp, if (s.good) T.ok else T.warn, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (s.good) T.ok else T.warn))
            Txt(s.text, size = 13)
        }
    }

    // dialog: a dimmed screen with a card; tapping outside cancels
    val c = fb.confirm ?: return
    Box(Modifier.fillMaxSize().background(Color(0xB3060D10)).clickable(remember { MutableInteractionSource() }, null) { fb.confirm = null }, contentAlignment = Alignment.Center) {
        Column(Modifier.padding(24.dp).widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(T.bg2)
            .border(1.dp, T.line, RoundedCornerShape(16.dp)).clickable(remember { MutableInteractionSource() }, null) {}.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Txt(c.title, size = 17, weight = FontWeight.Bold)
            Txt(c.body, size = 13, color = T.mute)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DButton("Cancel", { fb.confirm = null }, Modifier.weight(1f))
                DButton(c.action, { fb.confirm = null; c.onYes() }, Modifier.weight(1f), primary = !c.danger, danger = c.danger)
            }
        }
    }
}
