import pathlib,unittest
R=pathlib.Path(__file__).resolve().parents[1];J=R/'app/src/main/java/com/wdtt/client'
class Compatibility1223(unittest.TestCase):
 def test_battery_choice_is_durable_before_request(self):
  s=(J/'GraphiteBatterySettings.kt').read_text();self.assertIn('"graphite-permission-prompts"',s);self.assertIn('.commit()',s);self.assertNotIn('BuildConfig.VERSION',s)
  s=(J/'MainActivity.kt').read_text().split('private fun checkAndRequestBattery()',1)[1];self.assertLess(s.index('claimAutomaticPrompt'),s.index('batteryLauncher.launch'))
 def test_manual_settings_are_always_available(self):
  self.assertIn('fun openBatterySettings()',(J/'MainActivity.kt').read_text());self.assertIn('Питание приложения',(J/'GraphiteApp.kt').read_text())
 def test_updater_uses_userspace_abi_not_phone_model(self):
  s=(J/'update/AppUpdate.kt').read_text();self.assertIn('GraphiteCompatibilityPolicy.apkName',s);self.assertIn('Build.SUPPORTED_ABIS',s)
 def test_arm32_build_and_android9_floor_remain(self):
  s=(R/'app/build.gradle.kts').read_text();self.assertIn('"armeabi-v7a"',s);self.assertIn('minSdk = 28',s)
