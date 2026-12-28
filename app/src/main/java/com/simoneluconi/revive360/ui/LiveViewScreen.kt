package com.simoneluconi.revive360.ui

import android.graphics.SurfaceTexture
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import android.view.Surface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsets as ComposeInsets
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simoneluconi.revive360.EventLog
import com.simoneluconi.revive360.R
import com.simoneluconi.revive360.link.CameraController
import com.simoneluconi.revive360.link.LinkState
import com.simoneluconi.revive360.media.LiveViewDecoder
import com.simoneluconi.revive360.protocol.Capabilities
import com.simoneluconi.revive360.protocol.CameraException
import com.simoneluconi.revive360.protocol.CaptureMode
import com.simoneluconi.revive360.protocol.LiveStream
import com.simoneluconi.revive360.protocol.SettingIds
import com.simoneluconi.revive360.protocol.ShootingModes
import com.simoneluconi.revive360.settings.LiveLook
import com.simoneluconi.revive360.stitch.DualFisheye
import com.simoneluconi.revive360.stitch.Mat3
import com.simoneluconi.revive360.stitch.Projection
import com.simoneluconi.revive360.stitch.ViewState
import com.simoneluconi.revive360.ui.theme.LocalAppColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Where a shot taken from the live view is: the live view closes for it and comes back after it. */
private enum class Shot { NONE, PHOTO, RECORD_STARTING, RECORDING, RECORD_SAVING }

/**
 * The camera's live picture (protocol §5.14), as it streams it: both lenses side by side, with a
 * shutter and a record button. The camera shoots only with the live view closed: a photo closes it,
 * shoots and opens it again; a recording keeps it closed until it stops.
 */
@Composable
fun LiveViewScreen() {
    val nav = LocalActions.current
    val controller = nav.app.controller
    val colors = LocalAppColors.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()
    val link by controller.state.collectAsStateWithLifecycle()
    val status by controller.status.collectAsStateWithLifecycle()
    val caps = (link as? LinkState.Connected)?.info?.capabilities
    val recordingNow = status?.recording?.active == true
    val settings by controller.cameraSettings.collectAsStateWithLifecycle()
    // What the record button starts: the camera's mode when it records, a video otherwise
    val recordMode = settings?.values?.get(SettingIds.MODE)?.takeIf(ShootingModes::records) ?: ShootingModes.VIDEO
    // A recording already running (the camera's own button): no live view until it stops
    var shot by remember { mutableStateOf(if (controller.status.value?.recording?.active == true) Shot.RECORDING else Shot.NONE) }
    var size by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var frames by remember { mutableLongStateOf(0L) }
    var fps by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    // The error is a failed shot's, not the stream's
    var shotError by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val session = remember { LiveSession(nav.app.controller) }
    // The retry the view already acted on (update runs at every recomposition)
    val handled = remember { intArrayOf(0) }
    var full by rememberSaveable { mutableStateOf(false) }
    // Stitched into a sphere to look around, or both lenses as they come; the app keeps the choice
    val look by nav.app.settings.liveLook.collectAsStateWithLifecycle()
    val sphere = look != LiveLook.LENSES
    val upsideDown by nav.app.settings.liveUpsideDown.collectAsStateWithLifecycle()
    // The look the picture was last turned to (update runs at every recomposition)
    val shownLook = remember { arrayOfNulls<Pair<LiveLook, Boolean>>(1) }
    val model = remember { DualFisheye() }

    fun startSession(target: PanoramaView, texture: SurfaceTexture) {
        session.start(
            Surface(texture),
            onSize = { w, h ->
                size = w to h
                target.liveSide = h
            },
            onFrame = { frames = it },
            onError = { error = it },
        )
    }

    DisposableEffect(Unit) { onDispose { session.stop() } }
    BackHandler(enabled = full) { full = false }
    // A failure shows outside full screen, where its retry is
    LaunchedEffect(error) { if (error != null) full = false }
    FullScreen(full)
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            delay(1_000)
            fps = (frames - last).toInt().coerceAtLeast(0)
            last = frames
        }
    }

    // The live view again, after a shot: a new session on the same surface (see update below)
    fun reopen() {
        frames = 0L
        shot = Shot.NONE
        attempt++
    }

    /**
     * A shot failed: the live view stays closed, with the reason and its retry. A capture that timed
     * out may still be stuck in the camera, holding the memory its stream needs: opening the stream
     * then locks the camera app up (seen on the SM-R210) until the camera restarts.
     */
    fun shotFailed(e: Exception) {
        haptic(Haptic.REJECT)
        frames = 0L
        shot = Shot.NONE
        shotError = true
        error = if ((e as? CameraException)?.code == CameraException.CAPTURE_TIMEOUT) {
            resources.getString(R.string.liveview_shot_stuck)
        } else {
            Format.error(resources, e)
        }
    }

    // The live view goes first: the camera refuses a shot while it streams. Full screen stays, with
    // its buttons over the picture.
    fun closeForShot(next: Shot) {
        shot = next
        session.stop()
        frames = 0L
    }

    /**
     * Puts the camera in a shooting mode [wanted] accepts, [target] if it is in none of them. The
     * camera masks its keys while it changes modes and unmasks them once its app is idle again; a
     * shot before that is refused (the R210's "Key Masked", and no file: a capture timeout). So the
     * change waits for the live view to be gone, and the shot for the camera to settle.
     */
    suspend fun ensureMode(c: Capabilities, wanted: (String?) -> Boolean, target: String) {
        if (c.setting(SettingIds.MODE) == null) return
        if (controller.cameraSettings.value == null) controller.refreshSettings()
        if (wanted(controller.cameraSettings.value?.values?.get(SettingIds.MODE))) return
        delay(LIVE_VIEW_GONE_MS)
        controller.setSetting(SettingIds.MODE, target)
        delay(MODE_SETTLE_MS)
    }

    fun takePhoto() {
        val c = caps ?: return
        val mode = if (CaptureMode.PHOTO in c.captureModes) CaptureMode.PHOTO else c.captureModes.firstOrNull() ?: return
        closeForShot(Shot.PHOTO)
        scope.launch {
            try {
                ensureMode(c, { it == ShootingModes.PHOTO }, ShootingModes.PHOTO)
                val result = controller.capture(mode, if (mode == CaptureMode.RAW) null else c.photoQualities.firstOrNull(),
                    afterLiveView = true)
                haptic(Haptic.CONFIRM)
                nav.message(resources.getString(R.string.capture_done, result.files.size), MessageKind.GOOD)
                reopen()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                shotFailed(e)
            }
        }
    }

    fun startRecording() {
        val c = caps ?: return
        closeForShot(Shot.RECORD_STARTING)
        scope.launch {
            try {
                // Recording needs a recording mode (protocol §5.13); a photo mode switches to video
                ensureMode(c, ShootingModes::records, ShootingModes.VIDEO)
                controller.record(start = true, afterLiveView = true)
                haptic(Haptic.CONFIRM)
                shot = Shot.RECORDING
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                shotFailed(e)
            }
        }
    }

    fun stopRecording() {
        shot = Shot.RECORD_SAVING
        scope.launch {
            try {
                controller.record(start = false)
                haptic(Haptic.CONFIRM)
                controller.files.value?.firstOrNull()?.name?.let {
                    nav.message(resources.getString(R.string.record_done, it), MessageKind.GOOD)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptic(Haptic.REJECT)
                nav.message(Format.error(resources, e), MessageKind.BAD)
            } finally {
                if (controller.status.value?.recording?.active == true) shot = Shot.RECORDING else reopen()
            }
        }
    }

    // The recording stopped on the camera (its button, a full card): the live view comes back. A
    // status read that crossed the start may still say "not recording": the next one settles it.
    LaunchedEffect(shot, recordingNow) {
        if (shot == Shot.RECORDING && !recordingNow) {
            delay(RECORDING_GONE_MS)
            EventLog.log("Live view: the recording stopped on the camera")
            reopen()
        }
    }

    // The picture keeps its place in the composition in both layouts: its surface (and the
    // stream) survive the switch
    ScreenScaffold(title = stringResource(R.string.liveview_title), scroll = false, bare = full) {
        val ratio = size?.let { (w, h) -> w.toFloat() / h } ?: 2f
        // Above the picture, or over it at the top in full screen
        val lookRow: @Composable (Modifier) -> Unit = { modifier ->
            // On a narrow screen the last ones go to a second line
            FlowRow(
                modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                for (option in LiveLook.entries) {
                    Chip(stringResource(option.label), selected = look == option) { nav.app.settings.setLiveLook(option) }
                }
                // Turns the sphere; both lenses are shown as they come
                if (sphere) {
                    RoundIconButton(
                        AppIcons.Flip,
                        label = stringResource(R.string.liveview_upside_down),
                        background = if (upsideDown) colors.accent else colors.surface2,
                        tint = if (upsideDown) colors.onAccent else colors.text,
                        size = 46.dp,
                    ) { nav.app.settings.setLiveUpsideDown(!upsideDown) }
                }
            }
        }
        if (!full) lookRow(Modifier)
        // Under the picture, or over it at the bottom in full screen
        val shootRow: @Composable (Modifier) -> Unit = { modifier ->
            if (caps != null && (caps.captureModes.isNotEmpty() || caps.record)) {
                ShootRow(
                    shot = shot,
                    photo = caps.captureModes.isNotEmpty(),
                    record = caps.record,
                    recordMode = recordMode,
                    // Only a playing stream (or none) is closed for a shot: one still starting would
                    // keep the camera busy until it played
                    ready = shot == Shot.NONE && (frames > 0L || error != null),
                    onPhoto = ::takePhoto,
                    onRecord = ::startRecording,
                    onStop = ::stopRecording,
                    modifier = modifier,
                )
            }
        }
        Box(
            (if (full) Modifier.fillMaxSize().background(Color.Black) else Modifier.fillMaxWidth())
                .pointerInput(Unit) { detectTapGestures { if (shot == Shot.NONE) full = !full } },
            contentAlignment = Alignment.Center,
        ) {
          Box(
            // Full screen, the sphere takes all of it: there is no frame to keep, only a view
            (if (full && sphere) Modifier.fillMaxSize() else Modifier.aspectRatio(ratio))
                .clip(RoundedCornerShape(if (full) 0.dp else 20.dp)).background(colors.surface2),
            contentAlignment = Alignment.Center,
          ) {
            AndroidView(
                factory = { context ->
                    PanoramaView(context, model).apply {
                        showLook(look, upsideDown)
                        shownLook[0] = look to upsideDown
                        onTap = { if (shot == Shot.NONE) full = !full }
                        // Leaving the screen: the decoder must be off the surface before it goes
                        onGone = { session.stop() }
                        startLive { texture ->
                            // During a recording the live view opens after it (update below)
                            if (shot != Shot.NONE) return@startLive
                            session.stop()
                            startSession(this, texture)
                        }
                    }
                },
                update = { view ->
                    if (shownLook[0] != (look to upsideDown)) {
                        view.showLook(look, upsideDown)
                        shownLook[0] = look to upsideDown
                    }
                    // A retry: a new session on the same surface
                    val texture = view.liveTexture
                    if (attempt > handled[0] && shot == Shot.NONE && !session.running && texture != null) {
                        handled[0] = attempt
                        error = null
                        shotError = false
                        startSession(view, texture)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            when (shot) {
                Shot.RECORDING, Shot.RECORD_SAVING -> RecordingPanel(elapsedSeconds(status?.recording?.elapsedS))
                Shot.NONE -> if (frames == 0L && error == null) Spinner()
                else -> Spinner()
            }
          }
          if (full) {
              // Clear of the camera cutout; hidden while the camera shoots, the picture is gone then
              if (shot == Shot.NONE) {
                  lookRow(Modifier.align(Alignment.TopCenter).windowInsetsPadding(ComposeInsets.safeDrawing).padding(16.dp))
              }
              shootRow(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 32.dp))
          }
        }
        if (full) return@ScreenScaffold
        if (caps != null && (caps.captureModes.isNotEmpty() || caps.record)) {
            Spacer(Modifier.height(8.dp))
            shootRow(Modifier)
            Spacer(Modifier.height(8.dp))
        }
        val problem = error
        if (shot != Shot.NONE) {
            Label(
                stringResource(
                    when (shot) {
                        Shot.PHOTO -> R.string.liveview_shooting
                        Shot.RECORD_STARTING -> R.string.liveview_record_starting
                        Shot.RECORD_SAVING -> R.string.record_saving
                        else -> R.string.liveview_recording
                    },
                ),
                Modifier.fillMaxWidth(), size = 13.sp, color = colors.text2, align = TextAlign.Center,
            )
        } else if (problem != null) {
            Card(color = colors.soft(colors.bad)) {
                Label(if (shotError) problem else resources.getString(R.string.liveview_failed, problem), size = 14.sp)
                Spacer(Modifier.height(10.dp))
                PillButton(stringResource(R.string.action_retry), icon = AppIcons.Refresh) { attempt++ }
            }
        } else {
            Label(
                when {
                    frames == 0L -> stringResource(R.string.liveview_connecting)
                    else -> size?.let { (w, h) -> stringResource(R.string.liveview_info, w, h, fps) } ?: ""
                },
                Modifier.fillMaxWidth(), size = 13.sp, color = colors.text2, align = TextAlign.Center,
            )
        }
        Label(stringResource(R.string.liveview_hint_full), Modifier.fillMaxWidth(), size = 13.sp, color = colors.text2,
            align = TextAlign.Center)
        if (sphere) {
            Label(stringResource(look.hint), Modifier.fillMaxWidth(), size = 13.sp, color = colors.text2, align = TextAlign.Center)
        }
        Label(stringResource(if (sphere) R.string.liveview_hint_sphere else R.string.liveview_hint), Modifier.fillMaxWidth(), size = 13.sp, color = colors.text2,
            align = TextAlign.Center)
    }
}

private val LiveLook.label: Int
    get() = when (this) {
        LiveLook.NATURAL -> R.string.liveview_look_natural
        LiveLook.CLASSIC -> R.string.liveview_look_classic
        LiveLook.PANORAMA -> R.string.pano_mode_panorama
        LiveLook.PLANET -> R.string.pano_mode_planet
        LiveLook.LENSES -> R.string.liveview_lenses
    }

private val LiveLook.hint: Int
    get() = when (this) {
        LiveLook.NATURAL -> R.string.liveview_look_natural_hint
        LiveLook.CLASSIC -> R.string.liveview_look_classic_hint
        LiveLook.PANORAMA -> R.string.liveview_look_panorama_hint
        LiveLook.PLANET -> R.string.liveview_look_planet_hint
        LiveLook.LENSES -> R.string.liveview_hint
    }

/**
 * Turns the picture to [look]: the lens and its first view, which a double tap comes back to. The
 * way it faces is kept from one sphere look to the next. A camera [upsideDown] has its sphere
 * turned half a turn about the lenses' axis: up is up again, and the front lens still ahead.
 */
private fun PanoramaView.showLook(look: LiveLook, upsideDown: Boolean) {
    sphere = look != LiveLook.LENSES
    val level = if (upsideDown) Mat3.rotation(0f, 0f, PI) else Mat3.identity()
    val first = when (look) {
        LiveLook.NATURAL, LiveLook.LENSES -> ViewState(projection = Projection.PANNINI, fov = NATURAL_FOV)
        LiveLook.CLASSIC -> ViewState(projection = Projection.RECTILINEAR, fov = CLASSIC_FOV)
        // The whole turn, flat: the view keeps it level, as wide as a full turn across its band
        LiveLook.PANORAMA -> ViewState(projection = Projection.CYLINDRICAL)
        // Straight down (positive pitch looks down) through a wide stereographic lens
        LiveLook.PLANET -> ViewState(projection = Projection.STEREOGRAPHIC, pitch = PI_2, fov = PLANET_FOV)
    }
        .copy(level = level)
    home = first
    setView(first.copy(yaw = view.yaw))
}

/** Across the longer side of the screen, degrees (see [PanoramaView]): wide, its sides barely stretched */
private const val NATURAL_FOV = 110f
/** An ordinary camera's: wider would stretch the sides */
private const val CLASSIC_FOV = 90f
/** The photo viewer's little planet */
private const val PLANET_FOV = 260f
private const val PI = Math.PI.toFloat()
private const val PI_2 = (Math.PI / 2).toFloat()

/** The shutter and the record button under the picture; while recording, the stop button alone. */
@Composable
private fun ShootRow(
    shot: Shot,
    photo: Boolean,
    record: Boolean,
    recordMode: String,
    ready: Boolean,
    onPhoto: () -> Unit,
    onRecord: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (shot == Shot.RECORDING || shot == Shot.RECORD_SAVING) {
            RecordButton(active = true, busy = shot == Shot.RECORD_SAVING, mode = recordMode, onClick = onStop)
            return@Row
        }
        if (photo) ShutterButton(busy = shot == Shot.PHOTO, enabled = ready, onClick = onPhoto)
        if (photo && record) Spacer(Modifier.width(40.dp))
        if (record) RecordButton(active = false, busy = shot == Shot.RECORD_STARTING, mode = recordMode, enabled = ready, onClick = onRecord)
    }
}

/**
 * Over the picture while the camera records: a red dot and the time. The camera streams no live
 * view while it records, so the picture under it is the last frame, dimmed.
 */
@Composable
private fun RecordingPanel(elapsedS: Long) {
    val colors = LocalAppColors.current
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
        // A dark pill keeps the time readable over any picture
        Column(
            Modifier.clip(RoundedCornerShape(20.dp)).background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(colors.bad, size = 14.dp)
                Spacer(Modifier.width(10.dp))
                Label(Format.elapsed(elapsedS), size = 28.sp, mono = true, color = Color.White)
            }
            Spacer(Modifier.height(4.dp))
            Label(stringResource(R.string.liveview_recording_short), size = 13.sp, color = Color.White.copy(alpha = 0.85f))
        }
    }
}

/**
 * Full screen hides the system bars and lets the picture go under the camera cutout; leaving the
 * screen undoes both.
 */
@Composable
internal fun FullScreen(full: Boolean) {
    val view = LocalView.current
    val state = LocalFullScreen.current
    DisposableEffect(full) {
        systemBars(view, show = !full)
        state.value = full
        onDispose {
            systemBars(view, show = true)
            state.value = false
        }
    }
}

/**
 * Before a mode change for a shot: the camera sees the live view's client leave at its next frame,
 * then stops its stream in about 2 s; the change waits for that rather than cross it.
 */
private const val LIVE_VIEW_GONE_MS = 3_000L

/** After a mode change, for the camera app to unmask its keys (it does so once idle) */
private const val MODE_SETTLE_MS = 1_000L

/** How long the camera must say "not recording" before the live view takes it as stopped */
private const val RECORDING_GONE_MS = 7_000L

/** Shows or hides the status and navigation bars (swipe brings them back for a moment) */
@Suppress("DEPRECATION")
internal fun systemBars(view: View, show: Boolean) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val controller = view.windowInsetsController ?: return
        if (show) {
            controller.show(WindowInsets.Type.systemBars())
        } else {
            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsets.Type.systemBars())
        }
    } else {
        view.systemUiVisibility = if (show) View.SYSTEM_UI_FLAG_VISIBLE else
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }
}

/**
 * One live view at a time: a thread reads the stream and decodes it onto the surface. A stream that
 * played and then ended (a Wi-Fi hiccup, another viewer taking it over) is opened once more on its
 * own; a second end soon after is reported. Stopping closes the stream (the camera then ends its
 * own) and waits for the decoder to let go.
 */
private class LiveSession(private val controller: CameraController) {
    private val stream = AtomicReference<LiveStream?>(null)
    /** The request while it waits for the camera to start streaming */
    private val pending = AtomicReference<HttpURLConnection?>(null)
    private var worker: Thread? = null
    private var surface: Surface? = null
    @Volatile private var stopping = false

    val running: Boolean get() = worker?.isAlive == true

    fun start(
        target: Surface,
        onSize: (Int, Int) -> Unit,
        onFrame: (Long) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (running) return
        stopping = false
        surface?.takeIf { it !== target }?.release()
        surface = target
        worker = thread(name = "liveview") {
            var reopenedAt = Long.MIN_VALUE / 2
            while (!stopping) {
                var played = false
                val failure = try {
                    val opened = controller.openLiveView { connection ->
                        pending.set(connection)
                        // Stopped meanwhile: the request goes no further
                        if (stopping) throw IOException("stopped")
                    }
                    pending.set(null)
                    stream.set(opened)
                    if (stopping) break
                    EventLog.log("Live view: ${opened.contentType}")
                    LiveViewDecoder(opened.input, target, onSize) { played = true; onFrame(it) }.run()
                    "the camera ended the stream"
                } catch (e: Exception) {
                    e.message ?: e.javaClass.simpleName
                } finally {
                    stream.getAndSet(null)?.close()
                }
                if (stopping) break
                val now = SystemClock.elapsedRealtime()
                if (!played || now - reopenedAt < REOPEN_GAP_MS) {
                    EventLog.log("Live view failed: $failure")
                    onError(failure)
                    break
                }
                EventLog.log("Live view: $failure, opening it again")
                reopenedAt = now
            }
        }
    }

    fun stop() {
        stopping = true
        // A request still waiting for the camera's stream (it takes seconds) gives up now
        pending.getAndSet(null)?.disconnect()
        // Only a decoder can be on the surface, and only with a stream: without one the worker never
        // starts it (it checks stopping after setting the stream), so nothing to wait for here
        val decoding = stream.getAndSet(null)?.also { it.close() } != null
        if (decoding) worker?.join(STOP_WAIT_MS)
        worker = null
        surface?.release()
        surface = null
    }

    private companion object {
        const val STOP_WAIT_MS = 2_000L
        /** A stream ending again within this of the last reopen is a failure, not a hiccup */
        const val REOPEN_GAP_MS = 30_000L
    }
}
