package com.mobileobs.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mobileobs.domain.VideoSettings

private val sections = listOf(
    "Studio", "Scenes", "Sources", "Audio Mixer",
    "Recording", "Streaming", "Video Output", "Settings", "Diagnostics",
)

@Composable
fun ObsRoot(vm: StudioViewModel = hiltViewModel()) {
    val nav = rememberNavController()
    val current = nav.currentBackStackEntryAsState().value?.destination?.route ?: "Studio"
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    fun open(route: String) = nav.navigate(route) {
        popUpTo("Studio")
        launchSingleTop = true
    }
    val host: @Composable (Modifier) -> Unit = { modifier ->
        NavHost(nav, startDestination = "Studio", modifier = modifier.padding(16.dp)) {
            sections.forEach { route -> composable(route) { Screen(route, vm) } }
        }
    }
    Surface(Modifier.fillMaxSize()) {
        if (wide) Row(Modifier.safeDrawingPadding()) {
            Column(Modifier.width(160.dp).verticalScroll(rememberScrollState())) {
                sections.forEach {
                    TextButton(onClick = { open(it) }, enabled = it != current) { Text(it) }
                }
            }
            host(Modifier.weight(1f))
        } else Column(Modifier.safeDrawingPadding()) {
            ScrollableTabRow(selectedTabIndex = sections.indexOf(current).coerceAtLeast(0)) {
                sections.forEach {
                    Tab(selected = it == current, onClick = { open(it) }, text = { Text(it) })
                }
            }
            host(Modifier.weight(1f))
        }
    }
}

@Composable
private fun Screen(route: String, vm: StudioViewModel) {
    if (route == "Scenes" || route == "Sources") return SceneEditor(vm)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (route) {
            "Studio" -> Studio(vm)
            "Recording" -> RecordingPanel(vm)
            "Streaming" -> StreamPanel(vm)
            "Video Output" -> OutputPanel(vm)
            "Audio Mixer" -> AudioMixer()
            "Settings" -> Settings(vm)
            "Diagnostics" -> {
                Text("Видеоэнкодеры устройства", style = MaterialTheme.typography.titleMedium)
                vm.encoders.forEach { Text(it) }
            }
            else -> Text("$route: пока не реализовано, см. ROADMAP.md")
        }
    }
}

@Composable
private fun Studio(vm: StudioViewModel) {
    val scenes by vm.scenes.collectAsStateWithLifecycle(emptyList())
    val active by vm.activeId.collectAsStateWithLifecycle(null)
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black),
        contentAlignment = Alignment.Center) {
        Text(scenes.find { it.id == active }?.name ?: "Сцена не выбрана", color = Color.White)
    }
    scenes.forEach {
        FilterChip(selected = it.id == active, onClick = { vm.select(it.id) },
            label = { Text(it.name) })
    }
    RecordingPanel(vm)
}

@Composable
fun Scenes(vm: StudioViewModel) {
    val scenes by vm.scenes.collectAsStateWithLifecycle(emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(name, { name = it }, label = { Text("Название сцены") })
    Button(onClick = { vm.add(name); name = "" }, enabled = name.isNotBlank()) { Text("Добавить") }
    var doomed by remember { mutableStateOf<Long?>(null) }
    scenes.forEach {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(it.name, Modifier.weight(1f))
            TextButton(onClick = { vm.select(it.id) }) { Text("Выбрать") }
            TextButton(onClick = { vm.duplicate(it) }) { Text("⧉") }
            TextButton(onClick = { vm.rename(it.id, name) }, enabled = name.isNotBlank()) { Text("✎") }
            TextButton(onClick = { doomed = it.id }) { Text("✕") }
        }
    }
    doomed?.let { id ->
        AlertDialog(
            onDismissRequest = { doomed = null },
            title = { Text("Удалить сцену и её источники?") },
            confirmButton = { TextButton(onClick = { vm.delete(id); doomed = null }) { Text("Удалить") } },
            dismissButton = { TextButton(onClick = { doomed = null }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun Settings(vm: StudioViewModel) {
    val v by vm.video.collectAsStateWithLifecycle(VideoSettings())
    Choice("Разрешение", listOf(720, 1080), v.height) { vm.save(v.copy(height = it)) }
    Choice("FPS", listOf(30, 60), v.fps) { vm.save(v.copy(fps = it)) }
    Choice("Битрейт, кбит/с", listOf(2500, 4000, 6000), v.bitrateKbps) {
        vm.save(v.copy(bitrateKbps = it))
    }
}

@Composable
private fun Choice(title: String, options: List<Int>, selected: Int, pick: (Int) -> Unit) {
    Text(title)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach {
            FilterChip(selected = it == selected, onClick = { pick(it) }, label = { Text("$it") })
        }
    }
}
