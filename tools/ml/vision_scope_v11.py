"""Offline V11 sampling experiment, bound to an immutable V10 baseline."""
from collections import Counter
import hashlib
import json
import math
from pathlib import Path
import re

from vision_scope_efficientnet import build_efficientnet_notebook, epoch_scope_summary
from vision_scope_training import validation_source_report, write_development_reports
from vision_scope_v6_sampling import BUCKETS, training_probabilities

MODEL_VERSION = 'scope-gate-v11-efficientnet-b0-mix050-bn-frozen'
TRAINING_REFERENCE = 'operator-private-efficientnet-v11-20261008'
LOSS_AGGREGATION = 'global_target_weighted_mean_v1'
AUDITED_TEMPLATE_SHA256 = '52226ac3fc9e05708844b23f32c73b134cb6499e25ad7be176e6880cafca6013'


def weighted_validation_loss(scores, train_rows):
    epoch_scope_summary(scores)  # Validate finite, validation-only scores and required subgroups.
    training_probabilities(train_rows, mix=.5)
    counts = Counter(r['scope_label'] for r in train_rows)
    weights = {label: len(train_rows) / (2 * n) for label, n in counts.items()}
    terms = []
    for row in scores:
        correct = row['score'] if row['scope_label'] == 'IN_SCOPE' else 1 - row['score']
        if correct <= 0:
            raise ValueError('Saturated incorrect probability; finite CE cannot be reconstructed from scores')
        terms.append(-weights[row['scope_label']] * math.log(correct))
    return math.fsum(terms) / math.fsum(weights[r['scope_label']] for r in scores)


def compare_validation(baseline_scores, candidate_scores, train_rows):
    baseline = epoch_scope_summary(baseline_scores)
    candidate = epoch_scope_summary(candidate_scores)
    def identities(rows):
        for row in rows:
            if (not re.fullmatch('[0-9a-f]{64}', row.get('sha256', ''))
                    or not isinstance(row.get('source_group'), str) or not row['source_group']):
                raise ValueError('Validation identity requires image bytes and source family')
        return {(r['image_id'], r['sha256'], r['scope_label'], r['subtype'], r['source_group']) for r in rows}
    if identities(baseline_scores) != identities(candidate_scores):
        raise ValueError('Baseline and candidate must use the identical validation cohort')
    base_loss = weighted_validation_loss(baseline_scores, train_rows)
    new_loss = weighted_validation_loss(candidate_scores, train_rows)
    choices = []
    if baseline['policy_feasible']: choices.append((base_loss, 0, 'V10'))
    if candidate['policy_feasible']: choices.append((new_loss, 1, 'V11'))
    return {'winner': min(choices)[2] if choices else None,
            'selection_cohort': 'val', 'selection_rule': 'feasible policy, global weighted CE, V10 on tie',
            'loss_aggregation': LOSS_AGGREGATION, 'baseline_validation_loss': base_loss,
            'candidate_validation_loss': new_loss,
            'baseline_policy_feasible': baseline['policy_feasible'],
            'candidate_policy_feasible': candidate['policy_feasible'],
            'baseline_diagnostics': baseline, 'candidate_diagnostics': candidate,
            'historical_test_only': True, 'enforce_authorized': False}


def realized_sampling_report(rows, counts):
    training_probabilities(rows, mix=.5)
    if (len(counts) != len(rows) or any(type(n) is not int or n < 0 for n in counts)
            or sum(counts) != len(rows)):
        raise ValueError('Realized counts must describe exactly one complete sampled epoch')
    classes = {'IN_SCOPE': 0, 'OUT_OF_SCOPE': 0}
    buckets, sources = Counter(), Counter()
    for row, n in zip(rows, counts):
        classes[row['scope_label']] += n
        buckets[row['scope_label'] + '/' + BUCKETS[row['scope_label']][row['subtype']]] += n
        sources[row['source_group']] += n
    return {'draws': sum(counts), 'unique_images_drawn': sum(n > 0 for n in counts),
            'class_counts': classes, 'bucket_counts': dict(buckets), 'source_counts': dict(sources),
            'image_counts': {r['image_id']: n for r, n in zip(rows, counts)},
            'warning': 'Realized sampler indices, not independent sources or disease labels.'}


def _save(path, value):
    with Path(path).open('x', encoding='utf-8') as stream:
        json.dump(value, stream, indent=2, allow_nan=False)


def write_v11_reports(run, baseline_scores, candidate_scores, train_rows, test_score_supplier,
                      model_sha256, metadata_sha256):
    for digest in (model_sha256, metadata_sha256):
        if not isinstance(digest, str) or not re.fullmatch('[0-9a-f]{64}', digest):
            raise ValueError('Exported model and metadata SHA256 required')
    run = Path(run)
    report = compare_validation(baseline_scores, candidate_scores, train_rows)
    report.update(candidate_model_sha256=model_sha256, candidate_metadata_sha256=metadata_sha256)
    # This immutable decision must exist before scoring any new historical test images.
    _save(run/'validation-comparison.json', report)
    if report['winner'] == 'V11':
        write_development_reports(run/'B', candidate_scores, test_score_supplier,
                                  model_sha256, metadata_sha256)
    else:
        _save(run/'B/validation-scores.json', candidate_scores)
        _save(run/'B/validation-source-report.json', validation_source_report(candidate_scores))
    completion = {'status': 'DEVELOPMENT_COMPLETE_NOT_RELEASE_ACCEPTANCE',
                  'winner': report['winner'], 'baseline_retained': report['winner'] == 'V10',
                  'new_historical_test_evaluated': report['winner'] == 'V11',
                  'enforce_authorized': False}
    _save(run/'run-completion.json', completion)
    return completion


def load_baseline(bundle, reviewed_rows):
    root = Path(bundle)/'baseline-v10'
    binding = json.loads((root/'binding.json').read_text(encoding='utf-8'))
    names = {'scope-gate.onnx', 'scope-gate.metadata.json', 'validation-scores.json'}
    if (binding.get('schema_version') != 1 or set(binding.get('files', {})) != names
            or binding.get('manifest_sha256') != hashlib.sha256((Path(bundle)/'scope_manifest.csv').read_bytes()).hexdigest()):
        raise ValueError('Invalid immutable baseline binding')
    for name in names:
        if hashlib.sha256((root/name).read_bytes()).hexdigest() != binding['files'][name]:
            raise ValueError('Baseline artifact bytes changed: ' + name)
    metadata = json.loads((root/'scope-gate.metadata.json').read_text(encoding='utf-8'))
    if (metadata.get('architecture') != 'efficientnet_b0'
            or metadata.get('class_names') != ['OUT_OF_SCOPE', 'IN_SCOPE']
            or metadata.get('manifest_sha256') != binding['manifest_sha256']
            or metadata.get('model_sha256') != binding['files']['scope-gate.onnx']
            or metadata.get('input_size') != [224,224]
            or metadata.get('seed') != 42):
        raise ValueError('Baseline metadata does not bind the reviewed model/recipe')
    scores = json.loads((root/'validation-scores.json').read_text(encoding='utf-8'))
    val = [r for r in reviewed_rows if r['split'] == 'val']
    # Reuse identity validation without changing the persisted baseline scores.
    compare_validation(scores, [dict(r, score=.5) for r in val],
                       [r for r in reviewed_rows if r['split'] == 'train'])
    loss = weighted_validation_loss(scores, [r for r in reviewed_rows if r['split'] == 'train'])
    if not math.isclose(loss, binding.get('corrected_validation_loss', -1), rel_tol=1e-12, abs_tol=1e-12):
        raise ValueError('Corrected baseline validation loss changed')
    return scores


def training_permission(manifest_sha256, baseline_binding_sha256):
    for digest in (manifest_sha256, baseline_binding_sha256):
        if not isinstance(digest, str) or not re.fullmatch('[0-9a-f]{64}', digest):
            raise ValueError('Manifest and baseline SHA256 required')
    return {'status': 'V11_PRIVATE_COLAB_PRETRAINED_TRAIN_AUTHORIZED',
            'approval_reference': TRAINING_REFERENCE, 'approved_manifest_sha256': manifest_sha256,
            'baseline_binding_sha256': baseline_binding_sha256, 'model_version': MODEL_VERSION,
            'audited_template_sha256': AUDITED_TEMPLATE_SHA256,
            'architecture': 'efficientnet_b0',
            'recipe': {'seed':42, 'batch_size':32, 'head_epochs':2, 'fine_epochs':8,
                       'freeze_batchnorm_stats':True, 'sampler':'B', 'sampling_mix':.5,
                       'checkpoint_selection':'minimum_validation_loss', 'loss_aggregation':LOSS_AGGREGATION},
            'training_authorized':True, 'colab_private_upload_authorized':True,
            'pretrained_download_authorized':True, 'final_model_approved':False,
            'enforce_authorized':False, 'data_approval_reference':'evidence/operator-data-approval-v10.json',
            'approval_basis':'Operator approved unchanged 879 images, mix .50, one 2+8 epoch candidate, validation-only comparison to V10'}


def build_v11_notebook(template, manifest_sha256, baseline_binding_sha256):
    template_sha = hashlib.sha256(json.dumps(template, sort_keys=True, separators=(',', ':')).encode()).hexdigest()
    if template_sha != AUDITED_TEMPLATE_SHA256:
        raise ValueError('Template preprocessing/optimizer/recipe differs from the audited immutable fixture')
    permission = training_permission(manifest_sha256, baseline_binding_sha256)
    notebook = build_efficientnet_notebook(template, manifest_sha256)
    cells = notebook['cells']
    def replace(text, before, after):
        if text.count(before) != 1:
            raise ValueError('V11 recipe boundary changed: ' + before[:60])
        return text.replace(before, after, 1)
    config = ''.join(cells[1]['source'])
    config = replace(config, "TRAINING_APPROVAL_REFERENCE = 'operator-private-efficientnet-v9-20261008'",
                     'TRAINING_APPROVAL_REFERENCE = ' + repr(TRAINING_REFERENCE))
    config = replace(config, "MODEL_VERSION = 'scope-gate-v9-efficientnet-b0-b-bn-frozen'",
                     'MODEL_VERSION = ' + repr(MODEL_VERSION))
    config += f'SAMPLING_MIX = 0.5\nBASELINE_BINDING_SHA256 = {baseline_binding_sha256!r}\n'
    cells[1]['source'] = config.splitlines(True)
    preflight = ''.join(cells[2]['source'])
    preflight = replace(preflight, 'from vision_scope_efficientnet import epoch_scope_summary, write_single_candidate_reports',
        'from vision_scope_efficientnet import epoch_scope_summary\n'
        'from vision_scope_v11 import load_baseline, realized_sampling_report, write_v11_reports\n'
        'baseline_scores = load_baseline(BUNDLE, reviewed_rows)')
    cells[2]['source'] = preflight.splitlines(True)
    guard = ''.join(cells[3]['source']).replace('V9','V11').replace('approval-v9.json','approval-v11.json')
    guard = replace(guard, "'sampling_mix': .25,", "'sampling_mix': SAMPLING_MIX,")
    guard = replace(guard, "'checkpoint_selection': 'minimum_validation_loss'}",
                    "'checkpoint_selection': 'minimum_validation_loss', 'loss_aggregation': 'global_target_weighted_mean_v1'}")
    guard = replace(guard, "or approval.get('training_authorized') is not True", """or SAMPLING_MIX != 0.5
        or approval.get('baseline_binding_sha256') != BASELINE_BINDING_SHA256
        or hashlib.sha256((BUNDLE/'baseline-v10/binding.json').read_bytes()).hexdigest() != BASELINE_BINDING_SHA256
        or approval.get('training_authorized') is not True""")
    guard = replace(guard, "or SAMPLING_MIX != 0.5",
                    f"or approval.get('audited_template_sha256') != {AUDITED_TEMPLATE_SHA256!r}\n        or SAMPLING_MIX != 0.5")
    cells[3]['source'] = guard.splitlines(True)
    setup = ''.join(cells[4]['source'])
    setup = replace(setup, "return torch.from_numpy(tensor_image(row['absolute_path'], self.augment)), int(row['scope_label'] == 'IN_SCOPE')",
        "sample = (torch.from_numpy(tensor_image(row['absolute_path'], self.augment)), int(row['scope_label'] == 'IN_SCOPE'))\n"
        "        return sample + (index,) if self.augment else sample")
    cells[4]['source'] = setup.splitlines(True)
    training = ''.join(cells[6]['source'])
    training = replace(training, "mix=0 if name == 'A' else .25", 'mix=SAMPLING_MIX')
    training = replace(training, "'mixture': 0 if name == 'A' else .25", "'mixture': SAMPLING_MIX")
    training = replace(training, "'sampling_mix': .25", "'sampling_mix': SAMPLING_MIX")
    training = replace(training, 'train_loss = 0.0; train_weight = 0.0',
        'train_loss = 0.0; train_weight = 0.0; realized_counts = np.zeros(len(train_rows), dtype=np.int64)')
    training = replace(training, 'for images, labels in train_loader:',
        'for images, labels, indices in train_loader:\n                np.add.at(realized_counts, indices.numpy(), 1)')
    training = replace(training, 'model.eval(); val_loss = 0.0;',
        "save_json(RUN / f'sampling-realized-epoch-{epoch:02d}.json',\n"
        "                      {'epoch': epoch, **realized_sampling_report(train_rows, realized_counts.tolist())})\n"
        '            model.eval(); val_loss = 0.0;')
    training = replace(training, "'epoch_scope_metrics_diagnostic_only': True,", "'epoch_scope_metrics_diagnostic_only': True,\n"
        "        'baseline_binding_sha256': BASELINE_BINDING_SHA256,")
    cells[6]['source'] = training.splitlines(True)
    cells[7]['source'] = """result = write_v11_reports(COMPARISON, baseline_scores, candidate['validation_scores'], train_rows,
    lambda: candidate['score_rows'](test_rows), candidate['model_sha256'], candidate['metadata_sha256'])
print('Result:', result, '; private development only:', COMPARISON)
if result['winner'] != 'V11':
    print('V10 retained or no feasible candidate. New historical test NOT evaluated; do not tune from test.')
""".splitlines(True)
    cells[0]['source'] = ['# SmartCattle Vision Scope Gate V11 — EfficientNet-B0, sampling mix 0.50\n',
        'Same 879 images: 690 train / 109 validation / 80 historical test. No new images or relabeling.\n',
        'Train ONE candidate (2+8 epochs, frozen BN). Compare with archived V10 using normalized validation CE.\n',
        'Only a selected V11 reads historical test; V10 retained on tie. No release/ENFORCE approval.\n']
    cells[5]['source'] = ['## One new candidate; V10 baseline is not retrained\n',
        'Only sampling mix changes to 0.50; weighted epoch loss aggregation is corrected.\n',
        'Actual image/source/bucket draws are recorded per epoch. Selection and thresholds use validation only.\n']
    for cell in cells:
        if cell['cell_type'] == 'code':
            cell['outputs'] = []; cell['execution_count'] = None
            compile(''.join(cell['source']), '<V11 notebook>', 'exec')
    return notebook
