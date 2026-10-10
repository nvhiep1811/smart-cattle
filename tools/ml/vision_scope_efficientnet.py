"""Single EfficientNet-B0 development experiment; no Torch/network at import time."""
import copy
import json
from pathlib import Path
import re

from vision_scope_policy import _rows as validate_scores, evaluate_gate, select_thresholds
from vision_scope_training import validation_source_report, write_development_reports


MODEL_VERSION = 'scope-gate-v9-efficientnet-b0-b-bn-frozen'
TRAINING_REFERENCE = 'operator-private-efficientnet-v9-20261008'


def epoch_scope_summary(rows):
    """Observe validation-only scope metrics without selecting a training checkpoint."""
    if (validate_scores(rows) != 'val'
            or {r['scope_label'] for r in rows} != {'IN_SCOPE', 'OUT_OF_SCOPE'}
            or not any(r['scope_label']=='IN_SCOPE' and r['subtype']=='CATTLE_SKIN_CLOSEUP' for r in rows)):
        raise ValueError('Validation-only labels and skin closeup subgroup required')
    half = evaluate_gate(rows, 0., .5)
    try:
        policy = select_thresholds(rows)
    except ValueError as error:
        if str(error) != 'No validation thresholds meet approved scope acceptance goals':
            raise
        policy = None
    selected = policy['selection_report'] if policy else None
    return {'cohort':'val', 'diagnostic_only':True,
            'at_high_0_5':{key:half[key] for key in ('in_scope','out_of_scope','skin_closeup')},
            'blocked_in_scope_ids':half['blocked_in_scope_ids'],
            'false_accepted_out_of_scope_ids':half['false_accepted_out_of_scope_ids'],
            'policy_feasible':policy is not None,
            'validation_policy':None if policy is None else {
                'low':policy['low'], 'high':policy['high'],
                'in_accepted':selected['in_scope']['ACCEPTED'],
                'out_accepted':selected['out_of_scope']['ACCEPTED'],
                'skin_accepted':selected['skin_closeup']['ACCEPTED']}}


def _save(path, value):
    with Path(path).open('x',encoding='utf-8') as stream:
        json.dump(value,stream,indent=2,allow_nan=False)


def write_single_candidate_reports(run, validation_scores, test_score_supplier, model_sha256, metadata_sha256):
    """Lock validation result before optionally evaluating the single candidate's test."""
    for digest in (model_sha256, metadata_sha256):
        if not isinstance(digest,str) or not re.fullmatch('[0-9a-f]{64}',digest):
            raise ValueError('Exported model/metadata SHA256 required')
    diagnostics = epoch_scope_summary(validation_scores)
    run = Path(run)
    report = {'status':'VALIDATION_POLICY_LOCKED_TEST_PENDING' if diagnostics['policy_feasible'] else 'VALIDATION_GOALS_NOT_MET',
              'winner':'B' if diagnostics['policy_feasible'] else None,
              'selection_cohort':'val','checkpoint_selection':'minimum_validation_loss',
              'validation_diagnostics':diagnostics,'model_sha256':model_sha256,
              'metadata_sha256':metadata_sha256,'historical_test_only':True,'enforce_authorized':False}
    _save(run/'single-candidate-report.json',report)
    if diagnostics['policy_feasible']:
        write_development_reports(run,validation_scores,test_score_supplier,model_sha256,metadata_sha256)
    else:
        _save(run/'validation-scores.json',validation_scores)
        _save(run/'validation-source-report.json',validation_source_report(validation_scores))
        _save(run/'policy-selection-failure.json',{
            'status':'VALIDATION_GOALS_NOT_MET','model_sha256':model_sha256,
            'metadata_sha256':metadata_sha256,'test_evaluated':False})
    completion = {'status':'DEVELOPMENT_COMPLETE_NOT_RELEASE_ACCEPTANCE' if report['winner'] else 'VALIDATION_GOALS_NOT_MET',
                  'winner':report['winner'],'historical_test_evaluated':bool(report['winner']),
                  'enforce_authorized':False}
    _save(run/'single-candidate-completion.json',completion)
    return completion


def build_efficientnet_notebook(template, manifest_sha256):
    """Build the EfficientNet recipe with globally normalized weighted epoch loss."""
    if not isinstance(manifest_sha256,str) or not re.fullmatch('[0-9a-f]{64}',manifest_sha256):
        raise ValueError('Locked manifest SHA256 required')
    notebook = copy.deepcopy(template)
    cells = notebook.get('cells',[])
    if (len(cells)!=8 or cells[0]['cell_type']!='markdown'
            or any(cells[i]['cell_type']!='code' for i in (1,2,3,4,6,7))):
        raise ValueError('Expected audited eight-cell V8 R2 notebook')
    def replace_once(text, before, after):
        if text.count(before)!=1:
            raise ValueError('Recipe boundary changed: '+before[:70])
        return text.replace(before,after,1)
    cells[0]['source'] = [
        '# SmartCattle Vision Scope Gate V9 — EfficientNet-B0, private development\n',
        'Same 848-image V8 R2 cohort; single sampler-B candidate, seed42 and locked 2+8/frozen-BN recipe.\n',
        'Weighted CE epoch loss uses total target weight, not batch image counts; optimizer loss and preprocessing stay fixed.\n',
        'Per-epoch validation scope diagnostics do not choose the checkpoint or consult test. No release/ENFORCE approval.\n']
    config=''.join(cells[1]['source'])
    for name,value in {'TRAINING_APPROVAL_REFERENCE':TRAINING_REFERENCE,
                       'EXPECTED_MANIFEST_SHA256':manifest_sha256,'MODEL_VERSION':MODEL_VERSION}.items():
        lines=config.splitlines(True)
        matches=[i for i,line in enumerate(lines) if line.startswith(name+' = ')]
        if len(matches)!=1: raise ValueError('Configuration boundary changed: '+name)
        lines[matches[0]]=f'{name} = {value!r}\n'
        config=''.join(lines)
    cells[1]['source']=config.splitlines(True)
    preflight=''.join(cells[2]['source'])
    preflight=replace_once(preflight,'from vision_scope_v6_bundle import write_comparison_reports',
        'from vision_scope_efficientnet import epoch_scope_summary, write_single_candidate_reports')
    cells[2]['source']=preflight.splitlines(True)
    guard=''.join(cells[3]['source']).replace('V8','V9').replace('approval-v8.json','approval-v9.json')
    guard=replace_once(guard,"or approval.get('training_authorized') is not True", """or approval.get('model_version') != MODEL_VERSION
        or approval.get('architecture') != 'efficientnet_b0'
        or approval.get('recipe') != {'seed': SEED, 'batch_size': BATCH_SIZE,
            'head_epochs': HEAD_EPOCHS, 'fine_epochs': FINE_EPOCHS,
            'freeze_batchnorm_stats': FREEZE_BATCHNORM_STATS, 'sampler': 'B', 'sampling_mix': .25,
            'checkpoint_selection': 'minimum_validation_loss'}
        or EVALUATE_NEW_HOLDOUT is not False
        or ALLOW_PRETRAINED_DOWNLOAD is not True
        or approval.get('training_authorized') is not True""")
    cells[3]['source']=guard.splitlines(True)
    cells[5]['source']=['## One EfficientNet-B0 candidate, sampler B\n',
        'Same seed, 2+8 epochs, frozen BN and weighted CE. Epoch scope metrics are diagnostic only.\n',
        'The minimum-validation-loss checkpoint is exported; historical test is scored only if its policy is feasible.\n']
    training=''.join(cells[6]['source'])
    training=replace_once(training,'def train_candidate(name):\n',
                         "def train_candidate(name):\n    if name != 'B': raise ValueError('This protocol authorizes sampler B only')\n")
    training=replace_once(training,'torchvision.models.MobileNet_V3_Small_Weights.DEFAULT',
                         'torchvision.models.EfficientNet_B0_Weights.IMAGENET1K_V1')
    training=replace_once(training,'torchvision.models.mobilenet_v3_small(weights=weights)',
                         'torchvision.models.efficientnet_b0(weights=weights)')
    training=replace_once(training,"'architecture': 'mobilenet_v3_small'","'architecture': 'efficientnet_b0'")
    training=replace_once(training,'train_loss = 0.0',
                         'train_loss = 0.0; train_weight = 0.0')
    training=replace_once(training,'train_loss += float(loss.detach()) * len(labels)',"""batch_weight = float(loss_fn.weight[labels].sum())
                train_loss += float(loss.detach()) * batch_weight
                train_weight += batch_weight""")
    training=replace_once(training,'train_loss / len(train_rows)', 'train_loss / train_weight')
    training=replace_once(training,'model.eval(); val_loss = 0.0',
                         'model.eval(); val_loss = 0.0; val_weight = 0.0; validation_scores_epoch = []; val_index = 0')
    training=replace_once(training,'loss = loss_fn(model(images.to(DEVICE)), labels.to(DEVICE))',
                         'logits = model(images.to(DEVICE))\n                    loss = loss_fn(logits, labels.to(DEVICE))')
    training=replace_once(training,'val_loss += float(loss) * len(labels)',"""batch_weight = float(loss_fn.weight[labels.to(DEVICE)].sum())
                    val_loss += float(loss) * batch_weight
                    val_weight += batch_weight
                    if logits.shape != (len(labels), 2) or not torch.isfinite(logits).all():
                        raise ValueError('Invalid validation logits')
                    scores = torch.softmax(logits.to(torch.float64), dim=1)[:, 1].cpu().tolist()
                    validation_scores_epoch.extend({k: v for k, v in row.items() if k != 'absolute_path'} | {'score': score}
                        for row, score in zip(val_rows[val_index:val_index + len(labels)], scores))
                    val_index += len(labels)""")
    training=replace_once(training,'val_loss /= len(val_rows)',"""val_loss /= val_weight
            if val_index != len(val_rows): raise ValueError('Incomplete epoch validation scores')
            scope_metrics = epoch_scope_summary(validation_scores_epoch)
            save_json(RUN / f'validation-epoch-{epoch:02d}.json',
                      {'epoch': epoch, 'scores': validation_scores_epoch, 'diagnostics': scope_metrics})""")
    training=replace_once(training,"'freeze_batchnorm_stats': FREEZE_BATCHNORM_STATS})\n            print(history[-1])", """'freeze_batchnorm_stats': FREEZE_BATCHNORM_STATS, 'scope_metrics': scope_metrics})
            half = scope_metrics['at_high_0_5']
            print({'epoch': epoch, 'train_loss': history[-1]['train_loss'], 'val_loss': val_loss,
                   'in_at_half': half['in_scope']['ACCEPTED'], 'out_at_half': half['out_of_scope']['ACCEPTED'],
                   'skin_at_half': half['skin_closeup']['ACCEPTED'], 'policy_feasible': scope_metrics['policy_feasible']})""")
    training=replace_once(training,"'status': 'TRAINING_COMPLETE_EXPORT_PENDING',", """'status': 'TRAINING_COMPLETE_EXPORT_PENDING',
        'architecture': 'efficientnet_b0', 'sampling_mix': .25,
        'checkpoint_selection': 'minimum_validation_loss',
        'loss_aggregation': 'global_target_weighted_mean_v1',
        'epoch_scope_metrics_diagnostic_only': True,""")
    training=replace_once(training,"candidates = [train_candidate(name) for name in ('A', 'B')]",
                         "candidate = train_candidate('B')")
    cells[6]['source']=training.splitlines(True)
    cells[7]['source']="""result = write_single_candidate_reports(candidate['run'], candidate['validation_scores'],
    lambda: candidate['score_rows'](test_rows), candidate['model_sha256'], candidate['metadata_sha256'])
save_json(COMPARISON / 'run-completion.json', result)
print('Result:', result, '; private development only:', COMPARISON)
if result['winner'] is None:
    print('Selected checkpoint does not meet unchanged validation goals; test NOT evaluated.')
    print('Per-epoch metrics are saved for diagnosis; no automatic checkpoint-rule change.')
""".splitlines(True)
    for cell in cells:
        if cell['cell_type']=='code':
            cell['outputs']=[]
            cell['execution_count']=None
            compile(''.join(cell['source']),'<V9 cell>','exec')
    return notebook
