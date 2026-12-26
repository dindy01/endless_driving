package com.endlessdrive.desktop

import com.endlessdrive.engine.Gl
import org.lwjgl.egl.EGL
import org.lwjgl.egl.EGL10
import org.lwjgl.egl.EGL12
import org.lwjgl.egl.EGL15
import org.lwjgl.opengles.GLES
import org.lwjgl.opengles.GLES30
import org.lwjgl.system.MemoryStack
import java.nio.ByteBuffer
import java.nio.IntBuffer

/** OpenGL ES 3 backend on the desktop: the same API and shader dialect as the phone. */
class EsGl : Gl {
    override fun getInt(what: Int) = GLES30.glGetInteger(what)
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
        check(GLES30.glGetShaderi(s, GLES30.GL_COMPILE_STATUS) != 0) {
            "shader compile failed: " + GLES30.glGetShaderInfoLog(s) + "\n" + src.lines().mapIndexed { i, l -> "${i + 1}: $l" }.joinToString("\n")
        }
        return s
    }

    override fun createProgram(vertexSrc: String, fragmentSrc: String, attribs: Array<String>): Int {
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, compile(GLES30.GL_VERTEX_SHADER, vertexSrc))
        GLES30.glAttachShader(p, compile(GLES30.GL_FRAGMENT_SHADER, fragmentSrc))
        for (i in attribs.indices) GLES30.glBindAttribLocation(p, i, attribs[i])
        GLES30.glLinkProgram(p)
        check(GLES30.glGetProgrami(p, GLES30.GL_LINK_STATUS) != 0) { "link failed: " + GLES30.glGetProgramInfoLog(p) }
        return p
    }

    override fun useProgram(program: Int) = GLES30.glUseProgram(program)
    override fun uniformLocation(program: Int, name: String) = GLES30.glGetUniformLocation(program, name)
    override fun uniform1i(loc: Int, x: Int) = GLES30.glUniform1i(loc, x)
    override fun uniform4f(loc: Int, x: Float, y: Float, z: Float, w: Float) = GLES30.glUniform4f(loc, x, y, z, w)
    override fun uniform4fv(loc: Int, count: Int, v: FloatArray) = GLES30.glUniform4fv(loc, v)
    override fun uniformMatrix4(loc: Int, count: Int, m: FloatArray) = GLES30.glUniformMatrix4fv(loc, false, m)
    override fun createBuffer() = GLES30.glGenBuffers()
    override fun bindBuffer(target: Int, id: Int) = GLES30.glBindBuffer(target, id)
    override fun bufferData(target: Int, data: IntBuffer, count: Int, dynamic: Boolean) {
        data.limit(count)
        GLES30.glBufferData(target, data, if (dynamic) GLES30.GL_DYNAMIC_DRAW else GLES30.GL_STATIC_DRAW)
    }
    override fun createVertexArray() = GLES30.glGenVertexArrays()
    override fun bindVertexArray(id: Int) = GLES30.glBindVertexArray(id)
    override fun enableVertexAttrib(index: Int) = GLES30.glEnableVertexAttribArray(index)
    override fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, strideBytes: Int, offsetBytes: Int) =
        GLES30.glVertexAttribPointer(index, size, type, normalized, strideBytes, offsetBytes.toLong())
    override fun vertexAttribDivisor(index: Int, divisor: Int) = GLES30.glVertexAttribDivisor(index, divisor)
    override fun drawArrays(first: Int, count: Int) = GLES30.glDrawArrays(GLES30.GL_TRIANGLES, first, count)
    override fun drawElements(firstIndex: Int, count: Int) = GLES30.glDrawElements(GLES30.GL_TRIANGLES, count, GLES30.GL_UNSIGNED_INT, firstIndex * 4L)
    override fun drawElementsInstanced(firstIndex: Int, count: Int, instances: Int) =
        GLES30.glDrawElementsInstanced(GLES30.GL_TRIANGLES, count, GLES30.GL_UNSIGNED_INT, firstIndex * 4L, instances)

    override fun createTexture() = GLES30.glGenTextures()
    override fun deleteTexture(id: Int) = GLES30.glDeleteTextures(id)
    override fun activeTexture(unit: Int) = GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
    override fun bindTexture(id: Int) = GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
    override fun texImage(level: Int, internalFormat: Int, w: Int, h: Int, format: Int, type: Int, data: ByteBuffer?) =
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, level, internalFormat, w, h, 0, format, type, data)
    override fun texParameter(name: Int, value: Int) = GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, name, value)
    override fun generateMipmap() = GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
    override fun createFramebuffer() = GLES30.glGenFramebuffers()
    override fun deleteFramebuffer(id: Int) = GLES30.glDeleteFramebuffers(id)
    override fun bindFramebuffer(target: Int, id: Int) = GLES30.glBindFramebuffer(target, id)
    override fun framebufferTexture(attachment: Int, tex: Int) = GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, attachment, GLES30.GL_TEXTURE_2D, tex, 0)
    override fun createRenderbuffer(samples: Int, internalFormat: Int, w: Int, h: Int): Int {
        val r = GLES30.glGenRenderbuffers()
        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, r)
        if (samples >= 2) GLES30.glRenderbufferStorageMultisample(GLES30.GL_RENDERBUFFER, samples, internalFormat, w, h)
        else GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, internalFormat, w, h)
        return r
    }
    override fun deleteRenderbuffer(id: Int) = GLES30.glDeleteRenderbuffers(id)
    override fun framebufferRenderbuffer(attachment: Int, rb: Int) = GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, attachment, GLES30.GL_RENDERBUFFER, rb)
    override fun framebufferComplete() = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE
    override fun depthOnlyFramebuffer() { GLES30.glDrawBuffers(GLES30.GL_NONE); GLES30.glReadBuffer(GLES30.GL_NONE) }
    override fun resolve(w: Int, h: Int) = GLES30.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST)
    override fun invalidateDepth(target: Int) = GLES30.glInvalidateFramebuffer(target, GLES30.GL_DEPTH_ATTACHMENT)

    companion object {
        /** Creates an off-screen ES 3 context with a [w] x [h] default framebuffer and makes it current. */
        /** -Dgldebug=1: a validating context that prints every driver complaint once. */
        private val DEBUG = System.getProperty("gldebug") != null

        fun context(w: Int, h: Int) {
            MemoryStack.stackPush().use { st ->
                // run with EGL_PLATFORM=surfaceless when there is no display server
                val dpy = EGL10.eglGetDisplay(0L)
                val a = st.mallocInt(1); val b = st.mallocInt(1)
                check(dpy != 0L && EGL10.eglInitialize(dpy, a, b)) { "no EGL display (try EGL_PLATFORM=surfaceless)" }
                EGL.createDisplayCapabilities(dpy, a[0], b[0])
                EGL12.eglBindAPI(EGL12.EGL_OPENGL_ES_API)
                val cfgs = st.mallocPointer(1); val n = st.mallocInt(1)
                EGL10.eglChooseConfig(dpy, st.ints(EGL10.EGL_SURFACE_TYPE, EGL10.EGL_PBUFFER_BIT, EGL12.EGL_RENDERABLE_TYPE, EGL15.EGL_OPENGL_ES3_BIT,
                    EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_NONE), cfgs, n)
                check(n[0] > 0) { "no EGL config" }
                val ctx = EGL10.eglCreateContext(dpy, cfgs[0], 0L, st.ints(EGL15.EGL_CONTEXT_MAJOR_VERSION, 3, EGL15.EGL_CONTEXT_MINOR_VERSION, 0, EGL15.EGL_CONTEXT_OPENGL_DEBUG, if (DEBUG) 1 else 0, EGL10.EGL_NONE))
                val surf = EGL10.eglCreatePbufferSurface(dpy, cfgs[0], st.ints(EGL10.EGL_WIDTH, w, EGL10.EGL_HEIGHT, h, EGL10.EGL_NONE))
                check(EGL10.eglMakeCurrent(dpy, surf, surf, ctx)) { "eglMakeCurrent failed" }
                GLES.createCapabilities()
                if (DEBUG) {
                    org.lwjgl.opengles.GLES20.glEnable(org.lwjgl.opengles.GLES32.GL_DEBUG_OUTPUT); org.lwjgl.opengles.GLES20.glEnable(org.lwjgl.opengles.GLES32.GL_DEBUG_OUTPUT_SYNCHRONOUS)
                    val seen = HashSet<String>()
                    org.lwjgl.opengles.GLES32.glDebugMessageCallback({ src, type, id, sev, len, msg, _ ->
                        val m = org.lwjgl.opengles.GLDebugMessageCallback.getMessage(len, msg)
                        if (seen.add(m.take(60))) { println("GL debug [type ${type.toString(16)} severity ${sev.toString(16)}]: $m"); if (type == org.lwjgl.opengles.GLES32.GL_DEBUG_TYPE_ERROR) Throwable().printStackTrace(System.out) }
                    }, 0L)
                    org.lwjgl.opengles.GLES20.glEnable(0x1234); check(seen.isNotEmpty()) { "the debug callback is silent, so its silence means nothing" }; println("(the line above is the self-test)")
                }
            }
        }
    }
}
