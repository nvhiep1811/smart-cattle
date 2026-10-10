"""Non-destructive, unapproved visual proposal materialization."""
import copy
import json
from pathlib import Path
import sys
import tempfile
import unittest

from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from cattle_pipeline import file_digest, read_csv, write_csv
from vision_scope_review import build_external_review, link_review_groups


class ExternalReviewTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.batches = []
        for batch in ('one', 'two'):
            folder = self.root / batch
            (folder / 'images').mkdir(parents=True)
            Image.new('RGB', (32, 32), 'red').save(folder / 'images/photo.jpg')
            self.row = dict(image_id='commons-1', relative_path='photo.jpg',
                            sha256=file_digest(folder / 'images/photo.jpg'),
                            phash='123456789abcdef0', scope_label='UNRESOLVED',
                            split='review', fresh_unseen='NO', reviewer='', reason='',
                            approval_reference='', reuse_approval_reference='',
                            group_id='old', known_overlap_ids='', source_group='')
            write_csv(folder / 'review-inventory.csv', [self.row])
            notes = dict(batch=batch, inventory_sha256=file_digest(folder / 'review-inventory.csv'),
                         reviewer='assistant visual review', pages=[dict(
                             page=0, viewed=True, default_label='IN_SCOPE',
                             default_subtype='CATTLE_CONTEXT', default_reason='Viewed real cattle',
                             exceptions=[], closeups=[])])
            note_path = self.root / (batch + '.json')
            note_path.write_text(json.dumps(notes), encoding='utf-8')
            self.batches.append(dict(name=batch, root=str(folder), observations=str(note_path)))
        self.output = self.root / 'derived'

    def edit_notes(self, mutation):
        path = Path(self.batches[0]['observations'])
        notes = json.loads(path.read_text())
        mutation(notes)
        path.write_text(json.dumps(notes), encoding='utf-8')

    def test_proposals_preserve_official_fields_and_group_duplicate_instances(self):
        sources = [file_digest(Path(b['root']) / 'review-inventory.csv') for b in self.batches]
        result = build_external_review(self.batches, self.output)
        rows = read_csv(self.output / 'proposals.csv')
        self.assertEqual(result['counts'], {'IN_SCOPE': 2})
        self.assertEqual(len({r['instance_id'] for r in rows}), 2)
        self.assertEqual(len({r['review_group_id'] for r in rows}), 1)
        for row in rows:
            for key in ('scope_label', 'split', 'fresh_unseen', 'reviewer', 'reason',
                        'approval_reference', 'reuse_approval_reference', 'group_id'):
                self.assertEqual(row[key], self.row[key])
            self.assertEqual(row['training_eligible'], 'NO')
            self.assertEqual(row['holdout_eligible'], 'NO')
        self.assertEqual(sources, [file_digest(Path(b['root']) / 'review-inventory.csv') for b in self.batches])
        self.assertTrue((self.output / 'index.html').exists())

    def test_does_not_overwrite_existing_output(self):
        self.output.mkdir()
        with self.assertRaisesRegex(ValueError, 'exists'):
            build_external_review(self.batches, self.output)

    def test_inventory_hash_binding(self):
        self.edit_notes(lambda n: n.update(inventory_sha256='changed'))
        with self.assertRaisesRegex(ValueError, 'snapshot'):
            build_external_review(self.batches, self.output)
        self.assertFalse(self.output.exists())

    def test_changed_image_rejected_before_writing(self):
        Image.new('RGB', (32, 32), 'blue').save(Path(self.batches[0]['root']) / 'images/photo.jpg')
        with self.assertRaisesRegex(ValueError, 'checksum'):
            build_external_review(self.batches, self.output)
        self.assertFalse(self.output.exists())

    def test_missing_repeated_unviewed_or_out_of_range_pages(self):
        original = Path(self.batches[0]['observations']).read_text()
        for kind in ('missing', 'repeated', 'unviewed', 'range'):
            with self.subTest(kind=kind):
                Path(self.batches[0]['observations']).write_text(original)
                def mutate(n):
                    if kind == 'missing': n['pages'] = []
                    if kind == 'repeated': n['pages'].append(copy.deepcopy(n['pages'][0]))
                    if kind == 'unviewed': n['pages'][0]['viewed'] = False
                    if kind == 'range': n['pages'][0]['page'] = 1
                self.edit_notes(mutate)
                with self.assertRaises(ValueError):
                    build_external_review(self.batches, self.output)
                self.assertFalse(self.output.exists())

    def test_invalid_exception_slot_or_duplicate(self):
        for slots in ([1], [0, 0]):
            self.edit_notes(lambda n: n['pages'][0].update(exceptions=[dict(
                slot=s, label='UNRESOLVED', subtype='AMBIGUOUS_SKIN', reason='Cannot establish species')
                for s in slots]))
            with self.assertRaises(ValueError):
                build_external_review(self.batches, self.output)

    def test_closeup_cannot_override_out_or_unresolved(self):
        self.edit_notes(lambda n: n['pages'][0].update(default_label='OUT_OF_SCOPE',
                          default_subtype='HUMAN', closeups=[0]))
        with self.assertRaises(ValueError):
            build_external_review(self.batches, self.output)

    def test_invalid_label_or_empty_reason(self):
        for change in ({'default_label': 'HEALTHY'}, {'default_reason': ' '}):
            self.edit_notes(lambda n: n['pages'][0].update(
                {**dict(default_label='IN_SCOPE', default_reason='Viewed real cattle'), **change}))
            with self.assertRaises(ValueError):
                build_external_review(self.batches, self.output)

    def test_path_escape_rejected(self):
        folder = Path(self.batches[0]['root'])
        bad = dict(self.row, relative_path='../photo.jpg')
        write_csv(folder / 'review-inventory.csv', [bad])
        self.edit_notes(lambda n: n.update(inventory_sha256=file_digest(folder / 'review-inventory.csv')))
        with self.assertRaises(ValueError):
            build_external_review(self.batches, self.output)

    def test_no_output_inside_source_or_duplicate_batch(self):
        for batches, output in ((self.batches, Path(self.batches[0]['root']) / 'derived'),
                                ([self.batches[0], self.batches[0]], self.output)):
            with self.assertRaises(ValueError):
                build_external_review(batches, output)

    def test_empty_official_approval_remains_required(self):
        folder = Path(self.batches[0]['root'])
        write_csv(folder / 'review-inventory.csv', [dict(self.row, approval_reference='human-approved')])
        self.edit_notes(lambda n: n.update(inventory_sha256=file_digest(folder / 'review-inventory.csv')))
        with self.assertRaisesRegex(ValueError, 'approval'):
            build_external_review(self.batches, self.output)

    def test_detail_evidence_and_quality_are_separate_from_scope(self):
        self.edit_notes(lambda n: n['pages'][0].update(
            detail_image_ids=['commons-1'], quality_review_slots=[0]))
        build_external_review(self.batches, self.output)
        row = read_csv(self.output / 'proposals.csv')[0]
        self.assertEqual(row['visual_basis'], 'CONTACT_SHEET_AND_ORIGINAL_DETAIL')
        self.assertEqual(row['proposed_scope_label'], 'IN_SCOPE')
        self.assertEqual(row['visual_quality_review'], 'REQUIRED')
        self.assertIn('VISUALLY_OBSCURED', row['review_priorities'])

    def test_detail_and_quality_cannot_reference_different_page(self):
        for change in ({'detail_image_ids': ['different-image']}, {'quality_review_slots': [1]}):
            self.edit_notes(lambda n: n['pages'][0].update(
                {**{'detail_image_ids': [], 'quality_review_slots': []}, **change}))
            with self.assertRaises(ValueError):
                build_external_review(self.batches, self.output)

    def test_reference_links_join_target_instance_and_its_original_group(self):
        base = dict(batch='original', instance_id='original::a', image_id='a',
                    group_id='cluster', sha256='first', phash='', known_overlap_ids='')
        target = dict(base, instance_id='original::b', image_id='b', sha256='second')
        derived = dict(base, batch='new', instance_id='new::c', image_id='c',
                       group_id='other', sha256='third',
                       reference_group_links='reference-group:cluster', known_overlap_ids='a')
        self.assertEqual(len({r['review_group_id'] for r in link_review_groups([base, target, derived])}), 1)

    def test_null_or_non_string_review_evidence_rejected_before_output(self):
        path = Path(self.batches[0]['observations'])
        original = path.read_text()
        for field in ('default_subtype', 'default_reason', 'reviewer'):
            for bad in (None, 42, False):
                with self.subTest(field=field, bad=bad):
                    self.output = self.root / (field + '-' + str(bad))
                    path.write_text(original)
                    def mutate(n):
                        if field == 'reviewer': n[field] = bad
                        else: n['pages'][0][field] = bad
                    self.edit_notes(mutate)
                    with self.assertRaises(ValueError):
                        build_external_review(self.batches, self.output)
                    self.assertFalse(self.output.exists())


if __name__ == '__main__':
    unittest.main()
