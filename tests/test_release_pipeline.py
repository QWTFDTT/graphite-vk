"""Source wiring guards; actual APK and Android checks run in release CI."""
import pathlib
import unittest
ROOT = pathlib.Path(__file__).resolve().parents[1]

class ReleasePipelineTests(unittest.TestCase):
    def setUp(self):
        self.workflow = (ROOT / '.github/workflows/publish-priority123.yml').read_text()

    def test_push_trigger_matches_actual_workflow(self):
        self.assertIn('paths: [.github/workflows/publish-priority123.yml]', self.workflow)
        self.assertNotIn('publish-admin123.yml', self.workflow)

    def test_release_can_only_run_from_candidate_branch(self):
        self.assertIn("if: github.ref == 'refs/heads/fix/priority-1.2.3'", self.workflow)

    def test_pinned_tls_and_exact_manifest_are_required(self):
        self.assertIn('--cacert tooling/release123-ca.pem', self.workflow)
        self.assertIn('cmp tooling/release123.json /tmp/release123.json', self.workflow)
        self.assertIn("ssl.create_default_context(cafile='tooling/release123-ca.pem')", self.workflow)
        self.assertNotIn('--insecure', self.workflow)

    def test_emulator_gate_precedes_prerelease_publication(self):
        smoke = self.workflow.index('python3 tooling/graphite_roles_smoke_123.py')
        publish = self.workflow.index('gh release create v1.2.3')
        self.assertLess(smoke, publish)
        self.assertIn('--draft --prerelease', self.workflow)
        self.assertIn('--latest=false', self.workflow)
        self.assertNotIn('--clobber', self.workflow)

if __name__ == '__main__':
    unittest.main()
