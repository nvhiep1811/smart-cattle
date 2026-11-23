"""V12 must augment train only and never choose from historical test."""
import ast
import copy
import hashlib
import importlib
import json
from pathlib import Path
import random
import sys
import tempfile
from types import SimpleNamespace
import unittest

import numpy as np
from PIL import Image, ImageOps

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
try:
    module=importlib.import_module('vision_scope_v12')
except ModuleNotFoundError:
    module=None


def score_rows(positive=.9,negative=.1):
    return [dict(image_id='cow',scope_label='IN_SCOPE',subtype='CATTLE_SKIN_CLOSEUP',
                 split='val',score=positive,sha256='a'*64,source_group='cow'),
            dict(image_id='pig',scope_label='OUT_OF_SCOPE',subtype='OTHER_ANIMAL',
                 split='val',score=negative,sha256='b'*64,source_group='pig')]


class ScopeV12Test(unittest.TestCase):
    def setUp(self):
        self.assertIsNotNone(module,'V12 tooling not implemented')
        self.template=json.loads((Path(__file__).parent/'fixtures/scope_v8_r2_recipe.ipynb').read_text(encoding='utf-8'))
        self.train=[dict(r,split='train',image_id='train-'+r['image_id']) for r in score_rows()]

    def test_expanded_rotation_keeps_canvas_and_does_not_mutate_input(self):
        class Extremes:
            def __init__(self):self.ranges=[]
            def uniform(self,low,high):
                self.ranges.append((low,high))
                return high if len(self.ranges)==1 else 1.
        image=Image.new('RGB',(101,41),(200,30,20));original=image.tobytes();rng=Extremes()
        try:
            transformed=module.augment_training_image(image,rng)
            try:
                self.assertGreater(transformed.width,101)
                self.assertGreater(transformed.height,41)
                self.assertEqual(rng.ranges,[(-10.,10.),(.85,1.15),(.85,1.15)])
                self.assertEqual(image.tobytes(),original)
                pixels=np.asarray(transformed)
                self.assertGreater(np.count_nonzero(pixels[:,:,0]>180),3900)
            finally:transformed.close()
        finally:image.close()

    def test_real_augmentation_is_seeded_and_changes_training_pixels(self):
        image=Image.new('RGB',(97,61),(70,110,180))
        try:
            first=module.augment_training_image(image,random.Random(42))
            second=module.augment_training_image(image,random.Random(42))
            third=module.augment_training_image(image,random.Random(43))
            try:
                self.assertEqual((first.size,first.tobytes()),(second.size,second.tobytes()))
                self.assertNotEqual((first.size,first.tobytes()),(third.size,third.tobytes()))
                self.assertNotEqual(first.getpixel((first.width//2,first.height//2)),image.getpixel((48,30)))
            finally:first.close();second.close();third.close()
        finally:image.close()

    def test_generated_preprocess_changes_train_but_keeps_evaluation_exact(self):
        notebook=module.build_v12_notebook(self.template,'a'*64,'b'*64)
        tree=ast.parse(''.join(notebook['cells'][4]['source']))
        fn=next(n for n in tree.body if isinstance(n,ast.FunctionDef) and n.name=='tensor_image')
        ctx={'Image':Image,'ImageOps':ImageOps,'np':np,'random':random.Random(42),
             'augment_training_image':module.augment_training_image,
             'MEAN':np.asarray([.485,.456,.406],dtype=np.float32),
             'STD':np.asarray([.229,.224,.225],dtype=np.float32)}
        exec(compile(ast.Module(body=[fn],type_ignores=[]),'<V12 preprocess>','exec'),ctx)
        with tempfile.TemporaryDirectory() as folder:
            path=Path(folder)/'fixture.png'
            with Image.new('RGB',(97,61),(70,110,180)) as image:image.save(path)
            expected=((np.broadcast_to(np.array([70,110,180],dtype=np.float32)/255.,(224,224,3))
                       -ctx['MEAN'])/ctx['STD']).transpose(2,0,1)
            actual=ctx['tensor_image'](path,augment=False)
            np.testing.assert_array_equal(actual,expected)
            train=ctx['tensor_image'](path,augment=True)
            self.assertEqual(train.shape,(3,224,224));self.assertEqual(train.dtype,np.float32)
            self.assertTrue(np.isfinite(train).all())
            self.assertFalse(np.array_equal(train,actual))

    def test_guard_blocks_wrong_mix_augmentation_permissions_or_baseline(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder);(root/'evidence').mkdir();(root/'baseline-v10').mkdir()
            manifest=root/'scope_manifest.csv';manifest.write_text('manifest')
            binding=root/'baseline-v10/binding.json';binding.write_text('binding')
            digest=hashlib.sha256(manifest.read_bytes()).hexdigest()
            binding_sha=hashlib.sha256(binding.read_bytes()).hexdigest()
            notebook=module.build_v12_notebook(self.template,digest,binding_sha)
            ctx={};exec(''.join(notebook['cells'][1]['source']),ctx)
            ctx.update(BUNDLE=root,MANIFEST=manifest,hashlib=hashlib,json=json,
                       importlib=SimpleNamespace(util=SimpleNamespace(find_spec=lambda name:object())))
            permission=module.training_permission(digest,binding_sha)
            path=root/'evidence/training-run-approval-v12.json';path.write_text(json.dumps(permission))
            guard=''.join(notebook['cells'][3]['source'])
            exec(guard,dict(ctx))
            for name,value in [('SAMPLING_MIX',.5),('MODEL_VERSION','old'),('HEAD_EPOCHS',3),
                               ('BASELINE_BINDING_SHA256','c'*64),('EVALUATE_NEW_HOLDOUT',True),
                               ('AUGMENTATION_POLICY',dict(ctx['AUGMENTATION_POLICY'],rotation_degrees=30))]:
                with self.subTest(name=name),self.assertRaises(ValueError):exec(guard,dict(ctx,**{name:value}))
            for name,field,value in [('SEED','seed',43),('BATCH_SIZE','batch_size',64),
                                     ('HEAD_EPOCHS','head_epochs',20),('FINE_EPOCHS','fine_epochs',20),
                                     ('FREEZE_BATCHNORM_STATS','freeze_batchnorm_stats',False)]:
                altered=copy.deepcopy(permission);altered['recipe'][field]=value
                path.write_text(json.dumps(altered))
                with self.subTest(cochanged=name),self.assertRaises(ValueError):
                    exec(guard,dict(ctx,**{name:value}))
            for name,field,value in [('MODEL_VERSION','model_version','other-model'),
                                     ('TRAINING_APPROVAL_REFERENCE','approval_reference','other-approval')]:
                altered=copy.deepcopy(permission);altered[field]=value;path.write_text(json.dumps(altered))
                with self.subTest(cochanged=name),self.assertRaises(ValueError):
                    exec(guard,dict(ctx,**{name:value}))
            path.write_text(json.dumps(permission))
            for name in ('training_authorized','colab_private_upload_authorized','pretrained_download_authorized'):
                altered=copy.deepcopy(permission);altered[name]=False;path.write_text(json.dumps(altered))
                with self.subTest(permission=name),self.assertRaises(ValueError):exec(guard,dict(ctx))
            altered=copy.deepcopy(permission);altered['augmentation']['brightness']=[.5,1.5]
            path.write_text(json.dumps(altered))
            with self.assertRaises(ValueError):exec(guard,dict(ctx))
            path.write_text(json.dumps(permission))
            missing=dict(ctx,importlib=SimpleNamespace(util=SimpleNamespace(find_spec=lambda name:None)))
            with self.assertRaises(ValueError):exec(guard,missing)

    def test_builder_preserves_template_and_all_cells_compile(self):
        original=copy.deepcopy(self.template)
        notebook=module.build_v12_notebook(self.template,'a'*64,'b'*64)
        self.assertEqual(self.template,original)
        for cell in notebook['cells']:
            if cell['cell_type']=='code':
                compile(''.join(cell['source']),'<V12>','exec')
                self.assertEqual(cell['outputs'],[]);self.assertIsNone(cell['execution_count'])
        mutated=copy.deepcopy(self.template)
        mutated['cells'][4]['source']=''.join(mutated['cells'][4]['source']).replace('BILINEAR','BICUBIC').splitlines(True)
        with self.assertRaises(ValueError):module.build_v12_notebook(mutated,'a'*64,'b'*64)

    def test_new_winner_reads_test_only_after_selection_and_policy_are_saved(self):
        for candidate,selected in [(score_rows(.95,.05),True),(score_rows(.8,.2),False),(score_rows(),False)]:
            with tempfile.TemporaryDirectory() as folder:
                root=Path(folder);(root/'B').mkdir();calls=[]
                def supplier():
                    self.assertEqual(json.loads((root/'validation-comparison.json').read_text())['winner'],'V12')
                    self.assertTrue((root/'B/scope-gate.policy.json').is_file())
                    calls.append(True)
                    return [dict(r,split='test') for r in score_rows()]
                result=module.write_v12_reports(root,score_rows(),candidate,self.train,supplier,'a'*64,'b'*64)
                self.assertEqual(result['winner'],'V12' if selected else 'V10')
                self.assertEqual(len(calls),int(selected))
                self.assertEqual(result['new_historical_test_evaluated'],selected)
                self.assertFalse(result['enforce_authorized'])

    def test_existing_report_is_not_overwritten_and_invalid_test_labels_cannot_select(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder);(root/'B').mkdir();path=root/'validation-comparison.json';path.write_text('old')
            with self.assertRaises(FileExistsError):
                module.write_v12_reports(root,score_rows(),score_rows(.95,.05),self.train,
                                        lambda:self.fail('Test must not run'),'a'*64,'b'*64)
            self.assertEqual(path.read_text(),'old')
        candidate=score_rows();candidate[0]['split']='test'
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder);(root/'B').mkdir()
            with self.assertRaises(ValueError):
                module.write_v12_reports(root,score_rows(),candidate,self.train,
                                        lambda:self.fail('Test must not run'),'a'*64,'b'*64)


if __name__=='__main__':unittest.main()
