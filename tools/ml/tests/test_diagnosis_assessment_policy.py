import importlib.util
import unittest
import sys
import csv
import hashlib
import json
import tempfile
from pathlib import Path

sys.path.insert(0,str(Path(__file__).parents[1]))

spec=importlib.util.spec_from_file_location('diagnosis_policy',Path(__file__).parents[1]/'diagnosis_assessment_policy.py')
module=importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


def row(i,label='HEALTHY',correct=True,confidence=99.0):
    return dict(image_id=str(i),split='val',predicted_label=label,
                accepted_label=label if correct else ('LSD' if label=='HEALTHY' else 'HEALTHY'),
                confidence=confidence,short_edge_px=224,sharpness_variance=10.0+i,mean_luminance=50.0+i,
                sha256='a'*64)


class SelectorTest(unittest.TestCase):
    def test_cap_is_separate_for_each_predicted_label(self):
        rows=[row(i,confidence=99) for i in range(10)]+[row(10,'LSD',confidence=60),row(11,'LSD',False,confidence=90),row(12,correct=False,confidence=50)]
        selected=module.select_confidence_cutoff(rows)
        self.assertEqual(selected['cutoff'],55.0)
        self.assertEqual(selected['incorrect_unflagged'],1)
        self.assertEqual(selected['false_negative_unflagged'],0)
        self.assertEqual(selected['correct_flagged'],0)

    def test_high_confidence_false_negative_remains_reported(self):
        rows=[row(0,confidence=90),row(1,'LSD',confidence=90),row(2,correct=False,confidence=99)]
        selected=module.select_confidence_cutoff(rows)
        self.assertEqual(selected['cutoff'],0)
        self.assertEqual(selected['false_negative_unflagged'],1)

    def test_all_correct_has_zero_cutoff_and_missing_group_is_rejected(self):
        self.assertEqual(module.select_confidence_cutoff([row(0),row(1,'LSD')])['cutoff'],0)
        with self.assertRaises(ValueError): module.select_confidence_cutoff([row(0)])

    def test_duplicate_identity_wrong_split_and_invalid_numbers_are_rejected(self):
        base=[row(0),row(1,'LSD')]
        for rows in (base+[row(0)],base+[dict(row(2),split='test')],base+[dict(row(2),confidence=float('nan'))]):
            with self.assertRaises(ValueError): module.select_confidence_cutoff(rows)

    def test_quality_quantiles_use_linear_method_and_identity_is_bound(self):
        rows=[row(i,'HEALTHY' if i%2==0 else 'LSD') for i in range(100)]
        policy=module.build_policy(rows,model_version='fixture',model_sha256='1'*64,metadata_sha256='2'*64,manifest_sha256='3'*64,policy_version='fixture-v1')
        self.assertAlmostEqual(policy['sharpness_min'],14.95)
        self.assertAlmostEqual(policy['luminance_min'],50.99)
        self.assertAlmostEqual(policy['luminance_max'],148.01)
        self.assertEqual(policy['model_sha256'],'1'*64)

    def test_path_escape_and_image_hash_mismatch_are_rejected_even_with_consistent_lock(self):
        for relative in ('../escape.jpg','healthy/missing.jpg'):
            with tempfile.TemporaryDirectory() as directory:
                root=Path(directory); manifest=root/'dataset_manifest_split.csv'
                rows=[dict(image_id=str(i),relative_path=f'healthy/{i}.jpg',sha256=f'{i:064x}',
                           group_id=str(i),split='val',accepted_label='0',label='0') for i in range(277)]
                rows[0]['relative_path']=relative
                with manifest.open('w',newline='') as source:
                    writer=csv.DictWriter(source,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
                lock={'manifest_hash':module.manifest_digest(rows)}
                lockpath=root/'dataset_lock.json';lockpath.write_text(json.dumps(lock))
                receipt={'manifest_hash':lock['manifest_hash'],'dataset_lock_sha256':hashlib.sha256(lockpath.read_bytes()).hexdigest(),
                         'counts':{'train':{'total':0},'val':{'total':277},'test':{'total':0}}}
                (root/'research_approval_receipt.json').write_text(json.dumps(receipt))
                if 'missing' in relative:
                    (root/'healthy').mkdir(); (root/relative).write_bytes(b'wrong bytes')
                with self.assertRaises(ValueError): module.validate_manifest(root,manifest,{'provenance':{'dataset_lock':lock}})


if __name__ == '__main__': unittest.main()
