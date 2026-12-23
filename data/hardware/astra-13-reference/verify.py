"""Run with Python 3, NumPy, trimesh 4 and Pillow. The optional detail archive can be absent."""
from pathlib import Path
import numpy as np,json,hashlib,trimesh
from PIL import Image
root=Path(__file__).parent
d=root/'hardware'
meta=json.loads((root/'manifest.json').read_text(encoding='utf-8'))
items=json.loads((d/'index.json').read_text(encoding='utf-8'))
assert len(items)==len({i['id'] for i in items})==150
count=0
for a in items:
 k=a['id'];assert a==json.loads((d/(k+'.json')).read_text(encoding='utf-8'))
 assert a['productUrl'].startswith('https://') and '?' not in a['productUrl']
 if 'sourceToCatalogMeters' in a:assert abs(np.linalg.det(np.array(a['sourceToCatalogMeters'])[:3,:3])-1)<1e-8
 for key,n in [('thumbnail',224)]:
  if key=='preview' and not (d/a[key]).exists():continue
  im=Image.open(d/a[key]);assert im.size==(n,n)
  x,y,u,v=im.getchannel('A').getbbox();assert min(x,y,n-u,n-v)>0,(k,x,y,u,v)
 for level,lod in a['lods'].items():
  p=d/lod['file']
  if level!='lite' and not p.exists():continue
  assert hashlib.sha256(p.read_bytes()).hexdigest()==lod['sha256']
  assert p.stat().st_size==lod['bytes']
  mesh=trimesh.load(p,process=False)
  assert set(mesh.graph.nodes_geometry)==set(sum(a['groups'].values(),[]))
  assert all(np.isfinite(m.vertices).all() and len(m.faces) for m in mesh.geometry.values())
  assert sum(len(m.faces) for m in mesh.geometry.values())==lod['triangles']
  delta=max(abs(mesh.extents*1000-a['sourceDimensionsXYZmm']))
  assert delta<.02 and abs(mesh.bounds[0,1])<.00002,(k,level,delta)
  print(k,level,lod['triangles'],'triangles',round(delta,6),'mm max axis error')
  count+=1

 for slot,m in a['mounts'].items():
  assert k in meta['slots'][slot]
  r=np.array(m)
  assert abs(np.linalg.det(r[:3,:3])-1)<1e-8
  assert np.sign(r[1,1])==(-1 if slot in ['C','D'] else 1)
  assert np.allclose(r[3],[0,0,0,1])
for slot,ids in meta['slots'].items():
 assert ids==[a['id'] for a in items if slot in a['mounts']]
print(count,'models checked')

import xml.etree.ElementTree as ET
from collections import Counter
parts={i['id']:i for i in items}
tele=json.loads((root/'telemetry/profiles.json').read_text(encoding='utf-8'))
assert len(tele['connections'])==len(set((r['host'],r['module']) for r in tele['connections']))==30
for link in tele['connections']:
 module=parts[link['module']]
 pinmap=tele['hosts'][link['host']]['ports']
 diagram=ET.parse(root/'telemetry'/link['diagram'])
 assert len(link['wires'])==4
 assert set(w['signal'] for w in link['wires'])=={'SDA','SCL','GND','3V3'}
 pcb=root/'credits/adafruit'/(module['id']+'.brd')
 assert hashlib.sha256(pcb.read_bytes()).hexdigest()==module['boardSha256']
 board=ET.parse(pcb)
 for w in link['wires']:
  role=next(x for x,entry in tele['roles'].items() if entry[0]==w['signal'])
  assert pinmap[role][:2]==[w['hostPad'],w['hostLabel']]
  assert diagram.findall('.//*[@data-net="'+role+'"]')
  net=next(v for v in board.findall('./drawing/board/signals/signal') if v.get('name')==w['sourceNet'])
  assert any(n.get('pad')==str(w['sensorPin']) and n.get('element')==w['sensorHeader'] for n in net.findall('contactref'))
  assert w['sourceNet'].split('_')[0] in {'V':['VCC','5.0V'],'D':['SDA','SDI/SDA'],'C':['SCL','SCK/SCL'],'G':['GND']}[role]
 assert parts[module['telemetry']['relatedRAK']]['mounts']
for build in json.loads((root/'telemetry/builds.json').read_text(encoding='utf-8')):
 for slot,sku in build['slots'].items():assert slot in parts[sku]['mounts']
print('Verified 30 diagrams, 120 lead mappings and four builds')
