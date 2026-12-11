import pathlib,unittest
R=pathlib.Path(__file__).resolve().parents[1];J=R/'app/src/main/java/com/wdtt/client'
class Fast1222(unittest.TestCase):
 def test_first_group_starts_without_waiting_for_extras(self):
  s=(J/'GraphiteServerTurn.kt').read_text().split('private suspend fun prepareGuestLocked',1)[1].split('suspend fun prepareStart',1)[0];self.assertNotIn('for(index',s);self.assertIn('GraphiteTeams.fetch(context,profile,explicit,0)',s);self.assertIn('aliases.joinToString',s)
 def test_complete_native_group_plan_is_retained(self):
  self.assertIn('activeTransport.value!="teams" && liveHashes.isNotEmpty()',(J/'tunnel/TunnelManager.kt').read_text())
 def test_extra_groups_have_separate_aliases(self):
  s=(J/'GraphiteServerTurn.kt').read_text();self.assertIn('guestAliases.indexOf(alias)',s);self.assertIn('mapOf(alias to allocation.creds)',s)
 def test_reply_must_match_the_requested_group(self):
  s=(R/'go_client/vk_account.go').read_text().split('func requestAccountTurnCreds',1)[1].split('func shortLink',1)[0];self.assertNotIn('injectTurnCreds(link, payload.User',s);self.assertIn('getInjectedTurnCreds(link)',s)
 def test_auto_transport_is_bounded_and_sequential(self):
  s=''.join((R/'go_client/turn_auto.go').read_text().split());self.assertIn('3*time.Second',s);self.assertIn('6*time.Second',s);self.assertIn('autoTURNCanFallback',s);self.assertNotIn('gofunc',s)
 def test_transport_buttons_removed(self):
  s=(J/'GraphiteApp.kt').read_text();self.assertNotIn('listOf("udp","tcp")',s);self.assertIn('автоматический подбор',s)
 def test_elapsed_clock_is_monotonic(self):
  s=(J/'GraphiteApp.kt').read_text();self.assertIn('SystemClock.elapsedRealtime()-connectedAt',s);self.assertIn('GraphiteFastPolicy.clock',s)
 def test_standby_has_backoff_and_no_uncertain_write_retry(self):
  s=(J/'GraphiteStandby.kt').read_text();self.assertIn('GraphiteTeams.fetch(app,id,false,0)',s);self.assertIn('attemptedProfile==id',s);self.assertIn('300000',s)
 def test_failed_group_cannot_strand_all_followers(self):
  s=(R/'go_client/group.go').read_text();self.assertIn('defer signalNext()',s);self.assertIn('signalOnce.Do',s)
if __name__=='__main__':unittest.main()
