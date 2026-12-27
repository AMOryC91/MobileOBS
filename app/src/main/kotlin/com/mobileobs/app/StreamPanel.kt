package com.mobileobs.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.media.Recorder
import com.mobileobs.media.RecordingService
import com.mobileobs.domain.VideoSettings
import com.mobileobs.domain.scaledSize
import com.mobileobs.media.ScenePreviewView
import com.mobileobs.media.StreamQuality
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mobileobs.media.Streamer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

private fun secretKey(): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey("stream", null) as? SecretKey)?.let { return it }
    val spec = KeyGenParameterSpec.Builder("stream", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
    return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(spec) }.generateKey()
}

private fun seal(text: String): String {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
    return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
}

private fun open(data: String): String = runCatching {
    val bytes = Base64.decode(data, Base64.NO_WRAP)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes, 0, 12))
    String(cipher.doFinal(bytes, 12, bytes.size - 12))
}.getOrDefault("")

private data class Profile(val name: String, val url: String, val key: String, val retries: Int, val delay: Int,
    val height: Int = 720, val fps: Int = 30, val kbps: Int = 3000, val audio: Int = 128, val gop: Int = 2)

private fun load(context: Context): List<Profile> = runCatching {
    val array = JSONArray(context.getSharedPreferences("stream", 0).getString("profiles", "[]"))
    List(array.length()) {
        val j = array.getJSONObject(it)
        Profile(j.getString("name"), j.getString("url"), open(j.getString("key")), j.getInt("retries"), j.getInt("delay"), j.optInt("height", 720), j.optInt("fps", 30),
            j.optInt("kbps", 3000), j.optInt("audio", 128), j.optInt("gop", 2))
    }
}.getOrDefault(emptyList())

private fun store(context: Context, profiles: List<Profile>) {
    val array = JSONArray()
    profiles.forEach {
        array.put(JSONObject().put("name", it.name).put("url", it.url).put("key", seal(it.key))
            .put("retries", it.retries).put("delay", it.delay).put("height", it.height).put("fps", it.fps)
            .put("kbps", it.kbps).put("audio", it.audio).put("gop", it.gop))
    }
    context.getSharedPreferences("stream", 0).edit().putString("profiles", array.toString()).apply()
}

private const val YOUTUBE = "rtmps://a.rtmps.youtube.com:443/live2"
private const val TWITCH = "rtmp://live.twitch.tv/app"

@Composable
fun StreamPanel(vm: StudioViewModel) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val preview: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                val metrics = LocalContext.current.resources.displayMetrics
                val (w, h) = scaledSize(metrics.widthPixels, metrics.heightPixels, 720)
                key(w, h) {
                    AndroidView({ ScenePreviewView(it, w, h) }, Modifier.heightIn(max = 420.dp).aspectRatio(w.toFloat() / h))
                }
                    }
        }
        if (maxWidth >= 840.dp) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            preview(Modifier.weight(1f))
            Column(Modifier.width(380.dp)) { StreamSettings(vm) }
        } else Column {
            preview(Modifier.fillMaxWidth())
            StreamSettings(vm)
        }
    }
}

@Composable
private fun StreamSettings(vm: StudioViewModel) {
    val context = LocalContext.current
    var profiles by remember { mutableStateOf(load(context)) }
    var p by remember { mutableStateOf(profiles.firstOrNull() ?: Profile("YouTube", YOUTUBE, "", 5, 5)) }
    var visible by remember { mutableStateOf(false) }
    val state by Streamer.state.collectAsStateWithLifecycle()
    val recorder by Recorder.state.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }

    @Composable fun chips(items: List<Pair<String, Profile>>) = Row(
        Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) { items.forEach { (label, value) -> FilterChip(p == value, { p = value }, { Text(label) }) } }

    val running by RecordingService.running.collectAsStateWithLifecycle()
    val capture = rememberCapture(VideoSettings(p.height, p.fps, p.kbps), false, p.audio, p.gop) {
        Streamer.stop("Захват экрана отклонён")
    }

    Column(Modifier.widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (state.live) "🔴 LIVE ${(now - state.since).coerceAtLeast(0) / 1000} с" else state.status,
            style = MaterialTheme.typography.titleLarge)
        if (state.active) {
            Text("${state.info}\nОтправка: ${state.bitrate / 1000} кбит/с · передано ${state.bytes / 1_000_000} МБ")
            Text("FPS кодера: ${state.fps} · потерянные кадры: нет данных")
        }
        chips(profiles.map { it.name to it })
        chips(listOf("YouTube" to p.copy(url = YOUTUBE), "Twitch" to p.copy(url = TWITCH), "Свой" to p.copy(url = "")))
        OutlinedTextField(p.name, { p = p.copy(name = it) }, Modifier.fillMaxWidth(), label = { Text("Название профиля") })
        OutlinedTextField(p.url, { p = p.copy(url = it) }, Modifier.fillMaxWidth(), label = { Text("Server URL") })
        OutlinedTextField(p.key, { p = p.copy(key = it) }, Modifier.fillMaxWidth(), label = { Text("Stream Key") },
            singleLine = true,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { TextButton({ visible = !visible }) { Text(if (visible) "Скрыть" else "Показать") } })
        Text("Попыток переподключения: ${p.retries}")
        Slider(p.retries.toFloat(), { p = p.copy(retries = it.toInt()) }, valueRange = 0f..20f)
        Text("Пауза между попытками: ${p.delay} с")
        Slider(p.delay.toFloat(), { p = p.copy(delay = it.toInt()) }, valueRange = 2f..30f)
        chips(listOf("Low" to p.copy(height = 480, fps = 30, kbps = 1500), "Medium" to p.copy(height = 720, fps = 30, kbps = 3000),
            "High" to p.copy(height = 1080, fps = 30, kbps = 6000)))
        chips(listOf(480, 720, 1080).map { "${it}p" to p.copy(height = it) } + listOf(30, 60).map { "$it FPS" to p.copy(fps = it) })
        Text("H.264, ${p.kbps} кбит/с")
        Slider(p.kbps.toFloat(), { p = p.copy(kbps = it.toInt()) }, valueRange = 500f..12000f)
        chips(listOf(96, 128, 192).map { "AAC $it" to p.copy(audio = it) } + listOf(1, 2, 4).map { "GOP $it с" to p.copy(gop = it) })
        val scope = rememberCoroutineScope()
        var check by remember { mutableStateOf("") }
        TextButton({
            scope.launch {
                check = withContext(Dispatchers.IO) {
                    runCatching {
                        val uri = java.net.URI(p.url.trim())
                        val port = if (uri.port > 0) uri.port else if (uri.scheme == "rtmps") 443 else 1935
                        java.net.Socket().use { it.connect(java.net.InetSocketAddress(uri.host!!, port), 5000) }
                        "Сервер отвечает (ключ не проверялся)"
                    }.getOrElse { "Нет связи: ${it.javaClass.simpleName}" }
                }
            }
        }) { Text("Проверить сервер") }
        if (check.isNotEmpty()) Text(check)
        TextButton({ profiles = profiles.filter { it.name != p.name }; store(context, profiles) }) { Text("Удалить профиль") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({
                profiles = profiles.filter { it.name != p.name } + p
                store(context, profiles)
            }) { Text("Сохранить профиль") }
            if (state.active) Button({ Streamer.stop() }) { Text("STOP STREAM") }
            else Button({
                Streamer.quality = StreamQuality(VideoSettings(p.height, p.fps, p.kbps), p.gop)
                Streamer.start(p.url, p.key, p.retries, p.delay)
                if (!running && Streamer.state.value.active) capture()
            }, enabled = p.key.isNotBlank() && p.url.isNotBlank()) { Text("START STREAM") }
        }
        RecordingPanel(vm)
    }
}
