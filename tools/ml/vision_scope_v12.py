"""One bounded V10-recipe experiment: mild training-only augmentation."""
import copy
import json
from pathlib import Path
import random
import re

from PIL import Image, ImageEnhance

from vision_scope_training import validation_source_report, write_development_reports
from vision_scope_v11 import build_v11_notebook, compare_validation
from vision_scope_v11 import training_permission as v11_permission

MODEL_VERSION = 'scope-gate-v12-efficientnet-b0-mix025-mild-augmentation'
TRAINING_REFERENCE = 'operator-private-efficientnet-v12-20261008'
AUGMENTATION_POLICY = {
    'version': 'mild-train-only-v1', 'rotation_degrees': 10,
    'rotation_expand': True, 'rotation_fill_rgb': [123, 116, 103],
    'brightness': [.85, 1.15], 'contrast': [.85, 1.15],
    'horizontal_flip_probability': .5, 'random_crop': False,
    'evaluation_augmented': False,
}


def augment_training_image(image, rng=random):
    """Caller owns result; expand rotation rather than cutting off the subject."""
    if image.mode != 'RGB' or min(image.size) <= 0:
        raise ValueError('Training augmentation requires nonempty decoded RGB image')
    angle = rng.uniform(-10., 10.)
    brightness = rng.uniform(.85, 1.15)
    contrast = rng.uniform(.85, 1.15)
    with image.rotate(angle, resample=Image.Resampling.BILINEAR, expand=True,
                      fillcolor=(123, 116, 103)) as rotated:
        with ImageEnhance.Brightness(rotated).enhance(brightness) as lit:
            return ImageEnhance.Contrast(lit).enhance(contrast)


def training_permission(manifest_sha256, baseline_binding_sha256):
    permission = v11_permission(manifest_sha256, baseline_binding_sha256)
    permission.update(status='V12_PRIVATE_COLAB_PRETRAINED_TRAIN_AUTHORIZED',
                      approval_reference=TRAINING_REFERENCE, model_version=MODEL_VERSION,
                      augmentation=copy.deepcopy(AUGMENTATION_POLICY),
                      approval_basis='Operator approved one V10-recipe 2+8 epoch candidate; mild train-only augmentation, unchanged data and goals')
    permission['recipe']['sampling_mix'] = .25
    return permission


def write_v12_reports(run, baseline_scores, candidate_scores, train_rows, test_score_supplier,
                      model_sha256, metadata_sha256):
    for digest in (model_sha256, metadata_sha256):
        if not isinstance(digest, str) or not re.fullmatch('[0-9a-f]{64}', digest):
            raise ValueError('Exported model and metadata SHA256 required')
    run = Path(run)
    comparison = compare_validation(baseline_scores, candidate_scores, train_rows)
    if comparison['winner'] == 'V11':
        comparison['winner'] = 'V12'
    comparison.update(candidate_version='V12', candidate_model_sha256=model_sha256,
                      candidate_metadata_sha256=metadata_sha256)
    # Commit validation choice before the supplier can ever see historical test.
    with (run/'validation-comparison.json').open('x', encoding='utf-8') as stream:
        json.dump(comparison, stream, indent=2, allow_nan=False)
    if comparison['winner'] == 'V12':
        write_development_reports(run/'B', candidate_scores, test_score_supplier,
                                  model_sha256, metadata_sha256)
    else:
        for name, value in [('validation-scores.json', candidate_scores),
                            ('validation-source-report.json', validation_source_report(candidate_scores))]:
            with (run/'B'/name).open('x', encoding='utf-8') as stream:
                json.dump(value, stream, indent=2, allow_nan=False)
    completion = {'status': 'DEVELOPMENT_COMPLETE_NOT_RELEASE_ACCEPTANCE',
                  'winner': comparison['winner'], 'baseline_retained': comparison['winner'] == 'V10',
                  'new_historical_test_evaluated': comparison['winner'] == 'V12',
                  'enforce_authorized': False}
    with (run/'run-completion.json').open('x', encoding='utf-8') as stream:
        json.dump(completion, stream, indent=2, allow_nan=False)
    return completion


def build_v12_notebook(template, manifest_sha256, baseline_binding_sha256):
    """Reuse audited training/export/selection flow without changing old bundles."""
    notebook = build_v11_notebook(template, manifest_sha256, baseline_binding_sha256)
    cells = notebook['cells']
    def replace(text, before, after):
        if text.count(before) != 1:
            raise ValueError('V12 audited recipe boundary changed: ' + before[:60])
        return text.replace(before, after, 1)
    for cell in cells:
        cell['source'] = ''.join(cell['source']).replace('V11', 'V12').replace(
            'write_v11_reports', 'write_v12_reports').replace('approval-v11.json', 'approval-v12.json').splitlines(True)
    config = ''.join(cells[1]['source'])
    config = replace(config, "'operator-private-efficientnet-v11-20261008'", repr(TRAINING_REFERENCE))
    config = replace(config, "'scope-gate-v11-efficientnet-b0-mix050-bn-frozen'", repr(MODEL_VERSION))
    config = replace(config, 'SAMPLING_MIX = 0.5', 'SAMPLING_MIX = 0.25')
    config += 'AUGMENTATION_POLICY = ' + repr(AUGMENTATION_POLICY) + '\n'
    cells[1]['source'] = config.splitlines(True)
    preflight = ''.join(cells[2]['source'])
    preflight = replace(preflight,
        'from vision_scope_v11 import load_baseline, realized_sampling_report, write_v12_reports',
        'from vision_scope_v11 import load_baseline, realized_sampling_report\n'
        'from vision_scope_v12 import augment_training_image, write_v12_reports')
    cells[2]['source'] = preflight.splitlines(True)
    guard = ''.join(cells[3]['source'])
    guard = replace(guard, 'or SAMPLING_MIX != 0.5', 'or SAMPLING_MIX != 0.25\n'
        f"        or approval.get('recipe') != {training_permission(manifest_sha256, baseline_binding_sha256)['recipe']!r}\n"
        f'        or MODEL_VERSION != {MODEL_VERSION!r}\n'
        f'        or TRAINING_APPROVAL_REFERENCE != {TRAINING_REFERENCE!r}\n'
        f'        or AUGMENTATION_POLICY != {AUGMENTATION_POLICY!r}\n'
        '        or approval.get(\'augmentation\') != AUGMENTATION_POLICY')
    cells[3]['source'] = guard.splitlines(True)
    setup = ''.join(cells[4]['source'])
    setup = replace(setup, '        if augment and random.random() < 0.5:',
        '        if augment:\n'
        '            augmented = augment_training_image(image, random)\n'
        '            image.close(); image = augmented\n'
        '        if augment and random.random() < 0.5:')
    cells[4]['source'] = setup.splitlines(True)
    training = ''.join(cells[6]['source'])
    training = replace(training, "'sampling_mix': SAMPLING_MIX,", "'sampling_mix': SAMPLING_MIX,\n"
        "        'augmentation': AUGMENTATION_POLICY,")
    cells[6]['source'] = training.splitlines(True)
    cells[0]['source'] = ['# SmartCattle Vision Scope Gate V12 — EfficientNet-B0, mild training augmentation\n',
        'Same 879 images: 690 train /109 validation /80 historical test; ONE candidate, maximum10 epochs.\n',
        'V10 recipe (sampling .25, 2+8 epochs, frozen BN); rotation±10°, brightness/contrast±15%, no random crop.\n',
        'Validation/test preprocessing unchanged. Compare with archived V10; no release or ENFORCE approval.\n']
    cells[5]['source'] = ['## One final bounded experiment; V10 is not retrained\n',
        'Only training augmentation changes relative to V10; loss aggregation and sampling instrumentation remain corrected.\n',
        'Pick by validation only, V10 on tie. Only a selected V12 is evaluated on historical test; never tune from test.\n']
    for cell in cells:
        if cell['cell_type'] == 'code':
            cell['outputs'] = []; cell['execution_count'] = None
            compile(''.join(cell['source']), '<V12 notebook>', 'exec')
    return notebook
