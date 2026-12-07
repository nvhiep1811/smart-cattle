"""Offline observations must not become labels, acceptance or live configuration."""
import csv
import hashlib
import importlib
import json
from pathlib import Path
import tempfile
import unittest

from PIL import Image

from vision_service.scope_gate import ScopeGatePolicy

try:
    observe = importlib.import_module('vision_scope_observe')
except ModuleNotFoundError:
    observe = None


class ScopeObservationTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(observe, 'Offline observation runner is missing')
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.candidate = self.root / 'candidate'
        self.images = self.root / 'images'
        self.candidate.mkdir()
        self.images.mkdir()
        self.manifest = self.root / 'review.csv'
        self.output = self.root / 'observation'
        for name in ('scope-gate.onnx', 'scope-gate.metadata.json', 'scope-gate.policy.json'):
            (self.candidate / name).write_bytes(b'controlled artifact fixture')
        reference = self.candidate / 'scope_manifest.csv'
        reference.write_text('image_id,sha256,phash,source_group\nknown,' + 'a' * 64
                             + ',0000000000000000,known-source\n', encoding='utf-8')
        self.lock = {'schema_version': 1, 'status': 'CANDIDATE_NOT_RELEASE_APPROVED',
                     'approved_for_enforce': False,
                     'files': {p.name: hashlib.sha256(p.read_bytes()).hexdigest()
                               for p in self.candidate.iterdir()}}
        self.save_lock()
        self.closed = False

    def save_lock(self):
        (self.candidate / 'candidate-lock.json').write_text(json.dumps(self.lock), encoding='utf-8')

    def photo(self, image_id, color, **changes):
        path = self.images / (image_id + '.png')
        with Image.new('RGB', (12, 12), color) as image:
            image.save(path)
        return {'image_id': image_id, 'relative_path': path.name,
                'sha256': hashlib.sha256(path.read_bytes()).hexdigest(),
                'phash': 'ffffffffffffffff', 'source_group': 'new-source',
                'scope_label': 'UNRESOLVED', 'split': 'review', 'fresh_unseen': 'NO',
                'approval_reference': '', **changes}

    def run_observe(self, rows, fail_predict=False):
        with self.manifest.open('w', newline='', encoding='utf-8') as stream:
            writer = csv.DictWriter(stream, fieldnames=list(rows[0]))
            writer.writeheader()
            writer.writerows(rows)
        parent = self

        class Gate:
            policy = ScopeGatePolicy(.2, .8, 'fixture-model', 'fixture-policy')

            def predict(self, image):
                if fail_predict:
                    raise ValueError('Invalid scope output')
                return {(255, 0, 0): .9, (0, 255, 0): .4, (0, 0, 255): .05}[image.getpixel((0, 0))]

            def close(self):
                parent.closed = True

        return observe.observe_scope_candidate(self.candidate, self.manifest, self.images,
                                                self.output, gate_factory=lambda: Gate())

    def test_observations_keep_pending_labels_and_do_not_claim_accuracy(self):
        rows = [self.photo('red', 'red'), self.photo('green', 'lime'), self.photo('blue', 'blue')]
        result = self.run_observe(rows)
        self.assertEqual(result['decisions'], {'ACCEPTED': 1, 'UNCERTAIN': 1, 'OUT_OF_SCOPE': 1})
        self.assertEqual(result['scored_images'], 3)
        self.assertFalse(result['release_approved'])
        self.assertEqual(result['status'], 'OFFLINE_OBSERVATION_NOT_ACCEPTANCE')
        saved = json.loads((self.output / 'observations.json').read_text())
        self.assertEqual([r['scope_label'] for r in saved], ['UNRESOLVED'] * 3)
        self.assertTrue(all(r['fresh_unseen'] == 'NO' for r in saved))
        self.assertNotIn('accuracy', result)
        self.assertTrue(self.closed)

    def test_artifact_or_reference_drift_is_rejected_before_output(self):
        for name in self.lock['files']:
            with self.subTest(name=name):
                path = self.candidate / name
                original = path.read_bytes()
                path.write_bytes(original + b'drift')
                with self.assertRaises(ValueError):
                    observe.verify_scope_candidate_lock(self.candidate)
                path.write_bytes(original)
        self.assertFalse(self.output.exists())

    def test_rejects_false_release_approval_or_path_traversal_in_lock(self):
        self.lock['approved_for_enforce'] = True
        self.save_lock()
        with self.assertRaises(ValueError):
            observe.verify_scope_candidate_lock(self.candidate)
        self.lock['approved_for_enforce'] = False
        self.lock['files']['../outside.onnx'] = 'a' * 64
        self.save_lock()
        with self.assertRaises(ValueError):
            observe.verify_scope_candidate_lock(self.candidate)

    def test_protects_known_id_bytes_sources_and_near_duplicates(self):
        rows = [self.photo('known', 'red'), self.photo('source', 'lime', source_group='known-source'),
                self.photo('near', 'blue', phash='0000000000000001')]
        result = self.run_observe(rows)
        self.assertEqual(result['scored_images'], 0)
        self.assertEqual({r['reason'] for r in result['excluded']},
                         {'KNOWN_DEVELOPMENT_ID_OR_SHA', 'KNOWN_DEVELOPMENT_SOURCE', 'NEAR_DEVELOPMENT_IMAGE'})
        self.assertEqual(json.loads((self.output / 'observations.json').read_text()), [])
        self.assertFalse(self.closed, 'No session should be loaded for an empty eligible cohort')

    def test_duplicate_bytes_inside_cohort_are_not_scored_twice(self):
        first = self.photo('first', 'red')
        second = self.photo('second', 'red')
        result = self.run_observe([first, second])
        self.assertEqual(result['scored_images'], 1)
        self.assertEqual(result['excluded'][0]['reason'], 'DUPLICATE_COHORT_IMAGE')

    def test_rejects_escaped_paths_bad_hash_and_fabricated_freshness(self):
        for changes in ({'relative_path': '../review.csv'}, {'sha256': 'b' * 64},
                        {'fresh_unseen': 'YES'}, {'scope_label': 'IN_SCOPE'},
                        {'split': 'holdout'}, {'approval_reference': 'invented'},
                        {'phash': 'unknown'}, {'source_group': ''}):
            with self.subTest(changes=changes):
                row = self.photo('input', 'red', **changes)
                with self.assertRaises(ValueError):
                    self.run_observe([row])
                self.assertFalse(self.output.exists())

    def test_rejects_invalid_image_before_loading_session(self):
        row = self.photo('invalid', 'red')
        path = self.images / row['relative_path']
        path.write_bytes(b'not PNG')
        row['sha256'] = hashlib.sha256(path.read_bytes()).hexdigest()
        with self.assertRaises(ValueError):
            self.run_observe([row])
        self.assertFalse(self.output.exists())

    def test_rejects_reuse_approval_and_eligibility_claims_before_scoring(self):
        for key, value in (('reuse_approval_reference', 'invented-approval'),
                           ('training_eligible', 'YES'), ('holdout_eligible', 'YES'),
                           ('training_authorized', 'YES'), ('training_run_authorized', 'YES')):
            with self.subTest(key=key):
                self.output = self.root / (key + '-output')
                row = self.photo('claim', 'red', **{key: value})
                with self.assertRaises(ValueError):
                    self.run_observe([row])
                self.assertFalse(self.closed, 'Claims must be rejected before opening a session')
                self.assertFalse(self.output.exists())

    def test_existing_output_is_never_overwritten_and_failure_closes_session(self):
        self.output.mkdir()
        marker = self.output / 'marker'
        marker.write_text('keep')
        with self.assertRaises(ValueError):
            self.run_observe([self.photo('red', 'red')])
        self.assertEqual(marker.read_text(), 'keep')
        marker.unlink()
        self.output.rmdir()
        with self.assertRaises(ValueError):
            self.run_observe([self.photo('red', 'red')], fail_predict=True)
        self.assertTrue(self.closed)
        self.assertFalse(self.output.exists())


if __name__ == '__main__':
    unittest.main()
