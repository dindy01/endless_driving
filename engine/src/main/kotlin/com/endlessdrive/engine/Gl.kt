package com.endlessdrive.engine

import java.nio.ByteBuffer
import java.nio.IntBuffer

/**
 * The slice of OpenGL ES 3.0 the renderer needs. Implemented by AndroidGl (GLES30) in the app and by
 * EsGl in the desktop preview harness, which runs a real ES 3 context, so shaders and calls are identical.
 */
interface Gl {
    fun getInt(what: Int): Int
    fun viewport(x: Int, y: Int, w: Int, h: Int)
    fun clearColor(r: Float, g: Float, b: Float, a: Float)
    fun clear(mask: Int)
    fun enable(cap: Int)
    fun disable(cap: Int)
    fun blendFunc(srcRgb: Int, dstRgb: Int, srcA: Int, dstA: Int)
    fun depthMask(on: Boolean)
    fun colorMask(rgb: Boolean, a: Boolean)
    fun cullFace(face: Int)
    fun polygonOffset(factor: Float, units: Float)

    /** Compiles and links; binds [attribs] to locations 0..n-1. Throws IllegalStateException with the log on failure. */
    fun createProgram(vertexSrc: String, fragmentSrc: String, attribs: Array<String>): Int
    fun useProgram(program: Int)
    fun uniformLocation(program: Int, name: String): Int
    fun uniform1i(loc: Int, x: Int)
    fun uniform4f(loc: Int, x: Float, y: Float, z: Float, w: Float)
    fun uniform4fv(loc: Int, count: Int, v: FloatArray)
    fun uniformMatrix4(loc: Int, count: Int, m: FloatArray)

    fun createBuffer(): Int
    fun bindBuffer(target: Int, id: Int)
    /** Uploads the first [count] 32-bit words of [data] (position 0) to the bound buffer. */
    fun bufferData(target: Int, data: IntBuffer, count: Int, dynamic: Boolean)
    fun createVertexArray(): Int
    fun bindVertexArray(id: Int)
    fun enableVertexAttrib(index: Int)
    fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, strideBytes: Int, offsetBytes: Int)
    fun vertexAttribDivisor(index: Int, divisor: Int)
    fun drawArrays(first: Int, count: Int)
    fun drawElements(firstIndex: Int, count: Int)
    fun drawElementsInstanced(firstIndex: Int, count: Int, instances: Int)

    fun createTexture(): Int
    fun deleteTexture(id: Int)
    fun activeTexture(unit: Int)
    fun bindTexture(id: Int)
    fun texImage(level: Int, internalFormat: Int, w: Int, h: Int, format: Int, type: Int, data: ByteBuffer?)
    fun texParameter(name: Int, value: Int)
    fun generateMipmap()

    fun createFramebuffer(): Int
    fun deleteFramebuffer(id: Int)
    fun bindFramebuffer(target: Int, id: Int)
    fun framebufferTexture(attachment: Int, tex: Int)
    fun createRenderbuffer(samples: Int, internalFormat: Int, w: Int, h: Int): Int
    fun deleteRenderbuffer(id: Int)
    fun framebufferRenderbuffer(attachment: Int, rb: Int)
    fun framebufferComplete(): Boolean
    fun depthOnlyFramebuffer()
    fun resolve(w: Int, h: Int)
    fun invalidateDepth(target: Int)

    companion object {
        const val DEPTH_TEST = 0x0B71
        const val CULL_FACE = 0x0B44
        const val BLEND = 0x0BE2
        const val POLYGON_OFFSET_FILL = 0x8037
        const val SAMPLE_ALPHA_TO_COVERAGE = 0x809E
        const val COLOR_BUFFER_BIT = 0x4000
        const val DEPTH_BUFFER_BIT = 0x0100
        const val FRONT = 0x0404
        const val BACK = 0x0405
        const val ZERO = 0
        const val ONE = 1
        const val SRC_ALPHA = 0x0302
        const val ONE_MINUS_SRC_ALPHA = 0x0303
        const val ARRAY_BUFFER = 0x8892
        const val ELEMENT_ARRAY_BUFFER = 0x8893
        const val FLOAT = 0x1406
        const val UNSIGNED_BYTE = 0x1401
        const val UNSIGNED_INT = 0x1405
        const val RGBA = 0x1908
        const val RGBA8 = 0x8058
        const val DEPTH_COMPONENT = 0x1902
        const val DEPTH_COMPONENT24 = 0x81A6
        const val TEXTURE_MAG_FILTER = 0x2800
        const val TEXTURE_MIN_FILTER = 0x2801
        const val TEXTURE_WRAP_S = 0x2802
        const val TEXTURE_WRAP_T = 0x2803
        const val TEXTURE_COMPARE_MODE = 0x884C
        const val TEXTURE_COMPARE_FUNC = 0x884D
        const val COMPARE_REF_TO_TEXTURE = 0x884E
        const val LEQUAL = 0x0203
        const val NEAREST = 0x2600
        const val LINEAR = 0x2601
        const val LINEAR_MIPMAP_LINEAR = 0x2703
        const val REPEAT = 0x2901
        const val CLAMP_TO_EDGE = 0x812F
        const val FRAMEBUFFER = 0x8D40
        const val READ_FRAMEBUFFER = 0x8CA8
        const val DRAW_FRAMEBUFFER = 0x8CA9
        const val COLOR_ATTACHMENT0 = 0x8CE0
        const val DEPTH_ATTACHMENT = 0x8D00
        const val MAX_SAMPLES = 0x8D57
        const val FRAMEBUFFER_BINDING = 0x8CA6
    }
}

/** Graphics quality preset. Every expensive feature is scaled here and nowhere else. */
class Quality(
    val name: String,
    /** Detailed road / verge / scenery distance in metres. Terrain and mountains always reach the horizon. */
    val drawDistance: Float,
    /** Shadow map resolution per cascade; 0 = contact shadows only. */
    val shadowRes: Int,
    val msaa: Int,
    /** Bloom, colour grade and speed blur. */
    val post: Boolean,
    /** Planar reflection height in pixels (lake and wet road); 0 = sky reflection only. */
    val reflectionRes: Int,
    val particles: Int,
    /** Tree density. */
    val scenery: Float,
    /** Grass tuft density (0..1) and reach in metres. */
    val grass: Float,
    val grassDistance: Float,
    /** Distance at which full tree models give way to simpler ones. */
    val treeLod: Float,
    val rainDrops: Int,
    /** Upper bound for the render height in pixels; the adaptive scaler can go lower. */
    val maxHeight: Int,
) {
    companion object {
        val LOW = Quality("low", 420f, 0, 0, true, 0, 120, 0.5f, 0.35f, 34f, 24f, 90, 540)
        val MEDIUM = Quality("medium", 600f, 1024, 2, true, 160, 200, 0.75f, 0.65f, 50f, 40f, 180, 720)
        val HIGH = Quality("high", 760f, 1536, 4, true, 256, 256, 1f, 1f, 70f, 65f, 300, 1080)
        fun of(index: Int): Quality = when (index) { 0 -> LOW; 2 -> HIGH; else -> MEDIUM }
    }
}
