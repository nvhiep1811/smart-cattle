"""Public expansion remains review-only, bounded and separate from old data."""
import importlib
import hashlib
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile
from unittest.mock import patch
from urllib.error import HTTPError

from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
try:
    module = importlib.import_module('vision_scope_expand')
except ModuleNotFoundError:
    module = None


class ScopeExpansionTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(module, 'Expansion helper not implemented')
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def page(self, license_name='CC BY-SA 4.0', license_url='https://creativecommons.org/licenses/by-sa/4.0/'):
        return dict(pageid=123, title='File:clinical_photo.jpg', imageinfo=[dict(
            url='https://upload.wikimedia.org/wikipedia/commons/a/ab/clinical_photo.jpg',
            descriptionurl='https://commons.wikimedia.org/wiki/File:clinical_photo.jpg',
            mime='image/jpeg', size=90000, width=800, height=600, sha1='0' * 40,
            extmetadata=dict(LicenseShortName=dict(value=license_name),
                LicenseUrl=dict(value=license_url), Artist=dict(value='<a>Fixture artist</a>'),
                Credit=dict(value='Own work'), ImageDescription=dict(value='cattle lesion')))])

    def test_url_cannot_leave_public_allowlist(self):
        for url in ('http://upload.wikimedia.org/a', 'https://localhost/a',
                    'https://upload.wikimedia.org.evil.test/a',
                    'https://user:secret@commons.wikimedia.org/a', 'https://zenodo.org:444/a'):
            with self.subTest(url=url), self.assertRaises(ValueError):
                module.public_url(url)
        module.public_url('https://upload.wikimedia.org/wikipedia/commons/a.jpg')

    def test_sharealike_metadata_is_evidence_not_scope_or_train_approval(self):
        candidate = module.commons_candidate(self.page(), 'Lumpy Skin Disease')
        self.assertEqual(candidate['image_id'], 'commons-123')
        self.assertEqual(candidate['source_label'], 'Lumpy Skin Disease')
        self.assertEqual(candidate['license'], 'https://creativecommons.org/licenses/by-sa/4.0/')
        self.assertEqual(candidate['rights_review_status'], 'PENDING_SHAREALIKE')
        self.assertNotIn('scope_label', candidate)
        self.assertNotIn('clinical_label', candidate)

    def test_noncommercial_or_mismatched_license_is_rejected(self):
        for name, url in [('CC BY-NC 4.0', 'https://creativecommons.org/licenses/by-nc/4.0/'),
                          ('CC BY 4.0', 'https://creativecommons.org/licenses/by-nc/4.0/'),
                          ('CC BY-SA 4.0', 'https://example.test/rights')]:
            with self.subTest(name=name), self.assertRaises(ValueError):
                module.commons_candidate(self.page(name, url), 'fixture')

    def test_source_without_author_is_rejected(self):
        page = self.page()
        del page['imageinfo'][0]['extmetadata']['Artist']
        with self.assertRaises(ValueError):
            module.commons_candidate(page, 'fixture')

    def test_graphic_source_does_not_become_cattle_positive(self):
        candidate = module.commons_candidate(self.page(), 'Drawings of cattle')
        self.assertEqual(candidate['source_label'], 'Drawings of cattle')
        self.assertEqual(candidate['source_category'], 'Drawings of cattle')

    def test_bad_media_is_rejected_before_download(self):
        for update in [dict(mime='video/webm'), dict(mime='image/svg+xml'),
                       dict(width=10000, height=10000), dict(size=16000000)]:
            page = self.page()
            page['imageinfo'][0].update(update)
            with self.subTest(update=update), self.assertRaises(ValueError):
                module.commons_candidate(page, 'fixture')

    def test_same_artist_stays_in_one_source_group(self):
        first, second = self.page(), self.page()
        second['pageid'] = 124
        self.assertEqual(module.commons_candidate(first, 'x')['source_group'],
                         module.commons_candidate(second, 'y')['source_group'])

    def test_zip_traversal_and_symlink_are_rejected(self):
        for name, attr in [('photos/../../escape.jpg', 0), ('photos/link.jpg', 0o120777 << 16)]:
            stream = io.BytesIO()
            entry = zipfile.ZipInfo(name)
            entry.create_system = 3
            entry.external_attr = attr
            with zipfile.ZipFile(stream, 'w') as archive:
                archive.writestr(entry, b'image')
            stream.seek(0)
            with zipfile.ZipFile(stream) as archive, self.assertRaises(ValueError):
                module.image_members(archive)

    def test_archive_has_bounded_decoded_payload(self):
        stream = io.BytesIO()
        with zipfile.ZipFile(stream, 'w', compression=zipfile.ZIP_DEFLATED) as archive:
            archive.writestr('photos/huge.jpg', b'x' * 2000)
        stream.seek(0)
        with zipfile.ZipFile(stream) as archive, self.assertRaises(ValueError):
            module.image_members(archive, max_bytes=1000)

    def test_byte_budget_reserves_before_parallel_downloads(self):
        budget = module.ByteBudget(100)
        self.assertTrue(budget.reserve(60))
        self.assertFalse(budget.reserve(50))
        self.assertTrue(budget.reserve(40))

    def test_byte_budget_rejects_negative_size(self):
        with self.assertRaises(ValueError):
            module.ByteBudget(100).reserve(-1)

    def test_new_collection_never_reuses_old_output_root(self):
        existing = self.root / 'collection'
        existing.mkdir()
        sentinel = existing / 'review.csv'
        sentinel.write_text('EXISTING USER DATA')
        with self.assertRaises(FileExistsError):
            module.collect(existing, ['fixture'])
        self.assertEqual(sentinel.read_text(), 'EXISTING USER DATA')

    def test_publisher_checksum_algorithms_match_literal_fixtures(self):
        self.assertTrue(hasattr(module, 'publisher_digest'), 'Publisher checksum helper missing')
        path = self.root / 'checksum.bin'
        path.write_bytes(b'abc')
        self.assertEqual(module.publisher_digest(path, 'sha1'), 'a9993e364706816aba3e25717850c26c9cd0d89d')
        self.assertEqual(module.publisher_digest(path, 'md5'), '900150983cd24fb0d6963f7d28e17f72')

    def test_resume_cannot_overwrite_completed_review_or_receipts(self):
        for name in ('source-images.csv', 'collection-receipt.json',
                     'collection-failures.csv', 'review-inventory.csv', 'audit-receipt.json'):
            with self.subTest(name=name):
                path=self.root / name
                path.write_text('EXISTING EVIDENCE')
                with self.assertRaises(FileExistsError):
                    module.collect(self.root, [], resume=True)
                self.assertEqual(path.read_text(), 'EXISTING EVIDENCE')
                path.unlink()

    def public_fixture(self):
        stream = io.BytesIO()
        Image.new('RGB', (800, 600), 'tan').save(stream, format='JPEG')
        content = stream.getvalue()
        page = self.page()
        page['imageinfo'][0]['size'] = len(content)
        page['imageinfo'][0]['sha1'] = hashlib.sha1(content).hexdigest()
        payload = dict(query=dict(pages={'123': page}))
        def public_metadata(url, path):
            path.write_text(json.dumps(payload), encoding='utf-8')
            return payload
        def public_download(url, path, max_bytes, **kwargs):
            module.store_stream(io.BytesIO(content), path, max_bytes=max_bytes)
        return payload, public_metadata, public_download

    def test_collection_exercises_real_hash_verification_and_receipts(self):
        _, public_metadata, public_download = self.public_fixture()
        output = self.root / 'collection'
        with patch.object(module, 'metadata', side_effect=public_metadata), \
                patch.object(module, 'download', side_effect=public_download), \
                patch.object(module.time, 'sleep'):
            module.collect(output, ['clinical fixture'], include_fmd=False)
        rows=module.read_csv(output / 'source-images.csv')
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]['image_id'], 'commons-123')
        self.assertEqual(rows[0]['rights_review_status'], 'PENDING_SHAREALIKE')
        self.assertTrue((output / 'images' / rows[0]['relative_path']).is_file())
        receipt=json.loads((output / 'collection-receipt.json').read_text())
        self.assertEqual(receipt['images'], 1)
        self.assertEqual(receipt['labels_approved'], 0)

    def test_wrong_publisher_checksum_is_not_admitted_to_inventory(self):
        payload, public_metadata, public_download = self.public_fixture()
        payload['query']['pages']['123']['imageinfo'][0]['sha1'] = '0' * 40
        output=self.root / 'collection'
        with patch.object(module, 'metadata', side_effect=public_metadata), \
                patch.object(module, 'download', side_effect=public_download), \
                patch.object(module.time, 'sleep'):
            module.collect(output, ['fixture'], include_fmd=False)
        self.assertEqual(module.read_csv(output / 'source-images.csv'), [])
        self.assertIn('publisher SHA1', module.read_csv(output / 'collection-failures.csv')[0]['error'])

    def test_old_corrupt_fmd_bytes_still_enter_exact_overlap_baseline(self):
        old=self.root / 'old.csv'
        v1=self.root / 'v1.csv'
        old.write_text('image_id,sha256,phash\nold,h1,0000000000000000\n')
        v1.write_text('image_id,sha256,phash\nv1,h2,ffffffffffffffff\n')
        archive=self.root / 'old.zip'
        with zipfile.ZipFile(archive, 'w') as stream:
            stream.writestr('dataset/foot-and-mouth/corrupt.jpg', b'abc')
        rows=module.prepare_known(self.root, old, archive, v1)
        self.assertEqual(len(rows), 3)
        self.assertEqual(rows[-1]['sha256'], 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad')
        self.assertEqual(rows[-1]['phash'], '')
        self.assertEqual(len(module.read_csv(self.root / 'known-baseline-failures.csv')), 1)

    def test_rate_limit_stops_queued_original_downloads(self):
        payload, public_metadata, _ = self.public_fixture()
        page=payload['query']['pages']['123']
        payload['query']['pages']={str(i):dict(page,pageid=i) for i in range(20)}
        calls=[]
        def rate_limited(url,path,max_bytes):
            calls.append(url)
            raise HTTPError(url,429,'rate limited',None,None)
        with patch.object(module,'metadata',side_effect=public_metadata), \
                patch.object(module,'download',side_effect=rate_limited), \
                patch.object(module.time,'sleep'):
            module.collect(self.root/'collection',['fixture'],include_fmd=False)
        self.assertLessEqual(len(calls),4,'Queued requests must stop after source throttles')
        self.assertEqual(module.read_csv(self.root/'collection'/'source-images.csv'),[])

    def preview_page(self):
        page=self.page()
        page['imageinfo'][0].update(thumburl='https://upload.wikimedia.org/wikipedia/commons/thumb/a/ab/clinical_photo.jpg/1280px-clinical_photo.jpg',
            thumbwidth=1280,thumbheight=960,thumbmime='image/jpeg')
        return page

    def test_preview_is_not_claimed_to_match_original_publisher_checksum(self):
        self.assertTrue(hasattr(module,'preview_candidate'),'Preview adapter missing')
        row=module.preview_candidate(self.preview_page(),'fixture')
        self.assertEqual(row['media_variant'],'PUBLISHER_THUMBNAIL')
        self.assertEqual(row['publisher_original_sha1_verification'],'NOT_VERIFIED_THUMBNAIL')
        self.assertIn('/thumb/',row['download_url'])
        self.assertEqual(row['publisher_original_sha1'],'0'*40)

    def test_preview_cannot_point_to_a_different_original_photo(self):
        self.assertTrue(hasattr(module,'preview_candidate'),'Preview adapter missing')
        page=self.preview_page()
        page['imageinfo'][0]['thumburl']='https://upload.wikimedia.org/wikipedia/commons/thumb/x/xx/another.jpg/1280px-another.jpg'
        with self.assertRaises(ValueError): module.preview_candidate(page,'fixture')

    def test_preview_dimensions_use_actual_api_result_not_requested_width(self):
        self.assertTrue(hasattr(module,'preview_candidate'),'Preview adapter missing')
        page=self.preview_page()
        page['imageinfo'][0].update(thumbwidth=3840,thumbheight=2800)
        row=module.preview_candidate(page,'fixture')
        self.assertEqual(row['rendered_width'],3840)
        self.assertEqual(row['rendered_height'],2800)

    def test_missing_thumbnail_never_falls_back_to_throttled_original(self):
        self.assertTrue(hasattr(module,'preview_candidate'),'Preview adapter missing')
        with self.assertRaises(ValueError): module.preview_candidate(self.page(),'fixture')

    def test_resume_rejects_changed_category_order(self):
        output=self.root/'collection'
        _, public_metadata, public_download=self.public_fixture()
        with patch.object(module,'metadata',side_effect=KeyboardInterrupt):
            with self.assertRaises(KeyboardInterrupt): module.collect(output,['original'],include_fmd=False)
        with patch.object(module,'metadata',side_effect=public_metadata), \
                patch.object(module,'download',side_effect=public_download), \
                self.assertRaisesRegex(ValueError,'configuration'):
            module.collect(output,['wrong category'],include_fmd=False,resume=True)

    def test_commons_checkpoint_can_resume_interrupted_fmd_without_overwrite(self):
        output=self.root/'collection'
        _, public_metadata, public_download=self.public_fixture()
        def interrupted_metadata(url,path):
            if 'zenodo.org' in url: raise KeyboardInterrupt
            return public_metadata(url,path)
        with patch.object(module,'metadata',side_effect=interrupted_metadata), \
                patch.object(module,'download',side_effect=public_download),patch.object(module.time,'sleep'):
            with self.assertRaises(KeyboardInterrupt): module.collect(output,['fixture'])
        checkpoint=(output/'commons-images.csv').read_bytes()
        with patch.object(module,'metadata',side_effect=OSError('provider unavailable')):
            module.collect(output,['fixture'],resume=True)
        self.assertEqual((output/'commons-images.csv').read_bytes(),checkpoint)
        self.assertEqual(len(module.read_csv(output/'source-images.csv')),1)

    def test_bomb_photo_is_recorded_as_rejection_not_whole_audit_failure(self):
        output=self.root/'collection'
        _, public_metadata, public_download=self.public_fixture()
        with patch.object(module,'metadata',side_effect=public_metadata), \
                patch.object(module,'download',side_effect=public_download),patch.object(module.time,'sleep'):
            module.collect(output,['fixture'],include_fmd=False)
        old=self.root/'old.csv';v1=self.root/'v1.csv';archive=self.root/'old.zip'
        old.write_text('image_id,sha256,phash\nold,a,0000000000000000\n')
        v1.write_text('image_id,sha256,phash\nv1,b,ffffffffffffffff\n')
        with zipfile.ZipFile(archive,'w') as stream: stream.writestr('healthy/old.jpg',b'abc')
        with patch.object(Image,'MAX_IMAGE_PIXELS',1):
            module.audit(output,old,archive,v1)
        self.assertEqual(json.loads((output/'audit-receipt.json').read_text())['decode_failures'],1)
        self.assertEqual(module.read_csv(output/'review-inventory.csv'),[])

    def test_shared_baseline_neighbor_links_new_groups_transitively(self):
        self.assertTrue(hasattr(module,'link_reference_groups'),'Reference linking missing')
        rows=[dict(image_id='a',sha256='a',phash='0000000000000000',source_group='one',known_overlap_ids='x'),
              dict(image_id='b',sha256='b',phash='ffffffffffffffff',source_group='two',known_overlap_ids='x;y'),
              dict(image_id='c',sha256='c',phash='aaaaaaaaaaaaaaaa',source_group='three',known_overlap_ids='y')]
        result=module.link_reference_groups(rows,[dict(image_id='x'),dict(image_id='y')],[])
        self.assertEqual(len({r['group_id'] for r in result}),1)

    def test_preview_collection_uses_only_derivative_and_records_own_checksum(self):
        self.assertTrue(hasattr(module,'collect_previews'),'Preview collector missing')
        payload,_,public_download=self.public_fixture()
        page=self.preview_page()
        payload['query']['pages']={'123':page}
        calls=[]
        def info(url,path):
            self.assertIn('iiurlwidth=1280',url)
            self.assertIn('gcmlimit=50',url)
            path.write_text(json.dumps(payload));return payload
        def derivative(url,path,max_bytes,**kwargs):
            calls.append(url);public_download(url,path,max_bytes)
        output=self.root/'previews'
        with patch.object(module,'metadata',side_effect=info),patch.object(module,'download',side_effect=derivative),patch.object(module.time,'sleep'):
            module.collect_previews(output,['fixture'])
        rows=module.read_csv(output/'source-images.csv')
        self.assertEqual(calls,[page['imageinfo'][0]['thumburl']])
        self.assertEqual(len(rows),1)
        self.assertEqual(rows[0]['publisher_original_sha1_verification'],'NOT_VERIFIED_THUMBNAIL')
        self.assertEqual(rows[0]['download_sha256'],module.file_digest(output/'images'/rows[0]['relative_path']))
        self.assertEqual(json.loads((output/'collection-receipt.json').read_text())['labels_approved'],0)

    def test_preview_rate_limit_stops_followup_requests_without_original_fallback(self):
        self.assertTrue(hasattr(module,'collect_previews'),'Preview collector missing')
        page=self.preview_page();payload={'query':{'pages':{str(i):dict(page,pageid=i) for i in range(5)}}}
        calls=[]
        def info(url,path): path.write_text(json.dumps(payload));return payload
        def blocked(url,path,max_bytes,**kwargs):
            calls.append(url);raise HTTPError(url,429,'throttled',None,None)
        output=self.root/'previews'
        with patch.object(module,'metadata',side_effect=info),patch.object(module,'download',side_effect=blocked),patch.object(module.time,'sleep'):
            module.collect_previews(output,['fixture'])
        self.assertEqual(len(calls),1)
        self.assertIn('/thumb/',calls[0])
        self.assertEqual(module.read_csv(output/'source-images.csv'),[])
        receipt=json.loads((output/'collection-receipt.json').read_text())
        self.assertEqual(receipt['failure_stages']['SOURCE_RATE_LIMIT'],4)

    def test_preview_collection_never_overwrites_existing_root(self):
        self.assertTrue(hasattr(module,'collect_previews'),'Preview collector missing')
        with self.assertRaises(FileExistsError): module.collect_previews(self.root,['fixture'])

    def test_official_new_thumbnail_host_is_supported_but_lookalikes_rejected(self):
        page=self.preview_page()
        page['imageinfo'][0]['thumburl']=page['imageinfo'][0]['thumburl'].replace('upload.wikimedia.org','thumb.wikimedia.org')
        row=module.preview_candidate(page,'fixture')
        self.assertIn('https://thumb.wikimedia.org/',row['download_url'])
        with self.assertRaises(ValueError): module.public_url('https://thumb.wikimedia.org.evil.test/photo')

    def test_cached_preview_collection_never_requeries_throttled_metadata(self):
        self.assertIn('metadata_cache',module.collect_previews.__code__.co_varnames)
        cache=self.root/'cache';cache.mkdir()
        module.write_json(self.root/'collection-config.json',dict(categories=['fixture'],media_variant='PUBLISHER_THUMBNAIL'))
        module.write_json(cache/'commons-preview-category-00.json',dict(query=dict(pages={'123':self.preview_page()})))
        _,_,public_download=self.public_fixture()
        with patch.object(module,'metadata',side_effect=AssertionError('Do not repeat throttled API')),patch.object(module,'download',side_effect=public_download),patch.object(module.time,'sleep'):
            module.collect_previews(self.root/'previews',['fixture'],metadata_cache=cache)
        self.assertEqual(len(module.read_csv(self.root/'previews'/'source-images.csv')),1)

    def test_cached_preview_category_identity_cannot_be_changed(self):
        self.assertIn('metadata_cache',module.collect_previews.__code__.co_varnames)
        cache=self.root/'cache';cache.mkdir()
        module.write_json(self.root/'collection-config.json',dict(categories=['real category'],media_variant='PUBLISHER_THUMBNAIL'))
        with self.assertRaisesRegex(ValueError,'categories'):
            module.collect_previews(self.root/'previews',['wrong category'],metadata_cache=cache)

    def test_api_unscaled_original_is_not_used_as_thumbnail_fallback(self):
        page=self.preview_page();page['imageinfo'][0]['thumburl']=page['imageinfo'][0]['url']+'?utm_content=thumbnail_unscaled'
        with self.assertRaises(ValueError): module.preview_candidate(page,'fixture')

    def datahub_fixture(self,filename='raw/normal_001.png'):
        output=self.root/'hub';(output/'sources').mkdir(parents=True)
        image=io.BytesIO();Image.new('RGB',(256,256),'tan').save(image,format='PNG')
        inner=io.BytesIO()
        with zipfile.ZipFile(inner,'w') as archive: archive.writestr(filename,image.getvalue())
        outer=output/'sources'/'LumpySkinDisease_DataHub.zip'
        with zipfile.ZipFile(outer,'w') as archive:
            archive.writestr('LumpySkinDisease_DataHub/data-processed/lumpy_unbalanced.zip',inner.getvalue())
            archive.writestr('LumpySkinDisease_DataHub/data-processed/lumpy_balanced.zip',b'NOT READ')
            archive.writestr('LumpySkinDisease_DataHub/code/train.ipynb',b'NEVER EXECUTE')
        record=dict(id=11003967,metadata=dict(license=dict(id='cc-by-4.0'),creators=[dict(name='Branda, Francesco')]),files=[dict(key=outer.name,
            size=outer.stat().st_size,checksum='md5:'+module.publisher_digest(outer,'md5'))])
        module.write_json(output/'sources'/'record.json',record)
        return output,record

    def test_datahub_import_excludes_balanced_and_does_not_assign_clinical_labels(self):
        self.assertTrue(hasattr(module,'import_datahub'),'DataHub import missing')
        output,_=self.datahub_fixture()
        module.import_datahub(output)
        rows=module.read_csv(output/'source-images.csv')
        self.assertEqual(len(rows),1)
        self.assertEqual(rows[0]['source_label'],'DataHub_unbalanced_source_only')
        self.assertNotIn('clinical_label',rows[0])
        self.assertEqual(rows[0]['source_group'],'datahub11003967-unknown-animal-source')
        self.assertEqual(rows[0]['author'],'Branda, Francesco')
        self.assertFalse((output/'code').exists())
        before=(output/'source-images.csv').read_bytes()
        with self.assertRaises(FileExistsError): module.import_datahub(output)
        self.assertEqual((output/'source-images.csv').read_bytes(),before)

    def test_datahub_import_verifies_license_and_archive_checksum(self):
        self.assertTrue(hasattr(module,'import_datahub'),'DataHub import missing')
        output,record=self.datahub_fixture()
        record['files'][0]['checksum']='md5:'+'0'*32
        module.write_json(output/'sources'/'record.json',record)
        with self.assertRaisesRegex(ValueError,'checksum'):module.import_datahub(output)
        self.assertFalse((output/'source-images.csv').exists())

    def test_datahub_import_rejects_unsafe_nested_archive(self):
        self.assertTrue(hasattr(module,'import_datahub'),'DataHub import missing')
        output,_=self.datahub_fixture('../../escape.png')
        with self.assertRaisesRegex(ValueError,'Unsafe'):module.import_datahub(output)
        self.assertFalse((output/'source-images.csv').exists())

    def test_preview_redirect_cannot_turn_into_original_icon_or_other_image(self):
        self.assertTrue(hasattr(module,'PreviewRedirect'),'Thumbnail redirect guard missing')
        page=self.preview_page();info=page['imageinfo'][0]
        guard=module.PreviewRedirect(info['url'])
        request=module.Request(info['thumburl'])
        for destination in (info['url'],'https://commons.wikimedia.org/w/resources/assets/icon.png',
                'https://thumb.wikimedia.org/wikipedia/commons/thumb/x/xx/other.jpg/1280px-other.jpg'):
            with self.subTest(destination=destination),self.assertRaises(ValueError):
                guard.redirect_request(request,None,302,'found',{},destination)

    def test_preview_redirect_can_change_only_to_same_identity_thumbnail_host(self):
        self.assertTrue(hasattr(module,'PreviewRedirect'),'Thumbnail redirect guard missing')
        info=self.preview_page()['imageinfo'][0]
        guard=module.PreviewRedirect(info['url'])
        target=info['thumburl'].replace('upload.wikimedia.org','thumb.wikimedia.org')
        request=guard.redirect_request(module.Request(info['thumburl']),None,302,'found',{},target)
        self.assertEqual(request.full_url,target)

    def test_datahub_rejects_different_publisher_record_even_with_valid_bytes(self):
        output,record=self.datahub_fixture();record['id']=99999999
        module.write_json(output/'sources'/'record.json',record)
        with self.assertRaisesRegex(ValueError,'identity'):module.import_datahub(output)

    def test_datahub_requires_verified_record_creators_for_attribution(self):
        output,record=self.datahub_fixture();record['metadata']['creators']=[]
        module.write_json(output/'sources'/'record.json',record)
        with self.assertRaisesRegex(ValueError,'attribution'):module.import_datahub(output)


if __name__ == '__main__':
    unittest.main()
