package com.endlessdrive.engine

import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.InflaterInputStream

/** Loads the .bin textures painted by tools/make_textures.py (shipped as plain class-path resources). */
object Textures {
    fun load(gl: Gl, name: String, repeat: Boolean): Int {
        val path = "/tex/$name.bin"
        val raw = checkNotNull(Textures::class.java.getResourceAsStream(path)) { "missing texture $path" }
        DataInputStream(raw.buffered(1 shl 16)).use { d ->
            var w = d.readInt(); var h = d.readInt(); val levels = d.readInt()
            val z = DataInputStream(InflaterInputStream(d))
            val bytes = ByteArray(w * h * 4)
            val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            val id = gl.createTexture()
            gl.bindTexture(id)
            for (l in 0 until levels) {
                val n = w * h * 4
                z.readFully(bytes, 0, n)
                buf.clear(); buf.put(bytes, 0, n); buf.flip()
                gl.texImage(l, Gl.RGBA8, w, h, Gl.RGBA, Gl.UNSIGNED_BYTE, buf)
                w = maxOf(1, w / 2); h = maxOf(1, h / 2)
            }
            gl.texParameter(Gl.TEXTURE_MIN_FILTER, Gl.LINEAR_MIPMAP_LINEAR)
            gl.texParameter(Gl.TEXTURE_MAG_FILTER, Gl.LINEAR)
            val wrap = if (repeat) Gl.REPEAT else Gl.CLAMP_TO_EDGE
            gl.texParameter(Gl.TEXTURE_WRAP_S, wrap)
            gl.texParameter(Gl.TEXTURE_WRAP_T, wrap)
            return id
        }
    }
}
