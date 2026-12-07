import unittest
import numpy as np
from PIL import Image
from vision_service.image_quality import measure_quality
from vision_service.onnx_backend import OnnxInferenceBackend
from test_onnx_backend_safety import FakeSession, metadata


class ImageQualityTest(unittest.TestCase):
    def test_flat_black_and_white_have_no_artificial_edges(self):
        for color in (0, 255):
            with Image.new('RGB', (224, 224), (color, color, color)) as crop:
                metrics = measure_quality(crop, 223)
            self.assertEqual(metrics.sharpness_variance, 0)
            self.assertEqual(metrics.mean_luminance, color)
            self.assertEqual(metrics.short_edge_px, 223)

    def test_laplacian_uses_float_not_uint8_overflow(self):
        pixels = np.zeros((224, 224), dtype=np.uint8)
        pixels[1::2, ::2] = 255
        pixels[::2, 1::2] = 255
        with Image.fromarray(pixels).convert('RGB') as crop:
            self.assertEqual(measure_quality(crop, 224).sharpness_variance, 1040400)

    def test_preprocessing_retains_previous_tensor_on_odd_dimensions(self):
        backend = OnnxInferenceBackend(FakeSession(), metadata())
        for w, h in ((301, 401), (401, 301), (225, 225)):
            pixels = np.random.default_rng(42).integers(0, 256, size=(h,w,3),dtype=np.uint8)
            with Image.fromarray(pixels) as image:
                nw, nh = (256,int(256*h/w)) if w<h else (int(256*w/h),256)
                left,top = round((nw-224)/2),round((nh-224)/2)
                with image.resize((nw,nh),Image.Resampling.BILINEAR) as resized:
                    with resized.crop((left,top,left+224,top+224)) as old_crop:
                        old=np.asarray(old_crop,dtype=np.float32)/255
                expected=((old-np.array([.485,.456,.406],dtype=np.float32))/np.array([.229,.224,.225],dtype=np.float32)).transpose(2,0,1)[None]
                np.testing.assert_array_equal(backend.preprocess(image),expected)
                raw=backend.predict(image)
                self.assertEqual(raw['quality_metrics']['short_edge_px'],min(w,h))


if __name__ == '__main__': unittest.main()
