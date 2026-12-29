package com.mobileobs.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mobileobs.domain.Layer

private val services = listOf(
    "Twitch" to "https://www.twitch.tv/popout/КАНАЛ/chat",
    "YouTube" to "https://www.youtube.com/live_chat?is_popout=1&v=ID_ЭФИРА",
    "DonationAlerts" to "https://www.donationalerts.com/widget/",
    "Streamlabs" to "https://streamlabs.com/alert-box/",
)
private val sizes = listOf(400 to 600, 800 to 600, 1280 to 720, 800 to 200)

@Composable
private fun Line(content: @Composable RowScope.() -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)

@Composable
fun BrowserProps(l: Layer, save: (Layer) -> Unit) = key(l.id) {
    var url by remember(l.content) { mutableStateOf(l.content.substringBefore('\n')) }
    var css by remember(l.content) { mutableStateOf(l.content.substringAfter('\n', "")) }
    var zoom by remember(l.speed) { mutableFloatStateOf(l.speed) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Line { services.forEach { (name, link) -> AssistChip({ url = link }, { Text(name) }) } }
        OutlinedTextField(url, { url = it.replace("\n", "") }, Modifier.fillMaxWidth(),
            label = { Text("Ссылка") }, singleLine = true)
        OutlinedTextField(css, { css = it }, Modifier.fillMaxWidth(), label = { Text("Свой CSS") }, maxLines = 6)
        Button({
            val link = url.trim()
            val full = if (link.isEmpty() || link.startsWith("http")) link else "https://$link"
            save(l.copy(content = "$full\n$css"))
        }, Modifier.fillMaxWidth()) { Text("Применить") }
        Line {
            sizes.forEach { (w, h) ->
                FilterChip(l.camW == w && l.camH == h, { save(l.copy(camW = w, camH = h)) }, { Text("$w×$h") })
            }
        }
        Text("Масштаб страницы ${(zoom * 100).toInt()}%")
        Slider(zoom, { zoom = it }, valueRange = 0.5f..3f, onValueChangeFinished = { save(l.copy(speed = zoom)) })
        OutlinedButton({ save(l.copy(turn = l.turn + 1)) }, Modifier.fillMaxWidth()) { Text("Перезагрузить") }
    }
}
