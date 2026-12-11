import pathlib,unittest,re,importlib.util,json
R=pathlib.Path(__file__).resolve().parents[1];J=R/'app/src/main/java/com/wdtt/client'
class Recovery1214(unittest.TestCase):
 def test_server_manifest_uses_binary_probe_not_app_version(self):
  s=(R/'app/build.gradle.kts').read_text();self.assertIn('ProcessBuilder(',s);self.assertIn('"-upgrade-check"',s);self.assertIn('"revision":"$revision"',s)
  s=(J/'GraphiteServerUpdateUi.kt').read_text();self.assertIn('VPN-движок в APK: $binaryRevision',s)
 def test_full_mode_also_disables_domain_bypass_without_deleting_it(self):
  s=(J/'settings/SettingsStore.kt').read_text();self.assertIn('if(routingMode.first()=="full") "" else bypassRoutes.first()',s)
  for p in ['tunnel/RawTunVpnService.kt','tunnel/WireGuardHelper.kt','settings/BypassRoutes.kt']:self.assertIn('effectiveBypassRules()',(J/p).read_text())
 def test_native_server_management_update_does_not_replace_vpn_binary(self):
  s=(J/'GraphiteAdminBridge.kt').read_text();s=s[s.index('    suspend fun updateManagement('):s.index('    private suspend fun installControl(')]
  self.assertIn('require(before.nativeAdmin)',s);self.assertIn('installControl(',s);self.assertNotIn('wdtt-server',s)
 def test_network_transport_and_persistent_start_error_are_exposed(self):
  s=(J/'GraphiteApp.kt').read_text();self.assertNotIn('store.saveTurnTransport(value)',s);self.assertIn('UDP / TCP · автоматический подбор',s);self.assertIn('val issue=startIssue?:error',s)
 def test_routing_selection_is_explicit_and_manual_only(self):
  s=(J/'GraphiteApp.kt').read_text();self.assertIn('"auto" to "Автоматически"',s);self.assertIn('"full" to "Весь трафик через VPN"',s);self.assertIn('"manual" to "Выбрать приложения"',s);self.assertIn('val editable=app.pkg !in transport',s)
