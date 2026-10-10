"""Supplement allocation must not turn previously scored groups into evaluation data."""
import copy
import hashlib
import json
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest

def proposal(index, label='IN_SCOPE', **extra):
    return dict(image_id=f'new-{index}', sha256=hashlib.sha256(str(index).encode()).hexdigest(),
                phash=hashlib.sha256(str(index).encode()).hexdigest()[:16],
                source_group=f'source-{index}', proposed_component=f'component-{index}',
                proposed_scope_label=label, split_constraint='GROUP_TRAIN_OR_VAL_NO_NEW_TEST',
                source_disease_split='NONE', **extra)


class ScopeSupplementTest(unittest.TestCase):
    def load_tool(self):
        try:
            import vision_scope_supplement
        except ModuleNotFoundError:
            self.fail('No implementation preserves V3 while allocating the V4 supplement')
        return vision_scope_supplement

    def allocate(self, *args, **kwargs):
        return self.load_tool().allocate_supplement(*args, **kwargs)

    def test_scored_source_and_transitive_component_are_train_only(self):
        rows = [proposal(i, 'IN_SCOPE' if i % 2 else 'OUT_OF_SCOPE') for i in range(20)]
        rows[0]['source_group'] = 'scored-source'
        rows[1]['proposed_component'] = rows[0]['proposed_component']
        rows[2]['source_group'] = rows[1]['source_group']
        before = copy.deepcopy(rows)
        assigned = self.allocate([], rows, {'scored-source'})
        linked = [r for r in assigned if r['image_id'] in {'new-0', 'new-1', 'new-2'}]
        self.assertEqual([r['split'] for r in linked], ['train', 'train', 'train'])
        self.assertEqual(len({r['group_id'] for r in linked}), 1)
        self.assertEqual(rows, before)
        self.assertEqual({r['split'] for r in assigned}, {'train', 'val'})
        self.assertTrue(all(r['fresh_unseen'] == 'NO' for r in assigned))

    def test_existing_split_rows_are_preserved_and_allocation_is_repeatable(self):
        base = [dict(image_id='old', sha256='a' * 64, phash='0123456789abcdef',
                     source_group='old-source', group_id='old-group', split='test')]
        rows = [proposal(i, 'IN_SCOPE' if i % 2 else 'OUT_OF_SCOPE') for i in range(20)]
        before = copy.deepcopy(base)
        result = self.allocate(base, rows, set())
        self.assertEqual(result[0], before[0])
        self.assertEqual(result, self.allocate(base, list(reversed(rows)), set()))
        self.assertEqual(base, before)

    def test_new_overlap_with_old_source_or_phash_cannot_silently_resplit(self):
        base = [dict(image_id='old', sha256='a' * 64, phash='0123456789abcdef',
                     source_group='old-source', group_id='old-group', split='val')]
        for key, value in [('source_group', 'old-source'), ('phash', '0123456789abcdee'),
                           ('sha256', 'a' * 64)]:
            item = proposal(1)
            item[key] = value
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, 'overlap'):
                self.allocate(base, [item], set())

    def test_unresolved_and_disease_test_proposals_cannot_be_approved_by_allocator(self):
        for key, value in [('proposed_scope_label', 'UNRESOLVED'), ('source_disease_split', 'test')]:
            item = proposal(1)
            item[key] = value
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.allocate([], [item], set())

    def test_v4_notebook_keeps_training_blocked_until_new_manifest_approval(self):
        vision_scope_supplement = self.load_tool()
        template = json.loads((Path(__file__).resolve().parents[1] /
                               'vision_input_scope_gate_training.ipynb').read_text(encoding='utf-8'))
        before = copy.deepcopy(template)
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            manifest = root / 'scope_manifest.csv'
            manifest.write_text('controlled fixture', encoding='utf-8')
            digest = hashlib.sha256(manifest.read_bytes()).hexdigest()
            notebook = vision_scope_supplement.build_v4_notebook(template, digest)
            context = {}
            config = next(c for c in notebook['cells'] if c.get('metadata', {}).get('tags') == ['configuration'])
            exec(''.join(config['source']), context)
            context.update(BUNDLE=root, MANIFEST=manifest, json=json, hashlib=hashlib,
                importlib=SimpleNamespace(util=SimpleNamespace(find_spec=lambda name: object())))
            guard = next(c for c in notebook['cells'] if c.get('metadata', {}).get('tags') == ['training-dependencies'])
            (root / 'evidence').mkdir()
            approval = dict(approval_reference=context['TRAINING_APPROVAL_REFERENCE'],
                            approved_manifest_sha256=digest,
                            colab_private_upload_authorized=False, pretrained_download_authorized=False)
            path = root / 'evidence/training-run-approval-v4.json'
            path.write_text(json.dumps(approval), encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'approval'):
                exec(''.join(guard['source']), context)
            approval.update(colab_private_upload_authorized=True, pretrained_download_authorized=True,
                            training_authorized=True)
            path.write_text(json.dumps(approval), encoding='utf-8')
            exec(''.join(guard['source']), context)
            # A foreign-version permission must not authorize this V4 output.
            path.unlink()
            foreign = root / 'evidence/training-run-approval-v5.json'
            foreign.write_text(json.dumps(approval), encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'approval'):
                exec(''.join(guard['source']), context)
            path.write_text(json.dumps(approval), encoding='utf-8')
            for field in ('approval_reference', 'colab_private_upload_authorized',
                          'pretrained_download_authorized'):
                denied = dict(approval, **{field: False})
                path.write_text(json.dumps(denied), encoding='utf-8')
                with self.subTest(field=field), self.assertRaisesRegex(ValueError, 'approval'):
                    exec(''.join(guard['source']), context)
            for training_permission in (False, None):
                denied = dict(approval)
                if training_permission is None:
                    del denied['training_authorized']
                else:
                    denied['training_authorized'] = training_permission
                path.write_text(json.dumps(denied), encoding='utf-8')
                with self.subTest(training_permission=training_permission), self.assertRaisesRegex(ValueError, 'approval'):
                    exec(''.join(guard['source']), context)
            approval['approved_manifest_sha256'] = '0' * 64
            path.write_text(json.dumps(approval), encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'approval'):
                exec(''.join(guard['source']), context)
            # Updating only the approval hash cannot bless a changed manifest.
            manifest.write_text('changed after packaging', encoding='utf-8')
            approval['approved_manifest_sha256'] = hashlib.sha256(manifest.read_bytes()).hexdigest()
            path.write_text(json.dumps(approval), encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'approval'):
                exec(''.join(guard['source']), context)
            self.assertNotIn('torch', context)
            self.assertEqual(context['MODEL_VERSION'], 'scope-gate-v4-supplement-bn-frozen')
            self.assertEqual(context['EXPECTED_MANIFEST_SHA256'], digest)
            self.assertFalse(any(root.glob('run-*')))
        self.assertEqual(template, before)


if __name__ == '__main__':
    unittest.main()
