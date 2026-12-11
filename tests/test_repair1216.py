import pathlib,unittest
R=pathlib.Path(__file__).resolve().parents[1];J=R/'app/src/main/java/com/wdtt/client'
class Repair1216(unittest.TestCase):
 def test_header_has_same_reserved_geometry_in_all_states(self):
  s=(J/'GraphiteApp.kt').read_text();self.assertIn('height(88.dp)',s);self.assertIn('height(38.dp)',s);self.assertIn('if(busy)Text(startPhase',s);self.assertIn('else Text(GraphiteFastPolicy.clock',s);self.assertIn('textAlign=androidx.compose.ui.text.style.TextAlign.Center',s)
 def test_old_success_not_loaded_as_current_status(self):
  s=(J/'GraphiteServerUpdateUi.kt').read_text();self.assertNotIn('mutableStateOf(GraphiteServerUpdater.lastResult',s);self.assertIn('visibleCurrentStatus(status,error)',s);self.assertIn('Предыдущая операция — не проверка текущей доступности',s)
 def test_diagnostics_read_only_and_chosen_server(self):
  s=(J/'GraphiteAdminBridge.kt').read_text().split('suspend fun diagnostics(',1)[1].split('suspend fun updateManagement(',1)[0]
  self.assertIn('server.ip',s);self.assertNotIn('systemctl restart',s);self.assertNotIn('Bearer',s);self.assertNotIn('admin.token',s)
 def test_upload_classifies_remote_errors(self):
  s=(J/'GraphiteSshUpload.kt').read_text();self.assertIn('GRAPHITE_UPLOAD_BAD_HASH',s);self.assertIn('transferFailure(',s)
