"""Scope experiment must not silently alter the cohort or consult test on failure."""
import ast
import copy
import hashlib
import importlib
import json
from pathlib import Path
import sys
import tempfile
from types import SimpleNamespace
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
try:
    module = importlib.import_module('vision_scope_efficientnet')
except ModuleNotFoundError:
    module = None


def cohort(good=True):
    return [dict(image_id='cow', scope_label='IN_SCOPE', subtype='CATTLE_SKIN_CLOSEUP',
                 split='val', score=.9),
            dict(image_id='pig', scope_label='OUT_OF_SCOPE', subtype='OTHER_ANIMAL',
                 split='val', score=.1 if good else .95)]


class EfficientNetScopeTest(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(module, 'EfficientNet experiment tooling not implemented')

    def test_epoch_diagnostics_distinguish_scope_feasibility_from_fixed_half_threshold(self):
        report = module.epoch_scope_summary(cohort())
        self.assertTrue(report['policy_feasible'])
        self.assertEqual(report['at_high_0_5']['in_scope']['ACCEPTED'], 1)
        self.assertEqual(report['at_high_0_5']['out_of_scope']['ACCEPTED'], 0)
        report = module.epoch_scope_summary(cohort(False))
        self.assertFalse(report['policy_feasible'])
        self.assertIsNone(report['validation_policy'])
        self.assertEqual(report['at_high_0_5']['out_of_scope']['ACCEPTED'], 1)

    def test_epoch_diagnostics_reject_test_nan_and_missing_required_subgroup(self):
        for mutation in ('test','nan','no-closeup'):
            rows = cohort()
            if mutation=='test':
                for row in rows: row['split']='test'
            elif mutation=='nan': rows[0]['score']=float('nan')
            else: rows[0]['subtype']='CATTLE_CONTEXT'
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                module.epoch_scope_summary(rows)

    def test_infeasible_export_saves_evidence_without_reading_test(self):
        with tempfile.TemporaryDirectory() as directory:
            run=Path(directory)
            def forbidden_test():
                self.fail('Test was consulted for infeasible validation')
            result=module.write_single_candidate_reports(run,cohort(False),forbidden_test,'a'*64,'b'*64)
            self.assertFalse(result['historical_test_evaluated'])
            self.assertIsNone(result['winner'])
            self.assertEqual(json.loads((run/'policy-selection-failure.json').read_text())['status'],
                             'VALIDATION_GOALS_NOT_MET')
            self.assertFalse((run/'scope-gate.policy.json').exists())
            self.assertEqual(json.loads((run/'validation-scores.json').read_text())[0]['image_id'],'cow')

    def test_feasible_candidate_locks_policy_before_calling_test_once(self):
        with tempfile.TemporaryDirectory() as directory:
            run=Path(directory)
            calls=[]
            def read_test():
                self.assertTrue((run/'scope-gate.policy.json').is_file())
                self.assertTrue((run/'single-candidate-report.json').is_file())
                calls.append(True)
                rows=cohort()
                for row in rows: row['split']='test'
                return rows
            result=module.write_single_candidate_reports(run,cohort(),read_test,'a'*64,'b'*64)
            self.assertEqual(len(calls),1)
            self.assertTrue(result['historical_test_evaluated'])
            self.assertFalse(result['enforce_authorized'])
            self.assertFalse(json.loads((run/'development-test-report.json').read_text())['meets_release_criteria'])

    def test_bad_scores_hash_or_reused_report_cannot_be_accepted(self):
        for mutation in ('test','hash','nan'):
            with tempfile.TemporaryDirectory() as directory:
                rows=cohort()
                if mutation=='test': rows[0]['split']='test'
                if mutation=='nan': rows[0]['score']=float('nan')
                digest='invalid' if mutation=='hash' else 'a'*64
                with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                    module.write_single_candidate_reports(Path(directory),rows,lambda: [],digest,'b'*64)
        with tempfile.TemporaryDirectory() as directory:
            run=Path(directory)
            (run/'single-candidate-report.json').write_text('original')
            with self.assertRaises(FileExistsError):
                module.write_single_candidate_reports(run,cohort(False),lambda: [],'a'*64,'b'*64)
            self.assertEqual((run/'single-candidate-report.json').read_text(),'original')

    def test_builder_runs_efficientnet_factory_and_preserves_two_class_output(self):
        notebook=json.loads((Path(__file__).resolve().parent/'fixtures/scope_v8_r2_recipe.ipynb')
            .read_text(encoding='utf-8'))
        original=copy.deepcopy(notebook)
        built=module.build_efficientnet_notebook(notebook,'1'*64)
        self.assertEqual(notebook,original,'Builder changed historical notebook')
        for cell in built['cells']:
            if cell['cell_type']=='code':
                ast.parse(''.join(cell['source']))
                self.assertIsNone(cell['execution_count'])
                self.assertEqual(cell['outputs'],[])
        ctx={}
        exec(''.join(built['cells'][1]['source']),ctx)
        self.assertEqual(ctx['EXPECTED_MANIFEST_SHA256'],'1'*64)
        self.assertEqual((ctx['HEAD_EPOCHS'],ctx['FINE_EPOCHS'],ctx['SEED'],ctx['BATCH_SIZE']), (2,8,42,32))
        training=ast.parse(''.join(built['cells'][6]['source']))
        function=next(node for node in training.body if isinstance(node,ast.FunctionDef) and node.name=='train_candidate')
        factory=[]
        for node in function.body:
            if isinstance(node,ast.Assign) and any(
                    isinstance(t,ast.Name) and t.id in {'weights','model'} or isinstance(t,ast.Subscript)
                    for t in node.targets):
                factory.append(node)
            if len(factory)==3: break
        weights=object()
        actual_model=SimpleNamespace(classifier=[SimpleNamespace(in_features=1280)])
        def factory_model(*,weights):
            self.assertIs(weights,expected_weights)
            return actual_model
        expected_weights=weights
        factory_ctx=dict(ALLOW_PRETRAINED_DOWNLOAD=True,
            torchvision=SimpleNamespace(models=SimpleNamespace(
                EfficientNet_B0_Weights=SimpleNamespace(IMAGENET1K_V1=weights),efficientnet_b0=factory_model)),
            nn=SimpleNamespace(Linear=lambda inputs,outputs:(inputs,outputs)))
        exec(compile(ast.Module(body=factory,type_ignores=[]),'<factory>','exec'),factory_ctx)
        self.assertEqual(actual_model.classifier[-1],(1280,2))

    def test_builder_rejects_unexpected_recipe_or_invalid_binding(self):
        with self.assertRaises(ValueError):
            module.build_efficientnet_notebook({'cells':[]},'a'*64)
        with self.assertRaises(ValueError):
            module.build_efficientnet_notebook({'cells':[]},'invalid')

    def test_v9_guard_binds_backbone_recipe_and_blocks_historical_permission(self):
        template=json.loads((Path(__file__).resolve().parent/'fixtures/scope_v8_r2_recipe.ipynb')
            .read_text(encoding='utf-8'))
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            (root/'evidence').mkdir()
            manifest=root/'scope_manifest.csv'
            manifest.write_text('fixture bytes')
            digest=hashlib.sha256(manifest.read_bytes()).hexdigest()
            notebook=module.build_efficientnet_notebook(template,digest)
            ctx={}
            exec(''.join(notebook['cells'][1]['source']),ctx)
            ctx.update(BUNDLE=root,MANIFEST=manifest,json=json,hashlib=hashlib,
                       importlib=SimpleNamespace(util=SimpleNamespace(find_spec=lambda name:object())))
            guard=''.join(notebook['cells'][3]['source'])
            permission={'approval_reference':ctx['TRAINING_APPROVAL_REFERENCE'],
                'approved_manifest_sha256':digest,'model_version':ctx['MODEL_VERSION'],'architecture':'efficientnet_b0',
                'recipe':{'seed':42,'batch_size':32,'head_epochs':2,'fine_epochs':8,'freeze_batchnorm_stats':True,
                          'sampler':'B','sampling_mix':.25,'checkpoint_selection':'minimum_validation_loss'},
                'training_authorized':True,'colab_private_upload_authorized':True,'pretrained_download_authorized':True}
            (root/'evidence/training-run-approval-v8.json').write_text(json.dumps(permission))
            with self.assertRaises(ValueError): exec(guard,dict(ctx))
            approval_path=root/'evidence/training-run-approval-v9.json'
            approval_path.write_text(json.dumps(permission))
            exec(guard,dict(ctx))
            for key,value in [('HEAD_EPOCHS',3),('MODEL_VERSION','old-model'),
                              ('TRAINING_APPROVAL_REFERENCE','old-permission'),('EVALUATE_NEW_HOLDOUT',True),
                              ('ALLOW_PRETRAINED_DOWNLOAD',False)]:
                invalid=dict(ctx)
                invalid[key]=value
                with self.subTest(key=key), self.assertRaises(ValueError): exec(guard,invalid)


if __name__=='__main__': unittest.main()
