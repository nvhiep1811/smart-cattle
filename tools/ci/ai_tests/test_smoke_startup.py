"""A slow real loopback listener must not turn startup into a flaky smoke failure."""

import importlib.util
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import subprocess
import sys
from threading import Thread
import time
import unittest

import httpx


SMOKE = Path(__file__).resolve().parents[1] / 'ai_smoke.py'


class SmokeStartupTest(unittest.TestCase):
    def setUp(self):
        self.assertTrue(SMOKE.is_file(), 'Missing bounded, startup-timeout-aware smoke runner')
        spec = importlib.util.spec_from_file_location('ai_smoke', SMOKE)
        self.smoke = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.smoke)

    def test_connect_or_read_timeout_during_startup_is_retried_until_ready(self):
        class SlowFirstResponse(BaseHTTPRequestHandler):
            count = 0

            def do_GET(self):
                type(self).count += 1
                if type(self).count == 1:
                    time.sleep(0.08)
                self.send_response(200)
                self.end_headers()

            def log_message(self, *args):
                pass

        server = ThreadingHTTPServer(('127.0.0.1', 0), SlowFirstResponse)
        thread = Thread(target=server.serve_forever)
        thread.start()
        process = subprocess.Popen([sys.executable, '-c', 'import time; time.sleep(10)'])
        try:
            with httpx.Client(base_url=f'http://127.0.0.1:{server.server_port}',
                              timeout=0.02, trust_env=False) as client:
                self.smoke.wait_for_health(client, process, startup_timeout=2)
            self.assertGreaterEqual(SlowFirstResponse.count, 2)
        finally:
            process.terminate()
            process.wait(timeout=5)
            server.shutdown()
            server.server_close()
            thread.join(timeout=5)

    def test_exited_server_is_not_retried_until_deadline(self):
        process = subprocess.Popen([sys.executable, '-c', 'raise SystemExit(5)'])
        process.wait(timeout=5)
        with httpx.Client(base_url='http://127.0.0.1:1', trust_env=False) as client:
            with self.assertRaisesRegex(RuntimeError, 'exited'):
                self.smoke.wait_for_health(client, process, startup_timeout=2)


if __name__ == '__main__':
    unittest.main()
