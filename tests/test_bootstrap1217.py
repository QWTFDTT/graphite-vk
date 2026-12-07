import pathlib,unittest
R=pathlib.Path(__file__).resolve().parents[1];J=R/'app/src/main/java/com/wdtt/client'
class Bootstrap1217(unittest.TestCase):
 def test_main_screen_has_no_scroll(self):
  s=(J/'GraphiteApp.kt').read_text().split('private fun TunnelPage(',1)[1].split('@Composable private fun GraphitePanel',1)[0];self.assertNotIn('verticalScroll',s);self.assertIn('BoxWithConstraints',s);self.assertNotIn('Сервер $peer не ответил',s)
 def test_local_bootstrap_only_uses_existing_calls(self):
  s=(J/'GraphiteServerTurn.kt').read_text().split('private suspend fun localCredentials',1)[1].split('suspend fun prepareStart',1)[0];self.assertIn('VkApiJoin.join',s);self.assertNotIn('createCalls',s);self.assertNotIn('mainPassword',s);self.assertIn('pin==server.adminCertPin',s)
 def test_refresh_stays_on_selected_local_route(self):
  s=(J/'GraphiteServerTurn.kt').read_text();self.assertIn('hashes.all{it in localHashes}',s);self.assertIn('cfg.activeServerId.value==localAdminId',s)
 def test_network_only_fallback_keeps_identity_checks(self):
  s=(J/'GraphiteServerTurn.kt').read_text();self.assertIn('GraphiteBootstrapPolicy.networkFallback(primary=',s);self.assertIn('pin==server.adminCertPin',s);self.assertIn('catch(e:CancellationException){throw e}',s)
