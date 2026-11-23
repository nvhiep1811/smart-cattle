"""V3 changes training mode, never the split or validation-only policy boundary."""
import ast
import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from types import SimpleNamespace

import vision_scope_training as training


class Layer:
    """Minimal recursive module double; Torch is not an inference dependency."""
    def __init__(self, *children):
        self.children = children
        self.training = False

    def modules(self):
        yield self
        for child in self.children:
            yield from child.modules()

    def train(self, mode=True):
        for layer in self.modules():
            layer.training = mode
        return self

    def eval(self):
        return self.train(False)


class BatchNormLayer(Layer):
    pass


class TrainingModel(Layer):
    def __init__(self):
        self.bn = BatchNormLayer()
        self.features = Layer(self.bn, Layer())
        self.classifier = Layer()
        super().__init__(self.features, self.classifier)


def row(image_id, label, score, subtype='CATTLE_CONTEXT', split='val'):
    return dict(image_id=image_id, scope_label=label, score=score, subtype=subtype,
                split=split, fresh_unseen='NO', source_group=image_id + '-source')


class ScopeV3TrainingTest(unittest.TestCase):
    def test_notebook_epoch_prefix_reapplies_bn_freeze(self):
        notebook = json.loads((Path(__file__).resolve().parents[1] /
                              'vision_input_scope_gate_training.ipynb').read_text(encoding='utf-8'))
        trees = [ast.parse(''.join(cell['source'])) for cell in notebook['cells'] if cell['cell_type'] == 'code']
        phase_loop = next(node for tree in trees for node in tree.body if isinstance(node, ast.For)
                          and isinstance(node.target, ast.Name) and node.target.id == 'phase')
        epoch_loop = next(node for node in phase_loop.body if isinstance(node, ast.For)
                          and isinstance(node.target, ast.Name) and node.target.id == '_')
        prefix = []
        for node in epoch_loop.body:
            if isinstance(node, ast.Assign) and any(isinstance(t, ast.Name) and t.id == 'train_loss' for t in node.targets):
                break
            prefix.append(node)
        model = TrainingModel()
        context = dict(model=model, epoch=0, phase={'freeze_backbone': False}, FREEZE_BATCHNORM_STATS=True,
            nn=SimpleNamespace(modules=SimpleNamespace(batchnorm=SimpleNamespace(_BatchNorm=BatchNormLayer))),
            configure_training_mode=getattr(training, 'configure_training_mode', None))
        exec(compile(ast.Module(body=prefix, type_ignores=[]), 'notebook-epoch-prefix', 'exec'), context)
        self.assertFalse(model.bn.training, 'Notebook train reset lost the approved BN statistics freeze')
        self.assertTrue(model.classifier.training)

    def test_notebook_training_guard_rejects_missing_or_mismatched_v3_approval(self):
        # The historical V3 boundary must not follow the moving V5+ template.
        guard = (Path(__file__).resolve().parent / 'fixtures' /
                 'scope_v3_training_guard.py.txt').read_text(encoding='utf-8')
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            manifest = root / 'scope_manifest.csv'
            manifest.write_text('controlled fixture', encoding='utf-8')
            context = dict(BUNDLE=root, MANIFEST=manifest, TRAINING_APPROVAL_REFERENCE='fixture-v3',
                ALLOW_PRETRAINED_DOWNLOAD=True, json=json, hashlib=hashlib,
                importlib=SimpleNamespace(util=SimpleNamespace(find_spec=lambda name: object())))
            with self.assertRaisesRegex(ValueError, 'approval'):
                exec(guard, context)
            (root / 'evidence').mkdir()
            approval = dict(approval_reference='fixture-v3', approved_manifest_sha256='0' * 64,
                            colab_private_upload_authorized=True, pretrained_download_authorized=True)
            (root / 'evidence/training-run-approval-v3.json').write_text(json.dumps(approval), encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'approval'):
                exec(guard, context)
            approval['approved_manifest_sha256'] = hashlib.sha256(manifest.read_bytes()).hexdigest()
            (root / 'evidence/training-run-approval-v3.json').write_text(json.dumps(approval), encoding='utf-8')
            exec(guard, context)
            self.assertNotIn('torch', context)
            self.assertFalse(any(root.glob('run-*')))

    def test_fine_tuning_keeps_bn_in_eval_after_each_train_reset(self):
        helper = getattr(training, 'configure_training_mode', None)
        self.assertIsNotNone(helper, 'No training-mode boundary preserves frozen BatchNorm statistics')
        model = TrainingModel()
        for _ in range(2):
            model.train()
            helper(model, False, True, BatchNormLayer)
            self.assertFalse(model.bn.training)
            self.assertTrue(model.features.training)
            self.assertTrue(model.classifier.training)

    def test_head_phase_still_freezes_entire_feature_mode(self):
        helper = getattr(training, 'configure_training_mode', None)
        self.assertIsNotNone(helper)
        model = TrainingModel()
        helper(model, True, True, BatchNormLayer)
        self.assertFalse(model.features.training)
        self.assertFalse(model.bn.training)
        self.assertTrue(model.classifier.training)

    def test_disabling_bn_freeze_retains_legacy_fine_tune_mode(self):
        helper = getattr(training, 'configure_training_mode', None)
        self.assertIsNotNone(helper)
        model = TrainingModel()
        helper(model, False, False, BatchNormLayer)
        self.assertTrue(model.bn.training)

    def test_invalid_flags_fail_before_changing_model_state(self):
        helper = getattr(training, 'configure_training_mode', None)
        self.assertIsNotNone(helper)
        for flags in ((0, True), (False, 'false')):
            model = TrainingModel()
            with self.subTest(flags=flags), self.assertRaises(ValueError):
                helper(model, *flags, BatchNormLayer)
            self.assertFalse(model.classifier.training)

    def test_source_breakdown_exposes_aggregate_hidden_uncertainty(self):
        helper = getattr(training, 'validation_source_report', None)
        self.assertIsNotNone(helper, 'Validation diagnostics have no source breakdown')
        scores = [row('sv2026-1', 'IN_SCOPE', .95), row('sv2026-2', 'IN_SCOPE', .85),
                  row('commons-1', 'IN_SCOPE', .5), row('commons-2', 'IN_SCOPE', .9),
                  row('oi-1', 'OUT_OF_SCOPE', .91, 'OTHER_ANIMAL'),
                  row('oi-2', 'OUT_OF_SCOPE', .05, 'OTHER_ANIMAL')]
        report = helper(scores, .2, .8)
        self.assertEqual(report['cohort'], 'val')
        self.assertEqual(report['sources']['SIDEVIEWCOWS']['IN_SCOPE']['accepted_rate'], 1.0)
        self.assertEqual(report['sources']['COMMONS']['IN_SCOPE']['accepted_rate'], .5)
        self.assertEqual(report['sources']['COMMONS']['IN_SCOPE']['UNCERTAIN'], 1)
        self.assertEqual(report['sources']['OPEN_IMAGES']['OUT_OF_SCOPE']['accepted_rate'], .5)
        self.assertEqual(report['sources']['COMMONS']['OUT_OF_SCOPE']['total'], 0)
        self.assertIsNone(report['sources']['COMMONS']['OUT_OF_SCOPE']['accepted_rate'])

    def test_source_report_rejects_test_holdout_and_nonfinite_scores(self):
        helper = getattr(training, 'validation_source_report', None)
        self.assertIsNotNone(helper)
        for scores in ([row('commons-1', 'IN_SCOPE', .9, split='test')],
                       [row('commons-1', 'IN_SCOPE', .9, split='holdout')],
                       [row('commons-1', 'IN_SCOPE', float('nan'))]):
            with self.subTest(scores=scores), self.assertRaises(ValueError):
                helper(scores, .2, .8)

    def test_source_report_is_persisted_before_any_test_score(self):
        validation = [row('commons-in', 'IN_SCOPE', .9, 'CATTLE_SKIN_CLOSEUP'),
                      row('oi-out', 'OUT_OF_SCOPE', .1, 'OTHER_ANIMAL')]
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            def test_supplier():
                self.assertTrue((root / 'validation-source-report.json').is_file(),
                                'Source diagnostics missing when test evaluation starts')
                diagnostic = json.loads((root / 'validation-source-report.json').read_text())
                self.assertEqual(diagnostic['cohort'], 'val')
                self.assertEqual(diagnostic['model_sha256'], 'a' * 64)
                return [row('test-1', 'IN_SCOPE', .9, 'CATTLE_SKIN_CLOSEUP', 'test'),
                        row('test-2', 'OUT_OF_SCOPE', .1, 'OTHER_ANIMAL', 'test')]
            training.write_development_reports(root, validation, test_supplier, 'a' * 64, 'b' * 64)

    def test_no_feasible_policy_still_saves_raw_source_diagnostics(self):
        validation = [row('commons-in', 'IN_SCOPE', .1, 'CATTLE_SKIN_CLOSEUP'),
                      row('oi-out', 'OUT_OF_SCOPE', .9, 'OTHER_ANIMAL')]
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            def forbidden_test():
                self.fail('Infeasible validation must not read test')
            with self.assertRaises(ValueError):
                training.write_development_reports(root, validation, forbidden_test, 'a' * 64, 'b' * 64)
            self.assertTrue((root / 'validation-source-report.json').is_file())
            report = json.loads((root / 'validation-source-report.json').read_text())
            self.assertFalse(report['policy_selected'])
            self.assertEqual(report['sources']['COMMONS']['IN_SCOPE']['score_mean'], .1)
            self.assertNotIn('ACCEPTED', report['sources']['COMMONS']['IN_SCOPE'])
            self.assertFalse((root / 'scope-gate.policy.json').exists())

    @unittest.skipUnless(importlib.util.find_spec('torch'), 'Numerical Torch test requires training environment')
    def test_real_bn_running_stats_stay_fixed_but_affine_gradients_remain(self):
        import torch
        from torch import nn
        model = nn.Sequential(nn.BatchNorm2d(3), nn.Dropout(.2), nn.Flatten(), nn.Linear(12, 2))
        model.features = nn.Sequential()  # Only the fine-tune branch is used here.
        bn = model[0]
        before = (bn.running_mean.clone(), bn.running_var.clone(), bn.num_batches_tracked.clone())
        training.configure_training_mode(model, False, True, nn.modules.batchnorm._BatchNorm)
        model(torch.arange(24, dtype=torch.float32).reshape(2, 3, 2, 2)).sum().backward()
        for initial, actual in zip(before, (bn.running_mean, bn.running_var, bn.num_batches_tracked)):
            self.assertTrue(torch.equal(initial, actual))
        self.assertIsNotNone(bn.weight.grad)
        self.assertTrue(model[1].training)


if __name__ == '__main__':
    unittest.main()
