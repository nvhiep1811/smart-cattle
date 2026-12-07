import importlib
import unittest

from vision_service.schemas import Prediction, Assessment, InputAssessment, QualityMetrics

try:
    module = importlib.import_module('vision_service.screening_guidance')
except ModuleNotFoundError as exc:
    if exc.name != 'vision_service.screening_guidance':
        raise
    module = None


class GuidanceTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(module, 'Screening guidance not implemented')

    def build(self, label, reasons, checked=True):
        unavailable = 'POLICY_UNAVAILABLE' in reasons
        assessment = Assessment(status='NEEDS_REVIEW' if reasons else 'NO_WARNING', reason_codes=reasons,
            policy_version=None if unavailable else 'fixture-v1',
            confidence_warning_threshold=None if unavailable else 80.,
            quality_metrics=None if unavailable else QualityMetrics(short_edge_px=224, sharpness_variance=10., mean_luminance=128.))
        return module.build_screening_guidance(Prediction(predicted_label=label, confidence=99., model_version='fixture'),
            assessment, InputAssessment(status='ACCEPTED' if checked else 'NOT_CHECKED',
                gateModelVersion='gate-v1' if checked else None, gatePolicyVersion='gate-v1' if checked else None))

    def test_union_all_actions_without_duplicate_veterinary_recommendation(self):
        result = self.build('LSD', ['LOW_CONFIDENCE', 'BLUR_SUSPECTED'], checked=False).model_dump()
        self.assertEqual(result, dict(policyVersion='screening-guidance-v1',
            reasonCodes=['INPUT_SCOPE_NOT_VERIFIED', 'IMAGE_QUALITY_REVIEW', 'RESULT_REQUIRES_REVIEW', 'SUSPECTED_LSD'],
            recommendedActions=['PROVIDE_CONTEXT_PHOTO', 'RETAKE_CLEAR_CLOSEUP', 'CONSULT_VETERINARIAN']))

    def test_healthy_is_not_a_guarantee_and_no_warning_is_not_forced_vet(self):
        result = self.build('HEALTHY', []).model_dump()
        self.assertEqual(result['reasonCodes'], ['OTHER_DISEASES_NOT_EXCLUDED'])
        self.assertEqual(result['recommendedActions'], [])
        self.assertNotIn('skinRegionVerified', result)

    def test_every_warning_mapping_and_missing_policy(self):
        for reason in ('BLUR_SUSPECTED', 'UNDEREXPOSURE_SUSPECTED', 'OVEREXPOSURE_SUSPECTED'):
            self.assertEqual(self.build('HEALTHY', [reason]).recommendedActions, ['RETAKE_CLEAR_CLOSEUP'])
        for reason in ('LOW_CONFIDENCE', 'POLICY_UNAVAILABLE'):
            self.assertEqual(self.build('HEALTHY', [reason]).recommendedActions, ['CONSULT_VETERINARIAN'])

    def test_schema_rejects_duplicates_wrong_order_version_and_unknown_keys(self):
        from vision_service.schemas import ScreeningGuidance
        valid = self.build('LSD', []).model_dump()
        for change in (dict(policyVersion='future-v2'), dict(reasonCodes=['LSD']),
                       dict(reasonCodes=['SUSPECTED_LSD', 'SUSPECTED_LSD']),
                       dict(recommendedActions=['CONSULT_VETERINARIAN', 'RETAKE_CLEAR_CLOSEUP']),
                       dict(extra=True), dict(policyVersion=None)):
            with self.assertRaises(ValueError):
                ScreeningGuidance.model_validate(dict(valid, **change))


if __name__ == '__main__':
    unittest.main()
