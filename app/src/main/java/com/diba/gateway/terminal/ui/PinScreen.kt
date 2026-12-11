package com.diba.gateway.terminal.ui

import com.diba.gateway.terminal.device.Sounds
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val BACKSPACE = "M21 5H9l-6 7 6 7h12a1 1 0 0 0 1-1V6a1 1 0 0 0-1-1z M12 9l6 6M18 9l-6 6"

/** Settings are for installers and admins, so every way in goes through this PIN pad. */
@Composable
fun PinScreen(correctPin: () -> String, onSuccess: () -> Unit, onCancel: () -> Unit) {
    val scope = rememberCoroutineScope()
    PinPad("Enter PIN", "Settings are for installers and admins.", correctPin().length, onCancel) { entered ->
        if (entered == correctPin()) { scope.launch { delay(150); onSuccess() }; true } else false
    }
}

/** Change PIN: the new 4-digit PIN is entered twice on the same keypad. [onSave] gets it once both match. */
@Composable
fun NewPinScreen(onSave: (String) -> Unit, onCancel: () -> Unit) {
    var first by remember { mutableStateOf<String?>(null) }
    var mismatch by remember { mutableStateOf(false) }
    val f = first
    key(f) {
        PinPad(if (f == null) "New PIN" else "Enter it again",
            if (f == null) (if (mismatch) "The two did not match. Start again." else "Choose a 4-digit PIN for settings.") else "To make sure it is right.",
            4, onCancel) { entered ->
            when {
                f == null -> { first = entered; mismatch = false; true }
                entered == f -> { onSave(entered); true }
                else -> { first = null; mismatch = true; false }
            }
        }
    }
}

/**
 * The keypad both screens use. [onEntered] is called once [length] digits are in; returning false shakes the dots
 * and clears them. Cancel sits bottom left and backspace bottom right.
 */
@Composable
private fun PinPad(title: String, sub: String, length: Int, onCancel: () -> Unit, onEntered: (String) -> Boolean) {
    var entered by remember { mutableStateOf("") }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    fun press(k: String) {
        Sounds.tap()
        if (k == "cancel") { onCancel(); return }
        if (k == "back") { entered = entered.dropLast(1); return }
        if (entered.length >= length) return
        entered += k
        if (entered.length == length) {
            val value = entered
            if (onEntered(value)) { Sounds.current?.button(Sounds.Chime.PIN_OK); scope.launch { delay(120); entered = "" } }
            else scope.launch {
                Sounds.current?.button(Sounds.Chime.PIN_WRONG)
                shake.animateTo(-8f, tween(60)); shake.animateTo(8f, tween(100)); shake.animateTo(-6f, tween(80)); shake.animateTo(0f, tween(60))
                entered = ""
            }
        }
    }

    @Composable fun heading(gap: Dp) = Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(gap)) {
        DibaMark(Modifier.size(width = 30.dp, height = 40.dp))
        Txt(title, size = 21, weight = FontWeight.SemiBold)
        Txt(sub, size = 13, color = T.mute, align = TextAlign.Center)
        Row(Modifier.height(18.dp).offset(x = shake.value.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(length) { i -> Box(Modifier.size(16.dp).clip(CircleShape).then(if (i < entered.length) Modifier.background(T.brand) else Modifier.border(2.dp, T.mute, CircleShape))) }
        }
    }
    @Composable fun keypad(key: Dp, gap: Dp) = Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("cancel", "0", "back")).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                row.forEach { k ->
                    val digit = k.length == 1
                    Box(Modifier.size(key).clip(CircleShape).background(if (digit) T.panel else Color.Transparent).clickable { press(k) }, contentAlignment = Alignment.Center) {
                        when (k) {
                            "cancel" -> Txt("Cancel", size = 14, color = T.mute, weight = FontWeight.Medium)
                            "back" -> LineIcon(BACKSPACE, T.mute, 26.dp)
                            else -> Txt(k, size = 24, color = T.fg, weight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(T.bg)) {
        if (maxHeight < 560.dp) {
            // short or landscape screen: heading on the left, keys on the right
            Row(Modifier.fillMaxSize().padding(horizontal = 28.dp), horizontalArrangement = Arrangement.spacedBy(36.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                heading(14.dp)
                keypad(58.dp, 10.dp)
            }
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically)) {
                heading(20.dp); keypad(64.dp, 12.dp)
            }
        }
    }
}
