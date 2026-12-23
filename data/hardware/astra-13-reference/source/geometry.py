import numpy as np,trimesh as t,shapely.geometry as g
from pathlib import Path as P
from collections import defaultdict
p=P(__file__).resolve().parent.parent/'field';white='e0e5e6';dark='252f38';gray='929ca3';gold='d5ac57';blue='304569'
def rect(x,z,w,d,r):return g.box(x-w/2+r,z-d/2+r,x+w/2-r,z+d/2-r).buffer(r,quad_segs=6)
def make(poly,y,h,c):
 m=t.creation.extrude_polygon(poly,h,engine='earcut')
 m.apply_transform([[1,0,0,0],[0,0,1,y],[0,-1,0,0],[0,0,0,1]]);ms[c].append(m)
def box(x,y,z,w,h,d,c,r=.1):make(rect(x,-z,w,d,min(r,w*.48,d*.48)),y,h,c)
def rod(x,y,z,r,h,c,axis='y'):
 m=t.creation.cylinder(radius=r,height=h,sections=36);m.apply_transform(t.geometry.align_vectors([0,0,1],np.eye(3)['xyz'.index(axis)]));m.apply_translation([x,y,z]);ms[c].append(m)
def save(name):
 s=t.Scene()
 for i,(c,l) in enumerate(ms.items()):
  m=t.util.concatenate(l);m.apply_scale(.001);m.visual=t.visual.TextureVisuals(material=t.visual.material.PBRMaterial(baseColorFactor=[*bytes.fromhex(c),255],roughnessFactor=.49,metallicFactor=.43 if c in (gold,gray) else .08,doubleSided=True))
  s.add_geometry(m,node_name=name+str(i))
 (p/(name+'.glb')).write_bytes(s.export(file_type='glb',include_normals=False));ms.clear()
ms=defaultdict(list);outer=rect(0,0,150,100,10);inner=rect(0,0,144,94,7)
make(outer,0,3,white);make(outer.difference(inner),3,31,white);make(outer.difference(inner),34,1,dark)
for x in [-65,65]:
 for z in [-40,40]:
  make(g.Point(x,z).buffer(4).difference(g.Point(x,z).buffer(1.5)),3,30,white)
rod(-77,15,25,7,5,gray,'x');rod(-80,15,25,5,2,dark,'x');box(-77,21,-5,5,14,22,gray,2);box(-77,23,-20,4,7,15,gray,1);rod(77,23,0,4,6,gold,'x');save('Shell')
make(outer.difference(inner),35,10,white);make(outer,45,4,white);box(0,49,0,142,1,92,dark,7);save('Lid')
for j in [-1,1]:
 for i in range(10):
  x=(i-4.5)*13.45;z=j*21.5
  box(x,0,z,12.9,.3,41,blue,.7)
  for u in range(-3,4):box(x+u*1.55,.3,z,.12,.025,40,'627b99',.02)
  box(x,.33,z,12.6,.02,.36,'9eb1c6')
save('Panel')
rod(0,0,0,5.2,12,dark,'x');rod(3,6,0,5,12,dark)
box(3,11,0,6,151,17,dark,2.8);box(3,14,0,6.1,26,17.1,'363d46',2);save('Blade')
rod(0,10,0,9.3,66,'366999','x')
for j in [-1,1]:rod(j*33,10,0,8,.5,gray,'x')
box(0,17,0,43,2.5,9,'d7dfe3',1);box(-26,17,0,4,2.5,8,'e88961');save('Cell')
for z in [-29,29]:
 q=rect(0,-z,180,15,3)
 for x in [-83,83]:q=q.difference(g.Point(x,-z).buffer(2.6))
 make(q,-5,5,gray)
save('Wall')
for x in [-46,46]:
 box(x,-8,0,19,8,94,gray,2)
 ring=t.creation.annulus(26,27,12);ring.apply_transform(t.geometry.align_vectors([0,0,1],[1,0,0]));ring.apply_translation([x,-34,0]);ms[gray].append(ring)
save('Pole')
box(0,0,0,20,1,30,'283339',.9);box(0,1,0,15,2.3,16,gray,1);save('CoreProxy')
