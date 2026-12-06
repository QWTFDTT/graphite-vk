import pathlib,unittest
R=pathlib.Path(__file__).resolve().parents[1]
class Routing1212Layout(unittest.TestCase):
 def setUp(self):
  s=(R/'app/src/main/java/com/wdtt/client/GraphiteApp.kt').read_text();self.s=s[s.index('private fun RoutingPage'):s.index('private fun SettingsPage')]
 def test_settings_do_not_compete_with_list_height(self):
  self.assertNotIn('ModalBottomSheet',self.s)
  self.assertNotIn('GraphitePanel',self.s)
  self.assertIn('Modifier.weight(1f).fillMaxWidth()',self.s)
 def test_larger_readable_touch_rows(self):
  for text in ['heightIn(min=80.dp)','Modifier.size(48.dp)','fontSize=17.sp','fontSize=14.sp']:self.assertIn(text,self.s)
  self.assertNotIn('fontSize=12.sp',self.s)
 def test_automatic_screen_needs_no_apply_button(self):self.assertNotIn('Применить и переподключить',self.s)
 def test_list_does_not_jump_after_toggling(self):self.assertNotIn('sortedByDescending',self.s)
 def test_filters_search_and_empty_state_exist(self):
  self.assertIn('listOf("Все","Напрямую","Через VPN")',self.s);self.assertIn('Приложения не найдены',self.s);self.assertIn('Очистить поиск',self.s)
 def test_parent_merges_read_only_route_for_accessibility(self):
  self.assertIn('.semantics(mergeDescendants=true)',self.s);self.assertNotIn('.toggleable(',self.s)
