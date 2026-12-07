import threading
import unittest
from concurrent.futures import ThreadPoolExecutor

from fastapi.testclient import TestClient

from vision_service.application import create_app
from vision_service.config import Settings
from test_images import image_bytes


TOKEN = 'test-only-token'
PATH = '/api/v1/ai/diagnose'


class FixtureBackend:
    """Test double, never imported by runtime code."""
    def __init__(self, output=None):
        self.output = output or {'predicted_label': 'LSD', 'confidence': 87.5, 'model_version': 'test-v1'}
        self.closed = False
        self.images = []

    def predict(self, image):
        if self.closed:
            raise RuntimeError('Backend already closed')
        self.images.append(image)
        return self.output

    def close(self):
        self.closed = True


def diagnose(client):
    return client.post(PATH, headers={'X-Service-Token': TOKEN},
                       files={'file': ('skin.png', image_bytes(), 'image/png')})


class InferenceTest(unittest.TestCase):
    def test_lifecycle_loads_once_across_requests_and_closes_resources(self):
        created = []

        def factory():
            backend = FixtureBackend()
            created.append(backend)
            return backend

        app = create_app(Settings(service_token=TOKEN), backend_factory=factory)
        with TestClient(app) as client:
            self.assertEqual(client.get('/api/v1/ai/ready').status_code, 200)
            first = diagnose(client)
            second = diagnose(client)
            self.assertEqual(first.status_code, 200)
            self.assertEqual(second.status_code, 200)
            self.assertEqual(first.json()['data']['predicted_label'], 'LSD')
            self.assertEqual(len(created), 1)
            self.assertFalse(created[0].closed)
            self.assertEqual(len(created[0].images), 2)
            for image in created[0].images:
                with self.assertRaises(ValueError):
                    image.getpixel((0, 0))
        self.assertTrue(created[0].closed)
        self.assertIsNone(app.state.inference.backend)

    def test_success_contract_for_both_labels(self):
        for label, healthy in [('LSD', False), ('HEALTHY', True)]:
            backend = FixtureBackend({'predicted_label': label, 'confidence': 87.5, 'model_version': 'test-v1'})
            with TestClient(create_app(Settings(service_token=TOKEN), backend_factory=lambda: backend)) as client:
                response = diagnose(client)
            self.assertEqual(response.status_code, 200)
            data = response.json()['data']
            self.assertEqual(data['predicted_label'], label)
            self.assertEqual(data['is_healthy'], healthy)
            self.assertEqual(data['confidence'], 87.5)
            self.assertEqual(data['model_version'], 'test-v1')
            self.assertGreaterEqual(data['processing_time_ms'], 0)
            self.assertTrue(data['disease_name'])
            self.assertTrue(data['disclaimer'])
            self.assertNotIn('2-5cm', data['description'])

    def test_invalid_backend_outputs_never_become_success(self):
        baseline = {'predicted_label': 'LSD', 'confidence': 87.5, 'model_version': 'test-v1'}
        invalid = [dict(baseline, confidence=value) for value in [-1, 101, float('nan'), float('inf'), True, '98']]
        invalid += [dict(baseline, predicted_label='MANGE'), dict(baseline, model_version=' '),
                    dict(baseline, arbitrary='secret'), {'predicted_label': 'LSD'}]
        for output in invalid:
            with self.subTest(output=output):
                backend = FixtureBackend(output)
                with TestClient(create_app(Settings(service_token=TOKEN), backend_factory=lambda: backend)) as client:
                    response = diagnose(client)
                self.assertEqual(response.status_code, 500)
                self.assertEqual(response.json()['code'], 'INFERENCE_FAILED')
                self.assertIsNone(response.json()['data'])
                self.assertNotIn('secret', response.text)

    def test_backend_exception_is_sanitized_and_image_is_closed(self):
        class BrokenBackend(FixtureBackend):
            def predict(self, image):
                self.images.append(image)
                raise RuntimeError('secret path /private/model.pt')

        backend = BrokenBackend()
        with TestClient(create_app(Settings(service_token=TOKEN), backend_factory=lambda: backend)) as client:
            response = diagnose(client)
        self.assertEqual(response.status_code, 500)
        self.assertNotIn('private', response.text)
        with self.assertRaises(ValueError):
            backend.images[0].getpixel((0, 0))

    def test_startup_failure_preserves_liveness_but_not_readiness(self):
        def failing_factory():
            raise RuntimeError('private artifact path')

        with TestClient(create_app(Settings(service_token=TOKEN), backend_factory=failing_factory)) as client:
            self.assertEqual(client.get('/health').status_code, 200)
            self.assertEqual(client.get('/api/v1/ai/ready').status_code, 503)
            response = diagnose(client)
            self.assertEqual(response.status_code, 503)
            self.assertNotIn('private', response.text)

    def test_readiness_requires_service_auth_configuration(self):
        with TestClient(create_app(Settings(), backend_factory=FixtureBackend)) as client:
            self.assertEqual(client.get('/api/v1/ai/ready').status_code, 503)

    def test_concurrent_request_is_rejected_and_capacity_recovers(self):
        entered = threading.Event()
        release = threading.Event()

        class BlockingBackend(FixtureBackend):
            def predict(self, image):
                entered.set()
                if not release.wait(5):
                    raise RuntimeError('Test timed out waiting for release')
                return super().predict(image)

        backend = BlockingBackend()
        app = create_app(Settings(service_token=TOKEN, max_inflight_requests=1), backend_factory=lambda: backend)
        with TestClient(app) as client, ThreadPoolExecutor(max_workers=2) as pool:
            first = pool.submit(diagnose, client)
            try:
                self.assertTrue(entered.wait(3))
                second = pool.submit(diagnose, client).result(timeout=2)
                self.assertEqual(second.status_code, 503)
                self.assertEqual(second.json()['code'], 'SERVICE_BUSY')
                self.assertEqual(client.get('/health').status_code, 200)
            finally:
                release.set()
            self.assertEqual(first.result(timeout=3).status_code, 200)
            self.assertEqual(diagnose(client).status_code, 200)

    def test_validation_failure_releases_admission_slot(self):
        with TestClient(create_app(Settings(service_token=TOKEN), backend_factory=FixtureBackend)) as client:
            bad = client.post(PATH, headers={'X-Service-Token': TOKEN},
                              files={'file': ('x.png', b'broken', 'image/png')})
            self.assertEqual(bad.status_code, 400)
            self.assertEqual(diagnose(client).status_code, 200)

    def test_openapi_success_and_error_schemas(self):
        with TestClient(create_app(Settings(service_token=TOKEN))) as client:
            schema = client.get('/openapi.json').json()
        responses = schema['paths'][PATH]['post']['responses']
        self.assertIn('$ref', responses['200']['content']['application/json']['schema'])
        for code in ['400', '401', '413', '415', '422', '500', '503']:
            self.assertIn('application/json', responses[code]['content'])
