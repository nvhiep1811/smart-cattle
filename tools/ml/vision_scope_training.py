"""Pure baseline scheduling/report helpers; no Torch imports or implicit downloads."""
import json
from collections import Counter
from pathlib import Path

from cattle_pipeline import file_digest
from vision_scope_policy import _rows as validate_score_cohort, decide, evaluate_gate, select_thresholds


def training_schedule(pretrained, head_epochs, fine_epochs):
    """Only freeze features when they actually contain pretrained weights."""
    if not isinstance(pretrained, bool) or any(
            isinstance(n, bool) or not isinstance(n, int) or n <= 0
            for n in (head_epochs, fine_epochs)):
        raise ValueError('Training requires a boolean pretrained flag and positive epoch budgets')
    if not pretrained:
        return [{'epochs': head_epochs + fine_epochs, 'freeze_backbone': False, 'lr': 1e-3}]
    return [{'epochs': head_epochs, 'freeze_backbone': True, 'lr': 1e-3},
            {'epochs': fine_epochs, 'freeze_backbone': False, 'lr': 1e-4}]


def _save(path, value):
    text = json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False)
    with path.open('x', encoding='utf-8') as stream:
        stream.write(text)


def configure_training_mode(model, freeze_backbone, freeze_batchnorm_stats, batchnorm_type):
    """Reset train mode per epoch, then freeze BN statistics, not affine gradients.

    The caller supplies Torch's BatchNorm base type; this module remains Torch-free.
    requires_grad/optimizer configuration is deliberately unchanged.
    """
    if (type(freeze_backbone) is not bool or type(freeze_batchnorm_stats) is not bool
            or not isinstance(batchnorm_type, type)):
        raise ValueError('Training mode requires boolean flags and a BatchNorm type')
    model.train()
    if freeze_backbone:
        model.features.eval()
    if freeze_batchnorm_stats:
        for module in model.modules():
            if isinstance(module, batchnorm_type):
                module.eval()


def validation_source_report(rows, low=None, high=None):
    """Describe declared collection families; never select policy or evaluate test.

    Families follow inventory ID namespaces, not independently verified provenance.
    Missing class coverage is visible as zero/None, never reported as perfect.
    """
    if validate_score_cohort(rows) != 'val':
        raise ValueError('Source diagnostics require validation-only scores')
    selected = low is not None or high is not None
    if selected:
        decide(.5, low, high)
    families = {'sv2026-': 'SIDEVIEWCOWS', 'commons-': 'COMMONS', 'oi-': 'OPEN_IMAGES'}
    grouped = {}
    for row in rows:
        family = next((name for prefix, name in families.items()
                       if row['image_id'].startswith(prefix)), 'UNSPECIFIED')
        grouped.setdefault(family, []).append(row)
    sources = {}
    for family, subset in sorted(grouped.items()):
        sources[family] = {}
        for label in ('IN_SCOPE', 'OUT_OF_SCOPE'):
            cohort = [r for r in subset if r['scope_label'] == label]
            summary = {'total': len(cohort),
                       'score_mean': sum(float(r['score']) for r in cohort) / len(cohort) if cohort else None,
                       'declared_source_groups': len({r['source_group'] for r in cohort if r.get('source_group')})}
            if selected:
                counts = Counter(decide(r['score'], low, high) for r in cohort)
                summary.update({key: counts[key] for key in ('ACCEPTED', 'OUT_OF_SCOPE', 'UNCERTAIN')})
                summary['accepted_rate'] = counts['ACCEPTED'] / len(cohort) if cohort else None
            sources[family][label] = summary
    return {'status': 'VALIDATION_SOURCE_DIAGNOSTICS_NOT_RELEASE_ACCEPTANCE',
            'cohort': 'val', 'policy_selected': selected, 'low': low, 'high': high, 'sources': sources,
            'warning': 'ID-namespace source families; descriptive dependent samples, not clinical or unseen-source validation.'}


def write_development_reports(run, validation_scores, test_score_supplier,
                              model_sha256, metadata_sha256):
    """Persist evidence; only validation may choose policy, test sees locked policy."""
    run = Path(run)
    try:
        if validate_score_cohort(validation_scores) != 'val':
            raise ValueError('Validation reporting requires validation-only scores')
        if {row['scope_label'] for row in validation_scores} != {'IN_SCOPE', 'OUT_OF_SCOPE'} or not any(
                row['scope_label'] == 'IN_SCOPE' and row['subtype'] == 'CATTLE_SKIN_CLOSEUP'
                for row in validation_scores):
            raise ValueError('Validation lacks required labels or declared closeup subgroup')
        _save(run / 'validation-scores.json', validation_scores)
    except (ValueError, TypeError, KeyError):
        _save(run / 'policy-selection-failure.json', {
            'status': 'INVALID_VALIDATION_DATA', 'selection_cohort': 'val',
            'reason_code': 'INVALID_COHORT_SCORE_OR_REQUIRED_SUBGROUP',
            'model_sha256': model_sha256, 'metadata_sha256': metadata_sha256,
            'warning': 'Invalid validation input; no raw non-finite scores or policy exported.'})
        raise
    try:
        policy = select_thresholds(validation_scores)
    except ValueError:
        source_report = validation_source_report(validation_scores)
        source_report.update(model_sha256=model_sha256, metadata_sha256=metadata_sha256)
        _save(run / 'validation-source-report.json', source_report)
        _save(run / 'policy-selection-failure.json', {
            'status': 'VALIDATION_GOALS_NOT_MET', 'selection_cohort': 'val',
            'model_sha256': model_sha256, 'metadata_sha256': metadata_sha256,
            'warning': 'No policy exported; do not relax goals using development test or holdout.'})
        raise
    policy.update(model_sha256=model_sha256, metadata_sha256=metadata_sha256)
    policy_path = run / 'scope-gate.policy.json'
    _save(policy_path, policy)
    source_report = validation_source_report(validation_scores, policy['low'], policy['high'])
    source_report.update(model_sha256=model_sha256, metadata_sha256=metadata_sha256,
                         policy_sha256=file_digest(policy_path))
    _save(run / 'validation-source-report.json', source_report)
    # Do not read/score development test until policy bytes have been persisted.
    test_scores = test_score_supplier()
    if not test_scores or any(row.get('split') != 'test' for row in test_scores):
        raise ValueError('Development test reporting requires test-only scores')
    report = evaluate_gate(test_scores, policy['low'], policy['high'])
    report.update(model_sha256=model_sha256, metadata_sha256=metadata_sha256,
                  policy_sha256=file_digest(policy_path),
                  status='DEVELOPMENT_TEST_NOT_RELEASE_ACCEPTANCE')
    _save(run / 'development-test-scores.json', test_scores)
    _save(run / 'development-test-report.json', report)
    return policy
