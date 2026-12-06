import pathlib,json,hashlib,ssl,urllib.request,subprocess,os,re,zipfile,time
ROOT=pathlib.Path.cwd();REPO='QWTFDTT/graphite-vk';TAG='v1.2.10';SOURCE='392fe1584b875b1dca812a00bbfba9ebc73df006'
m=json.loads((ROOT/'tooling/release1210.json').read_text());assert m['runtime_source_commit']==SOURCE
assert m['versionCode']==14 and all(m['versionCode']>v for v in m['upgrade_from'].values())
assert m['jvm_tests']>0 and m['jvm_failures']==0
subprocess.run(['git','diff','--exit-code',SOURCE,'HEAD','--','app','go_client','server','scripts','go.mod','go.sum'],check=True)
out=ROOT/'publish1210';out.mkdir(exist_ok=True);context=ssl.create_default_context(cafile=str(ROOT/'tooling/release123-ca.pem'))
allowed={x['name'] for x in m['artifacts']}|{'release1210.json','SHA256SUMS.txt'}
for name in sorted(allowed):
 with urllib.request.urlopen('https://31.76.39.127:49192/'+name,context=context,timeout=180) as r:(out/name).write_bytes(r.read())
assert json.loads((out/'release1210.json').read_text())==m
assert (out/'SHA256SUMS.txt').read_text()==''.join(x['sha256']+'  '+x['name']+'\n' for x in m['artifacts'])
tools=pathlib.Path(os.environ['ANDROID_HOME'])/'build-tools/36.0.0'
for x in m['artifacts']:
 p=out/x['name'];assert p.stat().st_size==x['bytes'] and hashlib.sha256(p.read_bytes()).hexdigest()==x['sha256']
 info=subprocess.check_output([str(tools/'apksigner'),'verify','--verbose','--print-certs',str(p)],text=True)
 assert set(re.findall(r'certificate SHA-256 digest:\s*([a-fA-F0-9]{64})',info))=={m['certificate_sha256']}
 info=subprocess.check_output([str(tools/'aapt'),'dump','badging',str(p)],text=True)
 assert "package: name='net.graphite.vk' versionCode='14' versionName='1.2.10'" in info
 subprocess.run([str(tools/'zipalign'),'-c','-P','16','4',str(p)],check=True)
 with zipfile.ZipFile(p) as z:
  assert json.loads(z.read('assets/server-update.json'))==m['server']
  for n,h in m['server']['sha256'].items():assert hashlib.sha256(z.read('assets/'+n)).hexdigest()==h
  assert z.read('assets/update_server.py')==(ROOT/'app/src/main/assets/update_server.py').read_bytes()
def gh(*args):return subprocess.check_output(['gh',*args],text=True)
def api(path):return json.loads(gh('api','repos/'+REPO+'/'+path+('&' if '?' in path else '?')+'verify='+str(time.time_ns())))
records=api('releases?per_page=100');existing=[x for x in records if x['tag_name']==TAG]
if not existing:
 release=json.loads(gh('api','--method','POST',f'repos/{REPO}/releases','-f','tag_name='+TAG,'-f','target_commitish='+SOURCE,'-f','name=Graphite 1.2.10 — исправление обновления приложения','-f','body='+(ROOT/'RELEASE-NOTES-1.2.10.md').read_text(),'-F','draft=true','-F','prerelease=false'))
else:release=existing[0]
rid=release['id']
if release['draft']:
 assert {x['name'] for x in release['assets']}<=allowed
 for a in release['assets']:
  p=out/a['name'];assert a['size']==p.stat().st_size and a.get('digest')=='sha256:'+hashlib.sha256(p.read_bytes()).hexdigest()
 missing=allowed-{x['name'] for x in release['assets']}
 if missing:gh('release','upload',TAG,'--repo',REPO,*[str(out/n) for n in sorted(missing)])
release=api(f'releases/{rid}');assert {x['name'] for x in release['assets']}==allowed
for a in release['assets']:
 p=out/a['name'];assert a['size']==p.stat().st_size and a.get('digest')=='sha256:'+hashlib.sha256(p.read_bytes()).hexdigest()
if release['draft']:gh('api','--method','PATCH',f'repos/{REPO}/releases/{rid}','-F','draft=false','-F','prerelease=false','-f','make_latest=true')
release=api(f'releases/{rid}');latest=api('releases/latest');assert not release['draft'] and latest['id']==rid
# Delete only older Graphite semantic-version release entries, never tags, branches or repository history.
records=[]
for page in range(1,21):
 batch=api(f'releases?per_page=100&page={page}');records+=batch
 if len(batch)<100:break
else:raise RuntimeError('Release pagination incomplete')
deleted=[]
for old in records:
 match=re.fullmatch(r'v?(\d+)\.(\d+)\.(\d+)',old['tag_name'])
 if match and tuple(map(int,match.groups()))<(1,2,10):
  gh('api','--method','DELETE',f"repos/{REPO}/releases/{old['id']}");deleted.append(old['tag_name'])
assert api('releases/latest')['id']==rid
result={'url':release['html_url'],'tag':TAG,'latest':True,'source':SOURCE,'assets':[{'name':a['name'],'bytes':a['size'],'digest':a['digest']} for a in release['assets']],'deleted_old_releases':deleted}
(ROOT/'publication1210-result.json').write_text(json.dumps(result,indent=2)+'\n');print(json.dumps(result,indent=2))
