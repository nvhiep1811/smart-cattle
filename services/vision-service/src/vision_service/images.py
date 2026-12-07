"""Image decoding only; model-specific resize/normalization is not guessed."""

import io

from PIL import Image, ImageOps, UnidentifiedImageError

from .errors import VisionError


def decode_image(contents: bytes, content_type: str | None, *, max_pixels: int = 20_000_000) -> Image.Image:
    if not contents:
        raise VisionError(400, 'INVALID_IMAGE', 'Image must not be empty.')
    formats = {'image/jpeg': 'JPEG', 'image/png': 'PNG'}
    expected = formats.get((content_type or '').lower().strip())
    if expected is None:
        raise VisionError(415, 'UNSUPPORTED_IMAGE', 'Only JPEG and PNG images are supported.')
    try:
        with Image.open(io.BytesIO(contents)) as source:
            if source.format != expected:
                raise VisionError(415, 'UNSUPPORTED_IMAGE', 'Image format does not match its media type.')
            if source.width * source.height > max_pixels:
                raise VisionError(413, 'IMAGE_TOO_LARGE', 'Image exceeds the pixel limit.')
            if getattr(source, 'n_frames', 1) != 1:
                raise VisionError(400, 'INVALID_IMAGE', 'Multi-frame images are not supported.')
            if 'A' in source.getbands() or 'transparency' in source.info:
                raise VisionError(400, 'INVALID_IMAGE', 'Transparent images are not supported.')
            source.verify()
        with Image.open(io.BytesIO(contents)) as source:
            source.load()
            with ImageOps.exif_transpose(source) as oriented:
                result = oriented.convert('RGB')
                result.info.clear()
                return result
    except Image.DecompressionBombError as exc:
        raise VisionError(413, 'IMAGE_TOO_LARGE', 'Image exceeds the decoder safety limit.') from exc
    except (UnidentifiedImageError, OSError, ValueError, SyntaxError) as exc:
        raise VisionError(400, 'INVALID_IMAGE', 'Image cannot be decoded.') from exc
