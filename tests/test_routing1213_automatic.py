import pathlib,unittest
R=pathlib.Path(__file__).resolve().parents[1];J=R/'app/src/main/java/com/wdtt/client'
class Routing1213Automatic(unittest.TestCase):
 def test_both_backends_use_immutable_policy_via_store(self):
  for p in ['tunnel/RawTunVpnService.kt','tunnel/WireGuardHelper.kt']:self.assertIn('.appRoutingPlan(',(J/p).read_text())
  s=(J/'settings/SettingsStore.kt').read_text();s=s[s.index('    suspend fun appRoutingPlan('):s.index('    suspend fun saveBypassRoutes(')]
  self.assertIn('automaticPlan(',s);self.assertNotIn('RU_APPS_DIRECT',s);self.assertNotIn('RU_APPS_FORCE_VPN',s)
 def test_migration_is_once_and_retains_local_backup(self):
  s=(J/'settings/SettingsStore.kt').read_text()
  for token in ['if (prefs[AUTOMATIC_APP_ROUTING_1213] == true) return@edit','prefs[LEGACY_APP_ROUTES_1213] = oldSelected','prefs[LEGACY_WHITE_1213] = oldWhitelist','prefs.remove(RU_APPS_FORCE_VPN)']:self.assertIn(token,s)
 def test_no_misleading_vk_or_ozon_checkboxes(self):
  s=(J/'GraphiteApp.kt').read_text();s=s[s.index('private fun RoutingPage'):s.index('private fun SettingsPage')]
  for token in ['Checkbox(','Switch(','toggleRoutingApp','Сервисы РФ','ModalBottomSheet','saveExceptionsMode']:self.assertNotIn(token,s)
  self.assertIn('Напрямую · транспорт VPN',s)
 def test_build_code_and_version_are_newer(self):
  s=(R/'app/build.gradle.kts').read_text();self.assertIn('versionCode = 17',s);self.assertIn('versionName = "1.2.13"',s)
