import pathlib, unittest, json, re
R=pathlib.Path(__file__).resolve().parents[1]
J=R/'app/src/main/java/com/wdtt/client'
class Routing1211Wiring(unittest.TestCase):
 def test_both_vpn_backends_use_shared_application_policy(self):
  for filename in ['tunnel/RawTunVpnService.kt','tunnel/WireGuardHelper.kt']:
   self.assertIn('.appRoutingPlan(', (J/filename).read_text())
 def test_automatic_policy_is_enforced_by_store(self):
  s=(J/'settings/SettingsStore.kt').read_text()
  self.assertIn('GraphiteAppRoutingPolicy.automaticPlan(',s)
  self.assertIn('migrateAutomaticAppRouting()',s)
  self.assertIn('prefs.remove(RU_APPS_FORCE_VPN)',s)
 def test_screen_displays_automatic_policy_without_edit_controls(self):
  s=(J/'GraphiteApp.kt').read_text();s=s[s.index('private fun RoutingPage'):s.index('private fun SettingsPage')]
  self.assertIn('GraphiteAppRoutingPolicy.automaticDirectPackages(',s)
  for old in ['saveRuAppsDirect','toggleRoutingApp','Checkbox(','Switch(','ModalBottomSheet']:
   self.assertNotIn(old,s)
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
