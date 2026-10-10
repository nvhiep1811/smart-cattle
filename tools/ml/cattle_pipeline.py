"""Shared, embeddable notebook protocol. Heavy training imports are lazy.

Not an AI-service dependency. No dataset/model downloads happen on import.
"""
import csv
import hashlib
import json
import math
import platform
import random
import re
from pathlib import Path, PurePosixPath

import numpy as np
from PIL import Image, ImageOps, ImageDraw, ImageStat

ARCHITECTURES = ('resnet18', 'efficientnet_b0', 'mobilenet_v3_large', 'densenet121', 'convnext_tiny')
MEAN = [.485, .456, .406]
STD = [.229, .224, .225]
PROTOCOL = {
    'version': 'smartcattle-screening-v4',
    'label_review': 'accepted-label-and-clinical-provenance-v1',
    'classes': ['healthy', 'lumpy'], 'image_size': 224, 'resize': 256,
    'interpolation': 'PIL_BILINEAR', 'exif_transpose': True,
    'mean': MEAN, 'std': STD, 'minimum_recall': .95,
    'augmentation': {'crop_scale': [.90, 1.0], 'crop_ratio': [.90, 1.10],
                     'hflip': .5, 'rotation': 10, 'color_jitter': [.15, .15, .10, .02]},
    'selection': 'recall-target,macro-F1,specificity,recall; validation only',
    'freeze_batchnorm': True, 'head_epochs': 3, 'fine_epochs': 12,
    'patience': 4, 'head_lr': .001, 'backbone_lr': .00001, 'fine_head_lr': .0001,
    'weight_decay': .0001,
}


def digest_json(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True, separators=(',', ':'),
                                    ensure_ascii=False, allow_nan=False).encode('utf-8')).hexdigest()


def file_digest(path):
    digest = hashlib.sha256()
    with Path(path).open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def write_json(path, value):
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    Path(path).write_text(json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False), encoding='utf-8')


def write_csv(path, rows):
    if not rows:
        raise ValueError('Cannot write an empty manifest/report')
    fields = list(dict.fromkeys(key for row in rows for key in row))
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    with Path(path).open('w', encoding='utf-8', newline='') as stream:
        writer = csv.DictWriter(stream, fields)
        writer.writeheader()
        writer.writerows(rows)


def read_csv(path):
    with Path(path).open(encoding='utf-8-sig', newline='') as stream:
        return list(csv.DictReader(stream))


def manifest_digest(rows):
    # Absolute machine paths and row order must not invalidate portable manifests.
    keys = ('image_id', 'sha256', 'relative_path', 'label', 'group_id', 'split',
            'curation_source_group', 'curation_manifest_sha256', 'dataset_label',
            'accepted_label', 'label_basis', 'clinical_label_verified', 'label_evidence')
    stable = [{key: str(row.get(key, '')) for key in keys} for row in rows]
    return digest_json(sorted(stable, key=lambda row: row['image_id']))


def read_curated_pool(root, manifest, *, expected_sha256, expected_count):
    """Validate approved domain scope, not clinical labels or training authorization."""
    root, manifest = Path(root).resolve(), Path(manifest)
    if not re.fullmatch(r'[0-9a-f]{64}', expected_sha256 or '') or file_digest(manifest) != expected_sha256:
        raise ValueError('Screened manifest differs from the approved SHA256')
    rows = read_csv(manifest)
    if not rows or len(rows) != expected_count:
        raise ValueError('Screened manifest count differs from approved pool')
    ids, paths = set(), set()
    for row in rows:
        relative = row.get('relative_path', '')
        parts = PurePosixPath(relative).parts
        if ('\\' in relative or ':' in relative or len(parts) != 2 or
                parts[0] not in ('healthy', 'lumpy') or any(part in ('', '.', '..') for part in parts) or
                PurePosixPath(relative).as_posix() != relative):
            raise ValueError('Invalid curated relative path')
        if (row.get('curation_action') != 'SCREENED_POOL' or row.get('class') != parts[0] or
                str(row.get('dataset_label')) != str(int(parts[0] == 'lumpy')) or
                row.get('output_relative_path') != 'screened_pool/'+relative or
                not row.get('source_group', '').strip()):
            raise ValueError('Invalid screened membership, class or source group')
        sha, image_id = row.get('sha256', ''), row.get('image_id', '')
        if not re.fullmatch(r'[0-9a-f]{64}', sha) or image_id != digest_json([relative, sha]):
            raise ValueError('Curated image identity mismatch')
        if image_id in ids or relative.casefold() in paths:
            raise ValueError('Duplicate curated image ID/path')
        ids.add(image_id)
        paths.add(relative.casefold())
        path = (root/relative).resolve()
        if not path.is_relative_to(root) or not path.is_file() or file_digest(path) != sha:
            raise ValueError('Screened image missing/changed or outside root')
    actual = {path.relative_to(root).as_posix() for path in root.rglob('*')
              if path.is_file() and path.suffix.lower() in {'.jpg', '.jpeg', '.png', '.webp', '.bmp'}}
    if actual != {row['relative_path'] for row in rows}:
        raise ValueError('Screened directory contains missing/unapproved images')
    groups = sorted((row['image_id'], row['source_group']) for row in rows)
    return {'rows': rows, 'root': str(root), 'binding': {'manifest_sha256': expected_sha256,
            'image_count': len(rows), 'source_groups_hash': digest_json(groups)}}


def check_curated_rows(rows, binding, curated_pool, *, complete=False):
    """Keep curation evidence bound to audit/split; review may only add grouping."""
    if binding is None:
        if curated_pool is not None:
            raise ValueError('Legacy audit/lock has no curated binding; use a new audit directory')
        return
    if curated_pool is None or binding != curated_pool['binding']:
        raise ValueError('Curated audit/lock requires the same approved pool')
    approved = {r['image_id']: r for r in curated_pool['rows']}
    if complete and {r['image_id'] for r in rows} != set(approved):
        raise ValueError('Curated audit does not cover the approved pool')
    for row in rows:
        source = approved.get(row['image_id'])
        if (source is None or row['relative_path'] != source['relative_path'] or row['sha256'] != source['sha256'] or
                row.get('curation_source_group') != source['source_group'] or
                row.get('curation_manifest_sha256') != binding['manifest_sha256']):
            raise ValueError('Curated membership or immutable source-group evidence changed')


def apply_review(rows, decisions, snapshot):
    by_id = {}
    for decision in decisions:
        image_id = decision['image_id']
        if image_id in by_id:
            raise ValueError(f'Duplicate review decision: {image_id}')
        by_id[image_id] = decision
    if set(by_id) != {row['image_id'] for row in rows}:
        raise ValueError('Every image requires an explicit decision; no stale/unknown IDs allowed')
    kept = []
    for row in rows:
        decision = by_id[row['image_id']]
        action = decision.get('decision', '').strip().upper()
        if decision.get('snapshot') != snapshot or action not in ('KEEP', 'EXCLUDE', 'QUARANTINE'):
            raise ValueError(f'Unreviewed/stale image: {row["relative_path"]}')
        if not decision.get('reason', '').strip() or not decision.get('reviewer', '').strip():
            raise ValueError('Review requires a reason and reviewer, including KEEP decisions')
        if action == 'KEEP':
            label = decision.get('accepted_label', '').strip()
            if label not in ('0', '1'):
                raise ValueError('KEEP requires an explicit accepted binary label')
            basis = decision.get('label_basis', '').strip()
            clinical = decision.get('clinical_label_verified', '').strip()
            evidence = decision.get('label_evidence', '').strip()
            if decision.get('verified_label', '').strip():
                raise ValueError('Legacy verified_label is ambiguous; use the explicit label-review schema')
            if not evidence:
                raise ValueError('KEEP requires the source or expert evidence for the label')
            if basis == 'DATASET_SOURCE_WEAK_LABEL':
                if clinical != 'NO' or label != str(row['label']):
                    raise ValueError('Source weak labels cannot be relabelled or claim clinical verification')
            elif basis == 'EXPERT_CONFIRMED':
                if clinical != 'YES':
                    raise ValueError('Expert adjudication requires explicit clinical confirmation')
            else:
                raise ValueError('KEEP requires a recognized explicit label basis')
            result = {**row, 'dataset_label': int(row['label']), 'label': int(label),
                      'accepted_label': int(label), 'label_basis': basis,
                      'clinical_label_verified': clinical, 'label_evidence': evidence}
            for key in ('source_group', 'cow_id', 'farm_id', 'capture_id'):
                result[key] = decision.get(key, row.get(key, '')).strip()
            kept.append(result)
    if not kept:
        raise ValueError('No reviewed images remain')
    return kept


def group_images(rows, near_pairs):
    ids = [row['image_id'] for row in rows]
    if len(set(ids)) != len(ids):
        raise ValueError('Duplicate image IDs')
    parent = {image_id: image_id for image_id in ids}
    def find(image_id):
        while image_id != parent[image_id]:
            parent[image_id] = parent[parent[image_id]]
            image_id = parent[image_id]
        return image_id
    def union(a, b):
        if a in parent and b in parent:
            a, b = find(a), find(b)
            parent[max(a, b)] = min(a, b)
    seen = {}
    for row in rows:
        for key in ('sha256', 'source_group', 'curation_source_group', 'cow_id', 'farm_id', 'capture_id'):
            value = row.get(key, '')
            if not value:
                continue
            # Cow/capture IDs may be local to a farm. Missing farm remains explicitly unknown.
            namespace = row.get('farm_id', '') if key in ('cow_id', 'capture_id') else ''
            token = (key, namespace, value)
            if token in seen:
                union(row['image_id'], seen[token])
            seen[token] = row['image_id']
    for a, b in near_pairs:
        union(a, b)  # Deliberately label-agnostic, never silently discard cross-label links.
    return [{**row, 'group_id': find(row['image_id'])} for row in rows]


def deduplicate_reviewed(rows):
    unique = {}
    for row in rows:
        previous = unique.get(row['sha256'])
        if previous and int(previous['label']) != int(row['label']):
            raise ValueError('Unresolved exact-duplicate label conflict')
        unique.setdefault(row['sha256'], row)
    return list(unique.values())


def validate_external_holdout(development, external, phash_distance=4):
    if not external:
        raise ValueError('Empty external holdout')
    for key in ('image_id', 'sha256', 'group_id', 'source_group', 'farm_id'):
        known = {row[key] for row in development if row.get(key)}
        if any(row.get(key) in known for row in external):
            raise ValueError(f'External holdout overlaps development: {key}')
    for candidate in external:
        for existing in development:
            if candidate.get('phash') and existing.get('phash'):
                distance = (int(candidate['phash'], 16)^int(existing['phash'], 16)).bit_count()
                if distance <= phash_distance:
                    raise ValueError('Near-duplicate external/development image; adjudicate before evaluating')
    _binary_arrays([int(row['label']) for row in external], [.5]*len(external))


def validate_splits(rows):
    seen = {key: {} for key in ('image_id', 'sha256', 'group_id')}
    class_sets = {split: set() for split in ('train', 'val', 'test')}
    for row in rows:
        split = row.get('split')
        if split not in class_sets or str(row['label']) not in ('0', '1'):
            raise ValueError('Invalid split or label')
        class_sets[split].add(int(row['label']))
        for key in seen:
            value = row.get(key)
            if not value:
                raise ValueError(f'Missing {key}')
            if value in seen[key] and (key == 'image_id' or seen[key][value] != split):
                raise ValueError(f'{key} overlap/duplicate: {value}')
            seen[key][value] = split
    if any(labels != {0, 1} for labels in class_sets.values()):
        raise ValueError('Each split requires both classes')


def _binary_arrays(labels, scores):
    labels, scores = np.asarray(labels), np.asarray(scores, dtype=np.float64)
    if (labels.ndim != 1 or scores.shape != labels.shape or labels.size == 0
            or not np.isin(labels, [0, 1]).all() or not np.isfinite(scores).all()
            or (scores < 0).any() or (scores > 1).any()):
        raise ValueError('Invalid binary labels/probabilities')
    if set(labels.tolist()) != {0, 1}:
        raise ValueError('Evaluation requires both classes')
    return labels.astype(int), scores


def binary_metrics(labels, scores, threshold):
    labels, scores = _binary_arrays(labels, scores)
    if not math.isfinite(threshold) or not 0 <= threshold <= 1:
        raise ValueError('Invalid threshold')
    predictions = scores >= threshold
    tp = int(np.sum((labels == 1) & predictions))
    tn = int(np.sum((labels == 0) & ~predictions))
    fp = int(np.sum((labels == 0) & predictions))
    fn = int(np.sum((labels == 1) & ~predictions))
    precision = tp / (tp+fp) if tp+fp else 0.0
    recall, specificity = tp/(tp+fn), tn/(tn+fp)
    positive_f1 = 2*tp/(2*tp+fp+fn) if 2*tp+fp+fn else 0.0
    negative_f1 = 2*tn/(2*tn+fp+fn) if 2*tn+fp+fn else 0.0
    return {'accuracy': (tp+tn)/len(labels), 'f1_macro': (positive_f1+negative_f1)/2,
            'recall_lsd': recall, 'specificity': specificity, 'precision_lsd': precision,
            'balanced_accuracy': (recall+specificity)/2, 'confusion_matrix': [[tn, fp], [fn, tp]]}


def selection_key(candidate):
    metrics = candidate['metrics']
    return (candidate['target_met'], metrics['f1_macro'], metrics['specificity'], metrics['recall_lsd'])


def select_threshold(labels, scores, minimum_recall=.95):
    labels, scores = _binary_arrays(labels, scores)
    if not 0 < minimum_recall <= 1:
        raise ValueError('Invalid recall target')
    candidates = []
    unique = np.unique(scores)
    # Midpoints represent every operating point while avoiding a threshold exactly
    # on a validation probability (fragile under tiny Torch/ORT numerical drift).
    midpoints = unique[:-1] + (unique[1:]-unique[:-1])/2
    for threshold in np.unique(np.r_[0.0, midpoints, 1.0]):
        metrics = binary_metrics(labels, scores, float(threshold))
        candidates.append({'threshold': float(threshold), 'metrics': metrics,
                           'target_met': metrics['recall_lsd'] >= minimum_recall})
    # Deterministic tie-break, never inspect test predictions here.
    return max(candidates, key=lambda candidate: (*selection_key(candidate), candidate['threshold']))


def ranking_metrics(labels, scores):
    labels, scores = _binary_arrays(labels, scores)
    positives, negatives = sum(labels), len(labels)-sum(labels)
    tp, fp, auc, average_precision = 0, 0, 0.0, 0.0
    for score in sorted(set(scores.tolist()), reverse=True):
        group = labels[scores == score]
        added_tp, added_fp = int(sum(group)), len(group)-int(sum(group))
        auc += ((tp/positives) + ((tp+added_tp)/positives))/2 * added_fp/negatives
        tp, fp = tp+added_tp, fp+added_fp
        average_precision += added_tp/positives * tp/(tp+fp)
    bins = np.minimum((scores * 10).astype(int), 9)
    ece = sum(np.mean(bins == index) * abs(np.mean(scores[bins == index])-np.mean(labels[bins == index]))
              for index in range(10) if np.any(bins == index))
    return {'roc_auc': float(auc), 'pr_auc_average_precision': float(average_precision),
            'brier_score': float(np.mean((scores-labels)**2)), 'ece_10_bins': float(ece)}


def grouped_intervals(labels, scores, groups, threshold, repetitions=500, seed=42):
    labels, scores = _binary_arrays(labels, scores)
    groups = np.asarray(groups)
    if groups.shape != labels.shape:
        raise ValueError('Invalid group vector')
    unique = np.unique(groups)
    rng = np.random.default_rng(seed)
    samples = {key: [] for key in ('f1_macro', 'recall_lsd', 'specificity')}
    for _ in range(repetitions):
        indices = np.concatenate([np.flatnonzero(groups == group)
                                  for group in rng.choice(unique, size=len(unique), replace=True)])
        if len(set(labels[indices])) != 2:
            continue
        metrics = binary_metrics(labels[indices], scores[indices], threshold)
        for key in samples:
            samples[key].append(metrics[key])
    return {'method': 'group bootstrap; conditional on this dataset and fixed model',
            'groups': len(unique), 'valid_resamples': len(samples['f1_macro']),
            'ci95': {key: np.quantile(values, [.025, .975]).tolist() if values else None
                     for key, values in samples.items()}}


def preprocess_image(image, max_resize_pixels=20_000_000):
    image = ImageOps.exif_transpose(image).convert('RGB')
    width, height = image.size
    size = (256, int(256*height/width)) if width < height else (int(256*width/height), 256)
    if size[0]*size[1] > max_resize_pixels:
        raise ValueError('Resize exceeds pixel limit')
    left, top = (int(round((value-224)/2.0)) for value in size)
    resized = image.resize(size, Image.Resampling.BILINEAR)
    cropped = resized.crop((left, top, left+224, top+224))
    pixels = np.asarray(cropped, dtype=np.float32)/255.0
    result = ((pixels-np.asarray(MEAN, dtype=np.float32))/np.asarray(STD, dtype=np.float32)).transpose(2, 0, 1)
    image.close()
    resized.close()
    cropped.close()
    return result


def audit_dataset(root, output, phash_distance=4, *, curated_pool=None):
    """Flag candidates, not diagnoses. ALL retained images still require human review."""
    import imagehash
    root, output = Path(root).resolve(), Path(output)
    if (output/'dataset_lock.json').exists():
        raise ValueError('Dataset is frozen: load the lock or use a NEW audit directory')
    curated = {r['image_id']: r for r in curated_pool['rows']} if curated_pool is not None else {}
    if curated_pool is not None and str(root) != curated_pool['root']:
        raise ValueError('Curated pool belongs to a different dataset root')
    rows, audit, hashes = [], [], {}
    for path in sorted(root.rglob('*')):
        if path.suffix.lower() not in {'.jpg', '.jpeg', '.png', '.webp', '.bmp'}:
            continue
        relative = path.relative_to(root).as_posix()
        label_name = relative.split('/')[0].lower()
        try:
            sha = file_digest(path)
            with Image.open(path) as raw:
                raw.verify()
            with Image.open(path) as raw:
                image = ImageOps.exif_transpose(raw).convert('RGB')
                image.load()
                width, height = image.size
                gray = ImageStat.Stat(image.convert('L'))
                saturation = ImageStat.Stat(image.convert('HSV')).mean[1]
                phash = imagehash.phash(image)
                image.close()
            flags = []
            if min(width, height) < 128: flags.append('small')
            if max(width, height)/min(width, height) > 4: flags.append('extreme_aspect')
            if not 20 <= gray.mean[0] <= 240: flags.append('brightness')
            if gray.stddev[0] < 15: flags.append('low_contrast')
            if saturation < 20: flags.append('low_saturation_NOT_cartoon_detection')
            row = {'image_id': digest_json([relative, sha]), 'relative_path': relative,
                   'sha256': sha, 'source_class': label_name, 'width': width, 'height': height,
                   'flags': '|'.join(flags), 'phash': str(phash)}
            audit.append(row)
            if label_name in ('healthy', 'lumpy'):
                stem = path.stem.lower().split('.rf.')[0]
                stem = re.sub(r'[_-](?:aug|copy|flip|rot|rotate|brightness|contrast)[_-]?\d*$', '', stem)
                row = {**row, 'label': int(label_name == 'lumpy'), 'source_group': stem}
                if curated_pool is not None:
                    source = curated.get(row['image_id'])
                    if source is None:
                        raise ValueError('Image is not in the approved screened pool')
                    row.update(source_group=source['source_group'], curation_source_group=source['source_group'],
                               curation_manifest_sha256=curated_pool['binding']['manifest_sha256'])
                rows.append(row)
                hashes[row['image_id']] = phash
        except (OSError, ValueError, Image.DecompressionBombError) as error:
            audit.append({'relative_path': relative, 'error': str(error)})
    if not rows:
        raise ValueError('No healthy/lumpy images; root must contain these two directories')
    binding = curated_pool['binding'] if curated_pool is not None else None
    check_curated_rows(rows, binding, curated_pool, complete=True)
    sha_labels = {}
    for row in audit:
        if row.get('sha256'):
            sha_labels.setdefault(row['sha256'], set()).add(row['source_class'])
    for row in rows:
        if len(sha_labels[row['sha256']]) > 1:
            row['flags'] += '|cross_folder_sha_conflict'
    near = []
    for index, a in enumerate(rows):
        for b in rows[index+1:]:
            distance = hashes[a['image_id']] - hashes[b['image_id']]
            if distance <= phash_distance:
                near.append({'a': a['image_id'], 'b': b['image_id'], 'distance': distance,
                             'cross_label': a['label'] != b['label']})
    snapshot = manifest_digest(rows)
    write_csv(output / 'audit_all.csv', audit)
    write_csv(output / 'audit_binary.csv', rows)
    write_json(output / 'near_pairs.json', near)
    write_json(output / 'snapshot.json', {'snapshot': snapshot, 'phash_distance': phash_distance,
                                         'protocol_hash': digest_json(PROTOCOL), 'curation': binding})
    review_path = output / 'review_decisions.csv'
    if not review_path.exists():
        write_csv(review_path, [{'image_id': row['image_id'], 'snapshot': snapshot,
                                'relative_path': row['relative_path'], 'flags': row['flags'],
                                'decision': 'PENDING', 'accepted_label': '', 'label_basis': '',
                                'clinical_label_verified': 'NO', 'label_evidence': '',
                                'reason': '', 'reviewer': '',
                                'source_group': row['source_group'], 'cow_id': '', 'farm_id': '',
                                'capture_id': ''} for row in rows])
    print(f'Audit: {len(rows)} binary images. Review EVERY image, not only flagged ones.')
    return rows


def contact_sheets(root, rows, output, per_page=20):
    output = Path(output)
    output.mkdir(parents=True, exist_ok=True)
    for start in range(0, len(rows), per_page):
        page = Image.new('RGB', (1000, 260*math.ceil(per_page/4)), 'white')
        drawing = ImageDraw.Draw(page)
        for offset, row in enumerate(rows[start:start+per_page]):
            x, y = (offset % 4)*250, (offset//4)*260
            with Image.open(Path(root)/row['relative_path']) as image:
                corrected = ImageOps.exif_transpose(image).convert('RGB')
                corrected.thumbnail((240, 190))
                page.paste(corrected, (x, y))
                corrected.close()
            drawing.text((x, y+190), row['image_id'][:12], fill='black')
            drawing.text((x, y+208), row['relative_path'][:34], fill='black')
            drawing.text((x, y+226), str(row.get('flags', ''))[:34], fill='black')
        page.save(output / f'review-{start//per_page:04d}.jpg')
        page.close()


def freeze_dataset(root, output, seed=42, *, curated_pool=None):
    from sklearn.model_selection import GroupShuffleSplit
    output, root = Path(output), Path(root).resolve()
    rows = read_csv(output/'audit_binary.csv')
    snapshot_info = json.loads((output/'snapshot.json').read_text())
    snapshot = snapshot_info['snapshot']
    check_curated_rows(rows, snapshot_info.get('curation'), curated_pool, complete=True)
    # Hash all bytes again: modifying a photo after audit must not inherit its decision.
    for row in rows:
        if file_digest(root/row['relative_path']) != row['sha256']:
            raise ValueError('Image changed since audit; re-audit and review')
    if manifest_digest(rows) != snapshot:
        raise ValueError('Audit manifest changed')
    decisions = read_csv(output/'review_decisions.csv')
    kept = apply_review(rows, decisions, snapshot)
    pairs = json.loads((output/'near_pairs.json').read_text())
    grouped = group_images(kept, [(pair['a'], pair['b']) for pair in pairs])
    # A byte-identical image cannot carry two adjudicated labels. Keep only one copy.
    grouped = deduplicate_reviewed(grouped)
    def partition(items, fraction, random_seed):
        labels = np.array([row['label'] for row in items])
        groups = np.array([row['group_id'] for row in items])
        options = []
        splitter = GroupShuffleSplit(n_splits=300, test_size=fraction, random_state=random_seed)
        for left, right in splitter.split(np.zeros(len(items)), labels, groups):
            if set(labels[left]) == {0, 1} and set(labels[right]) == {0, 1}:
                error = abs(len(right)/len(items)-fraction) + abs(np.mean(labels[right])-np.mean(labels))
                options.append((error, left, right))
        if not options:
            raise ValueError('Insufficient independent groups for stratified grouped splits')
        _, left, right = min(options, key=lambda option: option[0])
        return [items[i] for i in left], [items[i] for i in right]
    development, test = partition(grouped, .15, seed)
    train, val = partition(development, .15/.85, seed+1)
    split = [{**row, 'split': role} for role, items in (('train', train), ('val', val), ('test', test))
             for row in items]
    validate_splits(split)
    digest = manifest_digest(split)
    manifest = output/'dataset_manifest_split.csv'
    if manifest.exists() and manifest_digest(read_csv(manifest)) != digest:
        raise ValueError('Frozen split differs: use a NEW output directory; never silently resplit')
    lock = {'manifest_hash': digest, 'snapshot': snapshot,
               'review_hash': digest_json(sorted(decisions, key=lambda row: row['image_id'])),
               'protocol_hash': digest_json(PROTOCOL), 'seed': seed,
               'curation': snapshot_info.get('curation'),
               'label_counts': {basis: sum(row['label_basis'] == basis for row in split)
                                for basis in ('DATASET_SOURCE_WEAK_LABEL', 'EXPERT_CONFIRMED')},
               'label_warning': 'Accepted research labels are not automatically clinically verified',
               'test_status': 'previously_exposed_dataset; development evaluation only',
               'provenance_warning': 'No hash/group overlap does not prove cow/source independence when IDs are unknown'}
    lock_path = output/'dataset_lock.json'
    if lock_path.exists() and json.loads(lock_path.read_text(encoding='utf-8')) != lock:
        raise ValueError('Frozen review/protocol changed: use a NEW output directory')
    write_csv(manifest, split)
    write_json(lock_path, lock)
    return split


def load_locked_dataset(root, output, *, curated_pool=None):
    output, root = Path(output), Path(root).resolve()
    rows = read_csv(output/'dataset_manifest_split.csv')
    lock = json.loads((output/'dataset_lock.json').read_text())
    check_curated_rows(rows, lock.get('curation'), curated_pool)
    validate_splits(rows)
    if manifest_digest(rows) != lock['manifest_hash'] or digest_json(PROTOCOL) != lock['protocol_hash']:
        raise ValueError('Frozen dataset/protocol was modified')
    decisions = read_csv(output/'review_decisions.csv')
    if digest_json(sorted(decisions, key=lambda row: row['image_id'])) != lock['review_hash']:
        raise ValueError('Review decisions changed after freezing')
    for row in rows:
        path = (root/row['relative_path']).resolve()
        if not path.is_relative_to(root) or file_digest(path) != row['sha256']:
            raise ValueError('Image missing/changed or outside dataset root')
        row['path'], row['label'] = str(path), int(row['label'])
    return rows, lock


def seed_training(seed):
    import torch
    random.seed(seed)
    np.random.seed(seed)
    torch.manual_seed(seed)
    if torch.cuda.is_available(): torch.cuda.manual_seed_all(seed)
    torch.backends.cudnn.deterministic = True
    torch.backends.cudnn.benchmark = False


def build_model(architecture):
    import torch
    from torchvision import models
    specs = {
        'resnet18': (models.resnet18, models.ResNet18_Weights.IMAGENET1K_V1),
        'efficientnet_b0': (models.efficientnet_b0, models.EfficientNet_B0_Weights.IMAGENET1K_V1),
        'mobilenet_v3_large': (models.mobilenet_v3_large, models.MobileNet_V3_Large_Weights.IMAGENET1K_V2),
        'densenet121': (models.densenet121, models.DenseNet121_Weights.IMAGENET1K_V1),
        'convnext_tiny': (models.convnext_tiny, models.ConvNeXt_Tiny_Weights.IMAGENET1K_V1),
    }
    if architecture not in specs: raise ValueError('Unsupported architecture')
    constructor, weights = specs[architecture]
    model = constructor(weights=weights)
    if architecture == 'resnet18':
        model.fc = torch.nn.Linear(model.fc.in_features, 2)
        head = model.fc
    elif architecture == 'densenet121':
        model.classifier = torch.nn.Linear(model.classifier.in_features, 2)
        head = model.classifier
    else:
        index = {'efficientnet_b0': 1, 'mobilenet_v3_large': 3, 'convnext_tiny': 2}[architecture]
        model.classifier[index] = torch.nn.Linear(model.classifier[index].in_features, 2)
        head = model.classifier
    return model, head, str(weights)


def make_loaders(rows, seed, batch_size=32, workers=2):
    import torch
    from torchvision import transforms as T
    class Dataset(torch.utils.data.Dataset):
        def __init__(self, items, train):
            self.items, self.train = items, train
            self.augmentation = T.Compose([
                T.RandomResizedCrop(224, scale=(.90, 1.0), ratio=(.90, 1.10),
                                    interpolation=T.InterpolationMode.BILINEAR),
                T.RandomHorizontalFlip(.5), T.RandomRotation(10),
                T.ColorJitter(.15, .15, .10, .02), T.ToTensor(), T.Normalize(MEAN, STD)])
        def __len__(self): return len(self.items)
        def __getitem__(self, index):
            row = self.items[index]
            with Image.open(row['path']) as image:
                if self.train:
                    with ImageOps.exif_transpose(image).convert('RGB') as corrected:
                        tensor = self.augmentation(corrected)
                else:
                    tensor = torch.from_numpy(preprocess_image(image))
            return tensor, row['label']
    # Tests are not loaded by benchmark; constructing loaders itself reads no images.
    generator = torch.Generator().manual_seed(seed)
    return {role: torch.utils.data.DataLoader(Dataset([r for r in rows if r['split'] == role], role == 'train'),
              batch_size=batch_size, shuffle=role == 'train', num_workers=workers,
              generator=generator if role == 'train' else None, pin_memory=torch.cuda.is_available())
            for role in ('train', 'val', 'test')}


def evaluate_model(model, loader, device):
    import torch
    labels, scores = [], []
    model.eval()
    with torch.inference_mode():
        for images, target in loader:
            logits = model(images.to(device))
            if logits.ndim != 2 or logits.shape[1] != 2 or not torch.isfinite(logits).all():
                raise ValueError('Non-finite or invalid model output')
            scores.extend(torch.softmax(logits, dim=1)[:, 1].cpu().tolist())
            labels.extend(target.tolist())
    _binary_arrays(labels, scores)
    return labels, scores


def train_candidate(rows, architecture, seed, run_dir, *, head_epochs=3, fine_epochs=12,
                    patience=4, batch_size=32, workers=2):
    import torch
    seed_training(seed)
    run_dir = Path(run_dir)
    run_dir.mkdir(parents=True, exist_ok=False)  # Never overwrite old experiments.
    device = torch.device('cuda' if torch.cuda.is_available() else 'cpu')
    model, head, weights = build_model(architecture)
    model.to(device)
    loaders = make_loaders(rows, seed, batch_size, workers)
    head_ids = {id(parameter) for parameter in head.parameters()}
    backbone = [parameter for parameter in model.parameters() if id(parameter) not in head_ids]
    loss_fn = torch.nn.CrossEntropyLoss()
    best, history, best_state = None, [], None
    for stage, epochs in (('head', head_epochs), ('fine', fine_epochs)):
        if stage == 'fine' and best_state is not None:
            model.load_state_dict(best_state)  # Fine-tune from the best policy-aware head checkpoint.
        for parameter in backbone: parameter.requires_grad = stage == 'fine'
        optimizer = (torch.optim.AdamW(head.parameters(), lr=.001, weight_decay=.0001) if stage == 'head'
                     else torch.optim.AdamW([{'params': backbone, 'lr': .00001},
                                             {'params': head.parameters(), 'lr': .0001}], weight_decay=.0001))
        scheduler = torch.optim.lr_scheduler.ReduceLROnPlateau(optimizer, mode='min', factor=.5, patience=1)
        stale = 0
        for epoch in range(1, epochs+1):
            if stage == 'head':
                model.eval()  # Frozen backbone BN stable, but the head's dropout remains TRAIN.
                head.train()
            else:
                model.train()
                for module in model.modules():
                    if isinstance(module, torch.nn.modules.batchnorm._BatchNorm): module.eval()
            running_loss, count = 0.0, 0
            for images, target in loaders['train']:
                images, target = images.to(device), target.to(device)
                optimizer.zero_grad(set_to_none=True)
                loss = loss_fn(model(images), target)
                if not torch.isfinite(loss): raise ValueError('Non-finite training loss')
                loss.backward()
                optimizer.step()
                running_loss += loss.item()*len(target)
                count += len(target)
            labels, scores = evaluate_model(model, loaders['val'], device)
            candidate = select_threshold(labels, scores, PROTOCOL['minimum_recall'])
            candidate.update(stage=stage, epoch=epoch, seed=seed, architecture=architecture)
            history.append({'stage': stage, 'epoch': epoch, 'train_loss': running_loss/count,
                            'threshold': candidate['threshold'], **candidate['metrics']})
            improved = best is None or selection_key(candidate) > selection_key(best)
            if improved:
                best, stale = candidate, 0
                best_state = {name: tensor.detach().cpu().clone() for name, tensor in model.state_dict().items()}
                torch.save({'state_dict': best_state, 'architecture': architecture, 'weights': weights,
                            'selection': best, 'protocol_hash': digest_json(PROTOCOL)}, run_dir/'best.pth')
                write_csv(run_dir/'validation_predictions.csv',
                    [{'image_id': row['image_id'], 'group_id': row['group_id'], 'label': label, 'p_lsd': score}
                     for row, label, score in zip(loaders['val'].dataset.items, labels, scores)])
            else:
                stale += 1
            scheduler.step(1-candidate['metrics']['f1_macro'])
            write_csv(run_dir/'history.csv', history)
            print(architecture, seed, stage, epoch, round(candidate['metrics']['f1_macro'], 4),
                  'recall', round(candidate['metrics']['recall_lsd'], 4), 'threshold', candidate['threshold'])
            if stage == 'fine' and stale >= patience: break
    if best_state is None: raise ValueError('No usable checkpoint')
    model.load_state_dict(best_state)
    model.eval()
    result = {**best, 'weights': weights, 'parameters': sum(p.numel() for p in model.parameters()),
              'manifest_hash': manifest_digest(rows), 'protocol_hash': digest_json(PROTOCOL)}
    write_json(run_dir/'selection.json', result)
    return model, result


def aggregate_benchmark(results):
    report = []
    for architecture in dict.fromkeys(result['architecture'] for result in results):
        runs = [result for result in results if result['architecture'] == architecture]
        f1 = [run['metrics']['f1_macro'] for run in runs]
        report.append({'architecture': architecture, 'runs': len(runs), 'f1_mean': float(np.mean(f1)),
                       'f1_std': float(np.std(f1, ddof=1)) if len(f1)>1 else 0.0,
                       'recall_mean': float(np.mean([run['metrics']['recall_lsd'] for run in runs])),
                       'specificity_mean': float(np.mean([run['metrics']['specificity'] for run in runs])),
                       'all_recall_targets_met': all(run['target_met'] for run in runs),
                       'parameters': runs[0]['parameters']})
    return sorted(report, key=lambda row: (-row['all_recall_targets_met'], -row['f1_mean'],
                                         -row['recall_mean'], row['f1_std'], row['parameters']))


def run_benchmark(rows, lock, output, seeds=(100, 101, 102), workers=2):
    import torch
    output = Path(output)
    output.mkdir(parents=True, exist_ok=False)
    screening = []
    for architecture in ARCHITECTURES:
        for seed in seeds:
            model, result = train_candidate(rows, architecture, seed, output/f'screen-{architecture}-{seed}',
                                            head_epochs=2, fine_epochs=3, workers=workers)
            screening.append(result)
            write_json(output/'screening_runs.json', screening)
            del model
            if torch.cuda.is_available(): torch.cuda.empty_cache()
    shortlist = [row['architecture'] for row in aggregate_benchmark(screening)[:2]]
    confirmation = []
    for architecture in shortlist:
        for seed in seeds:
            model, result = train_candidate(rows, architecture, seed, output/f'confirm-{architecture}-{seed}',
                                            workers=workers)
            confirmation.append(result)
            write_json(output/'confirmation_runs.json', confirmation)
            del model
            if torch.cuda.is_available(): torch.cuda.empty_cache()
    report = aggregate_benchmark(confirmation)
    write_csv(output/'comparison.csv', report)
    winner = {'architecture': report[0]['architecture'], 'status': 'development candidate, not deployment approval',
              'manifest_hash': lock['manifest_hash'], 'protocol_hash': lock['protocol_hash'],
              'report': report, 'seeds': list(seeds), 'test_used_for_selection': False,
              'warning': 'Repeated seeds on one split measure optimization variance, not source generalization'}
    write_json(output/'winner.json', winner)
    return winner


def cpu_latency(model, repetitions=30):
    import copy
    import time
    import torch
    previous_threads = torch.get_num_threads()
    torch.set_num_threads(1)
    try:
        cpu_model = copy.deepcopy(model).cpu().eval()
        tensor = torch.zeros(1, 3, 224, 224)
        timings = []
        with torch.inference_mode():
            for index in range(repetitions+5):
                start = time.perf_counter()
                cpu_model(tensor)
                elapsed = (time.perf_counter()-start)*1000
                if index >= 5: timings.append(elapsed)
        return {'median_ms': float(np.median(timings)), 'p95_ms': float(np.quantile(timings, .95)),
                'threads': 1, 'batch_size': 1, 'processor': platform.processor(),
                'note': 'Torch CPU forward only, not Docker/API end-to-end latency'}
    finally:
        torch.set_num_threads(previous_threads)


def evaluate_fixed_checkpoint(model, rows, selected, output):
    """Fixed threshold; do not use this report to alter architecture/threshold/checkpoint."""
    import torch
    loaders = make_loaders(rows, selected['seed'], workers=0)
    items = loaders['test'].dataset.items
    labels, scores = evaluate_model(model, loaders['test'], next(model.parameters()).device)
    threshold = selected['threshold']
    report = {'metrics': binary_metrics(labels, scores, threshold),
              'ranking': ranking_metrics(labels, scores),
              'uncertainty': grouped_intervals(labels, scores, [row['group_id'] for row in items], threshold),
              'threshold': threshold, 'threshold_tuned_on_test': False,
              'interpretation': 'HEALTHY means not classified as LSD, not proof of clinical health'}
    predictions = [{**row, 'p_lsd': score, 'predicted_label': int(score >= threshold),
                    'error': int(score >= threshold) != label} for row, label, score in zip(items, labels, scores)]
    write_csv(Path(output)/'test_predictions.csv', predictions)
    write_json(Path(output)/'test_report.json', report)
    return report


def export_candidate(model, selected, rows, lock, output, model_version, evaluation=None):
    """Export raw logits, check real image bytes against Torch+ORT, remain a candidate."""
    import importlib.metadata
    import io
    import time
    import torch
    import onnx
    import onnxruntime as ort
    from torchvision import transforms as T
    output = Path(output)
    if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9._-]{0,63}', model_version):
        raise ValueError('Unsafe model version')
    # Do not use Path.with_suffix on a version such as 1.1.0: dots are part of the stem.
    onnx_path = output/f'smartcattle_skin_{model_version}.onnx'
    metadata_path = output/f'smartcattle_skin_{model_version}.json'
    if onnx_path.exists() or metadata_path.exists():
        raise ValueError('Export exists; use a new version/run directory')
    model = model.cpu().eval()
    reference_transform = T.Compose([T.Resize(256, interpolation=T.InterpolationMode.BILINEAR),
                                     T.CenterCrop(224), T.ToTensor(), T.Normalize(MEAN, STD)])
    torch.onnx.export(model, torch.zeros(1, 3, 224, 224), str(onnx_path),
                      input_names=['images'], output_names=['logits'], opset_version=17,
                      dynamic_axes={'images': {0: 'batch'}, 'logits': {0: 'batch'}}, dynamo=False)
    onnx.checker.check_model(str(onnx_path))
    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    session = ort.InferenceSession(str(onnx_path), options, providers=['CPUExecutionProvider'])
    fixtures = []
    # Synthetic fixtures exercise spatial detail, odd dimensions, JPEG/PNG and EXIF orientation.
    for size in ((320, 499), (499, 320), (301, 400), (400, 301), (224, 224)):
        x, y = np.meshgrid(np.arange(size[0]), np.arange(size[1]))
        pixels = np.stack((x % 256, y % 256, (x+y) % 256), axis=-1).astype('uint8')
        for image_format in ('JPEG', 'PNG'):
            image = Image.fromarray(pixels)
            buffer = io.BytesIO()
            exif = image.getexif()
            exif[274] = 6
            image.save(buffer, format=image_format, exif=exif)
            image.close()
            fixtures.append((f'synthetic-{size}-{image_format}', buffer.getvalue()))
    fixtures.extend((row['image_id'], Path(row['path']).read_bytes())
                    for row in rows if row['split'] == 'val')
    parity = []
    for fixture_id, content in fixtures:
        with Image.open(io.BytesIO(content)) as image:
            corrected = ImageOps.exif_transpose(image).convert('RGB')
            reference = reference_transform(corrected)[None]
            corrected.close()
            tensor = preprocess_image(image)[None]
        np.testing.assert_allclose(tensor, reference.numpy(), atol=1e-6, rtol=0)
        with torch.inference_mode():
            expected = model(reference).numpy()
        actual = session.run(['logits'], {'images': tensor})[0]
        if actual.shape != (1, 2) or not np.isfinite(actual).all():
            raise ValueError('Invalid ONNX output')
        np.testing.assert_allclose(actual, expected, atol=1e-3, rtol=1e-4)
        torch_probability = float(torch.softmax(torch.from_numpy(expected), dim=1)[0, 1])
        probabilities = np.exp(actual.astype('float64')-np.max(actual, axis=1, keepdims=True))
        onnx_probability = float(probabilities[0, 1]/probabilities.sum())
        if (torch_probability >= selected['threshold']) != (onnx_probability >= selected['threshold']):
            raise ValueError('ONNX changes classification at fixed threshold')
        parity.append({'fixture': fixture_id, 'max_logit_error': float(np.max(abs(actual-expected)))})
    timings = []
    for index in range(35):
        start = time.perf_counter()
        session.run(['logits'], {'images': tensor})
        if index >= 5: timings.append((time.perf_counter()-start)*1000)
    versions = {'python': platform.python_version()}
    for package in ('torch', 'torchvision', 'numpy', 'Pillow', 'onnx', 'onnxruntime', 'scikit-learn', 'ImageHash'):
        versions[package] = importlib.metadata.version(package)
    metadata = {'model_version': model_version, 'architecture': selected['architecture'],
        'task': 'binary_skin_disease_classification', 'classes': ['healthy', 'lumpy'],
        'class_to_idx': {'healthy': 0, 'lumpy': 1}, 'idx_to_label': {'0': 'HEALTHY', '1': 'LSD'},
        'input': {'channels': 3, 'size': 224, 'resize': 256, 'crop': 224, 'mean': MEAN, 'std': STD,
                  'interpolation': 'PIL_BILINEAR', 'exif_transpose': True},
        'decision': {'positive_class': 'LSD', 'positive_class_index': 1,
                     'lsd_probability_threshold': selected['threshold'], 'threshold_selected_on': 'validation',
                     'minimum_recall_target': PROTOCOL['minimum_recall'],
                     'validation_target_met': selected['target_met'],
                     'confidence_note': 'Uncalibrated softmax. Not a clinical probability or OOD detector.'},
        'release_status': 'CANDIDATE_NOT_APPROVED_FOR_DEPLOYMENT',
        'provenance': {'dataset_lock': lock, 'protocol': PROTOCOL, 'weights': selected['weights'],
                       'framework': versions, 'onnx_sha256': file_digest(onnx_path)},
        'selection': selected, 'evaluation': evaluation,
        'label_semantics': {'HEALTHY': 'Not classified as LSD; other diseases/invalid inputs remain possible.',
                            'LSD': 'Image features match the training LSD class.'},
        'warning': 'Preliminary screening only. Veterinary review and independent real-world validation required.'}
    torch.save({'architecture': selected['architecture'], 'model_state_dict': model.state_dict(),
                'metadata': metadata}, output/f'smartcattle_skin_{model_version}.pth')
    write_json(metadata_path, metadata)
    write_csv(output/'export_parity.csv', parity)
    write_json(output/'latency_onnx_cpu.json', {'threads': 1, 'batch_size': 1,
               'median_ms': float(np.median(timings)), 'p95_ms': float(np.quantile(timings, .95)),
               'processor': platform.processor(), 'framework': versions,
               'scope': 'ORT CPU forward only; does not prove API or deployed container latency'})
    return metadata
