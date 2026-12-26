package com.endlessdrive.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer

/**
 * Dynamic batch of textured sprites: pos(3f) uv(2f) premultiplied rgba(4 ub). Alpha 0 = purely additive, so glows and
 * smoke share one draw call. Preallocated; flushes itself when full.
 */
internal class Batch(private val maxVerts: Int = 9000) {
    private val data = IntArray(maxVerts * STRIDE)
    private val buffer: IntBuffer = ByteBuffer.allocateDirect(maxVerts * STRIDE * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
    private var n = 0
    private var vbo = 0
    private var vao = 0
    private lateinit var gl: Gl
    private var u0 = 0f; private var v0 = 0f; private var u1 = 0f; private var v1 = 0f
    private var col = 0

    fun init(gl: Gl) {
        this.gl = gl
        vbo = gl.createBuffer(); vao = gl.createVertexArray()
        gl.bindVertexArray(vao)
        gl.bindBuffer(Gl.ARRAY_BUFFER, vbo)
        for (k in 0..2) gl.enableVertexAttrib(k)
        gl.vertexAttribPointer(0, 3, Gl.FLOAT, false, STRIDE * 4, 0)
        gl.vertexAttribPointer(1, 2, Gl.FLOAT, false, STRIDE * 4, 12)
        gl.vertexAttribPointer(2, 4, Gl.UNSIGNED_BYTE, true, STRIDE * 4, 20)
        gl.bindVertexArray(0)
        n = 0
    }

    /** Selects one of the eight sprites of the fx sheet. */
    fun sprite(k: Int) {
        val x = (k and 3) * 0.25f; val y = (k shr 2) * 0.5f
        u0 = x + 0.002f; v0 = y + 0.004f; u1 = x + 0.248f; v1 = y + 0.496f
    }

    /** [add] 1 = additive, 0 = ordinary alpha blending. */
    fun color(r: Float, g: Float, b: Float, a: Float, add: Float = 1f) {
        col = q(r * a) or (q(g * a) shl 8) or (q(b * a) shl 16) or (q(a * (1f - add)) shl 24)
    }

    private fun q(f: Float) = ((if (f < 0f) 0f else if (f > 1f) 1f else f) * 255f + 0.5f).toInt()

    private fun v(x: Float, y: Float, z: Float, u: Float, w: Float) {
        var o = n * STRIDE; val d = data
        d[o++] = x.toRawBits(); d[o++] = y.toRawBits(); d[o++] = z.toRawBits(); d[o++] = u.toRawBits(); d[o++] = w.toRawBits(); d[o] = col
        n++
    }

    /** Sprite centred at (x,y,z) spanned by half-vectors a and b. */
    fun quad(x: Float, y: Float, z: Float, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float) {
        if (n + 6 > maxVerts) flush()
        v(x - ax - bx, y - ay - by, z - az - bz, u0, v1); v(x + ax - bx, y + ay - by, z + az - bz, u1, v1); v(x + ax + bx, y + ay + by, z + az + bz, u1, v0)
        v(x - ax - bx, y - ay - by, z - az - bz, u0, v1); v(x + ax + bx, y + ay + by, z + az + bz, u1, v0); v(x - ax + bx, y - ay + by, z - az + bz, u0, v0)
    }

    fun flush() {
        if (n == 0) return
        buffer.clear(); buffer.put(data, 0, n * STRIDE); buffer.flip()
        gl.bindVertexArray(vao)
        gl.bindBuffer(Gl.ARRAY_BUFFER, vbo)
        gl.bufferData(Gl.ARRAY_BUFFER, buffer, n * STRIDE, true)
        gl.drawArrays(0, n)
        n = 0
    }

    companion object {
        const val STRIDE = 6
        const val GLOW = 0; const val SMOKE_A = 1; const val SMOKE_B = 2; const val SPARKLE = 3
        const val RING = 4; const val STREAK = 5; const val DISC = 6; const val BOX = 7
    }
}
