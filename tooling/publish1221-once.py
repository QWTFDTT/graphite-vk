import pathlib,json,hashlib,ssl,urllib.request,subprocess,os,re,zipfile,time,tempfile,ast
ROOT=pathlib.Path.cwd();REPO='QWTFDTT/graphite-vk';TAG='v1.2.21';SOURCE='c211c194512ee3c660ebd7c98b6bd177cd95a128'
m=json.loads((ROOT/'tooling/release1221.json').read_text())
assert m['runtime_source_commit']==SOURCE and m['versionCode']==25 and m['version']=='1.2.21'
assert m['jvm_tests']==191 and m['jvm_failures']==0 and m['python_tests']==179
assert m['go_tests_passed'] and m['server_tests_passed'] and m['device_validation']=='not_performed'
b=m['native_backup_restore_e2e'];assert b['real_native_restore'] and b['keys_tokens_limits_expiry_preserved'] and b['post_write_failure_rollback'] and b['idempotent_without_restart'] and not b['production_changed']
assert m['default_provider']=='auto-vk-calls-then-teams' and m['live_readonly_user_export']['validated']
e=m['multichannel_e2e'];assert e['direct_vps_blocked'] and e['independent_guest_groups'] and e['control_relay_and_account_turn_ok']
assert {x['case'] for x in e['cases'] if x['https_via_turn'] and x['exit_ip']=='195.82.146.67'}=={'teams-2x4-udp','teams-2x4-tcp','account-1x4-udp'}
assert all(x['ready_lines']>=x['requested_workers']for x in e['cases'])
subprocess.run(['git','diff','--exit-code',SOURCE,'HEAD','--','app','go_client','server','scripts','tests','go.mod','go.sum'],check=True)
out=ROOT/'publish1221';out.mkdir(exist_ok=True)
context=ssl.create_default_context(cafile=str(ROOT/'tooling/release1221-ca.pem'))
allowed={x['name'] for x in m['artifacts']}|{'release1221.json','SHA256SUMS.txt'}
assert len(allowed)==6
for name in sorted(allowed):
 with urllib.request.urlopen('https://31.76.39.127:49195/'+name,context=context,timeout=180) as r:(out/name).write_bytes(r.read())
assert json.loads((out/'release1221.json').read_text())==m
assert (out/'SHA256SUMS.txt').read_text()==''.join(x['sha256']+'  '+x['name']+'\n' for x in m['artifacts'])
tools=pathlib.Path(os.environ['ANDROID_HOME'])/'build-tools/36.0.0'
for x in m['artifacts']:
 p=out/x['name'];assert p.stat().st_size==x['bytes'] and hashlib.sha256(p.read_bytes()).hexdigest()==x['sha256']
 info=subprocess.check_output([str(tools/'apksigner'),'verify','--verbose','--print-certs',str(p)],text=True)
 assert set(re.findall(r'certificate SHA-256 digest:\s*([a-fA-F0-9]{64})',info))=={m['certificate_sha256']}
 info=subprocess.check_output([str(tools/'aapt'),'dump','badging',str(p)],text=True)
 assert "package: name='net.graphite.vk' versionCode='25' versionName='1.2.21'" in info
 subprocess.run([str(tools/'zipalign'),'-c','-P','16','4',str(p)],check=True)
 with zipfile.ZipFile(p) as z:
  assert json.loads(z.read('assets/server-update.json'))==m['server']
  for n,h in m['server']['sha256'].items():assert hashlib.sha256(z.read('assets/'+n)).hexdigest()==h
  assert z.read('assets/graphite_users_backup.py')==(ROOT/'app/src/main/assets/graphite_users_backup.py').read_bytes()
  assert z.read('assets/graphite_gateway.py')==(ROOT/'app/src/main/assets/graphite_gateway.py').read_bytes()
  assert z.read('assets/update_server.py')==(ROOT/'app/src/main/assets/update_server.py').read_bytes()
  tree=ast.parse(z.read('assets/update_server.py'))
  revision=next(n.value.value for n in tree.body if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id=='REVISION' for t in n.targets))
  assert revision==m['server']['revision']
  with tempfile.TemporaryDirectory() as tmp:
   candidate=pathlib.Path(tmp)/'server';candidate.write_bytes(z.read('assets/server'));candidate.chmod(0o700)
   probe=json.loads(subprocess.check_output([str(candidate),'-upgrade-check'],text=True))
   assert probe['revision']==revision and probe['family']=='graphite-subscription-v1'
  libs=[n for n in z.namelist() if re.fullmatch(r'lib/[^/]+/libclient.so',n)]
  assert libs and all(b'main.graphiteTeamsHelper' in z.read(n) and b'main.newTeamsProvider' in z.read(n) and b'u.myteam.vmailru.net' in z.read(n) for n in libs)

def gh(*args):return subprocess.check_output(['gh',*args],text=True)
def api(path):return json.loads(gh('api','repos/'+REPO+'/'+path+('&' if '?' in path else '?')+'verify='+str(time.time_ns())))
records=api('releases?per_page=100');existing=[x for x in records if x['tag_name']==TAG]
if not existing:
 release=json.loads(gh('api','--method','POST',f'repos/{REPO}/releases','-f','tag_name='+TAG,'-f','target_commitish='+SOURCE,'-f','name=Graphite 1.2.21 — звонки, автоматический TARVIS и резервные копии','-f','body='+(ROOT/'RELEASE-NOTES-1.2.21.md').read_text(),'-F','draft=true','-F','prerelease=false'))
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
release=api(f'releases/{rid}');assert not release['draft']
for attempt in range(12):
 if api('releases/latest')['id']==rid:break
 time.sleep(3)
else:raise RuntimeError('Latest release not confirmed')
result={'url':release['html_url'],'tag':TAG,'latest':True,'source':SOURCE,'versionCode':m['versionCode'],'jvm_tests':m['jvm_tests'],'assets':[{'name':a['name'],'bytes':a['size'],'digest':a['digest']} for a in release['assets']]}
(ROOT/'publication1221-result.json').write_text(json.dumps(result,indent=2)+'\n');print(json.dumps(result,indent=2))

# Explicit user request: remove older releases only after latest APK is fully verified.
planned=[(472747112, 'v1.2.20'), (472702636, 'v1.2.19'), (472660849, 'v1.2.18'), (472490931, 'v1.2.17'), (472451438, 'v1.2.16'), (472361191, 'v1.2.15'), (472287078, 'v1.2.14'), (471467561, 'v1.2.13'), (471429695, 'v1.2.12'), (471416259, 'v1.2.11'), (471364864, 'v1.2.10')]
assert api('releases/latest')['id']==rid
assert any(a['name']=='Graphite-1.2.21-universal.apk' and a['digest']=='sha256:2771e21e1b94243a34430c243163e4eb0b8959b8751144a9153881565aa56104' for a in release['assets'])
old_records=api('releases?per_page=100')
(ROOT/'retired-releases1221.json').write_text(json.dumps(old_records,indent=2)+'\n')
deleted=[]
for old_id,old_tag in planned:
    found=next((x for x in old_records if x['id']==old_id),None)
    if found is None:continue
    assert found['tag_name']==old_tag and old_id!=rid and not found['draft']
    assert old_tag.startswith('v1.2.') and int(old_tag.split('.')[-1])<21
    assert api('releases/latest')['id']==rid
    gh('api','--method','DELETE',f'repos/{REPO}/releases/{old_id}')
    deleted.append(old_tag)
remaining=api('releases?per_page=100')
assert all(x['id']not in {p[0]for p in planned}for x in remaining)
result['old_releases_deleted']=deleted
result['source_history_and_tags_preserved']=True
(ROOT/'publication1221-result.json').write_text(json.dumps(result,indent=2)+'\n')
retry=subprocess.run(['gh','api','--method','POST',f'repos/{REPO}/actions/runs/47900972644/rerun'],capture_output=True,text=True)
result['main_ci_retry_requested']=retry.returncode==0
print('Older releases removed:',deleted,'Main CI retry requested:',retry.returncode==0)

# Archive each exact tip before removing completed work branches; never delete releases/main.
assert api('pulls/25')['merged'] is True
retired=[('feat/automatic-reserve-backup-1.2.21',SOURCE),('publish/vps-1.2.21',os.environ['GITHUB_SHA'])]
archived=[]
for branch,expected in retired:
 assert branch!='main'
 current=api('git/ref/heads/'+branch)
 if current['object']['sha']!=expected:continue
 ref='refs/tags/archive/2026-12-07/'+branch
 old=json.loads(gh('api',f'repos/{REPO}/git/matching-refs/tags/archive/2026-12-07/'+branch))
 if not old:gh('api','--method','POST',f'repos/{REPO}/git/refs','-f','ref='+ref,'-f','sha='+expected)
 assert api('git/ref/tags/archive/2026-12-07/'+branch)['object']['sha']==expected
 assert api('git/ref/heads/'+branch)['object']['sha']==expected
 gh('api','--method','DELETE',f'repos/{REPO}/git/refs/heads/'+branch)
 archived.append(branch)
result['completed_branches_archived_and_removed']=archived
(ROOT/'publication1221-result.json').write_text(json.dumps(result,indent=2)+'\n');print(json.dumps(result,indent=2))
