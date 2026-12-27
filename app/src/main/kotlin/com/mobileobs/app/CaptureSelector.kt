package com.mobileobs.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mobileobs.media.SceneBus

/** Пакет ("" — весь экран) и название. */
fun savedApp(context: Context): Pair<String, String> = context.getSharedPreferences("capture", 0).let {
    (it.getString("app", "") ?: "") to (it.getString("label", "") ?: "")
}

@Composable
fun CaptureSelector() {
    val context = LocalContext.current
    var choice by remember { mutableStateOf(savedApp(context)) }
    var picking by remember { mutableStateOf(false) }
    fun choose(app: String, label: String) {
        choice = app to label
        SceneBus.captureApp = app
        context.getSharedPreferences("capture", 0).edit().putString("app", app).putString("label", label).apply()
    }
    SideEffect { SceneBus.captureApp = choice.first }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(choice.first.isEmpty(), { choose("", "") }, { Text("Весь экран") })
        FilterChip(choice.first.isNotEmpty(), { picking = true },
            { Text(if (choice.first.isEmpty()) "Отдельное приложение" else "Приложение: ${choice.second}") })
    }
    if (choice.first.isNotEmpty()) Text(
        if (android.os.Build.VERSION.SDK_INT >= 34)
            "В системном окне выберите «Одно приложение» и ${choice.second}"
        else "Захват одного приложения на этой версии Android недоступен",
    )
    if (picking) AppPicker({ picking = false }, ::choose)
}
