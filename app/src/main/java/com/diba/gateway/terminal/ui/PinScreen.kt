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

/** Settings are for installers and admins, so every way in goes through this PIN pad. */
@Composable
fun PinScreen(correctPin: () -> String, onSuccess: () -> Unit, onCancel: () -> Unit) {
    var entered by remember { mutableStateOf("") }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    fun press(k: String) {
        Sounds.tap()
        if (k == "back") { entered = entered.dropLast(1); return }
        if (entered.length >= 8) return
        entered += k
        val pin = correctPin()
        if (entered.length >= pin.length) {
            if (entered == pin) { Sounds.current?.button(Sounds.Chime.PIN_OK); scope.launch { delay(150); entered = ""; onSuccess() } }
            else scope.launch {
                Sounds.current?.button(Sounds.Chime.PIN_WRONG)
                shake.animateTo(-8f, tween(60)); shake.animateTo(8f, tween(100)); shake.animateTo(-6f, tween(80)); shake.animateTo(0f, tween(60))
                entered = ""
            }
        }
    }

    @Composable fun heading(gap: Dp) = Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(gap)) {
        DibaMark(Modifier.size(width = 30.dp, height = 40.dp))
        Txt("Enter PIN", size = 21, weight = FontWeight.SemiBold)
        Txt("Settings are for installers and admins.", size = 13, color = T.mute, align = TextAlign.Center)
        Row(Modifier.height(18.dp).offset(x = shake.value.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(correctPin().length) { i -> Box(Modifier.size(16.dp).clip(CircleShape).then(if (i < entered.length) Modifier.background(T.brand) else Modifier.border(2.dp, T.mute, CircleShape))) }
        }
    }
    @Composable fun keypad(key: Dp, gap: Dp) = Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("", "0", "back")).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                row.forEach { k ->
                    if (k.isEmpty()) Box(Modifier.size(key))
                    else Box(Modifier.size(key).clip(CircleShape).background(if (k == "back") Color.Transparent else T.panel).clickable { press(k) }, contentAlignment = Alignment.Center) {
                        Txt(if (k == "back") "Back" else k, size = if (k == "back") 14 else 24, color = if (k == "back") T.mute else T.fg, weight = FontWeight.Medium)
                    }
                }
            }
        }
    }
    @Composable fun cancel() = Txt("Cancel", Modifier.clickable { Sounds.tap(); onCancel() }.padding(12.dp), size = 14, color = T.mute)

    BoxWithConstraints(Modifier.fillMaxSize().background(T.bg)) {
        if (maxHeight < 560.dp) {
            // short or landscape screen: heading on the left, keys on the right
            Row(Modifier.fillMaxSize().padding(horizontal = 28.dp), horizontalArrangement = Arrangement.spacedBy(36.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) { heading(14.dp); cancel() }
                keypad(58.dp, 10.dp)
            }
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)) {
                heading(20.dp); keypad(64.dp, 12.dp); cancel()
            }
        }
    }
}
