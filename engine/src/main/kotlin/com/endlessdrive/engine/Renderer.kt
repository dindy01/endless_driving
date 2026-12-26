package com.endlessdrive.engine

import com.endlessdrive.core.Cfg
import com.endlessdrive.core.Kind
import com.endlessdrive.core.Obstacle
import com.endlessdrive.core.Pickup
import com.endlessdrive.core.Rng
import com.endlessdrive.core.RoadFrame
import com.endlessdrive.core.World
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Draws the world. Platform independent (see [Gl]); allocates nothing per frame.
 * Everything sent to the GPU is camera-relative, so precision never degrades however far the player drives.
 *
 * Frame: sun shadow cascades -> planar reflection (lake or wet road) -> multisampled scene -> resolve -> bloom -> grade.
 */
class Renderer(quality: Quality) {
    var quality: Quality = quality
        set(q) { if (field !== q) { field = q; dirty = true; boundGen = -1; lite = false; scale = 1f } }

    /** Render scale chosen by the adaptive governor (see [governor]); 1 = the preset's full resolution. */
    var scale = 1f
        private set
    /** Set when resolution alone cannot save the frame rate: no planar reflection, shorter tree and shadow reach. */
    var lite = false
        private set
    /** Turn off for offline rendering. */
    var adaptive = true
    /** Inspection and trailer camera: back, lateral, up, then look-at ahead, lateral, up (road space, relative to the player), field of view. */
    var freeCamera: FloatArray? = null
    /** Trailer camera extras: roll (radians), and how far behind the car detailed scenery is kept (for looking back). */
    var freeRoll = 0f
    var keepBehind = 40f
    /** Scales the radial speed blur; 0 when the film's own motion blur replaces it. */
    var speedBlur = 1f
    /** The see-through flicker of an invulnerable car; off in the trailer. */
    var ghosting = true
    /** Shifts the picture by a fraction of a pixel, for offline supersampling. */
    var jitterX = 0f
    var jitterY = 0f
    /** Statistics of the last frame. */
    var drawCalls = 0; private set
    var triangles = 0; private set
    /** Triangles per pass: shadows, reflection, objects+road, solids, plants, land. */
    val passTriangles = IntArray(6)
    private var mark = 0
    private fun pass(k: Int) { passTriangles[k] = triangles - mark; mark = triangles }

    private lateinit var gl: Gl
    private var dirty = true
    private val models = Models()
    private val flora = Flora()
    private val mesher = ChunkMesher(models)
    private val chunks = Array(MAX_CHUNKS) { Chunk() }
    private val farChunks = Array(MAX_FAR) { FarChunk() }
    private val batch = Batch()
    private var scratch: IntBuffer = direct(200_000)
    private val env = Env()

    private class Prog(val id: Int, val u: IntArray) { var stamp = -1 }
    private lateinit var pSolid: Prog; private lateinit var pBubble: Prog; private lateinit var pRoad: Prog; private lateinit var pLand: Prog
    private lateinit var pPlant: Prog; private lateinit var pBake: Prog; private lateinit var pSolidSh: Prog; private lateinit var pPlantSh: Prog
    private lateinit var pWater: Prog; private lateinit var pSky: Prog; private lateinit var pSprite: Prog
    private lateinit var pBright: Prog; private lateinit var pDown: Prog; private lateinit var pUp: Prog; private lateinit var pFinal: Prog
    private lateinit var cur: Prog
    private var stamp = 0

    private val modelGpu = GpuMesh(); private val floraGpu = GpuMesh()
    private var quadVao = 0; private var waterVao = 0
    private var treeVbo = 0
    private var tNoise = 0; private var tDecal = 0; private var tRoad = 0; private var tGround = 0; private var tWater = 0; private var tFx = 0; private var tFoliage = 0
    private var tImpostor = 0; private var tMount = 0

    // targets
    private var outW = 1; private var outH = 1
    private var fullW = 0; private var fullH = 0; private var w = 1; private var h = 1
    private var samples = 0
    private var msFbo = 0; private var msColor = 0; private var msDepth = 0
    private var sceneFbo = 0; private var sceneTex = 0; private var sceneDepth = 0
    private var shadowFbo = 0; private var shadowTex = 0
    private var reflFbo = 0; private var reflTex = 0; private var reflDepth = 0; private var reflW = 0; private var reflH = 0
    private val bloomFbo = IntArray(BLOOM); private val bloomTex = IntArray(BLOOM); private val bloomW = IntArray(BLOOM); private val bloomH = IntArray(BLOOM)

    // matrices
    private val proj = FloatArray(16); private val view = FloatArray(16); private val vp = FloatArray(16); private val vpR = FloatArray(16); private val refl = FloatArray(16)
    private val model = FloatArray(16); private val wheelM = FloatArray(16); private val tmpM = FloatArray(16)
    private val basis = FloatArray(9)
    private val shadowM = FloatArray(32); private val oneM = FloatArray(16)
    private val v3 = FloatArray(12); private val v24 = FloatArray(96)
    private val f = RoadFrame()
    private val fx = Rng(5)
    private var tanX = 1f; private var tanY = 1f

    // per-frame tree lists: [kind * 2 + lod], impostors, shadow casters
    private val near = Array(Flora.TREES * 2) { Instances(256) }
    private val card = Array(Flora.TREES) { Instances(1200) }
    private val cast = Array(Flora.TREES) { Instances(256) }
    private val castNear = Array(Flora.TREES) { Instances(128) }
    private val bushes = Instances(256)
    private val treeAt = IntArray(Flora.TREES * 5 + 1)

    // camera (world space, doubles) and scratch outputs of locate()
    private var camX = 0.0; private var camY = 0.0; private var camZ = 0.0
    private var ox = 0f; private var oy = 0f; private var oz = 0f
    private var sinH = 0f; private var cosH = 1f; private var slope = 0f
    private var clock = 0f; private var frame = 0
    private var boost = 0f; private var camLat = 0f; private var fov = 50f
    private var wheelSpin = 0f; private var pitch = 0f; private var lastSpeed = 0f; private var brakeGlow = 0f
    private var lakeNear = false
    private var lastState = -1

    // rain streaks in view space
    private val rainX = FloatArray(MAX_RAIN); private val rainY = FloatArray(MAX_RAIN); private val rainZ = FloatArray(MAX_RAIN)

    init {
        val r = Rng(1234)
        for (i in 0 until MAX_RAIN) { rainX[i] = r.range(-12f, 12f); rainY[i] = r.range(-5f, 7f); rainZ[i] = r.range(-26f, -0.8f) }
    }

    private fun direct(n: Int): IntBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asIntBuffer()

    // ------------------------------------------------------------------ set-up

    private fun prog(vs: String, fs: String, attribs: Array<String>): Prog {
        val id = gl.createProgram(vs, fs, attribs)
        val p = Prog(id, IntArray(UNIFORMS.size) { gl.uniformLocation(id, UNIFORMS[it]) })
        gl.useProgram(id)
        for (k in SAMPLERS.indices) { val l = gl.uniformLocation(id, SAMPLERS[k]); if (l >= 0) gl.uniform1i(l, k) }
        return p
    }

    /** (Re)creates every GL resource. Call whenever a GL context is created (including after context loss). */
    fun init(gl: Gl) {
        this.gl = gl
        val std = arrayOf("aPos", "aNormal", "aUv", "aColor", "aSurf")
        val inst = std + arrayOf("iA", "iB", "iC")
        pSolid = prog(Shaders.SOLID_VS, Shaders.SOLID_FS, std)
        pBubble = prog(Shaders.SOLID_VS, Shaders.BUBBLE_FS, std)
        pRoad = prog(Shaders.SOLID_VS, Shaders.ROAD_FS, std)
        pLand = prog(Shaders.LAND_VS, Shaders.LAND_FS, std)
        pSolidSh = prog(Shaders.SOLID_VS, Shaders.SHADOW_FS, std)
        pPlant = prog(Shaders.PLANT_VS, Shaders.PLANT_FS, inst)
        pBake = prog(Shaders.PLANT_VS, Shaders.BAKE_FS, inst)
        pPlantSh = prog(Shaders.PLANT_VS, Shaders.PLANT_SHADOW_FS, inst)
        pWater = prog(Shaders.WATER_VS, Shaders.WATER_FS, arrayOf("aPos"))
        pSky = prog(Shaders.FULL_VS, Shaders.SKY_FS, arrayOf("aPos"))
        pSprite = prog(Shaders.SPRITE_VS, Shaders.SPRITE_FS, arrayOf("aPos", "aUv", "aColor"))
        pBright = prog(Shaders.FULL_VS, Shaders.BRIGHT_FS, arrayOf("aPos"))
        pDown = prog(Shaders.FULL_VS, Shaders.DOWN_FS, arrayOf("aPos"))
        pUp = prog(Shaders.FULL_VS, Shaders.UP_FS, arrayOf("aPos"))
        pFinal = prog(Shaders.FULL_VS, Shaders.FINAL_FS, arrayOf("aPos"))

        gl.activeTexture(0)
        tNoise = Textures.load(gl, "noise", true); tDecal = Textures.load(gl, "decals", false)
        tRoad = Textures.load(gl, "road", true); tGround = Textures.load(gl, "ground", true)
        tWater = Textures.load(gl, "water", true); tFx = Textures.load(gl, "fx", false); tFoliage = Textures.load(gl, "foliage", false); tMount = Textures.load(gl, "mountain", true)

        gl.bindVertexArray(0)
        create(modelGpu); upload(modelGpu, models.mesh, false)
        create(floraGpu); upload(floraGpu, flora.mesh, false)
        gl.bindVertexArray(floraGpu.vao)
        for (k in 5..7) { gl.enableVertexAttrib(k); gl.vertexAttribDivisor(k, 1) }
        gl.bindVertexArray(0)
        for (c in chunks) { create(c.mesh); c.plants.vbo = gl.createBuffer(); c.index = Int.MIN_VALUE; c.generation = -1 }
        for (c in farChunks) { create(c.mesh); c.trees.vbo = gl.createBuffer(); c.index = Int.MIN_VALUE; c.generation = -1 }
        treeVbo = gl.createBuffer()
        batch.init(gl)
        // full-screen triangle and the lake plane
        quadVao = posVao(floatArrayOf(-1f, -1f, 0f, 3f, -1f, 0f, -1f, 3f, 0f))
        waterVao = waterGrid()
        for (k in 0 until BLOOM) { bloomFbo[k] = 0; bloomTex[k] = 0 }
        msFbo = 0; msColor = 0; msDepth = 0; sceneFbo = 0; sceneTex = 0; sceneDepth = 0; shadowFbo = 0; shadowTex = 0; reflFbo = 0; reflTex = 0; reflDepth = 0
        fullW = 0; dirty = true
        bakeImpostors()
        bindTextures()
    }

    private fun posVao(p: FloatArray): Int {
        val vao = gl.createVertexArray(); val vbo = gl.createBuffer()
        gl.bindVertexArray(vao); gl.bindBuffer(Gl.ARRAY_BUFFER, vbo)
        scratch.clear(); for (x in p) scratch.put(x.toRawBits()); scratch.flip()
        gl.bufferData(Gl.ARRAY_BUFFER, scratch, p.size, false)
        gl.enableVertexAttrib(0); gl.vertexAttribPointer(0, 3, Gl.FLOAT, false, 12, 0)
        gl.bindVertexArray(0)
        return vao
    }

    private var waterVbo = 0
    private fun waterGrid(): Int {
        val vao = gl.createVertexArray(); waterVbo = gl.createBuffer()
        gl.bindVertexArray(vao); gl.bindBuffer(Gl.ARRAY_BUFFER, waterVbo)
        gl.enableVertexAttrib(0); gl.vertexAttribPointer(0, 3, Gl.FLOAT, false, 12, 0)
        gl.bindVertexArray(0)
        return vao
    }

    private fun create(g: GpuMesh) {
        g.vbo = gl.createBuffer(); g.ibo = gl.createBuffer(); g.vao = gl.createVertexArray()
        gl.bindVertexArray(g.vao)
        gl.bindBuffer(Gl.ARRAY_BUFFER, g.vbo); gl.bindBuffer(Gl.ELEMENT_ARRAY_BUFFER, g.ibo)
        for (k in 0..4) gl.enableVertexAttrib(k)
        val st = Mesh.STRIDE * 4
        gl.vertexAttribPointer(0, 3, Gl.FLOAT, false, st, 0); gl.vertexAttribPointer(1, 3, Gl.FLOAT, false, st, 12); gl.vertexAttribPointer(2, 2, Gl.FLOAT, false, st, 24)
        gl.vertexAttribPointer(3, 4, Gl.UNSIGNED_BYTE, true, st, 32); gl.vertexAttribPointer(4, 4, Gl.UNSIGNED_BYTE, true, st, 36)
        gl.bindVertexArray(0)
    }

    private fun send(target: Int, id: Int, data: IntArray, n: Int, dynamic: Boolean) {
        if (scratch.capacity() < n) scratch = direct(n + n / 2)
        scratch.clear(); scratch.put(data, 0, n); scratch.flip()
        gl.bindBuffer(target, id)
        gl.bufferData(target, scratch, n, dynamic)
    }

    private fun upload(g: GpuMesh, m: Mesh, dynamic: Boolean) {
        gl.bindVertexArray(g.vao)   // the element buffer binding belongs to the vertex array
        send(Gl.ARRAY_BUFFER, g.vbo, m.v, m.nv * Mesh.STRIDE, dynamic)
        send(Gl.ELEMENT_ARRAY_BUFFER, g.ibo, m.i, m.ni, dynamic)
        gl.bindVertexArray(0)
    }

    private fun bindTextures() {
        val t = intArrayOf(tNoise, tDecal, tRoad, tGround, tWater, reflTex, shadowTex, tFoliage, bloomTex[0], tMount)
        for (k in t.indices) { gl.activeTexture(k); gl.bindTexture(t[k]) }
        gl.activeTexture(7)
    }

    private fun colorTex(w: Int, h: Int, mip: Boolean = false): Int {
        val t = gl.createTexture()
        gl.bindTexture(t)
        gl.texImage(0, Gl.RGBA8, w, h, Gl.RGBA, Gl.UNSIGNED_BYTE, null)
        gl.texParameter(Gl.TEXTURE_MIN_FILTER, if (mip) Gl.LINEAR_MIPMAP_LINEAR else Gl.LINEAR)
        gl.texParameter(Gl.TEXTURE_MAG_FILTER, Gl.LINEAR)
        gl.texParameter(Gl.TEXTURE_WRAP_S, Gl.CLAMP_TO_EDGE); gl.texParameter(Gl.TEXTURE_WRAP_T, Gl.CLAMP_TO_EDGE)
        return t
    }

    private fun checkFbo(what: String) = check(gl.framebufferComplete()) { "$what framebuffer incomplete" }

    /** Photographs each full tree model into the impostor atlas. */
    private fun bakeImpostors() {
        val cw = 256; val ch = 512
        gl.activeTexture(7)
        tImpostor = colorTex(cw * Flora.TREES, ch, true)
        val fbo = gl.createFramebuffer()
        gl.bindFramebuffer(Gl.FRAMEBUFFER, fbo)
        gl.framebufferTexture(Gl.COLOR_ATTACHMENT0, tImpostor)
        val d = gl.createRenderbuffer(0, Gl.DEPTH_COMPONENT24, cw * Flora.TREES, ch)
        gl.framebufferRenderbuffer(Gl.DEPTH_ATTACHMENT, d)
        checkFbo("impostor")
        gl.viewport(0, 0, cw * Flora.TREES, ch)
        gl.colorMask(true, true); gl.depthMask(true); gl.disable(Gl.BLEND); gl.enable(Gl.DEPTH_TEST); gl.disable(Gl.CULL_FACE)
        // clear to mid foliage so mip levels do not pick up black fringes
        gl.clearColor(0.42f, 0.5f, 0f, 0f); gl.clear(Gl.COLOR_BUFFER_BIT or Gl.DEPTH_BUFFER_BIT)
        for (k in env.f.indices) env.f[k] = 0f
        use(pBake)
        gl.bindTexture(tFoliage)
        gl.uniform4f(cur.u[U_GRASS], 0f, 0f, 0f, 0f)
        val one = Instances(1).apply { add(0f, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 0f, 1f, 1f, 0f) }
        send(Gl.ARRAY_BUFFER, treeVbo, one.data, Instances.STRIDE, true)
        for (k in 0 until Flora.TREES) {
            gl.viewport(k * cw, 0, cw, ch)
            val hw = Flora.IMP_W[k] / 2; val hh = Flora.IMP_H[k] + 0.4f
            Mat4.identity(tmpM)
            tmpM[0] = 0.98f / hw; tmpM[5] = 2f * 0.99f / hh; tmpM[13] = -0.99f + 0.4f * 2f * 0.99f / hh; tmpM[10] = -0.05f
            gl.uniformMatrix4(cur.u[U_VP], 1, tmpM)
            gl.uniform4f(cur.u[U_ORIGIN], 0f, 0f, 0f, 0f)
            drawPlants(k, treeVbo, 0, 1)
        }
        gl.bindFramebuffer(Gl.FRAMEBUFFER, 0)
        gl.bindTexture(tImpostor); gl.generateMipmap()
        gl.deleteFramebuffer(fbo); gl.deleteRenderbuffer(d)
    }

    fun resize(w: Int, h: Int) { outW = maxOf(1, w); outH = maxOf(1, h); dirty = true }

    private fun buildTargets() {
        dirty = false
        val k = minOf(1f, quality.maxHeight.toFloat() / outH)
        val nw = maxOf(16, (outW * k).toInt()); val nh = maxOf(16, (outH * k).toInt())
        gl.activeTexture(7)
        for (x in intArrayOf(sceneTex, shadowTex, reflTex)) if (x != 0) gl.deleteTexture(x)
        for (x in intArrayOf(msColor, msDepth, sceneDepth, reflDepth)) if (x != 0) gl.deleteRenderbuffer(x)
        for (x in intArrayOf(msFbo, sceneFbo, shadowFbo, reflFbo)) if (x != 0) gl.deleteFramebuffer(x)
        for (i in 0 until BLOOM) if (bloomTex[i] != 0) { gl.deleteTexture(bloomTex[i]); gl.deleteFramebuffer(bloomFbo[i]) }
        msFbo = 0; msColor = 0; msDepth = 0; sceneDepth = 0; shadowFbo = 0; shadowTex = 0; reflFbo = 0; reflTex = 0; reflDepth = 0
        fullW = nw; fullH = nh
        samples = minOf(quality.msaa, gl.getInt(Gl.MAX_SAMPLES))
        sceneTex = colorTex(nw, nh)
        sceneFbo = gl.createFramebuffer()
        gl.bindFramebuffer(Gl.FRAMEBUFFER, sceneFbo)
        gl.framebufferTexture(Gl.COLOR_ATTACHMENT0, sceneTex)
        if (samples < 2) { sceneDepth = gl.createRenderbuffer(0, Gl.DEPTH_COMPONENT24, nw, nh); gl.framebufferRenderbuffer(Gl.DEPTH_ATTACHMENT, sceneDepth) }
        checkFbo("scene")
        if (samples >= 2) {
            msFbo = gl.createFramebuffer()
            gl.bindFramebuffer(Gl.FRAMEBUFFER, msFbo)
            msColor = gl.createRenderbuffer(samples, Gl.RGBA8, nw, nh); gl.framebufferRenderbuffer(Gl.COLOR_ATTACHMENT0, msColor)
            msDepth = gl.createRenderbuffer(samples, Gl.DEPTH_COMPONENT24, nw, nh); gl.framebufferRenderbuffer(Gl.DEPTH_ATTACHMENT, msDepth)
            checkFbo("multisample")
        }
        val sr = maxOf(1, quality.shadowRes)
        shadowTex = gl.createTexture(); gl.bindTexture(shadowTex)
        gl.texImage(0, Gl.DEPTH_COMPONENT24, sr * 2, sr, Gl.DEPTH_COMPONENT, Gl.UNSIGNED_INT, null)
        gl.texParameter(Gl.TEXTURE_MIN_FILTER, Gl.LINEAR); gl.texParameter(Gl.TEXTURE_MAG_FILTER, Gl.LINEAR)
        gl.texParameter(Gl.TEXTURE_WRAP_S, Gl.CLAMP_TO_EDGE); gl.texParameter(Gl.TEXTURE_WRAP_T, Gl.CLAMP_TO_EDGE)
        gl.texParameter(Gl.TEXTURE_COMPARE_MODE, Gl.COMPARE_REF_TO_TEXTURE); gl.texParameter(Gl.TEXTURE_COMPARE_FUNC, Gl.LEQUAL)
        shadowFbo = gl.createFramebuffer(); gl.bindFramebuffer(Gl.FRAMEBUFFER, shadowFbo)
        gl.framebufferTexture(Gl.DEPTH_ATTACHMENT, shadowTex); gl.depthOnlyFramebuffer(); checkFbo("shadow")
        if (quality.reflectionRes > 0) {
            reflH = quality.reflectionRes * 2; reflW = (reflH * outW / outH + 7) / 8 * 8
            reflTex = colorTex(reflW, reflH, true); reflFbo = gl.createFramebuffer(); gl.bindFramebuffer(Gl.FRAMEBUFFER, reflFbo)
            gl.framebufferTexture(Gl.COLOR_ATTACHMENT0, reflTex)
            reflDepth = gl.createRenderbuffer(0, Gl.DEPTH_COMPONENT24, reflW, reflH); gl.framebufferRenderbuffer(Gl.DEPTH_ATTACHMENT, reflDepth); checkFbo("reflection")
        }
        var bw = nw / 4; var bh = nh / 4
        for (i in 0 until BLOOM) {
            bloomW[i] = maxOf(2, bw); bloomH[i] = maxOf(2, bh); bw /= 2; bh /= 2
            bloomTex[i] = colorTex(bloomW[i], bloomH[i]); bloomFbo[i] = gl.createFramebuffer(); gl.bindFramebuffer(Gl.FRAMEBUFFER, bloomFbo[i])
            gl.framebufferTexture(Gl.COLOR_ATTACHMENT0, bloomTex[i]); checkFbo("bloom")
        }
        gl.bindFramebuffer(Gl.FRAMEBUFFER, 0)
        bindTextures()
    }

    // ------------------------------------------------------------------ helpers

    private fun use(p: Prog) {
        cur = p
        gl.useProgram(p.id)
        if (p.stamp != stamp) { p.stamp = stamp; if (p.u[U_F] >= 0) gl.uniform4fv(p.u[U_F], 24, env.f); if (p.u[U_SHADOWM] >= 0) gl.uniformMatrix4(p.u[U_SHADOWM], 2, shadowM) }
    }

    private fun u4(k: Int, x: Float, y: Float, z: Float, w: Float) = gl.uniform4f(cur.u[k], x, y, z, w)

    private fun elements(first: Int, count: Int) { gl.drawElements(first, count); drawCalls++; triangles += count / 3 }

    /** Camera-relative position of road-space point (s, lateral, height) plus the road direction there. */
    private fun locate(world: World, s: Double, lat: Float, up: Float) {
        world.road.frame(s, f)
        sinH = sin(f.heading); cosH = cos(f.heading); slope = f.slope
        ox = (f.x + cosH * lat - camX).toFloat(); oy = (f.y + up - camY).toFloat(); oz = (f.z + sinH * lat - camZ).toFloat()
    }

    private fun ss(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    /** Is a vertical cylinder (camera-relative) inside the view wedge? */
    private fun visible(x: Float, z: Float, r: Float): Boolean {
        val fl = sqrt(basis[6] * basis[6] + basis[8] * basis[8]); val fxn = basis[6] / fl; val fzn = basis[8] / fl
        val along = x * fxn + z * fzn
        if (along < -r) return false
        val side = abs(-x * fzn + z * fxn)
        return side <= (along + r) * tanX * 1.08f + r * 1.2f
    }

    // ------------------------------------------------------------------ frame

    private var slowT = 0f; private var fastT = 0f; private var avg = 1f / 60f; private var raiseAfter = 6f

    /** Keeps the frame rate up on weaker GPUs by trading resolution, in small steps, with hysteresis. */
    private fun governor(dt: Float) {
        if (!adaptive || dt <= 0f || dt > 0.09f) return
        avg += (dt - avg) * 0.05f
        if (avg > 1f / 52f) { slowT += dt; fastT = 0f } else if (avg < 1f / 58f) { fastT += dt; slowT = 0f } else { slowT *= 0.98f; fastT *= 0.98f }
        if (slowT > 2.5f && scale <= 0.56f && !lite) { lite = true; slowT = 0f }   // vertex-bound: shed passes and detail
        if (slowT > 0.7f && scale > 0.56f) { scale = maxOf(0.55f, scale - 0.09f); slowT = 0f; raiseAfter = minOf(60f, raiseAfter * 1.7f) }
        if (fastT > raiseAfter && scale < 1f) { scale = minOf(1f, scale + 0.05f); fastT = 0f }
    }

    fun draw(world: World, dt: Float) {
        if (dirty) buildTargets()
        governor(dt)
        w = maxOf(16, (fullW * scale).toInt()); h = maxOf(16, (fullH * scale).toInt())
        clock += dt; frame++; stamp++
        drawCalls = 0; triangles = 0; mark = 0
        val gen = world.road.generation
        if (gen != boundGen || world.seed != boundSeed) {
            for (c in chunks) c.generation = -1
            for (c in farChunks) c.generation = -1
            mesher.bind(world.road, world.seed); boundGen = gen; boundSeed = world.seed; camLat = world.x; boost = 0f; brakeGlow = 0f; pitch = 0f; lastSpeed = world.speed
        }
        boost += ((if (world.boosting) 1f else 0f) - boost) * (1f - exp(-dt * 5f))
        brakeGlow += ((if (world.braking && world.state == World.RUNNING) 1f else 0f) - brakeGlow) * (1f - exp(-dt * 18f))
        wheelSpin = (wheelSpin + world.speed * dt / 0.345f) % 6.2831855f
        val acc = if (dt > 0f) (world.speed - lastSpeed) / dt else 0f
        lastSpeed = world.speed
        pitch += ((-acc * 0.0011f).coerceIn(-0.018f, 0.030f) - pitch) * (1f - exp(-dt * 7f))
        if (world.state != lastState) { lastState = world.state }
        world.particles.limit = minOf(world.particles.capacity, quality.particles)
        setupCamera(world, dt)
        env.update(world, world.env.w, mesher.terrain.lakeSide, clock)
        packFrame(world)
        streamChunks(world)
        gatherTrees()

        gl.enable(Gl.DEPTH_TEST); gl.depthMask(true); gl.disable(Gl.BLEND); gl.disable(Gl.CULL_FACE); gl.colorMask(true, true)
        if (quality.shadowRes > 0) shadowPass(world)
        pass(0)
        val wetR = ss(0.25f, 0.55f, env.rain); val lakeR = if (lakeNear) 1f - ss(0f, 0.25f, env.rain) else 0f
        if (quality.reflectionRes > 0 && !lite && (wetR > 0f || lakeR > 0f)) reflectionPass(world, wetR > 0f)
        pass(1)

        // ---- main pass
        gl.bindFramebuffer(Gl.FRAMEBUFFER, if (samples >= 2) msFbo else sceneFbo)
        gl.viewport(0, 0, w, h)
        gl.clearColor(0f, 0f, 0f, 0f)
        gl.clear(Gl.COLOR_BUFFER_BIT or Gl.DEPTH_BUFFER_BIT)
        drawObjects(world, vp, NONE)
        drawRoad(wetR); pass(2)
        drawSolids(vp, NONE); pass(3)
        drawPlantLayer(world, vp, false); pass(4)
        drawLand(vp, NONE, true, false); pass(5)
        drawSky(1f)
        drawWater(lakeR)

        gl.enable(Gl.BLEND); gl.depthMask(false)
        gl.blendFunc(Gl.ONE, Gl.ONE_MINUS_SRC_ALPHA, Gl.ZERO, Gl.ONE)
        use(pSprite); gl.bindTexture(tFx)
        gl.uniformMatrix4(cur.u[U_VP], 1, vp); u4(U_MODE, 1f, 0f, 0f, 0f)
        contactShadows(world); batch.flush()
        spray(world); particles(world); glows(world); batch.flush()
        if (world.shieldTime > 0f || world.tossed.life > Cfg.TOSS_TIME - 0.4f) bubble(world)
        if (env.rain > 0.02f) {
            use(pSprite); gl.disable(Gl.DEPTH_TEST)
            gl.uniformMatrix4(cur.u[U_VP], 1, proj); u4(U_MODE, 0f, 0f, 0f, 0f)
            rain(world, dt); batch.flush()
            gl.enable(Gl.DEPTH_TEST)
        }
        gl.disable(Gl.BLEND)
        post(world)
        gl.bindTexture(tFoliage)
        gl.depthMask(true)
    }

    private var boundGen = -1; private var boundSeed = 0L

    private fun packFrame(world: World) {
        val e = env
        locate(world, world.s, world.x, 0.62f)
        val yaw = world.yaw
        val hs = sinH * cos(yaw) + cosH * sin(yaw); val hc = cosH * cos(yaw) - sinH * sin(yaw)
        val dead = world.state == World.OVER || world.state == World.CRASHING
        e.put(7, ox + hs * 1.7f, oy, oz - hc * 1.7f, (e.night * 2.9f + e.dusk * 0.35f + e.rain * 0.22f) * (if (dead) 0.55f else 1f))
        val l = 1f / sqrt(1f + slope * slope)
        e.put(8, hs * l, slope * l, -hc * l, e.f[8 * 4 + 3])
        e.put(9, wrap(camX), camY.toFloat(), wrap(camZ), 0f)
        e.put(10, 1f / maxOf(1, quality.shadowRes), 0f, 0f, if (quality.shadowRes > 0) 1f - 0.35f * e.night else 0f)
        e.put(15, 1f / w, 1f / h, 0f, 2f * tanY / h)
        for (k in 0 until 6) e.put(16 + k, 0f, 0f, 0f, 0f)
        e.put(22, 0f, 0f, 0f, -1f)
    }

    /** World offsets for texture lookups, wrapped to a period every used texture scale divides. */
    private fun wrap(d: Double): Float = (d - floor(d / 8192.0) * 8192.0).toFloat()

    private fun setupCamera(world: World, dt: Float) {
        val road = world.road
        val lx: Double; val ly: Double; val lz: Double
        var roll = 0f
        val free = freeCamera
        if (free != null) {
            road.frame(maxOf(1.0, world.s - free[0]), f)
            camX = f.x + cos(f.heading) * free[1]; camZ = f.z + sin(f.heading) * free[1]; camY = f.y + free[2].toDouble()
            road.frame(maxOf(1.0, world.s + free[3]), f)
            lx = f.x + cos(f.heading) * free[4]; lz = f.z + sin(f.heading) * free[4]; ly = f.y + free[5].toDouble()
            fov = free[6]; roll = freeRoll
        } else if (world.state == World.ATTRACT) {
            // slow orbit around the car, close and low
            val orbit = -0.42f + 0.80f * sin(clock * 0.11f)
            road.frame(maxOf(1.0, world.s - 6.6 * cos(orbit)), f)
            val lat = world.x + 6.0f * sin(orbit)
            camX = f.x + cos(f.heading) * lat; camZ = f.z + sin(f.heading) * lat; camY = f.y + 1.45 + 0.25 * sin(clock * 0.083f)
            fov = 44f
            // aim left of the car, so that it always stands in the right third, clear of the menu
            road.frame(world.s, f)
            val cx = f.x + cos(f.heading) * world.x; val cz = f.z + sin(f.heading) * world.x
            val aside = 0.46 * tan(fov * 0.008726646f) * outW / outH
            lx = cx + (cz - camZ) * aside; lz = cz - (cx - camX) * aside; ly = f.y + 0.95
        } else {
            val n = world.speedNorm()
            camLat += (world.x * 0.88f - camLat) * (1f - exp(-dt * 9f))
            val back = 6.5 + 0.7 * n + 1.1 * boost
            road.frame(maxOf(1.0, world.s - back), f)
            camX = f.x + cos(f.heading) * camLat; camZ = f.z + sin(f.heading) * camLat; camY = f.y + 2.42
            road.frame(world.s + 17.0, f)
            val tl = camLat * 0.72f + world.steer * 0.35f
            lx = f.x + cos(f.heading) * tl; lz = f.z + sin(f.heading) * tl; ly = f.y + 0.98
            roll = -world.steer * 0.022f - road.curvature(world.s + 6.0) * n * 2.2f
            // impact, shoulder rumble, nitro buzz: smooth pseudo-random, not white noise
            var amp = 0f
            if (world.state == World.CRASHING || world.state == World.OVER) amp = 0.42f * exp(-world.crashTimer * 3.6f)
            else { if (world.onShoulder) amp += 0.022f; amp += 0.007f * boost + 0.0035f * n }
            if (amp > 0.0005f) {
                val t = clock * 23f
                camX += amp * (sin(t * 1.13f) + 0.6f * sin(t * 2.17f + 1f)) * 0.6; camY += amp * (sin(t * 1.41f + 2f) + 0.6f * sin(t * 2.63f)) * 0.5
                roll += amp * 0.06f * sin(t * 0.93f + 4f)
            }
            fov = 50f + 10f * n + 9f * boost
        }
        val aspect = outW.toFloat() / outH
        // hold the vertical field on tall screens, the horizontal one on very wide ones
        val fy = if (aspect > 2.0f) fov * (1f - 0.10f * minOf(1f, (aspect - 2f) / 0.4f)) else fov
        tanY = tan(fy * 0.008726646f); tanX = tanY * aspect
        Mat4.perspective(proj, fy, aspect, 0.35f, 7000f)
        proj[8] += jitterX * 2f / outW; proj[9] += jitterY * 2f / outH
        Mat4.viewRotation(view, (lx - camX).toFloat(), (ly - camY).toFloat(), (lz - camZ).toFloat(), sin(roll), cos(roll), basis)
        Mat4.mul(vp, proj, view)
    }

    // ------------------------------------------------------------------ streaming

    /** CPU nanoseconds spent building geometry in the last frame. */
    var streamNanos = 0L; private set

    private fun streamChunks(world: World) {
        val t0 = System.nanoTime()
        val gen = world.road.generation
        val first = floor((world.s - keepBehind) / ChunkMesher.LENGTH).toInt()
        val count = minOf(MAX_CHUNKS, ((quality.drawDistance + 40f) / ChunkMesher.LENGTH).toInt() + 1)
        world.road.ensure(world.s + 3700.0)
        var budget = 1
        for (k in first until first + count) {
            if (k < 0) continue
            val c = chunks[Math.floorMod(k, MAX_CHUNKS)]
            if (c.index == k && c.generation == gen) continue
            // everything close is built at once (new run); while driving, one distant chunk per frame
            val urgent = (k - first) * ChunkMesher.LENGTH < quality.drawDistance * 0.8f || keepBehind > 40f
            if (!urgent && budget-- <= 0) continue
            mesher.build(world.road, c, k, quality)
            c.generation = gen
            upload(c.mesh, mesher.mesh, true)
            send(Gl.ARRAY_BUFFER, c.plants.vbo, mesher.plantData.data, mesher.plantData.n * Instances.STRIDE, true)
        }
        val ff = floor((world.s - 900.0) / ChunkMesher.FAR_LENGTH).toInt()
        budget = 1
        for (k in ff until ff + MAX_FAR) {
            val c = farChunks[Math.floorMod(k, MAX_FAR)]
            if (c.index == k && c.generation == gen) continue
            if (k - ff < MAX_FAR - 2 || budget-- > 0) {
                mesher.buildFar(world.road, c, k, quality)
                c.generation = gen
                upload(c.mesh, mesher.mesh, true)
                send(Gl.ARRAY_BUFFER, c.trees.vbo, mesher.plantData.data, mesher.plantData.n * Instances.STRIDE, true)
            }
        }
        lakeNear = true
        streamNanos = System.nanoTime() - t0
    }

    private fun live(c: Chunk) = c.generation == boundGen && c.index >= 0
    private fun live(c: FarChunk) = c.generation == boundGen && c.index != Int.MIN_VALUE && farVisible(c)
    /** Slabs span the whole width of the land, so only those entirely behind the camera can be skipped. */
    private fun farVisible(c: FarChunk): Boolean {
        val z = (c.originZ - camZ).toFloat()
        // forward is -z; a slab fully behind only shows when the view is turned towards it
        if (z < 300f) return true
        val fl = sqrt(basis[6] * basis[6] + basis[8] * basis[8])
        return -basis[8] / fl * 1f < abs(basis[6]) / fl * tanX + 0.05f
    }

    /** Sorts trees into detail levels (with a dithered hand-over) and shadow casters. */
    private fun gatherTrees() {
        for (l in near) l.n = 0
        for (l in card) l.n = 0
        for (l in cast) l.n = 0
        for (l in castNear) l.n = 0
        bushes.n = 0
        val d0 = if (lite) quality.treeLod * 0.6f else quality.treeLod; val d1 = d0 * 2.6f
        val end = quality.drawDistance
        var lamp = 0
        for (c in chunks) {
            if (!live(c)) continue
            val bx = (c.originX - camX).toFloat(); val by = (-camY).toFloat(); val bz = (c.originZ - camZ).toFloat()
            val ccx = bx + c.cx; val ccz = bz + c.cz
            val cd = sqrt(ccx * ccx + ccz * ccz)
            if (c.lampCount > 0 && lamp < 6 && cd < 170f && env.night > 0.02f) {
                env.put(16 + lamp++, bx + c.lamps[0], by + c.lamps[1], bz + c.lamps[2], 1.15f * env.night * ss(165f, 110f, cd))
            }
            val seen = visible(ccx, ccz, 68f)
            val casts = quality.shadowRes > 0 && cd < 190f
            if (!seen && !casts) continue
            val t = c.trees
            for (i in 0 until t.n) {
                val x = bx + t.f(i, 0); val y = by + t.f(i, 1); val z = bz + t.f(i, 2)
                val d = sqrt(x * x + z * z)
                val k = c.treeKind[i].toInt()
                val inn = ss(end, end * 0.93f, d)
                if (k == Flora.BUSH) { if (d < 150f && seen) copy(t, i, bushes, x, y, z, ss(150f, 120f, d)); continue }
                if (casts && d < (if (lite) 70f else 150f)) { copy(t, i, cast[k], x, y, z, 1f); if (d < 62f) copy(t, i, castNear[k], x, y, z, 1f) }
                if (!seen || !visible(x, z, 5f)) continue
                if (d < d0) copy(t, i, near[k * 2], x, y, z, 1f)
                else if (d < d0 * 1.18f) { val q = (d - d0) / (d0 * 0.18f); copy(t, i, near[k * 2], x, y, z, 1f - q); copy(t, i, near[k * 2 + 1], x, y, z, -(1f - q) - 1e-4f) }
                else if (d < d1) copy(t, i, near[k * 2 + 1], x, y, z, 1f)
                else if (d < d1 * 1.12f) { val q = (d - d1) / (d1 * 0.12f); copy(t, i, near[k * 2 + 1], x, y, z, 1f - q); copy(t, i, card[k], x, y, z, -(1f - q) - 1e-4f) }
                else if (inn > 0f) copy(t, i, card[k], x, y, z, inn)
            }
        }
        // one upload for all lists
        var n = 0; var at = 0
        for (l in near) { treeAt[at++] = n; n += l.n }
        for (l in card) { treeAt[at++] = n; n += l.n }
        for (l in cast) { treeAt[at++] = n; n += l.n }
        for (l in castNear) { treeAt[at++] = n; n += l.n }
        treeAt[at] = n; n += bushes.n
        val words = n * Instances.STRIDE
        if (scratch.capacity() < words) scratch = direct(words + words / 2)
        scratch.clear()
        for (l in near) scratch.put(l.data, 0, l.n * Instances.STRIDE)
        for (l in card) scratch.put(l.data, 0, l.n * Instances.STRIDE)
        for (l in cast) scratch.put(l.data, 0, l.n * Instances.STRIDE)
        for (l in castNear) scratch.put(l.data, 0, l.n * Instances.STRIDE)
        scratch.put(bushes.data, 0, bushes.n * Instances.STRIDE)
        scratch.flip()
        gl.bindVertexArray(0)
        gl.bindBuffer(Gl.ARRAY_BUFFER, treeVbo)
        gl.bufferData(Gl.ARRAY_BUFFER, scratch, words, true)
        stamp++   // lamps changed the constants
    }

    private fun copy(a: Instances, i: Int, b: Instances, x: Float, y: Float, z: Float, fade: Float) =
        b.add(x, y, z, a.f(i, 3), a.f(i, 4), a.f(i, 5), a.f(i, 6), fade, a.f(i, 8), a.f(i, 9), a.f(i, 10), a.f(i, 11))

    // ------------------------------------------------------------------ shadows

    private fun shadowPass(world: World) {
        val sx = env.sun[0]; val sy = maxOf(env.sun[1], 0.12f); val sz = env.sun[2]
        val l = 1f / sqrt(sx * sx + sy * sy + sz * sz)
        val dx = sx * l; val dy = sy * l; val dz = sz * l
        // light basis
        var rx = -dz; var rz = dx; val rl = 1f / sqrt(rx * rx + rz * rz); rx *= rl; rz *= rl
        val ux = dy * rz; val uy = dz * rx - dx * rz; val uz = -dy * rx
        val fl = sqrt(basis[6] * basis[6] + basis[8] * basis[8]); val fxn = basis[6] / fl; val fzn = basis[8] / fl
        val res = quality.shadowRes
        for (c in 0..1) {
            val e = if (c == 0) 26f else 118f
            val ahead = e * 0.80f
            val cx = fxn * ahead; val cy = (world.road.height(world.s) - camY).toFloat(); val cz = fzn * ahead
            // snap the centre to whole texels in world space: shadow edges stay put while the camera moves
            val texel = 2.0 * e / res
            val wx = camX + cx; val wy = camY + cy; val wz = camZ + cz
            val a = wx * rx + wz * rz; val b = wx * ux + wy * uy + wz * uz
            val oa = (floor(a / texel) * texel - (camX * rx + camZ * rz)).toFloat(); val ob = (floor(b / texel) * texel - (camX * ux + camY * uy + camZ * uz)).toFloat()
            val oc = cx * dx + cy * dy + cz * dz
            val m = shadowM; val o = c * 16; val k = 1f / e; val kz = 1f / 260f
            m[o] = rx * k; m[o + 4] = 0f; m[o + 8] = rz * k; m[o + 12] = -oa * k
            m[o + 1] = ux * k; m[o + 5] = uy * k; m[o + 9] = uz * k; m[o + 13] = -ob * k
            m[o + 2] = -dx * kz; m[o + 6] = -dy * kz; m[o + 10] = -dz * kz; m[o + 14] = oc * kz
            m[o + 3] = 0f; m[o + 7] = 0f; m[o + 11] = 0f; m[o + 15] = 1f
        }
        stamp++
        gl.bindFramebuffer(Gl.FRAMEBUFFER, shadowFbo)
        gl.viewport(0, 0, res * 2, res)
        gl.clear(Gl.DEPTH_BUFFER_BIT)
        gl.enable(Gl.POLYGON_OFFSET_FILL); gl.polygonOffset(2.2f, 4f)
        for (c in 0..1) {
            gl.viewport(c * res, 0, res, res)
            System.arraycopy(shadowM, c * 16, oneM, 0, 16)
            drawObjects(world, oneM, SHADOW, if (c == 0) 62f else 150f)
            drawSolids(oneM, SHADOW, if (c == 0) 60f else 200f)
            use(pPlantSh); gl.activeTexture(7); gl.bindTexture(tFoliage)
            gl.uniformMatrix4(cur.u[U_VP], 1, oneM); u4(U_ORIGIN, 0f, 0f, 0f, 0f); u4(U_GRASS, 0f, SWAY, 0f, 0f)
            for (k in 0 until Flora.TREES) if (c == 0) drawPlants(k + Flora.LOD1, treeVbo, treeAt[Flora.TREES * 4 + k], castNear[k].n) else drawPlants(k + Flora.LOD1, treeVbo, treeAt[Flora.TREES * 3 + k], cast[k].n)
            if (c == 0) drawPlants(Flora.BUSH, treeVbo, treeAt[Flora.TREES * 5], bushes.n)
        }
        gl.disable(Gl.POLYGON_OFFSET_FILL)
    }

    // ------------------------------------------------------------------ reflection

    private fun reflectionPass(world: World, wet: Boolean) {
        // wet road: mirror about the plane of the road ahead (it may climb), lake: a level plane
        var nx = 0f; var ny = 1f; var nz = 0f
        val plane: Double
        if (wet) {
            locate(world, world.s + 14.0, 0f, 0f)
            val l = 1f / sqrt(1f + slope * slope)
            nx = -slope * sinH * l; ny = l; nz = slope * cosH * l
            plane = camY + (nx * ox + ny * oy + nz * oz) / ny
        } else plane = Terrain.LAKE_Y.toDouble()
        val d = ((plane - camY) * ny).toFloat()
        Mat4.identity(refl)
        refl[0] = 1f - 2f * nx * nx; refl[1] = -2f * nx * ny; refl[2] = -2f * nx * nz
        refl[4] = -2f * nx * ny; refl[5] = 1f - 2f * ny * ny; refl[6] = -2f * ny * nz
        refl[8] = -2f * nx * nz; refl[9] = -2f * ny * nz; refl[10] = 1f - 2f * nz * nz
        refl[12] = 2f * d * nx; refl[13] = 2f * d * ny; refl[14] = 2f * d * nz
        Mat4.mul(vpR, vp, refl)
        gl.bindFramebuffer(Gl.FRAMEBUFFER, reflFbo)
        gl.viewport(0, 0, reflW, reflH)
        gl.clearColor(0f, 0f, 0f, 1f); gl.clear(Gl.COLOR_BUFFER_BIT or Gl.DEPTH_BUFFER_BIT)
        clip(nx, ny, nz, d - 0.05f)
        if (wet) drawObjects(world, vpR, MIRROR, 110f)
        drawSolids(vpR, MIRROR, if (wet) 200f else 260f)
        drawPlantLayer(world, vpR, true)
        drawLand(vpR, MIRROR, false, true)
        drawSky(-1f)
        if (wet) {
            gl.enable(Gl.BLEND); gl.depthMask(false); gl.blendFunc(Gl.ONE, Gl.ONE_MINUS_SRC_ALPHA, Gl.ZERO, Gl.ONE)
            use(pSprite); gl.bindTexture(tFx); gl.uniformMatrix4(cur.u[U_VP], 1, vpR); u4(U_MODE, 1f, 0f, 0f, 0f)
            glows(world); batch.flush()
            gl.disable(Gl.BLEND); gl.depthMask(true)
        }
        clip(0f, 0f, 0f, -1f)
        gl.activeTexture(5); gl.bindTexture(reflTex); gl.generateMipmap(); gl.activeTexture(7)
    }

    private fun clip(x: Float, y: Float, z: Float, d: Float) { env.put(22, x, y, z, d); stamp++ }

    // ------------------------------------------------------------------ world layers

    private fun originMatrix(x: Double, z: Double) {
        Mat4.translation(model, (x - camX).toFloat(), (-camY).toFloat(), (z - camZ).toFloat())
        gl.uniformMatrix4(cur.u[U_MODEL], 1, model)
    }

    private fun drawRoad(wetR: Float) {
        use(pRoad)
        gl.uniformMatrix4(cur.u[U_VP], 1, vp); u4(U_MODE, 1f, -1e6f, 0f, if (quality.reflectionRes > 0 && !lite) wetR else 0f)
        for (c in chunks) {
            if (!live(c) || !visible((c.originX - camX).toFloat() + c.cx, (c.originZ - camZ).toFloat() + c.cz, 22f)) continue
            originMatrix(c.originX, c.originZ); gl.bindVertexArray(c.mesh.vao); elements(0, c.roadN)
        }
    }

    private fun drawLand(m: FloatArray, mode: Int, verge: Boolean, simple: Boolean) {
        use(pLand)
        gl.uniformMatrix4(cur.u[U_VP], 1, m); u4(U_MODE, 1f, 0f, if (simple) 1f else 0f, 0f); u4(U_TINT, mesher.terrain.offX.toFloat(), mesher.terrain.offZ.toFloat(), 0f, 0f)
        for (c in chunks) {
            if (!live(c) || !visible((c.originX - camX).toFloat() + c.cx, (c.originZ - camZ).toFloat() + c.cz, 70f)) continue
            originMatrix(c.originX, c.originZ); gl.bindVertexArray(c.mesh.vao); elements(c.landFirst, c.landN)
        }
        for (c in farChunks) {
            if (!live(c)) continue
            originMatrix(c.originX, c.originZ); gl.bindVertexArray(c.mesh.vao); elements(0, c.n)
        }
    }

    private fun drawSolids(m: FloatArray, mode: Int, reach: Float = 1e6f) {
        use(if (mode == SHADOW) pSolidSh else pSolid)
        gl.uniformMatrix4(cur.u[U_VP], 1, m)
        if (mode != SHADOW) { u4(U_MODE, 1f, 0f, if (mode == MIRROR) 1f else 0f, 0f); u4(U_TINT, 1f, 1f, 1f, EMIT) }
        for (c in chunks) {
            if (!live(c)) continue
            val x = (c.originX - camX).toFloat() + c.cx; val z = (c.originZ - camZ).toFloat() + c.cz
            if (x * x + z * z > reach * reach || (mode != SHADOW && !visible(x, z, 60f))) continue
            originMatrix(c.originX, c.originZ); gl.bindVertexArray(c.mesh.vao); elements(c.solidFirst, c.solidN)
            if (x * x + z * z < (if (mode == NONE) 270f * 270f else 70f * 70f)) elements(c.postFirst, c.postN)
        }
        if (mode == SHADOW) return
        gl.bindVertexArray(modelGpu.vao)
        for (c in farChunks) if (live(c)) for (k in 0 until c.boatCount) {
            val x = (c.originX - camX).toFloat() + c.boats[k * 4]; val z = (c.originZ - camZ).toFloat() + c.boats[k * 4 + 1]
            if (!visible(x, z, 8f)) continue
            val t = clock * 0.8f + k * 2f
            Mat4.roadObject(model, x, (Terrain.LAKE_Y - camY).toFloat() + 0.06f * sin(t), z, sin(c.boats[k * 4 + 2]), cos(c.boats[k * 4 + 2]), 0.012f * sin(t * 1.3f), 0.05f + 0.03f * sin(t), c.boats[k * 4 + 3], c.boats[k * 4 + 3], c.boats[k * 4 + 3])
            gl.uniformMatrix4(cur.u[U_MODEL], 1, model)
            elements(models.first[Models.BOAT], models.count[Models.BOAT])
        }
    }

    private fun drawPlants(id: Int, vbo: Int, firstInstance: Int, n: Int) {
        if (n <= 0) return
        gl.bindVertexArray(floraGpu.vao)
        gl.bindBuffer(Gl.ARRAY_BUFFER, vbo)
        val st = Instances.STRIDE * 4; val o = firstInstance * st
        gl.vertexAttribPointer(5, 4, Gl.FLOAT, false, st, o); gl.vertexAttribPointer(6, 4, Gl.FLOAT, false, st, o + 16); gl.vertexAttribPointer(7, 4, Gl.FLOAT, false, st, o + 32)
        gl.drawElementsInstanced(flora.first[id], flora.count[id], n)
        drawCalls++; triangles += flora.count[id] / 3 * n
    }

    private fun drawPlantLayer(world: World, m: FloatArray, mirror: Boolean) {
        use(pPlant)
        gl.uniformMatrix4(cur.u[U_VP], 1, m)
        val a2c = samples >= 2 && !mirror
        gl.colorMask(true, false)
        if (a2c) gl.enable(Gl.SAMPLE_ALPHA_TO_COVERAGE)
        val on = if (a2c) 1f else 0f; val simple = if (mirror) 1f else 0f
        gl.activeTexture(7); gl.bindTexture(tFoliage)
        u4(U_CUT, 0.42f, on, simple, 0f)
        u4(U_ORIGIN, 0f, 0f, 0f, 0f); u4(U_GRASS, 0f, SWAY, 0f, 0f)
        for (k in 0 until Flora.TREES) {
            // in reflections the reduced model is plenty
            if (mirror) { drawPlants(k + Flora.LOD1, treeVbo, treeAt[k * 2], near[k * 2].n) }
            else { drawPlants(k, treeVbo, treeAt[k * 2], near[k * 2].n); drawPlants(k + Flora.LOD1, treeVbo, treeAt[k * 2 + 1], near[k * 2 + 1].n) }
        }
        drawPlants(Flora.BUSH, treeVbo, treeAt[Flora.TREES * 5], bushes.n)
        if (!mirror && quality.grass > 0f) {
            u4(U_GRASS, quality.grassDistance, 0.10f, 0f, 0f)
            for (c in chunks) {
                if (!live(c)) continue
                val x = (c.originX - camX).toFloat(); val z = (c.originZ - camZ).toFloat()
                if ((x + c.cx) * (x + c.cx) + (z + c.cz) * (z + c.cz) > (quality.grassDistance + 24f) * (quality.grassDistance + 24f) || !visible(x + c.cx, z + c.cz, 34f)) continue
                u4(U_ORIGIN, x, (-camY).toFloat(), z, 0f)
                for (k in 0..3) drawPlants(Flora.GRASS + k, c.plants.vbo, c.plantFirst[k], c.plantN[k])
            }
        }
        // impostors
        gl.bindTexture(tImpostor)
        u4(U_CUT, 0.40f, on, simple, 0f); u4(U_GRASS, 0f, SWAY, 0f, 0f)
        u4(U_ORIGIN, 0f, 0f, 0f, 1f)
        for (k in 0 until Flora.TREES) {
            drawPlants(k + Flora.IMPOSTOR, treeVbo, treeAt[Flora.TREES * 2 + k], card[k].n)
            if (mirror) drawPlants(k + Flora.IMPOSTOR, treeVbo, treeAt[k * 2 + 1], near[k * 2 + 1].n)
        }
        for (c in farChunks) {
            if (!live(c)) continue
            u4(U_ORIGIN, (c.originX - camX).toFloat(), (-camY).toFloat(), (c.originZ - camZ).toFloat(), 1f)
            for (k in 0 until Flora.TREES) drawPlants(k + Flora.IMPOSTOR, c.trees.vbo, c.treeFirst[k], c.treeN[k])
        }
        gl.bindTexture(tFoliage)
        if (a2c) gl.disable(Gl.SAMPLE_ALPHA_TO_COVERAGE)
        gl.colorMask(true, true)
    }

    private fun drawSky(flip: Float) {
        use(pSky)
        for (c in 0 until 3) { v3[c] = basis[c] * tanX; v3[4 + c] = basis[3 + c] * tanY; v3[8 + c] = basis[6 + c] }
        gl.uniform4fv(cur.u[U_RAY], 3, v3)
        u4(U_MODE, flip, 0f, 0f, 0f)
        gl.bindVertexArray(quadVao); gl.drawArrays(0, 3); drawCalls++
    }

    private fun drawWater(lakeR: Float) {
        // two big triangles on the lake side only, ending at the horizon
        val y = (Terrain.LAKE_Y - camY).toFloat(); val r = 6000f
        val b = v24
        b[0] = -r; b[1] = y; b[2] = -r; b[3] = r; b[4] = y; b[5] = -r; b[6] = r; b[7] = y; b[8] = r; b[9] = -r; b[10] = y; b[11] = -r; b[12] = r; b[13] = y; b[14] = r; b[15] = -r; b[16] = y; b[17] = r
        gl.bindVertexArray(waterVao)
        scratch.clear(); for (k in 0 until 18) scratch.put(b[k].toRawBits()); scratch.flip()
        gl.bindBuffer(Gl.ARRAY_BUFFER, waterVbo); gl.bufferData(Gl.ARRAY_BUFFER, scratch, 18, true)
        use(pWater)
        gl.uniformMatrix4(cur.u[U_VP], 1, vp); u4(U_MODE, 0f, 0f, 0f, if (quality.reflectionRes > 0 && !lite) lakeR else 0f)
        gl.drawArrays(0, 6); drawCalls++
    }

    // ------------------------------------------------------------------ vehicles and pickups

    private fun place(yaw: Float, roll: Float, extraPitch: Float, sx: Float, sy: Float, sz: Float) {
        var sh = sinH; var ch = cosH
        if (yaw != 0f) { val s = sin(yaw); val c = cos(yaw); sh = sinH * c + cosH * s; ch = cosH * c - sinH * s }
        Mat4.roadObject(model, ox, oy, oz, sh, ch, slope + extraPitch, roll, sx, sy, sz)
    }

    /** Turns the placed model about its middle: [yaw], then a barrel roll. */
    private fun tumble(yaw: Float, roll: Float, up: Float) {
        val c = cos(yaw); val s = sin(yaw); val cr = cos(roll); val sr = sin(roll); val m = tmpM
        m[0] = c * cr; m[1] = sr; m[2] = -s * cr; m[3] = 0f
        m[4] = -c * sr; m[5] = cr; m[6] = s * sr; m[7] = 0f
        m[8] = s; m[9] = 0f; m[10] = c; m[11] = 0f
        m[12] = -m[4] * up; m[13] = up - m[5] * up; m[14] = -m[6] * up; m[15] = 1f
        Mat4.mul(wheelM, model, m); System.arraycopy(wheelM, 0, model, 0, 16)
    }

    private fun part(id: Int, m: FloatArray) { gl.uniformMatrix4(cur.u[U_MODEL], 1, m); elements(models.first[id], models.count[id]) }

    private fun wheels(body: Int, spin: Float, steer: Float) {
        val w = Models.wheels(body)
        for (axle in 0..2) {
            val z = w[axle]; if (axle == 2 && z == 0f) continue
            for (side in 0..1) {
                val sg = if (side == 0) 1f else -1f
                val st = if (axle == 0) steer else 0f
                // wheel frame: x = outward, spun about x, steered about y
                val c = cos(st) * sg; val s = sin(st) * sg; val cs = cos(spin * sg); val sn = sin(spin * sg)
                val r = w[4]; val t = w[5] * r
                val m = tmpM
                m[0] = c * t; m[1] = 0f; m[2] = s * t; m[3] = 0f
                m[4] = s * sn * r; m[5] = cs * r; m[6] = -c * sn * r; m[7] = 0f
                m[8] = -s * cs * r; m[9] = sn * r; m[10] = c * cs * r; m[11] = 0f
                m[12] = sg * w[3]; m[13] = r; m[14] = z; m[15] = 1f
                Mat4.mul(wheelM, model, m)
                part(Models.WHEEL, wheelM)
            }
        }
    }

    private fun bodyOf(o: Obstacle): Int = when (o.kind) {
        Kind.VAN -> Models.VAN; Kind.TRUCK -> Models.TRUCK
        else -> when ((o.id * 7 + o.color) % 5) { 0, 1 -> Models.SEDAN; 2, 3 -> Models.HATCH; else -> Models.SUV }
    }

    private fun drawObjects(world: World, m: FloatArray, mode: Int, reach: Float = 1e6f) {
        use(if (mode == SHADOW) pSolidSh else pSolid)
        val shade = mode != SHADOW
        gl.uniformMatrix4(cur.u[U_VP], 1, m)
        if (shade) u4(U_MODE, 1f, 0f, if (mode == MIRROR) 1f else 0f, 0f)
        gl.bindVertexArray(modelGpu.vao)
        val dd = minOf(reach, quality.drawDistance)
        val t = world.traffic
        val tail = 0.35f + 3.0f * env.lights
        for (i in 0 until t.count) {
            val o = t.get(i)
            if (!o.alive) continue
            val ds = (o.s - world.s).toFloat()
            if (ds > dd || ds < -keepBehind) continue
            locate(world, o.s, o.x, 0f)
            if (shade && !visible(ox, oz, 5f)) continue
            val fade = if (mode == NONE) ss(quality.drawDistance, quality.drawDistance * 0.9f, ds) else 1f
            if (shade) u4(U_MODE, fade, 0f, if (mode == MIRROR) 1f else 0f, (Math.floorMod(o.id, 5)).toFloat())
            if (Kind.isVehicle(o.kind)) {
                val body = bodyOf(o); val c = o.color * 3
                if (shade) u4(U_TINT, Models.PAINT[c], Models.PAINT[c + 1], Models.PAINT[c + 2], EMIT)
                val bob = 0.004f * sin(clock * 9f + o.id * 1.7f) * minOf(1f, o.speed / 15f)
                place(o.spin, bob, 0f, 1f, 1f, 1f)
                part(body, model)
                if (shade) { u4(U_TINT, 1f, 1f, 1f, if (o.hazard) 0.5f else if (o.speed < o.desired - 0.6f) 6f else tail); part(body + 1, model); u4(U_TINT, 1f, 1f, 1f, EMIT) }
                if (ds < 160f) wheels(body, -((clock * o.speed / Models.wheels(body)[4]) % 6.2831855f), 0f)
            } else {
                if (shade) u4(U_TINT, 1f, 1f, 1f, if (o.kind == Kind.SIGN) (if (phase(1.4f) < 0.62f) 5f else 0.05f) else if (o.kind == Kind.BARRIER) (if (phase(1.6f) < 0.5f) 6f else 0.2f) else EMIT)
                place(if (o.kind == Kind.CONE) o.id * 1.3f else 0f, 0f, 0f, if (o.kind == Kind.SIGN && o.lane == 1) -1f else 1f, 1f, 1f)
                part(when (o.kind) { Kind.CONE -> Models.CONE; Kind.BARRIER -> Models.BARRIER; else -> Models.SIGN }, model)
            }
        }
        if (shade) { u4(U_TINT, 1f, 1f, 1f, 1.0f); u4(U_MODE, 1f, 0f, if (mode == MIRROR) 1f else 0f, 0f) }
        if (shade) for (p in world.pickups) {          // no cast shadow: from a low sun it reads as a hole in the road
            if (!p.active) continue
            val ds = (p.s - world.s).toFloat()
            if (ds > minOf(dd, 330f) || ds < -8f) continue
            val coin = p.kind == Pickup.COIN
            locate(world, p.s, p.x, if (coin) 0.06f + 0.06f * sin(clock * 3.2f + ds * 0.0f + p.s.toFloat() * 0.21f) else 0.12f + 0.10f * sin(clock * 2.6f))
            val grow = ss(330f, 300f, ds)
            place(if (coin) clock * 2.7f + (p.s * 0.12).toFloat() else 0.5f * sin(clock * 1.5f), 0f, 0f, grow, grow, grow)
            part(if (coin) Models.COIN else Models.SHIELD, model)
        }
        // the vehicle the shield threw aside
        val o = world.tossed
        if (o.life > 0f) {
            locate(world, o.s, o.x, o.y)
            if (shade) u4(U_MODE, 1f, 0f, if (mode == MIRROR) 1f else 0f, (Math.floorMod(o.id, 5)).toFloat())
            val c = o.color * 3; val body = when (o.kind) { Kind.CONE -> Models.CONE; Kind.BARRIER -> Models.BARRIER; Kind.SIGN -> Models.SIGN; else -> bodyOf(o) }
            if (shade && Kind.isVehicle(o.kind)) u4(U_TINT, Models.PAINT[c], Models.PAINT[c + 1], Models.PAINT[c + 2], EMIT)
            place(0f, 0f, 0f, 1f, 1f, 1f); tumble(o.spin, o.tumble, o.halfW)
            part(body, model)
            if (o.kind == Kind.CAR) { if (shade) u4(U_TINT, 1f, 1f, 1f, EMIT); part(Models.CHASSIS, model) }
            if (Kind.isVehicle(o.kind)) { if (shade) u4(U_TINT, 1f, 1f, 1f, tail); part(body + 1, model); if (shade) u4(U_TINT, 1f, 1f, 1f, EMIT); wheels(body, clock * 30f, 0f) }
        }
        // player
        val crashed = world.state == World.CRASHING || world.state == World.OVER
        // a hard hit throws the tail up and the car drops back on its wheels
        val hard = if (crashed) (world.crashSpeed / 45f).coerceIn(0f, 1f) else 0f
        val hopT = (world.crashTimer / 0.95f).coerceIn(0f, 1f); val hop = if (crashed) hard * sin(3.1416f * sqrt(hopT)) else 0f
        locate(world, world.s, world.x, 0.40f * hop)
        val dive = -0.21f * hop; val lean = 0.10f * hop
        if (shade) {
            val ghost = ghosting && world.invuln > 0f && world.state == World.RUNNING
            u4(U_MODE, if (ghost) 0.62f + 0.34f * sin(clock * 16f) else 1f, hard * ss(0f, 0.09f, world.crashTimer), if (mode == MIRROR) 1f else 0f, 0f)
            u4(U_TINT, 0.93f, 0.36f, 0.07f, EMIT)
        }
        place(carYaw(world) + (if (crashed) world.spin else 0f), -world.steer * 0.038f + 0.002f * sin(clock * 31f) * world.speedNorm() + lean, pitch + dive, 1f, 1f, 1f)
        part(Models.PLAYER, model)
        if (shade) { u4(U_TINT, 1f, 1f, 1f, 1.3f + 1.7f * env.lights + 5.5f * brakeGlow); part(Models.PLAYER_TAIL, model); u4(U_TINT, 1f, 1f, 1f, EMIT) }
        // wheels stay on the road while the body rolls and pitches
        if (shade) u4(U_MODE, 1f, 0f, if (mode == MIRROR) 1f else 0f, 0f)
        place(carYaw(world) + (if (crashed) world.spin else 0f), lean, dive, 1f, 1f, 1f)
        wheels(Models.PLAYER, -wheelSpin, world.steer * 0.26f)
    }

    /** Exaggerated for readability, but never more than a brisk lane change. */
    private fun carYaw(world: World): Float { val y = world.yaw * 1.4f; return y / sqrt(1f + y * y * 16f) }

    private fun phase(rate: Float) = (clock * rate) % 1f

    private fun bubble(world: World) {
        use(pBubble)
        gl.bindVertexArray(modelGpu.vao)
        gl.uniformMatrix4(cur.u[U_VP], 1, vp)
        val left = world.shieldTime
        val pop = if (left > 0f) 0f else (Cfg.TOSS_TIME - world.tossed.life) / 0.4f          // spent: it bursts outwards
        val a = if (left <= 0f) 2.2f * (1f - pop) * (1f - pop) else ss(0f, 0.25f, left) * ss(0f, 0.3f, Cfg.SHIELD_DURATION - left) * (if (left < 1.3f) 0.65f + 0.35f * sin(clock * 20f) else 1f)
        u4(U_TINT, 1f, 1f, 1f, a); u4(U_MODE, 1f, 0f, 0f, 0f)
        locate(world, world.s, world.x, 0.55f)
        val w = 1f + 1.5f * pop
        place(world.yaw, 0f, 0f, 1.45f * w, 1.18f * w, 2.65f * w)
        part(Models.BUBBLE, model)
    }

    // ------------------------------------------------------------------ sprites

    private fun contactShadows(world: World) {
        batch.sprite(Batch.BOX)
        val t = world.traffic
        for (i in 0 until t.count) {
            val o = t.get(i)
            if (!o.alive || o.kind == Kind.CONE) continue
            val ds = (o.s - world.s).toFloat()
            if (ds > 220f || ds < -keepBehind) continue
            locate(world, o.s, o.x, 0.018f)
            contact(o.halfW * 1.06f, o.halfL * 1.03f, if (Kind.isVehicle(o.kind)) 0.80f else 0.45f)
        }
        locate(world, world.s, world.x, 0.018f)
        contact(Cfg.PLAYER_HALF_W * 1.06f, Cfg.PLAYER_HALF_L * 1.02f, 0.82f, carYaw(world) + (if (world.state == World.CRASHING || world.state == World.OVER) world.spin else 0f))
    }

    private fun contact(hw: Float, hl: Float, a: Float, yaw: Float = 0f) {
        val c = cosH * cos(yaw) - sinH * sin(yaw); val s = sinH * cos(yaw) + cosH * sin(yaw)
        batch.color(0f, 0f, 0f, a * (1f - 0.35f * env.rain), 0f)
        batch.quad(ox, oy + 0.0008f * abs(oz), oz, c * hw, 0f, s * hw, s * hl, slope * hl, -c * hl)
    }

    private fun billboard(x: Float, y: Float, z: Float, rx: Float, ry: Float = rx) {
        batch.quad(x, y, z, basis[0] * rx, basis[1] * rx, basis[2] * rx, basis[3] * ry, basis[4] * ry, basis[5] * ry)
    }

    /** Light sprite at an offset from the last located object; far lights keep a minimum size and dim instead. */
    private fun glow(lat: Float, up: Float, fwd: Float, rad: Float, r: Float, g: Float, b: Float, a: Float) {
        if (a < 0.01f) return
        val x = ox + cosH * lat + sinH * fwd; val y = oy + up + slope * fwd; val z = oz + sinH * lat - cosH * fwd
        val l = sqrt(x * x + y * y + z * z); val k = 1f - 0.12f / l   // nudge towards the camera, off the bodywork
        batch.color(r, g, b, a)
        billboard(x * k, y * k, z * k, rad)
    }

    /** Headlamp flares of the last located vehicle, seen only from in front of it. */
    private fun headlamps(lat: Float, up: Float, fwd: Float, on: Float) {
        val ahead = -(ox * sinH - oz * cosH) - fwd; val side = -(ox * cosH + oz * sinH)
        if (ahead < 0.5f || on < 0.02f) return
        val face = ahead / sqrt(ahead * ahead + side * side + 0.1f); val a = on * face * face * 0.62f
        for (e in -1..1 step 2) { glow(e * lat, up, fwd, 0.30f + 0.012f * ahead, 0.92f, 0.96f, 1f, a); glow(e * lat, up, fwd, 1.1f + 0.02f * ahead, 0.55f, 0.72f, 1f, a * 0.22f) }
    }

    private fun glows(world: World) {
        batch.sprite(Batch.GLOW)
        val g = env.lights
        val blink = phase(1.5f).let { ss(0f, 0.08f, it) * ss(0.56f, 0.46f, it) }
        val t = world.traffic
        for (i in 0 until t.count) {
            val o = t.get(i)
            if (!o.alive) continue
            val ds = (o.s - world.s).toFloat()
            if (ds > 420f || ds < -keepBehind) continue
            locate(world, o.s, o.x, 0f)
            if (Kind.isVehicle(o.kind)) headlamps(if (o.kind == Kind.CAR) 0.62f else 0.85f, if (o.kind == Kind.CAR) 0.66f else 0.80f, o.halfL, g)
            if (ds < -8f) continue
            val fade = ss(420f, 340f, ds)
            if (Kind.isVehicle(o.kind)) {
                val body = bodyOf(o)
                val lx = when (body) { Models.TRUCK -> 0.96f; Models.VAN -> 0.90f; Models.SUV -> 0.78f; Models.HATCH -> 0.72f; else -> 0.68f }
                val ly = when (body) { Models.TRUCK -> 0.80f; Models.VAN -> 1.05f; Models.SUV -> 0.98f; Models.HATCH -> 0.88f; else -> 0.82f }
                val slow = o.speed < o.desired - 0.6f && !o.hazard
                if (o.hazard) { val a = (0.35f + 0.6f * g) * blink * fade; glow(-lx, ly, -o.halfL, 0.62f, 1f, 0.52f, 0.06f, a); glow(lx, ly, -o.halfL, 0.62f, 1f, 0.52f, 0.06f, a) }
                val a = ((if (slow) 0.55f else 0f) + 0.62f * g) * fade
                val rad = 0.42f + 0.10f * g + ds * 0.0016f
                glow(-lx, ly, -o.halfL, rad, 1f, 0.10f, 0.05f, a); glow(lx, ly, -o.halfL, rad, 1f, 0.10f, 0.05f, a)
            } else if (o.kind == Kind.BARRIER) {
                val on = if (phase(1.6f) < 0.5f) 1f else 0f
                glow(-1.12f, 1.17f, 0.06f, 0.5f, 1f, 0.60f, 0.08f, on * (0.30f + 0.5f * g) * fade); glow(1.12f, 1.17f, 0.06f, 0.5f, 1f, 0.60f, 0.08f, on * (0.30f + 0.5f * g) * fade)
            } else if (o.kind == Kind.SIGN) glow(0f, 2.1f, -0.1f, 1.7f, 1f, 0.58f, 0.10f, (if (phase(1.4f) < 0.62f) 1f else 0f) * (0.16f + 0.30f * g) * fade)
        }
        for (p in world.pickups) {
            if (!p.active) continue
            val ds = (p.s - world.s).toFloat()
            if (ds > 260f || ds < -3f) continue
            locate(world, p.s, p.x, 0f)
            val fade = ss(260f, 200f, ds)
            if (p.kind == Pickup.COIN) {
                batch.sprite(Batch.GLOW); glow(0f, 1.0f, 0f, 0.95f, 1f, 0.72f, 0.20f, (0.10f + 0.16f * g) * fade)
                val tw = sin(clock * 2.7f + (p.s * 0.12).toFloat() + 0.6f)
                if (tw > 0.90f) { batch.sprite(Batch.SPARKLE); glow(0.22f, 1.24f, 0f, 0.42f, 1f, 0.95f, 0.75f, (tw - 0.90f) * 10f * fade * 0.8f); batch.sprite(Batch.GLOW) }
            } else { glow(0f, 1.2f, 0f, 1.9f, 0.20f, 0.58f, 1f, 0.42f * fade) }
        }
        // street lamps
        val on = maxOf(env.night, ss(0.55f, 1f, env.dusk) * 0.5f)
        if (on > 0.02f) for (c in chunks) {
            if (!live(c) || c.lampCount == 0) continue
            val x = (c.originX - camX).toFloat() + c.lamps[0]; val y = (c.lamps[1] - camY).toFloat(); val z = (c.originZ - camZ).toFloat() + c.lamps[2]
            val d = sqrt(x * x + y * y + z * z)
            if (d > 700f) continue
            batch.color(1f, 0.74f, 0.42f, 0.62f * on); billboard(x, y, z, 1.25f + d * 0.004f)
            if (d < 90f) { batch.color(1f, 0.74f, 0.42f, 0.05f * on); billboard(x, y - 1.8f, z, 5.2f) }
        }
        // player: tail bar, headlamp spill, nitro
        locate(world, world.s, world.x, 0f)
        val yaw = carYaw(world) + (if (world.state == World.CRASHING || world.state == World.OVER) world.spin else 0f)
        val s = sin(yaw); val c = cos(yaw); val sh = sinH * c + cosH * s; cosH = cosH * c - sinH * s; sinH = sh
        val tl = 0.14f * g + 0.62f * brakeGlow
        glow(-0.62f, 0.73f, -2.02f, 0.62f, 1f, 0.09f, 0.05f, tl); glow(0.62f, 0.73f, -2.02f, 0.62f, 1f, 0.09f, 0.05f, tl)
        headlamps(0.60f, 0.545f, 1.96f, maxOf(g, 0.30f))
        if (boost > 0.03f && world.state == World.RUNNING) {
            for (e in -1..1 step 2) {
                val fl = 0.86f + 0.09f * sin(clock * 61f + e) + 0.05f * sin(clock * 97f)
                for (q in 0..7) {
                    val t = q / 7f; val back = -2.10f - t * 1.05f * fl * boost
                    val rad = (0.20f + 0.07f * sin(3.1f * t)) * (1f - 0.62f * t) * boost
                    glow(e * 0.52f, 0.335f, back, rad * 1.9f, 0.10f + 0.10f * (1f - t), 0.36f, 1f, 0.55f * (1f - 0.6f * t) * boost)
                    if (t < 0.6f) glow(e * 0.52f, 0.335f, back, rad * 0.85f, 0.75f, 0.90f, 1f, 0.8f * (1f - t * 1.4f) * boost)
                }
                glow(e * 0.52f, 0.335f, -2.25f, 1.0f * fl, 0.12f, 0.36f, 1f, 0.38f * boost)
            }
        }
    }

    /** Wheel spray behind everything that moves on a wet road: stateless puffs, a pure function of time. */
    private fun spray(world: World) {
        val k = ss(0.15f, 0.8f, env.rain)
        if (k <= 0f) return
        val t = world.traffic
        for (i in 0 until t.count) {
            val o = t.get(i)
            if (!o.alive || !Kind.isVehicle(o.kind) || o.speed < 6f) continue
            val ds = (o.s - world.s).toFloat()
            if (ds > 170f || ds < -10f) continue
            plume(world, o.s - o.halfL, o.x, o.speed, o.halfW, k * ss(170f, 110f, ds), o.id)
        }
        if (world.state == World.RUNNING || world.state == World.ATTRACT) plume(world, world.s - 1.9, world.x, world.speed, 0.92f, k * 0.62f, 3)
    }

    private fun plume(world: World, s: Double, x: Float, speed: Float, hw: Float, k: Float, id: Int) {
        val big = if (hw > 1.1f) 1.6f else 1f
        for (q in 0 until 9) {
            val ph = q / 9f + id * 0.37f; val age = (clock * 2.1f + ph) % 1f
            val seed = floor(clock * 2.1f + ph).toInt() * 31 + q * 7 + id
            val side = if (q % 2 == 0) -1f else 1f
            val rnd = ((seed * 1103515245 + 12345) ushr 16 and 255) / 255f
            locate(world, s - age * (1.5 + speed * 0.13), x + side * (hw * 0.72f + age * 0.35f), 0.16f + age * (0.55f + 0.5f * rnd) * big)
            batch.sprite(if (rnd < 0.5f) Batch.SMOKE_A else Batch.SMOKE_B)
            val a = 0.26f * k * ss(0f, 0.12f, age) * (1f - age) * (1f - age * 0.4f)
            batch.color(0.70f, 0.75f, 0.80f, a, 0f)
            val r = (0.35f + 1.05f * age) * big; val an = rnd * 6.28f; val c = cos(an) * r; val sn = sin(an) * r
            batch.quad(ox, oy, oz, basis[0] * c + basis[3] * sn, basis[1] * c + basis[4] * sn, basis[2] * c + basis[5] * sn, basis[3] * c - basis[0] * sn, basis[4] * c - basis[1] * sn, basis[5] * c - basis[2] * sn)
        }
    }

    private fun particles(world: World) {
        val p = world.particles
        val lit = 0.25f + 0.75f * (1f - env.night) * (1f - 0.25f * env.rain)
        for (i in 0 until p.limit) {
            if (p.life[i] <= 0f) continue
            val k = p.life[i] / p.maxLife[i]
            if (p.additive[i]) {
                // spark: a hot streak along its motion
                locate(world, p.s[i], p.x[i], p.y[i])
                val dt = 0.020f
                val fwd = (p.vs[i] - world.speed * 0.85f) * dt; val la = p.vx[i] * dt; val up = p.vy[i] * dt
                val dx = sinH * fwd + cosH * la; val dy = up; val dz = -cosH * fwd + sinH * la
                val l = sqrt(dx * dx + dy * dy + dz * dz) + 1e-4f
                val len = maxOf(l, p.size[i] * 0.22f) / l
                // width axis: perpendicular to motion and view
                var wx = dy * oz - dz * oy; var wy = dz * ox - dx * oz; var wz = dx * oy - dy * ox
                val wl = p.size[i] * 0.16f / (sqrt(wx * wx + wy * wy + wz * wz) + 1e-5f); wx *= wl; wy *= wl; wz *= wl
                batch.sprite(Batch.STREAK); batch.color(p.r[i], p.g[i], p.b[i], minOf(1f, k * 1.6f)); batch.quad(ox, oy, oz, wx * 2.4f, wy * 2.4f, wz * 2.4f, dx * len, dy * len, dz * len)
                batch.sprite(Batch.GLOW); batch.color(p.r[i], p.g[i], p.b[i], 0.35f * k); billboard(ox, oy, oz, p.size[i] * 0.8f)
            } else {
                locate(world, p.s[i], p.x[i], p.y[i])
                val dark = p.r[i] < 0.3f
                if (dark) { batch.sprite(Batch.DISC); batch.color(p.r[i] * lit, p.g[i] * lit, p.b[i] * lit, minOf(1f, k * 3f), 0f); val r = p.size[i] * 0.30f; val a = clock * 11f + i; val c = cos(a) * r; val s = sin(a) * r
                    batch.quad(ox, oy, oz, basis[0] * c, basis[1] * c, basis[2] * c, basis[3] * r * 0.5f + basis[0] * s, basis[4] * r * 0.5f, basis[5] * r * 0.5f + basis[2] * s) }
                else {
                    batch.sprite(if (i % 2 == 0) Batch.SMOKE_A else Batch.SMOKE_B)
                    batch.color(p.r[i] * lit, p.g[i] * lit, p.b[i] * lit, 0.42f * k * ss(1f, 0.85f, k), 0f)
                    billboard(ox, oy + 0.1f, oz, p.size[i] * (2.6f - 1.6f * k))
                }
            }
        }
        // rain drops bursting on the tarmac
        if (env.rain > 0.1f) {
            batch.sprite(Batch.RING)
            for (q in 0 until 46) {
                val t = clock * 3.4f + q * 0.217f; val age = t % 1f; val seed = floor(t).toInt() * 97 + q * 13
                val a = ((seed * 1103515245 + 12345) ushr 12 and 1023) / 1023f; val b = ((seed * 69069 + 7) ushr 10 and 1023) / 1023f
                locate(world, world.s - 3.0 + a * 24.0, -5.4f + b * 10.8f, 0.02f)
                val r = 0.03f + 0.12f * age
                batch.color(0.8f, 0.86f, 0.92f, 0.34f * (1f - age) * env.rain); batch.quad(ox, oy, oz, cosH * r, 0f, sinH * r, sinH * r, slope * r, -cosH * r)
            }
        }
    }

    private fun rain(world: World, dt: Float) {
        val n = minOf(MAX_RAIN, (quality.rainDrops * env.rain).toInt())
        val vz = world.speed * 0.85f
        batch.sprite(Batch.STREAK)
        for (i in 0 until n) {
            rainY[i] -= 11f * dt; rainZ[i] += vz * dt; rainX[i] += 0.9f * dt
            if (rainY[i] < -5f) rainY[i] += 12f
            if (rainX[i] > 12f) rainX[i] -= 24f
            if (rainZ[i] > -0.8f) { rainZ[i] -= 25f; rainX[i] = fx.range(-12f, 12f); rainY[i] = fx.range(-5f, 7f) }
            val x = rainX[i]; val y = rainY[i]; val z = rainZ[i]
            val k = 0.016f
            val wd = 0.010f + 0.0007f * -z
            batch.color(0.78f, 0.84f, 0.92f, 0.23f * env.rain * ss(-0.8f, -3f, z))
            batch.quad(x, y, z, wd, 0f, 0f, 0.9f * k, -11f * k, vz * k)
        }
    }

    // ------------------------------------------------------------------ post

    private fun full(tex: Int, unit: Int = 7) { gl.activeTexture(unit); gl.bindTexture(tex); gl.activeTexture(7) }
    private fun tri() { gl.bindVertexArray(quadVao); gl.drawArrays(0, 3); drawCalls++ }

    private fun post(world: World) {
        gl.disable(Gl.DEPTH_TEST)
        if (samples >= 2) {
            gl.bindFramebuffer(Gl.READ_FRAMEBUFFER, msFbo); gl.bindFramebuffer(Gl.DRAW_FRAMEBUFFER, sceneFbo)
            gl.resolve(w, h); gl.invalidateDepth(Gl.READ_FRAMEBUFFER)
        }
        val sx = w.toFloat() / fullW; val sy = h.toFloat() / fullH
        // bloom: bright pass, down the chain, tent-filtered back up
        use(pBright); gl.bindFramebuffer(Gl.FRAMEBUFFER, bloomFbo[0]); gl.viewport(0, 0, bloomW[0], bloomH[0]); full(sceneTex)
        u4(U_A, 1f / fullW, 1f / fullH, sx * 0.999f, sy * 0.999f); tri()
        use(pDown)
        for (i in 1 until BLOOM) { gl.bindFramebuffer(Gl.FRAMEBUFFER, bloomFbo[i]); gl.viewport(0, 0, bloomW[i], bloomH[i]); full(bloomTex[i - 1]); u4(U_A, 1f / bloomW[i - 1], 1f / bloomH[i - 1], 0f, 0f); tri() }
        use(pUp); gl.enable(Gl.BLEND); gl.blendFunc(Gl.ONE, Gl.ONE, Gl.ONE, Gl.ONE)
        for (i in BLOOM - 1 downTo 1) { gl.bindFramebuffer(Gl.FRAMEBUFFER, bloomFbo[i - 1]); gl.viewport(0, 0, bloomW[i - 1], bloomH[i - 1]); full(bloomTex[i]); u4(U_A, 1f / bloomW[i], 1f / bloomH[i], 0.82f, 0f); tri() }
        gl.disable(Gl.BLEND)

        gl.bindFramebuffer(Gl.FRAMEBUFFER, 0); gl.viewport(0, 0, outW, outH)
        use(pFinal); full(sceneTex); full(bloomTex[0], 8)
        val run = world.state == World.RUNNING
        val blur = if (run) speedBlur * (0.028f * ss(0.25f, 1f, world.speedNorm()) + 0.050f * boost) else 0f
        u4(U_A, sx, sy, blur, outW.toFloat() / outH)
        u4(U_B, env.lift[0], env.lift[1], env.lift[2], env.sat); u4(U_C, env.gain[0], env.gain[1], env.gain[2], env.contrast)
        // sun on screen for the shafts
        val o = env.orb
        val z = o[0] * basis[6] + o[1] * basis[7] + o[2] * basis[8]
        var px = 0.5f; var py = 0.5f; var sh = 0f
        if (z > 0.05f) {
            px = (o[0] * basis[0] + o[1] * basis[1] + o[2] * basis[2]) / (z * tanX); py = (o[0] * basis[3] + o[1] * basis[4] + o[2] * basis[5]) / (z * tanY)
            sh = env.shafts * ss(1.7f, 0.9f, maxOf(abs(px), abs(py))); px = px * 0.5f + 0.5f; py = py * 0.5f + 0.5f
        }
        val crash = world.state == World.CRASHING || world.state == World.OVER
        u4(U_D, px, py, sh, if (world.state == World.CRASHING) 0.60f * ss(0.07f, 0f, world.crashTimer) else 0f)
        u4(U_E, 1f, if (crash) 0.45f * ss(0.1f, 0.9f, world.crashTimer) else 0f, (frame % 64).toFloat() * 5.588f, env.bloom)
        tri()
    }

    companion object {
        const val MAX_CHUNKS = 26
        const val MAX_FAR = 18
        private const val BLOOM = 5
        private const val MAX_RAIN = 320
        private const val SWAY = 0.22f
        private const val EMIT = 3.2f
        private const val NONE = 0; private const val SHADOW = 1; private const val MIRROR = 2

        private val SAMPLERS = arrayOf("uNoise", "uDecal", "uRoadTex", "uGround", "uWater", "uRefl", "uShadow", "uTex", "uBloom", "uMount")
        private val UNIFORMS = arrayOf("uF", "uVP", "uModel", "uTint", "uMode", "uShadowM", "uOrigin", "uGrass", "uCut", "uRay", "uA", "uB", "uC", "uD", "uE")
        private const val U_F = 0; private const val U_VP = 1; private const val U_MODEL = 2; private const val U_TINT = 3; private const val U_MODE = 4; private const val U_SHADOWM = 5
        private const val U_ORIGIN = 6; private const val U_GRASS = 7; private const val U_CUT = 8; private const val U_RAY = 9
        private const val U_A = 10; private const val U_B = 11; private const val U_C = 12; private const val U_D = 13; private const val U_E = 14
    }
}
