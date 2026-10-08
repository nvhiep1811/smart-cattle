"""Independent tri-state expectations; model accuracy is not claimed by these fixtures."""
import importlib
import math
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
try:
    module = importlib.import_module('vision_scope_policy')
except ModuleNotFoundError:
    module = None


def cohort(positive=200, negative=200, split='holdout'):
    return [dict(image_id=str(i), sha256=f'{i:064x}', group_id=f'group-{i}',
                 scope_label='IN_SCOPE' if i < positive else 'OUT_OF_SCOPE',
                 subtype='CATTLE_SKIN_CLOSEUP' if i < 50 else 'OTHER',
                 score=0.9 if i < positive else 0.1, split=split, fresh_unseen='YES')
            for i in range(positive + negative)]


class ScopePolicyTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(module, 'Scope policy/evaluation tooling has not been implemented')

    def test_tri_state_equality_and_uncertain(self):
        self.assertEqual(module.decide(0.2, 0.2, 0.8), 'OUT_OF_SCOPE')
        self.assertEqual(module.decide(0.8, 0.2, 0.8), 'ACCEPTED')
        self.assertEqual(module.decide(0.5, 0.2, 0.8), 'UNCERTAIN')

    def test_invalid_score_or_thresholds_are_rejected(self):
        for score in (float('nan'), float('inf'), -0.1, 1.1, True):
            with self.subTest(score=score), self.assertRaises(ValueError):
                module.decide(score, 0.2, 0.8)
        for low, high in ((0.8, 0.2), (0.2, 0.2), (-0.1, 0.8), (0.2, math.nan)):
            with self.subTest(low=low, high=high), self.assertRaises(ValueError):
                module.decide(0.5, low, high)

    def test_valid_holdout_passes_and_reports_subtypes(self):
        report = module.evaluate_gate(cohort(), 0.2, 0.8)
        self.assertTrue(report['meets_release_criteria'])
        self.assertEqual(report['in_scope']['ACCEPTED'], 200)
        self.assertEqual(report['out_of_scope']['OUT_OF_SCOPE'], 200)
        self.assertEqual(report['skin_closeup']['total'], 50)
        self.assertGreater(report['in_scope']['accepted_ci95'][0], 0.98)
        self.assertLess(report['out_of_scope']['accepted_ci95'][1], 0.02)

    def test_sample_size_does_not_become_an_accuracy_claim(self):
        report = module.evaluate_gate(cohort(10, 10), 0.2, 0.8)
        self.assertFalse(report['meets_release_criteria'])

    def test_development_results_never_approve_enforcement(self):
        report = module.evaluate_gate(cohort(split='val'), 0.2, 0.8)
        self.assertFalse(report['meets_release_criteria'])

    def test_holdout_already_seen_is_rejected(self):
        rows = cohort()
        rows[0]['fresh_unseen'] = 'NO'
        with self.assertRaises(ValueError):
            module.evaluate_gate(rows, 0.2, 0.8)

    def test_invalid_acceptance_over_five_percent_fails(self):
        rows = cohort()
        for row in rows[200:211]:
            row['score'] = 0.95
        self.assertFalse(module.evaluate_gate(rows, 0.2, 0.8)['meets_release_criteria'])

    def test_closeup_failure_is_not_hidden_by_aggregate(self):
        rows = cohort()
        for row in rows[:6]:
            row['score'] = 0.5
        report = module.evaluate_gate(rows, 0.2, 0.8)
        self.assertEqual(report['in_scope']['ACCEPTED'], 194)
        self.assertFalse(report['meets_release_criteria'])

    def test_wilson_zero_and_all_successes_are_finite(self):
        self.assertEqual(module.wilson95(0, 0), None)
        low, high = module.wilson95(0, 10)
        self.assertAlmostEqual(low, 0.0)
        self.assertAlmostEqual(high, 0.2775328, places=6)
        low, high = module.wilson95(10, 10)
        self.assertAlmostEqual(low, 0.7224672, places=6)
        self.assertAlmostEqual(high, 1.0)

    def test_selector_uses_validation_only_and_is_deterministic(self):
        rows = cohort(split='val')
        result = module.select_thresholds(rows)
        self.assertLess(result['low'], result['high'])
        self.assertEqual(module.decide(0.1, result['low'], result['high']), 'OUT_OF_SCOPE')
        self.assertEqual(module.decide(0.9, result['low'], result['high']), 'ACCEPTED')
        self.assertEqual(result, module.select_thresholds(list(reversed(rows))))
        with self.assertRaises(ValueError):
            module.select_thresholds(cohort())

    def test_selector_refuses_overlapping_classes_or_missing_closeups(self):
        rows = cohort(split='val')
        for row in rows:
            row['score'] = 0.5
        with self.assertRaises(ValueError):
            module.select_thresholds(rows)
        rows = cohort(split='val')
        for row in rows:
            row['subtype'] = 'OTHER'
        with self.assertRaises(ValueError):
            module.select_thresholds(rows)

    def test_duplicate_ids_mixed_split_unresolved_or_nan_are_rejected(self):
        rows = cohort()
        for field, value in (('image_id', '1'), ('score', math.nan), ('scope_label', 'UNRESOLVED'), ('split', 'val')):
            with self.subTest(field=field):
                changed = [dict(row) for row in rows]
                changed[0][field] = value
                with self.assertRaises(ValueError):
                    module.evaluate_gate(changed, 0.2, 0.8)


if __name__ == '__main__':
    unittest.main()
