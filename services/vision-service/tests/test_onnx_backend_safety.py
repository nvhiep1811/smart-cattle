"""Fail-closed ONNX contracts and bounded preprocessing without unsafe allocations."""

import copy
import io
import json
import unittest
from contextlib import nullcontext
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import numpy as np
from fastapi.testclient import TestClient
from PIL import Image

from vision_service.application import create_app
from vision_service.config import Settings
from vision_service.errors import VisionError
from vision_service.onnx_backend import OnnxInferenceBackend


def metadata():
    path = Path(__file__).parents[1] / 'src/vision_service/models/smartcattle_skin_1.0.0.json'
    return json.loads(path.read_text(encoding='utf-8'))


class FakeSession:
    def __init__(self, logits=None):
        self.logits = np.array([[0.0, 1.0]], dtype=np.float32) if logits is None else logits
        self.input = SimpleNamespace(name='images', shape=[1, 3, 224, 224], type='tensor(float)')
        self.output = SimpleNamespace(name='logits', shape=[1, 2], type='tensor(float)')

    def get_inputs(self): return [self.input]
    def get_outputs(self): return [self.output]
    def run(self, *args): return [self.logits]


class OnnxBackendSafetyTest(unittest.TestCase):
    def test_non_finite_and_wrong_shaped_logits_fail_closed(self):
        for logits in (np.array([[np.nan, np.nan]]), np.array([[np.inf, 0.0]]),
                       np.array([[0.0, -np.inf]]), np.zeros((2, 2)), np.zeros((1, 3)),
                       np.array([0.0, 1.0])):
            with self.subTest(logits=logits), Image.new('RGB', (224, 224)) as image:
                backend = OnnxInferenceBackend(FakeSession(logits), metadata())
                with self.assertRaises(ValueError):
                    backend.predict(image)

    def test_invalid_metadata_rejected_at_initialization(self):
        changes = (
            ('classes', ['lumpy', 'healthy']),
            ('class_to_idx', {'healthy': 1, 'lumpy': 0}),
            ('idx_to_label', {'0': 'LSD', '1': 'HEALTHY'}),
            ('input', {**metadata()['input'], 'std': [0.0, 0.2, 0.2]}),
            ('input', {**metadata()['input'], 'mean': [np.nan, 0.2, 0.2]}),
            ('input', {**metadata()['input'], 'crop': 128}),
            ('input', {**metadata()['input'], 'resize': 0}),
            ('decision', {**metadata()['decision'], 'positive_class_index': 0}),
            ('decision', {**metadata()['decision'], 'lsd_probability_threshold': np.nan}),
            ('decision', {**metadata()['decision'], 'lsd_probability_threshold': 1.1}),
        )
        for key, value in changes:
            with self.subTest(key=key, value=value):
                invalid = copy.deepcopy(metadata())
                invalid[key] = value
                with self.assertRaises(ValueError):
                    OnnxInferenceBackend(FakeSession(), invalid)

    def test_incompatible_session_shapes_or_types_rejected(self):
        for field, attribute, value in (
                ('input', 'shape', [1, 1, 224, 224]), ('input', 'type', 'tensor(double)'),
                ('output', 'shape', [1, 3]), ('output', 'type', 'tensor(int64)')):
            with self.subTest(field=field, attribute=attribute):
                session = FakeSession()
                setattr(getattr(session, field), attribute, value)
                with self.assertRaises(ValueError):
                    OnnxInferenceBackend(session, metadata())

    def test_conflicting_class_mapping_never_becomes_ready(self):
        invalid = metadata()
        invalid['class_to_idx'] = {'healthy': 1, 'lumpy': 0}
        app = create_app(Settings(service_token='safety-token'),
                         backend_factory=lambda: OnnxInferenceBackend(FakeSession(), invalid))
        with TestClient(app) as client:
            response = client.get('/api/v1/ai/ready')
            self.assertEqual(response.status_code, 503)
            self.assertEqual(response.json()['code'], 'MODEL_NOT_READY')

    def test_thin_image_rejected_before_resize(self):
        backend = OnnxInferenceBackend(FakeSession(), metadata())
        with Image.new('RGB', (1, 65000)) as image:
            with patch.object(Image.Image, 'resize', side_effect=AssertionError('unsafe resize reached')) as resize:
                with self.assertRaises(VisionError) as failure:
                    backend.preprocess(image)
                self.assertEqual(failure.exception.status, 413)
                self.assertEqual(failure.exception.code, 'IMAGE_TOO_LARGE')
                resize.assert_not_called()

    def test_normal_preprocessing_matches_previous_transform_exactly(self):
        backend = OnnxInferenceBackend(FakeSession(), metadata())
        with Image.new('RGB', (400, 300), (100, 150, 200)) as image:
            with image.resize((341, 256), Image.Resampling.BILINEAR) as resized:
                with resized.crop((58, 16, 282, 240)) as cropped:
                    expected = np.asarray(cropped, dtype=np.float32) / 255.0
                    expected = ((expected - backend.mean) / backend.std).transpose((2, 0, 1))[None]
            np.testing.assert_array_equal(backend.preprocess(image), expected)

    def test_http_envelopes_for_bad_model_output_and_extreme_aspect_ratio(self):
        for size, logits, status, code in (
                ((224, 224), np.array([[np.nan, np.nan]]), 500, 'INFERENCE_FAILED'),
                ((1, 65000), np.array([[0.0, 1.0]]), 413, 'IMAGE_TOO_LARGE')):
            with self.subTest(size=size):
                buffer = io.BytesIO()
                with Image.new('RGB', size) as image:
                    image.save(buffer, format='PNG')
                app = create_app(Settings(service_token='safety-token'),
                                 backend_factory=lambda: OnnxInferenceBackend(FakeSession(logits), metadata()))
                allocation_guard = patch.object(Image.Image, 'resize',
                                                side_effect=AssertionError('unexpected allocation'))
                with TestClient(app) as client, allocation_guard if status == 413 else nullcontext():
                    # The NaN case uses normal preprocessing; only the thin-image case blocks resize.
                    response = client.post('/api/v1/ai/diagnose', headers={'X-Service-Token': 'safety-token'},
                                           files={'file': ('image.png', buffer.getvalue(), 'image/png')})
                    self.assertEqual(response.status_code, status)
                    self.assertEqual(response.json()['code'], code)
