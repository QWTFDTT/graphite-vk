"""One-version signed artifact verifier/publisher. Never receives VPS secrets."""
import hashlib,json,os,pathlib,re,ssl,subprocess,urllib.request,zipfile
R=pathlib.Path(__file__).resolve().parent.parent
os.chdir(R)
repo='QWTFDTT/graphite-vk';tag='v1.2.7';source='fa4598a31c3d9a49b575384e37217fd10eaca7a5'
assert os.environ['GITHUB_REPOSITORY']==repo, 'Verification assertion at source line 6'
m=json.loads((R/'tooling/release127.json').read_text())
assert m['version']=='1.2.7' and m['versionCode']==12 and m['runtime_source_commit']==source, 'Verification assertion at source line 8'
assert m['package']=='net.graphite.vk' and m['prerelease'] is False, 'Verification assertion at source line 9'
assert all(v=='pass' for v in m['local_checks'].values()), 'Verification assertion at source line 10'
subprocess.run(['git','diff','--exit-code',source,'HEAD','--','app','go_client','server','scripts','go.mod','go.sum'],check=True)
assert m['certificate_sha256']=='4b3f9785e3be8908a0b29bd90810b5cdd1d4ff23431cd90cbde73cb0c141712c', 'Verification assertion at source line 12'
expected={f'Graphite-1.2.7-{abi}.apk' for abi in ['arm64-v8a','armeabi-v7a','x86_64','universal']}
assert {a['name'] for a in m['artifacts']}==expected, 'Verification assertion at source line 14'
out=R/'publish127';out.mkdir(exist_ok=True)
ctx=ssl.create_default_context(cafile=str(R/'tooling/release123-ca.pem'))
for name in sorted(expected|{'release127.json','SHA256SUMS.txt'}):
 with urllib.request.urlopen('https://31.76.39.127:49191/'+name,context=ctx,timeout=180) as response:
  (out/name).write_bytes(response.read())
assert json.loads((out/'release127.json').read_text())==m, 'Verification assertion at source line 20'
assert (out/'SHA256SUMS.txt').read_text()==''.join(a['sha256']+'  '+a['name']+'\n' for a in m['artifacts']), 'Verification assertion at source line 21'
android=pathlib.Path(os.environ['ANDROID_HOME']);tools=android/'build-tools/36.0.0'
assert (tools/'apksigner').exists(), 'Android build-tools 36.0.0 required'
for a in m['artifacts']:
 p=out/a['name'];assert p.stat().st_size==a['bytes'];assert hashlib.sha256(p.read_bytes()).hexdigest()==a['sha256']
 report=subprocess.check_output([str(tools/'apksigner'),'verify','--verbose','--print-certs',str(p)],text=True)
 digests=re.findall(r'certificate SHA-256 digest:\s*([0-9a-fA-F]{64})',report)
 assert digests and {x.lower() for x in digests}=={m['certificate_sha256']};assert re.search(r'^Number of signers:\s*1\s*$',report,re.M)
 badging=subprocess.check_output([str(tools/'aapt'),'dump','badging',str(p)],text=True)
 assert "package: name='net.graphite.vk' versionCode='12' versionName='1.2.7'" in badging, 'Verification assertion at source line 30'
 subprocess.run([str(tools/'zipalign'),'-c','-P','16','4',str(p)],check=True)
 with zipfile.ZipFile(p) as z:
  targets=['arm64-v8a','armeabi-v7a','x86_64'] if 'universal' in p.name else [p.name.removeprefix('Graphite-1.2.7-').removesuffix('.apk')]
  for abi in targets:
   native=z.read('lib/'+abi+'/libclient.so')
   assert all(x in native for x in [b'main.RequestReady',b'main.RequestRawReady',b'main.workerGenerationRef',b'obfsPacketConn']), 'Verification assertion at source line 36'

def gh(*args):
 return subprocess.check_output(['gh',*args],text=True)
# Resume only this already-created draft; never overwrite a published release.
records=json.loads(gh('api','repos/'+repo+'/releases?per_page=20'))
existing=[x for x in records if x['tag_name']==tag]
assert len(existing)<=1
if existing:
    release=existing[0]
    assert release['draft'] is True, 'Refusing to overwrite a published release'
    assert release['id']==471143234, 'Unexpected pre-existing release'
    assert release['target_commitish']=='1ba3b63b4d770bd2df710cbe11a8d4c3f80468ae', 'Unexpected draft source'
    subprocess.run(['git','diff','--exit-code',source,release['target_commitish'],'--','app','go_client','server','scripts','go.mod','go.sum'],check=True)
else:
    subprocess.run(['gh','release','create',tag,'--repo',repo,'--target',os.environ['GITHUB_SHA'],'--title','Graphite 1.2.7 — переподключение потоков','--notes-file','RELEASE-NOTES-1.2.7.md','--draft'],check=True)
    release=next(x for x in json.loads(gh('api','repos/'+repo+'/releases?per_page=20')) if x['tag_name']==tag)
release=json.loads(gh('api','repos/'+repo+'/releases/'+str(release['id'])))
allowed=expected|{'release127.json','SHA256SUMS.txt'}
assert {x['name'] for x in release['assets']}<=allowed, 'Unexpected draft assets'
for asset in release['assets']:
    path=out/asset['name']
    assert asset['size']==path.stat().st_size and asset['digest']=='sha256:'+hashlib.sha256(path.read_bytes()).hexdigest(), 'Existing draft asset mismatch'
missing=allowed-{x['name'] for x in release['assets']}
if missing:
    subprocess.run(['gh','release','upload',tag,'--repo',repo,*[str(out/n) for n in sorted(missing)]],check=True)
release=json.loads(gh('api','repos/'+repo+'/releases/'+str(release['id'])))
assert release['draft'] is True and {a['name'] for a in release['assets']}==expected|{'release127.json','SHA256SUMS.txt'}, 'Verification assertion at source line 48'
for asset in release['assets']:
 p=out/asset['name'];assert asset['size']==p.stat().st_size
 assert asset['digest']=='sha256:'+hashlib.sha256(p.read_bytes()).hexdigest(), 'Verification assertion at source line 51'
subprocess.run(['gh','release','edit',tag,'--repo',repo,'--draft=false','--prerelease=false','--latest'],check=True)
latest=json.loads(gh('api','repos/'+repo+'/releases/latest'))
assert latest['tag_name']==tag and not latest['draft'] and not latest['prerelease'], 'Verification assertion at source line 54'
print(json.dumps({'release_url':latest['html_url'],'tag':tag,'latest':True,'verified_assets':[{k:a[k] for k in ['name','size','digest']} for a in latest['assets']],'device_validation':'pending'},indent=2))
