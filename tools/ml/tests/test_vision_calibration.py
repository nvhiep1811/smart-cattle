import importlib
import math
import csv
import hashlib
import json
import sys
import tempfile
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).parents[1]))
try:
    calibration = importlib.import_module('vision_calibration')
except ModuleNotFoundError as exc:
    if exc.name != 'vision_calibration':
        raise
    calibration = None


class CalibrationTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(calibration, 'Offline calibration tooling is not implemented')

    def test_unit_temperature_preserves_probability_and_invalid_numbers_fail(self):
        logits = np.array([[0., math.log(3)], [math.log(3), 0.]])
        np.testing.assert_allclose(calibration.temperature_scores(logits, 1.), [.75, .25])
        for temperature in (0., -1., float('nan'), float('inf')):
            with self.assertRaises(ValueError):
                calibration.temperature_scores(logits, temperature)
        for bad in (np.zeros((2, 3)), np.array([[0., float('nan')]]), np.empty((0, 2)),
                    np.array([[-1e308, 1e308]])):
            with self.assertRaises(ValueError):
                calibration.temperature_scores(bad, 1.)

    def test_fit_reduces_overconfidence_nll_without_using_evaluation(self):
        logits = np.array([[0., 4.], [0., 4.], [4., 0.], [4., 0.]])
        fit = calibration.fit_temperature(logits, np.array([1, 0, 0, 1]))
        self.assertGreater(fit['temperature'], 1.)
        self.assertLess(fit['nll_after'], fit['nll_before'])
        self.assertTrue(math.isfinite(fit['temperature']))
        self.assertTrue(fit['boundary_hit'])
        for labels in (np.array([1, 1, 1, 1]), np.array([1, 0, 0]), np.array([1., .5, 0., 1.])):
            with self.assertRaises(ValueError):
                calibration.fit_temperature(logits, labels)

    def test_risk_coverage_retains_false_negative_and_exposes_empty_denominator(self):
        rows = [dict(disease_label='LSD', predicted_label='HEALTHY', confidence=99.),
                dict(disease_label='HEALTHY', predicted_label='HEALTHY', confidence=50.)]
        curve = calibration.risk_coverage(rows, cutoffs=[0., 80., 100.])
        self.assertEqual(curve[1]['retained'], 1)
        self.assertEqual(curve[1]['false_negative_retained'], 1)
        self.assertEqual(curve[1]['errors_total'], 1)
        self.assertEqual(curve[1]['coverage'], .5)
        self.assertIsNone(curve[2]['risk_retained'])
        with self.assertRaises(ValueError):
            calibration.risk_coverage([dict(rows[0], disease_label='OTHER')], cutoffs=[0.])

    def test_evaluation_keeps_threshold_label_parity_and_excludes_other_diseases(self):
        rows = [dict(image_id='1', group_id='g1', disease_label='LSD', logit_healthy=0., logit_lsd=.4),
                dict(image_id='2', group_id='g2', disease_label='HEALTHY', logit_healthy=.4, logit_lsd=0.)]
        report = calibration.evaluate_calibration(rows, temperature=2., raw_threshold=.6)
        self.assertTrue(report['label_parity'])
        self.assertEqual(report['raw']['confusion_matrix'], [[1, 0], [1, 0]])
        self.assertEqual(report['raw']['confusion_matrix'], report['calibrated']['confusion_matrix'])
        self.assertEqual(sum(b['count'] for b in report['raw']['reliability']), 2)
        self.assertIsNone(report['intervals']['ci95'])
        with self.assertRaises(ValueError):
            calibration.evaluate_calibration([dict(rows[0], disease_label='OTHER')], temperature=2., raw_threshold=.6)

    def test_manifest_approval_hash_paths_and_all_overlap_channels(self):
        import hashlib
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            rows = []
            for i, label in enumerate(('HEALTHY', 'LSD')):
                path = root / f'{i}.png'
                path.write_bytes(bytes([i]))
                rows.append(dict(image_id=str(i), relative_path=path.name,
                    sha256=hashlib.sha256(path.read_bytes()).hexdigest(), phash=('0'*16 if i == 0 else 'f'*16),
                    group_id=f'g{i}', source_group=f's{i}', partition='calibration', disease_label=label,
                    label_provenance='RESEARCH', source_reference='fixture', license_reference='fixture',
                    reviewer='fixture', approval_reference='fixture'))
            self.assertEqual(len(calibration.validate_cohorts(rows, development=[], root=root)), 2)
            for key, value in (('approval_reference', ''), ('sha256', 'a'*64), ('relative_path', '../escape'),
                               ('disease_label', 'OTHER'), ('phash', 'invalid')):
                with self.assertRaises(ValueError, msg=key):
                    calibration.validate_cohorts([dict(rows[0], **{key: value}), rows[1]], development=[], root=root)
            for key in ('sha256', 'group_id', 'source_group', 'phash'):
                dev = dict(image_id='dev', sha256='b'*64, group_id='dev', source_group='dev', phash='a'*16)
                dev[key] = rows[0][key]
                with self.assertRaises(ValueError, msg=key):
                    calibration.validate_cohorts(rows, development=[dev], root=root)
            same_group = [dict(rows[0], partition='evaluation'), dict(rows[1], group_id='g0')]
            with self.assertRaises(ValueError):
                calibration.validate_cohorts(same_group, development=[], root=root)

    def test_saturated_probabilities_preserve_raw_confusion_and_bootstrap_recall(self):
        rows = [dict(image_id=str(i), group_id=f'g{i}', disease_label=label,
                     logit_healthy=0., logit_lsd=logit)
                for i, (label, logit) in enumerate((('LSD', .38), ('HEALTHY', -.38),
                                                   ('LSD', .38), ('HEALTHY', -.38)))]
        report = calibration.evaluate_calibration(rows, temperature=.01, raw_threshold=.6)
        self.assertTrue(report['label_parity'])
        self.assertEqual(report['raw']['confusion_matrix'], [[2, 0], [2, 0]])
        self.assertEqual(report['calibrated']['confusion_matrix'], [[2, 0], [2, 0]])
        self.assertEqual(report['intervals']['ci95']['recall_lsd'], [0., 0.])
        self.assertNotEqual(report['raw']['brier_score'], report['calibrated']['brier_score'])

    def test_csv_missing_trailing_provenance_values_are_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            rows = []
            for i, label in enumerate(('HEALTHY', 'LSD')):
                path = root / f'{i}.png'
                path.write_bytes(bytes([i]))
                rows.append(dict(image_id=str(i), relative_path=path.name,
                    sha256=hashlib.sha256(path.read_bytes()).hexdigest(), phash=str(i)*16,
                    group_id=f'g{i}', source_group=f's{i}', partition='calibration', disease_label=label,
                    label_provenance='RESEARCH', source_reference='fixture', license_reference='fixture',
                    reviewer='fixture', approval_reference='fixture'))
            manifest = root / 'truncated.csv'
            with manifest.open('w', newline='') as stream:
                writer = csv.writer(stream)
                writer.writerow(list(calibration.REQUIRED))
                writer.writerow([rows[0][key] for key in calibration.REQUIRED[:-1]])
                writer.writerow([rows[1][key] for key in calibration.REQUIRED])
            with manifest.open(newline='') as stream:
                malformed = list(csv.DictReader(stream))
            self.assertIsNone(malformed[0]['approval_reference'])
            with self.assertRaises(ValueError):
                calibration.validate_cohorts(malformed, development=[], root=root)
            for field in calibration.REQUIRED:
                with self.subTest(field=field), self.assertRaises(ValueError):
                    calibration.validate_cohorts([dict(rows[0], **{field: None}), rows[1]], development=[], root=root)

    def test_development_missing_source_identity_is_data_pending(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            rows = []
            for i, label in enumerate(('HEALTHY', 'LSD')):
                path = root / f'{i}.png'
                path.write_bytes(bytes([i]))
                rows.append(dict(image_id=str(i), relative_path=path.name,
                    sha256=hashlib.sha256(path.read_bytes()).hexdigest(), phash=str(i)*16,
                    group_id=f'g{i}', source_group=f's{i}', partition='calibration', disease_label=label,
                    label_provenance='RESEARCH', source_reference='fixture', license_reference='fixture',
                    reviewer='fixture', approval_reference='fixture'))
            dev = dict(sha256='b'*64, group_id='dev', phash='a'*16)
            for missing in ({}, {'source_group': ''}, {'source_group': None}):
                with self.subTest(missing=missing), self.assertRaisesRegex(ValueError, 'DATA_PENDING'):
                    calibration.validate_cohorts(rows, development=[dict(dev, **missing)], root=root)

    def test_cli_binds_actual_metadata_and_evaluation_cannot_change_fit_or_cutoffs(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            meta=root/'model.json'
            meta.write_text(json.dumps(dict(model_version='fixture', idx_to_label={'0':'HEALTHY','1':'LSD'},
                provenance={'onnx_sha256':'1'*64}, decision={'lsd_probability_threshold':.6})))
            rows, logits = [], []
            for i in range(6):
                path=root/f'{i}.png'; path.write_bytes(f'image {i}'.encode())
                digest=hashlib.sha256(path.read_bytes()).hexdigest()
                rows.append(dict(image_id=str(i),relative_path=path.name,sha256=digest,phash=digest[:16],
                    group_id=f'g{i}',source_group=f's{i}',partition=('calibration','policy_selection','evaluation')[i//2],
                    disease_label='HEALTHY' if i%2==0 else 'LSD',label_provenance='RESEARCH',
                    source_reference='SYNTHETIC_FIXTURE',license_reference='fixture',reviewer='fixture',approval_reference='fixture'))
                logits.append(dict(image_id=str(i),sha256=digest,model_version='fixture',model_sha256='1'*64,
                    metadata_sha256=hashlib.sha256(meta.read_bytes()).hexdigest(),logit_healthy=1. if i%2==0 else 0.,
                    logit_lsd=0. if i%2==0 else 1.))
            def csv_file(name, values):
                path=root/name
                with path.open('w',newline='') as stream:
                    writer=csv.DictWriter(stream,fieldnames=list(values[0])); writer.writeheader();writer.writerows(values)
                return path
            manifest=csv_file('cohort.csv',rows); logpath=csv_file('logits.csv',logits)
            development=root/'development.csv'; development.write_text('image_id,sha256,group_id,phash\n')
            first=calibration.run(manifest,development,logpath,meta,root,root/'report1')
            self.assertFalse(first['runtime_promotion'])
            self.assertEqual(first['partition_counts']['evaluation'],2)
            changed=[dict(row) for row in logits]
            changed[-1]['logit_lsd']=-1.
            csv_file('logits.csv',changed)
            second=calibration.run(manifest,development,logpath,meta,root,root/'report2')
            self.assertEqual(first['fit'],second['fit'])
            self.assertEqual(first['review_cutoffs'],second['review_cutoffs'])
            self.assertNotEqual(first['evaluation'],second['evaluation'])
            with self.assertRaises(FileExistsError):
                calibration.run(manifest,development,logpath,meta,root,root/'report2')
            changed[-1]['model_sha256']='2'*64
            csv_file('logits.csv',changed)
            with self.assertRaises(ValueError):
                calibration.run(manifest,development,logpath,meta,root,root/'bad')
            self.assertFalse((root/'bad').exists())


if __name__ == '__main__':
    unittest.main()
