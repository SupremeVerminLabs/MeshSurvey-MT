"""Run after bundling viewer12.js into app12.js in source/."""
from pathlib import Path as P
import json,base64,gzip,io
from PIL import Image
src=P(__file__).resolve().parent;root=src.parent;d=root/'hardware'
def enc(b):return base64.b64encode(b).decode()
def read(p):return p.read_text(encoding='utf8')
a=json.loads(read(d/'index.json'))
for item in a:
 lod=item['lods']['lite']
 item['glb']=enc(gzip.compress((d/lod['file']).read_bytes(),compresslevel=4,mtime=0))
 item['meshLabel']='Lite';item['tris']=lod['triangles']
 im=Image.open(d/item['thumbnail']);im.thumbnail((246,246));buf=io.BytesIO();im.save(buf,format='WEBP',quality=89)
 item['thumb']='data:image/webp;base64,'+enc(buf.getvalue())
 for key in ('boardData','lods','sourceBoxMm','plug','stepSha256','sourceToCatalogMeters'):item.pop(key,None)
t=root/'telemetry';pr=json.loads(read(t/'profiles.json'))
for x in pr['connections']:x['svg']=read(t/x['diagram'])
data=dict(items=a,profiles=pr,builds=json.loads(read(t/'builds.json')))
template=read(src/'viewer12.html').replace('APPJS',read(src/'app12.js').replace('</script','<\\/script')).replace('</html>','<!--'+read(src/'THREE-LICENSE.txt')+'--></html>')
(root/'MeshSurvey-13-Bench.html').write_text(template.replace('PAYLOAD',json.dumps(data,separators=(',',':')).replace('</','<\\/')),encoding='utf-8')
