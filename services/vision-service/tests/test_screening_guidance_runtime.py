import io
import unittest

from PIL import Image
from vision_service.inference import InferenceRuntime
from vision_service.errors import VisionError
from vision_service.scope_gate import ScopeGatePolicy


class Backend:
    def __init__(self):
        self.calls = 0

    def predict(self, image):
        self.calls += 1
        return dict(predicted_label='HEALTHY', confidence=91., model_version='fixture')


class Gate:
    policy = ScopeGatePolicy(.2, .8, 'gate-v1', 'policy-v1')
    model_version, policy_version = 'gate-v1', 'policy-v1'

    def __init__(self, score):
        self.score = score

    def predict(self, image):
        return self.score


class GuidanceRuntimeTest(unittest.TestCase):
    def image(self):
        buffer = io.BytesIO()
        with Image.new('RGB', (224, 224)) as source:
            source.save(buffer, format='PNG')
        return buffer.getvalue()

    def test_fresh_success_emits_guidance_and_preserves_score(self):
        runtime = InferenceRuntime(lambda: None)
        runtime.backend = Backend()
        result = runtime.predict(self.image(), 'image/png', 20_000_000).model_dump()['data']
        self.assertIn('screeningGuidance', result)
        self.assertEqual(result['confidence'], 91.)
        self.assertEqual(result['screeningGuidance'], dict(policyVersion='screening-guidance-v1',
            reasonCodes=['INPUT_SCOPE_NOT_VERIFIED', 'RESULT_REQUIRES_REVIEW', 'OTHER_DISEASES_NOT_EXCLUDED'],
            recommendedActions=['PROVIDE_CONTEXT_PHOTO', 'CONSULT_VETERINARIAN']))

    def test_both_scope_rejections_never_reach_disease_or_success_guidance(self):
        runtime = InferenceRuntime(lambda: None, input_gate_mode='ENFORCE')
        runtime.backend = Backend()
        for score, code in ((.1, 'IMAGE_OUT_OF_SCOPE'), (.5, 'IMAGE_SCOPE_UNCERTAIN')):
            runtime.gate = Gate(score)
            with self.assertRaises(VisionError) as caught:
                runtime.predict(self.image(), 'image/png', 20_000_000)
            self.assertEqual(caught.exception.code, code)
            self.assertEqual(runtime.backend.calls, 0)


if __name__ == '__main__':
    unittest.main()
