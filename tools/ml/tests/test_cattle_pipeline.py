"""Behavioral checks without training, downloads or GPU dependencies."""
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import unittest

import numpy as np

ROOT = Path(__file__).resolve().parents[3]
MODULE = ROOT / 'tools/ml/cattle_pipeline.py'


class NotebookSyntaxTest(unittest.TestCase):
    def test_every_python_cell_compiles(self):
        for name in ('SkinDiseaseDiagnosis_FINAL.ipynb', 'SmartCattle_ModelBenchmark_5Models.ipynb'):
            notebook = json.loads((ROOT / 'tools/ml/notebooks' / name).read_text(encoding='utf-8'))
            for index, cell in enumerate(notebook['cells']):
                if cell['cell_type'] == 'code':
                    with self.subTest(notebook=name, cell=index):
                        try:
                            compile(''.join(cell['source']), f'{name}:cell{index}', 'exec')
                        except SyntaxError as error:
                            self.fail(str(error))

    def test_embedded_protocol_runs_without_training_or_downloads(self):
        for name in ('SkinDiseaseDiagnosis_FINAL.ipynb', 'SmartCattle_ModelBenchmark_5Models.ipynb'):
            notebook = json.loads((ROOT / 'tools/ml/notebooks' / name).read_text(encoding='utf-8'))
            shared = [cell for cell in notebook['cells'] if 'shared-protocol' in cell['metadata'].get('tags', [])]
            self.assertEqual(len(shared), 1)
            namespace = {}
            exec(compile(''.join(shared[0]['source']), name, 'exec'), namespace)
            result = namespace['select_threshold']([0, 0, 1, 1], [.01, .02, .03, .04], 1.0)
            self.assertEqual(result['metrics']['confusion_matrix'], [[2, 0], [0, 2]])


class PipelineTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if MODULE.exists():
            spec = importlib.util.spec_from_file_location('cattle_pipeline', MODULE)
            cls.pipeline = importlib.util.module_from_spec(spec)
            sys.modules[spec.name] = cls.pipeline
            spec.loader.exec_module(cls.pipeline)

    def setUp(self):
        self.assertTrue(MODULE.exists(), 'Shared, testable notebook evaluation protocol is missing')
        self.p = self.pipeline

    def test_threshold_search_includes_values_below_old_grid(self):
        result = self.p.select_threshold([0, 0, 1, 1], [0.001, 0.002, 0.01, 0.02], 1.0)
        self.assertEqual(result['metrics']['recall_lsd'], 1.0)
        self.assertEqual(result['metrics']['specificity'], 1.0)
        self.assertTrue(result['target_met'])

    def test_threshold_is_between_scores_not_on_a_validation_score(self):
        result = self.p.select_threshold([0, 0, 1, 1], [.01, .02, .03, .04], 1.0)
        self.assertGreater(result['threshold'], .02)
        self.assertLess(result['threshold'], .03)

    def test_invalid_model_scores_fail_closed(self):
        for scores in ([0.1, float('nan')], [0.1, float('inf')], [0.1, 1.1]):
            with self.subTest(scores=scores), self.assertRaises(ValueError):
                self.p.select_threshold([0, 1], scores)

    def test_checkpoint_selection_can_prefer_finetuning(self):
        head = self.p.select_threshold([0, 0, 1, 1], [0.8, 0.9, 0.5, 0.6], 1.0)
        fine = self.p.select_threshold([0, 0, 1, 1], [0.1, 0.2, 0.7, 0.8], 1.0)
        self.assertGreater(self.p.selection_key(fine), self.p.selection_key(head))

    def test_checkpoint_selection_can_retain_head(self):
        head = self.p.select_threshold([0, 0, 1, 1], [0.1, 0.2, 0.7, 0.8], 1.0)
        fine = self.p.select_threshold([0, 0, 1, 1], [0.8, 0.9, 0.5, 0.6], 1.0)
        self.assertGreater(self.p.selection_key(head), self.p.selection_key(fine))

    def test_macro_f1_counts_both_classes(self):
        result = self.p.binary_metrics([0, 0, 1, 1], [0.1, 0.9, 0.8, 0.7], 0.5)
        self.assertAlmostEqual(result['f1_macro'], (2/3 + 4/5)/2)
        self.assertEqual(result['confusion_matrix'], [[1, 1], [0, 2]])

    def test_review_is_required_for_unflagged_images_too(self):
        rows = [{'image_id': 'a', 'sha256': 'x', 'relative_path': 'healthy/a.jpg', 'label': 0}]
        with self.assertRaises(ValueError):
            self.p.apply_review(rows, [], 'snapshot')

    def test_review_for_old_snapshot_is_not_accepted(self):
        rows = [{'image_id': 'a', 'sha256': 'x', 'relative_path': 'healthy/a.jpg', 'label': 0}]
        decisions = [{'image_id': 'a', 'snapshot': 'old', 'decision': 'KEEP',
                      'verified_label': '0', 'reason': 'domain and label checked', 'reviewer': 'vet'}]
        with self.assertRaises(ValueError):
            self.p.apply_review(rows, decisions, 'new')

    def test_explicit_review_can_correct_label_and_quarantine(self):
        rows = [{'image_id': 'a', 'sha256': 'x', 'relative_path': 'healthy/a.jpg', 'label': 0},
                {'image_id': 'b', 'sha256': 'y', 'relative_path': 'lumpy/b.jpg', 'label': 1}]
        decisions = [{'image_id': 'a', 'snapshot': 'v', 'decision': 'KEEP', 'accepted_label': '1',
                      'label_basis': 'EXPERT_CONFIRMED', 'clinical_label_verified': 'YES',
                      'label_evidence': 'Synthetic expert assessment fixture',
                      'reason': 'confirmed LSD', 'reviewer': 'vet', 'cow_id': 'cow-1'},
                     {'image_id': 'b', 'snapshot': 'v', 'decision': 'QUARANTINE',
                      'verified_label': '', 'reason': 'uncertain', 'reviewer': 'vet'}]
        kept = self.p.apply_review(rows, decisions, 'v')
        self.assertEqual(len(kept), 1)
        self.assertEqual(kept[0]['label'], 1)
        self.assertEqual(kept[0]['cow_id'], 'cow-1')

    def test_near_duplicates_across_labels_share_group(self):
        rows = [{'image_id': 'a', 'sha256': 'x', 'label': 0, 'source_group': 'source-a'},
                {'image_id': 'b', 'sha256': 'y', 'label': 1, 'source_group': 'source-b'}]
        grouped = self.p.group_images(rows, [('a', 'b')])
        self.assertEqual(grouped[0]['group_id'], grouped[1]['group_id'])

    def test_same_cow_is_grouped_even_without_duplicate_images(self):
        rows = [{'image_id': 'a', 'sha256': 'x', 'cow_id': 'cow-1'},
                {'image_id': 'b', 'sha256': 'y', 'cow_id': 'cow-1'},
                {'image_id': 'c', 'sha256': 'z', 'cow_id': 'cow-2'}]
        grouped = self.p.group_images(rows, [])
        self.assertEqual(grouped[0]['group_id'], grouped[1]['group_id'])
        self.assertNotEqual(grouped[0]['group_id'], grouped[2]['group_id'])

    def test_known_farm_ids_namespace_local_cow_ids(self):
        rows = [{'image_id': 'a', 'sha256': 'x', 'cow_id': '1', 'farm_id': 'north'},
                {'image_id': 'b', 'sha256': 'y', 'cow_id': '1', 'farm_id': 'south'}]
        grouped = self.p.group_images(rows, [])
        self.assertNotEqual(grouped[0]['group_id'], grouped[1]['group_id'])

    def test_group_overlap_between_splits_is_rejected(self):
        rows = [{'image_id': 'a', 'sha256': 'x', 'group_id': 'g', 'label': 0, 'split': 'train'},
                {'image_id': 'b', 'sha256': 'y', 'group_id': 'g', 'label': 1, 'split': 'test'}]
        with self.assertRaises(ValueError):
            self.p.validate_splits(rows)

    def test_hash_overlap_between_splits_is_rejected(self):
        rows = [{'image_id': 'a', 'sha256': 'x', 'group_id': 'g1', 'label': 0, 'split': 'train'},
                {'image_id': 'b', 'sha256': 'x', 'group_id': 'g2', 'label': 1, 'split': 'test'}]
        with self.assertRaises(ValueError):
            self.p.validate_splits(rows)

    def test_fingerprint_ignores_local_absolute_root_not_labels(self):
        rows = [{'image_id': 'a', 'sha256': 'x', 'relative_path': 'a.jpg', 'label': 0,
                 'group_id': 'g', 'split': 'train', 'path': 'D:/a.jpg'}]
        moved = [{**rows[0], 'path': '/content/a.jpg'}]
        relabelled = [{**rows[0], 'label': 1}]
        self.assertEqual(self.p.manifest_digest(rows), self.p.manifest_digest(moved))
        self.assertNotEqual(self.p.manifest_digest(rows), self.p.manifest_digest(relabelled))

    def test_exif_is_applied_before_center_crop(self):
        from PIL import Image, ImageOps
        with Image.new('RGB', (300, 500)) as image:
            image.paste((255, 0, 0), (0, 0, 150, 500))
            image.getexif()[274] = 6
            corrected = ImageOps.exif_transpose(image)
            np.testing.assert_array_equal(self.p.preprocess_image(image), self.p.preprocess_image(corrected))

    def test_auc_handles_tied_predictions(self):
        result = self.p.ranking_metrics([0, 1, 0, 1], [0.5, 0.5, 0.5, 0.5])
        self.assertEqual(result['roc_auc'], 0.5)
        self.assertEqual(result['pr_auc_average_precision'], 0.5)

    def test_review_rejects_mislabelled_identical_bytes_at_freeze(self):
        # Review is explicit, but conflicting decisions must still fail before splitting.
        rows = [{'image_id': 'a', 'sha256': 'same', 'label': 0},
                {'image_id': 'b', 'sha256': 'same', 'label': 1}]
        with self.assertRaises(ValueError):
            self.p.deduplicate_reviewed(rows)

    def test_new_holdout_cannot_reuse_training_bytes(self):
        development = [{'image_id': 'a', 'sha256': 'same', 'group_id': 'g1'}]
        external = [{'image_id': 'b', 'sha256': 'same', 'group_id': 'g2'}]
        with self.assertRaises(ValueError):
            self.p.validate_external_holdout(development, external)

    def test_cluster_intervals_are_reproducible(self):
        labels, scores, groups = [0, 1, 0, 1], [.1, .8, .9, .7], ['a', 'a', 'b', 'b']
        first = self.p.grouped_intervals(labels, scores, groups, .5, repetitions=50, seed=1)
        second = self.p.grouped_intervals(labels, scores, groups, .5, repetitions=50, seed=1)
        self.assertEqual(first, second)
        self.assertEqual(first['groups'], 2)
        self.assertEqual(first['ci95']['recall_lsd'], [1.0, 1.0])

    def test_lock_loading_detects_image_changed_after_review(self):
        from PIL import Image
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)/'images'
            root.mkdir()
            output = Path(directory)/'audit'
            rows, decisions = [], []
            for role in ('train', 'val', 'test'):
                for label in (0, 1):
                    filename = f'{role}-{label}.png'
                    with Image.new('RGB', (8, 8), (label*100, len(rows), 50)) as image:
                        image.save(root/filename)
                    rows.append({'image_id': filename, 'relative_path': filename,
                                 'sha256': self.p.file_digest(root/filename), 'label': label,
                                 'group_id': filename, 'split': role})
                    decisions.append({'image_id': filename, 'decision': 'KEEP'})
            self.p.write_csv(output/'dataset_manifest_split.csv', rows)
            self.p.write_csv(output/'review_decisions.csv', decisions)
            self.p.write_json(output/'dataset_lock.json',
                {'manifest_hash': self.p.manifest_digest(rows), 'protocol_hash': self.p.digest_json(self.p.PROTOCOL),
                 'review_hash': self.p.digest_json(sorted(decisions, key=lambda row: row['image_id']))})
            loaded, _ = self.p.load_locked_dataset(root, output)
            self.assertEqual(len(loaded), 6)
            with Image.new('RGB', (8, 8), 'black') as replacement:
                replacement.save(root/'train-0.png')
            with self.assertRaises(ValueError):
                self.p.load_locked_dataset(root, output)


if __name__ == '__main__':
    unittest.main()
