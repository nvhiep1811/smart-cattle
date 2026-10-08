"""Offline V6 comparison and permission-bound packaging. No Torch or network."""
import argparse
import copy
import json
import math
from pathlib import Path, PurePosixPath
import re
import shutil
from urllib.parse import urlsplit, urlunsplit

from cattle_pipeline import file_digest, group_images, read_csv, write_csv, write_json
from vision_scope_collect import attach_overlap, audit_photo
from vision_scope_dataset import validate_manifest
from vision_scope_policy import _rows as validate_scores, select_thresholds
from vision_scope_training import validation_source_report, write_development_reports
from vision_scope_v6_sampling import training_probabilities

TRAINING_REFERENCE = 'operator-private-development-v6-20261007'
DATA_REFERENCE = 'evidence/operator-data-approval-v6.json'


def _candidate_policies(candidates):
    if len(candidates) != 2 or {c.get('name') for c in candidates} != {'A', 'B'}:
        raise ValueError('Exactly one A and B required')
    policies = {}
    for candidate in candidates:
        loss = candidate.get('validation_loss')
        if isinstance(loss, bool) or not isinstance(loss, (float, int)) or not math.isfinite(loss) or loss < 0:
            raise ValueError('Finite nonnegative checkpoint validation loss required')
        rows = candidate['validation_scores']
        if (validate_scores(rows) != 'val' or {r['scope_label'] for r in rows} != {'IN_SCOPE','OUT_OF_SCOPE'}
                or not any(r['scope_label']=='IN_SCOPE' and r['subtype']=='CATTLE_SKIN_CLOSEUP' for r in rows)):
            raise ValueError('Valid validation-only scores and required subgroup required')
        try:
            policies[candidate['name']] = select_thresholds(rows)
        except ValueError:
            # Invalid data was checked above; this is genuine policy infeasibility.
            policies[candidate['name']] = None
    cohorts = [{(r['image_id'], r['scope_label'], r['subtype']) for r in c['validation_scores']}
               for c in candidates]
    if cohorts[0] != cohorts[1]:
        raise ValueError('Candidates must evaluate the identical locked validation cohort')
    return policies


def select_comparison_candidate(candidates):
    """Select on validation alone. Test/holdout fields are never consulted."""
    policies = _candidate_policies(candidates)
    feasible = [c for c in candidates if policies[c['name']] is not None]
    def rank(candidate):
        report = policies[candidate['name']]['selection_report']
        return (report['out_of_scope']['ACCEPTED'],
                report['in_scope']['total']-report['in_scope']['ACCEPTED'],
                candidate['validation_loss'], candidate['name'])
    return min(feasible, key=rank) if feasible else None


def write_comparison_reports(run, candidates, test_score_supplier):
    """Persist comparison before scoring exactly one winner's historical test."""
    run = Path(run)
    policies = _candidate_policies(candidates)
    winner = select_comparison_candidate(candidates)
    summary = []
    for c in sorted(candidates, key=lambda c: c['name']):
        for field in ('model_sha256','metadata_sha256'):
            if not re.fullmatch('[0-9a-f]{64}',c.get(field,'')):
                raise ValueError('Exported model/metadata SHA256 required')
        directory = Path(c['run']).resolve()
        if directory != (run/c['name']).resolve() or not directory.is_dir():
            raise ValueError('Candidate evidence must stay in its comparison directory')
        summary.append(dict(name=c['name'], validation_loss=c['validation_loss'],
                            policy_feasible=policies[c['name']] is not None,
                            validation_policy=policies[c['name']],
                            model_sha256=c['model_sha256'],metadata_sha256=c['metadata_sha256']))
        if winner is not c:
            with (directory/'validation-scores.json').open('x',encoding='utf-8') as f:
                json.dump(c['validation_scores'],f,allow_nan=False,indent=2)
            write_json(directory/'validation-source-report.json',validation_source_report(c['validation_scores']))
            if policies[c['name']] is None:
                write_json(directory/'policy-selection-failure.json',dict(
                    status='VALIDATION_GOALS_NOT_MET',model_sha256=c['model_sha256'],
                    metadata_sha256=c['metadata_sha256'],test_evaluated=False))
    report = dict(status='VALIDATION_WINNER_LOCKED_TEST_PENDING' if winner else 'VALIDATION_GOALS_NOT_MET',
                  winner=winner['name'] if winner else None, selection_cohort='val',
                  selection_rule='OUT accepted, IN blocked, checkpoint validation loss, A before B',
                  candidates=summary, historical_test_only=True, enforce_authorized=False)
    with (run/'comparison-report.json').open('x',encoding='utf-8') as f:
        json.dump(report,f,allow_nan=False,indent=2)
    if winner:
        write_development_reports(winner['run'],winner['validation_scores'],
            lambda: test_score_supplier(winner['name']),winner['model_sha256'],winner['metadata_sha256'])
    write_json(run/'comparison-completion.json',dict(
        status='DEVELOPMENT_COMPARISON_COMPLETE_NOT_RELEASE_ACCEPTANCE' if winner else 'VALIDATION_GOALS_NOT_MET',
        winner=report['winner'],historical_test_evaluated=bool(winner),enforce_authorized=False))
    return report


def _safe_relative(value):
    if (not isinstance(value,str) or not value or '\\' in value or ':' in value
            or PurePosixPath(value).is_absolute() or '..' in PurePosixPath(value).parts):
        raise ValueError('Unsafe image path')
    return PurePosixPath(value)


def merge_locked_rows(base, proposals, approval, hashes):
    for key in ('base_manifest_sha256','cohort_sha256','reference_audit_sha256'):
        if not re.fullmatch('[0-9a-f]{64}',hashes.get(key,'')) or approval.get(key)!=hashes[key]:
            raise ValueError('Data approval does not bind unchanged inputs: '+key)
    if (not proposals or not approval.get('approval_reference')
            or approval.get('label_approval') is not True
            or approval.get('private_development_rights_approval') is not True
            or not isinstance(approval.get('approved_ids'),list)
            or set(approval['approved_ids'])!={r['image_id'] for r in proposals}):
        raise ValueError('Explicit cohort IDs/labels/private rights approval required')
    base_ids={r['image_id'] for r in base}; all_rows=[dict(r) for r in base]
    for r in proposals:
        _safe_relative(r['relative_path'])
        if (not re.fullmatch('commons-[0-9]+',r['image_id']) or r['image_id'] in base_ids
                or r.get('proposed_scope_label') not in {'IN_SCOPE','OUT_OF_SCOPE'}
                or not all(r.get(k,'').strip() for k in ('proposed_subtype','proposed_reason','proposed_reviewer',
                                                        'conservative_component','source_group','source'))
                or r.get('split_proposal')!='train' or r.get('origin_partition')!='EXTERNAL'
                or r.get('source_disease_split')!='NONE'
                or any(r.get(k) for k in ('component_known_image_ids','component_base_splits','component_kaggle_ids'))
                or r.get('privacy_proposal')!='NO_IDENTIFIABLE_PERSON_OBSERVED_ON_VIEWED_IMAGE'
                or not re.fullmatch(r'https://creativecommons\.org/licenses/by(?:-sa)?/[1-4]\.0/',r.get('license',''))):
            raise ValueError('Unresolved label, rights, privacy, lineage or train-only scope')
        suffix=PurePosixPath(r['relative_path']).suffix.lower()
        if suffix not in {'.jpg','.jpeg','.png','.webp'}: raise ValueError('Unsupported image extension')
        all_rows.append(dict(image_id=r['image_id'],relative_path=r['image_id']+suffix,
            sha256=r['sha256'],phash=r['phash'],source_group=r['source_group'],group_id=r['conservative_component'],
            source=r['source'],license=r['license'],reviewer=r['proposed_reviewer']+'; operator approved 2026-10-07',
            reason=r['proposed_reason'],subtype=r['proposed_subtype'],scope_label=r['proposed_scope_label'],
            split='train',origin_partition='EXTERNAL',source_disease_split='NONE',approval_reference=DATA_REFERENCE,
            fresh_unseen='NO',usage_scope='PRIVATE_THESIS_DEVELOPMENT_ONLY',privacy_status='NO_IDENTIFIABLE_PERSON_OBSERVED',
            privacy_review_reference='evidence/cohort-proposal-v6.csv',scope_not_disease='YES',
            clinical_region_verified='NO',training_run_authorized='NO',holdout_eligible='NO',
            attribution_reference='evidence/attribution-v6-additions.csv'))
    if (len({r['image_id'] for r in all_rows})!=len(all_rows)
            or len({r['sha256'] for r in all_rows})!=len(all_rows)):
        raise ValueError('Duplicate ID or bytes')
    pairs=[]
    for i,r in enumerate(all_rows):
        for other in all_rows[:i]:
            if (r['group_id']==other['group_id'] or
                    (int(r['phash'],16)^int(other['phash'],16)).bit_count()<=4):
                pairs.append((r['image_id'],other['image_id']))
    grouped=group_images(all_rows,pairs)
    protected={r['group_id'] for r in grouped[:len(base)]}
    if any(r['group_id'] in protected for r in grouped[len(base):]):
        raise ValueError('New component overlaps immutable base')
    groups={r['image_id']:r['group_id'] for r in grouped}
    for r in all_rows[len(base):]: r['group_id']='v6::'+groups[r['image_id']]
    return all_rows


def build_v6_notebook(template, manifest_sha256):
    if not re.fullmatch('[0-9a-f]{64}',manifest_sha256): raise ValueError('Locked V6 manifest SHA256 required')
    n=copy.deepcopy(template)
    tagged={}
    for tag in ('configuration','preflight','training-dependencies','training-evidence','export'):
        matches=[c for c in n['cells'] if c.get('metadata',{}).get('tags')==[tag]]
        if len(matches)!=1: raise ValueError('Notebook boundary changed: '+tag)
        tagged[tag]=matches[0]
    if len(n['cells'])!=12 or n['cells'][4]['cell_type']!='code' or n['cells'][6]['cell_type']!='code':
        raise ValueError('Unexpected notebook training boundary')
    for name,value in dict(TRAINING_APPROVAL_REFERENCE=TRAINING_REFERENCE,EXPECTED_MANIFEST_SHA256=manifest_sha256,
                           MODEL_VERSION='scope-gate-v6-ab-bn-frozen').items():
        lines=tagged['configuration']['source']; hits=[i for i,s in enumerate(lines) if s.startswith(name+' = ')]
        if len(hits)!=1: raise ValueError('Configuration boundary changed: '+name)
        lines[hits[0]]=f'{name} = {value!r}\n'
    guard=''.join(tagged['training-dependencies']['source'])
    if 'training-run-approval-v5.json' not in guard: raise ValueError('Expected V5 permission boundary')
    tagged['training-dependencies']['source']=guard.replace('V5','V6').replace('approval-v5.json','approval-v6.json').splitlines(True)
    tagged['preflight']['source'] += [
        'from vision_scope_v6_sampling import training_probabilities\n',
        'from vision_scope_v6_bundle import write_comparison_reports\n',
        'training_probabilities([r for r in development if r["split"] == "train"])\n']
    setup=''.join(n['cells'][4]['source'])
    lines=setup.splitlines(True)
    matches=[s for s in lines if s.startswith('train_loader = ')]
    if len(matches)!=1: raise ValueError('Training loader boundary changed')
    n['cells'][4]['source']=[s for s in lines if s not in matches]
    training=''.join(n['cells'][6]['source'])
    evidence=''.join(tagged['training-evidence']['source'])
    definition,report=evidence.split("save_json(RUN / 'training-report.json'",1)
    export=''.join(tagged['export']['source'])
    if export.count('policy = write_development_reports(')!=1: raise ValueError('Export/test boundary changed')
    export=export.split('policy = write_development_reports(',1)[0]
    prelude="""def train_candidate(name):
    RUN = COMPARISON / name
    RUN.mkdir(exist_ok=False)
    random.seed(SEED); np.random.seed(SEED); torch.manual_seed(SEED)
    if torch.cuda.is_available(): torch.cuda.manual_seed_all(SEED)
    probabilities = training_probabilities(train_rows, mix=0 if name == 'A' else .25)
    generator = torch.Generator().manual_seed(SEED)
    sampler = None if name == 'A' else torch.utils.data.WeightedRandomSampler(
        probabilities, num_samples=len(train_rows), replacement=True, generator=generator)
    train_loader = DataLoader(ScopeImages(train_rows, True), batch_size=BATCH_SIZE,
        shuffle=name == 'A', sampler=sampler, num_workers=0,
        generator=torch.Generator().manual_seed(SEED))
    save_json(RUN / 'sampling-audit.json', {'candidate': name, 'mixture': 0 if name == 'A' else .25,
        'num_samples_per_epoch': len(train_rows), 'replacement': name == 'B',
        'probabilities': [{'image_id': r['image_id'], 'scope_label': r['scope_label'],
            'subtype': r['subtype'], 'source_group': r['source_group'], 'probability': p}
            for r, p in zip(train_rows, probabilities)],
        'warning': 'Expected probabilities, not realized epoch counts; declared sources not independent farms.'})
"""
    body=training+"save_json(RUN / 'training-report.json'"+report+'\n'+export
    wrapped=prelude+''.join('    '+s if s.strip() else s for s in body.splitlines(True))
    wrapped += "    return {'name': name, 'run': RUN, 'validation_scores': score_rows(val_rows),\n        'validation_loss': best_loss, 'model_sha256': sha(model_path),\n        'metadata_sha256': sha(metadata_path), 'score_rows': score_rows}\n"
    # One orchestration cell replaces the old single-candidate report/export cells.
    n['cells'][6]['source']=(definition+'\nCOMPARISON = RUN\n'+wrapped+"\ncandidates = [train_candidate(name) for name in ('A', 'B')]\n").splitlines(True)
    n['cells'][6]['metadata']={'tags':['train-compare']}
    compare="""by_name = {c['name']: c for c in candidates}
comparison = write_comparison_reports(COMPARISON, candidates,
    lambda name: by_name[name]['score_rows'](test_rows))
print('Winner:', comparison['winner'], '; development only, not ENFORCE-approved:', COMPARISON)
if comparison['winner'] is None:
    print('Neither candidate meets unchanged validation goals; reports saved, test NOT evaluated.')
"""
    n['cells']=n['cells'][:7]+[dict(cell_type='code',metadata={'tags':['comparison-report']},
                                 source=compare.splitlines(True),execution_count=None,outputs=[])]
    n['cells'][0]['source']=['# SmartCattle scope gate V6 — controlled A/B, private development\n',
        'Same locked manifest and recipe; only sampling differs. A: shuffle; B: 75% uniform +25% class/bucket/source/image.\n',
        'Select on validation only; evaluate historical test once for the winner. Both fail: export evidence and skip test.\n',
        'V6 upload/pretrained/train permission is separate; no clinical/release/ENFORCE approval.\n']
    n['cells'][5]['source']=['## Two fresh MobileNetV3-Small candidates\n','Same seed, 2+8 epochs, frozen BN statistics and weighted CE; no holdout evaluation.\n']
    for c in n['cells']:
        if c['cell_type']=='code':
            c['outputs']=[];c['execution_count']=None
            compile(''.join(c['source']),'<V6 cell>','exec')
    return n


def prepare_bundle(base_root, proposal_root, image_root, approval_path, reference_config_path, output):
    """Create a local, training-denied V6 directory, not an upload-authorized ZIP.

    Revalidate immutable reference snapshots and local image bytes before writes.
    Source/near-duplicate review declarations do not substitute for this check.
    """
    base_root, proposal_root, image_root = (Path(p).resolve(strict=True)
                                         for p in (base_root, proposal_root, image_root))
    output = Path(output).resolve()
    if (output.exists() or output.with_suffix('.zip').exists()
            or any(output.is_relative_to(p) for p in (base_root,proposal_root,image_root))):
        raise ValueError('Choose a fresh output outside immutable input roots')
    hashes=dict(base_manifest_sha256=file_digest(base_root/'scope_manifest.csv'),
                cohort_sha256=file_digest(proposal_root/'cohort-proposal.csv'),
                reference_audit_sha256=file_digest(proposal_root/'verification-receipt.json'),
                reference_config_sha256=file_digest(reference_config_path))
    approval=json.loads(Path(approval_path).read_text(encoding='utf-8'))
    if approval.get('reference_config_sha256')!=hashes['reference_config_sha256']:
        raise ValueError('Reference configuration is not bound by data approval')
    base=read_csv(base_root/'scope_manifest.csv');proposals=read_csv(proposal_root/'cohort-proposal.csv')
    validate_manifest(base,base_root/'images')
    paths={r['relative_path'] for r in base}
    if paths!={p.relative_to(base_root/'images').as_posix() for p in (base_root/'images').rglob('*') if p.is_file()}:
        raise ValueError('Base includes missing or unapproved image files')
    rows=merge_locked_rows(base,proposals,approval,hashes)
    config=json.loads(Path(reference_config_path).read_text(encoding='utf-8'))
    refs=config.get('reference_snapshots')
    if not isinstance(refs,list) or not refs: raise ValueError('Locked reference snapshots required')
    known=[]
    for ref in refs:
        if file_digest(ref['path'])!=ref['sha256']: raise ValueError('Reference snapshot changed')
        known.extend(read_csv(ref['path']))
    ids={r['image_id'] for r in known}
    sources={r['source_group'] for r in known if r.get('source_group')}
    authors={r['author'] for r in known if r.get('author')}
    def urlkey(value):
        p=urlsplit(value);return urlunsplit((p.scheme,p.netloc,p.path,'',''))
    urls={urlkey(r['original_url']) for r in known if r.get('original_url')}
    verified, source_paths = [], []
    for r in proposals:
        path=(image_root/_safe_relative(r['relative_path'])).resolve(strict=True)
        if not path.is_relative_to(image_root) or file_digest(path)!=r['sha256']:
            raise ValueError('Source bytes changed or escaped approved image root')
        if (r['image_id'] in ids or r['source_group'] in sources or r.get('author') in authors
                or urlkey(r.get('original_url','')) in urls):
            raise ValueError('Unexpected reference identity/source/URL overlap')
        fresh=audit_photo(path,image_root,r)
        if fresh['phash']!=r['phash']: raise ValueError('Source pHash changed')
        verified.append(fresh);source_paths.append(path)
    linked,near=attach_overlap(verified,known)
    if near or any(r['known_overlap_ids'] for r in linked):
        raise ValueError('New cohort byte/near-duplicate overlap')
    # Check all mapped train subtypes before materializing output.
    training_probabilities([r for r in rows if r['split']=='train'])
    tools=Path(__file__).resolve().parent
    template=json.loads((tools/'vision_input_scope_gate_training.ipynb').read_text(encoding='utf-8'))
    # Syntax and boundary checks are independent of a final manifest hash.
    build_v6_notebook(template,'0'*64)
    output.mkdir(parents=True,exist_ok=False)
    bundle=output/'vision_scope_gate';bundle.mkdir()
    shutil.copytree(base_root/'images',bundle/'images')
    if (base_root/'evidence').is_dir(): shutil.copytree(base_root/'evidence',bundle/'evidence')
    evidence=bundle/'evidence';evidence.mkdir(exist_ok=True)
    for path,row in zip(source_paths,rows[len(base):]):
        destination=bundle/'images'/row['relative_path']
        if destination.exists(): raise ValueError('New path collides with immutable base')
        shutil.copyfile(path,destination)
    write_csv(bundle/'scope_manifest.csv',rows)
    locked=read_csv(bundle/'scope_manifest.csv')
    if [{k:r[k] for k in base[0]} for r in locked[:len(base)]]!=base:
        raise ValueError('Base row values changed')
    validate_manifest(locked,bundle/'images')
    digest=file_digest(bundle/'scope_manifest.csv')
    write_json(bundle/'vision_input_scope_gate_training.ipynb',build_v6_notebook(template,digest))
    bundled_tools=bundle/'tools'/'ml';bundled_tools.mkdir(parents=True)
    # Embeddable helpers only: no checkpoints, extra images, .env or service files.
    for name in ('cattle_pipeline.py','vision_scope_review.py','vision_scope_collect.py',
                 'vision_scope_dataset.py','vision_scope_policy.py','vision_scope_training.py',
                 'vision_scope_v6_sampling.py','vision_scope_v6_bundle.py'):
        shutil.copyfile(tools/name,bundled_tools/name)
    shutil.copyfile(approval_path,evidence/'operator-data-approval-v6.json')
    shutil.copyfile(reference_config_path,evidence/'reference-config-v6.json')
    for source,name in ((proposal_root/'cohort-proposal.csv','cohort-proposal-v6.csv'),
                        (proposal_root/'verification-receipt.json','verification-receipt-v6.json')):
        shutil.copyfile(source,evidence/name)
    write_csv(evidence/'attribution-v6-additions.csv',proposals)
    write_json(evidence/'training-run-approval-v6.json',dict(
        status='V6_UPLOAD_PRETRAINED_TRAIN_PENDING',approval_reference=TRAINING_REFERENCE,
        approved_manifest_sha256=digest,colab_private_upload_authorized=False,
        pretrained_download_authorized=False,training_authorized=False,
        final_model_approved=False,enforce_authorized=False))
    split_counts={s:sum(r['split']==s for r in rows) for s in ('train','val','test','holdout')}
    receipt=dict(status='LOCAL_V6_DATA_LOCKED_TRAINING_PENDING',**hashes,manifest_sha256=digest,
                 rows=len(rows),additions=len(proposals),base_rows_preserved=len(base),splits=split_counts,
                 images_verified=True,reference_rows_checked=len(known),reference_overlap_images=0,
                 upload_executed=False,training_executed=False,enforce_authorized=False)
    write_json(evidence/'split-lock-v6.json',receipt)
    write_json(output/'packaging-receipt.json',receipt)
    # Generate human-facing text using the project's writer, not a shell rewrite.
    with (bundle/'README.md').open('x',encoding='utf-8') as f:
        f.write('V6 LOCAL DATA LOCKED; UPLOAD/PRETRAINED/TRAIN PENDING.\n'
                f'Manifest SHA256: {digest}\nSplits: {split_counts}\n'
                'One notebook runs A/B; test evaluated only for the validation winner.\n'
                'Historical approvals/evidence are provenance only, not V6 permission.\n'
                'No new independent holdout, clinical diagnosis or ENFORCE approval.\n')
    return receipt


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ('base','proposal','images','approval','references','output'):
        parser.add_argument('--'+name,required=True)
    a=parser.parse_args()
    print(json.dumps(prepare_bundle(a.base,a.proposal,a.images,a.approval,a.references,a.output),indent=2))
