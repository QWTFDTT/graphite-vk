import pathlib,unittest
R=pathlib.Path(__file__).resolve().parents[1];J=R/'app/src/main/java/com/wdtt/client'
class Teams1219(unittest.TestCase):
 def test_guest_before_direct_admin_request(self):
  s=(J/'GraphiteServerTurn.kt').read_text().split('object GraphiteAdminVpn',1)[1]
  self.assertLess(s.index('prepareGuestIfSaved'),s.index('GraphiteServerVkAdmin.request'))
 def test_guest_before_subscription_fetch(self):
  s=(J/'GraphiteServerTurn.kt').read_text().split('suspend fun prepareStart(context:Context,onProgress:',1)[1]
  self.assertLess(s.index('prepareGuestLocked'),s.index('fetch(context)'))
 def test_saved_capability_required_no_admin_secret_for_teams(self):
  s=(J/'GraphiteServerTurn.kt').read_text().split('private suspend fun prepareGuestLocked',1)[1].split('suspend fun prepareStart',1)[0]
  self.assertIn('password.isBlank()',s);self.assertNotIn('adminApiToken',s);self.assertNotIn('GraphiteServerVkAdmin',s)
 def test_profile_change_and_background_refresh(self):
  s=(J/'GraphiteServerTurn.kt').read_text();self.assertIn('guestProfile!=profile',s);self.assertIn('explicit=false',s)
 def test_cancellable_helper_and_no_secrets_in_arguments(self):
  s=(J/'GraphiteTeams.kt').read_text();self.assertIn('process.destroyForcibly()',s);self.assertIn('process.outputStream.bufferedWriter()',s);self.assertIn('secure.encrypt(encoded)',s);self.assertIn('withTimeout(85000L)',s)
 def test_native_helper_precedes_stdin_logger(self):
  s=(R/'go_client/main.go').read_text();self.assertLess(s.index('graphiteTeamsHelper'),s.index('scanner := bufio.NewScanner(os.Stdin)'))
 def test_fixed_provider_hosts_and_bounded_creation(self):
  s=(R/'go_client/creds_teams.go').read_text();self.assertIn('u.myteam.vmailru.net',s);self.assertIn('calls.okcdn.ru',s);self.assertIn('RETRY_REQUIRED',s);self.assertIn('PauseUntil',s)
 def test_visible_provider_choice(self):
  self.assertIn('VK Teams · без аккаунта',(J/'GraphiteApp.kt').read_text());self.assertIn('transport_provider_1219',(J/'GraphiteSubscription.kt').read_text())
