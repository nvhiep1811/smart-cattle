"""Scope labels, lineage and split boundaries must be independent of disease labels."""
import hashlib
import importlib
from pathlib import Path
import sys
import tempfile
import unittest

from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
try:
    module = importlib.import_module('vision_scope_dataset')
except ModuleNotFoundError:
    module = None


class ScopeManifestTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(module, 'Scope manifest validator has not been implemented')
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.rows = []
        for index, split in enumerate(('train', 'val')):
            path = self.root / f'{index}.png'
            Image.new('RGB', (10, 10), (index * 130, 40, 80)).save(path)
            self.rows.append(dict(
                image_id=str(index), relative_path=path.name,
                sha256=hashlib.sha256(path.read_bytes()).hexdigest(),
                source_group=f'source-{index}', group_id=f'group-{index}',
                phash=('0000000000000000' if index == 0 else 'ffffffffffffffff'),
                source='controlled fixture', license='test-only', reviewer='fixture reviewer',
                reason='direct subject review', subtype='CATTLE_SKIN_CLOSEUP',
                scope_label='IN_SCOPE', split=split, origin_partition='SCREENED_POOL',
                source_disease_split=split, approval_reference='fixture approval', fresh_unseen='NO',
            ))

    def test_other_cattle_disease_is_not_inferred_out_of_scope(self):
        self.rows[0]['disease_label'] = 'FOOT_AND_MOUTH'
        result = module.validate_manifest(self.rows, self.root)
        self.assertEqual(result[0]['scope_label'], 'IN_SCOPE')
        self.assertEqual(result[0]['disease_label'], 'FOOT_AND_MOUTH')
        self.assertNotIn('absolute_path', self.rows[0])

    def test_unresolved_is_review_only(self):
        self.rows[0].update(scope_label='UNRESOLVED', split='review')
        self.assertEqual(len(module.validate_manifest(self.rows, self.root)), 1)
        self.rows[0]['split'] = 'train'
        with self.assertRaises(ValueError):
            module.validate_manifest(self.rows, self.root)

    def test_quarantine_without_explicit_approval_is_not_training_data(self):
        self.rows[0]['origin_partition'] = 'QUARANTINE'
        with self.assertRaises(ValueError):
            module.validate_manifest(self.rows, self.root)
        self.rows[0]['reuse_approval_reference'] = 'explicit scope-only approval of these IDs'
        self.assertEqual(len(module.validate_manifest(self.rows, self.root)), 2)

    def test_excluded_requires_scope_only_reuse_approval(self):
        self.rows[0]['origin_partition'] = 'EXCLUDE'
        with self.assertRaises(ValueError):
            module.validate_manifest(self.rows, self.root)

    def test_disease_test_cannot_be_used_for_training(self):
        self.rows[0]['source_disease_split'] = 'test'
        with self.assertRaises(ValueError):
            module.validate_manifest(self.rows, self.root)

    def test_old_disease_dataset_cannot_be_fresh_holdout(self):
        self.rows[0].update(split='holdout', fresh_unseen='YES')
        with self.assertRaises(ValueError):
            module.validate_manifest(self.rows, self.root)

    def test_holdout_requires_declared_fresh_external_origin(self):
        self.rows[0].update(split='holdout', origin_partition='EXTERNAL', source_disease_split='NONE')
        with self.assertRaises(ValueError):
            module.validate_manifest(self.rows, self.root)
        self.rows[0]['fresh_unseen'] = 'YES'
        self.assertEqual(len(module.validate_manifest(self.rows, self.root)), 2)

    def test_missing_license_or_review_or_hash_is_rejected(self):
        for key in ('license', 'reviewer', 'reason', 'approval_reference', 'source_group', 'phash', 'sha256'):
            with self.subTest(key=key):
                rows = [dict(self.rows[0], **{key: ''})]
                with self.assertRaises(ValueError):
                    module.validate_manifest(rows, self.root)

    def test_changed_bytes_are_rejected(self):
        self.rows[0]['sha256'] = 'a' * 64
        with self.assertRaises(ValueError):
            module.validate_manifest(self.rows, self.root)

    def test_path_escape_and_absolute_path_are_rejected(self):
        for path in ('../0.png', str(self.root / '0.png'), 'C:/outside.png', 'images\\0.png'):
            with self.subTest(path=path), self.assertRaises(ValueError):
                module.validate_manifest([dict(self.rows[0], relative_path=path)], self.root)

    def test_source_or_manual_group_cannot_cross_splits(self):
        for key in ('source_group', 'group_id', 'cow_id', 'capture_id'):
            with self.subTest(key=key):
                rows = [dict(row, **{key: 'same'}) for row in self.rows]
                with self.assertRaises(ValueError):
                    module.validate_manifest(rows, self.root)

    def test_near_duplicate_evidence_cannot_cross_splits(self):
        self.rows[1]['phash'] = '000000000000000f'
        with self.assertRaises(ValueError):
            module.validate_manifest(self.rows, self.root)

    def test_unknown_near_duplicate_reference_is_rejected(self):
        self.rows[0]['near_duplicate_ids'] = 'missing'
        with self.assertRaises(ValueError):
            module.validate_manifest(self.rows, self.root)

    def test_duplicate_hash_or_id_is_rejected(self):
        with self.assertRaises(ValueError):
            module.validate_manifest([self.rows[0], self.rows[0]], self.root)

    def test_candidate_inventory_never_assigns_scope_or_train_split(self):
        source = [dict(self.rows[0], **{'class': 'healthy', 'source_group': 'source'})]
        candidates = module.review_candidates(source, 'QUARANTINE')
        self.assertEqual(candidates[0]['scope_label'], 'UNRESOLVED')
        self.assertEqual(candidates[0]['split'], 'review')
        self.assertEqual(candidates[0]['reviewer'], '')
        self.assertEqual(candidates[0]['reuse_approval_reference'], '')
        self.assertEqual(source[0]['scope_label'], 'IN_SCOPE')

    def test_inventory_keeps_disease_test_provenance_without_assigning_scope(self):
        source = dict(self.rows[0], split='')
        disease = dict(source, split='test', phash='0123456789abcdef')
        result = module.review_candidates([source], 'SCREENED_POOL', [disease])
        self.assertEqual(result[0]['source_disease_split'], 'test')
        self.assertEqual(result[0]['scope_label'], 'UNRESOLVED')
        self.assertEqual(result[0]['phash'], '0123456789abcdef')

    def test_missing_disease_lineage_does_not_claim_none(self):
        result = module.review_candidates([dict(self.rows[0], split='')], 'SCREENED_POOL')
        self.assertEqual(result[0]['source_disease_split'], 'UNKNOWN')

    def test_inventory_does_not_join_different_bytes(self):
        disease = dict(self.rows[0], sha256='a' * 64)
        with self.assertRaises(ValueError):
            module.review_candidates([self.rows[0]], 'SCREENED_POOL', [disease])


if __name__ == '__main__':
    unittest.main()
