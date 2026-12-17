package meshsurvey.ui.network
import meshsurvey.core.topology.Topology
fun kitBridgeCheck(){
    val nodes=listOf("a","b","c","unknown").map { Topology.Node(it,"same name",null,null,it=="a") }
    fun l(a:String,b:String,k:Topology.Kind,tag:String)=Topology.Link(a,b,k,5,1000,2000,null,setOf(tag))
    val obs=Topology.Kind.OBSERVED
    val rep=Topology.Kind.REPORTED
    val graph=Topology.Graph(nodes,listOf(l("a","b",obs,"receptions"),l("a","b",rep,"traceroute"),
        l("b","a",rep,"discovery"),l("b","c",Topology.Kind.INFERRED,"relay byte"),
        l("unknown","a",obs,"receptions")),0,0)
    val result=graph.asNetwork(8000,{it!="unknown"},{null})
    check(result.inferred==1 && result.network.nodes.size==2)
    check(result.network.links.size==2)
    val ab=result.network.links.single { it.id.from=="a" }
    check(ab.both && ab.packets==5 && ab.seconds==6L)
    val ba=result.network.links.single { it.id.from=="b" }
    check(!ba.trace && !ba.neighbor && ba.reportedOther && ba.packets==null)
    val g=sample()
    val layout=settle(g.nodes.map{it.id},g.links)
    check(layout.size==150 && layout.values.all { it.galaxy.z.isFinite() && it.web.x.isFinite() })
    check(layout.values.map {it.galaxy.z}.distinct().size>100)
    println("PASS bridge grouping, ambiguity rejection, discovery semantics and 150-node live-layout smoke test")
}
