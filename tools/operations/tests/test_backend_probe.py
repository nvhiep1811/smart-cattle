import importlib.util
from pathlib import Path
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import threading
import time
from unittest.mock import patch

PATH = Path(__file__).resolve().parents[1] / 'backend_probe.py'


class ProbeTest(unittest.TestCase):
    def load(self):
        spec = importlib.util.spec_from_file_location('backend_probe', PATH)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return module

    def test_a_gateway_up_response_is_not_core_readiness(self):
        module = self.load()
        with patch.object(module, 'read_status', side_effect=['UP', 'DOWN']):
            self.assertFalse(module.probe('http://localhost', 'http://localhost:8080/api/v1/actuator/health/readiness', 2))

    def test_both_checks_must_be_up(self):
        module = self.load()
        with patch.object(module, 'read_status', return_value='UP') as request:
            self.assertTrue(module.probe('https://gateway.test', 'https://core.private/ready', 2))
            self.assertEqual(request.call_count, 2)

    def test_url_credentials_and_unbounded_timeout_are_rejected(self):
        module = self.load()
        with self.assertRaises(ValueError):
            module.probe('https://user:secret@gateway.test', 'https://core.test/ready', 2)
        with self.assertRaises(ValueError):
            module.probe('http://localhost', 'http://localhost/ready', 0)
        with self.assertRaises(ValueError):
            module.probe('http://localhost', 'http://localhost/ready', 61)

    def test_dripping_response_cannot_extend_the_total_deadline(self):
        module = self.load()
        requested = threading.Event()

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_GET(self):
                requested.set()
                body = b'{"status":"UP"}' + b' ' * 260
                self.send_response(200)
                self.send_header('Content-Length', str(len(body)))
                self.end_headers()
                try:
                    for byte in body:
                        self.wfile.write(bytes([byte]))
                        self.wfile.flush()
                        time.sleep(.02)
                except (BrokenPipeError, ConnectionResetError, OSError):
                    pass

        with ThreadingHTTPServer(('127.0.0.1', 0), Handler) as server:
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                started = time.monotonic()
                self.assertEqual(module.read_status(f'http://127.0.0.1:{server.server_port}/health', 2), 'DOWN')
                self.assertLess(time.monotonic() - started, 3.2)
                self.assertTrue(requested.is_set())
            finally:
                server.shutdown()
                thread.join(timeout=2)


if __name__ == '__main__':
    unittest.main()
