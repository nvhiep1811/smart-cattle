"""Offline research calibration. Never imports or changes the serving model/policy."""
import argparse
import csv
import json
import math
import re
from datetime import datetime, timezone
from pathlib import Path

import numpy as np
from cattle_pipeline import binary_metrics, digest_json, file_digest, ranking_metrics

PARTITIONS = {'calibration', 'policy_selection', 'evaluation', 'challenge'}
REQUIRED = ('image_id', 'relative_path', 'sha256', 'phash', 'group_id', 'source_group',
            'partition', 'disease_label', 'label_provenance', 'source_reference',
            'license_reference', 'reviewer', 'approval_reference')


def validate_cohorts(rows: list[dict], *, development: list[dict], root: Path) -> list[dict]:
    """Reject incomplete provenance and cross-partition identity/near-duplicate leakage."""
    if not rows:
        raise ValueError('DATA_PENDING: no approved cohort')
    root = root.resolve(strict=True)
    ids, groups, hashes = set(), {}, []
    # Development identities are never silently skipped, including exposed test/val.
    for row in development:
        if any(not isinstance(row.get(k), str) or not row[k].strip()
               for k in ('sha256', 'group_id', 'phash', 'source_group')):
            raise ValueError('DATA_PENDING: incomplete development identity or source lineage')
    for row in [dict(r, partition='development') for r in development] + rows:
        partition = row['partition']
        if partition != 'development' and any(not isinstance(row.get(k), str) or not row[k].strip()
                                              for k in REQUIRED):
            raise ValueError('DATA_PENDING: missing approval or provenance')
        sha, phash = row.get('sha256', ''), row.get('phash', '')
        if not re.fullmatch('[0-9a-f]{64}', sha) or not re.fullmatch('[0-9a-fA-F]{16}', phash):
            raise ValueError('Invalid image identity hash')
        for field in ('sha256', 'group_id', 'source_group', 'cow_id', 'farm_id', 'capture_id'):
            value = row.get(field, '')
            if value:
                namespace = row.get('farm_id', '') if field in ('cow_id', 'capture_id') else ''
                identity = (field, namespace, value)
                if identity in groups and groups[identity] != partition:
                    raise ValueError('Cross-partition identity overlap')
                groups[identity] = partition
        h = int(phash, 16)
        if any(p != partition and (h ^ other).bit_count() <= 4 for p, other in hashes):
            raise ValueError('Cross-partition near-duplicate overlap')
        hashes.append((partition, h))
        if partition == 'development':
            continue
        if partition not in PARTITIONS or row['image_id'] in ids:
            raise ValueError('Invalid partition or duplicate image ID')
        ids.add(row['image_id'])
        allowed = {'HEALTHY', 'LSD', 'OTHER', 'UNKNOWN'} if partition == 'challenge' else {'HEALTHY', 'LSD'}
        if row['disease_label'] not in allowed:
            raise ValueError('Non-binary label in binary cohort')
        path = (root / row['relative_path']).resolve()
        if not path.is_relative_to(root) or not path.is_file() or file_digest(path) != sha:
            raise ValueError('Image path/hash mismatch')
    for partition in PARTITIONS - {'challenge'}:
        labels = {r['disease_label'] for r in rows if r['partition'] == partition}
        if labels and labels != {'HEALTHY', 'LSD'}:
            raise ValueError('Binary cohort needs both labels')
    return [dict(row) for row in rows]


def _logits(logits):
    array = np.asarray(logits, dtype=np.float64)
    if array.ndim != 2 or array.shape[1] != 2 or len(array) == 0 or not np.isfinite(array).all():
        raise ValueError('Invalid logits')
    # Bounded numeric domain avoids overflow even for very small positive T.
    if np.max(np.abs(array)) > 1_000_000:
        raise ValueError('Logits outside supported numeric domain')
    return array


def temperature_scores(logits: np.ndarray, temperature: float) -> np.ndarray:
    array = _logits(logits)
    if not math.isfinite(temperature) or temperature <= 0:
        raise ValueError('Invalid temperature')
    with np.errstate(over='ignore', invalid='ignore'):
        delta = (array[:, 1] - array[:, 0]) / temperature
    if not np.isfinite(delta).all():
        raise ValueError('Temperature/logits exceed numeric domain')
    result = np.empty(len(delta))
    positive = delta >= 0
    result[positive] = 1 / (1 + np.exp(-delta[positive]))
    negative_exp = np.exp(delta[~positive])
    result[~positive] = negative_exp / (1 + negative_exp)
    return result


def _labels(labels, count):
    labels = np.asarray(labels)
    if labels.shape != (count,) or not np.isin(labels, (0, 1)).all() or set(labels.tolist()) != {0, 1}:
        raise ValueError('Binary cohort needs aligned samples of both labels')
    return labels.astype(np.int64)


def _nll(logits, labels, temperature):
    delta = (logits[:, 1] - logits[:, 0]) / temperature
    return float(np.mean(np.logaddexp(0., delta * (1 - 2 * labels))))


def fit_temperature(logits: np.ndarray, labels: np.ndarray) -> dict:
    array = _logits(logits)
    labels = _labels(labels, len(array))
    lower, upper = math.log(.01), math.log(100.)
    # Golden-section search in log(T), including endpoints and identity baseline.
    ratio = (math.sqrt(5) - 1) / 2
    left, right = lower, upper
    x, y = right - ratio * (right - left), left + ratio * (right - left)
    for _ in range(96):
        if _nll(array, labels, math.exp(x)) < _nll(array, labels, math.exp(y)):
            right, y = y, x
            x = right - ratio * (right - left)
        else:
            left, x = x, y
            y = left + ratio * (right - left)
    candidate = min((lower, upper, 0., (left + right) / 2), key=lambda t: _nll(array, labels, math.exp(t)))
    temperature = math.exp(candidate)
    return dict(temperature=temperature, nll_before=_nll(array, labels, 1.),
                nll_after=_nll(array, labels, temperature), bounds=[.01, 100.],
                boundary_hit=min(abs(candidate - lower), abs(candidate - upper)) < 1e-6,
                converged=(right - left) < 1e-8, method='bounded log-temperature golden-section', iterations=96)


def risk_coverage(rows: list[dict], *, cutoffs: list[float]) -> list[dict]:
    if not rows or not cutoffs:
        raise ValueError('Empty risk cohort/cutoffs')
    for row in rows:
        if row['disease_label'] not in {'HEALTHY', 'LSD'} or row['predicted_label'] not in {'HEALTHY', 'LSD'}:
            raise ValueError('Non-binary label in risk cohort')
        if not math.isfinite(float(row['confidence'])) or not 0 <= float(row['confidence']) <= 100:
            raise ValueError('Invalid confidence')
    errors = [r['disease_label'] != r['predicted_label'] for r in rows]
    fn = [r['disease_label'] == 'LSD' and r['predicted_label'] == 'HEALTHY' for r in rows]
    result = []
    for cutoff in cutoffs:
        if not math.isfinite(cutoff) or not 0 <= cutoff <= 100:
            raise ValueError('Invalid cutoff')
        kept = [float(r['confidence']) >= cutoff for r in rows]
        count = sum(kept)
        retained_errors = sum(e for e, k in zip(errors, kept) if k)
        result.append(dict(cutoff=cutoff, total=len(rows), retained=count, flagged=len(rows) - count,
            coverage=count / len(rows), errors_total=sum(errors), errors_retained=retained_errors,
            errors_flagged=sum(errors) - retained_errors, false_negative_total=sum(fn),
            false_negative_retained=sum(e for e, k in zip(fn, kept) if k),
            risk_retained=retained_errors / count if count else None))
    return result


def _metrics(logits, labels, temperature, threshold):
    scores = temperature_scores(logits, temperature)
    bins = np.minimum((scores * 10).astype(int), 9)
    # Calibration evaluates probabilities, not a new disease decision policy.
    # Keep the raw decision even when scaled probabilities/threshold round to 1 or 0.
    return dict(**binary_metrics(labels, temperature_scores(logits, 1.), threshold), **ranking_metrics(labels, scores),
        nll=_nll(logits, labels, temperature), reliability=[dict(bin=i, count=int(sum(bins == i)),
            mean_probability=float(np.mean(scores[bins == i])) if np.any(bins == i) else None,
            positive_fraction=float(np.mean(labels[bins == i])) if np.any(bins == i) else None) for i in range(10)])


def evaluate_calibration(rows: list[dict], *, temperature: float, raw_threshold: float) -> dict:
    logits = _logits([[float(r['logit_healthy']), float(r['logit_lsd'])] for r in rows])
    if any(r['disease_label'] not in {'HEALTHY', 'LSD'} for r in rows):
        raise ValueError('Non-binary evaluation label')
    labels = _labels([r['disease_label'] == 'LSD' for r in rows], len(rows))
    if not math.isfinite(raw_threshold) or not 0 <= raw_threshold <= 1:
        raise ValueError('Invalid raw threshold')
    calibrated_threshold = raw_threshold if raw_threshold in (0., 1.) else float(temperature_scores(
        np.array([[0., math.log(raw_threshold / (1 - raw_threshold))]]), temperature)[0])
    raw, scaled = temperature_scores(logits, 1.), temperature_scores(logits, temperature)
    groups = np.array([r['group_id'] for r in rows])
    unique = np.unique(groups)
    intervals = dict(method='paired group bootstrap; fixed temperature/threshold, conditional on cohort',
                     groups=len(unique), valid_resamples=0, ci95=None)
    if len(unique) >= 3:
        samples = {key: [] for key in ('raw_nll', 'calibrated_nll', 'raw_brier', 'calibrated_brier',
            'nll_delta', 'brier_delta', 'ece_delta', 'recall_lsd', 'specificity')}
        for picked in np.random.default_rng(42).choice(unique, size=(500, len(unique)), replace=True):
            idx = np.concatenate([np.flatnonzero(groups == group) for group in picked])
            if len(set(labels[idx])) != 2:
                continue
            before = _metrics(logits[idx], labels[idx], 1., raw_threshold)
            after = _metrics(logits[idx], labels[idx], temperature, raw_threshold)
            values = dict(raw_nll=before['nll'], calibrated_nll=after['nll'],
                raw_brier=before['brier_score'], calibrated_brier=after['brier_score'],
                nll_delta=after['nll'] - before['nll'], brier_delta=after['brier_score'] - before['brier_score'],
                ece_delta=after['ece_10_bins'] - before['ece_10_bins'],
                recall_lsd=after['recall_lsd'], specificity=after['specificity'])
            for key in samples:
                samples[key].append(values[key])
        intervals.update(valid_resamples=len(samples['nll_delta']), seed=42, repetitions=500,
            ci95={k: np.quantile(v, [.025, .975]).tolist() if v else None for k, v in samples.items()})
    raw_metrics = _metrics(logits, labels, 1., raw_threshold)
    calibrated_metrics = _metrics(logits, labels, temperature, raw_threshold)
    return dict(raw=raw_metrics, calibrated=calibrated_metrics,
                raw_threshold=raw_threshold, calibrated_equivalent_threshold=calibrated_threshold,
                decision_basis='preserved raw probabilities and raw threshold',
                label_parity=raw_metrics['confusion_matrix'] == calibrated_metrics['confusion_matrix'],
                probability_comparison_label_parity=bool(np.array_equal(raw >= raw_threshold, scaled >= calibrated_threshold)),
                intervals=intervals, clinical_probability=False)


def _read_csv(path):
    with Path(path).open(encoding='utf-8-sig', newline='') as stream:
        return list(csv.DictReader(stream))


def _identity(metadata, path):
    if metadata.get('idx_to_label') != {'0': 'HEALTHY', '1': 'LSD'}:
        raise ValueError('Unsupported class order; export logits in verified HEALTHY,LSD order')
    model_version = metadata.get('model_version')
    model_sha = metadata.get('provenance', {}).get('onnx_sha256')
    if not isinstance(model_version, str) or not model_version.strip() or not isinstance(model_sha, str) or not re.fullmatch('[0-9a-f]{64}', model_sha):
        raise ValueError('Missing metadata model identity')
    return dict(model_version=model_version, model_sha256=model_sha, metadata_sha256=file_digest(path))


def run(manifest, development_manifest, logits_path, metadata_path, root, output_dir):
    """All cohorts validated before fit; evaluation never selects T or review cutoffs."""
    rows = validate_cohorts(_read_csv(manifest), development=_read_csv(development_manifest), root=Path(root))
    identity = _identity(json.loads(Path(metadata_path).read_text(encoding='utf-8')), metadata_path)
    logits = _read_csv(logits_path)
    by_id = {r['image_id']: r for r in logits}
    if len(by_id) != len(logits) or set(by_id) != {r['image_id'] for r in rows}:
        raise ValueError('Logits/manifest identity mismatch')
    for row in rows:
        values = by_id[row['image_id']]
        if values.get('sha256') != row['sha256'] or any(values.get(k) != v for k, v in identity.items()):
            raise ValueError('Logits model/image provenance mismatch')
        row.update(logit_healthy=float(values['logit_healthy']), logit_lsd=float(values['logit_lsd']))
    parts = {p: [r for r in rows if r['partition'] == p] for p in PARTITIONS}
    if any(not parts[p] for p in ('calibration', 'policy_selection', 'evaluation')):
        raise ValueError('DATA_PENDING: missing locked binary partition')
    threshold = float(json.loads(Path(metadata_path).read_text(encoding='utf-8'))['decision']['lsd_probability_threshold'])
    if not math.isfinite(threshold) or not 0 <= threshold <= 1:
        raise ValueError('Invalid decision threshold')
    fit = fit_temperature(np.array([[r['logit_healthy'], r['logit_lsd']] for r in parts['calibration']]),
                          np.array([r['disease_label'] == 'LSD' for r in parts['calibration']]))
    # Policy cutoffs derive only from selection confidence, never evaluation errors.
    def decision_rows(partition, temperature=1.):
        probabilities = temperature_scores(np.array([[r['logit_healthy'], r['logit_lsd']] for r in partition]), temperature)
        raw = temperature_scores(np.array([[r['logit_healthy'], r['logit_lsd']] for r in partition]), 1.)
        return [dict(r, predicted_label='LSD' if p >= threshold else 'HEALTHY',
                     confidence=round(float(c if p >= threshold else 1 - c) * 100, 2))
                for r, p, c in zip(partition, raw, probabilities)]
    selected = decision_rows(parts['policy_selection'])
    cutoffs = sorted(set([0., 100.] + np.quantile([r['confidence'] for r in selected], [.1, .25, .5, .75, .9]).tolist()))
    scaled_selection = decision_rows(parts['policy_selection'], fit['temperature'])
    scaled_cutoffs = sorted(set([0., 100.] + np.quantile([r['confidence'] for r in scaled_selection], [.1, .25, .5, .75, .9]).tolist()))
    report = dict(status='RESEARCH_ONLY', identity=identity, fit=fit, runtime_promotion=False,
        created_at=datetime.now(timezone.utc).isoformat(), manifest_sha256=file_digest(manifest),
        development_manifest_sha256=file_digest(development_manifest), logits_sha256=file_digest(logits_path),
        partition_counts={p: len(v) for p, v in parts.items()},
        review_cutoffs=dict(raw=cutoffs, calibrated=scaled_cutoffs, selection_sha256=digest_json(parts['policy_selection'])),
        evaluation=evaluate_calibration(parts['evaluation'], temperature=fit['temperature'], raw_threshold=threshold),
        raw_risk_coverage=risk_coverage(decision_rows(parts['evaluation']), cutoffs=cutoffs),
        calibrated_risk_coverage=risk_coverage(decision_rows(parts['evaluation'], fit['temperature']), cutoffs=scaled_cutoffs),
        limitations=['No clinical probability claim; no OOD guarantee', 'No automatic runtime policy change'])
    challenge = decision_rows(parts['challenge']) if parts['challenge'] else []
    report['challenge'] = dict(count=len(challenge), healthy_label_count=sum(r['predicted_label'] == 'HEALTHY' for r in challenge),
        healthy_label_fraction=sum(r['predicted_label'] == 'HEALTHY' for r in challenge) / len(challenge) if challenge else None,
        binary_metrics=False, note='HEALTHY label on challenge is a false-reassurance proxy, not verified animal health')
    output = Path(output_dir)
    output.mkdir(parents=True, exist_ok=False)
    (output / 'calibration-report.json').write_text(json.dumps(report, indent=2, allow_nan=False), encoding='utf-8')
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for argument in ('manifest', 'development-manifest', 'logits', 'metadata', 'root', 'output-dir'):
        parser.add_argument('--' + argument, required=True)
    args = parser.parse_args()
    try:
        run(args.manifest, args.development_manifest, args.logits, args.metadata, args.root, args.output_dir)
    except (ValueError, OSError, KeyError, json.JSONDecodeError) as error:
        parser.exit(2, f'Calibration not completed: {error}\n')


if __name__ == '__main__':
    main()
