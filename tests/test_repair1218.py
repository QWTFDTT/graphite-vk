import pathlib,unittest
R=pathlib.Path(__file__).resolve().parents[1];J=R/'app/src/main/java/com/wdtt/client'
class Repair1218(unittest.TestCase):
 def test_all_visible_apps_are_editable(self):
  s=(J/'GraphiteApp.kt').read_text();self.assertIn('val editable=app.pkg !in transport',s);self.assertIn('setOf(ctx.packageName)',s)
 def test_tap_snapshots_mode_and_switches_atomically(self):
  s=(J/'settings/SettingsStore.kt').read_text().split('suspend fun toggleManualRoutingApp',1)[1].split('suspend fun effectiveBypassRules',1)[0];self.assertIn('GraphiteAppRoutingPolicy.editedChoice',s);self.assertIn('prefs[ROUTING_MODE_1214]="manual"',s)
 def test_both_vpn_backends_allow_vk_app_to_be_changed(self):
  for n in ['tunnel/RawTunVpnService.kt','tunnel/WireGuardHelper.kt']:
   self.assertNotIn('"com.vkontakte.android", "com.vk.calls"',(J/n).read_text())
 def test_entire_preparation_is_inside_failover(self):
  s=(J/'GraphiteServerTurn.kt').read_text().split('object GraphiteAdminVpn',1)[1];a=s.index('suspend fun primary()');b=s.index('if(cfg.transportProvider.value=="auto")');self.assertIn('GraphiteSubscriptions.import',s[a:b]);self.assertIn('GraphiteServerTurn.prepareStart',s[a:b])
 def test_refresh_can_change_to_local_and_background_cannot_open_login(self):
  s=(J/'GraphiteServerTurn.kt').read_text();self.assertIn('prepareLocalAdminLocked(context,server,{},allowInteractive=false)',s);self.assertIn('VkAuthWebViewManager.authenticateAll(context,hashes)',s)
  s=(J/'vk/VkAuthWebViewManager.kt').read_text();self.assertIn('if(!allowInteractive)return Result.failure',s)
 def test_import_preserves_original_network_cause(self):
  self.assertIn('IllegalArgumentException(e.message?:"Не удалось импортировать подписку",e)',(J/'GraphiteSubscription.kt').read_text())
