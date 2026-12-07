#!/usr/bin/env python3
"""Graphite HTTPS control plane for WDTT Plus' authenticated local admin socket.
Never proxies VPN traffic. Does not edit WDTT's database or restart its service.
Subscription URLs are bearer secrets. Graphite metadata is root-only.
"""
import base64, hashlib, hmac, http.server, json, os, pathlib, secrets
import socket, socketserver, ssl, threading, time, urllib.parse, re
import urllib.request, urllib.error
from graphite_vk import Broker, BrokerError

ROOT=pathlib.Path(os.environ.get('GRAPHITE_CONTROL_DIR','/etc/graphite-control'))
DB=pathlib.Path(os.environ.get('GRAPHITE_WDTT_DB','/etc/wdtt/passwords.json'))
SOCKET=os.environ.get('GRAPHITE_WDTT_SOCKET','/run/wdtt/admin.sock')
NATIVE_HTTPS=os.environ.get('GRAPHITE_NATIVE_HTTPS')=='1'
STATE_LOCK=threading.RLock()
NATIVE_LIMIT=threading.BoundedSemaphore(4)
FAILURES={}
ADMIN_VPN_LOCK=threading.Lock()
VK_BROKER=Broker(ROOT)

class ApiError(Exception):
    def __init__(self,status,message):self.status=status;self.message=message

def read_state():
    try:return json.loads((ROOT/'subscriptions.json').read_text())
    except FileNotFoundError:return {}

def save_state(data):
    tmp=ROOT/('.state-'+secrets.token_hex(8))
    try:
        fd=os.open(str(tmp),os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
        with os.fdopen(fd,'w') as f:json.dump(data,f);f.flush();os.fsync(f.fileno())
        os.replace(str(tmp),str(ROOT/'subscriptions.json'))
        fd=os.open(str(ROOT),os.O_RDONLY);os.fsync(fd);os.close(fd)
    finally:
        try:tmp.unlink()
        except FileNotFoundError:pass

def native(args):
    if not NATIVE_LIMIT.acquire(timeout=2):raise ApiError(503,'Server busy; retry shortly')
    try:
        # Only the main password is loaded; it never leaves the local Unix socket.
        main=json.loads(DB.read_text()).get('main_password','')
        if not main:raise ApiError(503,'Local administrator authentication unavailable')
        with socket.socket(socket.AF_UNIX,socket.SOCK_STREAM) as s:
            s.settimeout(12);s.connect(SOCKET)
            s.sendall(json.dumps({'main_password':main,'args':args}).encode()+b'\n')
            buf=bytearray()
            while len(buf)<4*1024*1024:
                part=s.recv(32768)
                if not part:break
                buf.extend(part)
                if b'\n' in part:break
            response=json.loads(buf)
        if not response.get('ok'):raise ApiError(400,'WDTT rejected the operation; check client settings')
        return response
    except (OSError,ValueError,KeyError):raise ApiError(503,'WDTT local administration unavailable')
    finally:NATIVE_LIMIT.release()

def native_https(method,path,form=None,host=''):
    # The address is fixed to loopback, never from user input; trust only own certificate.
    context=ssl.create_default_context(cafile='/etc/wdtt/admin.crt')
    context.check_hostname=False
    token=pathlib.Path('/etc/wdtt/admin.token').read_text().strip()
    headers={'Authorization':'Bearer '+token,'Content-Type':'application/x-www-form-urlencoded'}
    if host:headers['Host']=host
    request=urllib.request.Request('https://127.0.0.1:56004'+path,
        data=urllib.parse.urlencode(form or {}).encode() if method=='POST' else None,headers=headers,method=method)
    # Disable redirects so the bearer token never follows a location header.
    opener=urllib.request.build_opener(urllib.request.HTTPSHandler(context=context),__import__('graphite_vk').NoRedirect())
    try:
        with opener.open(request,timeout=12) as response:
            raw=response.read(4194305)
            if len(raw)>4194304:raise ApiError(502,'Native response too large')
            return json.loads(raw)
    except urllib.error.HTTPError as e:
        raise ApiError(e.code if e.code in (400,401,403,404,409,410,429) else 502,'Native administration rejected operation')
    except (OSError,ValueError):raise ApiError(503,'Native administration unavailable')

def normalized(entry,meta):
    password=entry['password']
    if password not in meta:meta[password]={'token':secrets.token_hex(32),'calls':3,'workers':4}
    m=meta[password]
    return dict(password=password,label=entry.get('label',''),vk_hash=entry.get('vk_hash',''),ports=entry.get('ports','56000,56001,9000'),max_devices=1,
        device_ids=[entry['device_id']] if entry.get('device_id') and entry['device_id']!='-' else [],expires_at=entry.get('expires_at',0),
        is_deactivated=bool(entry.get('is_deactivated',False) or entry.get('status')=='deactivated'),
        down_bytes=entry.get('down_bytes',0),up_bytes=entry.get('up_bytes',0),active_devices=1 if entry.get('online',False) else 0,
        call_limit=m['calls'],workers_per_call=m['workers'],subscription_token=m['token'])

def all_entries():return native(['list']).get('passwords',[])
def find_entry(password):
    for e in all_entries():
        if hmac.compare_digest(e.get('password',''),password):return e
    raise ApiError(404,'Client not found')

def integer(form,key,default,maximum):
    try:n=int(form.get(key,str(default)))
    except (ValueError,TypeError):raise ApiError(400,'Invalid '+key)
    if not 1<=n<=maximum:raise ApiError(400,'Invalid '+key)
    return n

def dispatch_legacy(method,path,form=None,host=''):
    form=form or {}
    with STATE_LOCK:
        meta=read_state()
        if path.startswith('/sub/'):
            token=path[5:]
            if method!='GET' or len(token)!=64:raise ApiError(404,'Subscription not found')
            match=next(((p,m) for p,m in meta.items() if hmac.compare_digest(str(m.get('token','')),token)),None)
            if not match:raise ApiError(404,'Subscription not found')
            password,m=match;e=normalized(find_entry(password),meta)
            if e['is_deactivated'] or (e['expires_at']>0 and e['expires_at']<=time.time()):raise ApiError(410,'Subscription expired or disabled')
            # Advertise the same authenticated HTTPS host, never a request-supplied port.
            public_host=host.rsplit(':',1)[0] if ':' in host and not host.endswith(']') else host
            ports=str(e['ports']).split(',');dtls=int(ports[0]) if ports and ports[0].isdigit() else 56000
            return dict(subscriptionName=e['label'],version=1,callLimit=m['calls'],workersPerCall=m['workers'],expiresAt=e['expires_at'],profiles=[dict(name=e['label'],peer=public_host+':'+str(dtls),vkHashes=','.join(e['vk_hash'].split(',')[:m['calls']]),workersPerHash=m['workers'],listenPort=9000,password=password)])
        if method=='GET' and path=='/admin/info':return dict(feature='graphite-subscription-v1',version='1.1.0',mode='wdtt-local-bridge',workerBudgetEnforced=False,maxDevices=1)
        if method=='GET' and path=='/admin/passwords':
            result=[normalized(e,meta) for e in all_entries()];save_state(meta);return {'passwords':result}
        if method!='POST':raise ApiError(405,'Method not allowed')
        if path in ('/admin/passwords','/admin/passwords/update'):
            password=form.get('password','')
            old=find_entry(password) if path.endswith('/update') else None
            prior=meta.get(password,{'calls':3,'workers':4})
            calls=integer(form,'call_limit',prior['calls'],10);workers=integer(form,'workers_per_call',prior['workers'],8)
            if integer(form,'max_devices',1,10)!=1:raise ApiError(400,'This WDTT version binds one device per access')
            label=form.get('label',old.get('label','') if old else '')[:80]
            hashes=form.get('vk_hash',old.get('vk_hash','') if old else '')
            if not hashes.strip() or len(hashes)>16000:raise ApiError(400,'VK call links are required')
            if old:
                result=native(['update-client','--password',password,'--label',label,'--vk-hash',hashes,'--ports',old.get('ports','56000,56001,9000')])
            else:
                days=integer(form,'days',30,365)
                result=native(['create','--days',str(days),'--label',label,'--vk-hash',hashes])
                password=result['password']['password']
            m=meta.setdefault(password,{'token':secrets.token_hex(32)})
            m.update(calls=calls,workers=workers);save_state(meta)
            return normalized(result.get('password') or find_entry(password),meta)
        suffix=path.removeprefix('/admin/passwords/')
        if suffix in ('activate','deactivate','delete','unbind-device'):
            password=form.get('password','');find_entry(password)
            command='unbind' if suffix=='unbind-device' else suffix
            result=native([command,'--password',password])
            if command=='delete':meta.pop(password,None);save_state(meta);return {'ok':True}
            return normalized(result.get('password') or find_entry(password),meta)
        raise ApiError(404,'Not found')

def subscription_snapshot(token):
    if not re.fullmatch(r'[0-9a-f]{64}',token):raise ApiError(404,'Subscription not found')
    if NATIVE_HTTPS:
        result=native_https('GET','/sub/'+token)
        profiles=result.get('profiles') or []
        if not profiles:raise ApiError(409,'VK_CALLS_NOT_ASSIGNED')
        profile=profiles[0]
        calls=int(result['callLimit']);workers=int(result['workersPerCall'])
        hashes=[h.strip() for h in profile.get('vkHashes','').split(',') if re.fullmatch(r'[A-Za-z0-9_-]{16,1024}',h.strip())]
        return profile['password'],list(dict.fromkeys(hashes))[:calls],calls,workers
    with STATE_LOCK:
        meta=read_state()
        match=next(((p,m) for p,m in meta.items() if hmac.compare_digest(str(m.get('token','')),token)),None)
        if not match:raise ApiError(404,'Subscription not found')
        password,m=match;e=normalized(find_entry(password),meta)
        if e['is_deactivated'] or (e['expires_at']>0 and e['expires_at']<=time.time()):raise ApiError(410,'Subscription expired or disabled')
        hashes=[]
        for raw in e['vk_hash'].split(','):
            h=raw.strip()
            if h.startswith('https://'):
                url=urllib.parse.urlsplit(h)
                if url.hostname not in ('vk.com','vk.ru','m.vk.com','m.vk.ru'):continue
                h=url.path.split('/call/join/',1)[-1].strip('/')
            if re.fullmatch(r'[A-Za-z0-9_-]{16,1024}',h) and h not in hashes:hashes.append(h)
        return password,hashes[:m['calls']],m['calls'],m['workers']

def assigned_call_hashes(entries):
    hashes=set()
    for entry in entries:
        for value in entry.get('vk_hash','').split(','):
            value=value.strip()
            if not value:continue
            if value.startswith('https://'):
                url=urllib.parse.urlsplit(value)
                if url.hostname not in ('vk.com','vk.ru','m.vk.com','m.vk.ru') or '/call/join/' not in url.path:
                    raise ApiError(409,'VK_CALL_ASSIGNMENT_UNAVAILABLE')
                value=url.path.split('/call/join/',1)[1].strip('/')
            if not re.fullmatch(r'[A-Za-z0-9_-]{16,1024}',value):raise ApiError(409,'VK_CALL_ASSIGNMENT_UNAVAILABLE')
            hashes.add(value)
    return hashes

def cleanup_unused_calls():
    # Same lock as administrator self-access preparation: never finish a pending
    # self-access hash while native access creation is in progress.
    if not ADMIN_VPN_LOCK.acquire(blocking=False):raise ApiError(503,'VK_BROKER_BUSY')
    try:
        with STATE_LOCK:
            entries=native_https('GET','/admin/passwords').get('passwords',[]) if NATIVE_HTTPS else all_entries()
            assigned=assigned_call_hashes(entries)
            pending=VK_BROKER._read('admin-vpn.json') or {}
            assigned.update(pending.get('hashes',[]))
            owned=VK_BROKER._read('vk-owned-calls.json') or []
            unused=[e['hash'] for e in owned if e['hash'] not in assigned]
            if not unused:return {'finished':0,'remaining':0}
            result=VK_BROKER.finish_calls(unused[:10])
            count=len(result['finished'])
            return {'finished':count,'remaining':max(0,len(unused)-count)}
    finally:ADMIN_VPN_LOCK.release()

def prepare_admin_vpn():
    if not ADMIN_VPN_LOCK.acquire(blocking=False):raise ApiError(503,'VK_BROKER_BUSY')
    try:
        state=VK_BROKER.status()
        if not state['configured']:raise ApiError(409,'VK_ADMIN_LOGIN_REQUIRED')
        if state.get('needsReauth'):raise ApiError(409,'VK_REAUTH_REQUIRED')
        if state.get('retryAfter',0)>0:raise ApiError(429,'VK_RATE_LIMITED')
        record=VK_BROKER._read('admin-vpn.json') or {}
        entry=None
        if record.get('password'):
            try:
                if NATIVE_HTTPS:
                    entry=next((e for e in native_https('GET','/admin/passwords').get('passwords',[]) if e['password']==record['password']),None)
                else:
                    with STATE_LOCK:
                        meta=read_state();entry=normalized(find_entry(record['password']),meta);save_state(meta)
            except ApiError as e:
                if e.status!=404:raise
        if entry:
            if entry.get('is_deactivated'):raise ApiError(410,'ADMIN_VPN_DISABLED')
            expires=entry.get('expires_at',0)
            if expires and expires<=time.time():raise ApiError(410,'ADMIN_VPN_EXPIRED')
            token=entry.get('subscription_token','')
            if not re.fullmatch(r'[0-9a-f]{64}',token):raise ApiError(503,'ADMIN_VPN_ACCESS_UNAVAILABLE')
            return {'subscriptionToken':token}
        # Persist the created hash before the native access write. A retry reuses it.
        hashes=record.get('hashes') or VK_BROKER.create_calls(1)['hashes']
        record['hashes']=hashes;VK_BROKER._write('admin-vpn.json',record)
        form=dict(label='Мой VPN · администратор',vk_hash=','.join(hashes),call_limit='1',workers_per_call='4',max_devices='1',days='365')
        if NATIVE_HTTPS:entry=native_https('POST','/admin/passwords',form)
        else:entry=dispatch_legacy('POST','/admin/passwords',form)
        token=entry.get('subscription_token','')
        if not re.fullmatch(r'[0-9a-f]{64}',token):raise ApiError(503,'ADMIN_VPN_ACCESS_UNAVAILABLE')
        record.update(password=entry['password']);VK_BROKER._write('admin-vpn.json',record)
        return {'subscriptionToken':token}
    finally:ADMIN_VPN_LOCK.release()

def dispatch(method,path,form=None,host=''):
    form=form or {}
    try:
        if path=='/admin/vk/calls/cleanup' and method=='POST':return cleanup_unused_calls()
        if path=='/admin/vk/vpn/prepare' and method=='POST':return prepare_admin_vpn()
        if path=='/admin/vk/status' and method=='GET':return VK_BROKER.status()
        if path=='/admin/vk/session' and method=='POST':return VK_BROKER.save_session(form)
        if path=='/admin/vk/logout' and method=='POST':return VK_BROKER.forget_session()
        if path=='/admin/vk/calls' and method=='POST':return VK_BROKER.create_calls(integer(form,'count',1,10))
        if path=='/admin/vk/calls/finish' and method=='POST':
            hashes=[h for h in form.get('hashes','').split(',') if h]
            # Explicitly refuse calls that remain assigned to any access, including paused ones.
            entries=(native_https('GET','/admin/passwords').get('passwords',[]) if NATIVE_HTTPS else all_entries())
            assigned=assigned_call_hashes(entries)
            if assigned.intersection(hashes):raise ApiError(409,'VK_CALL_STILL_ASSIGNED')
            return VK_BROKER.finish_calls(hashes)
        if path.startswith('/sub/') and path.endswith('/turn'):
            if method!='POST':raise ApiError(405,'Method not allowed')
            token=path[5:-5];password,hashes,calls,workers=subscription_snapshot(token)
            hashes=[h for h in hashes if not h.startswith('graphite_teams_guest')]
            if not hashes:raise ApiError(409,'VK_CALLS_NOT_ASSIGNED')
            requested=form.get('hash','')
            if requested:
                if requested not in hashes:raise ApiError(403,'VK_CALL_NOT_ASSIGNED')
                hashes=[requested]
            credentials=VK_BROKER.credentials(hashes,force=True) if form.get('refresh')=='1' else VK_BROKER.credentials(hashes)
            # Recheck revocation and assignment after outbound network calls.
            password2,current,_,_=subscription_snapshot(token)
            if password2!=password:raise ApiError(410,'Subscription changed')
            credentials={h:c for h,c in credentials.items() if h in current}
            if not credentials:raise ApiError(409,'VK_CALLS_NOT_ASSIGNED')
            requested_count=len([h for h in hashes if h in current])
            return dict(requestedCalls=requested_count,readyCalls=len(credentials),
                degraded=len(credentials)<requested_count,version=1,feature='server-vk-v1',callLimit=calls,workersPerCall=workers,
                expiresAt=min(c['expiresAt'] for c in credentials.values()),hashes=credentials)
        if NATIVE_HTTPS:
            allowed=path=='/admin/info' or path=='/admin/passwords' or path in ('/admin/passwords/update','/admin/passwords/activate','/admin/passwords/deactivate','/admin/passwords/delete','/admin/passwords/unbind-device') or re.fullmatch(r'/sub/[0-9a-f]{64}',path)
            if not allowed:raise ApiError(404,'Not found')
            with STATE_LOCK:result=native_https(method,path,form,host)
        else:result=dispatch_legacy(method,path,form,host)
        if method=='GET' and path.startswith('/sub/'):
            result.update(turnBroker='server-vk-v1',vkManagedBy='server')
        if method=='GET' and path=='/admin/info':result.update(serverVk=True,version='1.2.2')
        return result
    except BrokerError as e:raise ApiError(e.status,e.code)

class Handler(http.server.BaseHTTPRequestHandler):
    server_version='Graphite';sys_version='';protocol_version='HTTP/1.0'
    def log_message(self,*args):pass # Tokens, URLs, headers and passwords never enter logs.
    def setup(self):self.request.settimeout(15);super().setup()
    def answer(self,status,data):
        payload=json.dumps(data,separators=(',',':')).encode()
        self.send_response(status);self.send_header('Content-Type','application/json; charset=utf-8')
        self.send_header('Cache-Control','no-store, private');self.send_header('Referrer-Policy','no-referrer')
        self.send_header('X-Content-Type-Options','nosniff');self.send_header('Content-Length',str(len(payload)))
        self.send_header('Connection','close');self.end_headers();self.wfile.write(payload)
    def execute(self):
        try:
            if len(self.path)>8192:raise ApiError(414,'URL too long')
            path=urllib.parse.urlsplit(self.path).path
            if not path.startswith('/sub/'):
                ip=self.client_address[0];now=time.monotonic()
                with STATE_LOCK:
                    failed=[t for t in FAILURES.get(ip,[]) if now-t<60]
                    expected='Bearer '+(ROOT/'admin.token').read_text().strip()
                    if not hmac.compare_digest(self.headers.get('Authorization',''),expected):
                        # A shared encrypted relay must not let invalid tokens lock out valid administrators.
                        if len(failed)>=8:raise ApiError(429,'Retry later')
                        if len(FAILURES)>2048:FAILURES.clear()
                        FAILURES[ip]=failed+[now];raise ApiError(401,'Unauthorized')
            size=int(self.headers.get('Content-Length','0'))
            if size<0 or size>65536:raise ApiError(413,'Request too large')
            form={k:v[-1] for k,v in urllib.parse.parse_qs(self.rfile.read(size).decode(),max_num_fields=32).items()} if size else {}
            result=dispatch(self.command,path,form,self.headers.get('Host',''))
            self.answer(200,result)
        except ApiError as e:self.answer(e.status,{'error':e.message})
        except (OSError,ValueError,KeyError,TypeError):self.answer(500,{'error':'Operation unavailable; no credentials were returned'})
    def do_CONNECT(self):
        # Fixed loopback SSH only; requires control bearer AND independent SSH authentication.
        self.close_connection=True
        try:
            expected='Bearer '+(ROOT/'admin.token').read_text().strip()
            if self.path!='/admin/ssh' or not hmac.compare_digest(self.headers.get('Authorization',''),expected):
                self.answer(403,{'error':'Forbidden'});return
            import select
            with socket.create_connection(('127.0.0.1',22),timeout=10)as upstream:
                self.send_response(200,'Connection Established');self.end_headers();self.wfile.flush()
                self.connection.settimeout(10);upstream.settimeout(10);last=time.monotonic();deadline=last+600
                while time.monotonic()<deadline and time.monotonic()-last<120:
                    pending=self.connection.pending()>0 if isinstance(self.connection,ssl.SSLSocket)else False
                    ready,_,_=select.select([self.connection,upstream],[],[],0 if pending else 5)
                    if pending and self.connection not in ready:ready.append(self.connection)
                    for stream in ready:
                        data=stream.recv(65536)
                        if not data:return
                        (upstream if stream is self.connection else self.connection).sendall(data);last=time.monotonic()
        except OSError:pass
    do_GET=execute;do_POST=execute

class Server(socketserver.ThreadingMixIn,http.server.HTTPServer):
    daemon_threads=True;request_queue_size=16
    slots=threading.BoundedSemaphore(24)
    def process_request(self,request,address):
        if not self.slots.acquire(blocking=False):self.shutdown_request(request);return
        try:super().process_request(request,address)
        except BaseException:self.slots.release();raise
    def process_request_thread(self,request,address):
        try:super().process_request_thread(request,address)
        finally:self.slots.release()
    def handle_error(self,*args):pass

def main():
    os.umask(0o077)
    server=Server(('0.0.0.0',int(os.environ.get('GRAPHITE_PORT','56002'))),Handler)
    tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);tls.minimum_version=ssl.TLSVersion.TLSv1_2
    tls.load_cert_chain(str(ROOT/'admin.crt'),str(ROOT/'admin.key'))
    server.socket=tls.wrap_socket(server.socket,server_side=True,do_handshake_on_connect=False)
    server.serve_forever(poll_interval=.5)
if __name__=='__main__':main()
