"""The independent notebook must compile and fail safely before using unreviewed data."""
import json
import ast
import csv
import hashlib
from pathlib import Path
import tempfile
import unittest
from types import SimpleNamespace

from PIL import Image


class ScopeNotebookTest(unittest.TestCase):
    def test_notebook_code_compiles_and_preflight_rejects_missing_bundle(self):
        path = Path(__file__).resolve().parents[1] / 'vision_input_scope_gate_training.ipynb'
        self.assertTrue(path.is_file(), 'Separate gate notebook is not implemented')
        notebook = json.loads(path.read_text(encoding='utf-8'))
        code = [c for c in notebook['cells'] if c['cell_type'] == 'code']
        for index, cell in enumerate(code):
            compile(''.join(cell['source']), f'gate-cell-{index}', 'exec')
        first = next(c for c in code if c.get('metadata', {}).get('tags') == ['configuration'])
        guard = next(c for c in code if c.get('metadata', {}).get('tags') == ['preflight'])
        context = {}
        exec(''.join(first['source']), context)
        with self.assertRaises((FileNotFoundError, ValueError)):
            exec(''.join(guard['source']), context)
        self.assertNotIn('model', context)

    def test_approved_data_preflight_runs_without_torch_or_training(self):
        notebook = json.loads((Path(__file__).resolve().parents[1] /
                               'vision_input_scope_gate_training.ipynb').read_text(encoding='utf-8'))
        guard = next(c for c in notebook['cells']
                     if c.get('metadata', {}).get('tags') == ['preflight'])
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            images = root / 'images'
            images.mkdir()
            rows = []
            phashes = ('0000000000000000', 'ffffffffffffffff', 'aaaaaaaaaaaaaaaa',
                       '5555555555555555', '3333333333333333', 'cccccccccccccccc')
            for i, split in enumerate(('train', 'train', 'val', 'val', 'test', 'test')):
                path = images / f'{i}.png'
                Image.new('RGB', (10, 10), (i * 30, 40, 80)).save(path)
                rows.append(dict(image_id=str(i), relative_path=path.name,
                    sha256=hashlib.sha256(path.read_bytes()).hexdigest(), phash=phashes[i],
                    source_group=f'source-{i}', group_id=f'group-{i}', source='fixture',
                    license='test-only', reviewer='fixture', reason='controlled label',
                    subtype='CATTLE_CONTEXT', scope_label='IN_SCOPE' if i % 2 else 'OUT_OF_SCOPE',
                    split=split, origin_partition='EXTERNAL', source_disease_split='NONE',
                    approval_reference='test-only', fresh_unseen='NO'))
            manifest = root / 'scope_manifest.csv'
            with manifest.open('w', encoding='utf-8', newline='') as stream:
                writer = csv.DictWriter(stream, fieldnames=list(rows[0]))
                writer.writeheader()
                writer.writerows(rows)
            context = dict(BUNDLE=root, DATA_ROOT=images, MANIFEST=manifest,
                           TOOLS=Path(__file__).resolve().parents[1])
            exec(''.join(guard['source']), context)
            self.assertEqual(len(context['development']), 6)
            self.assertNotIn('model', context)
            self.assertFalse(any(root.glob('run-*')))
            context['EXPECTED_MANIFEST_SHA256'] = '0' * 64
            with self.assertRaises(ValueError):
                exec(''.join(guard['source']), context)

    def test_training_requires_explicit_run_approval_before_imports(self):
        notebook = json.loads((Path(__file__).resolve().parents[1] /
                               'vision_input_scope_gate_training.ipynb').read_text(encoding='utf-8'))
        guard = next((c for c in notebook['cells']
                      if c.get('metadata', {}).get('tags') == ['training-dependencies']), None)
        self.assertIsNotNone(guard, 'Notebook has no independent training authorization boundary')
        context = {'TRAINING_APPROVAL_REFERENCE': ''}
        with self.assertRaises(ValueError):
            exec(''.join(guard['source']), context)
        self.assertNotIn('torch', context)
        self.assertNotIn('model', context)

    def test_training_history_survives_an_export_failure(self):
        notebook = json.loads((Path(__file__).resolve().parents[1] /
                               'vision_input_scope_gate_training.ipynb').read_text(encoding='utf-8'))
        cells = [c for c in notebook['cells'] if c['cell_type'] == 'code']
        evidence = next((c for c in cells if c.get('metadata', {}).get('tags') == ['training-evidence']), None)
        self.assertIsNotNone(evidence, 'No persisted training evidence before ONNX export')
        export = next(c for c in cells if c.get('metadata', {}).get('tags') == ['export'])
        self.assertLess(cells.index(evidence), cells.index(export))
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            manifest = root / 'manifest.csv'
            manifest.write_text('fixture manifest', encoding='utf-8')
            context = dict(json=json, hashlib=hashlib, RUN=root, MANIFEST=manifest,
                history=[{'epoch': 1, 'train_loss': .6, 'val_loss': .7}], DEVICE='fixture-cpu',
                SEED=42, MODEL_VERSION='fixture-baseline', ALLOW_PRETRAINED_DOWNLOAD=False, best_epoch=1, phases=[],
                TRAINING_APPROVAL_REFERENCE='test-only', FREEZE_BATCHNORM_STATS=True)
            definitions = [node for c in cells for node in ast.parse(''.join(c['source'])).body
                           if isinstance(node, ast.FunctionDef) and node.name in ('save_json', 'sha')]
            exec(compile(ast.Module(body=definitions, type_ignores=[]), 'notebook-helpers', 'exec'), context)
            def export_failure(*args, **kwargs):
                raise RuntimeError('controlled external exporter failure')
            context.update(torch=SimpleNamespace(__version__='fixture',
                from_numpy=lambda array: SimpleNamespace(unsqueeze=lambda dim: object()),
                onnx=SimpleNamespace(export=export_failure)),
                torchvision=SimpleNamespace(__version__='fixture'), ort=SimpleNamespace(__version__='fixture'),
                tensor_image=lambda path: None, val_rows=[{'absolute_path': 'test-only'}], model=object())
            exec(''.join(evidence['source']), context)
            with self.assertRaises(RuntimeError):
                exec(''.join(export['source']), context)
            report = json.loads((root / 'training-report.json').read_text())
            self.assertEqual(report['history'], [{'epoch': 1, 'train_loss': .6, 'val_loss': .7}])
            self.assertEqual(report['best_epoch'], 1)
            self.assertFalse((root / 'scope-gate.policy.json').exists())
            export_failure_report = json.loads((root / 'export-report.json').read_text())
            self.assertEqual(export_failure_report['status'], 'EXPORT_OR_PARITY_FAILED')


if __name__ == '__main__':
    unittest.main()
