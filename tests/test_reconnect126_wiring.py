"""Source wiring guards complement (not replace) executable JVM/DTLS tests."""
import pathlib
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1]
MANAGER = ROOT / 'app/src/main/java/com/wdtt/client/tunnel/TunnelManager.kt'

class ReconnectWiring(unittest.TestCase):
    def test_timeout_uses_owned_stop_barrier(self):
        source = MANAGER.read_text()
        block = source.split('    private fun onPipelineStepTimeout(', 1)[1].split('    private fun setConnectionPipelineCurrent', 1)[0]
        self.assertIn('stop(force = true)', block)
        self.assertNotIn('scope.launch', block)
        self.assertNotIn('wgHelper?.stopTunnel()', block)

    def test_stop_captures_process_before_launch(self):
        source = MANAGER.read_text()
        block = source.split('    fun stop(force:', 1)[1].split('    /** Режим работающего', 1)[0]
        self.assertLess(block.index('val processSnapshot = detachGoProcess()'), block.index('stopJob = scope.launch'))
        self.assertIn('previousStop?.join()', block)
        self.assertIn('stopGoProcessGracefully(processSnapshot)', block)

    def test_reader_children_are_not_application_owned(self):
        source = MANAGER.read_text()
        block = source.split('    private fun startLogReader()', 1)[1].split('    private fun onDiagnosticsEvent(', 1)[0]
        self.assertEqual(1, block.count('scope.launch'))
        self.assertIn('if (process !== observedProcess) return@forEachLine', block)
        self.assertIn('if (process !== observedProcess || !isActive) return@launch', block)
        self.assertIn('catch (e: CancellationException)', block)

    def test_connection_success_not_inferred_from_worker_count(self):
        source = MANAGER.read_text()
        block = source.split('if (active > 0)', 1)[1].split('//', 1)[0]
        self.assertNotIn('finishConnectionPipeline()', block)
        self.assertIn('lineTrim.contains("[DTLS] Соединение установлено")', source)

    def test_transport_stop_is_irreversible(self):
        source = (ROOT / 'go_client/session.go').read_text()
        self.assertIn('func (c *obfsDirectConn) Close() error                       { return c.relay.Close() }', source)
        self.assertIn('stopAllocate := context.AfterFunc(ctx', (ROOT / 'go_client/turn_auto.go').read_text())
        self.assertIn('return false, fmt.Errorf("raw config not ready:', source)
        self.assertIn('return false, fmt.Errorf("config not ready:', source)

if __name__ == '__main__':
    unittest.main()
