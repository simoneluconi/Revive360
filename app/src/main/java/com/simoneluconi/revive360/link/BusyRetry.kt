package com.simoneluconi.revive360.link

import com.simoneluconi.revive360.protocol.CameraException
import kotlinx.coroutines.delay
import kotlin.time.TimeSource

/**
 * Runs [call] again while the camera answers `409 busy`, for up to [timeoutMs], [stepMs] apart; any
 * other failure, or a busy one past the time, is thrown.
 *
 * For a shot right after the live view closed (protocol §5.14): the camera answers busy until its
 * server has seen the viewer go and let the stream go, which takes a few seconds (the stream is
 * drained before it stops, or the camera app would freeze).
 */
internal suspend fun <T> retryWhileBusy(
    timeoutMs: Long,
    stepMs: Long,
    time: TimeSource = TimeSource.Monotonic,
    onBusy: (Int) -> Unit = {},
    call: suspend () -> T,
): T {
    val start = time.markNow()
    var attempt = 0
    while (true) {
        try {
            return call()
        } catch (e: CameraException) {
            attempt++
            if (e.code != CameraException.BUSY || start.elapsedNow().inWholeMilliseconds + stepMs > timeoutMs) throw e
            onBusy(attempt)
        }
        delay(stepMs)
    }
}
