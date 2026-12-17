package meshsurvey.ui.network

import java.io.File
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.*
import org.jetbrains.skia.Image

// Offscreen desktop Compose geometry smoke test. No browser, UI controls or text rendering.
fun kitRender() {
    File(kitProof()).mkdirs()
    val g=sample()
    for(phone in listOf(true,false)) for(view in View.entries) {
        val s=Settings(view=view,selected="0")
        val w=if(phone)412 else 974
        val h=if(phone)641 else 664
        val tag=view.name.lowercase()+"-"+if(phone)"phone" else "windows"
        val bitmap=ImageBitmap(w,h)
        val cam=Camera(yaw=.48f)
        val f=g.visible(s).project(s,cam,w.toFloat(),h.toFloat(),phone)
        val relief=if(view==View.TERRAIN) Image.makeFromEncoded(File(kitDir(),"reference/$tag-ground.png").readBytes()).toComposeImageBitmap() else null
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap),Size(w.toFloat(),h.toFloat())) {
            paintNetwork(f,s,phone,4f,true,cam,null) {
                if(relief!=null) drawImage(relief,dstSize=IntSize(w,h))
            }
        }
        File(kitProof(),"$tag.png").writeBytes(Image.makeFromBitmap(bitmap.asSkiaBitmap()).encodeToData()!!.bytes)
        println("Rendered $tag  ${f.points.size} nodes  ${f.arcs.size} links")
    }
}
