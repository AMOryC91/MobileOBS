package com.mobileobs.app

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.content.Intent
import android.provider.Settings
import com.mobileobs.media.AppGate
import com.mobileobs.media.SceneBus

/** Пакет ("" — весь экран) и название. */
fun savedApp(context: Context): Pair<String, String> = context.getSharedPreferences("capture", 0).let {
    (it.getString("app", "") ?: "") to (it.getString("label", "") ?: "")
}

/** Общий выбор для приложения и плавающей панели. */
private var captureChoice by mutableStateOf<Pair<String, String>?>(null)

fun currentApp(context: Context) = captureChoice ?: savedApp(context)

fun chooseApp(context: Context, app: String, label: String) {
    captureChoice = app to label
    SceneBus.captureApp = app
    context.getSharedPreferences("capture", 0).edit().putString("app", app).putString("label", label).apply()
}

@Composable
fun CaptureSelector() {
    val context = LocalContext.current
    val choice = currentApp(context)
    var picking by remember { mutableStateOf(false) }
    fun choose(app: String, label: String) = chooseApp(context, app, label)
    SideEffect { SceneBus.captureApp = choice.first }
    var menu by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ menu = true }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Text(if (choice.first.isEmpty()) "Весь экран ▾" else "${choice.second} ▾", maxLines = 1)
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("Весь экран") }, { menu = false; choose("", "") })
            DropdownMenuItem({ Text("Отдельное приложение…") }, { menu = false; picking = true })
        }
    }
    if (choice.first.isNotEmpty()) {
        if (!AppGate.allowed(context)) {
            Text("Без этого разрешения вместо приложения будет пусто", color = MaterialTheme.colorScheme.error)
            Button({ openUsageAccess(context) }) { Text("Дать доступ к использованию") }
        }
    }
    if (picking) AppPicker({ picking = false }, ::choose)
}

fun openUsageAccess(context: Context) {
    context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
