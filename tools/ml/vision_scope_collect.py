"""Opt-in public subset collection: review-only, never training/rights approval.

No network on import. Reuses existing audit/group/gallery helpers; dataset bytes,
attribution and public license evidence belong in a separate, ignored local root.
"""
import argparse
import csv
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import hashlib
from html.parser import HTMLParser
import io
import json
import os
from pathlib import Path, PurePosixPath
import re
import stat
import tempfile
import time
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
import zipfile

import numpy as np
from PIL import Image, ImageOps, ImageStat

from cattle_pipeline import contact_sheets, file_digest, group_images, read_csv, write_csv, write_json
from vision_scope_dataset import review_candidates

HOSTS = {'zenodo.org', 'storage.googleapis.com', 'www.flickr.com',
         'open-images-dataset.s3.amazonaws.com', 'open-images-dataset.s3.us-east-1.amazonaws.com'}
SIDEVIEW = 'https://zenodo.org/api/records/21605650'
OI = 'https://storage.googleapis.com/openimages/'
OPENIMAGES_VALIDATION_IMAGES_URL = (
    OI + '2018_04/validation/validation-images-with-rotation.csv')
OPENIMAGES_VALIDATION_LABELS_URL = (
    OI + 'v7/oidv7-val-annotations-human-imagelabels.csv')
OPENIMAGES_CLASS_NAMES_URL = OI + 'v7/oidv7-class-descriptions.csv'
NEGATIVE_CLASSES = ('Dog', 'Cat', 'Pig', 'Horse', 'Sheep', 'Goat', 'Human hand',
                    'Human face', 'Person', 'Tree', 'Flower', 'Car')
CC_BY_2 = 'https://creativecommons.org/licenses/by/2.0/'


def check_public_url(url):
    parsed = urlsplit(url)
    if (parsed.scheme != 'https' or parsed.hostname not in HOSTS or parsed.username
            or parsed.password or parsed.port not in (None, 443)):
        raise ValueError('URL is outside the approved public-source allowlist')


class PublicRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        check_public_url(newurl)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def open_public(url, headers=None, *, timeout=25):
    check_public_url(url)
    return build_opener(PublicRedirect()).open(
        Request(url, headers={'User-Agent': 'SmartCattle-public-dataset-review/1.0', **(headers or {})}), timeout=timeout)


def read_bounded(response, *, max_bytes, deadline):
    # read1 performs one buffered/socket read, unlike read(n), which can wait for
    # all n bytes while a server drips data. Each network operation also has a
    # <=25-second timeout; this is a cooperative deadline, not a hard wall clock.
    chunks, count = [], 0
    while True:
        if time.monotonic() >= deadline:
            raise ValueError('Public response exceeded its time budget')
        chunk = response.read1(min(65536, max_bytes + 1 - count))
        if not chunk:
            return b''.join(chunks)
        count += len(chunk)
        if count > max_bytes:
            raise ValueError('Public response exceeded its byte budget')
        chunks.append(chunk)


class PublicRangeFile:
    """Seekable public ZIP reader with a byte budget; no whole-archive claim."""
    def __init__(self, url, size, *, fetch=None, block_size=65536,
                 max_download_bytes=100_000_000):
        check_public_url(url)
        self.url, self.size, self.position = url, size, 0
        self.fetch, self.block_size, self.budget = fetch, block_size, max_download_bytes
        self.downloaded, self.cache_start, self.cache = 0, 0, b''
        self.started = time.monotonic()

    def seek(self, offset, whence=0):
        position = offset if whence == 0 else self.position + offset if whence == 1 else self.size + offset
        if whence not in (0, 1, 2) or not 0 <= position <= self.size:
            raise ValueError('Invalid remote ZIP seek')
        self.position = position
        return position

    def tell(self):
        return self.position

    def seekable(self):
        return True

    def read(self, amount=-1):
        amount = self.size - self.position if amount < 0 else min(amount, self.size - self.position)
        if amount > 15_000_000:
            raise ValueError('Remote ZIP read exceeds member budget')
        if not amount:
            return b''
        if not (self.cache_start <= self.position and
                self.position + amount <= self.cache_start + len(self.cache)):
            end = min(self.size - 1, self.position + max(amount, self.block_size) - 1)
            expected = end - self.position + 1
            if self.downloaded + expected > self.budget or time.monotonic() - self.started > 600:
                raise ValueError('Remote snapshot subset reached its byte/time budget')
            if self.fetch:
                data = self.fetch(self.position, end)
            else:
                deadline = self.started + 600
                with open_public(self.url, {'Range': f'bytes={self.position}-{end}'},
                                 timeout=min(25, max(0.001, deadline - time.monotonic()))) as response:
                    if response.status != 206:
                        raise ValueError('Publisher does not support bounded ZIP ranges')
                    if response.headers.get('Content-Range') != f'bytes {self.position}-{end}/{self.size}':
                        raise ValueError('Publisher returned a different ZIP range')
                    data = read_bounded(response, max_bytes=expected, deadline=deadline)
            if len(data) != expected:
                raise ValueError('Remote ZIP range length differs from request')
            self.cache_start, self.cache = self.position, data
            self.downloaded += len(data)
        start = self.position - self.cache_start
        self.position += amount
        return self.cache[start:start + amount]


def store_stream(stream, destination, *, max_bytes):
    destination = Path(destination)
    if destination.exists():
        raise FileExistsError(destination)
    destination.parent.mkdir(parents=True, exist_ok=True)
    handle, temporary = tempfile.mkstemp(prefix='.collect-', dir=destination.parent)
    count = 0
    try:
        with os.fdopen(handle, 'wb') as output:
            while chunk := stream.read(1024 * 1024):
                count += len(chunk)
                if count > max_bytes:
                    raise ValueError('Download exceeds its declared byte budget')
                output.write(chunk)
        # Windows rename is no-replace and works when hardlinks are unavailable.
        # POSIX rename replaces existing files, so retain link there. Never use
        # os.replace or an exists-check followed by copying: both can lose a race.
        if os.name == 'nt':
            os.rename(temporary, destination)
        else:
            os.link(temporary, destination)
        return count
    finally:
        Path(temporary).unlink(missing_ok=True)


def download_public(url, path, max_bytes):
    deadline = time.monotonic() + 300
    with open_public(url) as response:
        payload = read_bounded(response, max_bytes=max_bytes, deadline=deadline)
        count = store_stream(io.BytesIO(payload), path, max_bytes=max_bytes)
    print(f'Downloaded {Path(path).name}: {count} bytes', flush=True)
    return count


def check_sideview_record(record):
    if record.get('metadata', {}).get('license', {}).get('id') != 'cc-by-4.0':
        raise ValueError('SideView primary license is not verified CC BY 4.0')


def extract_snapshots(archive, root):
    root = Path(root)
    with zipfile.ZipFile(archive) as source:
        selected = []
        for item in source.infolist():
            if not item.filename.startswith('snapshots/images/') or item.is_dir():
                continue
            name = PurePosixPath(item.filename)
            if ('..' in name.parts or '\\' in item.filename or ':' in item.filename
                    or stat.S_ISLNK(item.external_attr >> 16) or item.file_size > 15_000_000):
                raise ValueError('Unsafe archive member')
            if name.suffix.lower() in {'.jpg', '.jpeg'}:
                selected.append((item, name))
        if not selected or len(selected) > 1000 or sum(i.file_size for i, _ in selected) > 500_000_000:
            raise ValueError('Snapshot archive exceeds the subset budget or is empty')
        if root.exists():
            raise FileExistsError(root)
        root.mkdir(parents=True)
        paths = []
        for item, name in selected:
            target = root / name.relative_to('snapshots/images')
            with source.open(item) as stream:
                store_stream(stream, target, max_bytes=15_000_000)
            paths.append(target)
        return paths


class PageLinks(HTMLParser):
    def __init__(self):
        super().__init__()
        self.links = []

    def handle_starttag(self, tag, attrs):
        if tag in {'a', 'link'}:
            self.links.append(dict(attrs))


def check_flickr_license(html, landing, license_url):
    if urlsplit(landing).hostname != 'www.flickr.com':
        raise ValueError('Original photo license must be verified on Flickr')
    parser = PageLinks()
    parser.feed(html)
    match = re.search(r'/photos/[^/]+/(\d+)', urlsplit(landing).path)
    if not match:
        raise ValueError('Missing original photo identity')
    canonical = any('canonical' in link.get('rel', '').split()
                    and urlsplit(link.get('href', '')).hostname == 'www.flickr.com'
                    and re.search(r'/photos/[^/]+/' + match[1] + r'/?$',
                                  urlsplit(link.get('href', '')).path) for link in parser.links)
    licensed = any('license' in link.get('rel', '').split()
                   and re.fullmatch(re.escape(license_url) + r'(?:deed(?:\.[a-z]+)?)?',
                                    link.get('href', '').replace('http://', 'https://'))
                   for link in parser.links)
    if not canonical or not licensed:
        raise ValueError('Original photo page does not confirm the listed license')


def select_openimages(metadata, labels, classes, per_class):
    cattle = {row['ImageID'] for row in labels
              if row['Confidence'] == '1' and classes.get(row['LabelName']) == 'Cattle'}
    candidates = {}
    for row in labels:
        label = classes.get(row['LabelName'])
        if row['Confidence'] == '1' and label in NEGATIVE_CLASSES and row['ImageID'] not in cattle:
            candidates.setdefault(row['ImageID'], set()).add(label)
    selected, counts, authors = [], Counter(), Counter()
    for row in sorted(metadata, key=lambda r: hashlib.sha256(r['ImageID'].encode()).hexdigest()):
        if row.get('License') != CC_BY_2 or row['ImageID'] not in candidates:
            continue
        author = row.get('AuthorProfileURL', '').strip()
        if not author or authors[author] >= 3:
            continue
        choices = [name for name in NEGATIVE_CLASSES
                   if name in candidates[row['ImageID']] and counts[name] < per_class]
        if choices:
            label = min(choices, key=lambda name: counts[name])
            selected.append({**row, 'source_label': label})
            counts[label] += 1
            authors[author] += 1
    return selected


def audit_photo(path, root, evidence):
    path, root = Path(path).resolve(strict=True), Path(root).resolve(strict=True)
    if not path.is_relative_to(root) or path.stat().st_size > 15_000_000:
        raise ValueError('Image escapes root or exceeds byte budget')
    with Image.open(path) as image:
        if image.width * image.height > 20_000_000 or getattr(image, 'n_frames', 1) != 1:
            raise ValueError('Image is oversized or animated')
        image.load()
        with ImageOps.exif_transpose(image) as oriented:
            with oriented.convert('RGB') as rgb:
                # Match the original Kaggle audit's DCT and full-image resize.
                # Hashing a preview or scipy's differently normalized DCT would
                # make the old/new near-duplicate comparison unreliable.
                cosines = np.cos(np.pi * np.arange(32)[:, None] *
                                 (2 * np.arange(32)[None, :] + 1) / 64)
                with rgb.convert('L').resize((32, 32), Image.Resampling.LANCZOS) as small:
                    coefficients = (cosines @ np.asarray(small, dtype=np.float64) @ cosines.T)[:8, :8]
                bits = coefficients > np.median(coefficients)
                phash = format(sum(int(bit) << (63 - index) for index, bit in enumerate(bits.flat)), '016x')
                rgb.thumbnail((512, 512))
                brightness = sum(ImageStat.Stat(rgb).mean) / 3
                width, height = oriented.size
    flags = []
    if min(width, height) < 224:
        flags.append('LOW_RESOLUTION_REVIEW')
    if brightness < 30:
        flags.append('DARK_REVIEW')
    if max(width, height) / min(width, height) > 8:
        flags.append('EXTREME_ASPECT_REVIEW')
    row = dict(evidence, relative_path=path.relative_to(root).as_posix(),
               sha256=file_digest(path), phash=phash, width=width, height=height,
               bytes=path.stat().st_size, flags='|'.join(flags))
    reviewed = review_candidates([row], 'EXTERNAL')[0]
    reviewed['source_disease_split'] = (
        evidence.get('source_disease_split') or evidence.get('split') or 'UNKNOWN')
    return reviewed


def attach_overlap(rows, known):
    near, external = [], []
    for index, row in enumerate(rows):
        matches = [previous['image_id'] for previous in known
                   if row['sha256'] == previous['sha256'] or
                   (previous.get('phash') and
                    (int(row['phash'], 16) ^ int(previous['phash'], 16)).bit_count() <= 4)]
        external.append(dict(row, known_overlap_ids=';'.join(sorted(matches)),
                             source_disease_split='UNKNOWN' if matches else row.get('source_disease_split', 'UNKNOWN'),
                             fresh_unseen='NO'))
        for previous in rows[:index]:
            if ((int(row['phash'], 16) ^ int(previous['phash'], 16)).bit_count() <= 4
                    or row['sha256'] == previous['sha256']):
                near.append((previous['image_id'], row['image_id']))
    return group_images(external, near), near


def contained_path(root, path):
    root, path = Path(root), Path(path)
    if not path.resolve().is_relative_to(root.resolve()):
        raise ValueError('Collection path escapes the selected root')
    return path


def save_collection_rows(path, records):
    if records:
        write_csv(path, records)
    else:
        with Path(path).open('x', encoding='utf-8', newline='') as stream:
            csv.writer(stream).writerow(['image_id', 'relative_path', 'source_label'])


def save_snapshot_receipt(output, records, failures, downloaded):
    write_json(output / 'range-receipt.json', dict(downloaded_bytes=downloaded,
        collected_snapshots=len(records), archive_full_checksum_verified=False,
        individual_image_checksums_verified=True, selection='SMALL_FILES_MAX_4_PER_ANIMAL_NOT_MODEL_SCORES'))
    save_collection_rows(output / 'source-images.csv', records)
    if failures:
        write_csv(output / 'snapshot-failures.csv', failures)


def collect(output, per_class, *, resume=False):
    output = Path(output)
    if resume:
        # Explicit recovery only for an interrupted collection, never an existing review.
        for name in ('source-images.csv', 'source-images-with-openimages.csv', 'collection-receipt.json',
                     'review-inventory.csv', 'audit-receipt.json', 'contact-sheets',
                     'range-receipt.json', 'collection-failures.csv', 'snapshot-failures.csv', 'decode-failures.csv'):
            if (output / name).exists():
                raise FileExistsError(output / name)
    else:
        output.mkdir(parents=True, exist_ok=False)
    if output.is_symlink() or output.is_junction():
        raise ValueError('Collection root escapes through a filesystem link')
    sources = contained_path(output, output / 'sources')
    images = contained_path(output, output / 'images')
    if resume:
        for directory in (sources, images):
            if directory.exists():
                for path in directory.rglob('*'):
                    contained_path(output, path)
    if not resume or not (sources / 'sideview-record.json').exists():
        download_public(SIDEVIEW, sources / 'sideview-record.json', 2_000_000)
    record = json.loads((sources / 'sideview-record.json').read_text(encoding='utf-8'))
    check_sideview_record(record)
    files = {file['key']: file for file in record['files']}
    for name, budget in (('manifest.csv', 20_000_000),):
        if not resume or not (sources / name).exists():
            download_public(files[name]['links']['self'], sources / name, budget)
        digest = hashlib.md5()
        with (sources / name).open('rb') as stream:
            for block in iter(lambda: stream.read(1024 * 1024), b''):
                digest.update(block)
        if files[name]['checksum'] != 'md5:' + digest.hexdigest():
            raise ValueError('Downloaded dataset checksum mismatch')
    manifest = {row['image_path']: row for row in read_csv(sources / 'manifest.csv')}
    remote = PublicRangeFile(files['snapshots.zip']['links']['self'], files['snapshots.zip']['size'])
    records = []
    failures = []
    try:
        with zipfile.ZipFile(remote) as archive:
            chosen, animals = [], Counter()
            entries = sorted(archive.infolist(), key=lambda item: item.file_size)
            for item in entries:
                if item.filename not in manifest or not item.filename.startswith('snapshots/images/'):
                    continue
                name = PurePosixPath(item.filename)
                if ('..' in name.parts or '\\' in item.filename or ':' in item.filename
                        or stat.S_ISLNK(item.external_attr >> 16) or item.file_size > 15_000_000):
                    raise ValueError('Unsafe snapshot archive member')
                animal = manifest[item.filename]['individual_id']
                if animals[animal] < 4 and len(chosen) < 200:
                    chosen.append(item)
                    animals[animal] += 1
            if not chosen:
                raise ValueError('No snapshot paths match publisher manifest')
            print(f'Bounded snapshot subset: up to {len(chosen)} photos, 100 MB/cooperative 10 minute range budget', flush=True)
            for index, item in enumerate(chosen):
                try:
                    path = contained_path(output, images / 'sideview' / PurePosixPath(item.filename).relative_to('snapshots/images'))
                    if not path.exists():
                        with archive.open(item) as stream:
                            store_stream(stream, path, max_bytes=15_000_000)
                    row = manifest[item.filename]
                    if file_digest(path) != row['sha256']:
                        raise ValueError('Snapshot differs from the publisher manifest')
                    records.append(dict(image_id='sv2026-' + path.stem, relative_path=path.relative_to(images).as_posix(),
                        source='https://zenodo.org/records/21605650', source_group='sv2026-cow-' + row['individual_id'],
                        source_label='Cattle', license='https://creativecommons.org/licenses/by/4.0/',
                        license_status='PUBLISHER_DECLARED_CC_BY_4', author='Sebastian Möller',
                        source_metadata_sha256=file_digest(sources / 'sideview-record.json')))
                    print(f'Snapshot {index + 1}/{len(chosen)} verified; range bytes={remote.downloaded}', flush=True)
                except (OSError, ValueError, zipfile.BadZipFile) as error:
                    failures.append(dict(image_id='sideview-subset', source_label='Cattle', error=str(error)))
                    break
    except (OSError, ValueError, zipfile.BadZipFile) as error:
        failures.append(dict(image_id='sideview-subset', source_label='Cattle', error=str(error)))
    save_snapshot_receipt(output, records, failures, remote.downloaded)
    for name, url, budget in (
            ('oi-metadata.csv', OPENIMAGES_VALIDATION_IMAGES_URL, 30_000_000),
            ('oi-labels.csv', OPENIMAGES_VALIDATION_LABELS_URL, 40_000_000),
            ('oi-classes.csv', OPENIMAGES_CLASS_NAMES_URL, 1_000_000)):
        download_public(url, sources / name, budget)
    with (sources / 'oi-classes.csv').open(encoding='utf-8') as stream:
        classes = dict(csv.reader(stream))
    chosen = select_openimages(read_csv(sources / 'oi-metadata.csv'), read_csv(sources / 'oi-labels.csv'),
                               classes, per_class)
    print(f'Open Images original-page license checks: {len(chosen)} candidates', flush=True)

    def one(row):
        image_id = row['ImageID']
        try:
            if not re.fullmatch(r'[0-9a-f]{16}', image_id):
                raise ValueError('Invalid public image ID')
            landing = row['OriginalLandingURL'].replace('http://', 'https://')
            page_path = contained_path(output, sources / 'oi-license-pages' / (image_id + '.html'))
            download_public(landing, page_path, 2_000_000)
            page = page_path.read_text(encoding='utf-8', errors='replace')
            check_flickr_license(page, landing, row['License'])
            image_url = 'https://open-images-dataset.s3.amazonaws.com/validation/' + image_id + '.jpg'
            path = contained_path(output, images / 'openimages' / (image_id + '.jpg'))
            download_public(image_url, path, 15_000_000)
            return dict(image_id='oi-' + image_id, relative_path=path.relative_to(images).as_posix(),
                source=landing, source_group='oi-author-' + hashlib.sha256(row['AuthorProfileURL'].encode()).hexdigest()[:20],
                source_label=row['source_label'], license=row['License'], author=row.get('Author', ''),
                original_url=row.get('OriginalURL', ''), title=row.get('Title', ''),
                license_status='ORIGINAL_PAGE_CC_BY_2_MATCH',
                license_page_sha256=file_digest(page_path), source_metadata_sha256=file_digest(sources / 'oi-metadata.csv'))
        except (OSError, ValueError) as error:
            return dict(image_id='oi-' + image_id, source_label=row['source_label'], error=str(error))

    # Bounded concurrency, one attempt per source; no cookie jar/authentication.
    with ThreadPoolExecutor(max_workers=4) as executor:
        for item in executor.map(one, chosen):
            (failures if 'error' in item else records).append(item)
    save_collection_rows(output / 'source-images-with-openimages.csv', records)
    if failures:
        write_csv(output / 'collection-failures.csv', failures)
    write_json(output / 'collection-receipt.json', dict(status='COLLECTED_REVIEW_ONLY',
        collected_at=datetime.now(timezone.utc).isoformat(), source_images=len(records),
        negative_candidates=sum(r['source_label'] != 'Cattle' for r in records),
        failures=len(failures), training_performed=False, labels_approved=0))


def audit(output, known_manifest):
    output = Path(output)
    inventory = output / 'review-inventory.csv'
    for name in ('review-inventory.csv', 'audit-receipt.json', 'contact-sheets', 'decode-failures.csv'):
        if (output / name).exists():
            raise FileExistsError(output / name)
    source_file = output / 'source-images-with-openimages.csv'
    if not source_file.exists():
        source_file = output / 'source-images.csv'
    rows, failures = [], []
    for evidence in read_csv(source_file):
        try:
            rows.append(audit_photo(output / 'images' / evidence['relative_path'], output / 'images', evidence))
        except (OSError, ValueError) as error:
            failures.append(dict(image_id=evidence['image_id'], error=str(error)))
    rows, near = attach_overlap(rows, read_csv(known_manifest))
    write_csv(inventory, rows)
    if failures:
        write_csv(output / 'decode-failures.csv', failures)
    contact_sheets(output / 'images', rows, output / 'contact-sheets')
    write_json(output / 'audit-receipt.json', dict(status='REVIEW_PENDING_NOT_DATA_READY',
        inventory_sha256=file_digest(inventory), known_manifest_sha256=file_digest(known_manifest),
        images=len(rows), decode_failures=len(failures),
        source_labels=dict(Counter(row['source_label'] for row in rows)),
        known_overlap_images=sum(bool(row['known_overlap_ids']) for row in rows),
        near_duplicate_pairs=len(near), groups=len({row['group_id'] for row in rows}),
        flags=dict(Counter(flag for row in rows for flag in row['flags'].split('|') if flag)),
        approved_scope_labels=0, approved_holdout=0, training_performed=False))
    print(json.dumps(json.loads((output / 'audit-receipt.json').read_text()), indent=2), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=('collect', 'audit'))
    parser.add_argument('--output', required=True)
    parser.add_argument('--per-class', type=int, default=40)
    parser.add_argument('--known-manifest')
    parser.add_argument('--resume', action='store_true', help='Recover interrupted collection only; never overwrite review outputs')
    args = parser.parse_args()
    if args.command == 'collect':
        if not 1 <= args.per_class <= 40:
            parser.error('per-class must be in [1, 40]')
        collect(args.output, args.per_class, resume=args.resume)
    else:
        if not args.known_manifest:
            parser.error('audit requires --known-manifest')
        audit(args.output, args.known_manifest)


if __name__ == '__main__':
    main()
