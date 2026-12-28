package com.mobileobs.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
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

private val icons = listOf(
    Icons.Rounded.Dashboard, Icons.Rounded.Movie, Icons.Rounded.Layers,
    Icons.Rounded.GraphicEq, Icons.Rounded.FiberManualRecord, Icons.Rounded.Sensors,
    Icons.Rounded.AspectRatio, Icons.Rounded.Settings, Icons.Rounded.MonitorHeart,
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
        NavHost(nav, startDestination = "Studio", modifier = modifier.padding(8.dp)) {
            sections.forEach { route -> composable(route) { Screen(route, vm) { open("Streaming") } } }
        }
    }
    Surface(Modifier.fillMaxSize()) {
        if (wide) Row(Modifier.safeDrawingPadding()) {
            NavigationRail(Modifier.width(104.dp), containerColor = MaterialTheme.colorScheme.surface) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    sections.forEachIndexed { i, it ->
                        NavigationRailItem(selected = it == current, onClick = { open(it) },
                            modifier = Modifier.width(104.dp),
                            icon = { Icon(icons[i], null) },
                            label = { Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 1) })
                    }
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
private fun Screen(route: String, vm: StudioViewModel, openStreaming: () -> Unit) {
    if (route == "Studio") return StudioScreen(vm, openStreaming)
    if (route == "Scenes" || route == "Sources") return SceneEditor(vm)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Panel(route, Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
            when (route) {
                "Recording" -> RecordingPanel(vm)
                "Streaming" -> StreamPanel(vm)
                "Video Output" -> OutputPanel(vm)
                "Audio Mixer" -> AudioMixer()
                "Settings" -> Settings(vm)
                "Diagnostics" -> {
                    Text("Видеоэнкодеры устройства", style = MaterialTheme.typography.titleMedium)
                    vm.encoders.forEach { Text(it); HorizontalDivider() }
                }
                else -> Text("$route: пока не реализовано, см. ROADMAP.md")
            }
        }
    }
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
            Text(it.name, Modifier.weight(1f), maxLines = 1)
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
