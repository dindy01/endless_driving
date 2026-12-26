package com.endlessdrive.game

import android.opengl.GLES30
import com.endlessdrive.engine.Gl
import java.nio.ByteBuffer
import java.nio.IntBuffer

/** OpenGL ES 3.0 backend for the engine (GL thread only). */
class AndroidGl : Gl {
    private val tmp = IntArray(1)

    override fun getInt(what: Int) = run { GLES30.glGetIntegerv(what, tmp, 0); tmp[0] }
    override fun viewport(x: Int, y: Int, w: Int, h: Int) = GLES30.glViewport(x, y, w, h)
    override fun clearColor(r: Float, g: Float, b: Float, a: Float) = GLES30.glClearColor(r, g, b, a)
    override fun clear(mask: Int) = GLES30.glClear(mask)
    override fun enable(cap: Int) = GLES30.glEnable(cap)
    override fun disable(cap: Int) = GLES30.glDisable(cap)
    override fun blendFunc(srcRgb: Int, dstRgb: Int, srcA: Int, dstA: Int) = GLES30.glBlendFuncSeparate(srcRgb, dstRgb, srcA, dstA)
    override fun depthMask(on: Boolean) = GLES30.glDepthMask(on)
    override fun colorMask(rgb: Boolean, a: Boolean) = GLES30.glColorMask(rgb, rgb, rgb, a)
    override fun cullFace(face: Int) = GLES30.glCullFace(face)
    override fun polygonOffset(factor: Float, units: Float) = GLES30.glPolygonOffset(factor, units)

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, tmp, 0)
        check(tmp[0] != 0) { "shader compile failed: " + GLES30.glGetShaderInfoLog(s) }
        return s
    }

    override fun createProgram(vertexSrc: String, fragmentSrc: String, attribs: Array<String>): Int {
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, compile(GLES30.GL_VERTEX_SHADER, vertexSrc))
        GLES30.glAttachShader(p, compile(GLES30.GL_FRAGMENT_SHADER, fragmentSrc))
        for (i in attribs.indices) GLES30.glBindAttribLocation(p, i, attribs[i])
        GLES30.glLinkProgram(p)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, tmp, 0)
        check(tmp[0] != 0) { "link failed: " + GLES30.glGetProgramInfoLog(p) }
        return p
    }

    override fun useProgram(program: Int) = GLES30.glUseProgram(program)
    override fun uniformLocation(program: Int, name: String) = GLES30.glGetUniformLocation(program, name)
    override fun uniform1i(loc: Int, x: Int) = GLES30.glUniform1i(loc, x)
    override fun uniform4f(loc: Int, x: Float, y: Float, z: Float, w: Float) = GLES30.glUniform4f(loc, x, y, z, w)
    override fun uniform4fv(loc: Int, count: Int, v: FloatArray) = GLES30.glUniform4fv(loc, count, v, 0)
    override fun uniformMatrix4(loc: Int, count: Int, m: FloatArray) = GLES30.glUniformMatrix4fv(loc, count, false, m, 0)
    override fun createBuffer() = run { GLES30.glGenBuffers(1, tmp, 0); tmp[0] }
    override fun bindBuffer(target: Int, id: Int) = GLES30.glBindBuffer(target, id)
    override fun bufferData(target: Int, data: IntBuffer, count: Int, dynamic: Boolean) {
        GLES30.glBufferData(target, count * 4, data, if (dynamic) GLES30.GL_DYNAMIC_DRAW else GLES30.GL_STATIC_DRAW)
    }
    override fun createVertexArray() = run { GLES30.glGenVertexArrays(1, tmp, 0); tmp[0] }
    override fun bindVertexArray(id: Int) = GLES30.glBindVertexArray(id)
    override fun enableVertexAttrib(index: Int) = GLES30.glEnableVertexAttribArray(index)
    override fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, strideBytes: Int, offsetBytes: Int) =
        GLES30.glVertexAttribPointer(index, size, type, normalized, strideBytes, offsetBytes)
    override fun vertexAttribDivisor(index: Int, divisor: Int) = GLES30.glVertexAttribDivisor(index, divisor)
    override fun drawArrays(first: Int, count: Int) = GLES30.glDrawArrays(GLES30.GL_TRIANGLES, first, count)
    override fun drawElements(firstIndex: Int, count: Int) = GLES30.glDrawElements(GLES30.GL_TRIANGLES, count, GLES30.GL_UNSIGNED_INT, firstIndex * 4)
    override fun drawElementsInstanced(firstIndex: Int, count: Int, instances: Int) =
        GLES30.glDrawElementsInstanced(GLES30.GL_TRIANGLES, count, GLES30.GL_UNSIGNED_INT, firstIndex * 4, instances)

    override fun createTexture() = run { GLES30.glGenTextures(1, tmp, 0); tmp[0] }
    override fun deleteTexture(id: Int) = run { tmp[0] = id; GLES30.glDeleteTextures(1, tmp, 0) }
    override fun activeTexture(unit: Int) = GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
    override fun bindTexture(id: Int) = GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
    override fun texImage(level: Int, internalFormat: Int, w: Int, h: Int, format: Int, type: Int, data: ByteBuffer?) =
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, level, internalFormat, w, h, 0, format, type, data)
    override fun texParameter(name: Int, value: Int) = GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, name, value)
    override fun generateMipmap() = GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
    override fun createFramebuffer() = run { GLES30.glGenFramebuffers(1, tmp, 0); tmp[0] }
    override fun deleteFramebuffer(id: Int) = run { tmp[0] = id; GLES30.glDeleteFramebuffers(1, tmp, 0) }
    override fun bindFramebuffer(target: Int, id: Int) = GLES30.glBindFramebuffer(target, id)
    override fun framebufferTexture(attachment: Int, tex: Int) = GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, attachment, GLES30.GL_TEXTURE_2D, tex, 0)
    override fun createRenderbuffer(samples: Int, internalFormat: Int, w: Int, h: Int): Int {
        GLES30.glGenRenderbuffers(1, tmp, 0)
        val r = tmp[0]
        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, r)
        if (samples >= 2) GLES30.glRenderbufferStorageMultisample(GLES30.GL_RENDERBUFFER, samples, internalFormat, w, h)
        else GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, internalFormat, w, h)
        return r
    }
    override fun deleteRenderbuffer(id: Int) = run { tmp[0] = id; GLES30.glDeleteRenderbuffers(1, tmp, 0) }
    override fun framebufferRenderbuffer(attachment: Int, rb: Int) = GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, attachment, GLES30.GL_RENDERBUFFER, rb)
    override fun framebufferComplete() = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE
    override fun depthOnlyFramebuffer() { tmp[0] = GLES30.GL_NONE; GLES30.glDrawBuffers(1, tmp, 0); GLES30.glReadBuffer(GLES30.GL_NONE) }
    override fun resolve(w: Int, h: Int) = GLES30.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST)
    override fun invalidateDepth(target: Int) = run { tmp[0] = GLES30.GL_DEPTH_ATTACHMENT; GLES30.glInvalidateFramebuffer(target, 1, tmp, 0) }
}
