import json
import tempfile
import unittest
from pathlib import Path
from vision_service.assessment_policy import AssessmentPolicy, assess, load_policy
from vision_service.schemas import Prediction, QualityMetrics


class AssessmentPolicyTest(unittest.TestCase):
    def setUp(self):
        self.policy=AssessmentPolicy('fixture-v1','1'*64,'2'*64,'3'*64,80.0,10.0,30.0,220.0)
        self.prediction=Prediction(predicted_label='HEALTHY',confidence=80.0,model_version='fixture')

    def test_equal_thresholds_do_not_warn_and_do_not_relabel(self):
        result=assess(self.prediction,QualityMetrics(short_edge_px=224,sharpness_variance=10.0,mean_luminance=30.0),self.policy)
        self.assertEqual(result.status,'NO_WARNING')
        self.assertEqual(result.reason_codes,[])
        for luminance in (30.0,220.0):
            self.assertEqual(assess(self.prediction,QualityMetrics(short_edge_px=224,sharpness_variance=10.0,mean_luminance=luminance),self.policy).reason_codes,[])

    def test_below_thresholds_have_stable_reason_order(self):
        p=Prediction(predicted_label='HEALTHY',confidence=79.99,model_version='fixture')
        q=QualityMetrics(short_edge_px=223,sharpness_variance=0.0,mean_luminance=0.0)
        self.assertEqual(assess(p,q,self.policy).reason_codes,['LOW_CONFIDENCE','LOW_RESOLUTION','BLUR_SUSPECTED','UNDEREXPOSURE_SUSPECTED'])
        self.assertEqual(p.predicted_label,'HEALTHY')
        self.assertEqual(assess(self.prediction,QualityMetrics(short_edge_px=224,sharpness_variance=10.0,mean_luminance=255.0),self.policy).reason_codes,['OVEREXPOSURE_SUSPECTED'])

    def test_absent_or_unusable_policy_never_claims_no_warning(self):
        self.assertEqual(assess(self.prediction,None,None).reason_codes,['POLICY_UNAVAILABLE'])
        self.assertEqual(assess(self.prediction,None,self.policy).reason_codes,['POLICY_UNAVAILABLE'])
        with tempfile.TemporaryDirectory() as directory:
            path=Path(directory)/'policy.json'
            self.assertIsNone(load_policy(path,model_sha256='1'*64,metadata_sha256='2'*64))
            value={'schema_version':1,'algorithm_version':'uc10-assessment-v1','policy_version':'fixture-v1',
                   'model_version':'fixture','model_sha256':'1'*64,'metadata_sha256':'2'*64,'manifest_sha256':'3'*64,
                   'confidence_warning_threshold':80.0,'sharpness_min':10.0,'luminance_min':30.0,'luminance_max':220.0}
            path.write_text(json.dumps(value))
            self.assertIsNotNone(load_policy(path,model_sha256='1'*64,metadata_sha256='2'*64))
            self.assertIsNone(load_policy(path,model_sha256='4'*64,metadata_sha256='2'*64))
            for bad in (float('nan'),True,-1,101):
                path.write_text(json.dumps(dict(value,confidence_warning_threshold=bad)))
                self.assertIsNone(load_policy(path,model_sha256='1'*64,metadata_sha256='2'*64))
            path.write_text('{}')
            self.assertIsNone(load_policy(path,model_sha256='1'*64,metadata_sha256='2'*64))


if __name__ == '__main__': unittest.main()
