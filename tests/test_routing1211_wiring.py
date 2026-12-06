import pathlib, unittest, json, re
R=pathlib.Path(__file__).resolve().parents[1]
J=R/'app/src/main/java/com/wdtt/client'
class Routing1211Wiring(unittest.TestCase):
 def test_both_vpn_backends_use_shared_application_policy(self):
  for filename in ['tunnel/RawTunVpnService.kt','tunnel/WireGuardHelper.kt']:
   self.assertIn('.appRoutingPlan(', (J/filename).read_text())
 def test_default_is_on_and_explicit_disable_survives_migration(self):
  s=(J/'settings/SettingsStore.kt').read_text()
  self.assertIn('it[RU_APPS_DIRECT] ?: true',s)
  self.assertIn('if (prefs[RU_APPS_DIRECT] == null) prefs[RU_APPS_DIRECT] = true',s)
  self.assertIn('prefs[RU_APPS_PRESET_MIGRATED] = true',s)
 def test_screen_uses_package_preset_and_explicit_interface_restart(self):
  s=(J/'GraphiteApp.kt').read_text()
  self.assertIn('store.saveRuAppsDirect(value)',s)
  self.assertIn('store.toggleRoutingApp(app.pkg)',s)
  self.assertIn('force=true,preserveVpn=false',s)
  self.assertNotIn('GraphiteRfRules.apply(routes',s)
 def test_raw_empty_whitelist_is_not_fail_open(self):
  s=(J/'tunnel/RawTunVpnService.kt').read_text()
  self.assertNotIn('fail-open: full traffic will tunnel',s)
  self.assertIn('builder.addAllowedApplication(pkg)',s)
 def test_raw_bypass_and_cidr_parser_remain_connected(self):
  self.assertIn('applyBypassRoutes(builder)',(J/'tunnel/RawTunVpnService.kt').read_text())
  self.assertIn('GraphiteBypassRuleInput.normalize(raw)',(J/'settings/BypassRoutes.kt').read_text())
 def test_pinned_source_records_scope(self):
  m=json.loads((R/'tooling/ru-apps-source.json').read_text())
  self.assertEqual(303,m['package_count']);self.assertEqual(40,len(m['source_commit']))
 def test_version_is_newer_in_both_android_and_human_numbers(self):
  s=(R/'app/build.gradle.kts').read_text()
  self.assertGreaterEqual(int(re.search(r'versionCode = (\d+)',s)[1]),15)
  self.assertGreaterEqual(tuple(map(int,re.search(r'versionName = "([0-9.]+)"',s)[1].split('.'))),(1,2,11))
