from pathlib import Path
import os,json,ssl,urllib.request,hashlib,subprocess,re,zipfile,time
R=Path.cwd(); repo='QWTFDTT/graphite-vk';tag='v1.2.23'
m=json.loads((R/'tooling/release1223.json').read_text());source=m['runtime_source_commit']
assert m['version']=='1.2.23' and m['versionCode']==27 and m['package']=='net.graphite.vk'
assert m['jvm_failures']==0 and m['jvm_tests']>=216 and m['python_tests']>=192
assert m['go_race_tests_passed'] and m['server_race_tests_passed']
subprocess.run(['git','diff','--exit-code',source,'HEAD','--','app','go_client','server','scripts','tests','go.mod','go.sum'],check=True)
expected={f'Graphite-1.2.23-{abi}.apk' for abi in ['arm64-v8a','arm32-armeabi-v7a','x86_64','universal']}
assert {a['name'] for a in m['artifacts']}==expected
out=R/'publish1223';out.mkdir(exist_ok=True)
ctx=ssl.create_default_context(cafile=str(R/'tooling/release1223-ca.pem'))
for name in sorted(expected|{'release1223.json','SHA256SUMS.txt'}):
 with urllib.request.urlopen('https://31.76.39.127:49197/'+name,context=ctx,timeout=180) as r:(out/name).write_bytes(r.read())
assert json.loads((out/'release1223.json').read_text())==m
assert (out/'SHA256SUMS.txt').read_text()==''.join(a['sha256']+'  '+a['name']+'\n' for a in m['artifacts'])
tools=Path(os.environ['ANDROID_HOME'])/'build-tools/36.0.0'
for a in m['artifacts']:
 p=out/a['name'];assert p.stat().st_size==a['bytes'] and hashlib.sha256(p.read_bytes()).hexdigest()==a['sha256']
 info=subprocess.check_output([str(tools/'apksigner'),'verify','--verbose','--print-certs',str(p)],text=True)
 assert set(re.findall(r'certificate SHA-256 digest:\s*([a-fA-F0-9]{64})',info))=={m['certificate_sha256']}
 info=subprocess.check_output([str(tools/'aapt'),'dump','badging',str(p)],text=True)
 assert "package: name='net.graphite.vk' versionCode='27' versionName='1.2.23'" in info
 subprocess.run([str(tools/'zipalign'),'-c','-P','16','4',str(p)],check=True)
 with zipfile.ZipFile(p) as z:
  assert json.loads(z.read('assets/server-update.json'))==m['server']
  for name,h in m['server']['sha256'].items():assert hashlib.sha256(z.read('assets/'+name)).hexdigest()==h
  for name in ['graphite_users_backup.py','graphite_gateway.py','update_server.py']:assert z.read('assets/'+name)==(R/'app/src/main/assets'/name).read_bytes()
def gh(*args):return subprocess.check_output(['gh',*args],text=True)
def api(path):return json.loads(gh('api','repos/'+repo+'/'+path))
records=api('releases?per_page=100');release=next((x for x in records if x['tag_name']==tag),None)
if release is None:
 release=json.loads(gh('api','--method','POST','repos/'+repo+'/releases','-f','tag_name='+tag,'-f','target_commitish='+source,'-f','name=Graphite 1.2.23 — ARM32, подходящие обновления и питание без повторных запросов','-f','body='+(R/'docs/changelog/RELEASE-NOTES-1.2.23.md').read_text(),'-F','draft=true','-F','prerelease=false'))
rid=release['id'];allowed=expected|{'release1223.json','SHA256SUMS.txt'}
assert {a['name'] for a in release['assets']}<=allowed
for a in release['assets']:
 p=out/a['name'];assert a['size']==p.stat().st_size and a.get('digest')=='sha256:'+hashlib.sha256(p.read_bytes()).hexdigest()
missing=allowed-{a['name'] for a in release['assets']}
if missing:
 assert release['draft'],'Never mutate an existing published release'
 gh('release','upload',tag,'--repo',repo,*[str(out/name) for name in sorted(missing)])
release=api('releases/'+str(rid));assert {a['name'] for a in release['assets']}==allowed
for a in release['assets']:
 p=out/a['name'];assert a['size']==p.stat().st_size and a.get('digest')=='sha256:'+hashlib.sha256(p.read_bytes()).hexdigest()
if release['draft']:gh('api','--method','PATCH','repos/'+repo+'/releases/'+str(rid),'-F','draft=false','-F','prerelease=false','-f','make_latest=true')
for attempt in range(12):
 latest=api('releases/latest')
 if latest['id']==rid:break
 time.sleep(5)
else:raise RuntimeError('Latest update not confirmed')
assert not latest['draft'] and not latest['prerelease']
print(json.dumps({'url':latest['html_url'],'tag':tag,'latest':True,'source':source,'assets':[{'name':a['name'],'bytes':a['size'],'digest':a['digest']} for a in latest['assets']]},indent=2))
