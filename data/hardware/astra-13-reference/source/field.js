import * as T from 'three'
import {OrbitControls} from 'three/examples/jsm/controls/OrbitControls.js'
import {GLTFLoader} from 'three/examples/jsm/loaders/GLTFLoader.js'
import {GLTFExporter} from 'three/examples/jsm/exporters/GLTFExporter.js'
const $=k=>document.getElementById(k),scene=new T.Scene(),rig=new T.Group(),cam=new T.PerspectiveCamera(34,1,.001,20),r=new T.WebGLRenderer({alpha:true,antialias:true})
r.setPixelRatio(Math.min(2,devicePixelRatio));r.xr.enabled=true;$('stage').append(r.domElement)
const ctrl=new OrbitControls(cam,r.domElement);ctrl.enablePan=false;ctrl.minDistance=.08;ctrl.maxDistance=1.2
scene.add(rig,new T.HemisphereLight(0xffffff,0xb9d0ea,1.85))
for(let [x,y,z,p] of [[2,5,2,2.1],[-3,2,-3,1.25]]){let l=new T.DirectionalLight(0xfff6ec,p);l.position.set(x,y,z);scene.add(l)}
let mesh={},items=[],hide=false,report={},power={},source,reading=null,reticle=null,hit=null
const cfg=()=>ASSETS.variants[+$('config').value]
function home(){ctrl.target.set(0,.079,0);cam.position.set(-.30,.307,.37);ctrl.update()}
function resize(){if(r.xr.isPresenting)return;let {clientWidth:w,clientHeight:h}=$('stage');cam.aspect=w/h;cam.fov=cam.aspect<1?46:34;cam.updateProjectionMatrix();r.setSize(w,h);dirty=true}
new ResizeObserver(resize).observe($('stage'));home();$('home').onclick=home
function draw(){
 if(!mesh.Shell)return
 rig.clear();items=[];let v=cfg(),m=$('mount').value,shift=+$('shift').value
 function add(k,x,y,z,g){let obj=mesh[k].clone();obj.name=k;obj.position.set(x*.001,y*.001,z*.001);obj.visible=true;rig.add(obj);items.push({k,obj,y:y*.001,g})}
 add('Shell',0,0,0,0);add('Lid',0,0,0,65);add('Panel',0,50,0,88);add('Blade',84,23,0,0);add('Cell',0,4,shift,21)
 if(m)add(m,0,0,0,-25)
 if(v.high){add('RAK19007',-6,8,-15,15);add('CoreProxy',-14,22,-15,39);add('RAK13302',26,20,-13,39)}
 else{add('RAK19003',0,10,-15,15);add('RAK4631',3,19,-15,39);if(v.gps)add('RAK12501',-11,6,-15,6)}
 rig.position.set(0,0,0);rig.quaternion.identity();rig.updateMatrixWorld(true)
 let group=items.filter(i=>!['Blade','Shell','Lid','Panel','Wall','Pole'].includes(i.k)),issues=[]
 const bounds=o=>new T.Box3().setFromObject(o.obj,true),cell=bounds(group[0])
 for(let item of group){let b=bounds(item)
 if(item.k!=='Cell'&&b.intersectsBox(cell))issues.push('Cell overlaps '+item.k+' bounds')
 if(b.min.y<.003||b.max.y>.045||b.min.z<-.047||b.max.z>.047||b.min.x<-.072||b.max.x>.072)issues.push(item.k+' outside estimated cavity')}
 let total=new T.Box3().setFromObject(rig,true),dims=total.getSize(new T.Vector3()).multiplyScalar(1000).toArray().map(Math.round)
 report={variant:v,cellOffsetMm:shift,mount:m||'None',boundsXYZmm:dims,estimated:true,issues}
 $('check').textContent=shift+' mm · '+(issues.join(' · ')||'No cell or cavity conflict detected in this estimate')
 $('limits').textContent='Overall estimate X × Y × Z • '+dims.join(' × ')+' mm'+(v.high?' · RAK3401 shown as a placeholder.':'')
 $('parts').replaceChildren()
 for(let k of v.parts){let a=document.createElement(ASSETS.links[k]?'a':'span');a.textContent=k+' ';if(ASSETS.links[k]){a.href=ASSETS.links[k];a.target='_blank';a.rel='noopener'}$('parts').append(a)}
 pose()
}
function pose(){dirty=true;for(let {k,obj,y,g} of items){obj.position.y=y+g*.001*+$('explode').value/100;obj.visible=!(hide&&['Panel','Lid'].includes(k))}}
function lid(){hide=!hide;$('cut').textContent=hide?'Replace lid':'Remove lid';pose()}
$('cut').onclick=lid;$('explode').oninput=pose;$('shift').oninput=draw;$('mount').onchange=draw
ASSETS.variants.forEach((v,i)=>$('config').add(new Option(v.name,i)))
$('config').onchange=()=>{draw();calc()}
function save(file,bytes,type){let a=document.createElement('a');a.download=file;a.href=URL.createObjectURL(new Blob([bytes],{type}));a.click();setTimeout(()=>URL.revokeObjectURL(a.href),5000)}
$('glb').onclick=async()=>{let g=rig.clone();g.userData=report;save('Mini-V2-estimate.glb',await new GLTFExporter().parseAsync(g,{binary:true}),'model/gltf-binary')}
$('save').onclick=()=>save('Deployment.json',JSON.stringify({assembly:report,assumptions:power,latest:reading},null,2),'application/json')
const fields=[['capacity','Battery mAh',3200,1,100000],['voltage','Nominal V',3.7,.1,60],['usable','Usable %',80,1,100],['idle','Idle mA',16,0,10000],['active','Active mA',130,0,10000],['duty','Active %',1,0,100],['panel','Panel W',1,0,500],['sun','Peak sun h',4,0,24],['yieldPct','Solar yield %',65,0,100]]
for(let [id,title,n,min,max] of fields){let l=document.createElement('label');l.textContent=title;let i=document.createElement('input');Object.assign(i,{id,type:'number',step:'any',value:n,min,max,required:true});l.append(i);$('numbers').append(l);i.oninput=calc}
function calc(){
 let a={};$('graph').replaceChildren();$('detail').textContent=''
 for(let [id] of fields){if(!$(id).checkValidity()){power=null;$('result').textContent='Check '+id+' range';return}a[id]=+$(id).value}
 let I=a.idle+(a.active-a.idle)*a.duty/100,load=I*a.voltage*.024,gain=a.panel*a.sun*a.yieldPct/100,stored=a.capacity*a.voltage*a.usable/100000,net=gain-load
 power={...a,meanMa:I,dailyLoadWh:load,dailyHarvestWh:gain,usableWh:stored,netWh:net}
 $('result').textContent=(net>=0?'+':'')+net.toFixed(2)+' Wh/day · '+I.toFixed(1)+' mA average'
 $('result').style.color=net<0?'#ffad86':'#7ef5cd'
 $('graph').innerHTML=[['Use',load,'#fba582'],['Solar',gain,'#6ff1cb']].map(([l,n,c],i)=>'<g transform="translate(0 '+i*34+')"><text fill="white" y="19">'+l+'</text><rect x="58" y="4" height="18" rx="4" width="'+(315*n/Math.max(.001,gain,load))+'" fill="'+c+'"/><text x="390" y="19" fill="white">'+n.toFixed(2)+' Wh</text></g>').join('')
 $('detail').textContent=stored.toFixed(2)+' Wh usable · '+(load?(stored/load).toFixed(1)+' days without sun':'zero load')+' · '+(a.sun*a.yieldPct?(load*100/a.sun/a.yieldPct).toFixed(2)+' W break-even panel':'no solar input')+'. Inputs stay manual across variants. Excludes charge limits and peak effects.'
}
calc()
function stop(){clearInterval(source);source=null;$('listen').textContent='Listen locally';reading=null;$('feed').textContent='';$('live').textContent='Disconnected'}
function show(v){reading=v;$('live').textContent=v.state;$('feed').textContent=Object.entries(v.metrics||{}).map(([k,n])=>k+'   '+n).join('\n')}
$('demo').onclick=()=>{stop();show({state:'Sample only · BME680',metrics:{temperature:'21.8 °C',relativeHumidity:'43 %',barometricPressure:'1009 hPa'}})}
$('listen').onclick=()=>{
 if(source){stop();return}
 stop();if(location.hostname!=='127.0.0.1'){$('live').textContent='Open the link printed by bridge.py first.';return}
 async function tick(){try{let response=await fetch('./telemetry',{cache:'no-store'});let v=await response.json();if(source)show(v)}catch{stop();$('live').textContent='Bridge unavailable'}}
 source=setInterval(tick,2500);$('listen').textContent='Disconnect';tick()
}
async function ar(){
 if(!navigator.xr){$('arstate').textContent='WebXR unavailable. Use a compatible HTTPS page on Android.';$('ar').textContent='AR unavailable';return}
 try{
 let session=await navigator.xr.requestSession('immersive-ar',{requiredFeatures:['hit-test']})
 session.addEventListener('end',()=>{hit?.cancel();hit=null;scene.remove(reticle);rig.visible=true;ctrl.enabled=true;draw();resize();home()})
 r.xr.setReferenceSpaceType('local');await r.xr.setSession(session);ctrl.enabled=false
 $('explode').value=0;if(hide)lid();pose();rig.visible=false
 reticle=new T.Mesh(new T.RingGeometry(.065,.07,40).rotateX(-Math.PI/2),new T.MeshBasicMaterial({color:0x68efbd}));reticle.matrixAutoUpdate=false;reticle.visible=false;scene.add(reticle)
 hit=await session.requestHitTestSource({space:await session.requestReferenceSpace('viewer')})
 session.addEventListener('select',()=>{if(!reticle.visible)return;rig.position.setFromMatrixPosition(reticle.matrix);rig.position.y+=$('mount').value==='Pole'?.061:$('mount').value==='Wall'?.005:0;rig.visible=true})
 }catch(e){r.xr.getSession()?.end();$('ar').textContent='AR unavailable';$('arstate').textContent=e.message}
}
$('ar').onclick=ar
let dirty=true;ctrl.addEventListener("change",()=>dirty=true);r.setAnimationLoop((_,f)=>{if(!f&&!dirty)return;dirty=false;if(hit&&f){let pose=f.getHitTestResults(hit)[0]?.getPose(r.xr.getReferenceSpace());reticle.visible=!!pose&&pose.transform.matrix[5]>.9;if(reticle.visible)reticle.matrix.fromArray(pose.transform.matrix)}r.render(scene,cam)})
Promise.all(Object.entries(ASSETS.models).map(async([k,s])=>{const raw=Uint8Array.from(atob(s),c=>c.charCodeAt(0));let m=(await new GLTFLoader().parseAsync(raw.buffer,'')).scene;m.traverse(o=>{if(o.isMesh){if(!o.geometry.attributes.normal)o.geometry.computeVertexNormals();o.material.flatShading=true}});mesh[k]=m})).then(draw)
