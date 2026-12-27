package com.mobileobs.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class AppInfo(val id: String, val label: String, val icon: ImageBitmap)

private fun launchable(context: Context): List<AppInfo> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .distinctBy { it.activityInfo.packageName }
        .filter { it.activityInfo.packageName != context.packageName }
        .map {
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val drawable = it.loadIcon(pm)
            drawable.setBounds(0, 0, 96, 96)
            drawable.draw(Canvas(bitmap))
            AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString(), bitmap.asImageBitmap())
        }
        .sortedBy { it.label.lowercase() }
}

@Composable
fun AppPicker(close: () -> Unit, pick: (String, String) -> Unit) {
    val context = LocalContext.current
    val apps by produceState<List<AppInfo>?>(null) { value = withContext(Dispatchers.IO) { launchable(context) } }
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<AppInfo?>(null) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Выбор приложения") },
        text = {
            Column {
                Text("В сцену попадёт только это приложение. Нужен доступ к данным об использовании.")
                OutlinedTextField(query, { query = it }, label = { Text("Поиск") }, singleLine = true)
                val list = apps
                if (list == null) CircularProgressIndicator()
                else LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(list.filter { it.label.contains(query, ignoreCase = true) }, key = { it.id }) { app ->
                        Row(Modifier.fillMaxWidth().clickable { chosen = app }.padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Image(app.icon, null, Modifier.size(40.dp))
                            Text(app.label, Modifier.padding(start = 10.dp).weight(1f))
                            RadioButton(chosen?.id == app.id, { chosen = app })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ chosen?.let { pick(it.id, it.label) }; close() }, enabled = chosen != null) { Text("Добавить") }
        },
        dismissButton = { TextButton(close) { Text("Отмена") } },
    )
}
