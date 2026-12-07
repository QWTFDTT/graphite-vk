import pathlib,unittest,importlib.util,tempfile,json,time,copy,unittest.mock as mock
R=pathlib.Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('users_backup',R/'app/src/main/assets/graphite_users_backup.py');m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
def access(token='a',**kwargs):return dict(label='User',call_limit=2,workers_per_call=4,max_devices=1,expires_at=2000000000,subscription_token=token*64,**kwargs)
class UsersBackup1221(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.root=pathlib.Path(self.tmp.name);m.DB=self.root/'passwords.json';m.CONTROL=self.root/'control';m.CONTROL.mkdir();m.LOCK=self.root/'lock';self.old={'main_password':'administrator-stays','bot_token':'never-export','passwords':{'old':access('b')},'devices':{}};m.atomic(m.DB,self.old)
 def tearDown(self):self.tmp.cleanup()
 def raw(self,entry=None):return {'format':'graphite-users-v1','users':{'passwords':{'new':entry or access()},'devices':{}},'control':{}}
 def test_export_excludes_master_and_bot(self):
  d=m.export();self.assertNotIn('main_password',d['users']);self.assertNotIn('bot_token',d['users']);self.assertEqual(self.old['passwords'],d['users']['passwords'])
 def test_restore_keeps_admin_and_existing(self):
  d,_,s=m.merge(self.old,self.raw());self.assertEqual('administrator-stays',d['main_password']);self.assertEqual(1,s['added']);self.assertEqual(self.old['passwords']['old'],d['passwords']['old'])
 def test_native_tokens_and_limits_preserved(self):
  d,_,_=m.merge(self.old,self.raw());self.assertEqual(access(),d['passwords']['new'])
 def test_existing_not_overwritten(self):
  raw=self.raw();raw['users']['passwords']={'old':access('c')};d,_,s=m.merge(self.old,raw);self.assertEqual(0,s['added']);self.assertEqual(self.old,d)
 def test_expired_not_revived(self):
  raw=self.raw();raw['users']['passwords']['new']['expires_at']=1;d,_,s=m.merge(self.old,raw);self.assertEqual(1,s['expired_skipped']);self.assertEqual(self.old,d)
 def test_paused_remains_paused(self):
  d,_,_=m.merge(self.old,self.raw(access(is_deactivated=True)));self.assertTrue(d['passwords']['new']['is_deactivated'])
 def test_duplicate_token_rejected_before_write(self):
  with self.assertRaises(ValueError):m.merge(self.old,self.raw(access('b')))
 def test_invalid_limits_rejected(self):
  a=access();a['workers_per_call']=100
  with self.assertRaises(ValueError):m.merge(self.old,self.raw(a))
 def test_master_credential_collision_rejected(self):
  raw=self.raw();raw['users']['passwords']={'administrator-stays':access()}
  with self.assertRaises(ValueError):m.merge(self.old,raw)
 def test_unknown_format_rejected(self):
  raw=self.raw();raw['format']='another-format'
  with self.assertRaises(ValueError):m.merge(self.old,raw)
 def test_missing_bound_device_rejected(self):
  with self.assertRaises(ValueError):m.merge(self.old,self.raw(access(device_ids=['phone'])))
 def test_newline_in_label_rejected(self):
  a=access();a['label']='bad\ncommand'
  with self.assertRaises(ValueError):m.merge(self.old,self.raw(a))
 def test_metadata_validated_before_stop(self):
  raw=self.raw();raw['control']={'admin-vpn.json':['bad']}
  with self.assertRaises(ValueError):m.merge(self.old,raw)
 def test_raw_wdtt_backup_accepted_without_importing_admin(self):
  d,_,_=m.merge(self.old,{'main_password':'must-not-apply','passwords':{'new':access()},'devices':{}});self.assertEqual('administrator-stays',d['main_password'])
 def stage(self,raw):
  p=self.root/'stage';p.mkdir();m.atomic(p/'payload.json',raw);return p
 def test_apply_transaction_saves_rollback(self):
  p=self.stage(self.raw());calls=[]
  with mock.patch.object(m,'service',side_effect=lambda a,b:calls.append((a,b))),mock.patch.object(m,'healthy'),mock.patch.object(m.subprocess,'check_output',return_value=b'{"family":"graphite-subscription-v1"}'):
   m.apply(p)
  r=m.read(p/'result.json');self.assertTrue(r['ok']);self.assertTrue(r['rollback_saved']);self.assertIn('new',m.read(m.DB)['passwords']);self.assertFalse((p/'payload.json').exists());self.assertTrue(list((self.root/'graphite-restore-backups').iterdir()));self.assertIn(('start','wdtt'),calls)
 def test_failure_restores_exact_old_database(self):
  p=self.stage(self.raw());healthy_calls=[]
  def health():
   healthy_calls.append(1)
   if len(healthy_calls)==1:raise RuntimeError('simulated failure')
  with mock.patch.object(m,'service'),mock.patch.object(m,'healthy',side_effect=health),mock.patch.object(m.subprocess,'check_output',return_value=b'{"family":"graphite-subscription-v1"}'):
   m.apply(p)
  r=m.read(p/'result.json');self.assertFalse(r['ok']);self.assertTrue(r['rolled_back']);self.assertEqual(self.old,m.read(m.DB))
 def test_idempotent_restore_never_stops_services(self):
  raw=self.raw();raw['users']['passwords']={'old':access('b')};p=self.stage(raw)
  with mock.patch.object(m,'service')as stop:m.apply(p);stop.assert_not_called()
  self.assertTrue(m.read(p/'result.json')['ok'])
 def test_detached_worker_survives_ssh(self):
  s=(R/'app/src/main/assets/graphite_users_backup.py').read_text();self.assertIn('start_new_session=True',s);self.assertIn('stdin=subprocess.DEVNULL',s)
 def test_no_uploaded_shell_commands(self):
  s=(R/'app/src/main/assets/graphite_users_backup.py').read_text();self.assertNotIn('shell=True',s);self.assertNotIn('eval(',s)

 def test_native_null_device_list_is_unbound(self):
  a=access();a['device_ids']=None;d,_,_=m.merge(self.old,self.raw(a));self.assertEqual([],d['passwords']['new']['device_ids'])

 def test_owned_call_registry_uses_native_list_format(self):
  raw=self.raw();raw['control']={'vk-owned-calls.json':[{'hash':'A'*20,'callId':'1'*36,'createdAt':1}]};_,meta,_=m.merge(self.old,raw);self.assertEqual(1,len(meta['vk-owned-calls.json']))
