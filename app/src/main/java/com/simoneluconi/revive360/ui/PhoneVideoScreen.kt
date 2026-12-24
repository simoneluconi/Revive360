package com.simoneluconi.revive360.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simoneluconi.revive360.R
import com.simoneluconi.revive360.media.MediaSaver
import com.simoneluconi.revive360.media.PhoneItem
import com.simoneluconi.revive360.media.PhoneMedia
import com.simoneluconi.revive360.media.VideoConversions
import com.simoneluconi.revive360.media.VideoInfo
import com.simoneluconi.revive360.media.VideoQuality
import com.simoneluconi.revive360.ui.theme.LocalAppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A camera video saved on the phone: play it, or make a 360 video of it next to it. */
@Composable
fun PhoneVideoScreen(item: PhoneItem) {
    val nav = LocalActions.current
    val conversions = nav.app.conversions
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val states by conversions.states.collectAsStateWithLifecycle()
    val state = states[item.uri]
    var image by remember(item.uri) { mutableStateOf<ImageBitmap?>(null) }
    var info by remember(item.uri) { mutableStateOf<VideoInfo?>(null) }
    // A 360 video made before (another visit, another day)
    var earlier by remember(item.uri) { mutableStateOf<PhoneItem?>(null) }
    LaunchedEffect(item.uri) {
        image = withContext(Dispatchers.IO) { PhoneMedia.thumbnail(context, item)?.asImageBitmap() }
        info = withContext(Dispatchers.IO) { runCatching { VideoInfo.read(context, item.uri) }.getOrNull() }
    }
    // Looked up again once a conversion ends (a cancelled one leaves the earlier video as it was)
    LaunchedEffect(item.uri, state is VideoConversions.State.Running) {
        earlier = withContext(Dispatchers.IO) {
            val name = VideoConversions.stitchedName(item)
            runCatching { PhoneMedia.list(context).firstOrNull { it.name == name } }.getOrNull()
        }
    }

    fun play(uri: Uri) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }
    }

    ScreenScaffold(title = item.name) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f).clip(RoundedCornerShape(24.dp)).background(colors.surface2),
            contentAlignment = Alignment.Center,
        ) {
            image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                ?: Icon(AppIcons.Video, colors.text2, size = 28.dp)
        }
        Card(Modifier.fillMaxWidth()) {
            InfoRow(stringResource(R.string.file_size), Format.bytes(item.size))
            Hairline()
            InfoRow(stringResource(R.string.video_length), info?.let { Format.elapsed(it.durationUs / 1_000_000) } ?: "—")
            Hairline()
            InfoRow(stringResource(R.string.video_resolution), info?.let { "${it.width} × ${it.height}" } ?: "—", mono = true)
            Hairline()
            InfoRow(stringResource(R.string.file_date), Format.date(item.time))
        }
        PillButton(stringResource(R.string.video_play), Modifier.fillMaxWidth(), icon = AppIcons.Play) { play(item.uri) }

        val shown = info
        if (shown != null && !shown.isDualFisheye) {
            Card(Modifier.fillMaxWidth()) { Label(stringResource(R.string.video_not_dual), color = colors.text2) }
        } else {
            val done = state ?: earlier?.let { VideoConversions.State.Done(it.uri, it.name) }
            ConvertCard(item, shown, done, busy = states.values.any { it is VideoConversions.State.Running }, conversions, ::play)
        }
    }
}

@Composable
private fun ConvertCard(
    item: PhoneItem,
    info: VideoInfo?,
    state: VideoConversions.State?,
    /** A conversion runs (this video's or another's): one at a time. */
    busy: Boolean,
    conversions: VideoConversions,
    play: (Uri) -> Unit,
) {
    val colors = LocalAppColors.current
    var quality by rememberSaveable { mutableStateOf(VideoQuality.BALANCED) }
    // On by default: a camera standing straight comes out the same, one upside down or askew level
    var level by rememberSaveable(item.uri) { mutableStateOf(true) }
    val tilt = info?.tilt
    Card(Modifier.fillMaxWidth()) {
        Label(stringResource(R.string.video_convert_title), size = 15.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Label(stringResource(R.string.video_convert_info), size = 13.sp, color = colors.text2)
        Spacer(Modifier.height(16.dp))
        when (state) {
            is VideoConversions.State.Running -> Running(state, conversions)
            else -> {
                VideoQuality.entries.forEach { q ->
                    QualityOption(q, info, selected = q == quality) { quality = q }
                    Spacer(Modifier.height(10.dp))
                }
                Label(stringResource(R.string.video_estimate_note), size = 12.sp, color = colors.text2)
                Spacer(Modifier.height(16.dp))
                if (tilt != null) {
                    SettingRow(
                        title = stringResource(R.string.video_level),
                        subtitle = if (tilt.upsideDown) {
                            stringResource(R.string.video_level_upside_down, Format.degrees(180f - kotlin.math.abs(tilt.roll)))
                        } else {
                            stringResource(R.string.video_level_tilted, Format.degrees(maxOf(kotlin.math.abs(tilt.roll), kotlin.math.abs(tilt.pitch))))
                        },
                        onClick = { level = !level },
                        trailing = { Toggle(level, { level = it }) },
                    )
                    Spacer(Modifier.height(12.dp))
                }
                when (state) {
                    is VideoConversions.State.Done -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(AppIcons.Check, colors.good, size = 18.dp)
                            Spacer(Modifier.width(8.dp))
                            Label(stringResource(R.string.video_saved, state.name, MediaSaver.folder(LocalContext.current).label), size = 14.sp, color = colors.text2)
                        }
                        Spacer(Modifier.height(4.dp))
                        Label(stringResource(R.string.video_again_replaces), Modifier.padding(start = 26.dp), size = 12.sp, color = colors.text2)
                        Spacer(Modifier.height(12.dp))
                        PillButton(stringResource(R.string.video_play_360), Modifier.fillMaxWidth(), icon = AppIcons.Play,
                            style = ButtonStyle.PRIMARY) { play(state.uri) }
                        Spacer(Modifier.height(10.dp))
                    }
                    is VideoConversions.State.Failed -> {
                        Label(stringResource(R.string.video_failed, state.message), size = 14.sp, color = colors.bad)
                        Spacer(Modifier.height(12.dp))
                    }
                    else -> {}
                }
                PillButton(
                    stringResource(if (state is VideoConversions.State.Done) R.string.video_convert_again else R.string.video_convert),
                    Modifier.fillMaxWidth(),
                    icon = AppIcons.Sphere,
                    style = if (state is VideoConversions.State.Done) ButtonStyle.SECONDARY else ButtonStyle.PRIMARY,
                    enabled = info != null && !busy,
                ) {
                    conversions.clear(item.uri)
                    conversions.start(item, quality, replace = (state as? VideoConversions.State.Done)?.uri, level = tilt?.takeIf { level })
                }
                if (busy) {
                    Spacer(Modifier.height(8.dp))
                    Label(stringResource(R.string.video_other_running), size = 13.sp, color = colors.text2)
                }
            }
        }
    }
}

@Composable
private fun QualityOption(quality: VideoQuality, info: VideoInfo?, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val (title, hint) = when (quality) {
        VideoQuality.LIGHT -> R.string.video_quality_light to R.string.video_quality_light_hint
        VideoQuality.BALANCED -> R.string.video_quality_balanced to R.string.video_quality_balanced_hint
        VideoQuality.BEST -> R.string.video_quality_best to R.string.video_quality_best_hint
    }
    val titleText = stringResource(title)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) colors.soft(colors.accent) else colors.surface2)
            .border(2.dp, if (selected) colors.accent else colors.surface2, RoundedCornerShape(18.dp))
            .pressable(label = titleText, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(20.dp).clip(CircleShape).border(2.dp, if (selected) colors.accent else colors.text2, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(colors.accent))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Label(titleText, weight = FontWeight.Bold)
            Label(stringResource(hint), size = 13.sp, color = colors.text2)
        }
        if (info != null) {
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Label("≈ ${Format.bytes(quality.estimate(info))}", weight = FontWeight.Bold, tabular = true)
                val w = quality.widthFor(info.width)
                Label("$w × ${w / 2}", size = 12.sp, color = colors.text2, mono = true)
            }
        }
    }
}

@Composable
private fun Running(state: VideoConversions.State.Running, conversions: VideoConversions) {
    val colors = LocalAppColors.current
    // The screen stays on while it runs: the app in the background may be stopped by the system
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = android.os.SystemClock.elapsedRealtime()
        }
    }
    val percent = (state.progress * 100).toInt()
    Label(stringResource(R.string.video_running, percent), size = 15.sp)
    Spacer(Modifier.height(10.dp))
    Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(colors.line)) {
        Box(Modifier.fillMaxWidth(state.progress.coerceAtLeast(0.02f)).height(6.dp).clip(CircleShape).background(colors.accent))
    }
    Spacer(Modifier.height(4.dp))
    val elapsed = (now - state.startedAt) / 1000
    val left = if (state.progress > 0.03f) (elapsed / state.progress * (1 - state.progress)).toLong() else -1L
    Label(
        if (left >= 0) stringResource(R.string.video_time_left, Format.elapsed(left)) else stringResource(R.string.video_starting),
        size = 13.sp, color = colors.text2, tabular = true,
    )
    Spacer(Modifier.height(12.dp))
    PillButton(stringResource(R.string.action_cancel), icon = AppIcons.Close) { conversions.cancel() }
}
