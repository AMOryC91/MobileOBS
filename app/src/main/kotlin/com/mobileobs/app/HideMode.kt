package com.mobileobs.app

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow

enum class HideMode(val title: String, val note: String) {
    FREEZE("Заморозка кадра", "Зрители видят кадр до открытия панели"),
    BLUR("Размытие панели", "Размыта только область панели"),
}

private fun prefs(context: Context) = context.getSharedPreferences("overlay", 0)

fun hideMode(context: Context): HideMode =
    HideMode.entries.firstOrNull { it.name == prefs(context).getString("hide", null) } ?: HideMode.FREEZE

private val chosen = MutableStateFlow<HideMode?>(null)

fun setHideMode(context: Context, mode: HideMode) {
    chosen.value = mode
    prefs(context).edit().putString("hide", mode.name).apply()
}

/** Общее состояние выбора: карточки и быстрая кнопка не расходятся. */
@Composable
fun currentHideMode(): HideMode {
    val context = LocalContext.current
    val value by chosen.collectAsStateWithLifecycle()
    return value ?: hideMode(context)
}

@Composable
fun HideModeCards() {
    val context = LocalContext.current
    val selected = currentHideMode()
    Text("Режим скрытия панели", style = MaterialTheme.typography.titleSmall)
    HideMode.entries.forEach { mode ->
        val on = mode == selected
        Surface(
            onClick = { setHideMode(context, mode) },
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, if (on) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(if (mode == HideMode.FREEZE) Icons.Rounded.AcUnit else Icons.Rounded.BlurOn, null)
                Column {
                    Text(mode.title, style = MaterialTheme.typography.labelLarge)
                    Text(mode.note, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
