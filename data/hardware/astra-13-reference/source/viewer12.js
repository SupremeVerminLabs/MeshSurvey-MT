import * as T from 'three'
import {OrbitControls} from 'three/examples/jsm/controls/OrbitControls.js'
import {GLTFLoader} from 'three/examples/jsm/loaders/GLTFLoader.js'
const $=id=>document.getElementById(id),A=DATA.items,stage=$('stage'),scene=new T.Scene(),camera=new T.OrthographicCamera(-1,1,1,-1,.01,3000),model=new T.Group()
let renderer,controls,idx=0,ticket=0,common=false,kit=false,spin=false,baseSpan=80,shadow=[],invalid=true,reverse=false
const draw=()=>invalid=true
try{renderer=new T.WebGLRenderer({antialias:true,alpha:true,preserveDrawingBuffer:true});renderer.setPixelRatio(Math.min(devicePixelRatio,2));stage.append(renderer.domElement);controls=new OrbitControls(camera,renderer.domElement);controls.enablePan=false;controls.minZoom=.4;controls.maxZoom=9;controls.addEventListener('change',draw)}catch(e){renderer=null}
const grid=new T.GridHelper(640,64,0x6996a6,0x527182);grid.material.transparent=true;grid.material.opacity=.29;grid.position.y=-.8
scene.add(grid,model,new T.HemisphereLight(0xf7fbff,0xc7ced5,1.8))
for(const [x,y,z,w] of [[-100,240,110,2.05],[180,60,-150,1.3],[-10,-100,40,.9]]){let light=new T.DirectionalLight(0xfff8ee,w);light.position.set(x,y,z);scene.add(light)}
function size(){
 if(!renderer)return
 let w=stage.clientWidth,h=stage.clientHeight,ratio=w/h,span=common?186:baseSpan,hw=Math.max(span/2,span*ratio*.37)
 renderer.setSize(w,h);Object.assign(camera,{left:-hw,right:hw,top:hw/ratio,bottom:-hw/ratio});camera.updateProjectionMatrix();draw()
}
function reset(){if(!renderer)return;controls.target.set(0,0,0);camera.position.set(110,reverse?-300:300,165);camera.zoom=1;camera.updateProjectionMatrix();controls.update();size()}
function press(id,v){$(id).setAttribute('aria-pressed',v)}
function spread(){const amount=+$('spread').value/100;$('val').textContent=Math.round(100*amount)+'%';for(const [m,y,dy] of shadow)m.position.y=y+dy*amount;draw()}
const base=A.findIndex(a=>a.id==='RAK19007'),choice={CORE:'RAK4631',A:'RAK1906',B:'',C:'',D:'RAK12500',IO:''}
const byId=new Map(A.map(a=>[a.id,a]))
function showSlots(){
 $('slots').replaceChildren()
 for(const slot in choice){
  const row=document.createElement('label'),sel=document.createElement('select')
  row.textContent=slot;sel.id='slot'+slot;row.append(sel);sel.add(new Option('Empty',''))
  for(const b of A)if(b.mounts?.[slot]){
   const o=new Option(b.name,b.id);o.disabled=choice[slot]!==b.id&&Object.values(choice).includes(b.id);sel.add(o)
  }
  sel.value=choice[slot];sel.onchange=()=>{choice[slot]=sel.value;select(base,true);$('slot'+slot).focus({preventScroll:true})}
  $('slots').append(row)
 }
}
async function parse(b){
 let bytes=Uint8Array.from(atob(b.glb),c=>c.charCodeAt(0))
 const raw=await new Response(new Blob([bytes]).stream().pipeThrough(new DecompressionStream('gzip'))).arrayBuffer()
 return new GLTFLoader().parseAsync(raw,'')
}
function dispose(obj){obj.traverse(o=>{if(o.isMesh){o.geometry.dispose();o.material.dispose()}})}
async function select(i,mount=false){
 mode(false);const same=mount&&kit;let token=++ticket;idx=i;kit=mount;if(!same)reverse=false
 const a=A[i],placed=kit?Object.entries(choice).filter(([s,k])=>k):[],parts=[a,...placed.map(([s,k])=>byId.get(k))]
 tray(parts,placed);$('picker').value=i;$('title').textContent=kit?'RAK19007':a.name;$('vendor').textContent=a.vendor.toUpperCase()+'  /  '+(kit?'BUILDER':a.category.toUpperCase())
 let [x,y,z]=a.sourceDimensionsXYZmm
 $('dims').textContent=kit?parts.length+(parts.length===1?' part':' parts'):[x,z,y].map(v=>v.toFixed(2)).join(' × ')
 $('spec').textContent=kit?'Flip to see slots C and D on the underside.':'Overall X × depth × height in mm'
 $('basis').textContent=kit?'VISUAL FIT ONLY':a.modelBasis.toUpperCase()
 $('notes').textContent=kit?'Check clearance, power, pins and firmware.':a.notes
 if(kit&&electrical().warnings.length)$('notes').textContent=electrical().warnings.join(' ');$('slots').hidden=!kit;if(kit)showSlots()
 $('product').href=a.productUrl;$('product').textContent=kit?'View base at RAK ↗':'View manufacturer page ↗'
 ;[...$('catalog').children].forEach((b,n)=>b.setAttribute('aria-pressed',n===i));press('kit',kit)
 $('kit').textContent=kit?'Exit assembly':'Assemble WisBlock'
 if(!same)$('spread').value=0;$('control').hidden=true;shadow=[]
 if(!renderer||!window.DecompressionStream){$('still').src=a.thumb;$('still').hidden=false;$('status').textContent='Static preview · Use a current WebGL browser';$('caption').hidden=true;document.querySelector('nav').hidden=true;$('slots').hidden=!kit;$('status').textContent='Static preview · 3D requires WebGL';return}
 while(model.children.length){const ob=model.children[0];dispose(ob);model.remove(ob)}
 $('status').textContent='Loading geometry…';draw()
 let parsed
 try{parsed=await Promise.all(parts.map(parse))}catch(err){if(token===ticket)$('status').textContent='Unable to display geometry';console.error(err);return}
 if(token!==ticket){parsed.forEach(g=>dispose(g.scene));return}
 parsed.forEach((g,j)=>{
  const root=g.scene
  if(j){let slot=placed[j-1][0];root.applyMatrix4(new T.Matrix4().set(...parts[j].mounts[slot].flat()));shadow.push([root,root.position.y,['C','D'].includes(slot)?-.013:.013])}
  root.traverse(o=>{if(o.isMesh){if(!o.geometry.attributes.normal)o.geometry.computeVertexNormals();o.material.flatShading=true;o.material.side=T.DoubleSide}})
  if(!kit)for(const [name,nodes] of Object.entries(a.groups)){const dy=a.explodeMm[name];if(dy)for(const id of nodes){let o=root.getObjectByName(id);if(o)shadow.push([o,o.position.y,dy/1000])}}
  model.add(root)
 })
 model.scale.setScalar(1000);model.position.set(0,0,0)
 const box=new T.Box3().setFromObject(model),mid=box.getCenter(new T.Vector3()),d=box.getSize(new T.Vector3());model.position.copy(mid).negate();grid.position.y=box.min.y-mid.y-1
 baseSpan=Math.max(24,Math.hypot(d.x,d.z,d.y)*1.32+(kit?15:shadow.length?6:0));$('control').hidden=!shadow.length;spread();reset()
 $('status').textContent=kit?parts.length+' parts · RAK19007':a.meshLabel+' · '+a.tris.toLocaleString()+' triangles'
}
A.forEach((a,i)=>{
 let button=document.createElement('button'),im=new Image(),tag=document.createElement('small')
 im.alt='';im.src=a.thumb;im.loading='lazy';tag.textContent=a.category.toUpperCase()
 button.append(im,tag,document.createTextNode(a.name));button.onclick=()=>{select(i);window.scrollTo(0,0)}
 $('catalog').append(button);$('picker').add(new Option(a.name,i))
})
for(let c of new Set(A.map(a=>a.category)))$('category').add(new Option(c,c))
function filter(){
 let n=0,cat=$('category').value,terms=$('find').value.toLowerCase().trim().split(/\s+/)
 A.forEach((a,i)=>{let hay=[a.id,a.name,a.productTitle,a.category,a.vendor].join(' ').toLowerCase()
 const ok=(!cat||cat===a.category)&&terms.every(q=>hay.includes(q));$('catalog').children[i].hidden=!ok;if(ok)n++})
 $('count').textContent=n+' / '+A.length+' PARTS'
}
$('find').oninput=filter;$('category').onchange=filter;filter()
$('spread').oninput=spread;$('picker').onchange=e=>select(+e.target.value);$('kit').onclick=()=>select(base,!kit)
$('reset').onclick=()=>{reverse=false;$('spread').value=0;spread();reset()}
$('turn').onclick=()=>{spin=!spin;press('turn',spin)}
$('flip').onclick=()=>{reverse=!reverse;reset()}
$('lock').onclick=()=>{common=!common;press('lock',common);reset()}
new ResizeObserver(size).observe(stage)
function frame(){if(spin){controls.autoRotate=true;controls.autoRotateSpeed=1.5;controls.update();controls.autoRotate=false}if(invalid){renderer.render(scene,camera);invalid=false}requestAnimationFrame(frame)}
const {profiles:P,builds}=DATA,mods=A.filter(a=>a.telemetry),elem=(tag,text)=>{let el=document.createElement(tag);el.textContent=text;return el}
const jump=(label,url)=>{let link=elem('a',label+' ↗');link.href=url;link.target='_blank';link.rel='noreferrer noopener';return link}
const btn=(name,func)=>{let b=elem('button',name);b.onclick=func;return b}
let wired=false,trace=null,focus='',bom=[]
function mode(v){
 wired=v;$('wired').hidden=!v;$('bench').hidden=v;$('recipes').hidden=v||!kit
 press('wire',v);press('rak',!v&&kit)
 if(v&&spin){spin=false;press('turn',false)}
}
function preset(slots){
 for(let k in choice)choice[k]=slots[k]||''
 select(base,true)
}
function electrical(){
 const warnings=[]
 if(!choice.CORE)warnings.push('No core selected.')
 if(choice.IO==='RAK13302'&&choice.CORE!=='RAK3401')warnings.push('RAK13302 requires RAK3401. This is a mechanical preview only. Open Solar & AR for the 30 dBm layout.')
 return {manufacturerApproval:false,scope:'Partial rules. Check power, pin sharing and firmware manually.',warnings}
}
function tray(parts,placed){
 const a=parts[0],el=$('tray');mode(false);el.replaceChildren()
 bom=parts.map((a,i)=>({slot:i?placed[i-1][0]:kit?'BASE':'SINGLE',sku:a.id,name:a.name,url:a.productUrl}))
 let n=kit?builds.findIndex(b=>Object.keys(choice).every(k=>(b.slots[k]||'')===choice[k])):-1
 Array.from($('recipes').children).forEach((o,i)=>o.setAttribute('aria-pressed',n===i))
 if(kit){
  const title=elem('div','');title.className='row'
  title.append(elem('small',n<0?'CUSTOM BUILD':builds[n].name.toUpperCase()),elem('p',n<0?(choice.CORE?'Visual placement only. Check conflicts and power needs.':'Select a core to complete this base.'):builds[n].goal))
  el.append(title)
  const validation=electrical()
  if(validation.warnings.length){
   let note=elem('strong',validation.warnings.join(' '));note.style.cssText='width:100%;font-size:15px;color:#ffc387';el.append(note)
   $('notes').textContent=validation.warnings.join(' ')
   if(choice.IO==='RAK13302')el.append(jump('RAK core requirement','https://docs.rakwireless.com/product-categories/wisblock/rak13302/installation-guide/'))
  }
  for(const p of bom){
   let l=jump(p.slot+' · '+p.sku,p.url),im=new Image();im.src=byId.get(p.sku).thumb;im.alt='';l.prepend(im);l.title=p.name+' at RAK';el.append(l)
  }
 }else{
  if(a.telemetry)el.append(btn('Wire this module',()=>{$('sensor').value=a.id;wireView()}))
  if(P.hosts[a.id])el.append(btn('Open '+P.hosts[a.id].name+' pinout',()=>{$('host').value=a.id;wireView()}))
  if(a.mounts)for(let slot in a.mounts)el.append(btn('Place in '+slot,()=>{for(let r in choice)if(choice[r]===a.id)choice[r]='';choice[slot]=a.id;select(base,true)}))
  if(a.id==='RAK19007')el.append(btn('Configure this base',()=>select(base,true)))
  el.append(jump(a.telemetry?'Board layout':'CAD source',a.cadUrl))
 }
}
function exportFile(name,mime,raw){
 let url=URL.createObjectURL(new Blob([raw],{type:mime})),a=elem('a','')
 a.href=url;a.download=name;document.body.append(a);a.click();a.remove();setTimeout(()=>URL.revokeObjectURL(url),3000)
}
function compare(){
 let sensor=byId.get($('sensor').value),other=byId.get($('second').value),warning=$('warning');warning.style.color=''
 if(!other){warning.textContent='Compare assumed addresses before sharing a bus. Check the actual board straps.';return}
 let x=sensor.telemetry.assumedAddress,y=other.telemetry.assumedAddress
 if(x===y){warning.textContent='Address conflict at '+x+'. Use one module or verify a supported alternate address before sharing the bus.';warning.style.color='#ffb09a'}
 else warning.textContent=x+' and '+y+' differ. Verify actual addresses, pull-ups, rail budget and both firmware drivers.'
}
function isolate(l){
 focus=focus===l?'':l
 for(let o of $('diagram').querySelectorAll('[data-net]'))o.style.opacity=focus&&o.dataset.net!==focus?'.12':'1'
 for(let o of $('nets').children)o.setAttribute('aria-pressed',o.dataset.role===focus)
}
function wireView(){
 mode(true)
 let a=byId.get($('sensor').value),key=$('host').value,h=P.hosts[key],t=a.telemetry
 trace=P.connections.find(e=>e.host===key&&e.module===a.id)
 $('diagram').innerHTML=trace.svg;$('diagram').scrollLeft=0
 $('picker').value=A.indexOf(a);[...$('catalog').children].forEach((o,i)=>o.setAttribute('aria-pressed',A[i].id===a.id))
 $('chip').textContent='I²C    /    '+t.assumedAddress+' ASSUMED'
 $('readout').textContent=t.label;$('metric').textContent=t.metrics
 $('scope').textContent=h.note
 $('nets').replaceChildren()
 for(let role of ['V','G','D','C']){
  let [title,col]=P.roles[role],w=trace.wires.find(e=>e.signal===title)
  let row=btn('',()=>isolate(role)),dot=elem('i','');dot.style.background=col
  row.dataset.role=role;row.append(dot,elem('span',title),elem('span',w.hostPad+' '+w.hostLabel),elem('span','→ '+w.sensorLabel))
  row.title=w.sensorHeader+' pin '+w.sensorPin;row.setAttribute('aria-label',title+' '+w.hostPad+' '+w.hostLabel+' to '+w.sensorLabel+' pin '+w.sensorPin)
  $('nets').append(row)
 }
 isolate('')
 $('tip').textContent=t.label.startsWith('INA')?'Logic and supply only. Current readings need a separate, rated measurement circuit.':'Use 3.3 V logic. Check rail capacity and pull-ups. Match pad labels before applying power.'
 const peer=byId.get(t.relatedRAK)
 const pair=$('pair'),desc=elem('div',''),im=new Image(),[w,,d]=peer.sourceDimensionsXYZmm
 im.alt=peer.name;im.src=peer.thumb
 const sameChip=['ada3660','ada4162','ada4831','ada904'].includes(a.id)
 desc.append(elem('small',sameChip?'WISBLOCK   /   SAME SENSOR FAMILY':'WISBLOCK   /   SIMILAR MEASUREMENT'),elem('h2',peer.name),elem('p',t.label+' board '+t.sizeMm.join(' × ')+' mm   ·   '+peer.id+' envelope '+w.toFixed(2)+' × '+d.toFixed(2)+' mm. Compare the modules alone. Baseboard and wiring space are separate.'))
 pair.replaceChildren(im,desc,jump('View at RAK',peer.productUrl))
 $('match').textContent='Explore '+peer.id+' in WisBlock →'
 $('match').onclick=()=>{let slot=Object.keys(peer.mounts)[0];preset({CORE:'RAK4631',[slot]:peer.id});window.scrollTo(0,0)}
 $('refs').replaceChildren(jump('Adafruit #'+a.id.slice(3),a.productUrl),jump('Host pinout',h.sources[0]),jump('EAGLE layout',a.cadUrl),jump('Meshtastic sensor list',P.reference))
 if(key==='v3')$('refs').append(jump('Firmware pins',h.sources[1]),jump('GPIO constants',h.sources[2]))
 $('second').value='';for(let o of $('second').options)o.disabled=o.value===a.id
 compare()
}
for(let key in P.hosts)$('host').add(new Option(P.hosts[key].name,key))
$('second').add(new Option('Choose a second module',''))
for(let a of mods){
 $('sensor').add(new Option('Adafruit '+a.name,a.id));$('second').add(new Option(a.name,a.id))
 $('credit').append(jump(a.telemetry.label,a.cadUrl))
}
for(let b of builds)$('recipes').append(btn(b.name,()=>preset(b.slots)))
$('wire').onclick=()=>{if(!wired&&A[idx].telemetry)$('sensor').value=A[idx].id;if(!wired&&P.hosts[A[idx].id])$('host').value=A[idx].id;wireView()}
$('host').onchange=$('sensor').onchange=wireView;$('second').onchange=compare
$('allnets').onclick=()=>isolate('')
$('rak').onclick=()=>select(base,true)
$('parts').onclick=()=>$('filters').scrollIntoView()
$('viewmod').onclick=()=>select(A.indexOf(byId.get($('sensor').value)))
$('getsvg').onclick=()=>exportFile(trace.diagram,'image/svg+xml',trace.svg)
$('save').onclick=()=>{
 const v={format:'MeshSurvey/13',scope:'Review only. Verify revisions, power, clearance and firmware.'}
 if(wired){
  const {svg,...net}=trace
  v.wiring=net;v.host=P.hosts[net.host];v.parts=[net.host,net.module].map(id=>({sku:id,name:id===net.host?v.host.name:byId.get(id).name,url:byId.get(id).productUrl}))
  v.assumedAddress=byId.get(net.module).telemetry.assumedAddress;v.scope=P.scope
 }else{v.parts=bom;if(kit)v.validation=electrical();if(kit)v.transforms=Object.fromEntries(bom.slice(1).map(p=>[p.slot,byId.get(p.sku).mounts[p.slot]]))}
 exportFile('MeshSurvey-'+(wired?trace.host+'-'+trace.module:A[idx].id)+'.json','application/json',JSON.stringify(v,null,2))
}
if(renderer&&window.DecompressionStream)frame()
select(base,true)

