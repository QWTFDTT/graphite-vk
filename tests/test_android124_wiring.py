import pathlib,unittest,xml.etree.ElementTree as ET
ROOT=pathlib.Path(__file__).resolve().parents[1]
JAVA=ROOT/'app/src/main/java/com/wdtt/client'
class Android124Wiring(unittest.TestCase):
 def test_android_consent_precedes_short_lived_turn_fetch(self):
  s=(JAVA/'GraphiteApp.kt').read_text();start=s.index('val activity=MainActivity.currentActivity')
  self.assertLess(s.index('awaitVpnConsent()',start),s.index('GraphiteTransport.prepare(ctx)',start))
  self.assertNotIn('MainActivity.currentActivity?.prepareVpnThen',s)
 def test_admin_role_is_committed_only_after_server_connected(self):
  s=(JAVA/'GraphiteApp.kt').read_text();start=s.index('if(mode.isBlank()&&!adminSetup)');end=s.index('    if(setup)',start);flow=s[start:end]
  self.assertNotIn('cfg.setRole(it)',flow)
  self.assertLess(flow.index('onConnected='),flow.index('cfg.setRole("admin")'))
 def test_subscriber_metrics_are_not_admin_only(self):
  s=(JAVA/'GraphiteApp.kt').read_text();self.assertNotIn('if(role=="admin")Row',s)
  self.assertIn('"Транспорт" to if(activeProvider=="teams")"TARVIS" else "VK TURN"',s);self.assertIn('"Потоки" to if(running)workers.toString()',s)
 def test_redundant_home_copy_removed(self):
  s=(JAVA/'GraphiteApp.kt').read_text()
  for phrase in ['Нажмите большую кнопку','Параметры звонков:','Профиль VPN: личный доступ администратора']:self.assertNotIn(phrase,s)
 def test_destructive_action_requires_confirmation_and_guard(self):
  s=(JAVA/'GraphiteAdminUi.kt').read_text()
  for value in ['Удалить пользователя?','pendingDelete','graphiteCanDeleteAccess','AdminApiClient.deletePassword','Fixture']:
   if value=='Fixture':self.assertNotIn(value,s)
   else:self.assertIn(value,s)
 def test_status_icon_is_monochrome_with_safe_inset(self):
  root=ET.parse(ROOT/'app/src/main/res/drawable/ic_stat_connected.xml').getroot();ns='{http://schemas.android.com/apk/res/android}'
  self.assertEqual('24',root.get(ns+'viewportWidth'));path=root.find('path')
  self.assertEqual('#FFFFFFFF',path.get(ns+'fillColor'));self.assertTrue(path.get(ns+'pathData').startswith('M12,2L21,7'))
