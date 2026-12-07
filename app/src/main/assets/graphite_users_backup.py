#!/usr/bin/env python3
"""Root SSH helper. Never returns administrator/VK/SSH secrets. Merge-only restore.
A detached apply worker owns the stop/write/start/rollback transaction even if SSH disconnects.
"""
import base64,copy,fcntl,hashlib,ipaddress,json,os,pathlib,re,secrets,shutil,subprocess,sys,time
LIMIT=8*1024*1024
LOCK=pathlib.Path('/run/graphite-users-restore.lock')
DB=pathlib.Path('/etc/wdtt/passwords.json');CONTROL=pathlib.Path('/etc/graphite-control')
SIDECARS=('subscriptions.json','admin-vpn.json','vk-owned-calls.json')
def read(p,default=None):
 if not p.exists():return copy.deepcopy(default)
 if p.stat().st_size>LIMIT:raise ValueError('Backup file too large')
 return json.loads(p.read_text())
def atomic(p,value):
 p.parent.mkdir(parents=True,exist_ok=True);tmp=p.parent/('.graphite-'+secrets.token_hex(8))
 try:
  fd=os.open(tmp,os.O_CREAT|os.O_EXCL|os.O_WRONLY,0o600)
  with os.fdopen(fd,'w')as f:json.dump(value,f,separators=(',',':'));f.flush();os.fsync(f.fileno())
  os.replace(tmp,p);fd=os.open(p.parent,os.O_RDONLY);os.fsync(fd);os.close(fd)
 finally:tmp.unlink(missing_ok=True)
def bounded_string(value,maximum=1024):
 if not isinstance(value,str)or len(value)>maximum or any(c in value for c in '\x00\r\n'):raise ValueError('Invalid string in backup')
 return value
def validate(raw):
 if not isinstance(raw,dict):raise ValueError('Invalid users backup')
 if raw.get('format')not in(None,'graphite-users-v1'):raise ValueError('Unsupported backup format')
 data=raw.get('users',raw)
 if not isinstance(data,dict):raise ValueError('Invalid users backup')
 passwords=data.get('passwords');devices=data.get('devices',{})
 if not isinstance(passwords,dict)or not isinstance(devices,dict)or len(passwords)>2000 or len(devices)>10000:raise ValueError('Invalid backup size')
 fields={'label','device_id','device_ids','max_devices','expires_at','down_bytes','up_bytes','vk_hash','ports','is_deactivated','call_limit','workers_per_call','subscription_token'}
 clean={};tokens=set()
 for password,entry in passwords.items():
  bounded_string(password,1024)
  if not password or not isinstance(entry,dict):raise ValueError('Invalid access record')
  e={k:v for k,v in entry.items()if k in fields}
  for k in('label','device_id','vk_hash','ports','subscription_token'):
   if k in e:bounded_string(e[k],16000 if k=='vk_hash'else 1024)
  for k,lo,hi in[('max_devices',1,10),('call_limit',1,10),('workers_per_call',1,8),('expires_at',0,4102444800),('down_bytes',0,2**63-1),('up_bytes',0,2**63-1)]:
   if k in e and(type(e[k])is not int or not lo<=e[k]<=hi):raise ValueError('Invalid access limits')
  if 'is_deactivated'in e and type(e['is_deactivated'])is not bool:raise ValueError('Invalid pause flag')
  if 'device_ids'in e and e['device_ids']is None:e['device_ids']=[]
  ids=e.get('device_ids',[])
  if not isinstance(ids,list)or len(ids)>10 or any(not isinstance(x,str)or not re.fullmatch(r'[A-Za-z0-9_.:-]{1,256}',x)for x in ids):raise ValueError('Invalid device bindings')
  token=e.get('subscription_token','')
  if token:
   if not re.fullmatch('[a-f0-9]{64}',token)or token in tokens:raise ValueError('Duplicate or invalid subscription')
   tokens.add(token)
  clean[password]=e
 outdev={}
 for ident,device in devices.items():
  if not re.fullmatch(r'[A-Za-z0-9_.:-]{1,256}',ident)or not isinstance(device,dict):raise ValueError('Invalid device')
  d={k:v for k,v in device.items()if k in{'device_id','ip','priv_key','pub_key','down_bytes','up_bytes','owner_id','raw_ip','raw_owner_id'}}
  for k,v in d.items():
   if k in('down_bytes','up_bytes'):
    if type(v)is not int or not 0<=v<2**63:raise ValueError('Invalid counters')
   else:bounded_string(v,256)
  for k in('ip','raw_ip'):
   if d.get(k):ipaddress.ip_address(d[k])
  for k in('priv_key','pub_key'):
   if d.get(k)and len(base64.b64decode(d[k],validate=True))!=32:raise ValueError('Invalid device key')
  outdev[ident]=d
 meta=raw.get('control',{})
 if not isinstance(meta,dict)or len(json.dumps(meta))>2*1024*1024:raise ValueError('Invalid control metadata')
 if any(name in meta and not isinstance(meta[name],dict)for name in SIDECARS if name!='vk-owned-calls.json'):raise ValueError('Invalid control metadata')
 owned=meta.get('vk-owned-calls.json',[])
 if not isinstance(owned,list)or len(owned)>200:raise ValueError('Invalid owned call metadata')
 for entry in owned:
  if not isinstance(entry,dict)or not isinstance(entry.get('hash'),str)or not re.fullmatch('[A-Za-z0-9_-]{16,1024}',entry['hash']):raise ValueError('Invalid owned call')
  if entry.get('callId')is not None:bounded_string(entry['callId'],128)
 return {'passwords':clean,'devices':outdev},meta

def merge(current,raw,now=None):
 users,meta=validate(raw);candidate=copy.deepcopy(current);candidate.setdefault('passwords',{});candidate.setdefault('devices',{});now=int(time.time())if now is None else now
 existing=candidate['passwords'];new=[];expired=0;skipped=0;alltokens={e.get('subscription_token')for e in existing.values()}
 for password,entry in users['passwords'].items():
  if password==candidate.get('main_password'):raise ValueError('Access conflicts with server master credential')
  if password in existing:skipped+=1;continue
  if entry.get('expires_at',0)and entry['expires_at']<=now:expired+=1;continue
  token=entry.get('subscription_token')
  if token and token in alltokens:raise ValueError('Subscription token conflicts with an existing access')
  if token:alltokens.add(token)
  ids=entry.get('device_ids')or([entry['device_id']]if entry.get('device_id')not in(None,'','multi','-')else[])
  for ident in ids:
   if any(ident in(e.get('device_ids')or[e.get('device_id')])for e in existing.values()):raise ValueError('Device already belongs to another access')
   incoming=users['devices'].get(ident)
   if incoming is None:raise ValueError('Bound device missing from backup')
   prior=candidate['devices'].get(ident)
   if prior and prior!=incoming:raise ValueError('Device identity conflicts with server')
   for other,dev in candidate['devices'].items():
    if other!=ident and any(incoming.get(k)and incoming.get(k)==dev.get(k)for k in('ip','raw_ip')):raise ValueError('Device address conflicts with server')
   candidate['devices'][ident]=incoming
  existing[password]=entry;new.append(password)
 if len(existing)>2000:raise ValueError('Too many accesses')
 return candidate,meta,{'added':len(new),'existing':skipped,'expired_skipped':expired,'total':len(existing)}

def export():
 d=read(DB,{});result={'format':'graphite-users-v1','created_at':int(time.time()),'users':{k:d.get(k,{})for k in('passwords','devices')},'control':{n:read(CONTROL/n,[]if n=='vk-owned-calls.json'else{})for n in SIDECARS}}
 validate(result);return result

def service(action,unit):subprocess.run(['systemctl',action,unit],check=True,timeout=30,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
def healthy():
 for _ in range(30):
  if subprocess.run(['systemctl','is-active','--quiet','wdtt'],timeout=3).returncode==0:
   try:
    import ssl,urllib.request
    c=ssl.create_default_context(cafile='/etc/wdtt/admin.crt');c.check_hostname=False
    req=urllib.request.Request('https'+'://'+'127.0.0.1:56004'+'/admin/info',headers={'Authorization':'Bear'+'er '+pathlib.Path('/etc/wdtt/admin.token').read_text().strip()})
    with urllib.request.urlopen(req,context=c,timeout=2)as r:
     if r.status==200:return
   except OSError:pass
  time.sleep(.5)
 raise RuntimeError('Service readiness was not confirmed')

def apply(stage):
 result={'ok':False};saved={};stopped=False;backup=None
 try:
  fd=os.open(LOCK,os.O_CREAT|os.O_RDWR,0o600)
  with os.fdopen(fd,'w')as lock:
   fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
   raw=read(stage/'payload.json');before=read(DB,{});_,_,preview=merge(before,raw)
   if not preview['added']:result={'ok':True,**preview,'restarted':False};return
   probe=json.loads(subprocess.check_output(['/usr/local/bin/wdtt-server','-upgrade-check'],timeout=5))
   if probe.get('family')!='graphite-subscription-v1':raise ValueError('Unsupported VPN installation')
   # No shell, uploaded path, unit name or command is accepted from the backup.
   backup=DB.parent/'graphite-restore-backups'/(time.strftime('%Y%m%d-%H%M%S')+'-'+secrets.token_hex(4));backup.mkdir(parents=True,mode=0o700)
   stopped=True;service('stop','graphite-control');service('stop','wdtt')
   current=read(DB,{});candidate,meta,stats=merge(current,raw)
   paths=[DB]+[CONTROL/n for n in SIDECARS]
   for index,p in enumerate(paths):
    saved[p]=p.read_bytes()if p.exists()else None
    if p.exists():q=backup/str(index);q.write_bytes(saved[p]);q.chmod(0o600)
   atomic(DB,candidate)
   for name in SIDECARS:
    incoming=meta.get(name,[]if name=='vk-owned-calls.json'else{})
    p=CONTROL/name;old=read(p,[]if name=='vk-owned-calls.json'else{})
    if name=='vk-owned-calls.json':
     known={x['hash']for x in old}
     old.extend(x for x in incoming if x['hash']not in known)
     if len(old)>200:raise ValueError('Too many owned calls')
     atomic(p,old)
    elif name=='admin-vpn.json':
     if not old and incoming.get('password')in candidate['passwords']:atomic(p,incoming)
    else:
     for key,value in incoming.items():old.setdefault(key,value)
     atomic(p,old)
   service('start','wdtt');healthy();service('start','graphite-control');result={'ok':True,**stats,'restarted':True,'rollback_saved':True}
 except BaseException:
  if stopped:
   try:
    service('stop','graphite-control');service('stop','wdtt')
    for p,data in saved.items():
     if data is None:p.unlink(missing_ok=True)
     else:
      tmp=p.with_name(p.name+'.graphite-rollback');tmp.write_bytes(data);tmp.chmod(0o600);os.replace(tmp,p)
    service('start','wdtt');healthy();service('start','graphite-control');result['rolled_back']=True
   except BaseException:result['manual_recovery_required']=True
  result['error']='Restore failed; existing state restored'if result.get('rolled_back')else'Restore was not applied; inspect services if recovery is required'
 finally:
  atomic(stage/'result.json',result);(stage/'payload.json').unlink(missing_ok=True)

if __name__=='__main__':
 stage=pathlib.Path(__file__).resolve().parent;op=sys.argv[1]
 if op=='export':atomic(stage/'export.json',export());print('{"ok":true}')
 elif op=='preview':print(json.dumps(merge(read(DB,{}),read(stage/'payload.json'))[2]))
 elif op=='start':
  log=os.open(stage/'operation.log',os.O_CREAT|os.O_WRONLY|os.O_EXCL,0o600)
  subprocess.Popen([sys.executable,str(pathlib.Path(__file__).resolve()),'apply'],stdin=subprocess.DEVNULL,stdout=log,stderr=log,start_new_session=True,close_fds=True);os.close(log);print('{"started":true}')
 elif op=='apply':time.sleep(3);apply(stage)
 else:raise ValueError('Unknown operation')
