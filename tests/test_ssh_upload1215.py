import pathlib,unittest,subprocess,tempfile,hashlib,uuid
R=pathlib.Path(__file__).resolve().parents[1];J=R/'app/src/main/java/com/wdtt/client'
class SshUpload1215(unittest.TestCase):
 def test_all_install_paths_avoid_sftp(self):
  for name in ['GraphiteAdminBridge.kt','GraphiteServerUpdater.kt']:
   s=(J/name).read_text();self.assertNotIn('openChannel("sftp")',s);self.assertIn('GraphiteSshUpload.asset(',s)
 def test_receiver_preserves_trust_and_checks_integrity(self):
  s=(J/'GraphiteSshUpload.kt').read_text();self.assertIn('sha256sum -c -',s);self.assertIn('umask 077',s);self.assertIn('session.isConnected',s)
  self.assertIn('StrictHostKeyChecking","yes"',(J/'GraphiteAdminBridge.kt').read_text())
 def test_preparation_is_bounded_and_not_reported_as_off(self):
  s=(J/'GraphiteApp.kt').read_text();self.assertIn('busy->"Подготовка подключения"',s);self.assertIn('withTimeout(180000L)',s);self.assertIn('TimeoutCancellationException',s)
 def test_admin_preparation_displays_selected_host(self):
  s=(J/'GraphiteServerTurn.kt').read_text();self.assertIn('Связь с админкой ${server.ip}:56002',s)
