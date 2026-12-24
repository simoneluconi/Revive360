package com.simoneluconi.revive360.stitch

import android.graphics.Bitmap
import android.opengl.GLES11Ext
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A decoded video frame (an external texture from a SurfaceTexture) as its two lenses: mipmapped
 * textures, row 0 the top, as [SphereBinding] takes a picture's halves (the seam blend reads their
 * mipmaps). In the GL context current on the calling thread.
 */
class LensTextures(val side: Int) {
    val front: Int
    val back: Int
    private val fbo: Int
    private val copy = Gl.program(Gl.FULLSCREEN_VERTEX, COPY)
    private val copyMatrix = GLES30.glGetUniformLocation(copy, "uTexMatrix")
    private val copyFrame = GLES30.glGetUniformLocation(copy, "uFrame")
    private val copyHalf = GLES30.glGetUniformLocation(copy, "uHalf")
    private val copySide = GLES30.glGetUniformLocation(copy, "uSide")

    init {
        val ids = IntArray(2)
        GLES30.glGenTextures(2, ids, 0)
        front = ids[0]
        back = ids[1]
        // Every level down to 1 pixel: the seam blend reads level 5
        val levels = 32 - Integer.numberOfLeadingZeros(side)
        for (texture in ids) {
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
        Gl.check("lens textures")
    }

    /**
     * Copies the frame in [oesTexture] ([texMatrix] from its SurfaceTexture) into the two lenses.
     * Leaves the default framebuffer bound; the viewport is the caller's to set again.
     */
    fun update(oesTexture: Int, texMatrix: FloatArray) {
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
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /**
     * Both lenses side by side, small (mip [level]: 1/2^level of a side), for [LensGains.estimate].
     * After [update]; leaves the default framebuffer bound.
     */
    fun preview(level: Int = 3): Bitmap {
        val small = (side shr level).coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(small * 2, small, Bitmap.Config.ARGB_8888)
        val pixels = ByteBuffer.allocateDirect(small * small * 4).order(ByteOrder.nativeOrder())
        val argb = IntArray(small * small)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        for ((i, texture) in intArrayOf(front, back).withIndex()) {
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, level)
            pixels.clear()
            GLES30.glReadPixels(0, 0, small, small, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            // R, G, B, A bytes, read as little-endian ints: A B G R; the bitmap wants A R G B
            val ints = pixels.asIntBuffer()
            for (p in argb.indices) {
                val v = ints.get(p)
                argb[p] = (v and 0xFF00FF00.toInt()) or ((v and 0xFF) shl 16) or ((v ushr 16) and 0xFF)
            }
            bitmap.setPixels(argb, 0, small, i * small, 0, small, small)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        Gl.check("lens preview")
        return bitmap
    }

    fun release() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        GLES30.glDeleteTextures(2, intArrayOf(front, back), 0)
        GLES30.glDeleteProgram(copy)
    }

    companion object {
        /** A texture for a SurfaceTexture to draw a decoded frame into. */
        fun externalTexture(): Int {
            val id = IntArray(1)
            GLES30.glGenTextures(1, id, 0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id[0])
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            return id[0]
        }

        /** One half of the decoded frame, upright: target row 0 is the frame's top. */
        private const val COPY = """#version 300 es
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
