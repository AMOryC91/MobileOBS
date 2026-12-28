package com.mobileobs.app

import com.mobileobs.core.ObsGradient
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.RectangleShape
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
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

private val names = listOf("Студия", "Сцены", "Источники", "Аудиомикшер",
    "Запись", "Трансляция", "Вывод видео", "Настройки", "Диагностика")

private val icons = listOf(
    Icons.Rounded.Dashboard, Icons.Rounded.Movie, Icons.Rounded.Layers,
    Icons.Rounded.GraphicEq, Icons.Rounded.FiberManualRecord, Icons.Rounded.Sensors,
    Icons.Rounded.AspectRatio, Icons.Rounded.Settings, Icons.Rounded.MonitorHeart,
)

@Composable
fun isPhone(): Boolean = LocalConfiguration.current.let { minOf(it.screenWidthDp, it.screenHeightDp) < 600 }

@Composable
fun ObsRoot(vm: StudioViewModel = hiltViewModel()) {
    val nav = rememberNavController()
    val current = nav.currentBackStackEntryAsState().value?.destination?.route ?: "Studio"
    val config = LocalConfiguration.current
    val phone = isPhone()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val compact = config.screenWidthDp < 1000 || config.screenHeightDp < 500
    fun open(route: String) {
        // Повторный переход на открытый экран пересоздавал его, и списки переставали обновляться
        if (route == nav.currentDestination?.route) return
        if (route == "Studio") nav.popBackStack("Studio", false)
        else nav.navigate(route) {
            popUpTo("Studio")
            launchSingleTop = true
        }
    }
    val host: @Composable (Modifier) -> Unit = { modifier ->
        NavHost(nav, startDestination = "Studio", modifier = modifier.padding(8.dp)) {
            sections.forEach { route -> composable(route) { Screen(route, vm) { open("Streaming") } } }
        }
    }
    // Полупрозрачные панели только на главном экране: плавающая панель и диалоги остаются плотными
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(surface = Color(0x0FFFFFFF))) {
    Surface(Modifier.fillMaxSize().background(ObsGradient), color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface) {
        if (!phone) Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.logo), null, Modifier.size(32.dp).clip(CircleShape))
                Text("Vibe OBS", Modifier.padding(start = 12.dp).weight(1f), style = MaterialTheme.typography.titleMedium)
                IconButton({ open("Settings") }) { Icon(Icons.Rounded.Settings, "Настройки") }
            }
            Row {
                if (compact) Column(Modifier.width(56.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    sections.forEachIndexed { i, it ->
                        IconButton({ open(it) }) {
                            Icon(icons[i], names[i], tint = if (it == current) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else Column(Modifier.width(208.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(8.dp)) {
                    sections.forEachIndexed { i, it ->
                        NavigationDrawerItem(label = { Text(names[i], maxLines = 1) }, selected = it == current,
                            onClick = { open(it) }, icon = { Icon(icons[i], null) },
                            modifier = Modifier.height(46.dp), shape = MaterialTheme.shapes.medium)
                    }
                }
                host(Modifier.weight(1f))
            }
        } else ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = drawer.isOpen,
            drawerContent = {
                ModalDrawerSheet(Modifier.width(280.dp).background(ObsGradient),
                    drawerShape = RectangleShape, drawerContainerColor = Color.Transparent,
                    drawerContentColor = MaterialTheme.colorScheme.onSurface) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Image(painterResource(R.drawable.logo), null, Modifier.size(32.dp).clip(CircleShape))
                            Text("Vibe OBS", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
                        }
                        sections.forEachIndexed { i, it ->
                            NavigationDrawerItem(label = { Text(names[i], maxLines = 1) }, selected = it == current,
                                onClick = { open(it); scope.launch { drawer.close() } },
                                icon = { Icon(icons[i], null) }, shape = MaterialTheme.shapes.medium)
                        }
                    }
                }
            },
        ) {
            Column(Modifier.safeDrawingPadding()) {
                val index = sections.indexOf(current).coerceAtLeast(0)
                Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ scope.launch { drawer.open() } }) { Icon(Icons.Rounded.Menu, "Меню") }
                    Icon(icons[index], null, Modifier.padding(start = 4.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(names[index], Modifier.padding(start = 12.dp), maxLines = 1,
                        style = MaterialTheme.typography.titleMedium)
                }
                host(Modifier.weight(1f))
            }
            BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
        }
    }
    }
}

@Composable
private fun Screen(route: String, vm: StudioViewModel, openStreaming: () -> Unit) {
    if (route == "Studio") return StudioScreen(vm, openStreaming)
    if (route == "Scenes") return ScenesScreen(vm)
    if (route == "Sources") return SourcesScreen(vm)
    if (route == "Streaming") return StreamPanel(vm)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Panel(names[sections.indexOf(route)], Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
            when (route) {
                "Recording" -> RecordingPanel(vm)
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
        ObsDialog(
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
