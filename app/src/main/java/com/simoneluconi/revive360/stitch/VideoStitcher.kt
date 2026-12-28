package com.simoneluconi.revive360.stitch

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import java.io.FileDescriptor
import java.nio.ByteBuffer
import kotlin.coroutines.cancellation.CancellationException

/**
 * A dual-fisheye video to an equirectangular one (2:1), frame by frame on the GPU. The hardware
 * decoder draws each frame into a texture; its two halves are copied into mipmapped textures (the
 * seam blend reads their mipmaps); the stitcher draws the panorama into the hardware encoder's
 * surface. The sound is copied as it is. The lens gains are measured once, on the first frame.
 */
class VideoStitcher(
    private val context: Context,
    private val source: Uri,
    private val model: DualFisheye = DualFisheye(),
) {
    class Result(val frames: Int, val millis: Long, val width: Int, val height: Int, val encoder: String, val bitRate: Int)

    /**
     * What a conversion writes: the panorama's width (its height is half) and the video's bit rate
     * at 30 frames a second (scaled to the source's rate). [width] 0: the source's own.
     */
    data class Output(val width: Int, val bitRate30: Int)

    /** Set from any thread: [run] stops at the next frame and throws [CancellationException]. */
    @Volatile var cancelled = false

    /** Writes the panorama video to [output]; [onProgress] gets 0..1. Call off the main thread. */
    fun run(output: FileDescriptor, target: Output, onProgress: (Float) -> Unit = {}): Result {
        val started = SystemClock.elapsedRealtime()
        val video = MediaExtractor().apply { setDataSource(context, source, null) }
        val audio = MediaExtractor().apply { setDataSource(context, source, null) }
        val videoTrack = track(video, "video/") ?: error("no video track")
        val audioTrack = track(audio, "audio/")
        video.selectTrack(videoTrack)
        audioTrack?.let { audio.selectTrack(it) }
        val inFormat = video.getTrackFormat(videoTrack)
        val width = inFormat.getInteger(MediaFormat.KEY_WIDTH)
        val height = inFormat.getInteger(MediaFormat.KEY_HEIGHT)
        require(width == height * 2) { "not a dual-fisheye video (${width}x$height)" }
        val durationUs = if (inFormat.containsKey(MediaFormat.KEY_DURATION)) inFormat.getLong(MediaFormat.KEY_DURATION) else 0L
        val frameRate = if (inFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) inFormat.getInteger(MediaFormat.KEY_FRAME_RATE) else 30
        val bitRate = (target.bitRate30.toLong() * frameRate / 30).toInt()
        val gains = gains()

        // The asked width, else the largest one an H.264 encoder takes (an even 2:1 size)
        var outWidth = if (target.width in 1 until width) target.width else width
        var outFormat: MediaFormat
        var encoderName: String?
        while (true) {
            outFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outWidth, outWidth / 2).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            encoderName = MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(outFormat)
            if (encoderName != null || outWidth <= MIN_WIDTH) break
            outWidth = (outWidth * 3 / 4) and -16
        }
        encoderName ?: error("no H.264 encoder for a ${width}x$height panorama")
        // A constant bit rate where the encoder offers it: the size shown before is the size written
        // (left to itself the encoder overshoots by up to a quarter)
        val cbr = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { it.name == encoderName }
            ?.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.encoderCapabilities
            ?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) == true
        if (cbr) outFormat.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        val outHeight = outWidth / 2
        val encoder = MediaCodec.createByCodecName(encoderName)
        encoder.configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val encoderSurface = encoder.createInputSurface()
        encoder.start()

        val muxer = MediaMuxer(output, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val frameThread = HandlerThread("VideoStitcher frames").apply { start() }
        val egl = EncoderGl(encoderSurface)
        var decoder: MediaCodec? = null
        var surfaceTexture: SurfaceTexture? = null
        var decoderSurface: Surface? = null
        var frames = 0
        try {
            val renderer = FrameRenderer(height, outWidth, outHeight)
            val frameLock = Object()
            var frameReady = false
            surfaceTexture = SurfaceTexture(renderer.oesTexture).apply {
                setOnFrameAvailableListener({
                    synchronized(frameLock) {
                        frameReady = true
                        frameLock.notifyAll()
                    }
                }, Handler(frameThread.looper))
            }
            decoderSurface = Surface(surfaceTexture)
            decoder = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME)!!)
            decoder.configure(inFormat, decoderSurface, null, 0)
            decoder.start()

            val info = MediaCodec.BufferInfo()
            val texMatrix = FloatArray(16)
            var muxVideo = -1
            var muxAudio = -1
            var muxing = false
            val audioBuffer = ByteBuffer.allocateDirect(256 * 1024)
            val audioInfo = MediaCodec.BufferInfo()
            var audioDone = audioTrack == null

            /** The sound up to [untilUs] (all of it with Long.MAX_VALUE), once the muxer runs. */
            fun writeAudio(untilUs: Long) {
                if (!muxing || audioDone) return
                while (true) {
                    val time = audio.sampleTime
                    if (time < 0) {
                        audioDone = true
                        return
                    }
                    if (time > untilUs) return
                    audioInfo.size = audio.readSampleData(audioBuffer, 0)
                    audioInfo.offset = 0
                    audioInfo.presentationTimeUs = time
                    audioInfo.flags = if (audio.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    muxer.writeSampleData(muxAudio, audioBuffer, audioInfo)
                    audio.advance()
                }
            }

            /** Takes what the encoder has ready; true once it has given its last frame. */
            fun drainEncoder(waitUs: Long): Boolean {
                while (true) {
                    val index = encoder.dequeueOutputBuffer(info, waitUs)
                    when {
                        index == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxing) { "encoder format changed twice" }
                            muxVideo = muxer.addTrack(encoder.outputFormat)
                            if (audioTrack != null) muxAudio = muxer.addTrack(audio.getTrackFormat(audioTrack))
                            muxer.start()
                            muxing = true
                        }
                        index >= 0 -> {
                            val buffer = encoder.getOutputBuffer(index)!!
                            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            if (!config && info.size > 0) {
                                check(muxing) { "encoder output before its format" }
                                writeAudio(info.presentationTimeUs)
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                muxer.writeSampleData(muxVideo, buffer, info)
                            }
                            encoder.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                        }
                    }
                }
            }

            var inputDone = false
            var decodeDone = false
            var encodeDone = false
            while (!encodeDone) {
                if (cancelled) throw CancellationException("video stitching cancelled")
                if (!inputDone) {
                    val index = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (index >= 0) {
                        val size = video.readSampleData(decoder.getInputBuffer(index)!!, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(index, 0, size, video.sampleTime, 0)
                            video.advance()
                        }
                    }
                }
                if (!decodeDone) {
                    val index = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (index >= 0) {
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val render = info.size > 0
                        val timeUs = info.presentationTimeUs
                        decoder.releaseOutputBuffer(index, render)
                        if (render) {
                            synchronized(frameLock) {
                                val until = SystemClock.elapsedRealtime() + FRAME_WAIT_MS
                                while (!frameReady) {
                                    val left = until - SystemClock.elapsedRealtime()
                                    check(left > 0) { "the decoder's frame never came" }
                                    frameLock.wait(left)
                                }
                                frameReady = false
                            }
                            surfaceTexture.updateTexImage()
                            surfaceTexture.getTransformMatrix(texMatrix)
                            renderer.draw(texMatrix, model, gains)
                            egl.present(timeUs * 1000)
                            frames++
                            if (durationUs > 0) onProgress((timeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                        }
                        if (eos) {
                            encoder.signalEndOfInputStream()
                            decodeDone = true
                        }
                    }
                }
                encodeDone = drainEncoder(if (decodeDone) TIMEOUT_US else 0L)
            }
            writeAudio(Long.MAX_VALUE)
            renderer.release()
            muxer.stop()
            onProgress(1f)
            return Result(frames, SystemClock.elapsedRealtime() - started, outWidth, outHeight, encoderName, bitRate)
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { muxer.release() }
            decoderSurface?.release()
            surfaceTexture?.release()
            egl.close()
            encoderSurface.release()
            frameThread.quitSafely()
            video.release()
            audio.release()
        }
    }

    /** The lens gains, from the first frame at a small size. */
    private fun gains(): FloatArray {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, source)
            val frame = retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, GAIN_WIDTH, GAIN_WIDTH / 2)
            if (frame == null) floatArrayOf(1f, 1f, 1f, 1f, 1f, 1f) else try {
                LensGains.estimate(frame, model)
            } finally {
                frame.recycle()
            }
        } finally {
            retriever.release()
        }
    }

    private companion object {
        const val TIMEOUT_US = 10_000L
        const val FRAME_WAIT_MS = 2_500L
        const val GAIN_WIDTH = 1024
        const val MIN_WIDTH = 1024

        fun track(extractor: MediaExtractor, prefix: String): Int? = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true
        }
    }
}

/**
 * The GL side of [VideoStitcher], with the encoder's surface current: copies a decoded frame's two
 * halves into mipmapped textures, then draws the panorama.
 */
private class FrameRenderer(private val side: Int, private val outWidth: Int, private val outHeight: Int) {
    val oesTexture: Int
    private val front: Int
    private val back: Int
    private val fbo: Int
    private val copy = Gl.program(Gl.FULLSCREEN_VERTEX, COPY)
    private val stitch = Gl.program(Gl.FULLSCREEN_VERTEX, Stitcher.FRAGMENT)
    private val binding = SphereBinding(stitch)
    private val copyMatrix = GLES30.glGetUniformLocation(copy, "uTexMatrix")
    private val copyFrame = GLES30.glGetUniformLocation(copy, "uFrame")
    private val copyHalf = GLES30.glGetUniformLocation(copy, "uHalf")
    private val copySide = GLES30.glGetUniformLocation(copy, "uSide")

    init {
        val ids = IntArray(3)
        GLES30.glGenTextures(3, ids, 0)
        oesTexture = ids[0]
        front = ids[1]
        back = ids[2]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexture)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        // Every level down to 1 pixel: the seam blend reads level 5
        val levels = 32 - Integer.numberOfLeadingZeros(side)
        for (texture in intArrayOf(front, back)) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, levels, GLES30.GL_RGBA8, side, side)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }
        val f = IntArray(1)
        GLES30.glGenFramebuffers(1, f, 0)
        fbo = f[0]
        Gl.check("video renderer setup")
    }

    fun draw(texMatrix: FloatArray, model: DualFisheye, gains: FloatArray) {
        // The two halves, row 0 the top of the frame (as the stitcher reads a picture's halves)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glViewport(0, 0, side, side)
        GLES30.glUseProgram(copy)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexture)
        GLES30.glUniform1i(copyFrame, 2)
        GLES30.glUniformMatrix4fv(copyMatrix, 1, false, texMatrix, 0)
        GLES30.glUniform1f(copySide, side.toFloat())
        for ((texture, offset) in listOf(front to 0f, back to 0.5f)) {
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0)
            GLES30.glUniform1f(copyHalf, offset)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        }
        for (texture in intArrayOf(front, back)) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        }
        // The panorama, into the encoder's surface
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, outWidth, outHeight)
        GLES30.glUseProgram(stitch)
        binding.bind(model, front, back, gains)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(stitch, "uOutSize"), outWidth.toFloat(), outHeight.toFloat())
        GLES30.glUniform1f(GLES30.glGetUniformLocation(stitch, "uRow0"), 0f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(stitch, "uFlip"), 1f)
        GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(stitch, "uOrient"), 1, false, Mat3.identity(), 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        Gl.check("video frame")
    }

    fun release() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        GLES30.glDeleteTextures(3, intArrayOf(oesTexture, front, back), 0)
        GLES30.glDeleteProgram(copy)
        GLES30.glDeleteProgram(stitch)
    }

    private companion object {
        /** One half of the decoded frame, upright: target row 0 is the frame's top. */
        const val COPY = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES uFrame;
uniform mat4 uTexMatrix;
uniform float uHalf;
uniform float uSide;
out vec4 color;
void main() {
    vec2 p = gl_FragCoord.xy / uSide;
    vec2 st = vec2(uHalf + 0.5 * p.x, 1.0 - p.y);
    color = vec4(texture(uFrame, (uTexMatrix * vec4(st, 0.0, 1.0)).xy).rgb, 1.0);
}
"""
    }
}

/** An OpenGL ES 3 context drawing into a video encoder's input surface. */
private class EncoderGl(surface: Surface) : AutoCloseable {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val context: EGLContext
    private val window: EGLSurface

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL init failed" }
        val attribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0) { "no recordable EGL config" }
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "no EGL context" }
        window = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(window != EGL14.EGL_NO_SURFACE) { "no EGL window surface" }
        check(EGL14.eglMakeCurrent(display, window, window, context)) { "EGL make current failed" }
    }

    /** Hands the frame drawn to the encoder, stamped [timeNs]. */
    fun present(timeNs: Long) {
        EGLExt.eglPresentationTimeANDROID(display, window, timeNs)
        check(EGL14.eglSwapBuffers(display, window)) { "eglSwapBuffers failed" }
    }

    override fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, window)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
    }

    private companion object {
        const val EGL_OPENGL_ES3_BIT = 0x40
        const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}
