"""Baseline schedule and reports must preserve honest development evidence."""
import json
from pathlib import Path
import tempfile
import unittest

import vision_scope_training as training


def scored(image_id, label, score, split, subtype='CATTLE_CONTEXT'):
    return {'image_id': image_id, 'scope_label': label, 'score': score,
            'split': split, 'subtype': subtype, 'fresh_unseen': 'NO'}


class ScopeTrainingTest(unittest.TestCase):
    def test_random_backbone_is_trainable_from_first_epoch(self):
        phases = training.training_schedule(False, 2, 8)
        self.assertEqual(phases, [{'epochs': 10, 'freeze_backbone': False, 'lr': 1e-3}])

    def test_transfer_learning_freezes_only_pretrained_head_phase(self):
        phases = training.training_schedule(True, 2, 8)
        self.assertEqual(phases, [{'epochs': 2, 'freeze_backbone': True, 'lr': 1e-3},
                                  {'epochs': 8, 'freeze_backbone': False, 'lr': 1e-4}])

    def test_schedule_rejects_nonpositive_or_noninteger_budget(self):
        for head, fine in ((0, 8), (2, -1), (True, 8), (2, 1.5)):
            with self.subTest(head=head, fine=fine), self.assertRaises(ValueError):
                training.training_schedule(False, head, fine)

    def test_failed_validation_preserves_scores_and_never_reads_test(self):
        rows = [scored('positive', 'IN_SCOPE', .1, 'val', 'CATTLE_SKIN_CLOSEUP'),
                scored('negative', 'OUT_OF_SCOPE', .9, 'val')]
        def forbidden_test():
            self.fail('Test cannot be used after failed validation selection')
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            with self.assertRaises(ValueError):
                training.write_development_reports(root, rows, forbidden_test, 'a' * 64, 'b' * 64)
            self.assertEqual(json.loads((root / 'validation-scores.json').read_text()), rows)
            failure = json.loads((root / 'policy-selection-failure.json').read_text())
            self.assertEqual(failure['status'], 'VALIDATION_GOALS_NOT_MET')
            self.assertFalse((root / 'scope-gate.policy.json').exists())
            self.assertFalse((root / 'development-test-report.json').exists())

    def test_development_test_runs_after_policy_lock_without_selecting_again(self):
        validation = [scored('val-skin', 'IN_SCOPE', .9, 'val', 'CATTLE_SKIN_CLOSEUP'),
                      scored('val-out', 'OUT_OF_SCOPE', .1, 'val')]
        test = [scored('test-skin', 'IN_SCOPE', .05, 'test', 'CATTLE_SKIN_CLOSEUP'),
                scored('test-out', 'OUT_OF_SCOPE', .95, 'test')]
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            observed_policy = []
            def score_test():
                observed_policy.append((root / 'scope-gate.policy.json').read_bytes())
                return test
            policy = training.write_development_reports(root, validation, score_test, 'a' * 64, 'b' * 64)
            self.assertEqual(len(observed_policy), 1)
            self.assertEqual((root / 'scope-gate.policy.json').read_bytes(), observed_policy[0])
            self.assertEqual(policy['selection_cohort'], 'val')
            self.assertEqual(policy['model_sha256'], 'a' * 64)
            report = json.loads((root / 'development-test-report.json').read_text())
            self.assertEqual(report['cohort'], 'test')
            self.assertFalse(report['meets_rate_criteria'])
            self.assertFalse(report['meets_release_criteria'])
            self.assertEqual(report['blocked_in_scope_ids'], ['test-skin'])
            self.assertEqual(report['false_accepted_out_of_scope_ids'], ['test-out'])
            self.assertEqual(json.loads((root / 'development-test-scores.json').read_text()), test)

    def test_report_boundary_rejects_holdout_or_mixed_test_cohort(self):
        validation = [scored('v-in', 'IN_SCOPE', .9, 'val', 'CATTLE_SKIN_CLOSEUP'),
                      scored('v-out', 'OUT_OF_SCOPE', .1, 'val')]
        for split in ('val', 'holdout'):
            with self.subTest(split=split), tempfile.TemporaryDirectory() as folder:
                with self.assertRaises(ValueError):
                    training.write_development_reports(Path(folder), validation,
                        lambda: [scored('wrong', 'OUT_OF_SCOPE', .1, split)], 'a' * 64, 'b' * 64)

    def test_invalid_validation_has_safe_evidence_without_exporting_policy(self):
        cases = ([], [scored('wrong', 'OUT_OF_SCOPE', .1, 'test')],
                 [scored('nan', 'IN_SCOPE', float('nan'), 'val')],
                 [scored('infinite', 'OUT_OF_SCOPE', float('inf'), 'val')])
        def forbidden_test():
            self.fail('Invalid validation must not score test')
        for rows in cases:
            with self.subTest(rows=rows), tempfile.TemporaryDirectory() as folder:
                root = Path(folder)
                with self.assertRaises(ValueError):
                    training.write_development_reports(root, rows, forbidden_test, 'a' * 64, 'b' * 64)
                failure = json.loads((root / 'policy-selection-failure.json').read_text())
                self.assertEqual(failure['status'], 'INVALID_VALIDATION_DATA')
                self.assertNotIn('NaN', json.dumps(failure))
                self.assertFalse((root / 'scope-gate.policy.json').exists())
                self.assertFalse((root / 'validation-scores.json').exists())


if __name__ == '__main__':
    unittest.main()
