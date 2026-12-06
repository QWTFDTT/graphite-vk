"""Guards for the maintained CI, not retired version-specific publishers."""
import pathlib,unittest
ROOT=pathlib.Path(__file__).resolve().parents[1]
class ReleasePipelineTests(unittest.TestCase):
 def setUp(self): self.workflow=(ROOT/'.github/workflows/ci.yml').read_text()
 def test_current_main_and_pull_requests_are_tested(self):
  self.assertIn('branches: [main]',self.workflow)
  self.assertIn('pull_request:',self.workflow)
 def test_checks_have_read_only_permissions(self):
  self.assertIn('contents: read',self.workflow)
  self.assertNotIn('contents: write',self.workflow)
 def test_native_race_and_python_regressions_are_required(self):
  self.assertIn('go test -race -count=1 -timeout=300s ./...',self.workflow)
  self.assertIn('go test -race -count=1 -timeout=180s ./server/...',self.workflow)
  self.assertIn('python3 -m unittest discover -s tests -v',self.workflow)
 def test_ci_cannot_publish_or_overwrite_releases(self):
  for forbidden in ['gh release create','gh release upload','--clobber','ARTIFACT_BASE','--insecure']:
   self.assertNotIn(forbidden,self.workflow)
