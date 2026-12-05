import importlib.util,json,os,pathlib,sys,tempfile,time,unittest
from unittest.mock import patch
ASSETS=pathlib.Path(__file__).resolve().parents[1]/'app/src/main/assets'
sys.path.insert(0,str(ASSETS))
from graphite_vk import Broker,BrokerError
import graphite_gateway as gateway

HASH='a'*32
TOKEN='b'*64
ACCOUNT='private-vk-account-token'
COOKIE='remixsid=private-session-cookie'

class BrokerTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.b=Broker(self.temp.name);self.requests=[]
        self.b._post=self.fake_post
    def tearDown(self):self.temp.cleanup()
    def fake_post(self,url,form,session,cookie=None):
        self.requests.append((url,form,cookie))
        if 'act=web_token' in url:
            self.assertEqual(COOKIE,cookie);return {'data':{'access_token':ACCOUNT}}
        self.assertIsNone(cookie,'Account cookie leaked outside login domain')
        if 'messages.getCallToken' in url:
            self.assertEqual(ACCOUNT,form['access_token']);return {'response':{'token':'private-call-token','api_base_url':'https://calls.okcdn.ru/'}}
        if form.get('method')=='auth.anonymLogin':
            self.assertEqual('private-call-token',json.loads(form['session_data'])['auth_token']);return {'session_key':'private-ok-key'}
        if form.get('method')=='vchat.joinConversationByLink':
            self.assertEqual(HASH,form['joinLink']);return {'turn_server':{'username':'temporary-user','credential':'temporary-pass','urls':['turn:relay.example:3478?transport=udp']}}
        if 'calls.start' in url:return {'response':{'join_link':'https://vk.com/call/join/'+HASH,'call_id':'123'}}
        raise AssertionError('Unexpected outbound request')
    def save(self):return self.b.save_session({'cookies_vk_ru':COOKIE,'user_agent':'Graphite test'})
    def test_no_session_never_falls_back_to_anonymous(self):
        with self.assertRaises(BrokerError) as caught:self.b.credentials([HASH])
        self.assertEqual('VK_ADMIN_LOGIN_REQUIRED',caught.exception.code);self.assertEqual([],self.requests)
    def test_save_validates_and_persists_private_session(self):
        self.assertTrue(self.save()['configured'])
        path=pathlib.Path(self.temp.name)/'vk-session.json'
        self.assertEqual(0o600,path.stat().st_mode&0o777)
        restarted=Broker(self.temp.name);restarted._post=self.fake_post
        result=restarted.credentials([HASH]);self.assertIn(HASH,result)
        public=json.dumps(result)
        for secret in [ACCOUNT,COOKIE,'private-call-token','private-ok-key']:self.assertNotIn(secret,public)
    def test_short_lived_credentials_are_cached(self):
        self.save();first=self.b.credentials([HASH]);count=len(self.requests)
        self.assertEqual(first,self.b.credentials([HASH]));self.assertEqual(count,len(self.requests))
        self.assertLessEqual(first[HASH]['expiresAt'],int(time.time())+240)
    def test_logout_clears_session_and_credential_cache(self):
        self.save();self.b.credentials([HASH]);self.b.forget_session()
        self.assertFalse(self.b.status()['configured']);self.assertEqual({},self.b.cache)
        with self.assertRaises(BrokerError):self.b.credentials([HASH])
    def test_logout_during_join_discards_inflight_credentials(self):
        self.save()
        def joined(h):self.b.forget_session();return dict(u='u',p='p',urls=['turn:x:3478'],expiresAt=int(time.time())+240)
        self.b._join=joined
        with self.assertRaises(BrokerError) as caught:self.b.credentials([HASH])
        self.assertEqual('VK_SESSION_CHANGED',caught.exception.code)
    def test_failed_login_does_not_replace_previous_session(self):
        self.save();before=(pathlib.Path(self.temp.name)/'vk-session.json').read_bytes()
        self.b._mint_token=lambda s:(_ for _ in ()).throw(BrokerError(409,'VK_REAUTH_REQUIRED'))
        with self.assertRaises(BrokerError):self.save()
        self.assertEqual(before,(pathlib.Path(self.temp.name)/'vk-session.json').read_bytes())
    def test_session_rejects_header_injection(self):
        with self.assertRaises(BrokerError):self.b.save_session({'cookies_vk_ru':COOKIE+'\r\nX: y','user_agent':'Test'})
        self.assertFalse(self.b.status()['configured'])
    def test_untrusted_ok_endpoint_rejected(self):
        for url in ['http://calls.okcdn.ru/','https://okcdn.ru.evil.test/','https://u:p@calls.okcdn.ru/','https://calls.okcdn.ru:8443/','https://calls.okcdn.ru/?token=x']:
            with self.subTest(url=url),self.assertRaises(BrokerError):self.b._ok_endpoint(url)
    def test_cookie_cannot_be_forwarded_to_cdn(self):
        real=Broker(self.temp.name)
        with self.assertRaises(BrokerError) as caught:real._post('https://calls.okcdn.ru/fb.do',{},dict(ua='test'),cookie=COOKIE)
        self.assertEqual('VK_UNTRUSTED_ENDPOINT',caught.exception.code)
    def test_errors_do_not_echo_credentials(self):
        with self.assertRaises(BrokerError) as caught:self.b._api_error({'error':{'error_code':14,'error_msg':COOKIE+ACCOUNT}})
        self.assertEqual('VK_INTERACTIVE_AUTH_REQUIRED',str(caught.exception))
    def test_created_calls_are_persisted_immediately(self):
        self.save();self.assertEqual([HASH],self.b.create_calls(1)['hashes'])
        data=json.loads((pathlib.Path(self.temp.name)/'vk-owned-calls.json').read_text());self.assertEqual(HASH,data[0]['hash'])

    def test_rate_limit_is_persistent_and_blocks_network(self):
        self.save()
        self.b._record_error(BrokerError(429,'VK_RATE_LIMITED'))
        restarted=Broker(self.temp.name)
        restarted._post=lambda *a,**kw:self.fail('Network called during backoff')
        self.assertGreater(restarted.status()['retryAfter'],0)
        with self.assertRaises(BrokerError):restarted.create_calls(1)
        with self.assertRaises(BrokerError):restarted.credentials([HASH])

    def test_interactive_challenge_requires_explicit_session_save(self):
        self.save();self.b._record_error(BrokerError(409,'VK_INTERACTIVE_AUTH_REQUIRED'))
        self.b.cooldown_until=0
        self.assertTrue(self.b.status()['needsReauth'])
        with self.assertRaises(BrokerError):self.b.create_calls(1)
        self.save();self.assertFalse(self.b.status()['needsReauth'])

    def test_finish_rejects_unowned_call_without_network(self):
        self.save();count=len(self.requests)
        with self.assertRaises(BrokerError) as caught:self.b.finish_calls([HASH])
        self.assertEqual('VK_CALL_NOT_OWNED',caught.exception.code)
        self.assertEqual(count,len(self.requests))

    def test_finish_uses_official_method_and_persists(self):
        self.save();call_id='12345678-1234-1234-1234-123456789abc'
        self.b._write('vk-owned-calls.json',[dict(hash=HASH,callId=call_id)])
        self.b.cache[HASH]={'expiresAt':int(time.time())+200}
        def finish(method,form):
            self.assertEqual('calls.forceFinish',method)
            self.assertEqual({'call_id':call_id},form)
            return {},1
        self.b._vk=finish
        self.assertEqual([HASH],self.b.finish_calls([HASH])['finished'])
        self.assertEqual([],self.b._read('vk-owned-calls.json'))
        self.assertNotIn(HASH,self.b.cache)

    def test_failed_finish_keeps_call_for_retry(self):
        self.b._write('vk-owned-calls.json',[dict(hash=HASH,callId='0'*36)])
        self.b._vk=lambda *a:({},0)
        with self.assertRaises(BrokerError):self.b.finish_calls([HASH])
        self.assertEqual(1,len(self.b._read('vk-owned-calls.json')))

    def test_finish_requires_documented_call_id(self):
        self.b._write('vk-owned-calls.json',[dict(hash=HASH,callId=None)])
        with self.assertRaises(BrokerError) as caught:self.b.finish_calls([HASH])
        self.assertEqual('VK_CALL_ID_UNAVAILABLE',caught.exception.code)

class GatewayTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.root=pathlib.Path(self.temp.name)
        self.meta={'private-access':dict(token=TOKEN,calls=2,workers=4)}
        self.entry=dict(password='private-access',vk_hash=HASH,label='Test',expires_at=int(time.time())+1000)
        self.patches=[patch.object(gateway,'ROOT',self.root),patch.object(gateway,'read_state',lambda:self.meta),patch.object(gateway,'find_entry',lambda p:self.entry),patch.object(gateway,'VK_BROKER')]
        for p in self.patches:p.start()
        gateway.VK_BROKER.credentials.return_value={HASH:dict(u='u',p='p',urls=['turn:x:3478'],expiresAt=int(time.time())+240)}
    def tearDown(self):
        for p in reversed(self.patches):p.stop()
        self.temp.cleanup()
    def test_personal_subscription_returns_only_assigned_calls(self):
        result=gateway.dispatch('POST','/sub/'+TOKEN+'/turn')
        self.assertEqual([HASH],list(result['hashes']));self.assertNotIn('private-access',json.dumps(result))
    def test_partial_batch_is_explicit(self):
        self.entry['vk_hash']=HASH+','+'c'*32
        result=gateway.dispatch('POST','/sub/'+TOKEN+'/turn')
        self.assertEqual(2,result['requestedCalls'])
        self.assertEqual(1,result['readyCalls'])
        self.assertTrue(result['degraded'])
    def test_complete_batch_is_not_marked_degraded(self):
        result=gateway.dispatch('POST','/sub/'+TOKEN+'/turn')
        self.assertEqual(1,result['requestedCalls'])
        self.assertEqual(1,result['readyCalls'])
        self.assertFalse(result['degraded'])
    def test_bad_token_is_rejected_before_calling_vk(self):
        with self.assertRaises(gateway.ApiError):gateway.dispatch('POST','/sub/'+'f'*64+'/turn')
        gateway.VK_BROKER.credentials.assert_not_called()
    def test_unassigned_call_is_rejected(self):
        with self.assertRaises(gateway.ApiError) as caught:gateway.dispatch('POST','/sub/'+TOKEN+'/turn',{'hash':'x'*32})
        self.assertEqual(403,caught.exception.status);gateway.VK_BROKER.credentials.assert_not_called()
    def test_expired_subscription_is_rejected(self):
        self.entry['expires_at']=1
        with self.assertRaises(gateway.ApiError) as caught:gateway.dispatch('POST','/sub/'+TOKEN+'/turn')
        self.assertEqual(410,caught.exception.status);gateway.VK_BROKER.credentials.assert_not_called()
    def test_revocation_during_join_is_rechecked(self):
        def revoked(h):self.entry['is_deactivated']=True;return {HASH:dict(u='u',p='p',urls=['turn:x'],expiresAt=int(time.time())+240)}
        gateway.VK_BROKER.credentials.side_effect=revoked
        with self.assertRaises(gateway.ApiError) as caught:gateway.dispatch('POST','/sub/'+TOKEN+'/turn')
        self.assertEqual(410,caught.exception.status)
    def test_removed_assignment_is_not_returned(self):
        def changed(h):self.entry['vk_hash']='z'*32;return {HASH:dict(u='u',p='p',urls=['turn:x'],expiresAt=int(time.time())+240)}
        gateway.VK_BROKER.credentials.side_effect=changed
        with self.assertRaises(gateway.ApiError):gateway.dispatch('POST','/sub/'+TOKEN+'/turn')
    def test_turn_endpoint_is_post_only(self):
        with self.assertRaises(gateway.ApiError) as caught:gateway.dispatch('GET','/sub/'+TOKEN+'/turn')
        self.assertEqual(405,caught.exception.status)

    def test_finish_refuses_assigned_calls(self):
        with patch.object(gateway,'all_entries',lambda:[self.entry]):
            with self.assertRaises(gateway.ApiError) as caught:
                gateway.dispatch('POST','/admin/vk/calls/finish',{'hashes':HASH})
            self.assertEqual(409,caught.exception.status)
            gateway.VK_BROKER.finish_calls.assert_not_called()

    def test_native_subscription_rechecked_after_network(self):
        result=dict(callLimit=1,workersPerCall=4,profiles=[dict(password='secret',vkHashes=HASH)])
        with patch.object(gateway,'NATIVE_HTTPS',True),patch.object(gateway,'native_https',return_value=result) as native:
            out=gateway.dispatch('POST','/sub/'+TOKEN+'/turn')
            self.assertIn(HASH,out['hashes']);self.assertEqual(2,native.call_count)

    def test_native_admin_allowlist(self):
        with patch.object(gateway,'NATIVE_HTTPS',True),patch.object(gateway,'native_https') as native:
            with self.assertRaises(gateway.ApiError):gateway.dispatch('POST','/unexpected')
            native.assert_not_called()

    def test_native_create_passes_limits_to_native_store(self):
        form=dict(vk_hash=HASH,call_limit='1',workers_per_call='4',max_devices='1')
        with patch.object(gateway,'NATIVE_HTTPS',True),patch.object(gateway,'native_https',return_value={'ok':True}) as native:
            self.assertEqual({'ok':True},gateway.dispatch('POST','/admin/passwords',form))
            native.assert_called_once_with('POST','/admin/passwords',form,'')

class AdministratorVpnTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.data={};self.created=0
        self.entry=dict(password='personal-access',subscription_token=TOKEN,vk_hash=HASH,expires_at=int(time.time())+9999,is_deactivated=False)
        self.patches=[patch.object(gateway,'ROOT',pathlib.Path(self.temp.name)),patch.object(gateway,'NATIVE_HTTPS',False),patch.object(gateway,'VK_BROKER'),patch.object(gateway,'dispatch_legacy',self.create),patch.object(gateway,'find_entry',self.find),patch.object(gateway,'read_state',lambda:{}),patch.object(gateway,'save_state',lambda x:None),patch.object(gateway,'normalized',lambda e,m:e)]
        for p in self.patches:p.start()
        gateway.VK_BROKER.status.return_value=dict(configured=True,needsReauth=False,retryAfter=0)
        gateway.VK_BROKER._read.side_effect=lambda name:self.data.get(name)
        gateway.VK_BROKER._write.side_effect=lambda name,value:self.data.update({name:dict(value)})
        gateway.VK_BROKER.create_calls.return_value={'hashes':[HASH]}
    def tearDown(self):
        for p in reversed(self.patches):p.stop()
        self.temp.cleanup()
    def create(self,method,path,form):
        self.created+=1;self.assertEqual('POST',method);self.assertEqual('/admin/passwords',path)
        self.assertEqual('1',form['call_limit']);self.assertEqual('4',form['workers_per_call']);self.assertEqual('1',form['max_devices'])
        return dict(self.entry)
    def find(self,password):
        self.assertEqual('personal-access',password);return dict(self.entry)
    def test_first_start_creates_personal_access_not_master_password(self):
        result=gateway.prepare_admin_vpn()
        self.assertEqual({'subscriptionToken':TOKEN},result)
        self.assertNotIn('password',result);self.assertEqual(1,self.created)
        gateway.VK_BROKER.create_calls.assert_called_once_with(1)
    def test_repeated_start_reuses_access_and_call(self):
        first=gateway.prepare_admin_vpn();self.assertEqual(first,gateway.prepare_admin_vpn())
        self.assertEqual(1,self.created);gateway.VK_BROKER.create_calls.assert_called_once_with(1)
    def test_missing_login_does_not_create_calls(self):
        gateway.VK_BROKER.status.return_value=dict(configured=False)
        with self.assertRaises(gateway.ApiError) as caught:gateway.prepare_admin_vpn()
        self.assertEqual('VK_ADMIN_LOGIN_REQUIRED',caught.exception.message)
        gateway.VK_BROKER.create_calls.assert_not_called();self.assertEqual(0,self.created)
    def test_required_confirmation_is_not_bypassed(self):
        gateway.VK_BROKER.status.return_value=dict(configured=True,needsReauth=True)
        with self.assertRaises(gateway.ApiError):gateway.prepare_admin_vpn()
        gateway.VK_BROKER.create_calls.assert_not_called()
    def test_vk_backoff_is_respected(self):
        gateway.VK_BROKER.status.return_value=dict(configured=True,retryAfter=60)
        with self.assertRaises(gateway.ApiError) as caught:gateway.prepare_admin_vpn()
        self.assertEqual(429,caught.exception.status)
        gateway.VK_BROKER.create_calls.assert_not_called()
    def test_disabled_access_is_not_silently_reenabled(self):
        gateway.prepare_admin_vpn();self.entry['is_deactivated']=True
        with self.assertRaises(gateway.ApiError) as caught:gateway.prepare_admin_vpn()
        self.assertEqual(410,caught.exception.status);self.assertEqual(1,self.created)
    def test_expired_access_does_not_duplicate_calls(self):
        gateway.prepare_admin_vpn();self.entry['expires_at']=1
        with self.assertRaises(gateway.ApiError):gateway.prepare_admin_vpn()
        self.assertEqual(1,self.created)
    def test_native_write_retry_reuses_persisted_hash(self):
        self.data['admin-vpn.json']={'hashes':[HASH]}
        self.assertEqual(TOKEN,gateway.prepare_admin_vpn()['subscriptionToken'])
        gateway.VK_BROKER.create_calls.assert_not_called()
    def test_concurrent_prepare_is_bounded(self):
        gateway.ADMIN_VPN_LOCK.acquire()
        try:
            with self.assertRaises(gateway.ApiError) as caught:gateway.prepare_admin_vpn()
            self.assertEqual(503,caught.exception.status)
        finally:gateway.ADMIN_VPN_LOCK.release()
    def test_native_https_mode_uses_regular_native_access(self):
        with patch.object(gateway,'NATIVE_HTTPS',True),patch.object(gateway,'native_https',return_value=dict(self.entry)) as native:
            self.assertEqual(TOKEN,gateway.prepare_admin_vpn()['subscriptionToken'])
            self.assertEqual('/admin/passwords',native.call_args.args[1])

class CallCleanupTests(unittest.TestCase):
    def test_full_vk_urls_are_preserved_as_assignments(self):
        self.assertEqual({HASH},gateway.assigned_call_hashes([{'vk_hash':'https://vk.com/call/join/'+HASH}]))
    def test_unknown_assignments_fail_closed(self):
        with self.assertRaises(gateway.ApiError):gateway.assigned_call_hashes([{'vk_hash':'unknown-format'}])
    def test_cleanup_never_finishes_assigned_or_pending_self_access(self):
        unused='c'*32;pending='d'*32
        with patch.object(gateway,'NATIVE_HTTPS',False),patch.object(gateway,'all_entries',return_value=[{'vk_hash':HASH}]),patch.object(gateway,'VK_BROKER') as broker:
            broker._read.side_effect=lambda name:({'hashes':[pending]} if name=='admin-vpn.json' else [{'hash':h} for h in [HASH,pending,unused]])
            broker.finish_calls.return_value={'finished':[unused]}
            self.assertEqual({'finished':1,'remaining':0},gateway.cleanup_unused_calls())
            broker.finish_calls.assert_called_once_with([unused])
    def test_empty_cleanup_makes_no_vk_requests(self):
        with patch.object(gateway,'NATIVE_HTTPS',False),patch.object(gateway,'all_entries',return_value=[]),patch.object(gateway,'VK_BROKER') as broker:
            broker._read.side_effect=lambda name:({} if name=='admin-vpn.json' else [])
            self.assertEqual({'finished':0,'remaining':0},gateway.cleanup_unused_calls())
            broker.finish_calls.assert_not_called()

if __name__=='__main__':unittest.main(verbosity=2)
