package com.mobileobs.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun OverlayToggle() {
    val context = LocalContext.current
    val shown by OverlayService.running.collectAsStateWithLifecycle()
    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
        val service = Intent(context, OverlayService::class.java)
        if (shown) context.stopService(service)
        else if (Settings.canDrawOverlays(context)) context.startForegroundService(service)
        else {
            Toast.makeText(context, "Разрешите показ поверх других приложений и нажмите кнопку ещё раз",
                Toast.LENGTH_LONG).show()
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")))
        }
    }) { Text(if (shown) "Убрать плавающую панель" else "Плавающая панель") }
    HideModeCards()
}
