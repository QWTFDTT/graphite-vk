"""Android 36 release-APK regression: local synthetic SSH/HTTPS, never real VK/VPS."""
import base64,hashlib,http.server,json,pathlib,re,shlex,socket,ssl,subprocess,sys,tempfile,threading,time,traceback
import paramiko
import graphite_update_smoke_111 as ui
OUT=pathlib.Path('docs/qa/1.2.5');OUT.mkdir(parents=True,exist_ok=True);ui.OUT=OUT
TOKEN='a'*64;VPN_SUB='e'*64;HASH='b'*32;MASTER='c'*64;USER='d'*64
state={'deleted':False,'delete_posts':0,'turn_posts':0,'first_delete_fails':True}
checks=[]
def check(name,value):
 assert value,name
 checks.append(name)
def texts():return ui.texts()
def tap(label):assert ui.tap(label),'Cannot tap '+label
def shot(name):ui.shot(name)
def wait(label,seconds=45):ui.wait_text(label,seconds)
def fields():return [n for n in ui.tree().iter('node') if n.get('class')=='android.widget.EditText']
def fill(index,value):
 ns=fields();assert len(ns)>index,(index,len(ns));n=ns[index]
 a=list(map(int,re.findall(r'\d+',n.get('bounds',''))));ui.adb('shell','input','tap',str((a[0]+a[2])//2),str((a[1]+a[3])//2))
 old=n.get('text','')
 ui.adb('shell','input','keyevent','123')
 if old:ui.adb('shell','input','keyevent',*(['67']*min(len(old),256)))
 # Throttle adb key injection; long URL input otherwise overruns Compose on CI.
 for offset in range(0,len(value),16):
  ui.adb('shell','input','text',shlex.quote(value[offset:offset+16]));time.sleep(.2)
 time.sleep(.7)
 if len(value)>100:
  actual=fields()[index].get('text','');assert actual==value,('Long fixture input was truncated',len(actual),len(value))
 ui.adb('shell','input','keyevent','4');time.sleep(.4)
def entry():return dict(password=USER,label='Demo user',vk_hash=HASH,max_devices=1,call_limit=1,workers_per_call=1,subscription_token=TOKEN)
class API(http.server.BaseHTTPRequestHandler):
 def log_message(self,*args):pass
 def answer(self,code,obj):
  b=json.dumps(obj).encode();self.send_response(code);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(b)));self.end_headers();self.wfile.write(b)
 def do_GET(self):
  if self.path.startswith('/sub/'):
   if self.path=='/sub/'+TOKEN and state['deleted']:return self.answer(410,dict(error='Fixture revoked'))
   return self.answer(200,dict(profiles=[dict(name='Local QA only',peer='127.0.0.1:56000',password=USER,vkHashes=HASH,workersPerHash=1)],callLimit=1,workersPerCall=1))
  if self.headers.get('Authorization')!='Bearer fixture-admin-token':return self.answer(401,dict(error='Fixture unauthorized'))
  if self.path=='/admin/passwords':return self.answer(200,dict(passwords=[] if state['deleted'] else [entry()]))
  if self.path=='/admin/vk/status':return self.answer(200,dict(feature='server-vk-v1',configured=True,needsReauth=False,retryAfter=0))
  self.answer(404,{})
 def do_POST(self):
  body=self.rfile.read(int(self.headers.get('Content-Length','0')))
  if self.path=='/admin/passwords/delete':
   if self.headers.get('Authorization')!='Bearer fixture-admin-token':return self.answer(401,{})
   state['delete_posts']+=1
   if state['first_delete_fails']:
    state['first_delete_fails']=False;return self.answer(503,dict(error='Fixture delete failure'))
   check('delete_posts_correct_user',('password='+USER).encode() in body)
   state['deleted']=True;return self.answer(200,{})
  if self.path=='/sub/'+VPN_SUB+'/turn':
   state['turn_posts']+=1
   return self.answer(200,dict(feature='server-vk-v1',callLimit=1,workersPerCall=1,requestedCalls=1,expiresAt=int(time.time())+240,hashes={HASH:dict(u='qa-only',p='qa-only',urls=['turn:127.0.0.1:3478?transport=udp'])}))
  self.answer(404,{})
class SSH(paramiko.ServerInterface):
 def __init__(self):self.ready=threading.Event();self.command=None
 def check_auth_password(self,user,password):return paramiko.AUTH_SUCCESSFUL if user=='root' and password=='fixture-only' else paramiko.AUTH_FAILED
 def get_allowed_auths(self,user):return 'password'
 def check_channel_request(self,kind,chanid):return paramiko.OPEN_SUCCEEDED if kind=='session' else paramiko.OPEN_FAILED_ADMINISTRATIVELY_PROHIBITED
 def check_channel_exec_request(self,channel,command):self.command=command.decode();self.ready.set();return True

def main(apk):
 with tempfile.TemporaryDirectory() as d:
  d=pathlib.Path(d);cert=d/'cert.pem';key=d/'key.pem'
  subprocess.run(['openssl','req','-x509','-newkey','rsa:2048','-nodes','-keyout',str(key),'-out',str(cert),'-days','1','-subj','/CN=local-qa','-addext','subjectAltName=IP:127.0.0.1'],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
  der=ssl.PEM_cert_to_DER_cert(cert.read_text());pin='sha256/'+base64.b64encode(hashlib.sha256(der).digest()).decode()
  api=http.server.ThreadingHTTPServer(('127.0.0.1',56002),API);api.daemon_threads=True
  ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.load_cert_chain(str(cert),str(key));api.socket=ctx.wrap_socket(api.socket,server_side=True)
  threading.Thread(target=api.serve_forever,daemon=True).start()
  hostkey=paramiko.RSAKey.generate(2048);listener=socket.socket();listener.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1);listener.bind(('127.0.0.1',2222));listener.listen(8)
  def session(sock):
   transport=paramiko.Transport(sock);transport.add_server_key(hostkey);server=SSH()
   try:
    transport.start_server(server=server);channel=transport.accept(15)
    if channel is None or not server.ready.wait(15):return
    if 'installed=false; active=false' not in server.command:channel.send_exit_status(1);return
    payload=dict(installed=True,active=True,compatible=True,safe_upgrade=True,native=True,arch='x86_64',token_b64=base64.b64encode(b'fixture-admin-token').decode(),pin=pin,main_b64=base64.b64encode(MASTER.encode()).decode(),server_vk=True)
    channel.sendall(json.dumps(payload).encode());channel.send_exit_status(0);channel.shutdown_write();time.sleep(.5)
   except (EOFError,paramiko.SSHException,OSError):pass
   finally:transport.close()
  def accept():
   while True:
    try:sock,_=listener.accept()
    except OSError:return
    threading.Thread(target=session,args=(sock,),daemon=True).start()
  threading.Thread(target=accept,daemon=True).start()
  for port in [56002,2222]:ui.adb('reverse','tcp:'+str(port),'tcp:'+str(port))
  try:
   ui.clean_install(apk);wait('Я пользователь');shot('01-role-choice')
   tap('Я администратор');wait('Свой VPS');check('admin_opens_vps_before_role_commit','SSH-порт' in texts());shot('02-vps-onboarding')
   tap('Закрыть');wait('Я пользователь');check('cancel_admin_keeps_role_choice',True)
   tap('Я пользователь');wait('Ваша подписка');tap('Позже');wait('VPN выключен')
   t=texts();check('subscriber_has_transport_and_streams','Транспорт' in t and 'Потоки' in t)
   check('removed_home_copy',all(x not in t for x in ['Нажмите большую кнопку','Профиль VPN:','Параметры звонков:','личный доступ администратора']))
   shot('03-subscriber-home')
   tap('Настройки');wait('Graphite 1.2.5');shot('04-settings')
   # Check the installed release's actual DEX strings: Chrome's first-run screen
   # and Android's redacted activity dumps are not an oracle for the URL path.
   import zipfile
   with zipfile.ZipFile(apk) as z:
    dex=b''.join(z.read(n) for n in z.namelist() if n.endswith('.dex'))
   check('source_link_uses_renamed_repository',b'https://github.com/QWTFDTT/graphite-vk' in dex)
   check('updater_uses_renamed_owner_without_old_namespace',b'QWTFDTT' in dex and b'aminmagamed738-cloud' not in dex)
   tap('Режим: пользователь');wait('Я администратор');tap('Я администратор');wait('Свой VPS')
   fill(0,'127.0.0.1');fill(2,'2222');fill(3,'fixture-only');tap('Проверить');wait('SSH-ключ сервера');tap('Доверять')
   wait('VPN выключен',60);tap('Админка');wait('Demo user',60);shot('05-admin-users')
   tap('Удалить');wait('Удалить пользователя?');shot('06-delete-confirmation');tap('Отмена')
   check('cancel_delete_sends_no_request',state['delete_posts']==0 and not state['deleted'])
   tap('Удалить');wait('Удалить пользователя?');tap('Удалить')
   # Error summary is above the long VK section, not in the scrolled user card.
   for _ in range(3):ui.adb('shell','input','swipe','540','650','540','1550','250');time.sleep(.3)
   wait('Fixture delete failure');shot('06b-delete-error')
   check('failed_delete_preserves_user',not state['deleted'] and state['delete_posts']==1)
   # The user card is below the long VK panel after inspecting the top error.
   for _ in range(5):ui.adb('shell','input','swipe','540','1450','540','600','250');time.sleep(.3)
   tap('Удалить');wait('Удалить пользователя?');tap('Удалить');wait('Пока нет пользователей.')
   check('delete_confirm_revokes_and_refreshes',state['deleted'] and state['delete_posts']==2);shot('07-admin-after-delete')
   tap('Настройки');tap('Режим: администратор');wait('Я пользователь');tap('Я пользователь');wait('Ваша подписка')
   import urllib.parse
   link='https'+':'+chr(47)*2+'127.0.0.1:56002/sub/'+VPN_SUB+'#pin='+urllib.parse.quote(pin,safe='')
   fill(0,link);tap('Подключить');wait('VPN выключен');check('import_does_not_fetch_turn',state['turn_posts']==0)
   # First ever VPN consent: exactly one user tap must resume into foreground service.
   tap('Включить VPN')
   end=time.time()+30
   while time.time()<end:
    t=texts()
    if 'Connection request' in t or 'Запрос на подключение' in t or 'connection request' in t:break
    time.sleep(1)
   else:raise AssertionError('Fresh Android VPN permission dialog not reached')
   check('turn_not_fetched_before_consent',state['turn_posts']==0);shot('08-first-vpn-consent')
   for label in ['OK','ОК','Разрешить','Allow']:
    if ui.tap(label):break
   end=time.time()+25;service=False
   while time.time()<end:
    dump=ui.adb('shell','dumpsys','activity','services',ui.PKG)
    service='TunnelService' in dump and ('isForeground=true' in dump or 'startRequested=true' in dump)
    if state['turn_posts']>=1 and service:break
    time.sleep(.5)
   check('first_permission_resumes_preparation_and_foreground_service',state['turn_posts']>=1 and service)
   shot('09-first-start-local-fixture')
   ui.adb('shell','cmd','statusbar','expand-notifications');time.sleep(1);shot('10-notification-icon');ui.adb('shell','cmd','statusbar','collapse')
   ui.adb('shell','am','force-stop',ui.PKG)
   crash=ui.adb('logcat','-d','-s','AndroidRuntime:E');check('no_fatal_exception','FATAL EXCEPTION' not in crash)
   (OUT/'result.json').write_text(json.dumps(dict(result='pass',checks=checks,fixture='loopback-only synthetic SSH/HTTPS; no real VK, VPS, TURN relay or internet throughput',version='1.2.5',physical_device_test=False),indent=2)+'\n')
   (OUT/'README.md').write_text('# Android 36 / Graphite 1.2.5\n\nReal signed release APK; screenshots from emulator, not mockup designs. Admin SSH/HTTPS and subscription use loopback-only synthetic fixtures. Verified role onboarding/cancel, both transport cards for subscribers, confirmed deletion/cancel/error recovery, first-ever Android VPN consent resuming preparation and foreground-service start, and no fatal exception. No real VK calls, working VPN traffic, phone speed or Wi-Fi/mobile handover is claimed.\n')
  except BaseException:
   (OUT/'fixture-state.json').write_text(json.dumps(state,indent=2)+'\n')
   (OUT/'failure.txt').write_text(traceback.format_exc());
   try:(OUT/'failure-ui.txt').write_text(texts());shot('failure')
   except BaseException:pass
   raise
  finally:
   api.shutdown();listener.close()
   for port in [56002,2222]:ui.adb('reverse','--remove','tcp:'+str(port))
if __name__=='__main__':main(sys.argv[1])
