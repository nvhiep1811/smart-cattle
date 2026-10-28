"""Curated-pool boundary tests: real files, no training or downloads."""
import importlib.util
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[3]
spec = importlib.util.spec_from_file_location('curation_pipeline', ROOT/'tools/ml/cattle_pipeline.py')
p = importlib.util.module_from_spec(spec)
spec.loader.exec_module(p)


class CuratedPoolTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.base = Path(self.temp.name)
        self.root = self.base/'screened_pool'
        self.manifest = self.base/'screened_manifest.csv'
        self.rows = []
        for index in range(30):
            label = index % 2
            klass = ('healthy', 'lumpy')[label]
            relative = f'{klass}/different-source-name-{index}.png'
            path = self.root/relative
            path.parent.mkdir(parents=True, exist_ok=True)
            pixels = np.random.default_rng(index).integers(0, 256, (64, 64, 3), dtype=np.uint8)
            with Image.fromarray(pixels) as image:
                image.save(path)
            sha = p.file_digest(path)
            self.rows.append({'image_id': p.digest_json([relative, sha]), 'relative_path': relative,
                'sha256': sha, 'class': klass, 'dataset_label': label,
                'curation_action': 'SCREENED_POOL', 'source_group': f'approved-{0 if index == 2 else index}',
                'clinical_label_verified': 'NO', 'verified_label': '', 'training_decision': 'PENDING',
                'split': '', 'output_relative_path': 'screened_pool/'+relative})
        self.save_manifest()

    def save_manifest(self):
        p.write_csv(self.manifest, self.rows)
        self.sha = p.file_digest(self.manifest)

    def read_pool(self, **overrides):
        options = {'expected_sha256': self.sha, 'expected_count': 30}
        options.update(overrides)
        self.assertTrue(callable(getattr(p, 'read_curated_pool', None)), 'Curated import boundary is missing')
        return p.read_curated_pool(self.root, self.manifest, **options)

    def test_import_preserves_groups_without_authorizing_labels(self):
        pool = self.read_pool()
        self.assertEqual(len(pool['rows']), 30)
        self.assertEqual(pool['rows'][0]['source_group'], pool['rows'][2]['source_group'])
        self.assertTrue(all(r['training_decision'] == 'PENDING' and r['verified_label'] == '' for r in pool['rows']))

    def test_pin_and_count_are_enforced(self):
        for options in ({'expected_sha256': '0'*64}, {'expected_count': 31}):
            with self.subTest(options=options), self.assertRaises(ValueError):
                self.read_pool(**options)

    def test_changed_image_rejected(self):
        (self.root/self.rows[0]['relative_path']).write_bytes(b'changed')
        with self.assertRaises(ValueError):
            self.read_pool()

    def test_missing_or_extra_image_rejected(self):
        extra = self.root/'healthy/unapproved.png'
        extra.write_bytes((self.root/self.rows[0]['relative_path']).read_bytes())
        with self.assertRaises(ValueError):
            self.read_pool()
        extra.unlink()
        (self.root/self.rows[0]['relative_path']).unlink()
        with self.assertRaises(ValueError):
            self.read_pool()

    def test_non_pool_actions_rejected_even_with_new_pin(self):
        for action in ('QUARANTINE', 'EXCLUDE'):
            self.rows[0]['curation_action'] = action
            self.save_manifest()
            with self.subTest(action=action), self.assertRaises(ValueError):
                self.read_pool()

    def test_case_sensitive_extra_image_not_collapsed_by_windows_rules(self):
        # Windows cannot create this Linux/Colab listing physically. Mock only directory
        # enumeration; all approved image bytes, hashes and CSV validation remain real.
        listed = list(self.root.rglob('*'))
        extra = self.root/'healthy/DIFFERENT-SOURCE-NAME-0.PNG'
        if os.name != 'nt':
            extra.write_bytes((self.root/self.rows[0]['relative_path']).read_bytes())
            with self.assertRaises(ValueError):
                self.read_pool()
        else:
            with patch.object(Path, 'rglob', return_value=iter([*listed, extra])):
                with self.assertRaises(ValueError):
                    self.read_pool()

    def test_bad_identity_paths_and_missing_group_rejected(self):
        original = self.rows[0].copy()
        for patch in ({'relative_path': '../outside.png'}, {'relative_path': 'healthy\\bad.png'},
                      {'class': 'lumpy'}, {'dataset_label': '1'}, {'image_id': 'wrong'},
                      {'source_group': ''}, {'output_relative_path': 'quarantine/'+original['relative_path']}):
            self.rows[0] = {**original, **patch}
            self.save_manifest()
            with self.subTest(patch=patch), self.assertRaises(ValueError):
                self.read_pool()

    def test_duplicate_ids_rejected(self):
        self.rows[1] = self.rows[0].copy()
        self.save_manifest()
        with self.assertRaises(ValueError):
            self.read_pool()

    def test_audit_imports_groups_but_keeps_review_pending(self):
        pool = self.read_pool()
        output = self.base/'audit'
        rows = p.audit_dataset(self.root, output, phash_distance=0, curated_pool=pool)
        by_id = {r['image_id']: r for r in rows}
        for source in self.rows:
            self.assertEqual(by_id[source['image_id']]['curation_source_group'], source['source_group'])
        decisions = p.read_csv(output/'review_decisions.csv')
        self.assertTrue(all(r['decision'] == 'PENDING' and r['accepted_label'] == '' and
                            r['clinical_label_verified'] == 'NO' for r in decisions))
        with self.assertRaises(ValueError):
            p.freeze_dataset(self.root, output, curated_pool=pool)
        self.assertFalse((output/'dataset_lock.json').exists())

    def make_frozen(self):
        pool = self.read_pool()
        output = self.base/'audit'
        p.audit_dataset(self.root, output, phash_distance=0, curated_pool=pool)
        decisions = p.read_csv(output/'review_decisions.csv')
        labels = {r['image_id']: r['dataset_label'] for r in self.rows}
        for row in decisions:
            row.update(decision='KEEP', accepted_label=labels[row['image_id']],
                       label_basis='EXPERT_CONFIRMED', clinical_label_verified='YES',
                       label_evidence='Synthetic fixture; not a real clinical assessment',
                       reason='Synthetic fixture label known', reviewer='test fixture', source_group='')
        p.write_csv(output/'review_decisions.csv', decisions)
        p.freeze_dataset(self.root, output, curated_pool=pool)
        return pool, output

    def test_frozen_split_retains_curated_group_and_requires_same_pool(self):
        pool, output = self.make_frozen()
        rows, lock = p.load_locked_dataset(self.root, output, curated_pool=pool)
        by_id = {r['image_id']: r for r in rows}
        a, b = (by_id[self.rows[i]['image_id']] for i in (0, 2))
        self.assertEqual(a['group_id'], b['group_id'])
        self.assertEqual(a['split'], b['split'])
        self.assertEqual(lock['curation']['manifest_sha256'], self.sha)
        with self.assertRaises(ValueError):
            p.load_locked_dataset(self.root, output)
        self.rows[0]['source_group'] = 'changed-source'
        self.save_manifest()
        with self.assertRaises(ValueError):
            p.load_locked_dataset(self.root, output, curated_pool=self.read_pool())

    def test_curated_group_mutation_invalidates_audit_snapshot(self):
        pool = self.read_pool()
        output = self.base/'audit'
        p.audit_dataset(self.root, output, phash_distance=0, curated_pool=pool)
        rows = p.read_csv(output/'audit_binary.csv')
        rows[0]['curation_source_group'] = 'erased-source'
        p.write_csv(output/'audit_binary.csv', rows)
        with self.assertRaises(ValueError):
            p.freeze_dataset(self.root, output, curated_pool=pool)

    def test_both_embedded_notebooks_enforce_same_curated_boundary(self):
        for name in ('SkinDiseaseDiagnosis_FINAL.ipynb', 'SmartCattle_ModelBenchmark_5Models.ipynb'):
            nb = json.loads((ROOT/'tools/ml/notebooks'/name).read_text(encoding='utf-8'))
            cell = next(c for c in nb['cells'] if 'shared-protocol' in c['metadata'].get('tags', []))
            namespace = {}
            exec(compile(''.join(cell['source']), name, 'exec'), namespace)
            self.assertTrue(callable(namespace.get('read_curated_pool')), 'Notebook curated boundary missing')
            pool = namespace['read_curated_pool'](self.root, self.manifest,
                        expected_sha256=self.sha, expected_count=30)
            self.assertEqual(len(pool['rows']), 30)
            with self.assertRaises(ValueError):
                namespace['read_curated_pool'](self.root, self.manifest,
                        expected_sha256='0'*64, expected_count=30)


if __name__ == '__main__':
    unittest.main()
