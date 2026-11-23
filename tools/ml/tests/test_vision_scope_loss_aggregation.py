"""Execute the generated recipe's aggregation, not a copy of its formula."""
import ast
import json
from pathlib import Path
import sys
from types import SimpleNamespace
import unittest

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from vision_scope_efficientnet import build_efficientnet_notebook


class ScalarLoss(float):
    def detach(self):
        return self


class Labels(np.ndarray):
    def to(self, device):
        return self


class ScopeLossAggregationTest(unittest.TestCase):
    def test_generated_epoch_loss_is_independent_of_batch_partition(self):
        # Three samples: CE=(1,2,4), weights=(1,1,3). Global CE=15/5=3.
        # Counting images instead of target weights produces 7/3, not 3.
        template = json.loads((Path(__file__).parent / 'fixtures/scope_v8_r2_recipe.ipynb')
                              .read_text(encoding='utf-8'))
        notebook = build_efficientnet_notebook(template, 'a' * 64)
        tree = ast.parse(''.join(notebook['cells'][6]['source']))
        function = next(n for n in tree.body if isinstance(n, ast.FunctionDef)
                        and n.name == 'train_candidate')
        for phase in ('train', 'val'):
            loader = next(n for n in ast.walk(function) if isinstance(n, ast.For)
                          and isinstance(n.iter, ast.Name) and n.iter.id == phase + '_loader')
            names = {phase + '_loss', phase + '_weight', 'batch_weight'}

            def aggregation_statement(node):
                if isinstance(node, ast.Assign):
                    return any(isinstance(t, ast.Name) and t.id in names for t in node.targets)
                return (isinstance(node, ast.AugAssign) and isinstance(node.target, ast.Name)
                        and node.target.id in names)

            statements = [n for n in loader.body if aggregation_statement(n)]
            update = compile(ast.Module(body=statements, type_ignores=[]), '<recipe-loss>', 'exec')
            initializers = [n for n in ast.walk(function) if isinstance(n, ast.Assign)
                            and isinstance(n.value, ast.Constant) and n.value.value == 0.0
                            and any(isinstance(t, ast.Name) and t.id in
                                    {phase + '_loss', phase + '_weight'} for t in n.targets)]
            initialize = compile(ast.Module(body=initializers, type_ignores=[]), '<recipe-loss-init>', 'exec')
            if phase == 'train':
                history = next(n for n in ast.walk(function) if isinstance(n, ast.Call)
                               and isinstance(n.func, ast.Attribute) and n.func.attr == 'append'
                               and isinstance(n.func.value, ast.Name) and n.func.value.id == 'history')
                record = history.args[0]
                result = record.values[next(i for i, k in enumerate(record.keys)
                                            if isinstance(k, ast.Constant) and k.value == 'train_loss')]
                finish = compile(ast.Expression(body=result), '<recipe-train-mean>', 'eval')
            else:
                division = next(n for n in ast.walk(function) if isinstance(n, ast.AugAssign)
                                and isinstance(n.target, ast.Name) and n.target.id == 'val_loss'
                                and isinstance(n.op, ast.Div))
                finish = compile(ast.Module(body=[division], type_ignores=[]), '<recipe-val-mean>', 'exec')

            for sizes, batches in (
                ((2, 1), [([0, 0], 1.5), ([1], 4.0)]),
                ((1, 2), [([0], 1.0), ([0, 1], 3.5)]),
                ((3,), [([0, 0, 1], 3.0)]),
                ((1, 1, 1), [([0], 1.0), ([0], 2.0), ([1], 4.0)]),
            ):
                with self.subTest(phase=phase, batches=sizes):
                    ctx = {'loss_fn': SimpleNamespace(weight=np.array([1.0, 3.0])),
                           'train_rows': [None] * 3, 'val_rows': [None] * 3, 'DEVICE': 'cpu'}
                    exec(initialize, ctx)
                    for labels, mean_loss in batches:
                        ctx.update(labels=np.asarray(labels).view(Labels), loss=ScalarLoss(mean_loss))
                        exec(update, ctx)
                    if phase == 'train':
                        value = eval(finish, ctx)
                    else:
                        exec(finish, ctx)
                        value = ctx['val_loss']
                    self.assertAlmostEqual(value, 3.0, places=12)


if __name__ == '__main__':
    unittest.main()
