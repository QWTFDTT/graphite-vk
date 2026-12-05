"""Current source-wiring guards; supersede the retired one-off 1.2.3 publisher."""
import pathlib,unittest
ROOT=pathlib.Path(__file__).resolve().parents[1]
class ReleasePipelineTests(unittest.TestCase):
 def setUp(self):self.workflow=(ROOT/'.github/workflows/qa-stability124.yml').read_text()
 def test_push_trigger_matches_explicit_qa_request(self):
  self.assertIn('paths: [tooling/qa124-request.json]',self.workflow)
  self.assertNotIn('publish-admin123.yml',self.workflow)
 def test_qa_runs_from_trusted_main_and_checks_workflow_tree(self):
  self.assertIn("if: github.ref == 'refs/heads/main'",self.workflow)
  self.assertIn('git diff --exit-code origin/main HEAD -- .github/workflows',self.workflow)
  self.assertIn('ref: fix/stability-1.2.4',self.workflow)
 def test_pinned_tls_and_exact_manifest_are_required(self):
  self.assertIn('--cacert tooling/release123-ca.pem',self.workflow)
  self.assertIn('cmp tooling/release124.json /tmp/release124.json',self.workflow)
  self.assertIn("ssl.create_default_context(cafile='tooling/release123-ca.pem')",self.workflow)
  self.assertNotIn('--insecure',self.workflow)
 def test_emulator_gate_precedes_downloadable_artifact_and_not_release(self):
  self.assertLess(self.workflow.index('python3 tooling/graphite_smoke_124.py'),self.workflow.index('uses: actions/upload-artifact@v4'))
  self.assertNotIn('gh release create',self.workflow)
  self.assertNotIn('--clobber',self.workflow)
