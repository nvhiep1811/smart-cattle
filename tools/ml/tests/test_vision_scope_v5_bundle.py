"""V5 packaging preserves the base and cannot grant training permissions."""
import copy
import hashlib
import json
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest


class V5BundleTest(unittest.TestCase):
    def tool(self):
        import vision_scope_v5_bundle
        return vision_scope_v5_bundle

    def fixture(self):
        base = [dict(image_id='old', sha256='a' * 64, phash='0123456789abcdef',
                     source_group='author-a', group_id='historic-group', split='train')]
        row = dict(image_id='new', sha256='b' * 64, phash='fedcba9876543210',
                   relative_path='commons/new.jpg', source_group='author-a',
                   proposed_scope_label='IN_SCOPE', proposed_subtype='CATTLE_CONTEXT',
                   proposed_reason='Photographed domestic cattle', proposed_reviewer='visual-review',
                   source='https://commons.wikimedia.org/wiki/File:New.jpg',
                   license='https://creativecommons.org/licenses/by-sa/4.0/',
                   origin_partition='EXTERNAL', source_disease_split='NONE',
                   conservative_component='candidate-1', component_v4_splits='train',
                   component_known_image_ids='old', component_kaggle_ids='',
                   split_proposal='train', privacy_proposal='NO_IDENTIFIABLE_PERSON_OBSERVED_ON_VIEWED_IMAGE')
        policy = dict(new_train_only_reuse_ids=['new'], legacy_train_only_reuse_ids=[],
                      keep_base_splits=True, model_scores_used=False)
        hashes = dict(base_manifest_sha256='c' * 64, cohort_sha256='d' * 64,
                      policy_sha256='e' * 64, lineage_audit_sha256='f' * 64)
        approval = dict(**hashes, approval_reference='operator-local-v5',
                        label_approval=True, private_development_rights_approval=True,
                        reuse_approval=True, approved_reuse_ids=['new'],
                        colab_private_upload_authorized=False, training_authorized=False)
        return base, [row], policy, approval, hashes

    def merge(self, fixture):
        base, rows, policy, approval, hashes = fixture
        return self.tool().merge_locked_rows(base, rows, policy, approval, hashes)

    def test_explicit_train_reuse_preserves_original_rows_and_inputs(self):
        fixture = self.fixture()
        before = copy.deepcopy(fixture)
        result = self.merge(fixture)
        self.assertEqual(result[0], fixture[0][0])
        self.assertEqual(result[1]['group_id'], 'historic-group')
        self.assertEqual(result[1]['scope_label'], 'IN_SCOPE')
        self.assertEqual(result[1]['split'], 'train')
        self.assertEqual(result[1]['fresh_unseen'], 'NO')
        self.assertEqual(result[1]['training_run_authorized'], 'NO')
        self.assertTrue(result[1]['reuse_approval_reference'])
        self.assertEqual(fixture, before)

    def test_hash_and_data_permissions_are_required(self):
        for field in ('base_manifest_sha256', 'cohort_sha256', 'policy_sha256', 'lineage_audit_sha256',
                      'label_approval', 'private_development_rights_approval', 'reuse_approval'):
            fixture = self.fixture()
            fixture[3][field] = False
            with self.subTest(field=field), self.assertRaises(ValueError):
                self.merge(fixture)

    def test_never_reuse_val_test_or_kaggle_or_unapproved_components(self):
        for mutation in ('val-base', 'test-base', 'kaggle', 'missing-reuse', 'new-test', 'unresolved',
                         'disease-test', 'wrong-license', 'privacy', 'duplicate-bytes'):
            fixture = self.fixture()
            base, rows, policy, approval, _ = fixture
            if mutation.endswith('-base'): base[0]['split'] = mutation.split('-')[0]
            if mutation == 'kaggle': rows[0]['component_kaggle_ids'] = 'kaggle-1'
            if mutation == 'missing-reuse': approval['approved_reuse_ids'] = []
            if mutation == 'new-test': rows[0]['split_proposal'] = 'test'
            if mutation == 'unresolved': rows[0]['proposed_scope_label'] = 'UNRESOLVED'
            if mutation == 'disease-test': rows[0]['source_disease_split'] = 'test'
            if mutation == 'wrong-license': rows[0]['license'] = 'https://example.com/license'
            if mutation == 'privacy': rows[0]['privacy_proposal'] = 'PERSON_VISIBLE'
            if mutation == 'duplicate-bytes': rows[0]['sha256'] = base[0]['sha256']
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                self.merge(fixture)

    def test_transitive_component_and_unexpected_base_overlap_cannot_move_split(self):
        fixture = self.fixture()
        row = dict(fixture[1][0], image_id='new-2', sha256='1' * 64,
                   source_group='other-author', phash='1234567812345678', split_proposal='val',
                   component_known_image_ids='', component_v4_splits='')
        fixture[1].append(row)
        with self.assertRaises(ValueError): self.merge(fixture)
        fixture = self.fixture()
        fixture[2]['new_train_only_reuse_ids'] = []
        fixture[3]['approved_reuse_ids'] = []
        with self.assertRaises(ValueError): self.merge(fixture)

    def test_distinct_components_keep_locked_allocation(self):
        fixture = self.fixture()
        fixture[1][0].update(source_group='other-author', conservative_component='independent',
                              component_known_image_ids='', component_v4_splits='', split_proposal='val')
        fixture[2]['new_train_only_reuse_ids'] = []
        fixture[3]['approved_reuse_ids'] = []
        rows = self.merge(fixture)
        self.assertEqual(rows[1]['split'], 'val')
        self.assertNotEqual(rows[1]['group_id'], rows[0]['group_id'])

    def test_legacy_reviewer_requires_explicit_adjudication_attribution(self):
        fixture = self.fixture()
        fixture[1][0].update(batch='legacy-adjudication', proposed_reviewer='')
        fixture[2].update(new_train_only_reuse_ids=[], legacy_train_only_reuse_ids=['new'],
                          legacy_original_details_viewed=['new'])
        with self.assertRaises(ValueError): self.merge(fixture)
        fixture[3]['legacy_adjudication_reviewer'] = 'Assistant prior original-detail review; operator accepted'
        result = self.merge(fixture)
        self.assertIn('original-detail review', result[1]['reviewer'])
        fixture[1][0]['batch'] = 'new-batch'
        with self.assertRaises(ValueError): self.merge(fixture)

    def test_portable_guard_does_not_inherit_v4_or_allow_partial_permissions(self):
        template = json.loads((Path(__file__).resolve().parents[1] /
                               'vision_input_scope_gate_training.ipynb').read_text(encoding='utf-8'))
        before = copy.deepcopy(template)
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            manifest = root / 'scope_manifest.csv'
            manifest.write_text('fixture', encoding='utf-8')
            digest = hashlib.sha256(manifest.read_bytes()).hexdigest()
            notebook = self.tool().build_v5_notebook(template, digest)
            context = {}
            config = next(c for c in notebook['cells'] if c.get('metadata', {}).get('tags') == ['configuration'])
            guard = next(c for c in notebook['cells'] if c.get('metadata', {}).get('tags') == ['training-dependencies'])
            exec(''.join(config['source']), context)
            calls = []
            context.update(BUNDLE=root, MANIFEST=manifest, json=json, hashlib=hashlib,
                           importlib=SimpleNamespace(util=SimpleNamespace(find_spec=lambda name: calls.append(name) or object())))
            evidence = root / 'evidence'
            evidence.mkdir()
            permitted = dict(approval_reference=context['TRAINING_APPROVAL_REFERENCE'],
                             approved_manifest_sha256=digest, training_authorized=True,
                             colab_private_upload_authorized=True, pretrained_download_authorized=True)
            (evidence / 'training-run-approval-v4.json').write_text(json.dumps(permitted), encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'approval'): exec(''.join(guard['source']), context)
            path = evidence / 'training-run-approval-v5.json'
            for field in ('training_authorized', 'colab_private_upload_authorized', 'pretrained_download_authorized',
                          'approval_reference', 'approved_manifest_sha256'):
                for value in (False, None):
                    record = dict(permitted)
                    if value is None: del record[field]
                    else: record[field] = value
                    path.write_text(json.dumps(record), encoding='utf-8')
                    with self.subTest(field=field, value=value), self.assertRaisesRegex(ValueError, 'approval'):
                        exec(''.join(guard['source']), context)
            self.assertEqual(calls, [])
            path.write_text(json.dumps(permitted), encoding='utf-8')
            exec(''.join(guard['source']), context)
            self.assertTrue(calls)
            calls.clear()
            manifest.write_text('mutated fixture', encoding='utf-8')
            permitted['approved_manifest_sha256'] = hashlib.sha256(manifest.read_bytes()).hexdigest()
            path.write_text(json.dumps(permitted), encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'approval'): exec(''.join(guard['source']), context)
            self.assertEqual(calls, [])
            self.assertNotIn('torch', context)
            self.assertFalse(list(root.glob('run-*')))
        self.assertEqual(template, before)

    def test_missing_duplicate_or_changed_notebook_tags_fail_closed(self):
        template = json.loads((Path(__file__).resolve().parents[1] /
                               'vision_input_scope_gate_training.ipynb').read_text(encoding='utf-8'))
        for tag in ('configuration', 'training-dependencies'):
            altered = copy.deepcopy(template)
            altered['cells'] = [c for c in altered['cells'] if c.get('metadata', {}).get('tags') != [tag]]
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                self.tool().build_v5_notebook(altered, 'a' * 64)


if __name__ == '__main__':
    unittest.main()
