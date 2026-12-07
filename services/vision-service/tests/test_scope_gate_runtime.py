import importlib
import unittest

from fastapi.testclient import TestClient

from vision_service.application import create_app
from vision_service.config import Settings
from test_images import image_bytes

try:
    gate_module = importlib.import_module('vision_service.scope_gate')
except ModuleNotFoundError:
    gate_module = None


class DiseaseFixture:
    def __init__(self, close_failure=False):
        self.calls, self.closed = 0, False
        self.close_failure = close_failure
        self.pixels = None

    def predict(self, image):
        self.calls += 1
        self.pixels = image.tobytes()
        return {'predicted_label': 'LSD', 'confidence': 85.0, 'model_version': 'disease-fixture'}

    def close(self):
        self.closed = True
        if self.close_failure:
            raise RuntimeError('private artifact path must not leak')


class GateFixture:
    def __init__(self, score=0.9, close_failure=False):
        self.policy = gate_module.ScopeGatePolicy(0.2, 0.8, 'scope-fixture', 'scope-policy-fixture')
        self.model_version, self.policy_version = self.policy.model_version, self.policy.policy_version
        self.score, self.calls, self.closed = score, 0, False
        self.close_failure = close_failure

    def predict(self, image):
        self.calls += 1
        return self.score

    def close(self):
        self.closed = True
        if self.close_failure:
            raise RuntimeError('private gate artifact path must not leak')


class ScopeRuntimeTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(gate_module, 'Scope runtime has not been implemented')
        self.disease = DiseaseFixture()
        self.gate = GateFixture()

    def app(self, mode='ENFORCE', gate_factory=None):
        return create_app(Settings(service_token='fixture-token', input_gate_mode=mode),
                          backend_factory=lambda: self.disease,
                          gate_factory=gate_factory or (lambda: self.gate))

    def diagnose(self, client, contents=None, **params):
        return client.post('/api/v1/ai/diagnose', headers={'X-Service-Token': 'fixture-token'},
                           files={'file': ('fixture.png', contents or image_bytes(), 'image/png')}, **params)

    def test_semantic_rejections_never_call_disease_and_return_no_result(self):
        for score, code in ((0.2, 'IMAGE_OUT_OF_SCOPE'), (0.5, 'IMAGE_SCOPE_UNCERTAIN')):
            with self.subTest(score=score):
                self.gate = GateFixture(score)
                with TestClient(self.app()) as client:
                    response = self.diagnose(client)
                    self.assertEqual(response.status_code, 422)
                    self.assertEqual(response.json()['code'], code)
                    self.assertIsNone(response.json()['data'])
                self.assertEqual(self.disease.calls, 0)

    def test_accepted_keeps_quality_warning_and_disease_pixels(self):
        with TestClient(self.app()) as client:
            response = self.diagnose(client)
            self.assertEqual(response.status_code, 200)
            data = response.json()['data']
            self.assertEqual(data['inputAssessment'], {'status': 'ACCEPTED',
                             'gateModelVersion': 'scope-fixture', 'gatePolicyVersion': 'scope-policy-fixture'})
            self.assertEqual(data['assessment']['status'], 'NEEDS_REVIEW')
            self.assertEqual(self.disease.pixels, bytes(16 * 12 * 3))
            self.assertEqual(self.gate.calls, 1)
            self.assertEqual(self.disease.calls, 1)

    def test_off_never_loads_gate_and_declares_not_checked(self):
        def forbidden_factory():
            self.fail('OFF must not load or invoke gate')
        with TestClient(self.app('OFF', forbidden_factory)) as client:
            data = self.diagnose(client).json()['data']
            self.assertEqual(data['inputAssessment'], {'status': 'NOT_CHECKED',
                             'gateModelVersion': None, 'gatePolicyVersion': None})

    def test_enforce_missing_or_failed_gate_is_not_ready_and_does_not_bypass(self):
        def failed():
            raise RuntimeError('private path must not leak')
        for factory in (lambda: None, failed):
            with self.subTest(factory=factory), TestClient(self.app(gate_factory=factory)) as client:
                self.assertEqual(client.get('/api/v1/ai/ready').status_code, 503)
                response = self.diagnose(client)
                self.assertEqual(response.status_code, 503)
                self.assertNotIn('private', response.text)
                self.assertEqual(self.disease.calls, 0)

    def test_nonfinite_gate_output_is_service_error_not_input_rejection(self):
        self.gate.score = float('nan')
        with TestClient(self.app()) as client:
            response = self.diagnose(client)
            self.assertEqual(response.status_code, 500)
            self.assertIsNone(response.json()['data'])
            self.assertEqual(self.disease.calls, 0)

    def test_service_token_remains_before_gate(self):
        with TestClient(self.app()) as client:
            response = client.post('/api/v1/ai/diagnose', files={'file': ('f.png', image_bytes(), 'image/png')})
            self.assertEqual(response.status_code, 401)
            self.assertEqual(self.gate.calls, 0)

    def test_query_flag_cannot_disable_gate(self):
        self.gate.score = 0.1
        with TestClient(self.app()) as client:
            self.assertEqual(self.diagnose(client, params={'input_gate_mode': 'OFF'}).status_code, 422)
            self.assertEqual(self.disease.calls, 0)

    def test_cleanup_closes_both_sessions_even_if_one_throws(self):
        for disease_failure, gate_failure in ((True, False), (False, True)):
            self.disease, self.gate = DiseaseFixture(disease_failure), GateFixture(close_failure=gate_failure)
            with TestClient(self.app()):
                pass
            self.assertTrue(self.disease.closed)
            self.assertTrue(self.gate.closed)

    def test_server_settings_reject_unknown_mode_or_thread_limit(self):
        for kwargs in ({'input_gate_mode': 'OBSERVE'}, {'scope_gate_threads': 0}, {'scope_gate_threads': 17}):
            with self.subTest(kwargs=kwargs), self.assertRaises(ValueError):
                Settings(**kwargs)


if __name__ == '__main__':
    unittest.main()
