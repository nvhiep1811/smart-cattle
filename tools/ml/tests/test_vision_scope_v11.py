"""V11 changes sampling only and must lock validation before consulting test."""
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
    module = importlib.import_module('vision_scope_v11')
except ModuleNotFoundError:
    module = None


def scores(positive=.9, negative=.1):
    return [dict(image_id='cow', scope_label='IN_SCOPE', subtype='CATTLE_SKIN_CLOSEUP',
                 split='val', score=positive, sha256='a'*64, source_group='cow-family'),
            dict(image_id='pig', scope_label='OUT_OF_SCOPE', subtype='OTHER_ANIMAL',
                 split='val', score=negative, sha256='b'*64, source_group='pig-family')]


class ScopeV11Test(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(module, 'V11 tooling not implemented')
        self.train = [dict(image_id='train-cow', scope_label='IN_SCOPE', subtype='CATTLE_SKIN_CLOSEUP',
                           split='train', source_group='train-cow'),
                      dict(image_id='train-pig', scope_label='OUT_OF_SCOPE', subtype='OTHER_ANIMAL',
                           split='train', source_group='train-pig')]

    def test_validation_selection_uses_normalized_loss_and_retains_baseline_on_tie(self):
        for candidate, expected in [(scores(.95,.05),'V11'), (scores(.8,.2),'V10'), (scores(),'V10')]:
            with self.subTest(winner=expected):
                result = module.compare_validation(scores(), candidate, self.train)
                self.assertEqual(result['winner'], expected)
                self.assertAlmostEqual(result['baseline_validation_loss'], .1053605156578263)
                self.assertEqual(result['selection_cohort'], 'val')

    def test_infeasible_candidate_cannot_win_with_low_average_loss(self):
        candidate = scores(.999,.9999)
        result = module.compare_validation(scores(), candidate, self.train)
        self.assertEqual(result['winner'], 'V10')
        self.assertFalse(result['candidate_policy_feasible'])

    def test_comparison_rejects_test_cohort_identity_or_label_drift(self):
        for field, value in [('split','test'), ('image_id','foreign'), ('sha256','c'*64),
                             ('scope_label','OUT_OF_SCOPE'), ('source_group','foreign'), ('score',float('nan'))]:
            candidate = scores(); candidate[0][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                module.compare_validation(scores(), candidate, self.train)

    def test_realized_sampling_counts_include_repeats_and_omitted_images(self):
        report = module.realized_sampling_report(self.train, [2,0])
        self.assertEqual(report['draws'],2)
        self.assertEqual(report['unique_images_drawn'],1)
        self.assertEqual(report['class_counts'], {'IN_SCOPE':2,'OUT_OF_SCOPE':0})
        self.assertEqual(report['image_counts'], {'train-cow':2,'train-pig':0})
        for counts in ([1], [1,0], [-1,3], [True,1], [1.5,.5]):
            with self.subTest(counts=counts), self.assertRaises(ValueError):
                module.realized_sampling_report(self.train, counts)

    def test_only_selected_new_candidate_reads_test_after_persisted_selection_and_policy(self):
        for candidate, selected in [(scores(.95,.05),True), (scores(.8,.2),False)]:
            with tempfile.TemporaryDirectory() as folder:
                root = Path(folder); (root/'B').mkdir()
                calls=[]
                def test_supplier():
                    self.assertEqual(json.loads((root/'validation-comparison.json').read_text())['winner'],'V11')
                    self.assertTrue((root/'B/scope-gate.policy.json').is_file())
                    calls.append(True)
                    return [dict(r,split='test') for r in scores()]
                result = module.write_v11_reports(root, scores(), candidate, self.train,
                    test_supplier, 'a'*64, 'b'*64)
                self.assertEqual(len(calls), int(selected))
                self.assertEqual(result['new_historical_test_evaluated'], selected)
                self.assertFalse(result['enforce_authorized'])
                self.assertTrue((root/'B/validation-scores.json').is_file())

    def test_reused_result_files_are_not_overwritten_or_tested(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder); (root/'B').mkdir()
            (root/'validation-comparison.json').write_text('original')
            with self.assertRaises(FileExistsError):
                module.write_v11_reports(root,scores(),scores(.95,.05),self.train,
                    lambda:self.fail('Test consulted on collision'),'a'*64,'b'*64)
            self.assertEqual((root/'validation-comparison.json').read_text(),'original')

    def test_notebook_compiles_and_guard_binds_half_sampling_and_baseline(self):
        template=json.loads((Path(__file__).parent/'fixtures/scope_v8_r2_recipe.ipynb').read_text(encoding='utf-8'))
        original=copy.deepcopy(template)
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder); (root/'evidence').mkdir()
            manifest=root/'scope_manifest.csv'; manifest.write_text('fixture manifest')
            digest=hashlib.sha256(manifest.read_bytes()).hexdigest()
            baseline=root/'baseline-v10/binding.json'; baseline.parent.mkdir(); baseline.write_text('fixture binding')
            baseline_sha=hashlib.sha256(baseline.read_bytes()).hexdigest()
            notebook=module.build_v11_notebook(template,digest,baseline_sha)
            self.assertEqual(template,original)
            for cell in notebook['cells']:
                if cell['cell_type']=='code': compile(''.join(cell['source']),'<V11>','exec')
            ctx={};exec(''.join(notebook['cells'][1]['source']),ctx)
            ctx.update(BUNDLE=root,MANIFEST=manifest,hashlib=hashlib,json=json,
                importlib=SimpleNamespace(util=SimpleNamespace(find_spec=lambda name:object())))
            guard=''.join(notebook['cells'][3]['source'])
            permission=module.training_permission(digest,baseline_sha)
            path=root/'evidence/training-run-approval-v11.json';path.write_text(json.dumps(permission))
            exec(guard,dict(ctx))
            for name,value in [('SAMPLING_MIX',.25),('HEAD_EPOCHS',3),('EVALUATE_NEW_HOLDOUT',True),
                               ('BASELINE_BINDING_SHA256','e'*64)]:
                with self.subTest(name=name), self.assertRaises(ValueError):exec(guard,dict(ctx,**{name:value}))
            for name in ('training_authorized','colab_private_upload_authorized','pretrained_download_authorized'):
                invalid=dict(permission);invalid[name]=False;path.write_text(json.dumps(invalid))
                with self.subTest(name=name), self.assertRaises(ValueError):exec(guard,dict(ctx))
            path.unlink()
            (root/'evidence/training-run-approval-v10.json').write_text(json.dumps(permission))
            with self.assertRaises(ValueError):exec(guard,dict(ctx))

    def test_builder_rejects_modified_preprocessing_or_optimizer_template(self):
        template=json.loads((Path(__file__).parent/'fixtures/scope_v8_r2_recipe.ipynb').read_text(encoding='utf-8'))
        for index,before,after in [(4,'Image.Resampling.BILINEAR','Image.Resampling.BICUBIC'),
                                   (6,'weight_decay=1e-4','weight_decay=0.1')]:
            changed=copy.deepcopy(template)
            text=''.join(changed['cells'][index]['source'])
            self.assertIn(before,text)
            changed['cells'][index]['source']=text.replace(before,after).splitlines(True)
            with self.subTest(change=before), self.assertRaises(ValueError):
                module.build_v11_notebook(changed,'a'*64,'b'*64)

    def test_validation_ce_uses_unequal_training_class_weights(self):
        train=self.train+[dict(self.train[1],image_id='pig-2'),dict(self.train[1],image_id='pig-3')]
        value=module.weighted_validation_loss(scores(.8,.5),train)
        # Train prior IN=1/4, OUT=3/4; validation weighted CE = .75*(-ln .8)+.25*(-ln .5).
        self.assertAlmostEqual(value,.34064445862564363,places=12)

    def test_baseline_rejects_modified_artifact_and_manifest_bytes(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder);base=root/'baseline-v10';base.mkdir()
            manifest=root/'scope_manifest.csv';manifest.write_text('fixture')
            digest=hashlib.sha256(manifest.read_bytes()).hexdigest()
            (base/'scope-gate.onnx').write_bytes(b'non-executable fixture; hash only')
            model_digest=hashlib.sha256((base/'scope-gate.onnx').read_bytes()).hexdigest()
            (base/'scope-gate.metadata.json').write_text(json.dumps({
                'architecture':'efficientnet_b0','class_names':['OUT_OF_SCOPE','IN_SCOPE'],
                'manifest_sha256':digest,'model_sha256':model_digest,'input_size':[224,224],'seed':42}))
            (base/'validation-scores.json').write_text(json.dumps(scores()))
            names=('scope-gate.onnx','scope-gate.metadata.json','validation-scores.json')
            binding={'schema_version':1,'manifest_sha256':digest,
                     'files':{n:hashlib.sha256((base/n).read_bytes()).hexdigest() for n in names},
                     'corrected_validation_loss':.1053605156578263}
            (base/'binding.json').write_text(json.dumps(binding))
            reviewed=self.train+scores()
            self.assertEqual(module.load_baseline(root,reviewed),scores())
            for name in names:
                path=base/name;original=path.read_bytes();path.write_bytes(original+b'changed')
                with self.subTest(name=name),self.assertRaises(ValueError):module.load_baseline(root,reviewed)
                path.write_bytes(original)
            manifest.write_text('changed fixture')
            with self.assertRaises(ValueError):module.load_baseline(root,reviewed)


if __name__=='__main__':unittest.main()
