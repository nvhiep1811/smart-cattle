"""Exercise Uvicorn's real CLI with runner ENV and simulated Compose mounts."""

import os
from pathlib import Path
import shlex
import subprocess
import sys
import tempfile
import unittest

import vision_service


class UvicornImportTest(unittest.TestCase):
    def assert_import_origin(self, source_mounted):
        dockerfile = Path(__file__).resolve().parents[3] / 'services/vision-service/Dockerfile'
        with tempfile.TemporaryDirectory(prefix='ai-import-') as temporary:
            root = Path(temporary)
            app = root / 'app'
            package = app / 'src/vision_service'
            (package / 'models').mkdir(parents=True)
            if source_mounted:
                (package / '__init__.py').write_text('')
            # A real CLI factory reports the imported package and exits before
            # binding sockets. No mock of Uvicorn's app-dir handling is involved.
            (root / 'import_probe.py').write_text(
                'def probe():\n'
                '    import vision_service\n'
                '    print(vision_service.__file__, flush=True)\n'
                '    raise SystemExit(0)\n'
            )
            environment = {key: value for key, value in os.environ.items()
                           if not key.startswith(('AI_', 'UVICORN_')) and key != 'PYTHONPATH'}
            for line in dockerfile.read_text().splitlines():
                if line.startswith('ENV '):
                    for assignment in shlex.split(line[4:]):
                        key, value = assignment.split('=', 1)
                        if key in {'UVICORN_APP_DIR', 'PYTHONPATH'}:
                            environment[key] = value.replace('/app', str(app))
            result = subprocess.run(
                [sys.executable, '-m', 'uvicorn', 'import_probe:probe', '--factory'],
                cwd=root, env=environment, capture_output=True, text=True, timeout=15,
            )
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            expected = package / '__init__.py' if source_mounted else Path(vision_service.__file__)
            self.assertEqual(Path(result.stdout.strip()).resolve(), expected.resolve())

    def test_models_only_compatibility_directory_uses_installed_wheel(self):
        self.assert_import_origin(source_mounted=False)

    def test_compose_dev_source_mount_is_used_by_uvicorn(self):
        self.assert_import_origin(source_mounted=True)


if __name__ == '__main__':
    unittest.main()
