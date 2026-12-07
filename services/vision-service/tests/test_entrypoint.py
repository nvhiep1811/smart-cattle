import unittest

from fastapi.testclient import TestClient

from vision_service.main import app


class EntrypointTest(unittest.TestCase):
    def test_runtime_entrypoint_exposes_only_current_vision_contract(self):
        with TestClient(app) as client:
            self.assertEqual(client.get('/api/v1/ai/health').status_code, 200)
            response = client.get('/api/v1/ai/ready')
            self.assertEqual(response.status_code, 503)
            self.assertEqual(response.json()['code'], 'SERVICE_NOT_CONFIGURED')
            paths = client.get('/openapi.json').json()['paths']
            self.assertIn('/api/v1/ai/diagnose', paths)
            self.assertNotIn('/api/v1/ai/detect-cow', paths)
            self.assertNotIn('/api/v1/ai/analyze-behavior', paths)
