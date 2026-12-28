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

enum class HideMode(val title: String, val note: String) {
    FREEZE("Заморозка кадра", "Зрители видят кадр до открытия панели"),
    BLUR("Размытие панели", "Размыта только область панели"),
}

private fun prefs(context: Context) = context.getSharedPreferences("overlay", 0)

fun hideMode(context: Context): HideMode =
    HideMode.entries.firstOrNull { it.name == prefs(context).getString("hide", null) } ?: HideMode.FREEZE

@Composable
fun HideModeCards() {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(hideMode(context)) }
    Text("Режим скрытия панели", style = MaterialTheme.typography.titleSmall)
    HideMode.entries.forEach { mode ->
        val on = mode == selected
        Surface(
            onClick = { selected = mode; prefs(context).edit().putString("hide", mode.name).apply() },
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
