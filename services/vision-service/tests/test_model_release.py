"""Release identity checks without ASGI/TestClient or external services."""

import hashlib
import json
import os
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import numpy as np
from PIL import Image

from vision_service.onnx_backend import OnnxInferenceBackend, create_default_backend


MODELS = Path(__file__).parents[1] / 'src/vision_service/models'
V1 = 'smartcattle_skin_1.0.0'
CANDIDATE = 'smartcattle_skin_1.1.0'


class ContractSession:
    """Only replace ONNX execution; file reads, hashing and decisions stay real."""

    def get_inputs(self):
        return [SimpleNamespace(name='images', shape=[1, 3, 224, 224], type='tensor(float)')]

    def get_outputs(self):
        return [SimpleNamespace(name='logits', shape=[1, 2], type='tensor(float)')]

    def run(self, *args):
        return [np.array([[0.0, 0.0]], dtype=np.float32)]  # P(LSD) = 0.5


class ModelReleaseTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.model = self.root / 'custom.onnx'
        self.metadata = self.root / 'custom.json'
        self.manifest = self.root / 'custom.release.json'
        self.model.write_bytes(b'fixture ONNX bytes')
        self.metadata.write_bytes((MODELS / f'{V1}.json').read_bytes())
        self.release = {
            'schema_version': 1,
            'model_sha256': hashlib.sha256(self.model.read_bytes()).hexdigest(),
            'metadata_sha256': hashlib.sha256(self.metadata.read_bytes()).hexdigest(),
        }
        self.manifest.write_text(json.dumps(self.release), encoding='utf-8')

    def assert_rejected_before_session(self, model=None, metadata=None):
        with patch('vision_service.onnx_backend.ort.InferenceSession', return_value=ContractSession()) as session:
            with self.assertRaises((ValueError, FileNotFoundError)):
                OnnxInferenceBackend.from_files(model or self.model, metadata or self.metadata)
            session.assert_not_called()

    def test_crossed_bundled_pairs_fail_before_session(self):
        for model, metadata in ((CANDIDATE, V1), (V1, CANDIDATE)):
            with self.subTest(model=model, metadata=metadata):
                self.assert_rejected_before_session(MODELS / f'{model}.onnx', MODELS / f'{metadata}.json')

    def test_missing_release_manifest_is_not_legacy_fallback(self):
        self.manifest.unlink()
        self.assert_rejected_before_session()

    def test_same_named_weights_with_changed_bytes_are_rejected(self):
        self.model.write_bytes(b'different weights with the same filename')
        self.assert_rejected_before_session()

    def test_changed_metadata_threshold_is_rejected(self):
        value = json.loads(self.metadata.read_bytes())
        value['decision']['lsd_probability_threshold'] = 0.99
        self.metadata.write_text(json.dumps(value), encoding='utf-8')
        self.assert_rejected_before_session()

    def test_metadata_whitespace_changes_are_also_rejected(self):
        self.metadata.write_bytes(self.metadata.read_bytes() + b'\n')
        self.assert_rejected_before_session()

    def test_malformed_or_unsupported_release_fails_closed(self):
        invalid = [
            '', '{', '[]', 'null', ' ' * 16385,
            json.dumps({**self.release, 'schema_version': 2}),
            json.dumps({**self.release, 'schema_version': True}),
            json.dumps({**self.release, 'model_sha256': '0' * 64}),
            json.dumps({**self.release, 'metadata_sha256': '0' * 64}),
            json.dumps({**self.release, 'metadata_sha256': None}),
            json.dumps({key: value for key, value in self.release.items() if key != 'model_sha256'}),
            json.dumps({**self.release, 'unexpected': 'field'}),
            # A duplicate identity must not be accepted by last-key-wins JSON parsing.
            '{"model_sha256":"wrong",' + json.dumps(self.release)[1:],
        ]
        for contents in invalid:
            with self.subTest(contents=contents[:200]):
                self.manifest.write_text(contents, encoding='utf-8')
                self.assert_rejected_before_session()

    def test_matching_custom_release_uses_the_exact_verified_bytes(self):
        verified_bytes = self.model.read_bytes()

        def create_session(contents, **kwargs):
            # Changing the path after validation must not change what ONNX loads.
            self.model.write_bytes(b'replaced after verification')
            self.metadata.write_bytes((MODELS / f'{CANDIDATE}.json').read_bytes())
            self.assertEqual(contents, verified_bytes)
            return ContractSession()

        with patch('vision_service.onnx_backend.ort.InferenceSession', side_effect=create_session):
            backend = OnnxInferenceBackend.from_files(self.model, self.metadata)
        self.addCleanup(backend.close)
        with Image.new('RGB', (224, 224)) as image:
            self.assertEqual(backend.predict(image)['predicted_label'], 'LSD')
        self.assertIsNone(backend.assessment_policy)  # Optional warning policy stays optional.

    def test_custom_release_with_new_metadata_and_separate_manifest_loads_real_onnx(self):
        self.model.write_bytes((MODELS / f'{V1}.onnx').read_bytes())
        metadata = json.loads(self.metadata.read_bytes())
        metadata['model_version'] = 'operator-custom-v2'
        metadata['decision']['lsd_probability_threshold'] = 0.6
        self.metadata.write_text(json.dumps(metadata), encoding='utf-8')
        manifest = self.root / 'operator-release.json'
        manifest.write_text(json.dumps({
            'schema_version': 1,
            'model_sha256': hashlib.sha256(self.model.read_bytes()).hexdigest(),
            'metadata_sha256': hashlib.sha256(self.metadata.read_bytes()).hexdigest(),
        }), encoding='utf-8')
        self.manifest.unlink()  # No companion/default-registry fallback can satisfy this test.
        backend = OnnxInferenceBackend.from_files(self.model, self.metadata, release_manifest_path=manifest)
        self.addCleanup(backend.close)
        self.assertEqual(backend.model_version, 'operator-custom-v2')
        self.assertEqual(backend.threshold, 0.6)
        self.assertIsNone(backend.assessment_policy)
        with Image.new('RGB', (224, 224)) as image:
            self.assertEqual(backend.predict(image)['model_version'], 'operator-custom-v2')

    def test_missing_artifact_files_are_rejected_before_session(self):
        for path in (self.model, self.metadata):
            with self.subTest(path=path.name):
                contents = path.read_bytes()
                path.unlink()
                self.assert_rejected_before_session()
                path.write_bytes(contents)

    def test_matching_bundled_manifests_load_real_onnx_and_keep_policies(self):
        for name, version, threshold, has_policy in (
            (V1, '1.0.0', 0.4700000000000001, False),
            (CANDIDATE, '1.1.0', 0.5785523056983948, True),
        ):
            with self.subTest(name=name):
                backend = OnnxInferenceBackend.from_files(MODELS / f'{name}.onnx', MODELS / f'{name}.json')
                self.addCleanup(backend.close)
                self.assertEqual(backend.model_version, version)
                self.assertEqual(backend.threshold, threshold)
                self.assertEqual(backend.assessment_policy is not None, has_policy)
                with Image.new('RGB', (224, 224)) as image:
                    self.assertIn(backend.predict(image)['predicted_label'], ('LSD', 'HEALTHY'))

    def test_model_selection_keeps_each_releases_threshold_behavior(self):
        for name, expected in ((V1, 'LSD'), (CANDIDATE, 'HEALTHY')):
            with self.subTest(name=name), patch(
                'vision_service.onnx_backend.ort.InferenceSession', return_value=ContractSession()
            ):
                backend = OnnxInferenceBackend.from_files(MODELS / f'{name}.onnx', MODELS / f'{name}.json')
                self.addCleanup(backend.close)
                with Image.new('RGB', (224, 224)) as image:
                    self.assertEqual(backend.predict(image)['predicted_label'], expected)

    def test_factory_rejects_each_incomplete_explicit_pair(self):
        for selection in (
            {'AI_MODEL_PATH': str(MODELS / f'{CANDIDATE}.onnx')},
            {'AI_MODEL_METADATA_PATH': str(MODELS / f'{CANDIDATE}.json')},
            {'AI_MODEL_PATH': str(MODELS / f'{V1}.onnx')},
            {'AI_MODEL_METADATA_PATH': str(MODELS / f'{V1}.json')},
            {'AI_MODEL_RELEASE_MANIFEST_PATH': str(self.manifest)},
        ):
            with (
                self.subTest(selection=selection),
                self.assertLogs('vision_service.onnx_backend', level='ERROR'),
                patch.dict(os.environ, selection, clear=True),
                patch('vision_service.onnx_backend.ort.InferenceSession', return_value=ContractSession()) as session,
            ):
                self.assertIsNone(create_default_backend())
                session.assert_not_called()

    def test_factory_default_and_explicit_candidate_remain_usable(self):
        for selection, version in (
            ({}, '1.0.0'),
            ({'AI_MODEL_PATH': '', 'AI_MODEL_METADATA_PATH': ''}, '1.0.0'),
            ({'AI_MODEL_PATH': str(MODELS / f'{CANDIDATE}.onnx'),
              'AI_MODEL_METADATA_PATH': str(MODELS / f'{CANDIDATE}.json')}, '1.1.0'),
        ):
            with self.subTest(selection=selection), patch.dict(os.environ, selection, clear=True):
                backend = create_default_backend()
                self.assertIsNotNone(backend)
                self.addCleanup(backend.close)
                self.assertEqual(backend.model_version, version)

    def test_factory_custom_manifest_path_supports_release_handoff(self):
        custom_manifest = self.root / 'approved-release.json'
        custom_manifest.write_bytes(self.manifest.read_bytes())
        self.manifest.unlink()
        selection = {'AI_MODEL_PATH': str(self.model), 'AI_MODEL_METADATA_PATH': str(self.metadata),
                     'AI_MODEL_RELEASE_MANIFEST_PATH': str(custom_manifest)}
        with patch.dict(os.environ, selection, clear=True), patch(
            'vision_service.onnx_backend.ort.InferenceSession', return_value=ContractSession()
        ):
            backend = create_default_backend()
        self.assertIsNotNone(backend)
        self.addCleanup(backend.close)
        self.assertEqual(backend.threshold, 0.4700000000000001)

    def test_factory_explicit_bad_manifest_never_falls_back_to_companion(self):
        for manifest in (self.root / 'missing.json', self.root / 'bad.json'):
            with self.subTest(manifest=manifest):
                if manifest.name == 'bad.json':
                    manifest.write_text('{}', encoding='utf-8')
                selection = {'AI_MODEL_PATH': str(self.model), 'AI_MODEL_METADATA_PATH': str(self.metadata),
                             'AI_MODEL_RELEASE_MANIFEST_PATH': str(manifest)}
                with (
                    self.assertLogs('vision_service.onnx_backend', level='ERROR'),
                    patch.dict(os.environ, selection, clear=True),
                    patch('vision_service.onnx_backend.ort.InferenceSession', return_value=ContractSession()) as session,
                ):
                    self.assertIsNone(create_default_backend())
                    session.assert_not_called()

    def test_factory_mismatched_pair_is_unavailable(self):
        selection = {'AI_MODEL_PATH': str(MODELS / f'{CANDIDATE}.onnx'),
                     'AI_MODEL_METADATA_PATH': str(MODELS / f'{V1}.json')}
        with (
            self.assertLogs('vision_service.onnx_backend', level='ERROR'),
            patch.dict(os.environ, selection, clear=True),
            patch('vision_service.onnx_backend.ort.InferenceSession', return_value=ContractSession()) as session,
        ):
            self.assertIsNone(create_default_backend())
            session.assert_not_called()

    def test_disabled_model_does_not_create_session(self):
        with patch.dict(os.environ, {'AI_DISABLE_MODEL': 'true'}, clear=True), patch(
            'vision_service.onnx_backend.ort.InferenceSession'
        ) as session:
            self.assertIsNone(create_default_backend())
            session.assert_not_called()


if __name__ == '__main__':
    unittest.main()
