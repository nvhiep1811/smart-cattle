"""Deterministic validation-only tri-state policy selection and holdout reporting."""
from collections import Counter
from bisect import bisect_left, bisect_right
import math
from numbers import Real


def _unit(value):
    if isinstance(value, bool) or not isinstance(value, Real) or not math.isfinite(value) or not 0 <= value <= 1:
        raise ValueError('Score/threshold must be finite within [0,1]')
    return float(value)


def decide(score, low, high):
    score, low, high = _unit(score), _unit(low), _unit(high)
    if low >= high:
        raise ValueError('Scope low threshold must be below high threshold')
    return 'ACCEPTED' if score >= high else 'OUT_OF_SCOPE' if score <= low else 'UNCERTAIN'


def wilson95(successes, total):
    if not isinstance(successes, int) or not isinstance(total, int) or not 0 <= successes <= total:
        raise ValueError('Invalid interval counts')
    if not total:
        return None
    z = 1.959963984540054
    rate, z2 = successes / total, z * z
    center = (rate + z2 / (2 * total)) / (1 + z2 / total)
    width = z * math.sqrt(rate * (1 - rate) / total + z2 / (4 * total * total)) / (1 + z2 / total)
    return [max(0.0, center - width), min(1.0, center + width)]


def _rows(rows):
    if not rows:
        raise ValueError('Empty score cohort')
    ids, splits = set(), set()
    for row in rows:
        if not row.get('image_id') or row['image_id'] in ids:
            raise ValueError('Missing or duplicate score image ID')
        ids.add(row['image_id'])
        if row.get('scope_label') not in {'IN_SCOPE', 'OUT_OF_SCOPE'} or not row.get('subtype'):
            raise ValueError('Scores require reviewed scope labels and subtype')
        split = row.get('split')
        if split not in {'val', 'test', 'holdout'}:
            raise ValueError('Evaluation is not training/review')
        if split == 'holdout' and row.get('fresh_unseen') != 'YES':
            raise ValueError('Holdout already seen or missing freshness declaration')
        splits.add(split)
        _unit(row['score'])
    if len(splits) != 1:
        raise ValueError('Cannot mix validation, development test and holdout')
    return splits.pop()


def _summary(rows, low, high):
    counts = Counter(decide(row['score'], low, high) for row in rows)
    accepted, total = counts['ACCEPTED'], len(rows)
    return {'total': total, **{key: counts[key] for key in ('ACCEPTED', 'OUT_OF_SCOPE', 'UNCERTAIN')},
            'accepted_rate': accepted / total if total else None,
            'accepted_ci95': wilson95(accepted, total)}


def evaluate_gate(rows, low, high):
    cohort = _rows(rows)
    decide(0.5, low, high)  # Validate policy independently of the particular scores.
    positives = [r for r in rows if r['scope_label'] == 'IN_SCOPE']
    negatives = [r for r in rows if r['scope_label'] == 'OUT_OF_SCOPE']
    closeups = [r for r in positives if r['subtype'] == 'CATTLE_SKIN_CLOSEUP']
    pos, neg, skin = (_summary(group, low, high) for group in (positives, negatives, closeups))
    rates_ok = (pos['total'] > 0 and neg['total'] > 0 and skin['total'] > 0
                and pos['ACCEPTED'] * 100 >= pos['total'] * 95
                and neg['ACCEPTED'] * 100 <= neg['total'] * 5
                and skin['ACCEPTED'] * 100 >= skin['total'] * 90)
    sizes_ok = pos['total'] >= 200 and neg['total'] >= 200 and skin['total'] >= 50
    return {'cohort': cohort, 'low': float(low), 'high': float(high),
            'in_scope': pos, 'out_of_scope': neg, 'skin_closeup': skin,
            'subtypes': {subtype: _summary([r for r in rows if r['subtype'] == subtype], low, high)
                         for subtype in sorted({r['subtype'] for r in rows})},
            'blocked_in_scope_ids': sorted(r['image_id'] for r in positives
                                           if decide(r['score'], low, high) != 'ACCEPTED'),
            'false_accepted_out_of_scope_ids': sorted(r['image_id'] for r in negatives
                                                     if decide(r['score'], low, high) == 'ACCEPTED'),
            'meets_rate_criteria': bool(rates_ok), 'meets_sample_criteria': sizes_ok,
            'meets_release_criteria': bool(cohort == 'holdout' and rates_ok and sizes_ok),
            'interval_method': 'Wilson 95%, image-level descriptive intervals; source dependence is not removed',
            'warning': 'Declared human review/freshness; report does not prove clinical validity or authorize deployment.'}


def select_thresholds(rows):
    if _rows(rows) != 'val':
        raise ValueError('Select thresholds using validation only')
    scores = sorted({float(row['score']) for row in rows})
    candidates = sorted({0.0, 1.0, *scores,
                         *((a + b) / 2 for a, b in zip(scores, scores[1:]))})
    positives = sorted(float(r['score']) for r in rows if r['scope_label'] == 'IN_SCOPE')
    negatives = sorted(float(r['score']) for r in rows if r['scope_label'] == 'OUT_OF_SCOPE')
    closeups = sorted(float(r['score']) for r in rows
                      if r['scope_label'] == 'IN_SCOPE' and r['subtype'] == 'CATTLE_SKIN_CLOSEUP')
    if not positives or not negatives or not closeups:
        raise ValueError('Validation requires both scope labels and cattle skin closeups')
    options = []
    best_low = None
    for high in candidates:
        index = bisect_left(candidates, high)
        if index == 0:
            continue
        # Maintain the best eligible low boundary. No quadratic report/candidate loop.
        low = candidates[index - 1]
        key = (bisect_right(positives, low), -bisect_right(negatives, low), low)
        if best_low is None or key < best_low[0]:
            best_low = (key, low)
        positive_accepted = len(positives) - bisect_left(positives, high)
        negative_accepted = len(negatives) - bisect_left(negatives, high)
        closeup_accepted = len(closeups) - bisect_left(closeups, high)
        if (positive_accepted * 100 < len(positives) * 95
                or negative_accepted * 100 > len(negatives) * 5
                or closeup_accepted * 100 < len(closeups) * 90):
            continue
        low = best_low[1]
        options.append(((negative_accepted, len(positives) - positive_accepted, low, high), low, high))
    if not options:
        raise ValueError('No validation thresholds meet approved scope acceptance goals')
    _, low, high = min(options)
    return {'schema_version': 1, 'version': 'scope-policy-v1', 'low': low, 'high': high,
            'selection_cohort': 'val', 'selection_report': evaluate_gate(rows, low, high)}
