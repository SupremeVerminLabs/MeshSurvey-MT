import json,base64
from pathlib import Path as P
s=P(__file__).resolve().parent;d=s.parent;f=d/'field';h=d/'hardware'
variants=[dict(name='22 dBm · standard',parts=['RAK19003','RAK4631']),dict(name='22 dBm · GNSS',parts=['RAK19003','RAK4631','RAK12501'],gps=True),dict(name='30 dBm · high power',parts=['RAK19007','RAK3401','RAK13302'],high=True)]
a={i['id']:i for i in json.load(open(h/'index.json',encoding='utf8'))}
keys=sorted({k for v in variants for k in v['parts'] if k in a})
files={k:h/a[k]['lods']['lite']['file'] for k in keys}
files.update({p.stem:p for p in f.glob('*.glb')})
data=dict(variants=variants,links={k:a[k]['productUrl'] for k in keys},source='https://store.rakwireless.com/products/wismesh-repeater-mini-v2',verifiedByManufacturer=False,proxy='CoreProxy represents RAK3401',units='m',shellMm=[150,100,50],capacityMah=3200)
(f/'variants.json').write_text(json.dumps(data,indent=2),encoding='utf8')
data['models']={k:base64.b64encode(p.read_bytes()).decode() for k,p in files.items()}
html=(s/'field.html').read_text(encoding='utf8').replace('FIELD_JS',(s/'field-bundle.js').read_text(encoding='utf8').replace('</script','<\\/script')).replace('FIELD_DATA',json.dumps(data)).replace('</html>','<!--'+(s/'THREE-LICENSE.txt').read_text()+'--></html>')
(d/'Deployment.html').write_text(html,encoding='utf8')
