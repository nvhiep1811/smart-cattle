"""Exercise the installed lean runtime, not a source-text dependency assertion."""

from importlib import metadata
import unittest

from PIL import Image
from vision_service.image_quality import measure_quality
from vision_service.onnx_backend import create_default_backend


class LeanRuntimeTest(unittest.TestCase):
    def test_installed_service_does_not_require_unused_storage_or_opencv(self):
        requirements = metadata.requires('vision-service') or []
        names = {item.split('>=')[0].split(';')[0].strip().lower() for item in requirements}
        self.assertNotIn('boto3', names)
        self.assertNotIn('opencv-python', names)
        self.assertNotIn('opencv-python-headless', names)
        self.assertNotIn('watchfiles', names)

    def test_packaged_onnx_and_numpy_pillow_quality_work_without_opencv(self):
        backend = create_default_backend()
        self.assertIsNotNone(backend, 'Packaged ONNX model must be loadable')
        try:
            with Image.new('RGB', (224, 224), color=(120, 120, 120)) as image:
                quality = measure_quality(image, 224)
                self.assertEqual(quality.short_edge_px, 224)
                self.assertEqual(quality.sharpness_variance, 0.0)
                self.assertAlmostEqual(quality.mean_luminance, 120.0)
                prediction = backend.predict(image)
                self.assertIn(prediction['predicted_label'], ('LSD', 'HEALTHY'))
        finally:
            backend.close()


if __name__ == '__main__':
    unittest.main()
