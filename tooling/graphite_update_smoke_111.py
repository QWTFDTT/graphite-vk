import subprocess,time,re,pathlib,xml.etree.ElementTree as E
OUT=pathlib.Path('docs/qa/1.1.1');OUT.mkdir(parents=True,exist_ok=True)
PKG='net.graphite.vk';COMP=PKG+'/com.wdtt.client.MainActivity'
def adb(*args):return subprocess.check_output(['adb',*args],text=True,timeout=30)
def tree():
 adb('shell','uiautomator','dump','/sdcard/ui.xml');return E.fromstring(adb('shell','cat','/sdcard/ui.xml'))
def texts():return ' '.join(n.get('text','')+' '+n.get('content-desc','') for n in tree().iter('node'))
def tap(label):
 for direction in [0,1,-1,-1,1]:
  if direction:
   adb('shell','input','swipe','540',str(1500 if direction>0 else 600),'540',str(600 if direction>0 else 1500),'250');time.sleep(.5)
  root=tree()
  if label not in ('Позже','Открыть') and any(n.get('text')=='Доступно обновление' for n in root.iter('node')):
   for n in root.iter('node'):
    if n.get('text')=='Позже':
     a=list(map(int,re.findall(r'\d+',n.get('bounds',''))));adb('shell','input','tap',str((a[0]+a[2])//2),str((a[1]+a[3])//2));time.sleep(1);break
   root=tree()
  for n in root.iter('node'):
   if label in (n.get('text'),n.get('content-desc')):
    a=list(map(int,re.findall(r'\d+',n.get('bounds',''))))
    if len(a)!=4 or a[2]<=a[0] or a[3]<=a[1]:continue
    adb('shell','input','tap',str((a[0]+a[2])//2),str((a[1]+a[3])//2));time.sleep(1);return True
 return False
def wait_text(label,seconds=40):
 end=time.time()+seconds
 while time.time()<end:
  if label in texts():return
  adb('shell','input','swipe','540','1500','540','650','250');time.sleep(2)
 raise AssertionError('UI not reached: '+label)
def shot(name):
 subprocess.run(['adb','shell','screencap','-p','/sdcard/qa.png'],check=True,timeout=20)
 subprocess.run(['adb','pull','/sdcard/qa.png',str(OUT/(name+'.png'))],check=True,timeout=20)
def start():adb('shell','am','start','-W','-n',COMP);time.sleep(4)
def clean_install(apk):
 subprocess.run(['adb','uninstall',PKG],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
 adb('install','-r','-g',apk);adb('shell','appops','set',PKG,'REQUEST_INSTALL_PACKAGES','allow');adb('shell','dumpsys','deviceidle','whitelist','+'+PKG);adb('logcat','-c');start()
 for _ in range(3):
  t=texts()
  if 'GRAPHITE' in t or 'Добро пожаловать' in t or 'Ваш сервер' in t:return
  adb('shell','input','keyevent','4');time.sleep(1)
def candidate_smoke(apk):
 clean_install(apk);wait_text('Я пользователь');shot('01-roles');assert tap('Я пользователь');wait_text('Ваша подписка');shot('02-subscription');assert tap('Позже')
 assert tap('Настройки');wait_text('Graphite 1.1.1');shot('03-user-settings');assert tap('Режим: пользователь');assert tap('Я администратор');wait_text('Свой VPS');shot('04-admin-setup');assert tap('Закрыть');wait_text('Админка');shot('05-admin-tabs')
 assert 'FATAL EXCEPTION' not in adb('logcat','-d','-s','AndroidRuntime:E')
def legacy_update(apk):
 clean_install(apk);wait_text('Ваш сервер');assert tap('Отмена');assert tap('Настройки');wait_text('Graphite 1.0.0');shot('06-legacy-before-update');assert tap('Обновить')
 end=time.time()+150;installer=False
 while time.time()<end:
  t=texts()
  if 'Релиз пока без APK' in t:raise AssertionError('Legacy updater selected tag without APK')
  top=adb('shell','dumpsys','activity','activities')
  if 'packageinstaller' in top.lower() and ('Update' in t or 'Обновить' in t or 'Install' in t):
   shot('07-android-installer');installer=True
   for label in ['Update','Обновить','Install','Установить']:
    if tap(label):break
   break
  time.sleep(3)
 assert installer,'Package installer did not open'
 end=time.time()+90
 while time.time()<end:
  if 'versionName=1.1.1' in adb('shell','dumpsys','package',PKG):break
  time.sleep(2)
 else:raise AssertionError('Android did not replace 1.0.0 with 1.1.1')
 start();wait_text('Я пользователь');assert tap('Я пользователь');wait_text('Ваша подписка');assert tap('Позже');assert tap('Настройки');wait_text('Graphite 1.1.1');shot('08-updated-111');assert tap('Обновить');wait_text('Установлена последняя версия',60);shot('09-no-false-update')
 assert 'FATAL EXCEPTION' not in adb('logcat','-d','-s','AndroidRuntime:E')
 (OUT/'README.md').write_text('Android 36: clean user/admin UI smoke; actual signed 1.0.0 Update button against public GitHub; system installer; installed 1.1.1; new updater current-version result. Installation permission pre-granted. No VK login, VPN traffic, fresh VPS deployment or physical-device throughput tested.\n')
if __name__=='__main__':
 import sys
 if sys.argv[1]=='candidate':candidate_smoke(sys.argv[2])
 else:legacy_update(sys.argv[2])
