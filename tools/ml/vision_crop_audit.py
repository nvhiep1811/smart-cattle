"""Offline audit of the classifier's exact crop; no localisation inference."""
import argparse
import json
import math
from pathlib import Path

from PIL import Image
from vision_service.errors import VisionError
from vision_service.images import decode_image
from vision_service.onnx_backend import OnnxInferenceBackend
from cattle_pipeline import file_digest
from vision_calibration import _read_csv


def audit_crop(image: Image.Image, *, resize_size: int, crop_size: int,
               max_resize_pixels: int, boxes: list[dict]) -> dict:
    """Input is already EXIF-oriented RGB, matching decode_image at the runtime boundary."""
    for value in (resize_size, crop_size, max_resize_pixels):
        if type(value) is not int or value < 1:
            raise ValueError('Invalid crop geometry')
    if crop_size > resize_size:
        raise ValueError('Crop exceeds resize short edge')
    w, h = image.size
    rw, rh = (resize_size, int(resize_size * h / w)) if w < h else (int(resize_size * w / h), resize_size)
    if rw * rh > max_resize_pixels:
        raise VisionError(413, 'IMAGE_TOO_LARGE', 'Image exceeds the preprocessing pixel limit.')
    left, top = int(round((rw - crop_size) / 2.)), int(round((rh - crop_size) / 2.))
    audited = []
    for annotation in boxes:
        if annotation.get('kind') not in {'skin_region', 'suspected_abnormality'}:
            raise ValueError('Invalid annotation kind')
        box = annotation.get('box')
        if not isinstance(box, list) or len(box) != 4 or any(type(v) not in (int, float) or not math.isfinite(v) for v in box):
            raise ValueError('Invalid box coordinates')
        x1, y1, x2, y2 = box
        if not (0 <= x1 < x2 <= w and 0 <= y1 < y2 <= h):
            raise ValueError('Box outside oriented source image')
        scaled = [x1 * rw / w, y1 * rh / h, x2 * rw / w, y2 * rh / h]
        intersection = [max(left, scaled[0]), max(top, scaled[1]), min(left + crop_size, scaled[2]), min(top + crop_size, scaled[3])]
        area = max(0., intersection[2] - intersection[0]) * max(0., intersection[3] - intersection[1])
        ratio = area / ((scaled[2] - scaled[0]) * (scaled[3] - scaled[1]))
        audited.append(dict(kind=annotation['kind'], original_box=box, resized_box=scaled,
            crop_box=[intersection[0] - left, intersection[1] - top, intersection[2] - left, intersection[3] - top] if area else None,
            retained_area_ratio=ratio))
    # Invoke production crop implementation rather than a second drifting transform.
    backend = object.__new__(OnnxInferenceBackend)
    backend.resize_size, backend.crop_size, backend.max_resize_pixels = resize_size, crop_size, max_resize_pixels
    return dict(oriented_size=[w, h], resized_size=[rw, rh], crop_origin=[left, top], boxes=audited,
                crop=backend.preprocess_crop(image), conclusion='GEOMETRY_ONLY_NOT_LESION_CONFIRMATION')


def run(manifest, annotations, metadata, root, output_dir):
    root = Path(root).resolve(strict=True)
    meta = json.loads(Path(metadata).read_text(encoding='utf-8'))
    settings = meta['input']
    if settings.get('interpolation') != 'PIL_BILINEAR' or settings.get('exif_transpose') is not True:
        raise ValueError('Unsupported preprocessing metadata')
    reviews = json.loads(Path(annotations).read_text(encoding='utf-8'))
    if not isinstance(reviews, list):
        raise ValueError('Annotations must be an array')
    by_id = {r['image_id']: r for r in reviews}
    rows = _read_csv(manifest)
    if not rows:
        raise ValueError('DATA_PENDING: crop inventory is empty')
    if len(by_id) != len(reviews) or len({r['image_id'] for r in rows}) != len(rows) or set(by_id) != {r['image_id'] for r in rows}:
        raise ValueError('Annotation/manifest identity mismatch')
    # Validate all metadata/paths before creating the new report directory.
    sources = []
    for row in rows:
        path = (root / row['relative_path']).resolve(strict=True)
        review = by_id[row['image_id']]
        if not path.is_relative_to(root) or file_digest(path) != row['sha256'] or review.get('sha256') != row['sha256']:
            raise ValueError('Source image hash/path mismatch')
        if review.get('coordinate_space') != 'EXIF_ORIENTED_PIXELS' or review.get('status') not in {'REVIEWED', 'UNKNOWN', 'OCCLUDED', 'UNCERTAIN'}:
            raise ValueError('Missing annotation coordinate space/status')
        if not all(review.get(key) for key in ('reviewer', 'source_reference', 'license_reference', 'approval_reference')):
            raise ValueError('Missing annotation evidence')
        if review['status'] != 'REVIEWED' and review.get('boxes'):
            raise ValueError('Uncertain annotations cannot invent boxes')
        sources.append((row, path, review))
    output = Path(output_dir)
    output.mkdir(parents=True, exist_ok=False)
    report = []
    for index, (row, path, review) in enumerate(sources):
        mime = 'image/png' if path.suffix.lower() == '.png' else 'image/jpeg'
        with decode_image(path.read_bytes(), mime) as image:
            result = audit_crop(image, resize_size=settings['resize'], crop_size=settings['crop'],
                                max_resize_pixels=20_000_000, boxes=review.get('boxes', []))
            crop = result.pop('crop')
            with crop:
                crop.save(output / f'crop-{index:06d}.png')
            report.append(dict(image_id=row['image_id'], sha256=row['sha256'], annotation=review,
                original_relative_path=row['relative_path'], crop_file=f'crop-{index:06d}.png', **result))
    result = dict(status='OFFLINE_GEOMETRY_AUDIT', metadata_sha256=file_digest(metadata),
        manifest_sha256=file_digest(manifest), annotations_sha256=file_digest(annotations),
        grad_cam='NOT_PERFORMED', items=report)
    (output / 'crop-audit.json').write_text(json.dumps(result, indent=2, allow_nan=False), encoding='utf-8')
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for option in ('manifest', 'annotations', 'metadata', 'root', 'output-dir'):
        parser.add_argument('--' + option, required=True)
    args = parser.parse_args()
    try:
        run(args.manifest, args.annotations, args.metadata, args.root, args.output_dir)
    except (ValueError, OSError, KeyError, VisionError) as error:
        parser.exit(2, f'Crop audit not completed: {error}\n')


if __name__ == '__main__':
    main()
