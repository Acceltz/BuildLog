package co.buildlog.app.sketch.three

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLES30 as G
import android.opengl.GLSurfaceView
import co.buildlog.app.sketch.landxml.LandContours
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10

/** Lo que se dibuja en un cuadro: la cámara, qué capas se ven y cómo; [full]: la caja de lo que está prendido; [glass]: las superficies dejan ver lo que va por debajo (tuberías). */
class Frame3(val cam: Camera3, val on: BooleanArray, val ramp: Boolean, val curves: Double, val dark: Boolean, val back: Int, val density: Float, val full: Box3, val glass: Boolean = false)

/**
 * Dibuja una [Scene3] con OpenGL ES 3 (0.26.0). Corre en el hilo de dibujo de [GLSurfaceView]: la pantalla solo le deja el cuadro que
 * quiere en [frame]. Si Android suelta la tarjeta gráfica (al salir de la app), se vuelve a subir todo solo.
 */
class Gl3(private val scene: Scene3, private val onError: (String) -> Unit) : GLSurfaceView.Renderer {
    @Volatile var frame: Frame3? = null

    private class Prog(val id: Int) { private val at = HashMap<String, Int>(); fun u(n: String) = at.getOrPut(n) { G.glGetUniformLocation(id, n) } }
    private var tris: Prog? = null; private var lines: Prog? = null; private var points: Prog? = null
    private val vbo = IntArray(scene.parts.size); private val ibo = IntArray(scene.parts.size); private val vao = IntArray(scene.parts.size)
    private var ready = false
    private var w = 1; private var h = 1
    private val ramp = FloatArray(30) { val c = LandContours.RAMP[it / 3]; ((c shr (16 - 8 * (it % 3))) and 255) / 255f }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        ready = false
        try {
            tris = program(Shaders3.TRIS_V, Shaders3.TRIS_F); lines = program(Shaders3.LINES_V, Shaders3.LINES_F); points = program(Shaders3.POINTS_V, Shaders3.POINTS_F)
            while (G.glGetError() != G.GL_NO_ERROR) Unit
            upload()
            ready = true
        } catch (e: Exception) { onError("Este teléfono no pudo mostrar el plano en 3D.") }
        catch (e: OutOfMemoryError) { onError("El plano en 3D no cupo en la memoria de este teléfono.") }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { w = width; h = height; G.glViewport(0, 0, width, height) }

    private fun upload() {
        val n = scene.parts.size
        if (n == 0) return
        G.glGenVertexArrays(n, vao, 0); G.glGenBuffers(n, vbo, 0); G.glGenBuffers(n, ibo, 0)
        // Por trozos de 1 MB: subir una superficie grande no pide otra copia entera en memoria.
        val buf = ByteBuffer.allocateDirect(1 shl 20).order(ByteOrder.nativeOrder())
        for ((k, p) in scene.parts.withIndex()) {
            G.glBindVertexArray(vao[k])
            G.glBindBuffer(G.GL_ARRAY_BUFFER, vbo[k])
            G.glBufferData(G.GL_ARRAY_BUFFER, 4 * p.v.size, null, G.GL_STATIC_DRAW)
            var i = 0
            while (i < p.v.size) {
                val c = minOf(buf.capacity() / 4, p.v.size - i)
                buf.clear(); buf.asFloatBuffer().put(p.v, i, c)
                G.glBufferSubData(G.GL_ARRAY_BUFFER, 4 * i, 4 * c, buf); i += c
            }
            G.glEnableVertexAttribArray(0)
            G.glVertexAttribPointer(0, 4, G.GL_FLOAT, false, 16, 0)
            if (p.kind == Kind3.LINES) {
                // Un tramo = un vértice y el que sigue.
                G.glEnableVertexAttribArray(1)
                G.glVertexAttribPointer(1, 4, G.GL_FLOAT, false, 16, 16)
                G.glVertexAttribDivisor(0, 1); G.glVertexAttribDivisor(1, 1)
            }
            p.idx?.let { x ->
                G.glBindBuffer(G.GL_ELEMENT_ARRAY_BUFFER, ibo[k])
                G.glBufferData(G.GL_ELEMENT_ARRAY_BUFFER, 4 * x.size, null, G.GL_STATIC_DRAW)
                var j = 0
                while (j < x.size) {
                    val c = minOf(buf.capacity() / 4, x.size - j)
                    buf.clear(); buf.asIntBuffer().put(x, j, c)
                    G.glBufferSubData(G.GL_ELEMENT_ARRAY_BUFFER, 4 * j, 4 * c, buf); j += c
                }
            }
            G.glBindVertexArray(0)
            if (G.glGetError() == G.GL_OUT_OF_MEMORY) throw OutOfMemoryError("GL")
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        val f = frame
        val back = f?.back ?: 0
        G.glClearColor(((back shr 16) and 255) / 255f, ((back shr 8) and 255) / 255f, (back and 255) / 255f, 1f)
        G.glClear(G.GL_COLOR_BUFFER_BIT or G.GL_DEPTH_BUFFER_BIT)
        if (f == null || !ready || scene.isEmpty) return
        G.glEnable(G.GL_DEPTH_TEST); G.glDepthFunc(G.GL_LEQUAL); G.glDisable(G.GL_CULL_FACE)
        // El tamaño del cuadro es el de la superficie: al girar el teléfono, la cámara puede llegar un cuadro después.
        val c = f.cam.size(w, h); val m = c.matrix(f.full)
        // Con el terreno transparente, las superficies van al final, encima de lo demás.
        val passes = if (f.glass) listOf(Kind3.TRIS to false, Kind3.LINES to null, Kind3.POINTS to null, Kind3.TRIS to true) else Kind3.entries.map { it to null }
        for ((kind, surf) in passes) {
            val glass = surf == true
            val p = (when (kind) { Kind3.TRIS -> tris; Kind3.LINES -> lines; Kind3.POINTS -> points }) ?: continue
            G.glUseProgram(p.id)
            G.glUniformMatrix4fv(p.u("uMvp"), 1, false, m, 0)
            G.glUniform3f(p.u("uT"), c.tx.toFloat(), c.ty.toFloat(), c.tz.toFloat())
            G.glUniform1f(p.u("uEx"), c.ex.toFloat())
            if (kind == Kind3.TRIS) {
                G.glUniform3fv(p.u("uRamp"), 10, ramp, 0)
                G.glUniform2f(p.u("uRange"), scene.zMin, scene.zMax)
                G.glUniform1f(p.u("uBase"), base(scene.oz, f.curves)); G.glUniform1f(p.u("uAlpha"), if (glass) GLASS else 1f)
            } else {
                G.glUniform1f(p.u("uPull"), c.pull(f.full)); G.glUniform1f(p.u("uDark"), if (f.dark) 1f else 0f)
                if (kind == Kind3.LINES) { G.glUniform2f(p.u("uView"), w.toFloat(), h.toFloat()); G.glUniform1f(p.u("uNear"), (c.dist * 0.01).toFloat()) }
            }
            for ((k, q) in scene.parts.withIndex()) {
                if (q.kind != kind || f.on.getOrNull(q.layer) != true || surf != null && q.ramp != surf) continue
                G.glBindVertexArray(vao[k])
                when (kind) {
                    Kind3.TRIS -> {
                        G.glUniform1f(p.u("uRampOn"), if (f.ramp && q.ramp) 1f else 0f)
                        G.glUniform1f(p.u("uStep"), if (q.ramp) f.curves.toFloat() else 0f)
                        fun draw() = if (q.idx != null) G.glDrawElements(G.GL_TRIANGLES, q.idx.size, G.GL_UNSIGNED_INT, 0) else G.glDrawArrays(G.GL_TRIANGLES, 0, q.vertices)
                        if (glass) {
                            // Primero solo la profundidad: de cada superficie se ve una capa y no todas sus caras de atrás sumadas.
                            G.glColorMask(false, false, false, false); draw(); G.glColorMask(true, true, true, true)
                            G.glEnable(G.GL_BLEND); G.glBlendFunc(G.GL_SRC_ALPHA, G.GL_ONE_MINUS_SRC_ALPHA); draw(); G.glDisable(G.GL_BLEND)
                        } else draw()
                    }
                    // El eje (la línea gruesa) va casi pegado al corredor: se adelanta un poco más.
                    Kind3.LINES -> { G.glUniform1f(p.u("uPull"), c.pull(f.full) * if (q.width >= 3f) 4 else 1); G.glUniform1f(p.u("uWidth"), q.width * f.density); if (q.vertices > 1) G.glDrawArraysInstanced(G.GL_TRIANGLE_STRIP, 0, 4, q.vertices - 1) }
                    Kind3.POINTS -> { G.glUniform1f(p.u("uWidth"), q.width * f.density); G.glDrawArrays(G.GL_POINTS, 0, q.vertices) }
                }
            }
        }
        G.glBindVertexArray(0)
    }

    private fun program(v: String, f: String): Prog {
        fun shader(type: Int, src: String): Int {
            val s = G.glCreateShader(type); G.glShaderSource(s, src); G.glCompileShader(s)
            val ok = IntArray(1); G.glGetShaderiv(s, G.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: " + G.glGetShaderInfoLog(s) }
            return s
        }
        val p = G.glCreateProgram()
        G.glAttachShader(p, shader(G.GL_VERTEX_SHADER, v)); G.glAttachShader(p, shader(G.GL_FRAGMENT_SHADER, f)); G.glLinkProgram(p)
        val ok = IntArray(1); G.glGetProgramiv(p, G.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "programa: " + G.glGetProgramInfoLog(p) }
        return Prog(p)
    }

    companion object {
        const val GLASS = 0.4f
        /** Lo que se le suma a la altura relativa para que las curvas caigan en cotas redondas (sin mandar la cota entera, que no cabe exacta). */
        fun base(oz: Double, step: Double): Float { if (!(step > 0)) return 0f; val m = step * LandContours.MASTER_EVERY; return (oz - Math.floor(oz / m) * m).toFloat() }
    }
}

/** La vista de Android que dibuja la escena; solo dibuja cuando algo cambia (no gasta batería quieta). */
@SuppressLint("ViewConstructor")
class Gl3View(c: Context, scene: Scene3, onError: (String) -> Unit) : GLSurfaceView(c) {
    private val gl = Gl3(scene) { m -> post { onError(m) } }
    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(Chooser)
        preserveEGLContextOnPause = true
        setRenderer(gl)
        renderMode = RENDERMODE_WHEN_DIRTY
    }
    fun show(f: Frame3) { gl.frame = f; requestRender() }

    /** Bordes suaves y profundidad de 24 bits si el teléfono los tiene; si no, lo mejor que haya. */
    private object Chooser : EGLConfigChooser {
        private const val ES3 = 0x40
        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig = find(egl, display) ?: throw IllegalArgumentException("Sin OpenGL ES 3")
        fun find(egl: EGL10, display: EGLDisplay): EGLConfig? {
            for (samples in intArrayOf(4, 0)) for (depth in intArrayOf(24, 16)) {
                val want = intArrayOf(EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_DEPTH_SIZE, depth,
                    EGL10.EGL_RENDERABLE_TYPE, ES3, EGL10.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL10.EGL_SAMPLES, samples, EGL10.EGL_NONE)
                val n = IntArray(1); val out = arrayOfNulls<EGLConfig>(1)
                if (egl.eglChooseConfig(display, want, out, 1, n) && n[0] > 0) out[0]?.let { return it }
            }
            return null
        }
    }

    companion object {
        /** Si el teléfono tiene OpenGL ES 3 (sin él, abrir la vista cerraría la app). */
        fun works(c: Context): Boolean {
            if ((c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).deviceConfigurationInfo.reqGlEsVersion < 0x30000) return false
            // La misma búsqueda que hará la vista: si no encuentra, falla en su hilo y cierra la app. La pantalla gráfica no se
            // suelta aquí: es la misma de toda la app (también la usa el mapa).
            return runCatching {
                val egl = javax.microedition.khronos.egl.EGLContext.getEGL() as EGL10
                val d = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)
                egl.eglInitialize(d, IntArray(2)) && Chooser.find(egl, d) != null
            }.getOrDefault(false)
        }
    }
}
