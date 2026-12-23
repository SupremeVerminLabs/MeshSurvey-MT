package meshsurvey.android

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.UnavailableApkTooOldException
import com.google.ar.core.exceptions.UnavailableArcoreNotInstalledException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableSdkTooOldException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import meshsurvey.core.hardware.ArGestures
import meshsurvey.core.hardware.ArMesh
import meshsurvey.core.hardware.ArPreview
import meshsurvey.core.hardware.ArPreviews
import meshsurvey.core.hardware.Glb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.hypot

/**
 * In-app AR placement for the node builder: the build at real size on a floor, table or wall seen through the camera,
 * moved by dragging, turned by twisting or buttons, saved as preview pictures. Where AR can't run (no Google Play Services
 * for AR, camera not allowed, unsupported phone) the same screen shows a plain 3D view and says why.
 *
 * The model comes only from the app's own cache file that the node builder wrote; the screen never reads other paths.
 */
class ArPlacementActivity : ComponentActivity() {
    private lateinit var glView: GLSurfaceView
    private var renderer: ArRenderer? = null
    private var mesh: ArMesh? = null
    private var session: Session? = null
    private var installRequested = false
    private var askedCamera = false
    private var wantAr = true
    private var name = "Build"

    private val status = mutableStateOf<ArRenderer.ArStatus?>(null)
    private val notice = mutableStateOf<String?>(null)
    private val loadError = mutableStateOf<String?>(null)
    private val previews = mutableStateOf(listOf<ArPreview>())
    private val showSaved = mutableStateOf(false)
    private val arPossible = mutableStateOf(true)
    private val busy = mutableStateOf(false)
    /** The model has been read (or failed to read); until then the screen says it's opening. */
    private val loaded = mutableStateOf(false)
    private var resumedNow = false

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) fallTo3d("Camera access wasn't allowed, so AR can't start. This is the 3D view; allow the camera in Android settings to use AR.")
    }

    private val previewDir by lazy { File(filesDir, PREVIEW_DIR).apply { mkdirs() } }
    private val previewList by lazy { File(previewDir, "previews.json") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        name = intent.getStringExtra(EXTRA_NAME)?.take(80)?.ifBlank { null } ?: "Build"
        wantAr = intent.getBooleanExtra(EXTRA_AR, true)
        previews.value = ArPreviews.decode(runCatching { previewList.readText() }.getOrNull())
        setContent { MaterialTheme { Screen() } }
        // Reading and batching a big build takes seconds and a lot of memory, so it runs off the UI thread; an out-of-memory
        // error is caught like any other failure and shown, rather than closing the app.
        Thread {
            val result = try {
                Result.success(ArMesh.from(Glb.read(File(cacheDir, MODEL_FILE).readBytes())))
            } catch (e: Throwable) {
                Result.failure(e)
            }
            runOnUiThread { if (!isDestroyed) showModel(result) }
        }.start()
    }

    private fun showModel(result: Result<ArMesh>) {
        val m = result.getOrElse { e ->
            loadError.value = if (e is OutOfMemoryError) "The build's model is too big to open on this phone." else
                "The build's model couldn't be opened: ${e.message ?: e.javaClass.simpleName}"
            loaded.value = true
            return
        }
        mesh = m
        m.warnings.firstOrNull()?.let { notice.value = it }
        val r = ArRenderer(m) { st -> runOnUiThread { status.value = st } }
        renderer = r
        glView = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(r)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setOnTouchListener(Touch())
        }
        loaded.value = true
        if (resumedNow) resumeView()
    }

    override fun onResume() {
        super.onResume()
        resumedNow = true
        if (renderer == null) return
        resumeView()
    }

    private fun resumeView() {
        if (wantAr) {
            val s = session
            if (s == null) startAr() else runCatching { s.resume() }.onFailure { fallTo3d(cameraTrouble(it)) }
        }
        sendRotation()
        glView.onResume()
    }

    override fun onPause() {
        super.onPause()
        resumedNow = false
        if (renderer == null) return
        glView.onPause()
        session?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        session?.let { s -> renderer?.session = null; runCatching { s.close() } }
        session = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        sendRotation()
    }

    @Suppress("DEPRECATION")
    private fun sendRotation() {
        val r = renderer ?: return
        val rot = (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
        glView.queueEvent { r.setDisplay(rot) }
    }

    private fun startAr() {
        val r = renderer ?: return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (!askedCamera) { askedCamera = true; cameraPermission.launch(Manifest.permission.CAMERA) }
            else fallTo3d("Camera access wasn't allowed, so AR can't start. This is the 3D view; allow the camera in Android settings to use AR.")
            return
        }
        try {
            when (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> { installRequested = true; return }
                else -> Unit
            }
            val s = Session(this)
            val config = Config(s).apply {
                planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                lightEstimationMode = Config.LightEstimationMode.AMBIENT_INTENSITY
                updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                focusMode = Config.FocusMode.AUTO
            }
            s.configure(config)
            s.resume()
            session = s
            arPossible.value = true
            notice.value = null
            glView.queueEvent { r.forgetSession(); r.session = s; r.arMode = true }
        } catch (e: UnavailableUserDeclinedInstallationException) {
            fallTo3d("Google Play Services for AR wasn't installed, so this is the 3D view. Press Try AR to be asked again.")
        } catch (e: UnavailableDeviceNotCompatibleException) {
            arPossible.value = false
            fallTo3d("This phone doesn't support Google's AR, so this is the 3D view. Another AR app may still open the model.")
        } catch (e: UnavailableArcoreNotInstalledException) {
            fallTo3d("Google Play Services for AR isn't installed, so this is the 3D view. Press Try AR to install it.")
        } catch (e: UnavailableApkTooOldException) {
            fallTo3d("Google Play Services for AR needs an update from the Play Store. Until then this is the 3D view.")
        } catch (e: UnavailableSdkTooOldException) {
            fallTo3d("This version of MeshSurvey is too old for the phone's AR service. Until it's updated this is the 3D view.")
        } catch (e: CameraNotAvailableException) {
            fallTo3d(cameraTrouble(e))
        } catch (e: Exception) {
            fallTo3d("AR couldn't start (${e.message ?: e.javaClass.simpleName}), so this is the 3D view.")
        }
    }

    private fun cameraTrouble(e: Throwable) = "The camera isn't available (${e.message ?: "another app may be using it"}), so this is the 3D view."

    /** Drops AR and shows the plain 3D view, saying why. */
    private fun fallTo3d(why: String?) {
        wantAr = false
        notice.value = why
        val r = renderer ?: return
        val s = session
        session = null
        runCatching { s?.pause() }
        glView.queueEvent { r.arMode = false; r.session = null; r.forgetSession(); runCatching { s?.close() } }
    }

    private fun tryAr() { wantAr = true; notice.value = null; startAr() }

    // ---- Gestures: one finger places, moves or looks; two fingers turn (and resize once real size is off, or zoom the 3D view)

    private inner class Touch : View.OnTouchListener {
        private var downX = 0f; private var downY = 0f; private var lastX = 0f; private var lastY = 0f
        private var dragging = false; private var multi = false
        private var p0 = FloatArray(4)
        private val slop = 12f * resources.displayMetrics.density

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val r = renderer ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; lastX = e.x; lastY = e.y; dragging = false; multi = false }
                MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount >= 2) {
                    if (dragging) { val x = lastX; val y = lastY; glView.queueEvent { r.dragEnd(x, y) } }
                    multi = true; dragging = false
                    p0 = floatArrayOf(e.getX(0), e.getY(0), e.getX(1), e.getY(1))
                }
                MotionEvent.ACTION_MOVE -> {
                    if (multi && e.pointerCount >= 2) {
                        val p1 = floatArrayOf(e.getX(0), e.getY(0), e.getX(1), e.getY(1))
                        val turn = ArGestures.twistYawDeg(p0[0], p0[1], p0[2], p0[3], p1[0], p1[1], p1[2], p1[3])
                        val ratio = ArGestures.pinchRatio(p0[0], p0[1], p0[2], p0[3], p1[0], p1[1], p1[2], p1[3])
                        p0 = p1
                        glView.queueEvent { r.turn(turn); r.pinch(ratio) }
                    } else if (!multi) {
                        if (!dragging && hypot(e.x - downX, e.y - downY) > slop) dragging = true
                        if (dragging) {
                            val x = e.x; val y = e.y; val dx = x - lastX; val dy = y - lastY
                            glView.queueEvent { if (r.arMode) r.drag(x, y) else r.look(dx, dy) }
                        }
                        lastX = e.x; lastY = e.y
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val x = e.x; val y = e.y
                    if (!multi && !dragging) glView.queueEvent { r.tap(x, y) }
                    else if (dragging) glView.queueEvent { r.dragEnd(x, y) }
                    dragging = false; multi = false
                }
                MotionEvent.ACTION_CANCEL -> { val x = lastX; val y = lastY; glView.queueEvent { r.dragEnd(x, y) }; dragging = false; multi = false }
            }
            return true
        }
    }

    // ---- Saved previews

    private fun savePreview() {
        val r = renderer ?: return
        val m = mesh ?: return
        if (busy.value) return
        busy.value = true
        glView.queueEvent {
            val surface = r.placedSurface(); val dist = r.distance(); val pose = r.pose
            r.capture { px, w, h ->
                Thread {
                    val result = runCatching {
                        val now = System.currentTimeMillis()
                        val id = ArPreviews.newId(now, px.size xor w)
                        val file = File(previewDir, "$id.png")
                        val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
                        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        bmp.recycle()
                        val entry = ArPreview(id, name, now, file.name, surface.replaceFirstChar { it.uppercase() }, pose.yawDeg, pose.effectiveScale,
                            pose.realSize, dist, m.sizeText())
                        var list = listOf(entry) + previews.value
                        if (list.size > MAX_PREVIEWS) { list.drop(MAX_PREVIEWS).forEach { File(previewDir, it.picture).delete() }; list = list.take(MAX_PREVIEWS) }
                        previewList.writeText(ArPreviews.encode(list))
                        list
                    }
                    runOnUiThread {
                        busy.value = false
                        result.onSuccess { previews.value = it; notice.value = "Saved. Open Saved previews to share it or put it in Photos." }
                            .onFailure { notice.value = "The picture couldn't be saved: ${it.message ?: it.javaClass.simpleName}" }
                    }
                }.start()
            }
        }
    }

    private fun deletePreview(p: ArPreview) {
        File(previewDir, p.picture).delete()
        val list = previews.value.filter { it.id != p.id }
        runCatching { previewList.writeText(ArPreviews.encode(list)) }
        previews.value = list
    }

    private fun sharePreview(p: ArPreview) {
        val f = File(previewDir, p.picture).takeIf { ArPreviews.safePicture(p.picture) && it.isFile } ?: run { notice.value = "That picture is missing."; return }
        val uri = FileProvider.getUriForFile(this, "$packageName.arfiles", f)
        val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "Share ${p.name}"))
    }

    /** Copies the picture into Photos (Pictures/MeshSurvey). Android 10 and newer need no permission for this. */
    private fun toPhotos(p: ArPreview) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val f = File(previewDir, p.picture).takeIf { ArPreviews.safePicture(p.picture) && it.isFile } ?: run { notice.value = "That picture is missing."; return }
        val ok = runCatching {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "MeshSurvey ${p.name.replace(Regex("[^A-Za-z0-9 _-]"), "")} ${p.id}.png")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/MeshSurvey")
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("Photos refused the picture")
            contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } ?: error("Photos refused the picture")
        }
        notice.value = if (ok.isSuccess) "Put in Photos, in the MeshSurvey album." else "Couldn't put it in Photos: ${ok.exceptionOrNull()?.message}"
    }

    /** The other way in: hand the same model file to another AR or 3D app the phone has. */
    private fun otherApp() {
        val f = File(cacheDir, MODEL_FILE)
        val uri = FileProvider.getUriForFile(this, "$packageName.arfiles", f)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "model/gltf-binary").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (view.resolveActivity(packageManager) == null) notice.value = "No other app on this phone opens 3D models (.glb)."
        else startActivity(Intent.createChooser(view, "Open $name in"))
    }

    // ---- Screen

    @Composable
    private fun Screen() {
        val err by loadError
        val ready by loaded
        if (!ready) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) { Text("Opening the build's model…") }
            return
        }
        if (err != null || renderer == null) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                Text(err ?: "The build's model couldn't be opened.")
                Spacer(Modifier.height(12.dp))
                Button(onClick = { finish() }) { Text("Close") }
            }
            return
        }
        val st by status
        val note by notice
        val saved by previews
        var gallery by showSaved
        val panel = Modifier.background(Color(0xCC101418)).padding(horizontal = 12.dp, vertical = 8.dp)
        Box(Modifier.fillMaxSize()) {
            AndroidView(factory = { glView }, modifier = Modifier.fillMaxSize())
            Column(Modifier.fillMaxWidth().align(Alignment.TopStart).then(panel)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { finish() }) { Text("Close", color = Color.White) }
                    Text(name, color = Color.White, style = MaterialTheme.typography.titleMedium)
                }
                Text(st?.message ?: "Starting…", color = Color.White)
                val pose = st?.pose
                if (pose != null) {
                    val extra = st?.distanceM?.let { " · ${it} m from you" } ?: ""
                    Text("${pose.sizeLabel()} · ${mesh?.sizeText() ?: ""}$extra", color = if (pose.realSize) Color(0xFFB8F5C8) else Color(0xFFFFD27A))
                }
                note?.let { Text(it, color = Color(0xFFFFE6A8)) }
            }
            Row(
                Modifier.fillMaxWidth().align(Alignment.BottomStart).then(panel).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                val r = renderer!!
                OutlinedButton(onClick = { glView.queueEvent { r.turn(15f) } }) { Text("Turn left", color = Color.White) }
                OutlinedButton(onClick = { glView.queueEvent { r.turn(-15f) } }) { Text("Turn right", color = Color.White) }
                FilterChip(selected = st?.pose?.realSize != false, onClick = {
                    val on = st?.pose?.realSize == false
                    glView.queueEvent { r.setRealSize(on) }
                }, label = { Text("Real size", color = Color.White) })
                if (st?.ar == true && st?.placed == true) OutlinedButton(onClick = { glView.queueEvent { r.clearPlacement() } }) { Text("Pick up", color = Color.White) }
                Button(onClick = { savePreview() }, enabled = !busy.value) { Text(if (busy.value) "Saving…" else "Save preview") }
                OutlinedButton(onClick = { gallery = true }) { Text("Saved previews (${saved.size})", color = Color.White) }
                if (st?.ar == true) OutlinedButton(onClick = { fallTo3d(null) }) { Text("3D view", color = Color.White) }
                else if (arPossible.value) OutlinedButton(onClick = { tryAr() }) { Text("Try AR", color = Color.White) }
                OutlinedButton(onClick = { otherApp() }) { Text("Other AR app", color = Color.White) }
            }
        }
        if (gallery) SavedDialog(saved) { gallery = false }
    }

    @Composable
    private fun SavedDialog(list: List<ArPreview>, close: () -> Unit) {
        AlertDialog(
            onDismissRequest = close,
            confirmButton = { TextButton(onClick = close) { Text("Done") } },
            title = { Text("Saved previews") },
            text = {
                if (list.isEmpty()) Text("Nothing saved yet. Place the build and press Save preview.")
                else LazyColumn(Modifier.height(420.dp)) {
                    items(list, key = { it.id }) { p ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
                            val thumb by produceState<ImageBitmap?>(null, p.picture) { value = withContext(Dispatchers.IO) { loadThumb(p) } }
                            thumb?.let { Image(it, contentDescription = "Preview of ${p.name}", modifier = Modifier.size(84.dp)) }
                                ?: Spacer(Modifier.size(84.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.titleSmall)
                                Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(p.savedMs)), style = MaterialTheme.typography.bodySmall)
                                Text(ArPreviews.describe(p), style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(onClick = { sharePreview(p) }) { Text("Share") }
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) TextButton(onClick = { toPhotos(p) }) { Text("To Photos") }
                                    TextButton(onClick = { deletePreview(p) }) { Text("Delete") }
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    private fun loadThumb(p: ArPreview): ImageBitmap? {
        if (!ArPreviews.safePicture(p.picture)) return null
        val f = File(previewDir, p.picture)
        if (!f.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 240 && bounds.outHeight / (sample * 2) >= 240) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }

    companion object {
        const val EXTRA_NAME = "meshsurvey.ar.name"
        const val EXTRA_AR = "meshsurvey.ar.ar"
        /** Written by the node builder; the only model this screen opens. */
        const val MODEL_FILE = "ar/build.glb"
        const val PREVIEW_DIR = "ar-previews"
        const val MAX_PREVIEWS = 60
    }
}
