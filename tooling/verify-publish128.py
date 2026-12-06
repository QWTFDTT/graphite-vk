"""Verify the exact signed 1.2.8 artifacts before public promotion; no VPS secrets."""
import hashlib,json,os,pathlib,re,ssl,subprocess,urllib.request,zipfile,time
ROOT=pathlib.Path(__file__).resolve().parents[1];os.chdir(ROOT)
REPO='QWTFDTT/graphite-vk';TAG='v1.2.8';SOURCE='8b2a18bf5e29f4d86389ad983814dd6f31d97296'
CERT='4b3f9785e3be8908a0b29bd90810b5cdd1d4ff23431cd90cbde73cb0c141712c'
assert os.environ['GITHUB_REPOSITORY']==REPO
manifest=json.loads((ROOT/'tooling/release128.json').read_text())
assert manifest['version']=='1.2.8' and manifest['versionCode']==13 and manifest['package']=='net.graphite.vk'
assert manifest['runtime_source_commit']==SOURCE and manifest['certificate_sha256']==CERT and manifest['prerelease'] is False
assert all(x=='pass' for x in manifest['local_checks'].values())
subprocess.run(['git','diff','--exit-code',SOURCE,'HEAD','--','app','go_client','server','scripts','go.mod','go.sum'],check=True)
expected={f'Graphite-1.2.8-{abi}.apk' for abi in ['arm64-v8a','armeabi-v7a','x86_64','universal']}
assert {x['name'] for x in manifest['artifacts']}==expected
allowed=expected|{'release128.json','SHA256SUMS.txt'};out=ROOT/'publish128';out.mkdir(exist_ok=True)
context=ssl.create_default_context(cafile=str(ROOT/'tooling/release123-ca.pem'))
for name in sorted(allowed):
 with urllib.request.urlopen('https://31.76.39.127:49192/'+name,context=context,timeout=180) as response:(out/name).write_bytes(response.read())
assert json.loads((out/'release128.json').read_text())==manifest
assert (out/'SHA256SUMS.txt').read_text()==''.join(a['sha256']+'  '+a['name']+'\n' for a in manifest['artifacts'])
tools=pathlib.Path(os.environ['ANDROID_HOME'])/'build-tools/36.0.0';assert (tools/'apksigner').is_file()
for item in manifest['artifacts']:
 path=out/item['name'];assert path.stat().st_size==item['bytes'] and hashlib.sha256(path.read_bytes()).hexdigest()==item['sha256']
 info=subprocess.check_output([str(tools/'apksigner'),'verify','--verbose','--print-certs',str(path)],text=True)
 assert set(re.findall(r'certificate SHA-256 digest:\s*([a-fA-F0-9]{64})',info))=={CERT}
 assert re.search(r'^Number of signers:\s*1\s*$',info,re.M)
 info=subprocess.check_output([str(tools/'aapt'),'dump','badging',str(path)],text=True)
 assert "package: name='net.graphite.vk' versionCode='13' versionName='1.2.8'" in info
 subprocess.run([str(tools/'zipalign'),'-c','-P','16','4',str(path)],check=True)
 with zipfile.ZipFile(path) as archive:
  assert not any('__pycache__' in n or n.endswith('.pyc') for n in archive.namelist())
  assert archive.read('assets/update_server.py')==(ROOT/'app/src/main/assets/update_server.py').read_bytes()
  assert json.loads(archive.read('assets/server-update.json'))==manifest['server']
  for name in ['server','server-arm64']:assert hashlib.sha256(archive.read('assets/'+name)).hexdigest()==manifest['server']['sha256'][name]
  abi=item['name'].removeprefix('Graphite-1.2.8-').removesuffix('.apk')
  for target in (['arm64-v8a','armeabi-v7a','x86_64'] if abi=='universal' else [abi]):
   native=archive.read('lib/'+target+'/libclient.so')
   assert all(marker in native for marker in [b'main.RequestReady',b'main.RequestRawReady',b'main.workerGenerationRef',b'obfsPacketConn'])

def gh(*args):return subprocess.check_output(['gh',*args],text=True)
records=json.loads(gh('api','repos/'+REPO+'/releases?per_page=30'));existing=[x for x in records if x['tag_name']==TAG];assert len(existing)<=1
if existing:
 release=existing[0]
 assert release['draft'] is True,'Refusing to overwrite a published release'
 subprocess.run(['git','diff','--exit-code',SOURCE,release['target_commitish'],'--','app','go_client','server','scripts','go.mod','go.sum'],check=True)
else:
 subprocess.run(['gh','release','create',TAG,'--repo',REPO,'--target',os.environ['GITHUB_SHA'],'--title','Graphite 1.2.8 — обновление сервера и восстановление потоков','--notes-file','RELEASE-NOTES-1.2.8.md','--draft'],check=True)
 release=next(x for x in json.loads(gh('api','repos/'+REPO+'/releases?per_page=30')) if x['tag_name']==TAG)
release_id=release['id'];release=json.loads(gh('api',f'repos/{REPO}/releases/{release_id}'))
assert release['draft'] is True and {a['name'] for a in release['assets']}<=allowed
for item in release['assets']:
 path=out/item['name'];assert item['size']==path.stat().st_size and item['digest']=='sha256:'+hashlib.sha256(path.read_bytes()).hexdigest()
missing=allowed-{x['name'] for x in release['assets']}
if missing:subprocess.run(['gh','release','upload',TAG,'--repo',REPO,*[str(out/name) for name in sorted(missing)]],check=True)
release=json.loads(gh('api',f'repos/{REPO}/releases/{release_id}'))
assert release['draft'] is True and {a['name'] for a in release['assets']}==allowed
for item in release['assets']:
 path=out/item['name'];assert item['size']==path.stat().st_size and item['digest']=='sha256:'+hashlib.sha256(path.read_bytes()).hexdigest()
# Numeric-ID promotion avoids draft-by-tag REST visibility/cache problems.
gh('api','--method','PATCH',f'repos/{REPO}/releases/{release_id}','-F','draft=false','-F','prerelease=false','-f','make_latest=true')
release=json.loads(gh('api',f'repos/{REPO}/releases/{release_id}'))
for attempt in range(20):
 latest=json.loads(gh('api','repos/'+REPO+'/releases/latest?verify='+str(time.time_ns())))
 if latest['id']==release_id:break
 time.sleep(3)
assert release['draft'] is False and release['prerelease'] is False and latest['id']==release_id
result={'release_id':release_id,'tag':TAG,'url':release['html_url'],'published_at':release['published_at'],'latest':True,'source':SOURCE,'target':release['target_commitish'],'assets':[{'name':a['name'],'bytes':a['size'],'digest':a['digest']} for a in release['assets']]}
(ROOT/'publication128-result.json').write_text(json.dumps(result,indent=2)+'\n');print(json.dumps(result,indent=2))
