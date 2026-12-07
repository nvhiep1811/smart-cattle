"""Reproducible UC10 policy selection. Only locked validation is inferred; no training imports."""
import argparse
import csv
import hashlib
import json
import math
from collections import Counter
from pathlib import Path, PurePosixPath
import numpy as np
from PIL import Image, ImageOps, ImageDraw
from cattle_pipeline import manifest_digest


def select_confidence_cutoff(rows):
    if not rows or len({r['image_id'] for r in rows}) != len(rows): raise ValueError('Empty or duplicate cohort')
    for r in rows:
        if (r.get('split','val') != 'val' or r['predicted_label'] not in ('HEALTHY','LSD')
                or r['accepted_label'] not in ('HEALTHY','LSD') or type(r['confidence']) not in (int,float)
                or not math.isfinite(r['confidence']) or not 0<=r['confidence']<=100): raise ValueError('Invalid validation row')
    correct={label:sum(r['predicted_label']==r['accepted_label']==label for r in rows) for label in ('HEALTHY','LSD')}
    if not all(correct.values()): raise ValueError('Missing correct predictions for a label')
    scores=sorted({r['confidence'] for r in rows})
    candidates=sorted({0.0,100.0,*((a+b)/2 for a,b in zip(scores,scores[1:]))})
    options=[]
    for cutoff in candidates:
        warned=[r for r in rows if r['confidence']<cutoff]
        counts={label:sum(r['predicted_label']==r['accepted_label']==label for r in warned) for label in correct}
        if any(counts[label]*10>correct[label] for label in correct): continue
        incorrect_unflagged=sum(r['predicted_label']!=r['accepted_label'] and r['confidence']>=cutoff for r in rows)
        options.append((incorrect_unflagged,len(warned),cutoff,sum(counts.values()),counts))
    errors,warnings,cutoff,correct_flagged,by_label=min(options,key=lambda v:v[:3])
    return dict(cutoff=cutoff,total=len(rows),confidence_flagged=warnings,correct_flagged=correct_flagged,
                incorrect_flagged=sum(r['predicted_label']!=r['accepted_label'] for r in rows)-errors,
                incorrect_unflagged=errors,false_negative_unflagged=sum(r['accepted_label']=='LSD' and r['predicted_label']=='HEALTHY' and r['confidence']>=cutoff for r in rows),
                correct_totals=correct,correct_flagged_by_label=by_label)


def build_policy(rows,*,model_version,model_sha256,metadata_sha256,manifest_sha256,policy_version):
    from vision_service.assessment_policy import AssessmentPolicy
    selected=select_confidence_cutoff(rows)
    sharp=np.array([r['sharpness_variance'] for r in rows],dtype=np.float64)
    light=np.array([r['mean_luminance'] for r in rows],dtype=np.float64)
    if not np.isfinite(sharp).all() or not np.isfinite(light).all(): raise ValueError('Invalid quality cohort')
    policy=dict(schema_version=1,algorithm_version='uc10-assessment-v1',policy_version=policy_version,
                model_version=model_version,model_sha256=model_sha256,metadata_sha256=metadata_sha256,manifest_sha256=manifest_sha256,
                confidence_warning_threshold=selected['cutoff'],sharpness_min=float(np.quantile(sharp,.05,method='linear')),
                luminance_min=float(np.quantile(light,.01,method='linear')),luminance_max=float(np.quantile(light,.99,method='linear')))
    AssessmentPolicy(**{k:policy[k] for k in AssessmentPolicy.__dataclass_fields__})
    return policy


def validate_manifest(root,manifest,metadata):
    root,manifest=Path(root).resolve(),Path(manifest)
    with manifest.open(encoding='utf-8',newline='') as source:
        rows=list(csv.DictReader(source))
    lock=json.loads(manifest.with_name('dataset_lock.json').read_text(encoding='utf-8'))
    receipt=json.loads(manifest.with_name('research_approval_receipt.json').read_text(encoding='utf-8'))
    if (manifest_digest(rows)!=lock['manifest_hash'] or metadata['provenance']['dataset_lock']!=lock
            or receipt['manifest_hash']!=lock['manifest_hash']
            or hashlib.sha256(manifest.with_name('dataset_lock.json').read_bytes()).hexdigest()!=receipt['dataset_lock_sha256']):
        raise ValueError('Manifest/model/approval identity mismatch')
    ids,paths,hashes=set(),set(),{}
    groups={}
    for r in rows:
        rel=r['relative_path']; parts=PurePosixPath(rel).parts
        if ('\\' in rel or ':' in rel or len(parts)!=2 or parts[0] not in ('healthy','lumpy')
                or any(p in ('.','..','') for p in parts) or PurePosixPath(rel).as_posix()!=rel
                or not (root/rel).resolve().is_relative_to(root)):
            raise ValueError('Unsafe image path')
        if (r['image_id'] in ids or rel in paths or r['split'] not in ('train','val','test')
                or r['accepted_label'] not in ('0','1') or r['label']!=r['accepted_label']): raise ValueError('Invalid split membership')
        if r['sha256'] in hashes and hashes[r['sha256']]!=r['split']: raise ValueError('Cross-split hash')
        if not r['group_id'] or r['group_id'] in groups and groups[r['group_id']]!=r['split']: raise ValueError('Cross-split group')
        ids.add(r['image_id']);paths.add(rel);hashes[r['sha256']]=r['split'];groups[r['group_id']]=r['split']
    for split in ('train','val','test'):
        if sum(r['split']==split for r in rows)!=receipt['counts'][split]['total']: raise ValueError('Cohort count mismatch')
    selected=[r for r in rows if r['split']=='val']
    if len(selected)!=277: raise ValueError('Expected locked 277-image validation cohort')
    for r in selected:
        path=root/r['relative_path']
        with path.open('rb') as source:
            if hashlib.file_digest(source,'sha256').hexdigest()!=r['sha256']: raise ValueError('Image SHA mismatch')
    return selected


def run(args):
    from vision_service.onnx_backend import OnnxInferenceBackend
    from vision_service.schemas import BackendPrediction, QualityMetrics
    from vision_service.assessment_policy import AssessmentPolicy, assess
    metadata=json.loads(args.metadata.read_text(encoding='utf-8'))
    cohort=validate_manifest(args.dataset_root,args.split_manifest,metadata)
    if args.output_dir.exists(): raise ValueError('Evidence directory already exists; choose a fresh directory')
    rows=[]
    backend=OnnxInferenceBackend.from_files(args.model,args.metadata)
    try:
        for r in cohort:
            with Image.open(args.dataset_root/r['relative_path']) as image:
                with ImageOps.exif_transpose(image) as oriented:
                    output=BackendPrediction.model_validate(backend.predict(oriented))
            rows.append(dict(image_id=r['image_id'],sha256=r['sha256'],split='val',relative_path=r['relative_path'],
                accepted_label='LSD' if r['accepted_label']=='1' else 'HEALTHY',predicted_label=output.predicted_label,
                confidence=output.confidence,**output.quality_metrics.model_dump()))
    finally: backend.close()
    with args.model.open('rb') as source: model_hash=hashlib.file_digest(source,'sha256').hexdigest()
    policy=build_policy(rows,model_version=metadata['model_version'],model_sha256=model_hash,
        metadata_sha256=hashlib.sha256(args.metadata.read_bytes()).hexdigest(),
        manifest_sha256=hashlib.sha256(args.split_manifest.read_bytes()).hexdigest(),policy_version='uc10-candidate-assessment-v1')
    p=AssessmentPolicy(**{k:policy[k] for k in AssessmentPolicy.__dataclass_fields__})
    reasons=Counter();intersection=0;wrong_unflagged=0;fn_unflagged=0
    for r in rows:
        result=assess(BackendPrediction(predicted_label=r['predicted_label'],confidence=r['confidence'],model_version=metadata['model_version']),
                      QualityMetrics(**{k:r[k] for k in ('short_edge_px','sharpness_variance','mean_luminance')}),p)
        r['reason_codes']='|'.join(result.reason_codes); reasons.update(result.reason_codes)
        intersection+=('LOW_CONFIDENCE' in result.reason_codes and any(x in result.reason_codes for x in ('LOW_RESOLUTION','BLUR_SUSPECTED','UNDEREXPOSURE_SUSPECTED','OVEREXPOSURE_SUSPECTED')))
        if not result.reason_codes and r['predicted_label']!=r['accepted_label']:
            wrong_unflagged+=1;fn_unflagged+=r['accepted_label']=='LSD'
    report=dict(selection=select_confidence_cutoff(rows),policy=policy,reason_counts=dict(reasons),
                any_warning=sum(bool(r['reason_codes']) for r in rows),confidence_quality_intersection=int(intersection),
                incorrect_without_any_warning=wrong_unflagged,false_negative_without_any_warning=fn_unflagged,
                limitations=['Weak source labels; not clinically verified','Validation reused for model/checkpoint selection',
                             'Selection optimism; not independent holdout','No cattle/skin/OOD detection','Confidence remains uncalibrated'])
    args.output_dir.mkdir(parents=True)
    for name,value in (('policy.json',policy),('report.json',report)):
        (args.output_dir/name).write_text(json.dumps(value,indent=2,allow_nan=False)+'\n',encoding='utf-8')
    with (args.output_dir/'validation_scores.csv').open('w',encoding='utf-8',newline='') as source:
        writer=csv.DictWriter(source,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
    # Small local review gallery includes percentile boundaries, correct and erroneous predictions.
    representatives=[]
    for metric,q in (('sharpness_variance',.05),('mean_luminance',.01),('mean_luminance',.99),('confidence',.5)):
        ordered=sorted(rows,key=lambda r:r[metric]); at=round((len(rows)-1)*q)
        representatives.extend(ordered[max(0,at-1):at+2])
    representatives.extend([r for r in rows if r['predicted_label']!=r['accepted_label']][:6])
    gallery=Image.new('RGB',(800,250*math.ceil(len(representatives)/4)), 'white'); draw=ImageDraw.Draw(gallery)
    for i,r in enumerate(representatives):
        with Image.open(args.dataset_root/r['relative_path']) as source:
            with ImageOps.exif_transpose(source) as oriented:
                with ImageOps.contain(oriented,(190,190)) as thumb: gallery.paste(thumb,(i%4*200,i//4*250))
        draw.text((i%4*200,i//4*250+192),f"{i+1} {r['accepted_label']}->{r['predicted_label']} {r['confidence']}\n{r['reason_codes'][:28]}",fill='black')
    gallery.save(args.output_dir/'review-gallery.jpg');gallery.close()
    print(json.dumps(report,indent=2))


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    for flag in ('dataset-root','split-manifest','model','metadata','output-dir'): parser.add_argument('--'+flag,type=Path,required=True)
    run(parser.parse_args())
