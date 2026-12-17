package meshsurvey.ui.network

import java.io.File
import kotlin.math.abs

// JVM-only fixture. Never put these readers, samples or expected answers in a production source set.
fun rows(name:String) = File(kitDir(),"reference/$name.tsv").readLines().map { it.split('\t') }
fun sample(): Network {
    val ns=rows("nodes").map { c ->
        Radio(c[0],c[1],Role.entries[c[2].toInt()],c[3].toIntOrNull(),c[4].toInt(),
            XY(c[5].toFloat(),c[6].toFloat()),XYZ(c[7].toFloat(),c[8].toFloat(),c[9].toFloat()),
            if(c[10]=="-") null else XY(c[10].toFloat(),c[11].toFloat()),c[12].toFloat())
    }
    val es=rows("edges").map { c ->
        Link(PairId(c[0],c[1]), c[2]!="1",c[2]!="0",c[3].toIntOrNull(),c[4].toDoubleOrNull(),c[5].toIntOrNull(),c[6].toLong())
    }
    return Network(ns,es)
}
fun kitParity() {
    val g=sample()
    val filters=rows("filters")
    check(filters.size==96)
    val defaults=Settings(selected="0")
    val durations=listOf(86400L,3600L,900L,300L)
    for(row in filters) {
        val s=defaults.copy(view=View.entries[row[0].toInt()],filter=Evidence.entries[row[1].toInt()],
            seconds=durations[row[2].toInt()],focus=row[3]=="1")
        val v=g.visible(s)
        val st=v.stats.getValue("0")
        val ids=v.links.joinToString(",") { g.links.indexOf(it).toString() }.ifEmpty { "-" }
        val actual=listOf(v.nodes.size,v.links.size,st.peers,st.incoming,st.outgoing,st.packets,ids).map { it.toString() }
        check(row.drop(4)==actual) { "Bad filter result for $s" }
    }
    println("PASS 96 filter combinations with exact directed link membership and counts")
    var total=0
    val coords=rows("projected")
    for(phone in listOf(true,false)) for(view in View.entries) {
        val s=defaults.copy(view=view)
        val v=g.visible(s)
        val frame=v.project(s,Camera(yaw=.48f),if(phone)412f else 974f,if(phone)641f else 664f,phone)
        val expected=coords.filter { (it[0]=="phone")==phone && it[1].toInt()==view.ordinal }
        check(frame.points.size==expected.size)
        for(c in expected) {
            val p=frame.points.single { it.n.id==c[2] }
            listOf(p.x,p.y,p.r,p.z,p.stem).forEachIndexed { i,x ->
                check(abs(x-c[3+i].toFloat())<.002f) { "Geometry mismatch $view ${p.n.name} parameter $i" }
            }
            check(p.rgb==c[8].toInt())
            total++
        }
        val a=frame.arcs.first()
        val mid=a.at(.5f)
        check(frame.hitLink(mid.x,mid.y)?.id==a.e.id)
        val p=frame.points.last()
        check(frame.hitNode(p.x,p.y)?.n?.id==p.n.id)
    }
    check(total==830)
    println("PASS $total point comparisons across six viewports with 0.002 dp tolerance, exact RGB and hit checks")
    val v=g.visible(defaults)
    check(v.stats.getValue("0")==Stats(36,22,14,1927,6))
    val red=g.find("redwooD").single()
    check(red.id=="3")
    val reverse=g.links.first().copy(id=PairId("0","1"))
    val b=Network(g.nodes,g.links+reverse).visible(defaults).stats.getValue("0")
    check(b.peers==36 && b.outgoing==15)
    val tr=g.links.first { it.trace && !it.neighbor }
    check(tr.snr==null && tr.rssi==null && tr.packets==null)
    check(Swatches.edge(tr,Ink.SNR)==Swatches.UNKNOWN && Swatches.edge(tr,Ink.RSSI)==Swatches.UNKNOWN)
    check(Swatches.band(0,0,-10)==0x51e5b1 && Swatches.band(-10,0,-10)==0xf7cb68)
    val s=defaults.copy(view=View.TERRAIN)
    check(g.visible(s).missingFixes==35)
    check(s.choose(g.nodes.first { it.map==null }).view==View.WEB)
    check(Camera().scale(99f).zoom==5.5f && Camera().scale(.2f,terrain=true).zoom==1f)
    val galaxy=s.copy(view=View.GALAXY)
    val f1=v.project(galaxy,Camera(),974f,664f,false)
    val f2=v.project(galaxy,Camera().drag(100f,50f,true),974f,664f,false)
    check(f1.points.map{it.n.id}!=f2.points.map{it.n.id})
    check(f1.points.last().z!=f2.points.last().z)
    println("PASS direction, distinct peers, search, missing data, terrain exclusion, zoom bounds, depth rotation")
}
