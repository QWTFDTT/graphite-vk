#!/usr/bin/env python3
"""Graphite binary-only updater. No installer, network downloads or credential output.
CLI is root-only. Test dependency injection is deliberately not exposed as CLI flags.
"""
import argparse, fcntl, hashlib, json, os, pathlib, platform, re, shutil, struct, subprocess, sys, time
REVISION='1.2.8'
FAMILY='graphite-subscription-v1'
TERMINAL={'success','up_to_date','rolled_back','failed','rollback_failed'}
class UpdateError(Exception): pass

def digest(path):
 h=hashlib.sha256()
 with open(path,'rb') as f:
  for chunk in iter(lambda:f.read(1024*1024),b''):h.update(chunk)
 return h.hexdigest()
def atomic_json(path,data):
 path=pathlib.Path(path);temp=path.with_suffix('.new')
 with open(temp,'w') as f:os.chmod(temp,0o600);json.dump(data,f);f.flush();os.fsync(f.fileno())
 os.replace(temp,path)
def atomic_copy(src,dst):
 dst=pathlib.Path(dst);temp=dst.with_name('.'+dst.name+'.graphite-new')
 if temp.is_symlink():raise UpdateError('UNSAFE_STAGING_PATH')
 shutil.copy2(src,temp);os.chmod(temp,0o755)
 with open(temp,'rb') as f:os.fsync(f.fileno())
 os.replace(temp,dst)
 fd=os.open(str(dst.parent),os.O_DIRECTORY);os.fsync(fd);os.close(fd)

def identity_snapshot(path):
 data=json.loads(pathlib.Path(path).read_text())
 # Traffic counters legitimately change. Credentials, limits, bindings and keys do not.
 fields={'passwords':['label','device_id','device_ids','max_devices','expires_at','vk_hash','ports','is_deactivated','call_limit','workers_per_call','subscription_token'], 'devices':['device_id','ip','priv_key','pub_key','owner_id','raw_ip','raw_owner_id']}
 return {kind:{key:{field:entry.get(field) for field in names if field in entry} for key,entry in data.get(kind,{}).items()} for kind,names in fields.items()}

class Updater:
 def __init__(self,stage,sha,expected_old='',binary='/usr/local/bin/wdtt-server',backup_root='/root/graphite-server-backups',runner=subprocess.run,proc='/proc',sleeper=time.sleep):
  self.stage=pathlib.Path(stage);self.candidate=self.stage/'server';self.status_file=self.stage/'status.json'
  self.sha=sha;self.expected_old=expected_old;self.binary=pathlib.Path(binary);self.backup_root=pathlib.Path(backup_root);self.run=runner;self.proc=pathlib.Path(proc);self.sleep=sleeper
 def command(self,*args,check=True,timeout=45):
  result=self.run(list(args),stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True,timeout=timeout)
  if check and result.returncode:raise UpdateError('SERVICE_COMMAND_FAILED')
  return result
 def status(self):
  return json.loads(self.status_file.read_text()) if self.status_file.exists() else {'phase':'prepared','revision':REVISION}
 def save(self,phase,**fields):
  state=self.status();state.update(fields);state.update(phase=phase,revision=REVISION,updated=int(time.time()));atomic_json(self.status_file,state);return state
 def active(self):return self.command('systemctl','is-active','--quiet','wdtt.service',check=False).returncode==0
 def preflight(self):
  if not re.fullmatch('[a-f0-9]{64}',self.sha):raise UpdateError('INVALID_CHECKSUM')
  if self.candidate.is_symlink() or not self.candidate.is_file() or digest(self.candidate)!=self.sha:raise UpdateError('CANDIDATE_CHECKSUM_MISMATCH')
  if self.binary.is_symlink() or not self.binary.is_file():raise UpdateError('UNSUPPORTED_INSTALLATION')
  old=digest(self.binary)
  if self.expected_old and old!=self.expected_old:raise UpdateError('SERVER_CHANGED_SINCE_CONFIRMATION')
  old_bytes=self.binary.read_bytes()
  if FAMILY.encode() not in old_bytes:raise UpdateError('DIFFERENT_SERVER_FAMILY')
  if b'upgrade-check' in old_bytes:
   previous=self.command(str(self.binary),'-upgrade-check',check=False,timeout=15)
   try:installed=json.loads(previous.stdout)
   except (ValueError,TypeError):raise UpdateError('UNSUPPORTED_INSTALLATION')
   version=installed.get('revision','')
   if previous.returncode or installed.get('family')!=FAMILY or not re.fullmatch(r'\d+\.\d+\.\d+',version):raise UpdateError('UNSUPPORTED_INSTALLATION')
   if tuple(map(int,version.split('.')))>tuple(map(int,REVISION.split('.'))):raise UpdateError('NEWER_SERVER_INSTALLED')

  with self.candidate.open('rb') as f:header=f.read(20)
  machine={'x86_64':62,'aarch64':183,'arm64':183}.get(platform.machine())
  if header[:6]!=b'\x7fELF\x02\x01' or struct.unpack('<H',header[18:20])[0]!=machine:raise UpdateError('UNSUPPORTED_ARCHITECTURE')
  if self.command('systemctl','show','wdtt.service','-p','Transient','--value').stdout.strip()=='yes':raise UpdateError('UNSUPPORTED_INSTALLATION')
  if not self.active():raise UpdateError('SERVER_NOT_RUNNING')
  pid=self.command('systemctl','show','wdtt.service','-p','MainPID','--value').stdout.strip()
  if not pid.isdigit() or pid=='0':raise UpdateError('INVALID_SERVER_PROCESS')
  executable=os.path.realpath(self.proc/pid/'exe')
  if executable!=str(self.binary):raise UpdateError('CUSTOM_SERVICE_EXECUTABLE')
  argv=(self.proc/pid/'cmdline').read_bytes().split(b'\0');args=[x.decode() for x in argv[1:] if x]
  if any(x.split('=')[0] in ['-upgrade-check','--upgrade-check','-h','--help'] for x in args):raise UpdateError('UNSAFE_SERVICE_ARGUMENTS')
  # The first flag guarantees check mode is selected before any positional arg.
  probe=self.command(str(self.candidate),'-upgrade-check',*args,check=False,timeout=15)
  try:features=json.loads(probe.stdout)
  except (ValueError,TypeError):raise UpdateError('INCOMPATIBLE_SERVICE_ARGUMENTS')
  if probe.returncode or features.get('family')!=FAMILY or features.get('revision')!=REVISION or not features.get('worker_generation'):raise UpdateError('INCOMPATIBLE_SERVICE_ARGUMENTS')
  config='/etc/wdtt'
  for i,arg in enumerate(args):
   if arg.startswith(('-config-dir=','--config-dir=')):config=arg.split('=',1)[1]
   elif arg in ['-config-dir','--config-dir'] and i+1<len(args):config=args[i+1]
  config=pathlib.Path(config)
  if not config.is_absolute() or config.is_symlink() or str(config) in ['/','/etc','/root','/usr','/tmp','/var'] or not config.is_dir():raise UpdateError('UNSAFE_CONFIG_DIRECTORY')
  db=config/'passwords.json'
  if not db.is_file() or db.is_symlink():raise UpdateError('ACCESS_DATABASE_NOT_FOUND')
  identity_snapshot(db)
  # Keep the update bounded; never copy an unexpectedly large config tree.
  sizes=[p.stat().st_size for p in config.rglob('*') if p.is_file() and not p.is_symlink()]
  if len(sizes)>10000 or sum(sizes)>128*1024*1024:raise UpdateError('CONFIG_BACKUP_TOO_LARGE')
  self.backup_root.mkdir(parents=True,exist_ok=True,mode=0o700)
  os.chmod(self.backup_root,0o700)
  if shutil.disk_usage(self.backup_root).free<sum(sizes)*2+self.binary.stat().st_size+64*1024*1024:raise UpdateError('NOT_ENOUGH_BACKUP_SPACE')
  if shutil.disk_usage(self.binary.parent).free<self.candidate.stat().st_size*2+32*1024*1024:raise UpdateError('NOT_ENOUGH_INSTALL_SPACE')
  unit=self.command('systemctl','cat','wdtt.service').stdout
  return {'old_sha256':old,'sha256':self.sha,'revision':REVISION,'arch':platform.machine(),'config_dir':str(config),'unit_sha256':hashlib.sha256(unit.encode()).hexdigest(),'up_to_date':old==self.sha}
 def healthy(self,expected,timeout=40):
  deadline=time.monotonic()+timeout;stable=0;last_pid=''
  while time.monotonic()<deadline:
   if self.active():
    pid=self.command('systemctl','show','wdtt.service','-p','MainPID','--value').stdout.strip()
    try:
     matches=pid.isdigit() and pid!='0' and digest(self.proc/pid/'exe')==expected
     # Require listening sockets owned by the new process, not an unrelated service.
     inodes=set()
     for fd in (self.proc/pid/'fd').iterdir():
      try:target=os.readlink(fd)
      except OSError:continue
      if target.startswith('socket:['):inodes.add(target[8:-1])
     listeners=False
     for name in ['udp','udp6','tcp','tcp6']:
      path=self.proc/pid/'net'/name
      if not path.exists():continue
      for line in path.read_text().splitlines()[1:]:
       cols=line.split()
       if len(cols)>9 and cols[9] in inodes and (name.startswith('udp') or cols[3]=='0A'):listeners=True
     if matches and listeners:
      stable=stable+1 if pid==last_pid else 1;last_pid=pid
      if stable>=4:return True
     else:stable=0
    except (OSError,ValueError):stable=0
   else:stable=0
   self.sleep(1)
  return False
 def rollback(self):
  try:return self._rollback()
  except Exception:return self.save('rollback_failed',error='ROLLBACK_DID_NOT_COMPLETE')
 def _rollback(self):
  state=self.status()
  if state.get('phase') in TERMINAL:return state
  backup=pathlib.Path(state.get('backup',''))
  if not backup.is_absolute() or backup.parent!=self.backup_root or not (backup/'server').is_file():return self.save('failed',error=state.get('error','NO_CHANGES_OR_BACKUP_NOT_READY'))
  self.save('rolling_back')
  self.command('systemctl','stop','wdtt.service',check=False)
  atomic_copy(backup/'server',self.binary)
  if state.get('config_snapshot'):
   config=pathlib.Path(state['config_dir'])
   # Binary-only updater never removes existing directories or secrets.
   shutil.copytree(backup/'config',config,dirs_exist_ok=True,symlinks=True)
  self.command('systemctl','reset-failed','wdtt.service',check=False)
  self.command('systemctl','start','wdtt.service')
  return self.save('rolled_back' if self.healthy(state['old_sha256']) else 'rollback_failed',error=state.get('error','UPDATE_INTERRUPTED'))
 def apply(self):
  state=self.status()
  if state.get('phase') in TERMINAL:return state
  if state.get('phase') not in ['prepared'] :return self.rollback()
  try:
   self.save('validating')
   plan=self.preflight()
   if plan['up_to_date']:return self.save('up_to_date',**plan)
   backup=self.backup_root/self.stage.name
   if backup.exists():raise UpdateError('BACKUP_ALREADY_EXISTS')
   backup.mkdir(mode=0o700)
   shutil.copy2(self.binary,backup/'server');os.chmod(backup/'server',0o700)
   (backup/'service.txt').write_text(self.command('systemctl','cat','wdtt.service').stdout);os.chmod(backup/'service.txt',0o600)
   self.save('stopping',backup=str(backup),config_snapshot=False,**plan)
   self.command('systemctl','stop','wdtt.service')
   if self.active():raise UpdateError('SERVER_DID_NOT_STOP')
   config=pathlib.Path(plan['config_dir'])
   shutil.copytree(config,backup/'config',symlinks=True)
   before=identity_snapshot(config/'passwords.json')
   self.save('installing',config_snapshot=True)
   # Recheck after confirmation/upload: no second updater or third-party binary.
   if digest(self.binary)!=plan['old_sha256'] or digest(self.candidate)!=self.sha:raise UpdateError('SERVER_CHANGED_DURING_UPDATE')
   atomic_copy(self.candidate,self.binary)
   self.save('checking')
   self.command('systemctl','reset-failed','wdtt.service',check=False)
   self.command('systemctl','start','wdtt.service')
   if not self.healthy(self.sha):raise UpdateError('NEW_SERVER_HEALTH_FAILED')
   after=identity_snapshot(config/'passwords.json')
   for kind,entries in before.items():
    for key,fields in entries.items():
     if after.get(kind,{}).get(key)!=fields:raise UpdateError('ACCESS_DATA_CHANGED')
   unit=self.command('systemctl','cat','wdtt.service').stdout
   if hashlib.sha256(unit.encode()).hexdigest()!=plan['unit_sha256']:raise UpdateError('SERVICE_CONFIG_CHANGED')
   return self.save('success',error='')
  except Exception as error:
   code=str(error) if isinstance(error,UpdateError) else 'UPDATE_FAILED'
   self.save(self.status().get('phase','prepared'),error=code)
   return self.rollback()

def main():
 parser=argparse.ArgumentParser();parser.add_argument('mode',choices=['probe','apply','recover','status']);parser.add_argument('--sha256',required=True);parser.add_argument('--expected-old',default='');args=parser.parse_args()
 if os.geteuid()!=0:raise UpdateError('ROOT_REQUIRED')
 stage=pathlib.Path(__file__).resolve().parent
 if stage.parent!=pathlib.Path('/var/lib/graphite-updates') or not re.fullmatch('[a-f0-9-]{36}',stage.name):raise UpdateError('UNSAFE_OPERATION_DIRECTORY')
 if stage.stat().st_uid!=0 or stage.stat().st_mode&0o077:raise UpdateError('UNSAFE_OPERATION_PERMISSIONS')
 updater=Updater(stage,args.sha256,args.expected_old)
 if args.mode=='probe':print(json.dumps(updater.preflight()));return
 if args.mode=='status':print(json.dumps(updater.status()));return
 lock=pathlib.Path('/run/lock/graphite-server-update.lock');lock.parent.mkdir(exist_ok=True)
 with open(lock,'w') as f:
  os.chmod(lock,0o600)
  try:fcntl.flock(f,fcntl.LOCK_EX|fcntl.LOCK_NB)
  except BlockingIOError:
   state=updater.status()
   if state.get('phase')=='prepared':state=updater.save('failed',error='ANOTHER_UPDATE_RUNNING')
   print(json.dumps(state));return
  print(json.dumps(updater.apply() if args.mode=='apply' else updater.rollback()))
if __name__=='__main__':
 try:main()
 except Exception as e:
  print(json.dumps({'phase':'failed','error':str(e) if isinstance(e,UpdateError) else 'UPDATE_FAILED'}));sys.exit(1)
