import unittest
from pathlib import Path
from fastapi.testclient import TestClient
from ai_service.application import create_app
from ai_service.config import Settings
from ai_service.onnx_backend import OnnxInferenceBackend
from test_inference import FixtureBackend, diagnose, TOKEN


class AssessmentRuntimeTest(unittest.TestCase):
    def test_old_backend_is_usable_but_not_silently_assessed(self):
        with TestClient(create_app(Settings(service_token=TOKEN),backend_factory=FixtureBackend)) as client:
            response=diagnose(client)
        self.assertEqual(response.status_code,200)
        data=response.json()['data']
        self.assertEqual(set(data),{'predicted_label','confidence','model_version','disease_name','description','is_healthy','processing_time_ms','disclaimer','assessment','inputAssessment','screeningGuidance'})
        self.assertEqual(data['inputAssessment'],{'status':'NOT_CHECKED','gateModelVersion':None,'gatePolicyVersion':None})
        self.assertEqual(data['assessment']['reason_codes'],['POLICY_UNAVAILABLE'])
        self.assertIsNone(data['assessment']['policy_version'])
        self.assertNotIn('quality_metrics',data)
        self.assertNotIn('validCattleImage',data)

    def test_candidate_loads_only_matching_policy_and_warns_flat_input(self):
        root=Path(__file__).parents[1]/'src/ai_service/models'
        backend=OnnxInferenceBackend.from_files(root/'smartcattle_skin_1.1.0-candidate.onnx',root/'smartcattle_skin_1.1.0-candidate.json')
        self.assertIsNotNone(backend.assessment_policy)
        with TestClient(create_app(Settings(service_token=TOKEN),backend_factory=lambda:backend)) as client:
            response=diagnose(client)
        self.assertEqual(response.status_code,200)
        data=response.json()['data']
        self.assertEqual(data['model_version'],'1.1.0-candidate')
        self.assertEqual(data['assessment']['policy_version'],'uc10-candidate-assessment-v1')
        self.assertIn('BLUR_SUSPECTED',data['assessment']['reason_codes'])
        self.assertTrue(data['disclaimer'])
        self.assertEqual(len(data),11)
        self.assertEqual(data['inputAssessment']['status'],'NOT_CHECKED')


if __name__=='__main__': unittest.main()
