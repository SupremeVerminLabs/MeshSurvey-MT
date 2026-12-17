package meshsurvey.ui.network

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.math.*

private fun rgb(v:Int) = Color(0xff000000.toInt() or v)
private fun XY.offset() = Offset(x,y)
private fun DrawScope.halo(p:Offset, r:Float, c:Color, strength:Float) {
    drawCircle(Brush.radialGradient(0f to c.copy(alpha=strength), .45f to c.copy(alpha=.145f),
        1f to c.copy(alpha=0f), center=p, radius=r), r, p)
}

/** Geometry and camera are in logical dp. The terrain callback fills the untransformed viewport in dp.
 * Its cached relief must use the same projected XY and normalized height as the node positions. */
fun DrawScope.paintNetwork(
    frame: Frame, s: Settings, phone: Boolean, seconds: Float, showFlow: Boolean,
    camera: Camera = Camera(), labels: TextMeasurer? = null,
    relief: (DrawScope.() -> Unit)? = null
) {
    val galaxy = s.view==View.GALAXY
    val terrain = s.view==View.TERRAIN
    val w = size.width/density
    val h = size.height/density
    clipRect {
        scale(density, density, Offset.Zero) {
            drawRect(rgb(if (galaxy) 0x030711 else 0x08111e),size=Size(w,h))
            if (galaxy) drawCircle(Brush.radialGradient(0f to rgb(0x152035), .55f to rgb(0x0b1323),
                1f to rgb(0x030711),center=Offset(w/2,h/2),radius=h*.58f),h*.58f,Offset(w/2,h/2))
            if (terrain && relief!=null) {
                translate(camera.dx,camera.dy) { scale(camera.zoom,Offset(w/2,h/2)) { relief() } }
            } else if (!galaxy) {
                for(x in 15 until w.toInt() step 28) for(y in 15 until h.toInt() step 28)
                    drawRect(rgb(0x253649),Offset(x.toFloat(),y.toFloat()),Size(1.15f,1.15f))
            }
            if (terrain) for (p in frame.points) {
                val bottom = Offset(p.x,p.y+p.stem)
                drawLine(rgb(p.rgb).copy(alpha=.67f),Offset(p.x,p.y),bottom,1f)
                drawCircle(rgb(p.rgb),2f,bottom)
            }
            val path=Path()
            val arrow=Path()
            for ((index,a) in frame.arcs.withIndex()) {
                val e=a.e
                val c=rgb(a.rgb)
                val u=a.delta.x
                val v=a.delta.y
                val start=a.start
                val width=(.58f+a.volume*1.22f)*(if(phone) .77f else 1f)
                val dim=if(e.seconds>=3600) .43f else 1f
                val strength=when { a.hot -> .91f; s.picked!=null -> .12f; galaxy -> .60f; terrain -> .47f; else -> .34f }
                val alpha=dim*strength
                path.reset()
                path.moveTo(start.x,start.y)
                path.quadraticTo(start.x+u/2+2*a.bow.x,start.y+v/2+2*a.bow.y,start.x+u,start.y+v)
                if(galaxy) drawPath(path,c,alpha*.16f,Stroke(width*3),blendMode=BlendMode.Plus)
                drawPath(path,c,alpha,Stroke(when { galaxy -> width*.79f; a.hot -> width+1.1f; else -> width }),
                    blendMode=if(galaxy) BlendMode.Plus else BlendMode.SrcOver)
                if(a.hot && hypot(u,v)>40) {
                    val p=a.at(.61f).offset()
                    val deg=atan2(v-.88f*a.bow.y,u-.88f*a.bow.x)*180f/PI.toFloat()
                    rotate(deg,p) {
                        arrow.reset();arrow.moveTo(p.x+5,p.y);arrow.lineTo(p.x-4,p.y-3.2f)
                        arrow.lineTo(p.x-4,p.y+3.2f);arrow.close()
                        drawPath(arrow,c,.95f)
                    }
                }
                if(showFlow && (e.packets ?: 0)>0 && (a.hot || galaxy || index%6==0) && hypot(u,v)>18) {
                    val t=a.phase(seconds,index)
                    val p=a.at(t).offset()
                    val opacity=(if(a.hot) .98f else .7f)*dim*minOf(1f,t*8,(1-t)*8)
                    if(galaxy || a.hot) halo(p,if(a.hot) 9f else 5f,c,opacity*.73f)
                    drawCircle(rgb(0xf4ffff),if(a.hot) 1.9f else 1.15f,p,opacity)
                }
            }
            for (p in frame.points) {
                val pos=Offset(p.x,p.y)
                val hot=p.n.id==s.selected || s.picked?.let { p.n.id==it.from || p.n.id==it.to }==true
                val c=rgb(p.rgb)
                val alpha=if(hot || s.picked==null) 1f else .45f
                if(galaxy || p.r>7f || hot) halo(pos,p.r*(if(galaxy) 4.5f else 2.8f),c,if(galaxy) .67f else .32f)
                if(hot) drawCircle(rgb(0xfff6d6),p.r+4,pos,style=Stroke(1.45f))
                drawCircle(if(galaxy) c.copy(alpha=.72f) else rgb(0x09121f),p.r+1,pos,alpha)
                drawCircle(c,p.r,pos,alpha)
                if(galaxy) drawCircle(rgb(0xf9fbfc),p.r*.55f,pos,alpha)
            }
        }
        if(labels!=null) paintNames(frame,s,labels,phone,camera.zoom)
    }
}

private fun DrawScope.paintNames(f: Frame,s: Settings,text: TextMeasurer,phone: Boolean,zoom: Float) {
    val scale = density
    val boxes=mutableListOf<Rect>()
    val cap=when(s.view) { View.GALAXY -> if(phone) 3 else 7; View.TERRAIN -> if(phone) 6 else 14; View.WEB -> if(phone) 10 else 26 }
    fun hot(p:Point)=p.n.id==s.selected || s.picked?.let { it.from==p.n.id || it.to==p.n.id }==true
    val degree=mutableMapOf<String,Int>()
    for(a in f.arcs) for(id in listOf(a.e.id.from,a.e.id.to)) degree[id]=(degree[id] ?: 0)+1
    for(p in f.points.sortedByDescending { if(hot(it)) Int.MAX_VALUE else degree[it.n.id] ?: 0 }) {
        val selected=hot(p)
        if(!selected && boxes.size>=cap*zoom) break
        val layout=text.measure(p.n.name.take(40),style=TextStyle(
            fontSize=(if(phone) 11 else if(selected) 14 else 12).sp,
            fontWeight=if(selected) FontWeight.Bold else FontWeight.Normal),maxLines=1)
        val w=layout.size.width+10*scale
        val h=layout.size.height+5*scale
        val x=p.x*scale
        val y=p.y*scale
        val d=(p.r+6)*scale
        for(t in listOf(Offset(x-w/2,y-d-h),Offset(x-w/2,y+d),Offset(x+d,y-h/2),Offset(x-d-w,y-h/2))) {
            val r=Rect(t,Size(w,h))
            if(r.left<0 || r.top<0 || r.right>size.width || r.bottom>size.height || boxes.any { it.overlaps(r.inflate(3*scale)) }) continue
            if(!selected && f.points.any { it!=p && r.inflate(it.r*scale).contains(Offset(it.x*scale,it.y*scale)) }) continue
            drawRoundRect(if(selected) rgb(0xf2efda) else rgb(0x06101d).copy(alpha=.87f),t,r.size,CornerRadius(3*scale))
            drawText(layout,color=rgb(if(selected) 0x111b25 else 0xdce6eb),topLeft=t+Offset(5*scale,2.5f*scale))
            boxes+=r
            break
        }
    }
}

/** Host owns controls and state. Keep the gesture detector alive while frames are changing. */
@Composable
fun NetworkCanvas(
    data: Visible, settings: Settings, camera: Camera, phone: Boolean,
    seconds: Float, showFlow: Boolean, onPick: (String?,PairId?)->Unit,
    onDrag: (Float,Float)->Unit, modifier: Modifier = Modifier,
    relief: (DrawScope.()->Unit)? = null
) {
    val density=LocalDensity.current.density
    val measurer=rememberTextMeasurer(cacheSize=180)
    val pick by rememberUpdatedState(onPick)
    val drag by rememberUpdatedState(onDrag)
    val last=remember { arrayOfNulls<Frame>(1) }
    Canvas(modifier.pointerInput(density) {
        detectDragGestures { change,delta -> change.consume();drag(delta.x/density,delta.y/density) }
    }.pointerInput(density,phone) {
        detectTapGestures { pos ->
            val frame=last[0] ?: return@detectTapGestures
            val x=pos.x/density; val y=pos.y/density
            val node=frame.hitNode(x,y,if(phone) 7f else 4f)
            val link=if(node==null) frame.hitLink(x,y,if(phone) 7f else 4f) else null
            pick(node?.n?.id, link?.id)
        }
    }) {
        val f=data.project(settings,camera,size.width/density,size.height/density,phone)
        last[0]=f
        paintNetwork(f,settings,phone,seconds,showFlow,camera,measurer,relief)
    }
}
