package io.github.andymantell.thermostat.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.andymantell.thermostat.model.Floor
import kotlinx.coroutines.flow.collectLatest

@Composable
fun ThermostatScreen(model: AppViewModel) = ThermostatTheme {
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(model) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.poll() } }

    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences("app", 0)
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("askedToNotify", false)) {
            prefs.edit { putBoolean("askedToNotify", true) }
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model) {
        model.messages.collectLatest {
            // A new message replaces the one on screen.
            val result = snackbar.showSnackbar(it.text, it.undo?.let { "Undo" }, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) it.undo?.invoke()
        }
    }
    Screens(model, snackbar)
}

@Composable
fun Screens(model: AppViewModel, snackbar: SnackbarHostState) {
    val house by model.house.collectAsStateWithLifecycle()
    val views = Floor.entries.associateWith { FloorView(it, house.floor(it), house) }
    BackHandler(model.back() != null) { model.back()?.let(model::go) }

    CompositionLocalProvider(LocalContentColor provides palette.ink) {
        // The house stands on a coloured ground, which reaches behind the status bar.
        val behind by animateColorAsState(if (model.screen == Screen.Home) palette.ground else palette.background, tween(220), label = "ground")
        Box(Modifier.fillMaxSize().background(behind)) {
            Box(Modifier.fillMaxWidth().windowInsetsBottomHeight(WindowInsets.safeDrawing).background(palette.background).align(Alignment.BottomCenter))
        }
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            // On a tablet or a phone on its side, the content stays a comfortable width.
            Column(Modifier.fillMaxHeight().widthIn(max = 600.dp).fillMaxWidth().align(Alignment.TopCenter)) {
                Box(Modifier.weight(1f)) {
                    AnimatedContent(
                        model.screen, Modifier.fillMaxSize(), label = "screen",
                        contentKey = { if (it is Screen.OneFloor) it.floor else it::class },
                        transitionSpec = {
                            when (targetState.depth.compareTo(initialState.depth)) {
                                0 -> fadeIn(tween(200, 60)) togetherWith fadeOut(tween(90))
                                else -> {
                                    val side = if (targetState.depth > initialState.depth) 1 else -1
                                    (slideInHorizontally { side * it / 5 } + fadeIn(tween(220, 40))) togetherWith
                                        (slideOutHorizontally { -side * it / 5 } + fadeOut(tween(120)))
                                }
                            }
                        },
                    ) { screen ->
                        Column(Modifier.fillMaxSize()) {
                            when (screen) {
                                Screen.Home -> HomeScreen(model, house, views)
                                is Screen.OneFloor -> FloorScreen(model, house, views.getValue(screen.floor), screen)
                                is Screen.OneDay -> DayScreen(model, house, screen.floor, screen.day)
                                Screen.House -> HouseSettingsScreen(model, house, views)
                                Screen.Demo -> DemoScreen(model, house)
                            }
                        }
                    }
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter)) { Snackbar(it, shape = RoundedCornerShape(16.dp)) }
                }
                SaveBars(model, house)
                if (model.screen !is Screen.OneDay && model.screen != Screen.Demo) NavigationBar(model)
            }
        }
        model.clash?.let {
            Ask(
                "Someone else changed this schedule",
                "The ${it.label.lowercase()} schedule was saved from another phone while you were editing. Choose which one to keep.",
                yes = "Keep mine", no = "Use theirs",
                onNo = model::useTheirs, onClose = model::closeClash, onYes = { model.saveWeek(it, keepMine = true) },
            )
        }
    }
}

private val Screen.depth: Int
    get() = when (this) {
        is Screen.OneDay, Screen.Demo -> 1
        else -> 0
    }

@Composable
private fun NavigationBar(model: AppViewModel) {
    val screen = model.screen
    Column(Modifier.background(palette.background)) {
        Line()
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 6.dp, bottom = 8.dp).selectableGroup()) {
            Item("Home", Icons.Home, screen == Screen.Home, Modifier.weight(1f)) { model.go(Screen.Home) }
            for ((floor, icon) in listOf(Floor.Upstairs to Icons.Upstairs, Floor.Downstairs to Icons.Downstairs)) {
                Item(floor.label, icon, (screen as? Screen.OneFloor)?.floor == floor, Modifier.weight(1f)) { model.openFloor(floor) }
            }
            Item("Settings", Icons.Settings, screen == Screen.House, Modifier.weight(1f)) { model.go(Screen.House) }
        }
    }
}

@Composable
private fun Item(name: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.clip(RoundedCornerShape(15.dp)).selectable(selected, role = Role.Tab, onClick = onClick).padding(vertical = 2.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    val ink by animateColorAsState(if (selected) palette.ink else palette.soft, label = "item")
    val width by animateDpAsState(if (selected) 60.dp else 34.dp, spring(dampingRatio = 0.7f, stiffness = 500f), label = "item")
    val fill by animateColorAsState(if (selected) palette.cool else palette.cool.copy(alpha = 0f), label = "item")
    Box(
        Modifier.size(60.dp, 30.dp).drawBehind {
            val w = width.toPx()
            drawRoundRect(fill, Offset((size.width - w) / 2, 0f), Size(w, size.height), CornerRadius(size.height / 2))
        },
        Alignment.Center,
    ) { Glyph(icon, tint = ink) }
    Fitted(name, 14, colour = ink, weight = if (selected) FontWeight.Bold else FontWeight.Medium)
}
