"""Run once against the attached HTML. Keep generated outputs immutable during native testing."""
from pathlib import Path
import base64,hashlib,json,os
from playwright.sync_api import sync_playwright
ref=Path(__file__).resolve().parents[1]/'reference'
html=ref/'MeshSurvey-Network.html'
assert hashlib.sha256(html.read_bytes()).hexdigest()=='3072cb3c56b7734713b81c93dcb4feb7ff2e1554b79273b46d06412fb59343d7'
def save(name,rows):
 (ref/name).write_text(''.join('\t'.join(str(x) if x is not None else '-' for x in row)+'\n' for row in rows))
with sync_playwright() as p:
 b=p.chromium.launch(executable_path=os.getenv('CHROMIUM'),args=['--disable-gpu'])
 tab=b.new_page()
 tab.goto(html.resolve().as_uri())
 tab.evaluate('document.fonts.ready')
 data=tab.evaluate('data')
 assert data==json.loads((ref/'sample.json').read_text())
 save('edges.tsv',data['edges'])
 save('nodes.tsv',tab.evaluate('N.map(n=>[n.id,n.name,n.role,n.batt,n.id%8,...n.flat,...n.space,...(n.geo||[null,null]),n.geo?elev(...n.geo):0])'))
 checks=[]
 for w,h,tag in [(1280,800,'windows'),(412,892,'phone')]:
  tab.set_viewport_size(dict(width=w,height=h))
  for i,name in enumerate(['web','galaxy','terrain']):
   tab.evaluate('i=>{changeView(i);resize();snapshot(.48,4)}',i)
   tab.wait_for_timeout(100)
   tab.evaluate('snapshot(.48,4)')
   pts=tab.evaluate("points.filter(Boolean).map(p=>[p.i,p.x,p.y,p.r,p.z,p.stem,parseInt(nc(p.i).slice(1),16)])")
   checks.extend([[tag,i,*row] for row in pts])
   for layer,js in [('canvas','C'),('ground','ground')]:
    if layer=='ground' and i!=2:continue
    png=tab.evaluate(js+'.toDataURL()')
    (ref/f'{name}-{tag}-{layer}.png').write_bytes(base64.b64decode(png.split(',')[1]))
 save('projected.tsv',checks)
 save('filters.tsv',tab.evaluate('''()=>{let checks=[]; for(let i=0;i<3;i++){changeView(i)
 for(let k=0;k<4;k++)for(let t=0;t<4;t++)for(let f=0;f<2;f++){
 $('kind').selectedIndex=k;$('age').selectedIndex=t;focus=!!f;makeGraph();
 checks.push([i,k,t,f,show.length,edges.length,degree[0],inbound[0],outbound[0],heard[0],edges.map(e=>e.i).join(',')||'-'])}}
 return checks}'''))
 b.close()
