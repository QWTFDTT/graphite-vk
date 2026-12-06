"""Updater transaction tests run only in temporary directories, never real wdtt.service."""
import sys
from unittest.mock import patch
sys.dont_write_bytecode=True
import importlib.util,json,os,pathlib,platform,struct,subprocess,tempfile,types,unittest
ROOT=pathlib.Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('graphite_update128',ROOT/'app/src/main/assets/update_server.py');mod=importlib.util.module_from_spec(spec);spec.loader.exec_module(mod)

class ServerUpdateTransactionTests(unittest.TestCase):
 def setUp(self):
  self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup);self.root=pathlib.Path(self.temp.name)
  self.stage=self.root/'staging';self.stage.mkdir(mode=0o700);self.binary=self.root/'bin'/'server';self.binary.parent.mkdir()
  machine=62 if platform.machine()=='x86_64' else 183
  header=b'\x7fELF\x02\x01'+b'\0'*12+struct.pack('<H',machine)
  self.binary.write_bytes(header+b'graphite-subscription-v1 old');self.binary.chmod(0o755)
  (self.stage/'server').write_bytes(header+b'graphite-subscription-v1 new');(self.stage/'server').chmod(0o700)
  self.old=mod.digest(self.binary);self.new=mod.digest(self.stage/'server')
  self.config=self.root/'config';self.config.mkdir();self.database=self.config/'passwords.json'
  self.data={'passwords':{'test-password':{'label':'QA','max_devices':1,'device_ids':['qa-phone'],'call_limit':4,'workers_per_call':8,'subscription_token':'synthetic-test-token'}},'devices':{'qa-phone':{'device_id':'qa-phone','priv_key':'synthetic-test-key','pub_key':'synthetic-test-public','ip':'10.66.0.1'}}}
  self.database.write_text(json.dumps(self.data));(self.config/'admin.token').write_text('synthetic-admin');(self.config/'main.password').write_text('synthetic-owner')
  self.proc=self.root/'proc';p=self.proc/'123';p.mkdir(parents=True);(p/'exe').symlink_to(self.binary)
  (p/'cmdline').write_bytes(str(self.binary).encode()+b'\0-config-dir\0'+str(self.config).encode()+b'\0')
  self.is_active=True;self.events=[];self.fail_new=False;self.fail_all=False;self.mutate=False;self.bad_probe=False;self.bad_health=False
  self.updater=mod.Updater(self.stage,self.new,self.old,str(self.binary),str(self.root/'backups'),self.run_command,str(self.proc),lambda _:None)
  self.updater.healthy=lambda expected:self.is_active and mod.digest(self.binary)==expected and not(self.bad_health and expected==self.new)
 def run_command(self,args,**kwargs):
  self.events.append(args);code=0;out=''
  if args[0]==str(self.binary):out=json.dumps({'family':mod.FAMILY,'revision':self.installed_revision})
  elif args[0]==str(self.stage/'server'):
   out=json.dumps({'family':mod.FAMILY,'revision':mod.REVISION,'worker_generation':not self.bad_probe})
  elif args[:2]==['systemctl','is-active']:code=0 if self.is_active else 3
  elif args[:2]==['systemctl','show']:out='123\n'
  elif args[:2]==['systemctl','cat']:out='[Service]\nExecStart='+str(self.binary)+' -config-dir '+str(self.config)+'\n'
  elif args[:2]==['systemctl','stop']:self.is_active=False
  elif args[:2]==['systemctl','start']:
   is_new=mod.digest(self.binary)==self.new
   if self.fail_all or (self.fail_new and is_new):code=1;self.is_active=False
   else:
    self.is_active=True
    if self.mutate and is_new:self.database.write_text('{"passwords":{},"devices":{}}')
  return types.SimpleNamespace(returncode=code,stdout=out,stderr='')
 def assert_not_stopped(self):self.assertFalse(any(x[:2]==['systemctl','stop'] for x in self.events))
 def test_preflight_is_read_only_for_service_and_accesses(self):
  p=self.updater.preflight();self.assertEqual(self.old,p['old_sha256']);self.assert_not_stopped();self.assertEqual(self.old,mod.digest(self.binary));self.assertEqual(self.data,json.loads(self.database.read_text()))
 def test_success_preserves_credentials_bindings_and_keys(self):
  s=self.updater.apply();self.assertEqual('success',s['phase']);self.assertEqual(self.new,mod.digest(self.binary));self.assertEqual(self.data,json.loads(self.database.read_text()));self.assertEqual('synthetic-admin',(self.config/'admin.token').read_text());self.assertTrue((pathlib.Path(s['backup'])/'config/passwords.json').exists())
 def test_bad_upload_never_stops_service(self):
  (self.stage/'server').write_bytes(b'broken');s=self.updater.apply();self.assertEqual('failed',s['phase']);self.assert_not_stopped();self.assertEqual(self.old,mod.digest(self.binary))
 def test_foreign_family_never_stops_or_replaces_service(self):
  self.binary.write_bytes(b'foreign-native-admin');self.updater.expected_old=mod.digest(self.binary)
  with self.assertRaisesRegex(mod.UpdateError,'DIFFERENT_SERVER_FAMILY'):self.updater.preflight()
  self.assert_not_stopped()
 def test_newer_server_version_is_never_downgraded(self):
  self.binary.write_bytes(self.binary.read_bytes()+b' upgrade-check');self.updater.expected_old=mod.digest(self.binary);self.installed_revision='1.2.9'
  with self.assertRaisesRegex(mod.UpdateError,'NEWER_SERVER_INSTALLED'):self.updater.preflight()
  self.assert_not_stopped()
 def test_changed_binary_after_confirmation_is_rejected(self):
  self.binary.write_bytes(b'graphite-subscription-v1 changed')
  with self.assertRaisesRegex(mod.UpdateError,'SERVER_CHANGED_SINCE_CONFIRMATION'):self.updater.preflight()
  self.assert_not_stopped()
 def test_incompatible_flags_rejected_before_stopping(self):
  self.bad_probe=True
  with self.assertRaisesRegex(mod.UpdateError,'INCOMPATIBLE_SERVICE_ARGUMENTS'):self.updater.preflight()
  self.assert_not_stopped()
 def test_new_service_start_failure_restores_previous_binary(self):
  self.fail_new=True;s=self.updater.apply();self.assertEqual('rolled_back',s['phase']);self.assertEqual(self.old,mod.digest(self.binary));self.assertTrue(self.is_active)
 def test_health_failure_restores_previous_binary(self):
  self.bad_health=True;s=self.updater.apply();self.assertEqual('rolled_back',s['phase']);self.assertEqual(self.old,mod.digest(self.binary));self.assertTrue(self.is_active)
 def test_missing_users_triggers_database_and_binary_rollback(self):
  self.mutate=True;s=self.updater.apply();self.assertEqual('rolled_back',s['phase']);self.assertEqual(self.old,mod.digest(self.binary));self.assertEqual(self.data,json.loads(self.database.read_text()))
 def test_rollback_failure_is_explicit_not_false_success(self):
  self.fail_all=True;s=self.updater.apply();self.assertEqual('rollback_failed',s['phase']);self.assertEqual(self.old,mod.digest(self.binary));self.assertFalse(self.is_active)
 def test_terminal_operation_is_idempotent(self):
  self.assertEqual('success',self.updater.apply()['phase']);events=len(self.events);self.assertEqual('success',self.updater.apply()['phase']);self.assertEqual(events,len(self.events))
 def test_same_file_is_noop_without_restart(self):
  (self.stage/'server').write_bytes(self.binary.read_bytes());self.updater.sha=self.old;s=self.updater.apply();self.assertEqual('up_to_date',s['phase']);self.assert_not_stopped()
 def test_resume_after_interruption_restores_backup(self):
  original=self.updater.healthy
  def interrupt(expected):raise KeyboardInterrupt()
  self.updater.healthy=interrupt
  with self.assertRaises(KeyboardInterrupt):self.updater.apply()
  self.assertEqual('checking',self.updater.status()['phase']);self.updater.healthy=original
  self.assertEqual('rolled_back',self.updater.rollback()['phase']);self.assertEqual(self.old,mod.digest(self.binary))
 def test_backup_permissions_are_private(self):
  s=self.updater.apply();self.assertEqual(0o700,pathlib.Path(s['backup']).stat().st_mode&0o777);self.assertEqual(0o600,self.updater.status_file.stat().st_mode&0o777)
 def test_not_enough_disk_space_blocks_before_stop(self):
  with patch.object(mod.shutil,'disk_usage',return_value=types.SimpleNamespace(free=1)):
   with self.assertRaisesRegex(mod.UpdateError,'NOT_ENOUGH_BACKUP_SPACE'):self.updater.preflight()
  self.assert_not_stopped()
 def test_oversize_backup_blocks_before_stop(self):
  large=self.config/'large.bin'
  with large.open('wb') as f:f.truncate(129*1024*1024)
  with self.assertRaisesRegex(mod.UpdateError,'CONFIG_BACKUP_TOO_LARGE'):self.updater.preflight()
  self.assert_not_stopped()
 def test_interruption_before_backup_does_not_stop_server(self):
  self.updater.save('validating');self.assertEqual('failed',self.updater.rollback()['phase']);self.assert_not_stopped();self.assertEqual(self.old,mod.digest(self.binary))
 def test_cli_does_not_allow_overriding_production_unit_or_binary(self):
  text=(ROOT/'app/src/main/assets/update_server.py').read_text();self.assertNotIn("add_argument('--binary'",text);self.assertNotIn("add_argument('--service'",text)
 def test_android_button_and_persistent_job_recovery_are_wired(self):
  ui=(ROOT/'app/src/main/java/com/wdtt/client/GraphiteServerUpdateUi.kt').read_text();bridge=(ROOT/'app/src/main/java/com/wdtt/client/GraphiteServerUpdater.kt').read_text()
  self.assertIn('if(!confirmed)throw GraphiteUpdateNeedsConfirmation()',bridge)
  self.assertIn('Обновить сервер',ui);self.assertIn('Проверить обновление',ui);self.assertIn('Обновить и перезапустить',ui);self.assertIn('ExecStopPost=',bridge);self.assertIn('systemd-run',bridge);self.assertIn('.commit()',bridge);self.assertNotIn('deploy.sh',bridge)
 def test_stable_health_requires_owned_listening_sockets(self):
  del self.updater.healthy
  p=self.proc/'123';(p/'fd').mkdir();(p/'net').mkdir();(p/'fd/4').symlink_to('socket:[1234]');(p/'net/tcp').write_text('header\n0: local remote 0A 0 0 0 0 0 1234\n')
  self.assertTrue(self.updater.healthy(self.old,timeout=1))

if __name__=='__main__':unittest.main()
