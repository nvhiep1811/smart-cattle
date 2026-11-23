"""Accepted research labels must never imply clinical confirmation."""
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[3]
spec = importlib.util.spec_from_file_location('research_pipeline', ROOT/'tools/ml/cattle_pipeline.py')
p = importlib.util.module_from_spec(spec)
spec.loader.exec_module(p)


class ResearchLabelTest(unittest.TestCase):
    def setUp(self):
        self.rows = [{'image_id': 'a', 'sha256': 'x', 'relative_path': 'healthy/a.png', 'label': 0}]
        self.decision = {'image_id': 'a', 'snapshot': 'v', 'decision': 'KEEP',
                         'accepted_label': '0', 'label_basis': 'DATASET_SOURCE_WEAK_LABEL',
                         'clinical_label_verified': 'NO', 'label_evidence': 'Kaggle healthy folder',
                         'reason': 'Source label accepted for research, not clinical verification',
                         'reviewer': 'project owner approval'}

    def test_source_label_is_usable_without_clinical_confirmation(self):
        kept = p.apply_review(self.rows, [self.decision], 'v')
        self.assertEqual(kept[0]['label'], 0)
        self.assertEqual(kept[0]['dataset_label'], 0)
        self.assertEqual(kept[0]['accepted_label'], 0)
        self.assertEqual(kept[0]['clinical_label_verified'], 'NO')
        self.assertEqual(kept[0]['label_basis'], 'DATASET_SOURCE_WEAK_LABEL')

    def test_weak_label_cannot_claim_expert_confirmation_or_change_source_label(self):
        for update in ({'clinical_label_verified': 'YES'}, {'accepted_label': '1'},
                       {'verified_label': '0'}, {'label_basis': ''}, {'label_evidence': ''}):
            with self.subTest(update=update), self.assertRaises(ValueError):
                p.apply_review(self.rows, [{**self.decision, **update}], 'v')

    def test_expert_adjudication_is_an_explicit_separate_label_basis(self):
        decision = {**self.decision, 'accepted_label': '1', 'label_basis': 'EXPERT_CONFIRMED',
                    'clinical_label_verified': 'YES', 'label_evidence': 'Expert assessment record',
                    'reason': 'Expert adjudicated LSD', 'reviewer': 'fixture veterinarian'}
        kept = p.apply_review(self.rows, [decision], 'v')
        self.assertEqual(kept[0]['label'], 1)
        self.assertEqual(kept[0]['dataset_label'], 0)
        self.assertEqual(kept[0]['clinical_label_verified'], 'YES')
        with self.assertRaises(ValueError):
            p.apply_review(self.rows, [{**decision, 'clinical_label_verified': 'NO'}], 'v')

    def test_legacy_verified_only_decision_is_not_silently_promoted(self):
        legacy = {'image_id': 'a', 'snapshot': 'v', 'decision': 'KEEP', 'verified_label': '0',
                  'reason': 'Old review schema', 'reviewer': 'old notebook'}
        with self.assertRaises(ValueError):
            p.apply_review(self.rows, [legacy], 'v')

    def test_pending_stale_and_quarantined_rows_cannot_become_training_images(self):
        for update in ({'decision': 'PENDING'}, {'snapshot': 'old'}, {'accepted_label': ''},
                       {'decision': 'QUARANTINE'}, {'decision': 'EXCLUDE'}):
            with self.subTest(update=update), self.assertRaises(ValueError):
                p.apply_review(self.rows, [{**self.decision, **update}], 'v')

    def test_label_provenance_is_bound_to_manifest_not_machine_path(self):
        row = {**self.rows[0], 'group_id': 'g', 'split': 'train', 'accepted_label': 0,
               'dataset_label': 0, 'label_basis': 'DATASET_SOURCE_WEAK_LABEL',
               'clinical_label_verified': 'NO', 'label_evidence': 'Source folder'}
        for update in ({'label_basis': 'EXPERT_CONFIRMED'}, {'clinical_label_verified': 'YES'},
                       {'dataset_label': 1}, {'accepted_label': 1}, {'label_evidence': 'Changed'}):
            with self.subTest(update=update):
                self.assertNotEqual(p.manifest_digest([row]), p.manifest_digest([{**row, **update}]))
        self.assertEqual(p.manifest_digest([row]), p.manifest_digest([{**row, 'path': '/content/a.png'}]))

    def test_both_embedded_notebooks_preserve_weak_label_provenance(self):
        for name in ('SkinDiseaseDiagnosis_FINAL.ipynb', 'SmartCattle_ModelBenchmark_5Models.ipynb'):
            nb = json.loads((ROOT/'tools/ml/notebooks'/name).read_text(encoding='utf-8'))
            cell = next(c for c in nb['cells'] if 'shared-protocol' in c['metadata'].get('tags', []))
            namespace = {}
            exec(compile(''.join(cell['source']), name, 'exec'), namespace)
            kept = namespace['apply_review'](self.rows, [self.decision], 'v')
            self.assertEqual(kept[0]['clinical_label_verified'], 'NO')
            self.assertEqual(kept[0]['label_basis'], 'DATASET_SOURCE_WEAK_LABEL')


class FrozenResearchTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.base = Path(self.temp.name)
        self.root, self.output = self.base/'images', self.base/'audit'
        for index in range(30):
            folder = self.root/('healthy', 'lumpy')[index % 2]
            folder.mkdir(parents=True, exist_ok=True)
            pixels = np.random.default_rng(index).integers(0, 256, (64, 64, 3), dtype=np.uint8)
            with Image.fromarray(pixels) as image:
                image.save(folder/f'cow-{index}.png')
        self.rows = p.audit_dataset(self.root, self.output, phash_distance=0)

    def accept_and_freeze(self):
        snapshot = json.loads((self.output/'snapshot.json').read_text())['snapshot']
        decisions = [{'image_id': row['image_id'], 'snapshot': snapshot, 'decision': 'KEEP',
                      'accepted_label': str(row['label']), 'label_basis': 'DATASET_SOURCE_WEAK_LABEL',
                      'clinical_label_verified': 'NO', 'label_evidence': 'Synthetic fixture folder',
                      'reason': 'Research-only fixture', 'reviewer': 'test fixture'} for row in self.rows]
        p.write_csv(self.output/'review_decisions.csv', decisions)
        p.freeze_dataset(self.root, self.output)
        return decisions

    def test_audit_leaves_source_labels_unaccepted(self):
        decisions = p.read_csv(self.output/'review_decisions.csv')
        self.assertTrue(all(row.get('accepted_label') == '' and row.get('label_basis') == '' and
                            row.get('clinical_label_verified') == 'NO' for row in decisions))
        with self.assertRaises(ValueError):
            p.freeze_dataset(self.root, self.output)
        self.assertFalse((self.output/'dataset_lock.json').exists())

    def test_frozen_portable_split_retains_all_research_only_labels(self):
        self.accept_and_freeze()
        rows, lock = p.load_locked_dataset(self.root, self.output)
        self.assertEqual(len(rows), 30)
        self.assertTrue(all(row['clinical_label_verified'] == 'NO' and
                            row['label_basis'] == 'DATASET_SOURCE_WEAK_LABEL' for row in rows))
        self.assertEqual(lock['label_counts'], {'DATASET_SOURCE_WEAK_LABEL': 30, 'EXPERT_CONFIRMED': 0})
        self.assertEqual(lock['test_status'], 'previously_exposed_dataset; development evaluation only')
        for left, right in (('train', 'val'), ('train', 'test'), ('val', 'test')):
            self.assertTrue({r['group_id'] for r in rows if r['split'] == left}.isdisjoint(
                            {r['group_id'] for r in rows if r['split'] == right}))

    def test_refreeze_cannot_replace_review_provenance_of_existing_lock(self):
        decisions = self.accept_and_freeze()
        before = (self.output/'dataset_lock.json').read_bytes()
        p.freeze_dataset(self.root, self.output)  # Identical rerun is allowed.
        decisions[0]['reason'] = 'Different approval provenance'
        p.write_csv(self.output/'review_decisions.csv', decisions)
        with self.assertRaises(ValueError):
            p.freeze_dataset(self.root, self.output)
        self.assertEqual((self.output/'dataset_lock.json').read_bytes(), before)

    def test_audit_cannot_reset_existing_frozen_split(self):
        self.accept_and_freeze()
        before = (self.output/'snapshot.json').read_bytes()
        with self.assertRaises(ValueError):
            p.audit_dataset(self.root, self.output, phash_distance=4)
        self.assertEqual((self.output/'snapshot.json').read_bytes(), before)


if __name__ == '__main__':
    unittest.main()
