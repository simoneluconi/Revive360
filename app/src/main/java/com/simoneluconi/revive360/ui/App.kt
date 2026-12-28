package com.simoneluconi.revive360.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.simoneluconi.revive360.settings.AppLanguages
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simoneluconi.revive360.Revive360App
import com.simoneluconi.revive360.R
import com.simoneluconi.revive360.media.PhoneItem
import com.simoneluconi.revive360.link.CompanionWifi
import com.simoneluconi.revive360.ui.theme.AppTheme
import com.simoneluconi.revive360.ui.theme.LocalAppColors
import kotlinx.coroutines.delay

/** The app's screens; the back stack is a plain list. */
sealed interface Screen {
    data object Home : Screen
    /** The page of the camera in use (picked in the list on [Home]). */
    data object Camera : Screen
    /** Pairs a new camera, or sets up [replaceId] again. */
    data class Pair(val replaceId: String? = null) : Screen
    data object Gallery : Screen
    data class File(val path: String) : Screen
    data object Settings : Screen
    data object Log : Screen
    data object LiveView : Screen
    data class Panorama(val path: String) : Screen
    data class PhonePanorama(val item: PhoneItem) : Screen
    /** A camera video saved on the phone, and its conversion to a 360 video. */
    data class PhoneVideo(val item: PhoneItem) : Screen
}

/** What screens need from the activity: navigation, short messages, system prompts. */
class AppActions(
    val app: Revive360App,
    val navigate: (Screen) -> Unit,
    val back: () -> Unit,
    /** Back to the home screen, dropping everything above it. */
    val home: () -> Unit,
    val message: (String, MessageKind) -> Unit,
    /** The system's chooser for the camera's Wi-Fi (see MainActivity.findCamera). */
    val findCamera: (onResult: (CompanionWifi.Choice) -> Unit) -> Unit,
)

enum class MessageKind { INFO, GOOD, BAD }

val LocalActions = staticCompositionLocalOf<AppActions> { error("No AppActions") }

/** Whether a screen shows a picture full screen: the app then draws under the camera cutout too. */
val LocalFullScreen = staticCompositionLocalOf<MutableState<Boolean>> { error("No full screen state") }
/** The capture bar puts its shutter here while on screen, so the volume keys can press it too. */
class ShutterRelay {
    var trigger: (() -> Unit)? = null

    /** Handles either volume key while the capture bar is on screen: fires once per press, consumes both directions. */
    fun onKey(keyCode: Int, action: Int, repeat: Int): Boolean {
        if (trigger == null || keyCode !in VOLUME_KEYS) return false
        if (action == KeyEvent.ACTION_DOWN && repeat == 0) trigger?.invoke()
        return true
    }

    private companion object {
        val VOLUME_KEYS = setOf(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_UP)
    }
}

private data class Message(val text: String, val kind: MessageKind, val id: Long = System.nanoTime())

/** One screen in the back stack; [id] tells two visits of the same screen apart. */
private data class Entry(val id: Int, val screen: Screen)

@Composable
fun AppRoot(app: Revive360App, findCamera: ((CompanionWifi.Choice) -> Unit) -> Unit) {
    val theme by app.settings.theme.collectAsStateWithLifecycle()
    val accent by app.settings.accent.collectAsStateWithLifecycle()
    val haptics by app.settings.haptics.collectAsStateWithLifecycle()
    val stack = remember {
        mutableStateListOf(Entry(0, Screen.Home)).apply {
            // Back from a language change, on the settings it was made in
            if (AppLanguages.consumeReopenSettings()) add(Entry(1, Screen.Settings))
        }
    }
    var nextId by remember { mutableIntStateOf(2) }
    var forward by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<Message?>(null) }
    // Each entry keeps its saveable state (scroll positions...) while it is in the stack
    val saved = rememberSaveableStateHolder()

    val actions = remember(app) {
        AppActions(
            app = app,
            navigate = {
                forward = true
                stack.add(Entry(nextId++, it))
            },
            back = {
                if (stack.size > 1) {
                    forward = false
                    saved.removeState(stack.removeAt(stack.lastIndex).id)
                }
            },
            home = {
                forward = false
                while (stack.size > 1) saved.removeState(stack.removeAt(stack.lastIndex).id)
            },
            message = { text, kind -> message = Message(text, kind) },
            findCamera = findCamera,
        )
    }

    AppTheme(theme, accent) {
        val fullScreen = remember { mutableStateOf(false) }
        CompositionLocalProvider(LocalActions provides actions, LocalHaptics provides haptics, LocalFullScreen provides fullScreen) {
            val colors = LocalAppColors.current
            BackHandler(enabled = stack.size > 1) { actions.back() }
            // Full screen, the picture goes edge to edge; the screen keeps its own buttons clear
            Box(
                Modifier.fillMaxSize().background(colors.bg)
                    .then(if (fullScreen.value) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing)),
            ) {
                AnimatedContent(
                    targetState = stack.last(),
                    transitionSpec = {
                        if (forward) {
                            (slideInHorizontally { it / 4 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 8 } + fadeOut())
                        } else {
                            (slideInHorizontally { -it / 8 } + fadeIn()) togetherWith (slideOutHorizontally { it / 4 } + fadeOut())
                        }
                    },
                    label = "screen",
                ) { entry ->
                    saved.SaveableStateProvider(entry.id) {
                        when (val screen = entry.screen) {
                            Screen.Home -> HomeScreen()
                            Screen.Camera -> CameraScreen()
                            is Screen.Pair -> PairScreen(screen.replaceId)
                            Screen.Gallery -> GalleryScreen()
                            is Screen.File -> FileScreen(screen.path)
                            Screen.Settings -> SettingsScreen()
                            Screen.Log -> LogScreen()
                            Screen.LiveView -> LiveViewScreen()
                            is Screen.Panorama -> PanoramaScreen(screen.path)
                            is Screen.PhonePanorama -> PhonePanoramaScreen(screen.item)
                            is Screen.PhoneVideo -> PhoneVideoScreen(screen.item)
                        }
                    }
                }
                MessageBanner(message, Modifier.align(Alignment.BottomCenter)) { message = null }
            }
        }
    }
}

@Composable
private fun MessageBanner(message: Message?, modifier: Modifier, onGone: () -> Unit) {
    val colors = LocalAppColors.current
    LaunchedEffect(message?.id) {
        if (message != null) {
            delay(2600)
            onGone()
        }
    }
    AnimatedVisibility(
        visible = message != null,
        modifier = modifier.padding(16.dp),
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
    ) {
        val shown = remember(message?.id) { message } ?: return@AnimatedVisibility
        val tint = when (shown.kind) {
            MessageKind.INFO -> colors.text
            MessageKind.GOOD -> colors.good
            MessageKind.BAD -> colors.bad
        }
        Row(
            Modifier
                .widthIn(max = 520.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(colors.text)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dot(if (shown.kind == MessageKind.INFO) colors.accent else tint)
            Spacer(Modifier.width(12.dp))
            Label(shown.text, color = colors.bg, weight = FontWeight.Bold)
        }
    }
}

/** A screen with a back button, a title, scrolling content and an optional fixed [bottomBar]. */
@Composable
fun ScreenScaffold(
    title: String,
    showBack: Boolean = true,
    scroll: Boolean = true,
    actions: @Composable () -> Unit = {},
    bottomBar: (@Composable ColumnScope.() -> Unit)? = null,
    /** No title bar and no margins: the content fills the screen (a full-screen picture) */
    bare: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val nav = LocalActions.current
    Column(Modifier.fillMaxSize()) {
        if (!bare) Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showBack) {
                RoundIconButton(AppIcons.Back, label = stringResource(R.string.back), onClick = nav.back)
                Spacer(Modifier.width(10.dp))
            }
            Label(title, Modifier.weight(1f).padding(start = if (showBack) 0.dp else 6.dp), size = 24.sp,
                weight = FontWeight.ExtraBold, maxLines = 1)
            actions()
        }
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .then(if (scroll && !bare) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = if (bare) 0.dp else 16.dp)
                .padding(bottom = if (scroll && !bare) 32.dp else 0.dp),
            verticalArrangement = if (bare) Arrangement.Center else Arrangement.spacedBy(16.dp),
            content = content,
        )
        if (bottomBar != null) {
            Hairline()
            Column(
                Modifier.fillMaxWidth().background(LocalAppColors.current.surface).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 20.dp),
                content = bottomBar,
            )
        }
    }
}
