"""The image's real loopback smoke must work without the test-only HTTP client."""

import os
from pathlib import Path
import subprocess
import sys
import unittest


class ImageSmokeTest(unittest.TestCase):
    def test_real_onnx_uvicorn_smoke_without_httpx(self):
        root = Path(__file__).resolve().parents[3]
        environment = {key: value for key, value in os.environ.items()
                       if not key.startswith(('AI_', 'UVICORN_')) and key != 'PYTHONPATH'}
        for relative, marker in (
            ('services/ai-service/tests/container_smoke.py', 'Container smoke PASS'),
            ('tools/ci/ai_smoke.py', 'AI smoke PASS'),
        ):
            with self.subTest(smoke=relative):
                result = subprocess.run(
                    [sys.executable, '-I', '-c',
                     "import runpy, sys; sys.modules['httpx'] = None; "
                     "runpy.run_path(sys.argv[1], run_name='__main__')", str(root / relative)],
                    env=environment, capture_output=True, text=True, timeout=50,
                )
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
                self.assertIn(marker, result.stdout)


if __name__ == '__main__':
    unittest.main()
