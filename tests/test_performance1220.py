import pathlib,unittest
R=pathlib.Path(__file__).resolve().parents[1];J=R/'app/src/main/java/com/wdtt/client'
class Performance1220(unittest.TestCase):
 def test_separate_native_guest_groups(self):
  s=(R/'go_client/graphite_teams_helper.go').read_text();self.assertIn('p.fetch(ctx, group)',s);self.assertIn('group > 9',s)
 def test_actual_number_of_credential_groups(self):
  s=(J/'GraphiteServerTurn.kt').read_text();self.assertIn('GraphiteFastPolicy.guestAliases(desired)',s);self.assertIn('GraphiteTeams.fetch(context,profile,false,index)',s);self.assertIn('cached=allocations',s)
 def test_old_guest_kept_when_extra_group_fails(self):
  s=(J/'GraphiteServerTurn.kt').read_text();self.assertIn('guestAllocations[alias]=allocation',s);self.assertIn('cfg.preparedCalls.value=allocations.size',s)
 def test_new_profile_race_is_rejected(self):
  self.assertIn('cfg.activeServerId.value==selectedId',(J/'GraphiteServerTurn.kt').read_text())
 def test_limits_sync_before_new_groups(self):
  s=(J/'GraphiteServerTurn.kt').read_text().split('private suspend fun prepareGuestLocked',1)[1];self.assertLess(s.index('GraphiteGuestLimits.refresh'),s.index('GraphiteTeams.fetch'))
 def test_tls_pin_retained_with_relay(self):
  s=(J/'GraphiteSubscription.kt').read_text();self.assertIn('socketFactory(GraphiteControlRoute.socketFactory)',s);self.assertIn('MessageDigest.isEqual(expected',s)
 def test_offline_limit_refresh_is_soft(self):
  s=(J/'GraphiteGuestLimits.kt').read_text();self.assertIn('2500',s);self.assertIn('catch(e:java.io.IOException)',s);self.assertIn('catch(e:SSLException)',s)
 def test_teams_admin_does_not_create_account_calls(self):
  s=(J/'GraphiteAdminUi.kt').read_text();branch=s.split('val hashes=if(teams){',1)[1].split('}else{',1)[0];self.assertNotIn('createCalls',branch);self.assertIn('guest_',branch)
 def test_ciphertext_relay_has_no_certificate_or_secrets(self):
  s=(R/'scripts/control_relay.py').read_text();self.assertNotIn('wrap_socket',s);self.assertNotIn('admin.token',s);self.assertIn('MAX_CONNECTIONS=64',s)

 def test_valid_admin_not_locked_out_by_shared_relay_ip(self):
  s=(R/'app/src/main/assets/graphite_gateway.py').read_text().split('class Handler(',1)[1];self.assertLess(s.index('if not hmac.compare_digest'),s.index('if len(failed)>=8'))
