import hashlib
import importlib
import json
from pathlib import Path
from types import SimpleNamespace
import tempfile
import unittest
from unittest.mock import patch

import numpy as np
from PIL import Image

try:
    module = importlib.import_module('vision_service.onnx_scope_gate')
except ModuleNotFoundError:
    module = None


class SessionFixture:
    def __init__(self, output=None, shape=None):
        self.output = output if output is not None else np.array([[-1000, 1000]], dtype=np.float32)
        self.shape = shape or [1, 3, 224, 224]
        self.input = None

    def get_inputs(self):
        return [SimpleNamespace(name='images', type='tensor(float)', shape=self.shape)]

    def get_outputs(self):
        return [SimpleNamespace(name='logits', type='tensor(float)', shape=[1, 2])]

    def run(self, outputs, inputs):
        self.input = inputs['images']
        return [self.output]


class OnnxScopeGateTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(module, 'ONNX scope loader not implemented')
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.model, self.metadata, self.policy = (self.root / name for name in ('scope.onnx', 'scope.json', 'scope.policy.json'))
        self.model.write_bytes(b'controlled fixture, not an actual ONNX model')
        self.meta = {'schema_version': 1, 'model_version': 'fixture-model', 'architecture': 'mobilenet_v3_small',
                     'class_names': ['OUT_OF_SCOPE', 'IN_SCOPE'], 'input_name': 'images', 'output_name': 'logits',
                     'input_size': [224, 224], 'resize': 'bilinear', 'mean': [0.485, 0.456, 0.406],
                     'std': [0.229, 0.224, 0.225], 'model_sha256': hashlib.sha256(self.model.read_bytes()).hexdigest()}
        self.save_metadata()
        self.session = SessionFixture()

    def save_metadata(self):
        self.metadata.write_text(json.dumps(self.meta), encoding='utf-8')
        self.policy.write_text(json.dumps({'schema_version': 1, 'version': 'fixture-policy', 'low': 0.2, 'high': 0.8,
            'model_sha256': hashlib.sha256(self.model.read_bytes()).hexdigest(),
            'metadata_sha256': hashlib.sha256(self.metadata.read_bytes()).hexdigest()}), encoding='utf-8')

    def load(self):
        with patch.object(module.ort, 'InferenceSession', return_value=self.session):
            return module.OnnxScopeGate.from_files(self.model, self.metadata, self.policy, 1)

    def test_stable_softmax_and_no_mutation_or_heavy_training_import(self):
        gate = self.load()
        with Image.new('RGB', (17, 13)) as image:
            self.assertEqual(gate.predict(image), 1.0)
            self.assertEqual(image.size, (17, 13))
            self.assertEqual(image.getpixel((0, 0)), (0, 0, 0))
        self.assertEqual(self.session.input.shape, (1, 3, 224, 224))
        self.assertEqual(self.session.input.dtype, np.float32)
        np.testing.assert_allclose(self.session.input[0, :, 0, 0], [-2.117904, -2.035714, -1.804444], atol=1e-6)
        gate.close()
        gate.close()
        with Image.new('RGB', (5, 5)) as image, self.assertRaises(ValueError):
            gate.predict(image)

    def test_nan_inf_wrong_shape_or_dtype_outputs_are_rejected(self):
        for output in (np.array([[np.nan, 1]], dtype=np.float32), np.array([[np.inf, 1]], dtype=np.float32),
                       np.array([1, 2], dtype=np.float32), np.array([[1, 2]], dtype=np.int64)):
            with self.subTest(output=output):
                self.session.output = output
                with Image.new('RGB', (5, 5)) as image, self.assertRaises(ValueError):
                    self.load().predict(image)

    def test_efficientnet_uses_the_same_checked_inference_contract(self):
        self.meta['architecture'] = 'efficientnet_b0'
        self.save_metadata()
        gate = self.load()
        with Image.new('RGB', (17, 13)) as image:
            self.assertEqual(gate.predict(image), 1.0)
        gate.close()

    def test_unapproved_architectures_are_rejected(self):
        for architecture in ('efficientnet_b1', 'unknown', None, ['efficientnet_b0']):
            with self.subTest(architecture=architecture):
                self.meta['architecture'] = architecture
                self.save_metadata()
                with self.assertRaises(ValueError):
                    self.load()

    def test_shape_or_mapping_mismatch_is_rejected(self):
        self.session.shape = [1, 3, 256, 256]
        with self.assertRaises(ValueError):
            self.load()
        self.session.shape = [1, 3, 224, 224]
        self.meta['class_names'] = ['IN_SCOPE', 'OUT_OF_SCOPE']
        self.save_metadata()
        with self.assertRaises(ValueError):
            self.load()

    def test_model_or_metadata_checksum_mismatch_is_rejected(self):
        self.model.write_bytes(b'changed')
        with self.assertRaises(ValueError):
            self.load()
        self.save_metadata()
        self.metadata.write_text(self.metadata.read_text() + ' ', encoding='utf-8')
        with self.assertRaises(ValueError):
            self.load()

    def test_duplicate_keys_and_nonfinite_policy_are_rejected(self):
        self.policy.write_text('{"low":0.2,"low":0.3}', encoding='utf-8')
        with self.assertRaises(ValueError):
            self.load()
        self.save_metadata()
        payload = json.loads(self.policy.read_text())
        payload['low'] = float('nan')
        self.policy.write_text(json.dumps(payload), encoding='utf-8')
        with self.assertRaises(ValueError):
            self.load()


if __name__ == '__main__':
    unittest.main()
