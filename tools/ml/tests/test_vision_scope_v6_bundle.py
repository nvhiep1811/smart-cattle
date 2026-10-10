"""V6 local approval is not training approval; selection cannot consult test."""
import copy
import hashlib
import json
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from PIL import Image


def scores(good=True):
    return [dict(image_id='p', scope_label='IN_SCOPE', subtype='CATTLE_SKIN_CLOSEUP',
                 split='val', score=.9),
            dict(image_id='n', scope_label='OUT_OF_SCOPE', subtype='OTHER_ANIMAL',
                 split='val', score=.1 if good else .95)]


class V6BundleTest(unittest.TestCase):
    def test_selection_uses_validation_rates_loss_and_stable_tie_not_test(self):
        from vision_scope_v6_bundle import select_comparison_candidate
        a=dict(name='A', validation_scores=scores(), validation_loss=.2, test_accuracy=0)
        b=dict(name='B', validation_scores=scores(), validation_loss=.3, test_accuracy=1)
        self.assertIs(select_comparison_candidate([b,a]), a)
        b['validation_loss']=.2
        self.assertIs(select_comparison_candidate([b,a]), a)
        a['validation_scores']=scores(False)
        self.assertIs(select_comparison_candidate([a,b]), b)
        b['validation_scores']=scores(False)
        self.assertIsNone(select_comparison_candidate([a,b]))

    def test_malformed_validation_cannot_be_treated_as_policy_failure(self):
        from vision_scope_v6_bundle import select_comparison_candidate
        for mutation in ('split', 'nan', 'missing', 'loss'):
            a=dict(name='A', validation_scores=scores(), validation_loss=.2)
            b=dict(name='B', validation_scores=scores(), validation_loss=.3)
            if mutation=='split': a['validation_scores'][0]['split']='test'
            if mutation=='nan': a['validation_scores'][0]['score']=float('nan')
            if mutation=='missing': a['validation_scores']=a['validation_scores'][:1]
            if mutation=='loss': a['validation_loss']=float('inf')
            with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                select_comparison_candidate([a,b])

    def test_report_evaluates_only_locked_winner_once_or_neither(self):
        from vision_scope_v6_bundle import write_comparison_reports
        for good, expected in ((False,0),(True,1)):
            with tempfile.TemporaryDirectory() as folder:
                root=Path(folder); candidates=[]; calls=[]
                for name in ('A','B'):
                    p=root/name; p.mkdir()
                    candidates.append(dict(name=name, run=p, validation_scores=scores(good),
                                           validation_loss=.2, model_sha256='a'*64, metadata_sha256='b'*64))
                def supplier(name):
                    self.assertTrue((root/'comparison-report.json').is_file())
                    self.assertTrue((root/name/'scope-gate.policy.json').is_file())
                    calls.append(name)
                    return [dict(r,split='test') for r in scores()]
                result=write_comparison_reports(root,candidates,supplier)
                self.assertEqual(len(calls),expected)
                self.assertEqual(result['winner'], 'A' if good else None)
                self.assertEqual((root/'B'/'development-test-report.json').exists(),False)
                self.assertTrue((root/'A'/'validation-scores.json').exists())

    def test_notebook_v6_guard_blocks_before_dependencies_or_run_creation(self):
        from vision_scope_v6_bundle import build_v6_notebook
        template=json.loads((Path(__file__).resolve().parents[1]/'vision_input_scope_gate_training.ipynb').read_text(encoding='utf-8'))
        before=copy.deepcopy(template)
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder); manifest=root/'scope_manifest.csv'; manifest.write_text('fixture')
            digest=hashlib.sha256(manifest.read_bytes()).hexdigest()
            notebook=build_v6_notebook(template,digest)
            for c in notebook['cells']:
                if c['cell_type']=='code': compile(''.join(c['source']),'<cell>','exec')
            config=next(c for c in notebook['cells'] if c.get('metadata',{}).get('tags')==['configuration'])
            guard=next(c for c in notebook['cells'] if c.get('metadata',{}).get('tags')==['training-dependencies'])
            ctx={};exec(''.join(config['source']),ctx); calls=[]
            ctx.update(BUNDLE=root,MANIFEST=manifest,json=json,hashlib=hashlib,
                       importlib=SimpleNamespace(util=SimpleNamespace(find_spec=lambda n:calls.append(n) or object())))
            evidence=root/'evidence';evidence.mkdir()
            allowed=dict(approval_reference=ctx['TRAINING_APPROVAL_REFERENCE'],approved_manifest_sha256=digest,
                         training_authorized=True,colab_private_upload_authorized=True,pretrained_download_authorized=True)
            (evidence/'training-run-approval-v5.json').write_text(json.dumps(allowed))
            with self.assertRaisesRegex(ValueError,'approval'):exec(''.join(guard['source']),ctx)
            path=evidence/'training-run-approval-v6.json'
            for key in allowed:
                record=dict(allowed);record[key]=False;path.write_text(json.dumps(record))
                with self.subTest(key=key),self.assertRaisesRegex(ValueError,'approval'):
                    exec(''.join(guard['source']),ctx)
            self.assertEqual(calls,[])
            path.write_text(json.dumps(allowed));exec(''.join(guard['source']),ctx)
            self.assertEqual(len(calls),6)
            self.assertNotIn('torch',ctx);self.assertFalse(list(root.glob('run-*')))
        self.assertEqual(template,before)

    def fixture(self):
        base=[dict(image_id='old',sha256='a'*64,phash='0123456789abcdef',source_group='old-source',
                   group_id='old-group',split='val')]
        row=dict(image_id='commons-1',sha256='b'*64,phash='fedcba9876543210',source_group='new-source',
                 original_url='https://example.org/new.jpg',author='new-author',relative_path='commons/new.jpg',
                 proposed_scope_label='OUT_OF_SCOPE',proposed_subtype='OTHER_ANIMAL_UDDER_CONTEXT',
                 proposed_reason='Reviewed photo',proposed_reviewer='reviewer',conservative_component='new-group',
                 source='https://commons.wikimedia.org/wiki/File:New.jpg',license='https://creativecommons.org/licenses/by-sa/4.0/',
                 origin_partition='EXTERNAL',source_disease_split='NONE',component_known_image_ids='',
                 component_base_splits='',component_kaggle_ids='',split_proposal='train',
                 privacy_proposal='NO_IDENTIFIABLE_PERSON_OBSERVED_ON_VIEWED_IMAGE')
        hashes=dict(base_manifest_sha256='c'*64,cohort_sha256='d'*64,reference_audit_sha256='e'*64)
        approval=dict(**hashes,approval_reference='operator-local-v6',label_approval=True,
                      private_development_rights_approval=True,approved_ids=['commons-1'])
        return base,[row],approval,hashes

    def test_merge_preserves_base_and_does_not_grant_train(self):
        from vision_scope_v6_bundle import merge_locked_rows
        args=self.fixture();before=copy.deepcopy(args)
        rows=merge_locked_rows(*args)
        self.assertEqual(rows[0],args[0][0]);self.assertEqual(rows[1]['split'],'train')
        self.assertEqual(rows[1]['training_run_authorized'],'NO');self.assertEqual(args,before)

    def test_merge_rejects_overlap_privacy_path_label_and_approval_drift(self):
        from vision_scope_v6_bundle import merge_locked_rows
        for field,value in [('split_proposal','val'),('privacy_proposal','PERSON_VISIBLE'),
                            ('component_known_image_ids','old'),('component_base_splits','train'),
                            ('source_group','old-source'),('sha256','a'*64),('phash','0123456789abcdef'),
                            ('relative_path','../outside.jpg'),('proposed_scope_label','UNRESOLVED'),
                            ('license','https://example.org/license')]:
            args=self.fixture();args[1][0][field]=value
            with self.subTest(field=field),self.assertRaises(ValueError):merge_locked_rows(*args)
        for key in ('base_manifest_sha256','cohort_sha256','reference_audit_sha256','label_approval',
                    'private_development_rights_approval','approved_ids'):
            args=self.fixture();args[2][key]=False
            with self.subTest(key=key),self.assertRaises(ValueError):merge_locked_rows(*args)

    def test_packager_rechecks_all_references_and_images_before_output(self):
        from cattle_pipeline import file_digest, write_csv, write_json
        from vision_scope_collect import audit_photo
        from vision_scope_v6_bundle import prepare_bundle
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder); base_root=root/'base'; new_root=root/'new'; proposal=root/'proposal'
            (base_root/'images').mkdir(parents=True);new_root.mkdir();proposal.mkdir()
            # Distinct texture photos rather than solid-color pHashes.
            for i,path in enumerate((base_root/'images'/'old.png',new_root/'new.png')):
                import numpy as np
                Image.fromarray(np.random.default_rng(i).integers(0,256,(256,256,3),dtype=np.uint8)).save(path)
            base,rows,approval,hashes=self.fixture()
            for record,path,parent in ((base[0],base_root/'images'/'old.png',base_root/'images'),
                                       (rows[0],new_root/'new.png',new_root)):
                audited=audit_photo(path,parent,record)
                record.update(sha256=audited['sha256'],phash=audited['phash'],relative_path=audited['relative_path'])
            base[0].update(source='https://example.org/old',license='private',reviewer='reviewer',reason='fixture',
                           subtype='CATTLE_CONTEXT',scope_label='IN_SCOPE',origin_partition='EXTERNAL',
                           source_disease_split='NONE',approval_reference='historic',fresh_unseen='NO',split='train')
            write_csv(base_root/'scope_manifest.csv',base);write_csv(proposal/'cohort-proposal.csv',rows)
            write_json(proposal/'verification-receipt.json',dict(status='fixture'))
            refs=root/'references.csv';write_csv(refs,base)
            config=proposal/'collection-config.json'
            write_json(config,dict(reference_snapshots=[dict(path=str(refs),sha256=file_digest(refs))]))
            approval.update(base_manifest_sha256=file_digest(base_root/'scope_manifest.csv'),
                            cohort_sha256=file_digest(proposal/'cohort-proposal.csv'),
                            reference_audit_sha256=file_digest(proposal/'verification-receipt.json'),
                            reference_config_sha256=file_digest(config))
            ap=root/'approval.json';write_json(ap,approval)
            out=root/'out'
            # Actual bytes were altered after approval: no output tree is created.
            source=new_root/'new.png'; original=source.read_bytes();source.write_bytes(b'changed')
            with self.assertRaises(ValueError):prepare_bundle(base_root,proposal,new_root,ap,config,out)
            self.assertFalse(out.exists());source.write_bytes(original)
            # A reference drift must also fail, before any output writes.
            original_refs=refs.read_bytes();refs.write_bytes(original_refs+b'\n')
            with self.assertRaises(ValueError):prepare_bundle(base_root,proposal,new_root,ap,config,out)
            self.assertFalse(out.exists());refs.write_bytes(original_refs)
            receipt=prepare_bundle(base_root,proposal,new_root,ap,config,out)
            bundle=out/'vision_scope_gate';manifest=__import__('cattle_pipeline').read_csv(bundle/'scope_manifest.csv')
            self.assertEqual({k:manifest[0][k] for k in base[0]},base[0])
            self.assertEqual(receipt['rows'],2)
            self.assertEqual(file_digest(bundle/'images'/'old.png'),base[0]['sha256'])
            denied=json.loads((bundle/'evidence'/'training-run-approval-v6.json').read_text())
            self.assertFalse(denied['training_authorized']);self.assertFalse(denied['colab_private_upload_authorized'])
            self.assertFalse(list(root.glob('*.zip')))
            with self.assertRaises(ValueError):prepare_bundle(base_root,proposal,new_root,ap,config,out)


if __name__=='__main__':unittest.main()
