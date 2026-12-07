import importlib
import io
import csv
import hashlib
import json
import tempfile
import sys
import unittest
from pathlib import Path

import numpy as np
from PIL import Image
from vision_service.images import decode_image
from vision_service.onnx_backend import OnnxInferenceBackend

sys.path.insert(0, str(Path(__file__).parents[1]))
try:
    audit = importlib.import_module('vision_crop_audit')
except ModuleNotFoundError as exc:
    if exc.name != 'vision_crop_audit':
        raise
    audit = None


class CropAuditTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(audit, 'Offline crop audit tooling is not implemented')

    def test_crop_parity_including_exif_and_odd_dimensions(self):
        backend = object.__new__(OnnxInferenceBackend)
        backend.resize_size, backend.crop_size, backend.max_resize_pixels = 256, 224, 20_000_000
        for size, orientation in (((301, 119), 1), ((119, 301), 6), ((257, 259), 8)):
            with Image.fromarray(np.random.default_rng(7).integers(0, 256, (size[1], size[0], 3), dtype=np.uint8)) as source:
                exif = source.getexif(); exif[274] = orientation
                buffer = io.BytesIO(); source.save(buffer, format='JPEG', exif=exif)
                with decode_image(buffer.getvalue(), 'image/jpeg') as image:
                    result = audit.audit_crop(image, resize_size=256, crop_size=224, max_resize_pixels=20_000_000, boxes=[])
                    with backend.preprocess_crop(image) as expected, result['crop'] as actual:
                        self.assertEqual(actual.tobytes(), expected.tobytes())
                        self.assertEqual(result['oriented_size'], list(image.size))

    def test_retained_area_is_geometry_not_a_disease_claim(self):
        with Image.new('RGB', (400, 200)) as image:
            result = audit.audit_crop(image, resize_size=200, crop_size=200, max_resize_pixels=20_000_000,
                boxes=[dict(kind='skin_region', box=[0., 0., 200., 200.])])
            self.assertEqual(result['boxes'][0]['retained_area_ratio'], .5)
            self.assertEqual(result['crop_origin'], [100, 0])
            self.assertNotIn('skinRegionVerified', result)
            result['crop'].close()

    def test_guard_and_box_validation_precede_resize(self):
        from vision_service.errors import VisionError
        with Image.new('RGB', (1, 1000)) as image:
            with self.assertRaises(VisionError):
                audit.audit_crop(image, resize_size=256, crop_size=224, max_resize_pixels=100_000, boxes=[])
        with Image.new('RGB', (200, 200)) as image:
            for box in ([-1, 0, 20, 20], [0, 0, 201, 20], [20, 0, 0, 20], [0, 0, float('nan'), 20]):
                with self.assertRaises(ValueError):
                    audit.audit_crop(image, resize_size=256, crop_size=224, max_resize_pixels=20_000_000,
                                    boxes=[dict(kind='skin_region', box=box)])

    def test_cli_audits_without_overwriting_sources_and_requires_real_inventory(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory); source=root/'image.png'
            with Image.new('RGB',(300,200)) as image: image.save(source)
            original=source.read_bytes(); sha=hashlib.sha256(original).hexdigest()
            manifest=root/'manifest.csv'
            with manifest.open('w',newline='') as stream:
                writer=csv.DictWriter(stream,fieldnames=['image_id','relative_path','sha256'])
                writer.writeheader();writer.writerow(dict(image_id='1',relative_path=source.name,sha256=sha))
            annotation=root/'annotations.json'
            annotation.write_text(json.dumps([dict(image_id='1',sha256=sha,coordinate_space='EXIF_ORIENTED_PIXELS',
                status='UNKNOWN',reviewer='fixture',source_reference='fixture',license_reference='fixture',
                approval_reference='fixture',boxes=[])]))
            metadata=root/'model.json'
            metadata.write_text(json.dumps(dict(input=dict(resize=256,crop=224,interpolation='PIL_BILINEAR',exif_transpose=True))))
            result=audit.run(manifest,annotation,metadata,root,root/'report')
            self.assertEqual(result['items'][0]['boxes'],[])
            self.assertEqual(source.read_bytes(),original)
            with Image.open(root/'report/crop-000000.png') as crop: self.assertEqual(crop.size,(224,224))
            with self.assertRaises(FileExistsError): audit.run(manifest,annotation,metadata,root,root/'report')
            manifest.write_text('image_id,relative_path,sha256\n'); annotation.write_text('[]')
            with self.assertRaises(ValueError): audit.run(manifest,annotation,metadata,root,root/'empty')
            self.assertFalse((root/'empty').exists())


if __name__ == '__main__':
    unittest.main()
