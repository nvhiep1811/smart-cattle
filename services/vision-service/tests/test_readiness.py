import unittest

from fastapi.testclient import TestClient
from vision_service.application import create_app


class ReadinessTest(unittest.TestCase):
    def test_liveness_does_not_claim_model_readiness(self):
        with TestClient(create_app()) as client:
            for path in ('/health', '/api/v1/ai/health'):
                response = client.get(path)
                self.assertEqual(response.status_code, 200)
                self.assertEqual(response.json()['status'], 'UP')
            response = client.get('/api/v1/ai/ready')
            self.assertEqual(response.status_code, 503)
            self.assertEqual(response.json()['code'], 'MODEL_NOT_READY')
            self.assertIsNone(response.json()['data'])
