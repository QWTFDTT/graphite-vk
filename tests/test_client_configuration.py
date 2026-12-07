"""Source-wiring regression guards, not Android device or DataStore runtime tests."""
import pathlib,unittest
ROOT=pathlib.Path(__file__).resolve().parents[1]
JAVA=ROOT/'app/src/main/java/com/wdtt/client'
class ClientConfigurationWiring(unittest.TestCase):
    def source(self,name):return (JAVA/name).read_text()
    def test_import_explicitly_marks_subscription_source(self):
        s=self.source('GraphiteSubscription.kt')
        self.assertIn('adminManaged:Boolean=false',s)
        self.assertIn('selectVpnSource(if(adminManaged)"admin" else "subscription")',s)
    def test_personal_admin_import_is_explicit(self):
        s=self.source('GraphiteServerTurn.kt')
        self.assertIn('adminManaged=true',s)
        self.assertIn('require(cfg.vpnSource.value=="admin")',s)
    def test_start_uses_tested_profile_policy(self):
        s=self.source('GraphiteApp.kt')
        self.assertIn('GraphiteTransport.prepare(ctx)',s);self.assertIn('graphiteUsesAdminVpn(c.role.value,c.vpnSource.value)',self.source('GraphiteTransport.kt'))
        self.assertIn('GraphiteSubscriptionDialog{subscriptionDialog=false}',s)
    def test_server_refresh_updates_actual_account_worker_key(self):
        s=self.source('GraphiteServerTurn.kt')
        self.assertIn('creds.keys.joinToString(","),"",workers,"udp",9000,serverAccountWorkers=workers',s)
    def test_import_updates_actual_account_worker_key(self):
        self.assertIn('store.save(profile.peer,hashes,"",workers,"udp",9000,serverAccountWorkers=workers)',self.source('GraphiteSubscription.kt'))
    def test_both_worker_keys_share_datastore_transaction(self):
        s=self.source('settings/SettingsStore.kt')
        save=s[s.index('    suspend fun save('):s.index('    suspend fun saveManualPortsEnabled(')]
        self.assertEqual(1,save.count('dataStore.edit'))
        self.assertIn('prefs[WORKERS_PER_HASH] = workersPerHash',save)
        self.assertIn('serverAccountWorkers?.let { prefs[VK_ACCOUNT_WORKERS_PER_HASH] = it }',save)
        self.assertIn('serverAccountWorkers in 1..8',save)
