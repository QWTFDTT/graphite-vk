from pathlib import Path
import json,subprocess,os,urllib.request,urllib.error,urllib.parse
ROOT=Path.cwd();DATA=Path(os.environ['RUNNER_TEMP']);plan=json.loads((DATA/'cleanup-plan.json').read_text());branches=json.loads((DATA/'branch-archive-plan.json').read_text())
assert os.environ['GITHUB_REPOSITORY']=='QWTFDTT/graphite-vk'
assert subprocess.check_output(['git','branch','--show-current'],text=True).strip()=='fix/performance-control-1.2.20'
archive=ROOT/'docs/changelog';archive.mkdir(exist_ok=True)
for name in plan['archive_notes']:
 assert name.startswith('RELEASE-NOTES')and'/'not in name
 src=ROOT/name;dst=archive/name
 if not src.exists():continue
 if dst.exists():assert src.read_bytes()==dst.read_bytes();src.unlink()
 else:src.rename(dst)
for name in plan['delete']:
 assert name=='release-manifest.json'or(name.startswith('tooling/')and'..'not in name)
 (ROOT/name).unlink(missing_ok=True)
entries=sorted(p.name for p in archive.glob('RELEASE-NOTES*.md'))
(archive/'README.md').write_text('# Архив изменений Graphite\n\nАктуальный выпуск: [1.2.20](../../RELEASE-NOTES-1.2.20.md). Исторические записи описывают состояние своих версий, а не обещания текущей сборки. APK и исходники сохранены в релизах и тегах.\n\n'+''.join('- ['+n.removeprefix('RELEASE-NOTES-').removesuffix('.md')+']('+n+')\n'for n in entries))
subprocess.run(['git','config','user.name','github-actions[bot]'],check=True);subprocess.run(['git','config','user.email','41898282+github-actions[bot]@users.noreply.github.com'],check=True)
subprocess.run(['git','add','-A'],check=True)
if subprocess.run(['git','diff','--cached','--quiet']).returncode:
 subprocess.run(['git','commit','-m','chore: archive release notes and remove obsolete publication payloads'],check=True)
 subprocess.run(['git','push','origin','HEAD:refs/heads/fix/performance-control-1.2.20'],check=True)
repo=os.environ['GITHUB_REPOSITORY'];token=os.environ['GH_TOKEN']
def api(path,method='GET',data=None):
 req=urllib.request.Request('https://api.github.com/repos/'+repo+'/'+path,data=json.dumps(data).encode()if data is not None else None,method=method,headers={'Authorization':'Bearer '+token,'Accept':'application/vnd.github+json','Content-Type':'application/json','X-GitHub-Api-Version':'2022-11-28'})
 with urllib.request.urlopen(req,timeout=30)as response:
  raw=response.read();return json.loads(raw)if raw else None
archived=[];skipped=[]
for item in branches:
 name=item['name'];sha=item['sha'];assert name not in['main','fix/performance-control-1.2.20','maintenance/repository-1220']
 ref=urllib.parse.quote('heads/'+name,safe='/')
 try:current=api('git/ref/'+ref)
 except urllib.error.HTTPError as e:
  if e.code==404:continue
  raise
 if current['object']['sha']!=sha:skipped.append(name);continue
 tag='refs/tags/archive/2026-12-07/'+name
 try:api('git/refs','POST',{'ref':tag,'sha':sha})
 except urllib.error.HTTPError as e:
  if e.code!=422:raise
 assert api('git/ref/'+urllib.parse.quote(tag.removeprefix('refs/'),safe='/'))['object']['sha']==sha
 # Do not delete a branch changed since our explicit inventory.
 assert api('git/ref/'+ref)['object']['sha']==sha
 api('git/refs/'+ref,'DELETE');archived.append(name)
proof={'archived_branches':archived,'changed_branches_not_deleted':skipped,'obsolete_publication_files_removed':len(plan['delete']),'release_notes_archived':len(plan['archive_notes']),'release_assets_deleted':False,'tags_preserved':True,'source_head':subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip()}
(DATA/'cleanup1220-result.json').write_text(json.dumps(proof,indent=2));print(json.dumps(proof,indent=2))
