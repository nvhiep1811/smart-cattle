"""Run after a non-editable install: exercise wheel metadata and bundled artifacts."""

import hashlib
from importlib import metadata, util
from pathlib import Path
import re
import sys
import tomllib
import unittest

import vision_service
from PIL import Image
from vision_service.onnx_backend import OnnxInferenceBackend


class RuntimePackagingTest(unittest.TestCase):
    def test_runtime_does_not_select_unused_fastapi_extras_or_test_clients(self):
        requirements = metadata.requires('vision-service') or []
        names = {re.split(r'[\s\[<>=!~;]', item, maxsplit=1)[0].lower()
                 for item in requirements}
        forbidden = {'httpx', 'pydantic-settings', 'fastapi-cli', 'fastapi-cloud-cli',
                     'torch', 'torchvision', 'imagehash', 'scikit-learn'}
        self.assertFalse(names & forbidden, f'Unused runtime requirements: {names & forbidden}')
        fastapi_requirement = next(item for item in requirements if item.startswith('fastapi'))
        self.assertNotIn('[', fastapi_requirement, 'FastAPI extras pull unused CLI/cloud dependencies')

    def test_uvicorn_runtime_and_dev_watchfiles_contract(self):
        requirements = metadata.requires('vision-service') or []
        names = {re.split(r'[\s\[<>=!~;]', item, maxsplit=1)[0].lower()
                 for item in requirements}
        self.assertIn('uvicorn', names)
        self.assertNotIn('watchfiles', names)

        pyproject = tomllib.loads(
            (Path(__file__).resolve().parents[3] / 'services' / 'vision-service' / 'pyproject.toml')
            .read_text(encoding='utf-8')
        )
        dev_deps = {
            re.split(r'[\s\[<>=!~;]', item, maxsplit=1)[0].lower()
            for item in pyproject.get('dependency-groups', {}).get('dev', [])
        }
        self.assertIn('watchfiles', dev_deps)

        from uvicorn.supervisors import ChangeReload
        if util.find_spec('watchfiles') is not None:
            from uvicorn.supervisors.watchfilesreload import WatchFilesReload
            self.assertIs(ChangeReload, WatchFilesReload)
        else:
            from uvicorn.supervisors.statreload import StatReload
            self.assertIs(ChangeReload, StatReload)

    def test_installed_wheel_contains_both_distinct_loadable_models(self):
        package = Path(vision_service.__file__).resolve().parent
        self.assertTrue(package.is_relative_to(Path(sys.prefix).resolve()),
                        f'Gate must import the installed wheel, not checkout source: {package}')
        expected = {
            'smartcattle_skin_1.0.0': '58e18f04115b703c4171e9ffc98551d1739cee0606efe5c226ff4f7a399da031',
            'smartcattle_skin_1.1.0': '1ec52ad60c9b63308e0c9bc17f7a638705e7f173c9749b584ef6d6ab04f3cda3',
        }
        for stem, digest in expected.items():
            with self.subTest(model=stem):
                model = package / 'models' / f'{stem}.onnx'
                with model.open('rb') as artifact:
                    self.assertEqual(hashlib.file_digest(artifact, 'sha256').hexdigest(), digest)
                backend = OnnxInferenceBackend.from_files(model, model.with_suffix('.json'))
                try:
                    with Image.new('RGB', (224, 224), color=(120, 120, 120)) as image:
                        prediction = backend.predict(image)
                    self.assertIn(prediction['predicted_label'], ('LSD', 'HEALTHY'))
                    self.assertEqual(backend.assessment_policy is not None,
                                     stem == 'smartcattle_skin_1.1.0')
                finally:
                    backend.close()


if __name__ == '__main__':
    unittest.main()
