"""Collection cannot turn public metadata into approval or overwrite local data."""
import csv
import importlib
import io
import os
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile
from unittest.mock import patch

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
try:
    module = importlib.import_module('vision_scope_collect')
except ModuleNotFoundError:
    module = None


class ExternalCollectionTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(module, 'External collector is not implemented')
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def photo(self):
        stream = io.BytesIO()
        Image.new('RGB', (80, 60), (120, 140, 160)).save(stream, format='JPEG')
        return stream.getvalue()

    def test_openimages_validation_sources_are_pinned_to_v7(self):
        self.assertEqual(
            module.OPENIMAGES_VALIDATION_LABELS_URL,
            'https://storage.googleapis.com/openimages/v7/oidv7-val-annotations-human-imagelabels.csv')
        self.assertEqual(
            module.OPENIMAGES_CLASS_NAMES_URL,
            'https://storage.googleapis.com/openimages/v7/oidv7-class-descriptions.csv')
        # Open Images V7's official download page still links validation image
        # IDs to this shared 2018_04 metadata file.
        self.assertEqual(
            module.OPENIMAGES_VALIDATION_IMAGES_URL,
            'https://storage.googleapis.com/openimages/2018_04/validation/validation-images-with-rotation.csv')

    def test_private_and_unapproved_urls_are_rejected(self):
        for url in ('http://zenodo.org/a', 'https://localhost/a',
                    'https://zenodo.org.evil.test/a', 'https://user:pass@zenodo.org/a',
                    'https://zenodo.org:8443/a'):
            with self.subTest(url=url), self.assertRaises(ValueError):
                module.check_public_url(url)
        module.check_public_url('https://zenodo.org/api/records/21605650')

    def test_overlarge_download_creates_no_complete_file(self):
        destination = self.root / 'download.bin'
        with self.assertRaises(ValueError):
            module.store_stream(io.BytesIO(b'0123456789'), destination, max_bytes=5)
        self.assertFalse(destination.exists())
        self.assertEqual(list(self.root.iterdir()), [])

    def test_existing_image_is_never_overwritten(self):
        destination = self.root / 'existing.jpg'
        destination.write_bytes(b'USER DATA')
        with self.assertRaises(FileExistsError):
            module.store_stream(io.BytesIO(self.photo()), destination, max_bytes=10000)
        self.assertEqual(destination.read_bytes(), b'USER DATA')

    @unittest.skipUnless(os.name == 'nt', 'Exercises Windows no-replace publication')
    def test_windows_publication_does_not_require_hardlink_permission(self):
        destination = self.root / 'complete.bin'
        with patch.object(module.os, 'link', side_effect=PermissionError('hardlinks denied')):
            count = module.store_stream(io.BytesIO(b'complete bytes'), destination, max_bytes=100)
        self.assertEqual(count, 14)
        self.assertEqual(destination.read_bytes(), b'complete bytes')
        self.assertEqual(list(self.root.glob('.collect-*')), [])

    def test_concurrently_created_destination_is_preserved(self):
        destination = self.root / 'race.bin'

        class RacingStream(io.BytesIO):
            def read(self, size):
                chunk = super().read(size)
                if not chunk:
                    destination.write_bytes(b'OTHER WRITER')
                return chunk

        with self.assertRaises(FileExistsError):
            module.store_stream(RacingStream(b'our bytes'), destination, max_bytes=100)
        self.assertEqual(destination.read_bytes(), b'OTHER WRITER')
        self.assertEqual(list(self.root.glob('.collect-*')), [])

    def test_archive_traversal_and_symlink_are_rejected_before_extract(self):
        archive = self.root / 'source.zip'
        with zipfile.ZipFile(archive, 'w') as stream:
            stream.writestr('snapshots/images/1/good.jpg', self.photo())
            stream.writestr('snapshots/images/1/../../../../escape.jpg', self.photo())
        with self.assertRaises(ValueError):
            module.extract_snapshots(archive, self.root / 'images')
        self.assertFalse((self.root / 'images').exists())

    def test_unverified_dataset_license_is_not_download_permission(self):
        for data in ({}, {'metadata': {'license': {'id': 'cc-by-nc-4.0'}}}):
            with self.assertRaises(ValueError):
                module.check_sideview_record(data)
        module.check_sideview_record({'metadata': {'license': {'id': 'cc-by-4.0'}}})

    def test_selection_excludes_known_cattle_from_negative_candidates(self):
        meta = [dict(ImageID='a', License='https://creativecommons.org/licenses/by/2.0/',
                     AuthorProfileURL='https://www.flickr.com/people/a/'),
                dict(ImageID='b', License='https://creativecommons.org/licenses/by/2.0/',
                     AuthorProfileURL='https://www.flickr.com/people/b/')]
        labels = [dict(ImageID='a', LabelName='dog', Confidence='1'),
                  dict(ImageID='a', LabelName='cow', Confidence='1'),
                  dict(ImageID='b', LabelName='dog', Confidence='1')]
        chosen = module.select_openimages(meta, labels, {'cow': 'Cattle', 'dog': 'Dog'}, 5)
        self.assertEqual([r['ImageID'] for r in chosen], ['b'])
        self.assertEqual(chosen[0]['source_label'], 'Dog')

    def test_source_metadata_does_not_approve_scope_or_freshness(self):
        path = self.root / 'photo.jpg'
        path.write_bytes(self.photo())
        row = module.audit_photo(path, self.root, dict(image_id='external-1',
                    source='public fixture', license='CC BY 4.0', source_group='animal-1'))
        self.assertEqual(row['scope_label'], 'UNRESOLVED')
        self.assertEqual(row['split'], 'review')
        self.assertEqual(row['fresh_unseen'], 'NO')
        self.assertEqual(row['approval_reference'], '')
        self.assertEqual(row['reviewer'], '')
        self.assertEqual(row['source_disease_split'], 'UNKNOWN')
        self.assertEqual(len(row['phash']), 16)

    def test_audit_preserves_explicit_source_disease_split_evidence(self):
        path = self.root / 'photo.jpg'
        path.write_bytes(self.photo())
        row = module.audit_photo(path, self.root, dict(image_id='external-1',
                    source_group='animal-1', source_disease_split='train'))
        self.assertEqual(row['source_disease_split'], 'train')

    def test_overlap_with_known_test_is_flagged_not_deleted_or_approved(self):
        path = self.root / 'photo.jpg'
        path.write_bytes(self.photo())
        row = module.audit_photo(path, self.root, dict(image_id='new', source_group='one'))
        known = [dict(image_id='old-test', sha256=row['sha256'], phash=row['phash'])]
        result, pairs = module.attach_overlap([row], known)
        self.assertEqual(result[0]['known_overlap_ids'], 'old-test')
        self.assertEqual(result[0]['fresh_unseen'], 'NO')
        self.assertEqual(result[0]['source_disease_split'], 'UNKNOWN')
        self.assertTrue(path.exists())

    def test_no_hash_match_does_not_claim_disease_split_is_none(self):
        path = self.root / 'photo.jpg'
        path.write_bytes(self.photo())
        row = module.audit_photo(path, self.root, dict(image_id='new', source_group='one'))
        result, _ = module.attach_overlap([row], [])
        self.assertEqual(result[0]['source_disease_split'], 'UNKNOWN')

    def test_same_animal_group_stays_linked_across_photos(self):
        rows = [dict(image_id='a', sha256='1', phash='0000000000000000', source_group='cow-2'),
                dict(image_id='b', sha256='2', phash='ffffffffffffffff', source_group='cow-2')]
        result, _ = module.attach_overlap(rows, [])
        self.assertEqual(result[0]['group_id'], result[1]['group_id'])

    def test_corrupt_and_animated_images_are_not_accepted_as_decodable_photo(self):
        path = self.root / 'bad.jpg'
        path.write_bytes(b'not an image')
        with self.assertRaises((ValueError, OSError)):
            module.audit_photo(path, self.root, {})
        first, second = Image.new('RGB', (20, 20), 'red'), Image.new('RGB', (20, 20), 'blue')
        first.save(path, format='GIF', save_all=True, append_images=[second])
        with self.assertRaises(ValueError):
            module.audit_photo(path, self.root, {})

    def test_license_link_on_unrelated_photo_is_not_verification(self):
        page = '<link rel="canonical" href="https://www.flickr.com/photos/a/123/">' \
               '<a rel="license" href="https://creativecommons.org/licenses/by/2.0/">CC</a>'
        module.check_flickr_license(page, 'https://www.flickr.com/photos/a/123',
                                    'https://creativecommons.org/licenses/by/2.0/')
        with self.assertRaises(ValueError):
            module.check_flickr_license(page, 'https://www.flickr.com/photos/a/124',
                                        'https://creativecommons.org/licenses/by/2.0/')

    def test_zip_symlink_is_rejected(self):
        archive = self.root / 'source.zip'
        item = zipfile.ZipInfo('snapshots/images/1/link.jpg')
        item.create_system = 3
        item.external_attr = 0o120777 << 16
        with zipfile.ZipFile(archive, 'w') as stream:
            stream.writestr(item, '../somewhere')
        with self.assertRaises(ValueError):
            module.extract_snapshots(archive, self.root / 'images')

    def test_non_flickr_page_cannot_verify_flickr_photo_rights(self):
        page = '<link rel="canonical" href="https://zenodo.org/photos/a/123/">' \
               '<a rel="license" href="https://creativecommons.org/licenses/by/2.0/">CC</a>'
        with self.assertRaises(ValueError):
            module.check_flickr_license(page, 'https://zenodo.org/photos/a/123',
                                        'https://creativecommons.org/licenses/by/2.0/')

    def test_existing_audit_evidence_is_not_overwritten_when_inventory_missing(self):
        existing = self.root / 'audit-receipt.json'
        existing.write_text('USER EVIDENCE', encoding='utf-8')
        (self.root / 'images').mkdir()
        (self.root / 'images' / 'photo.jpg').write_bytes(self.photo())
        evidence = dict(image_id='external', relative_path='photo.jpg', source_label='Cattle',
                        source='fixture', source_group='one', license='fixture-only')
        with (self.root / 'source-images.csv').open('w', newline='') as stream:
            writer = csv.DictWriter(stream, evidence)
            writer.writeheader()
            writer.writerow(evidence)
        (self.root / 'known.csv').write_text('image_id,sha256,phash\n', encoding='utf-8')
        with self.assertRaises(FileExistsError):
            module.audit(self.root, self.root / 'known.csv')
        self.assertEqual(existing.read_text(), 'USER EVIDENCE')

    def test_remote_zip_reads_only_bounded_ranges(self):
        data = b'0123456789'
        calls = []
        def fetch(start, end):
            calls.append((start, end))
            return data[start:end + 1]
        stream = module.PublicRangeFile('https://zenodo.org/a.zip', len(data), fetch=fetch,
                                        block_size=4, max_download_bytes=12)
        stream.seek(-3, 2)
        self.assertEqual(stream.read(), b'789')
        stream.seek(0)
        self.assertEqual(stream.read(2), b'01')
        self.assertEqual(calls, [(7, 9), (0, 3)])

    def test_bad_range_response_is_rejected(self):
        stream = module.PublicRangeFile('https://zenodo.org/a.zip', 10,
                                       fetch=lambda start, end: b'whole remote file', block_size=4)
        with self.assertRaises(ValueError):
            stream.read(2)

    def test_localized_cc_deed_matches_the_same_photo_license(self):
        page = '<link rel="canonical" href="https://www.flickr.com/photos/a/123">' \
               '<a rel="license noopener noreferrer" href="https://creativecommons.org/licenses/by/2.0/deed.en">CC</a>'
        module.check_flickr_license(page, 'https://www.flickr.com/photos/a/123',
                                    'https://creativecommons.org/licenses/by/2.0/')

    def test_small_zip_header_does_not_prefetch_a_megabyte(self):
        data = b'x' * 2_000_000
        sizes = []
        def fetch(start, end):
            sizes.append(end - start + 1)
            return data[start:end + 1]
        stream = module.PublicRangeFile('https://zenodo.org/a.zip', len(data), fetch=fetch)
        self.assertEqual(stream.read(30), b'x' * 30)
        self.assertLessEqual(sizes[0], 65536)

    def test_phash_matches_original_kaggle_audit_not_preview_hash(self):
        # Asymmetric pattern keeps all DCT coefficients far from median across OS libm/BLAS builds.
        y, x, c = np.ogrid[:900, :1200, :3]
        pixels = np.clip(
            x * 0.19 + y * 0.27 + (x > 512) * 110 + (y > 380) * 80 + ((x % 3) == 0) * 45 + c * 17,
            0,
            255,
        ).astype('uint8')
        path = self.root / 'pattern.png'
        Image.fromarray(pixels).save(path)
        row = module.audit_photo(path, self.root, dict(image_id='fixture'))
        self.assertEqual(row['phash'], '981819f9e30f1d3b')

    def test_resume_does_not_overwrite_partial_evidence(self):
        for name in ('range-receipt.json', 'collection-failures.csv',
                     'snapshot-failures.csv', 'decode-failures.csv'):
            with self.subTest(name=name):
                path = self.root / name
                path.write_text('EXISTING EVIDENCE')
                with self.assertRaises(FileExistsError):
                    module.collect(self.root, 1, resume=True)
                self.assertEqual(path.read_text(), 'EXISTING EVIDENCE')
                path.unlink()

    def test_resume_rejects_resolved_paths_outside_collection(self):
        outside = self.root / 'outside'
        outside.mkdir()
        root = self.root / 'collection'
        root.mkdir()
        with patch.object(module.Path, 'resolve', autospec=True,
                          side_effect=lambda path, **kwargs: outside if path.name == 'sources' else path.absolute()):
            with self.assertRaisesRegex(ValueError, 'escapes'):
                module.collect(root, 1, resume=True)

    def test_network_read_checks_deadline_between_chunks(self):
        class Response:
            def __init__(self):
                self.calls = 0
            def read1(self, amount):
                self.calls += 1
                return b'x'
        response = Response()
        with patch.object(module.time, 'monotonic', side_effect=[0, 2, 5]):
            with self.assertRaisesRegex(ValueError, 'time budget'):
                module.read_bounded(response, max_bytes=10, deadline=4)
        self.assertEqual(response.calls, 2)

    def test_resume_rejects_external_openimages_directory_before_network(self):
        (self.root / 'images' / 'openimages').mkdir(parents=True)
        outside = self.root.parent / 'not-the-collection'
        with patch.object(module.Path, 'resolve', autospec=True,
                          side_effect=lambda path, **kwargs: outside if path.name == 'openimages' else path.absolute()), \
                patch.object(module, 'download_public', side_effect=AssertionError('network before containment')):
            with self.assertRaisesRegex(ValueError, 'escapes'):
                module.collect(self.root, 1, resume=True)

    def test_zero_success_snapshot_receipt_preserves_failure(self):
        module.save_snapshot_receipt(self.root, [], [dict(image_id='subset', error='CRC failure')], 20)
        self.assertEqual(module.read_csv(self.root / 'source-images.csv'), [])
        self.assertEqual(module.read_csv(self.root / 'snapshot-failures.csv')[0]['error'], 'CRC failure')

    def test_bad_zip_member_is_recorded_and_other_sources_can_continue(self):
        record = dict(metadata=dict(license=dict(id='cc-by-4.0')), files=[
            dict(key='manifest.csv', links=dict(self='https://zenodo.org/manifest.csv'),
                 checksum='md5:' + module.hashlib.md5(b'image_path,individual_id,sha256\nsnapshots/images/1/photo.jpg,1,sha\n').hexdigest()),
            dict(key='snapshots.zip', links=dict(self='https://zenodo.org/snapshots.zip'), size=10)])
        def download(url, path, budget):
            path.parent.mkdir(parents=True, exist_ok=True)
            if path.name == 'sideview-record.json':
                path.write_text(module.json.dumps(record))
            elif path.name == 'manifest.csv':
                path.write_bytes(b'image_path,individual_id,sha256\nsnapshots/images/1/photo.jpg,1,sha\n')
            elif path.name == 'oi-classes.csv':
                path.write_text('dog,Dog\n')
            else:
                path.write_text('ImageID,License,AuthorProfileURL,LabelName,Confidence\n')
        member = zipfile.ZipInfo('snapshots/images/1/photo.jpg')
        with patch.object(module, 'download_public', side_effect=download), \
                patch.object(module.zipfile, 'ZipFile') as archive:
            archive.return_value.__enter__.return_value.infolist.return_value = [member]
            archive.return_value.__enter__.return_value.open.side_effect = zipfile.BadZipFile('Bad CRC')
            module.collect(self.root / 'collect', 1)
        root = self.root / 'collect'
        self.assertIn('Bad CRC', module.read_csv(root / 'snapshot-failures.csv')[0]['error'])
        self.assertTrue((root / 'collection-receipt.json').exists())


if __name__ == '__main__':
    unittest.main()
