package com.simoneluconi.revive360.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.simoneluconi.revive360.EventLog
import com.simoneluconi.revive360.protocol.FileKind
import com.simoneluconi.revive360.stitch.SphericalMp4
import com.simoneluconi.revive360.stitch.VideoStitcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import com.simoneluconi.revive360.stitch.Mat3
import com.simoneluconi.revive360.stitch.CameraTilt

/** How a 360 video is written: its width (height is half; 0 = the source's) and bit rate at 30 fps. */
enum class VideoQuality(val width: Int, val bitRate30: Int) {
    LIGHT(1920, 12_000_000),
    BALANCED(3840, 35_000_000),
    BEST(0, 50_000_000);

    val output: VideoStitcher.Output get() = VideoStitcher.Output(width, bitRate30)

    /** The panorama's width for a source [sourceWidth] wide. */
    fun widthFor(sourceWidth: Int): Int = if (width in 1 until sourceWidth) width else sourceWidth

    /** About how big the 360 video of [info] comes out, in bytes. */
    fun estimate(info: VideoInfo): Long {
        val video = bitRate30.toDouble() * info.frameRate / 30
        return ((video + info.audioBitRate) * info.durationUs / 8_000_000.0).toLong()
    }
}

/** The camera's tilt recorded in [uri], or null (none, or the file can't be read). */
private fun readTilt(context: Context, uri: Uri): CameraTilt? = runCatching {
    context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
        FileInputStream(fd.fileDescriptor).channel.use { CameraTilt.read(it) }
    }
}.getOrNull()

/** What the size estimate needs from a video. */
data class VideoInfo(
    val width: Int,
    val height: Int,
    val durationUs: Long,
    val frameRate: Int,
    val audioBitRate: Int,
    /** How the camera stood, when the file says (a Gear 360's own videos do). */
    val tilt: CameraTilt? = null,
) {
    /** Two lenses side by side: what the stitcher takes. */
    val isDualFisheye: Boolean get() = width > 0 && width == height * 2

    companion object {
        fun read(context: Context, uri: Uri): VideoInfo {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, uri, null)
                var width = 0
                var height = 0
                var duration = 0L
                var rate = 30
                var audio = 0
                for (i in 0 until extractor.trackCount) {
                    val f = extractor.getTrackFormat(i)
                    val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("video/") && width == 0) {
                        width = f.getInteger(MediaFormat.KEY_WIDTH)
                        height = f.getInteger(MediaFormat.KEY_HEIGHT)
                        if (f.containsKey(MediaFormat.KEY_DURATION)) duration = f.getLong(MediaFormat.KEY_DURATION)
                        if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) rate = f.getInteger(MediaFormat.KEY_FRAME_RATE)
                    } else if (mime.startsWith("audio/")) {
                        audio = if (f.containsKey(MediaFormat.KEY_BIT_RATE)) f.getInteger(MediaFormat.KEY_BIT_RATE) else 192_000
                    }
                }
                return VideoInfo(width, height, duration, rate, audio, readTilt(context, uri))
            } finally {
                extractor.release()
            }
        }
    }
}

/**
 * Turns dual-fisheye videos saved on the phone into 360 videos, one at a time, kept next to the
 * original (which stays as it is). Runs for the app, not a screen: leaving the screen doesn't stop it.
 */
class VideoConversions(context: Context) {
    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    sealed interface State {
        data class Running(val progress: Float, val startedAt: Long, val quality: VideoQuality) : State
        data class Done(val uri: Uri, val name: String) : State
        data class Failed(val message: String) : State
    }

    private val _states = MutableStateFlow<Map<Uri, State>>(emptyMap())
    /** By source video. */
    val states: StateFlow<Map<Uri, State>> = _states.asStateFlow()

    @Volatile private var running: VideoStitcher? = null

    /**
     * [replace]: an earlier 360 video of [item], deleted once the new one is saved. [level]: the
     * camera's tilt, turned back so the horizon is level.
     */
    fun start(item: PhoneItem, quality: VideoQuality, replace: Uri? = null, level: CameraTilt? = null) {
        if (_states.value.values.any { it is State.Running }) return
        val stitcher = VideoStitcher(context, item.uri, orientation = level?.orientation() ?: Mat3.identity())
        running = stitcher
        val name = stitchedName(item)
        val started = SystemClock.elapsedRealtime()
        set(item.uri, State.Running(0f, started, quality))
        scope.launch {
            val dir = File(context.cacheDir, "video").apply { mkdirs() }
            val temp = File(dir, name)
            try {
                EventLog.log("Video: ${item.name} to 360 (${quality.name.lowercase()})" + (level?.let { ", levelled from $it" } ?: ""))
                var shown = -1
                val result = ParcelFileDescriptor.open(temp, MODE).use { fd ->
                    stitcher.run(fd.fileDescriptor, quality.output) { p ->
                        val percent = (p * 100).toInt()
                        if (percent != shown) {
                            shown = percent
                            set(item.uri, State.Running(p, started, quality))
                        }
                    }
                }
                // The earlier one first: the new one then takes its name rather than "name (1)"
                if (replace != null) runCatching { context.contentResolver.delete(replace, null, null) }
                    .onFailure { EventLog.log("Video: the earlier 360 video stays (${it.message})") }
                // Dated as the original: the encoder wrote the time it ran
                if (item.time > 0) Mp4Times.setStart(temp, item.time)
                val uri = MediaSaver.publish(context, name, FileKind.VIDEO, "video/mp4", item.time) { out -> SphericalMp4.write(temp, out) }
                EventLog.log("Video: $name saved, ${result.width}x${result.height}, ${result.frames} frames in ${result.millis / 1000} s")
                set(item.uri, State.Done(uri, name))
            } catch (e: CancellationException) {
                EventLog.log("Video: ${item.name} cancelled")
                _states.update { it - item.uri }
            } catch (e: Throwable) {
                EventLog.log("Video: ${item.name} failed (${e.javaClass.simpleName}: ${e.message})")
                set(item.uri, State.Failed(e.message ?: e.javaClass.simpleName))
            } finally {
                temp.delete()
                running = null
            }
        }
    }

    /** Stops the running conversion at its next frame; nothing is saved. */
    fun cancel() {
        running?.cancelled = true
    }

    /** Forgets a finished or failed conversion of [source]. */
    fun clear(source: Uri) = _states.update { if (it[source] is State.Running) it else it - source }

    private fun set(source: Uri, state: State) = _states.update { it + (source to state) }

    companion object {
        /** The 360 video of [item] is saved under this name. */
        fun stitchedName(item: PhoneItem): String = "${item.baseName}${PhoneItem.STITCHED_SUFFIX}.mp4"

        private const val MODE = ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_READ_WRITE
    }
}
