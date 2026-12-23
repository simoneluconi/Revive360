package com.simoneluconi.revive360.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.simoneluconi.revive360.R
import com.simoneluconi.revive360.protocol.ShootingModes
import com.simoneluconi.revive360.ui.theme.LocalAppColors
import kotlinx.coroutines.delay

// The shutter and record buttons, shared by the camera page and the live view

/** Seconds since the camera last reported [reported], counted on between status polls. */
@Composable
internal fun elapsedSeconds(reported: Long?): Long {
    var base by remember { mutableStateOf(0L to 0L) }   // (reported seconds, local time it arrived)
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(reported) {
        base = (reported ?: 0L) to System.currentTimeMillis()
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    return base.first + (now - base.second) / 1_000
}

/**
 * [enabled] false: greyed out, not busy (nothing to wait for on this button). [mode] is the
 * shooting mode it records in (ShootingModes), shown by its icon.
 */
@Composable
internal fun RecordButton(active: Boolean, busy: Boolean, mode: String?, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val ring by animateColorAsState(if (busy) colors.warn else colors.bad, tween(200), label = "ring")
    val corner by animateFloatAsState(if (active) 8f else 40f, tween(200), label = "corner")
    Box(
        Modifier
            .size(84.dp)
            .alpha(if (enabled || busy) 1f else DISABLED_ALPHA)
            .clip(CircleShape)
            .border(4.dp, ring, CircleShape)
            .pressable(
                enabled = enabled && !busy,
                label = stringResource(if (active) R.string.record_stop else R.string.record_start),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) {
            Spinner(size = 28.dp)
        } else {
            // A round dot with the mode's icon to start, a rounded square to stop
            val inner = if (active) 30.dp else 56.dp
            Box(Modifier.size(inner).clip(RoundedCornerShape(corner.dp)).background(colors.bad), contentAlignment = Alignment.Center) {
                if (!active) Icon(recordIcon(mode), if (colors.bad.luminance() > 0.45f) Color(0xFF0F1318) else Color.White, size = 28.dp)
            }
        }
    }
}

/** [enabled] as for [RecordButton] */
@Composable
internal fun ShutterButton(busy: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val ring by animateColorAsState(if (busy) colors.warn else colors.accent, tween(200), label = "ring")
    Box(
        Modifier
            .size(84.dp)
            .alpha(if (enabled || busy) 1f else DISABLED_ALPHA)
            .clip(CircleShape)
            .border(4.dp, ring, CircleShape)
            .padding(8.dp)
            .clip(CircleShape)
            .background(if (busy) colors.surface2 else colors.accent)
            .pressable(enabled = enabled && !busy, label = stringResource(R.string.capture_action), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) Spinner(size = 28.dp) else Icon(AppIcons.Camera, colors.onAccent, size = 30.dp)
    }
}

private fun recordIcon(mode: String?) = when (mode) {
    ShootingModes.TIMELAPSE -> AppIcons.Timelapse
    ShootingModes.LOOPING -> AppIcons.Loop
    else -> AppIcons.Video
}

private const val DISABLED_ALPHA = 0.4f
