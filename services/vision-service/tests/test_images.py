import io
import unittest

from PIL import Image

from vision_service.errors import VisionError
from vision_service.images import decode_image


def image_bytes(fmt='PNG', mode='RGB', size=(16, 12), **options):
    with Image.new(mode, size) as image:
        output = io.BytesIO()
        image.save(output, format=fmt, **options)
        return output.getvalue()


class ImageValidationTest(unittest.TestCase):
    def assert_rejected(self, content, mime, status, **limits):
        with self.assertRaises(VisionError) as failure:
            decode_image(content, mime, **limits)
        self.assertEqual(failure.exception.status, status)

    def test_jpeg_and_png_decode_to_rgb_without_metadata(self):
        for fmt, mime in [('JPEG', 'image/jpeg'), ('PNG', 'image/png')]:
            with self.subTest(fmt=fmt), decode_image(image_bytes(fmt), mime) as result:
                self.assertEqual(result.mode, 'RGB')
                self.assertEqual(result.size, (16, 12))
                self.assertEqual(result.info, {})

    def test_empty_and_corrupt_images_are_rejected(self):
        for content in [b'', b'not an image', image_bytes()[:30]]:
            with self.subTest(content=content[:8]):
                self.assert_rejected(content, 'image/png', 400)

    def test_mime_mismatch_and_unsupported_format_are_rejected(self):
        self.assert_rejected(image_bytes(), 'image/jpeg', 415)
        self.assert_rejected(image_bytes('GIF'), 'image/gif', 415)
        self.assert_rejected(image_bytes(), None, 415)

    def test_pixel_limit_is_inclusive(self):
        self.assert_rejected(image_bytes(size=(11, 10)), 'image/png', 413, max_pixels=100)
        with decode_image(image_bytes(size=(10, 10)), 'image/png', max_pixels=100) as result:
            self.assertEqual(result.size, (10, 10))

    def test_alpha_and_palette_transparency_are_rejected(self):
        self.assert_rejected(image_bytes(mode='RGBA'), 'image/png', 400)
        self.assert_rejected(image_bytes(mode='P', transparency=0), 'image/png', 400)

    def test_animated_png_is_rejected(self):
        with Image.new('RGB', (8, 8), 'red') as first, Image.new('RGB', (8, 8), 'blue') as second:
            output = io.BytesIO()
            first.save(output, format='PNG', save_all=True, append_images=[second], duration=100)
            self.assert_rejected(output.getvalue(), 'image/png', 400)

    def test_exif_orientation_is_applied_without_guessing_model_resize(self):
        exif = Image.Exif()
        exif[274] = 6
        with decode_image(image_bytes('JPEG', size=(9, 5), exif=exif), 'image/jpeg') as result:
            self.assertEqual(result.size, (5, 9))
            self.assertEqual(result.info, {})
