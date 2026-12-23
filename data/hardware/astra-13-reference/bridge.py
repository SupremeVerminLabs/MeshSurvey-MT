"""Receive-only Meshtastic field monitor. Run from the extracted folder."""
import argparse,json,threading,time,math,secrets,sys
from pathlib import Path
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
from pubsub import pub
from meshtastic.serial_interface import SerialInterface
from meshtastic.util import findPorts
lock=threading.Lock()
last={}
state='Connecting'
def receive(packet,interface=None,**kwargs):
    t=packet.get('decoded',{}).get('telemetry') or {}
    metrics={}
    for group in ['environmentMetrics','deviceMetrics','powerMetrics','airQualityMetrics']:
        for k,v in (t.get(group) or {}).items():
            if type(v) in (int,float) and math.isfinite(v):metrics[k]=round(v,4)
    if metrics:
        with lock:
            last.clear()
            last.update(source=str(packet.get('fromId',packet.get('from','unknown'))),at=time.time(),metrics=metrics)
def lost(**kwargs):
    global state
    state='Connection lost · restart the bridge'
def snapshot():
    with lock:
        if not last:return {'state':state,'metrics':{}}
        dt=max(0,int(time.time()-last['at']))
        return dict(state=f"{state} · {last['source']} · {dt}s ago"+(' · stale' if dt>300 else ''),metrics=last['metrics'])
def main():
    global state
    ap=argparse.ArgumentParser();ap.add_argument('--port');ap.add_argument('--sample',action='store_true');args=ap.parse_args()
    device=None
    if args.sample:
        state='Bridge test only'
        receive({'fromId':'example','decoded':{'telemetry':{'environmentMetrics':{'temperature':21.8,'relativeHumidity':43}}}})
    else:
        ports=findPorts(True) if not args.port else [args.port]
        if len(ports)!=1:sys.exit(f'Found {ports}. Connect one Meshtastic radio or specify --port COM5 or the correct port.')
        pub.subscribe(receive,'meshtastic.receive')
        pub.subscribe(lost,'meshtastic.connection.lost')
        device=SerialInterface(devPath=ports[0],timeout=30)
        info=device.getMyNodeInfo() or {}
        state='USB '+str(ports[0])+' · '+str((info.get('user') or {}).get('hwModel','Meshtastic'))
    route='/'+secrets.token_urlsafe(20)+'/'
    page=Path(__file__).with_name('Deployment.html').read_bytes()
    class Handler(BaseHTTPRequestHandler):
        def log_message(self,*args):pass
        def do_GET(self):
            if self.headers.get('Host')!=address or self.path not in (route,route+'telemetry'):return self.send_error(404)
            data=page if self.path==route else json.dumps(snapshot()).encode()
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8' if self.path==route else 'application/json')
            self.send_header('Cache-Control','no-store')
            self.send_header('Referrer-Policy','no-referrer')
            self.send_header('Content-Length',str(len(data)))
            self.end_headers();self.wfile.write(data)
    with ThreadingHTTPServer(('127.0.0.1',0),Handler) as http:
        address='127.0.0.1:'+str(http.server_port)
        print('http://'+address+route,flush=True)
        try:http.serve_forever()
        except KeyboardInterrupt:pass
        finally:
            if device:device.close()
if __name__=='__main__':main()
