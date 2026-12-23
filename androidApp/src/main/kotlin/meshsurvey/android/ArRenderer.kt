package meshsurvey.android

import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import com.google.ar.core.Anchor
import com.google.ar.core.Camera
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.LightEstimate
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import meshsurvey.core.hardware.ArMesh
import meshsurvey.core.hardware.ArPose
import meshsurvey.core.hardware.Mat4
import meshsurvey.core.hardware.Orbit
import meshsurvey.core.hardware.rgbaBottomUpToArgb
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sqrt

/**
 * Draws the build either over the camera picture with ARCore (AR mode) or on a plain background with a circling camera
 * (3D view). Every ARCore call happens on the GL thread: the screen hands gestures and buttons over with queueEvent.
 * Nothing here writes to a radio or reaches the network.
 */
class ArRenderer(private val mesh: ArMesh, private val report: (ArStatus) -> Unit) : GLSurfaceView.Renderer {
    /** What the screen shows above the picture. Sent from the GL thread; the screen moves it onto the main thread. */
    data class ArStatus(val message: String, val placed: Boolean, val surface: String, val distanceM: Float?, val pose: ArPose, val ar: Boolean)

    @Volatile var session: Session? = null
    @Volatile var arMode = false
    var pose = ArPose(); private set
    var orbit = Orbit.fitting(mesh); private set

    private var anchor: Anchor? = null
    private var dragPose: FloatArray? = null
    private var surfaceName = ""
    private var width = 1; private var height = 1
    private var displayRotation = 0
    private var geometryDirty = true
    private var cameraTexture = 0
    private var textureSet = false
    private var lastStatus: ArStatus? = null
    private var lastDistance: Float? = null
    private var pendingCapture: ((IntArray, Int, Int) -> Unit)? = null

    // GL programs and buffers
    private var bgProgram = 0; private var meshProgram = 0; private var flatProgram = 0
    private val vbos = IntArray(mesh.batches.size)
    private val quadNdc = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val quadUv = floatBuffer(FloatArray(8))
    private val shadow: FloatBuffer = run {
        val pad = 0.08f * maxOf(mesh.sizeX, mesh.sizeZ, 0.01f)
        val x0 = mesh.min[0] - pad; val x1 = mesh.max[0] + pad; val z0 = mesh.min[2] - pad; val z1 = mesh.max[2] + pad; val y = 0.0005f
        floatBuffer(floatArrayOf(x0, y, z0, x1, y, z0, x0, y, z1, x1, y, z1))
    }

    fun setDisplay(rotation: Int) { displayRotation = rotation; geometryDirty = true }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.86f, 0.88f, 0.90f, 1f)
        val tex = IntArray(1); GLES20.glGenTextures(1, tex, 0); cameraTexture = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        textureSet = false
        bgProgram = program(BG_VERTEX, BG_FRAGMENT)
        meshProgram = program(MESH_VERTEX, MESH_FRAGMENT)
        flatProgram = program(FLAT_VERTEX, FLAT_FRAGMENT)
        GLES20.glGenBuffers(vbos.size, vbos, 0)
        mesh.batches.forEachIndexed { i, b ->
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbos[i])
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, b.data.size * 4, floatBuffer(b.data), GLES20.GL_STATIC_DRAW)
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = maxOf(1, w); height = maxOf(1, h)
        GLES20.glViewport(0, 0, width, height)
        geometryDirty = true
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val s = session
        if (arMode && s != null) drawAr(s) else drawViewer()
        pendingCapture?.let { done ->
            pendingCapture = null
            val buf = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            val bytes = ByteArray(width * height * 4); buf.position(0); buf.get(bytes)
            done(rgbaBottomUpToArgb(bytes, width, height), width, height)
        }
    }

    private fun drawViewer() {
        GLES20.glClearColor(0.86f, 0.88f, 0.90f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val proj = Mat4.perspective(45f, width.toFloat() / height, 0.01f, 100f)
        val view = orbit.view(mesh)
        val model = pose.modelMatrix(Mat4.identity())
        drawShadow(proj, view, model, 0.22f)
        drawMesh(proj, view, model, 1f)
        status("3D view: drag to look around, pinch to zoom. ${mesh.sizeText()}.", placed = true, distance = null)
    }

    private fun drawAr(s: Session) {
        if (!textureSet) { s.setCameraTextureName(cameraTexture); textureSet = true }
        if (geometryDirty) { s.setDisplayGeometry(displayRotation, width, height); geometryDirty = false }
        val frame: Frame = try { s.update() } catch (e: Exception) {
            status("The camera stopped: ${e.message ?: e.javaClass.simpleName}. Go back and open AR again.", placed = anchor != null, distance = null)
            return
        }
        lastFrameForHits = frame
        if (frame.hasDisplayGeometryChanged()) {
            quadNdc.position(0); quadUv.position(0)
            frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quadNdc, Coordinates2d.TEXTURE_NORMALIZED, quadUv)
        }
        if (frame.timestamp != 0L) drawBackground()
        val camera = frame.camera
        if (camera.trackingState != TrackingState.TRACKING) {
            status(trackingHelp(camera), placed = anchor != null, distance = null)
            return
        }
        val proj = FloatArray(16); camera.getProjectionMatrix(proj, 0, 0.02f, 100f)
        val view = FloatArray(16); camera.getViewMatrix(view, 0)
        drawPlanes(s, proj, view)
        val surface = dragPose ?: anchor?.takeIf { it.trackingState == TrackingState.TRACKING }?.let { a -> FloatArray(16).also { a.pose.toMatrix(it, 0) } }
        if (surface == null) {
            val found = s.getAllTrackables(Plane::class.java).any { it.trackingState == TrackingState.TRACKING && it.subsumedBy == null }
            status(if (anchor != null) "Lost the spot. Point the phone back at it, or tap a surface to place the build again."
                else if (found) "Tap a surface to place the build at real size (${mesh.sizeText()})."
                else "Move the phone slowly over a floor, table or wall until dots appear.", placed = false, distance = null)
            return
        }
        val model = pose.modelMatrix(surface)
        val gain = lightGain(frame.lightEstimate)
        drawShadow(proj, view, model, 0.30f)
        drawMesh(proj, view, model, gain)
        val cam = camera.pose
        val dx = cam.tx() - surface[12]; val dy = cam.ty() - surface[13]; val dz = cam.tz() - surface[14]
        lastDistance = sqrt(dx * dx + dy * dy + dz * dz)
        status("Placed on the $surfaceName. Drag to move, twist with two fingers to turn.", placed = true, distance = lastDistance)
    }

    private fun trackingHelp(camera: Camera): String = when (camera.trackingFailureReason) {
        TrackingFailureReason.INSUFFICIENT_LIGHT -> "Too dark to track. Turn on a light or move somewhere brighter."
        TrackingFailureReason.EXCESSIVE_MOTION -> "Moving too fast. Move the phone slowly."
        TrackingFailureReason.INSUFFICIENT_FEATURES -> "Point the camera at a surface with some pattern or texture."
        TrackingFailureReason.CAMERA_UNAVAILABLE -> "Another app is using the camera."
        else -> "Getting ready. Move the phone slowly to look around."
    }

    private fun lightGain(e: LightEstimate): Float =
        if (e.state == LightEstimate.State.VALID) (e.pixelIntensity * 1.8f).coerceIn(0.6f, 1.35f) else 1f

    // ---- Called on the GL thread through queueEvent ----

    /** A tap: places the build, or moves it to the tapped spot. Returns nothing; the status says what happened. */
    fun tap(x: Float, y: Float) {
        val hit = hitSurface(x, y) ?: return
        anchor?.detach()
        anchor = runCatching { hit.first.createAnchor() }.getOrNull()
        surfaceName = hit.second
        dragPose = null
    }

    fun drag(x: Float, y: Float) {
        if (anchor == null && dragPose == null) return
        val hit = hitSurface(x, y) ?: return
        dragPose = FloatArray(16).also { hit.first.hitPose.toMatrix(it, 0) }
        surfaceName = hit.second
    }

    fun dragEnd(x: Float, y: Float) {
        if (dragPose == null) return
        val hit = hitSurface(x, y)
        if (hit != null) { anchor?.detach(); anchor = runCatching { hit.first.createAnchor() }.getOrNull(); surfaceName = hit.second }
        dragPose = null
    }

    fun turn(byDeg: Float) { pose = pose.turned(byDeg) }
    fun pinch(ratio: Float) { if (arMode) pose = pose.pinched(ratio) else orbit = orbit.zoomed(ratio) }
    fun look(dx: Float, dy: Float) { orbit = orbit.dragged(dx, dy) }
    fun setRealSize(on: Boolean) { pose = pose.withRealSize(on) }
    fun clearPlacement() { anchor?.detach(); anchor = null; dragPose = null }
    /** Called when the AR session is dropped (3D view chosen, or the screen closes): its anchors and frames go with it. */
    fun forgetSession() { anchor = null; dragPose = null; lastFrameForHits = null; textureSet = false; geometryDirty = true }
    fun capture(done: (IntArray, Int, Int) -> Unit) { pendingCapture = done }
    fun placedSurface(): String = if (arMode) surfaceName else "3D view"
    fun distance(): Float? = if (arMode) lastDistance else null

    private var lastFrameForHits: Frame? = null

    private fun hitSurface(x: Float, y: Float): Pair<com.google.ar.core.HitResult, String>? {
        val s = session ?: return null
        if (!arMode || s !== session) return null
        // The frame from the last draw stays valid until the next update(), and taps run on this thread between draws.
        val frame = lastFrameForHits ?: return null
        if (frame.camera.trackingState != TrackingState.TRACKING) return null
        for (hit in frame.hitTest(x, y)) {
            val plane = hit.trackable as? Plane ?: continue
            if (!plane.isPoseInPolygon(hit.hitPose) || plane.subsumedBy != null) continue
            when (plane.type) {
                Plane.Type.HORIZONTAL_UPWARD_FACING -> return hit to "floor or table"
                Plane.Type.VERTICAL -> return hit to "wall"
                else -> continue
            }
        }
        return null
    }

    // ---- Drawing ----

    private fun drawBackground() {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(false)
        GLES20.glUseProgram(bgProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(bgProgram, "u_Tex"), 0)
        val aPos = GLES20.glGetAttribLocation(bgProgram, "a_Pos"); val aUv = GLES20.glGetAttribLocation(bgProgram, "a_Uv")
        quadNdc.position(0); quadUv.position(0)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quadNdc); GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 0, quadUv); GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos); GLES20.glDisableVertexAttribArray(aUv)
        GLES20.glDepthMask(true)
    }

    private fun drawPlanes(s: Session, proj: FloatArray, view: FloatArray) {
        if (anchor != null && dragPose == null) return // once placed, the dots would only clutter the picture
        val vp = Mat4.multiply(proj, view)
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        for (plane in s.getAllTrackables(Plane::class.java)) {
            if (plane.trackingState != TrackingState.TRACKING || plane.subsumedBy != null) continue
            if (plane.type == Plane.Type.HORIZONTAL_DOWNWARD_FACING) continue
            val poly = plane.polygon; poly.rewind()
            val n = poly.remaining() / 2
            if (n < 3) continue
            val center = FloatArray(16); plane.centerPose.toMatrix(center, 0)
            val pts = FloatArray((n + 2) * 3)
            pts[0] = center[12]; pts[1] = center[13]; pts[2] = center[14]
            for (i in 0 until n) {
                val w = Mat4.apply(center, poly.get(i * 2), 0f, poly.get(i * 2 + 1))
                pts[(i + 1) * 3] = w[0]; pts[(i + 1) * 3 + 1] = w[1]; pts[(i + 1) * 3 + 2] = w[2]
            }
            pts[(n + 1) * 3] = pts[3]; pts[(n + 1) * 3 + 1] = pts[4]; pts[(n + 1) * 3 + 2] = pts[5]
            val color = if (plane.type == Plane.Type.VERTICAL) floatArrayOf(0.95f, 0.65f, 0.2f, 0.22f) else floatArrayOf(0.2f, 0.75f, 0.95f, 0.22f)
            drawFlat(vp, floatBuffer(pts), GLES20.GL_TRIANGLE_FAN, n + 2, color)
        }
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun drawShadow(proj: FloatArray, view: FloatArray, model: FloatArray, alpha: Float) {
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        drawFlat(Mat4.multiply(proj, Mat4.multiply(view, model)), shadow, GLES20.GL_TRIANGLE_STRIP, 4, floatArrayOf(0f, 0f, 0f, alpha))
    }

    private fun drawFlat(mvp: FloatArray, pts: FloatBuffer, mode: Int, count: Int, color: FloatArray) {
        GLES20.glUseProgram(flatProgram)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(flatProgram, "u_Mvp"), 1, false, mvp, 0)
        GLES20.glUniform4fv(GLES20.glGetUniformLocation(flatProgram, "u_Color"), 1, color, 0)
        val a = GLES20.glGetAttribLocation(flatProgram, "a_Pos")
        pts.position(0)
        GLES20.glVertexAttribPointer(a, 3, GLES20.GL_FLOAT, false, 0, pts); GLES20.glEnableVertexAttribArray(a)
        GLES20.glDrawArrays(mode, 0, count)
        GLES20.glDisableVertexAttribArray(a)
    }

    private fun drawMesh(proj: FloatArray, view: FloatArray, model: FloatArray, gain: Float) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(true)
        GLES20.glUseProgram(meshProgram)
        val mvp = Mat4.multiply(proj, Mat4.multiply(view, model))
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(meshProgram, "u_Mvp"), 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(meshProgram, "u_Model"), 1, false, model, 0)
        // Light from above and a little behind the viewer, in world space.
        GLES20.glUniform3f(GLES20.glGetUniformLocation(meshProgram, "u_Light"), 0.3f, 0.85f, 0.43f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(meshProgram, "u_Gain"), gain)
        val uColor = GLES20.glGetUniformLocation(meshProgram, "u_Color")
        val aPos = GLES20.glGetAttribLocation(meshProgram, "a_Pos"); val aNormal = GLES20.glGetAttribLocation(meshProgram, "a_Normal")
        GLES20.glEnableVertexAttribArray(aPos); GLES20.glEnableVertexAttribArray(aNormal)
        mesh.batches.forEachIndexed { i, b ->
            val translucent = b.a < 0.999f
            if (translucent) { GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA); GLES20.glDepthMask(false) }
            else { GLES20.glDisable(GLES20.GL_BLEND); GLES20.glDepthMask(true) }
            GLES20.glUniform4f(uColor, b.r, b.g, b.b, b.a)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbos[i])
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 24, 0)
            GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 24, 12)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, b.vertices)
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glDisableVertexAttribArray(aPos); GLES20.glDisableVertexAttribArray(aNormal)
        GLES20.glDepthMask(true); GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun status(message: String, placed: Boolean, distance: Float?) {
        val st = ArStatus(message, placed, if (arMode) surfaceName else "3D view", distance?.let { (it * 10).toInt() / 10f }, pose, arMode)
        if (st != lastStatus) { lastStatus = st; report(st) }
    }

    companion object {
        private fun floatBuffer(a: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

        private fun shader(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
            val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) { val log = GLES20.glGetShaderInfoLog(s); GLES20.glDeleteShader(s); throw IllegalStateException("Shader didn't compile: $log") }
            return s
        }

        private fun program(vs: String, fs: String): Int {
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs)); GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs))
            GLES20.glLinkProgram(p)
            val ok = IntArray(1); GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
            if (ok[0] == 0) throw IllegalStateException("Shader program didn't link: ${GLES20.glGetProgramInfoLog(p)}")
            return p
        }

        private const val BG_VERTEX = """
            attribute vec2 a_Pos; attribute vec2 a_Uv; varying vec2 v_Uv;
            void main() { gl_Position = vec4(a_Pos, 0.0, 1.0); v_Uv = a_Uv; }"""
        private const val BG_FRAGMENT = """#extension GL_OES_EGL_image_external : require
            precision mediump float; varying vec2 v_Uv; uniform samplerExternalOES u_Tex;
            void main() { gl_FragColor = texture2D(u_Tex, v_Uv); }"""
        private const val MESH_VERTEX = """
            uniform mat4 u_Mvp; uniform mat4 u_Model; attribute vec3 a_Pos; attribute vec3 a_Normal; varying vec3 v_N;
            void main() { v_N = (u_Model * vec4(a_Normal, 0.0)).xyz; gl_Position = u_Mvp * vec4(a_Pos, 1.0); }"""
        private const val MESH_FRAGMENT = """
            precision mediump float; uniform vec4 u_Color; uniform vec3 u_Light; uniform float u_Gain; varying vec3 v_N;
            void main() {
                vec3 n = normalize(v_N); float d = max(dot(n, normalize(u_Light)), 0.0);
                float sky = 0.5 + 0.5 * n.y;
                vec3 c = u_Color.rgb * (0.32 + 0.18 * sky + 0.55 * d) * u_Gain;
                gl_FragColor = vec4(min(c, vec3(1.0)), u_Color.a);
            }"""
        private const val FLAT_VERTEX = """
            uniform mat4 u_Mvp; attribute vec3 a_Pos; void main() { gl_Position = u_Mvp * vec4(a_Pos, 1.0); }"""
        private const val FLAT_FRAGMENT = """
            precision mediump float; uniform vec4 u_Color; void main() { gl_FragColor = u_Color; }"""
    }
}
