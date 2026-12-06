import concurrent.futures,pathlib,sys,tempfile,threading,time,unittest
sys.path.insert(0,str(pathlib.Path(__file__).resolve().parents[1]/'app/src/main/assets'))
from graphite_vk import Broker,BrokerError
H='a'*32
class BrokerConcurrencyTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup)
        self.b=Broker(self.temp.name);self.b._session_token=lambda:({},'test-token')
    def value(self):return dict(u='synthetic-user',p='synthetic-pass',urls=['turn:example.invalid:3478'],expiresAt=int(time.time())+240)
    def test_warm_cache_does_not_need_cold_batch_capacity(self):
        self.b.cache[H]=self.value();self.b.batch_gate.acquire();self.b.batch_gate.acquire()
        try:self.assertEqual({H:self.value()},self.b.credentials([H]))
        finally:self.b.batch_gate.release();self.b.batch_gate.release()
    def test_concurrent_same_call_has_one_join(self):
        started=threading.Event();release=threading.Event();following=threading.Event();calls=[]
        def join(h):calls.append(h);started.set();self.assertTrue(release.wait(3));return self.value()
        original=self.b._joined_credentials
        def shared(h,g):
            with self.b.cache_lock:
                if (g,h) in self.b.inflight:following.set()
            return original(h,g)
        self.b._join=join;self.b._joined_credentials=shared
        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as p:
            first=p.submit(self.b.credentials,[H]);self.assertTrue(started.wait(2))
            second=p.submit(self.b.credentials,[H]);self.assertTrue(following.wait(2));release.set()
            self.assertEqual(first.result(3),second.result(3))
        self.assertEqual([H],calls);self.assertEqual({},self.b.inflight)
    def test_failed_join_releases_singleflight_and_can_retry_explicitly(self):
        self.b._join=lambda h:(_ for _ in ()).throw(BrokerError(502,'VK_CREDENTIALS_UNAVAILABLE'))
        with self.assertRaises(BrokerError):self.b.credentials([H])
        self.assertEqual({},self.b.inflight);self.assertNotIn(H,self.b.cache)
        self.b._join=lambda h:self.value();self.assertIn(H,self.b.credentials([H]))
    def test_session_change_cannot_publish_old_credentials(self):
        def joined(h):self.b.generation+=1;return self.value()
        self.b._join=joined
        with self.assertRaises(BrokerError) as e:self.b.credentials([H])
        self.assertEqual('VK_SESSION_CHANGED',e.exception.code);self.assertNotIn(H,self.b.cache)
    def test_cached_result_is_copy_not_shared_mutable_record(self):
        self.b.cache[H]=self.value();a=self.b.credentials([H]);a[H]['p']='changed'
        self.assertEqual('synthetic-pass',self.b.cache[H]['p'])
    def test_backoff_still_blocks_even_warm_cache(self):
        self.b.cache[H]=self.value();self.b.cooldown_until=time.time()+300
        with self.assertRaises(BrokerError) as e:self.b.credentials([H])
        self.assertEqual('VK_RATE_LIMITED',e.exception.code)
