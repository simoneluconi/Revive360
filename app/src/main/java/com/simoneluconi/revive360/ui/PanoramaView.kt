package com.simoneluconi.revive360.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import com.simoneluconi.revive360.stitch.DualFisheye
import com.simoneluconi.revive360.stitch.LensGains
import com.simoneluconi.revive360.stitch.LensTextures
import com.simoneluconi.revive360.stitch.Panorama
import com.simoneluconi.revive360.stitch.Projection
import com.simoneluconi.revive360.stitch.ViewRenderer
import com.simoneluconi.revive360.stitch.ViewState
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.atan
import kotlin.math.tan

/**
 * Looks around a 360 picture: a dual-fisheye original, stitched on the fly by the same shader the
 * export uses, or a stitched copy. Drag to turn, pinch to zoom, double tap for the [home] view.
 *
 * Or a live one ([startLive]): a decoder draws the camera's stream into the view's own surface, and
 * each frame is stitched as it comes ([sphere]), or shown as it is (both lenses side by side).
 */
@SuppressLint("ViewConstructor")
class PanoramaView(context: Context, private val model: DualFisheye) : GLSurfaceView(context) {
    @Volatile private var image: Panorama? = null
    private val renderer = ViewRenderer(model)

    /** A single tap (the screen's full-screen switch); null: nothing. */
    var onTap: (() -> Unit)? = null

    /** Live: stitched and looked around (true), or both lenses as they come (false). */
    @Volatile var sphere: Boolean = true
        set(value) {
            field = value
            requestRender()
        }

    /** Live: the stream's picture height, a lens's side (known once the stream starts). */
    @Volatile var liveSide: Int = 0

    // Live, on the GL thread: the frame's texture and surface, its lenses and their gains
    @Volatile private var liveWanted: ((SurfaceTexture) -> Unit)? = null

    /** Live: the surface texture a decoder may draw into now (main thread), null before or after. */
    var liveTexture: SurfaceTexture? = null
        private set

    /** Live: the view is leaving; the decoder must be off its surface when this returns. */
    var onGone: (() -> Unit)? = null
    @Volatile private var contextReady = false
    private var frameTexture = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var lenses: LensTextures? = null
    private var gains = floatArrayOf(1f, 1f, 1f, 1f, 1f, 1f)
    private var liveFrames = 0L
    private var copied = -1L
    private var hasFrame = false
    @Volatile private var newFrame = false
    private val texMatrix = FloatArray(16)

    /** Where the view looks now; the screen reads it to save a framing or a first view. */
    @Volatile var view: ViewState = ViewState()
        private set

    /** Where a double tap goes back to. */
    @Volatile var home: ViewState = ViewState()

    init {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        setRenderer(object : Renderer {
            override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                renderer.create()
                contextReady = true
                // A new context (the first, or one lost): the live surface is made again in it
                liveWanted?.let { createLive(it) }
            }

            override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {}

            override fun onDrawFrame(gl: GL10?) {
                GLES30.glClearColor(0f, 0f, 0f, 1f)
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
                if (surfaceTexture != null) drawLive() else image?.let { renderer.draw(it, width, height, view) }
            }
        })
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /** The picture to show; the view uploads it and keeps it until replaced. */
    fun show(picture: Panorama?) {
        if (picture === image) return
        image = picture
        queueEvent { renderer.dropTextures() }
        requestRender()
    }

    /**
     * Shows a live stream: [onReady] gets, on the main thread, the surface texture its decoder
     * draws into (again, a new one, if the GL context had to be made again).
     */
    fun startLive(onReady: (SurfaceTexture) -> Unit) {
        liveWanted = onReady
        // Before the context: onSurfaceCreated makes it
        if (contextReady) queueEvent { if (surfaceTexture == null) createLive(onReady) }
    }

    // GL thread
    private fun createLive(onReady: (SurfaceTexture) -> Unit) {
        releaseLive()
        frameTexture = LensTextures.externalTexture()
        val texture = SurfaceTexture(frameTexture).apply { setOnFrameAvailableListener {
            newFrame = true
            requestRender()
        } }
        surfaceTexture = texture
        post {
            if (liveWanted === onReady && surfaceTexture === texture) {
                liveTexture = texture
                onReady(texture)
            }
        }
    }

    // GL thread
    private fun releaseLive() {
        surfaceTexture?.release()
        surfaceTexture = null
        lenses?.release()
        lenses = null
        if (frameTexture != 0) GLES30.glDeleteTextures(1, intArrayOf(frameTexture), 0)
        frameTexture = 0
        hasFrame = false
        newFrame = false
        liveFrames = 0
        copied = -1
    }

    // GL thread: the newest frame, stitched or as it is. A render for a gesture alone draws the
    // last frame again, without copying it
    private fun drawLive() {
        val texture = surfaceTexture ?: return
        val fresh = newFrame
        if (fresh) {
            newFrame = false
            texture.updateTexImage()
            texture.getTransformMatrix(texMatrix)
            hasFrame = true
            liveFrames++
        }
        if (!hasFrame) return
        if (!sphere) {
            renderer.drawFrame(frameTexture, texMatrix, width, height)
            return
        }
        val side = liveSide
        if (side <= 0) return
        var current = lenses
        if (current == null || current.side != side) {
            current?.release()
            current = LensTextures(side).also { lenses = it }
            copied = -1
        }
        if (copied != liveFrames) {
            current.update(frameTexture, texMatrix)
            copied = liveFrames
            // The two lenses' brightness, from the stream itself: at the start, then now and then
            // (the light changes as the camera moves)
            if (liveFrames % GAINS_EVERY == GAINS_FIRST) {
                val preview = current.preview()
                gains = LensGains.estimate(preview, model)
                preview.recycle()
            }
        }
        renderer.drawLenses(current, gains, width, height, liveView(view, width, height))
    }

    override fun onDetachedFromWindow() {
        // The decoder first, off the surface; then the surface, with the GL thread
        onGone?.invoke()
        liveWanted = null
        liveTexture = null
        queueEvent { releaseLive() }
        super.onDetachedFromWindow()
    }

    /**
     * Live: [v] with its field of view across the longer side of the screen rather than its height.
     * A wide screen would otherwise span far more than the field of view across, and a flat view that
     * wide stretches its sides out like a fisheye; this way landscape shows what portrait shows, turned.
     */
    private fun liveView(v: ViewState, width: Int, height: Int): ViewState {
        if (width <= height || height <= 0) return v
        val shrink = height.toDouble() / width
        val fov = when (v.projection) {
            Projection.RECTILINEAR -> 2 * atan(tan(Math.toRadians(v.fov / 2.0)) * shrink)
            Projection.STEREOGRAPHIC -> 4 * atan(tan(Math.toRadians(v.fov / 4.0)) * shrink)
            // Across, Pannini spans 2 tan(fov / 4) each side
            Projection.PANNINI -> 2 * atan(2 * tan(Math.toRadians(v.fov / 4.0)) * shrink)
        }
        return v.copy(fov = Math.toDegrees(fov).toFloat())
    }

    fun setView(state: ViewState) {
        view = state
        requestRender()
    }

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (!lookable) return false
            val (min, max) = fovRange(view.projection)
            setView(view.copy(fov = (view.fov / detector.scaleFactor).coerceIn(min, max)))
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onTap?.invoke()
            return onTap != null
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!lookable) return false
            // The picture follows the finger: one screen height turns by about the field of view
            val v = view
            val shown = if (liveWanted != null) liveView(v, width, height) else v
            val perPixel = 2f * tan(Math.toRadians(minOf(shown.fov, 120f) / 2.0).toFloat()) / height.coerceAtLeast(1)
            val maxPitch = if (v.projection == Projection.STEREOGRAPHIC) HALF_PI else MAX_PITCH
            setView(v.copy(yaw = v.yaw + dx * perPixel, pitch = (v.pitch + dy * perPixel).coerceIn(-maxPitch, maxPitch)))
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (!lookable) return false
            setView(home.copy(level = view.level))
            return true
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        scale.onTouchEvent(event)
        if (!scale.isInProgress) gestures.onTouchEvent(event)
        return true
    }

    /** Drag, pinch and double tap turn the view: not over a live stream shown as it comes. */
    private val lookable: Boolean get() = liveWanted == null || sphere

    companion object {
        /** Live: the lens gains are measured at the 4th frame, then every 90 (3 s at 30 fps). */
        private const val GAINS_EVERY = 90L
        private const val GAINS_FIRST = 4L
        private const val HALF_PI = (Math.PI / 2).toFloat()
        private val MAX_PITCH = Math.toRadians(89.0).toFloat()

        /** Field of view limits, degrees: a stereographic view goes well past 180. */
        fun fovRange(projection: Projection): Pair<Float, Float> = when (projection) {
            Projection.RECTILINEAR -> 20f to 120f
            Projection.STEREOGRAPHIC -> 60f to 320f
            Projection.PANNINI -> 20f to 150f
        }
    }
}
