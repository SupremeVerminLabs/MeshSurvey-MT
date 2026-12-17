"""Standalone JVM verification. Run in this kit, or point --sources to integrated Kotlin sources."""
import argparse,os,hashlib,json,platform,subprocess,urllib.request,tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
root=Path(__file__).resolve().parents[1]
ap=argparse.ArgumentParser()
ap.add_argument('--cache',type=Path,default=Path.home()/'.cache'/'meshsurvey-native-check')
ap.add_argument('--sources',type=Path,help='directory containing the three actual implementation files')
args=ap.parse_args()
cache=args.cache.resolve()
cache.mkdir(exist_ok=True,parents=True)
def require(condition,reason):
 if not condition:raise RuntimeError(reason)
def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
for i,v in json.loads((root/'tools/expected.json').read_text()).items():
 require(sha(root/i)==v,'Changed verification reference or test '+i)
deps=json.loads((root/'tools/jars.json').read_text())
def get(k):
 url,digest=deps[k]
 target=cache/k
 if not target.is_file():
  with urllib.request.urlopen(url,timeout=90) as response:data=response.read()
  require(hashlib.sha256(data).hexdigest()==digest,'Download digest mismatch '+k)
  target.write_bytes(data)
 require(sha(target)==digest,'Cached digest mismatch '+k)
 return str(target)
with ThreadPoolExecutor(6) as ex:cp=os.pathsep.join(ex.map(get,deps))
prod=[root/'src/Network.kt',root/'src/NetworkCanvas.kt',root/'integration/TopologyBridge.kt']
if args.sources:prod=[args.sources.resolve()/p.name for p in prod]
tests=sorted((root/'tests').glob('*.kt'))
with tempfile.TemporaryDirectory() as d:
 out=Path(d)/'classes'
 cmd=['java','-Xmx1500m','-cp',cp,'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect','-classpath',cp,
      '-Xplugin='+str(cache/'kotlin-compose-compiler-plugin-embeddable.jar'),'-d',str(out)]
 for p in prod:print('Source',p.name,sha(p),flush=True)
 subprocess.run(cmd+list(map(str,prod+tests)),check=True,cwd=root)
 suites=['Parity','BridgeCheck']
 if platform.system()=='Linux' and platform.machine() in ('x86_64','amd64'):suites.append('Render')
 else:print('SKIP offscreen Skia rendering (Linux x86_64 test runtime only). Use native builds for UI verification.')
 for suite in suites:
  subprocess.run(['java','-cp',str(out)+os.pathsep+cp,'meshsurvey.ui.network.'+suite+'Kt'],check=True,cwd=root)
print('Standalone checks finished. This is not an app build or an interaction test.')
