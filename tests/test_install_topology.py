import pathlib,unittest,xml.etree.ElementTree as ET
ROOT=pathlib.Path(__file__).resolve().parents[1]
class InstallerTopology(unittest.TestCase):
    def test_native_admin_is_loopback_only(self):
        source=(ROOT/'app/src/main/assets/deploy.sh').read_text()
        self.assertIn('-admin-listen 127.0.0.1:56004',source)
        self.assertNotIn('-admin-listen 0.0.0.0:',source)
    def test_fresh_install_requires_server_vk(self):
        source=(ROOT/'app/src/main/java/com/wdtt/client/GraphiteAdminBridge.kt').read_text()
        self.assertIn('val managed=installControl(context,server,onProgress)',source)
        self.assertIn('current.serverVk',source)
    def test_backend_mode_survives_restart(self):
        source=(ROOT/'app/src/main/assets/install_graphite_control.sh').read_text()
        self.assertIn('EnvironmentFile=/etc/graphite-control/backend.env',source)
        self.assertIn('GRAPHITE_NATIVE_HTTPS=1',source)
    def test_clipboard_preview_sensitive(self):
        source=(ROOT/'app/src/main/java/com/wdtt/client/GraphiteAdminUi.kt').read_text()
        self.assertIn('EXTRA_IS_SENSITIVE,true',source)
        self.assertIn('AnimatedContent(targetState=copied',source)
    def test_admin_home_no_local_vk_panel(self):
        source=(ROOT/'app/src/main/java/com/wdtt/client/GraphiteApp.kt').read_text()
        self.assertIn('0 -> TunnelPage(',source)
        self.assertIn('3 -> GraphiteAdminPage()',source)
        self.assertIn('val labels=graphiteTabs(admin)',source)
        self.assertNotIn('Text("Аккаунт VK"',source)
    def test_status_icon_has_alpha_mask_not_background(self):
        icon=ET.parse(ROOT/'app/src/main/res/drawable/ic_stat_connected.xml').getroot()
        ns='{http://schemas.android.com/apk/res/android}'
        self.assertEqual('24',icon.attrib[ns+'viewportWidth'])
        paths=icon.findall('path');self.assertEqual(1,len(paths))
        self.assertEqual('evenOdd',paths[0].attrib[ns+'fillType'])
        self.assertNotIn('M0,0',paths[0].attrib[ns+'pathData'])

    def test_both_roles_use_server_for_start_and_renewal(self):
        source=(ROOT/'app/src/main/java/com/wdtt/client/tunnel/TunnelManager.kt').read_text()
        self.assertIn('GraphiteServerTurn.credentials(appContext,hashList)',source)
        self.assertIn('GraphiteServerTurn.credentials(ctx,listOf(hash),force=true)',source)
        self.assertNotIn('VkAuthWebViewManager.authenticateAll(appContext, hashList)',source)
    def test_admin_start_no_local_vk_login(self):
        source=(ROOT/'app/src/main/java/com/wdtt/client/GraphiteApp.kt').read_text()
        self.assertIn('GraphiteAdminVpn.prepareStart(ctx)',source)
        self.assertNotIn('VkAccountSetup.enableAndLogin(ctx)',source)
