"""Regression fixtures for TorchVision's floor resize and round center crop."""
import unittest
import numpy as np
from PIL import Image
from vision_service.onnx_backend import create_default_backend


class PreprocessingParityTest(unittest.TestCase):
    def test_odd_dimensions_match_training_crop_for_both_orientations(self):
        backend = create_default_backend()
        self.assertIsNotNone(backend)
        try:
            # Literal expected geometries from TorchVision Resize(256), CenterCrop(224).
            for width, height, resized_size, box in (
                (320, 499, (256, 399), (16, 88, 240, 312)),
                (499, 320, (399, 256), (88, 16, 312, 240)),
                (300, 400, (256, 341), (16, 58, 240, 282)),
                (320, 501, (256, 400), (16, 88, 240, 312)),
                (501, 320, (400, 256), (88, 16, 312, 240)),
            ):
                with self.subTest(size=(width, height)):
                    x, y = np.meshgrid(np.arange(width), np.arange(height))
                    pixels = np.stack((x % 256, y % 256, (x+y) % 256), axis=-1).astype('uint8')
                    with Image.fromarray(pixels) as image:
                        resized = image.resize(resized_size, Image.Resampling.BILINEAR)
                        cropped = resized.crop(box)
                        expected = np.asarray(cropped, dtype='float32') / 255.0
                        expected = ((expected - np.array([.485, .456, .406], dtype='float32'))
                                    / np.array([.229, .224, .225], dtype='float32'))
                        np.testing.assert_array_equal(backend.preprocess(image), expected.transpose(2, 0, 1)[None])
                        resized.close()
                        cropped.close()
        finally:
            backend.close()
