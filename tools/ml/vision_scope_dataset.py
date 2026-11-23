"""Review-only inventory and strict, read-only scope-manifest validation.

Disease labels never determine scope. Human approval fields are declarations,
not proof of reviewer identity, licensing or independently collected data.
"""
import argparse
import csv
import hashlib
import json
from pathlib import Path, PurePosixPath
import re

from cattle_pipeline import group_images, read_csv

REQUIRED = ('image_id', 'relative_path', 'sha256', 'source_group', 'group_id',
            'phash', 'source', 'license', 'reviewer', 'reason', 'subtype',
            'scope_label', 'split', 'origin_partition', 'source_disease_split',
            'approval_reference', 'fresh_unseen')


def review_candidates(rows, partition, disease_rows=()):
    """Copy immutable lineage into an unlabelled inventory, never a training set."""
    if partition not in {'SCREENED_POOL', 'QUARANTINE', 'EXCLUDE', 'EXTERNAL'}:
        raise ValueError('Unknown source partition')
    disease = {row['image_id']: row for row in disease_rows}
    if len(disease) != len(disease_rows):
        raise ValueError('Duplicate disease lineage ID')
    candidates = []
    for row in rows:
        original = disease.get(row['image_id'])
        if original and original['sha256'] != row['sha256']:
            raise ValueError('Disease lineage bytes do not match curation inventory')
        lineage = ({key: original[key] for key in ('phash', 'group_id') if key in original}
                   if original else {})
        original_split = (original.get('split') if original else row.get('split'))
        original_split = original_split or ('NONE' if partition == 'EXTERNAL' else 'UNKNOWN')
        candidates.append({**row, **lineage, 'scope_label': 'UNRESOLVED', 'split': 'review',
             'origin_partition': partition, 'source_disease_split': original_split,
             'subtype': '', 'source': row.get('source', ''), 'license': row.get('license', ''),
             'reviewer': '', 'reason': '', 'approval_reference': '',
             'reuse_approval_reference': '', 'fresh_unseen': 'NO'})
    return candidates


def validate_manifest(rows, root):
    """Return validated copies with local paths; do not modify rows/files/partitions."""
    if not rows:
        raise ValueError('Empty scope manifest')
    root = Path(root).resolve(strict=True)
    checked, ids, hashes, manual_groups = [], set(), set(), {}
    for source in rows:
        row = dict(source)
        if any(not isinstance(row.get(key), str) or not row[key].strip() for key in REQUIRED):
            raise ValueError('Missing scope label, lineage or human review evidence')
        if any(row[key] != row[key].strip() for key in REQUIRED):
            raise ValueError('Scope evidence must not contain surrounding whitespace')
        label, split = row['scope_label'], row['split']
        if label not in {'IN_SCOPE', 'OUT_OF_SCOPE', 'UNRESOLVED'}:
            raise ValueError('Unknown scope label')
        if split not in {'train', 'val', 'test', 'holdout', 'review'}:
            raise ValueError('Unknown scope split')
        if (label == 'UNRESOLVED') != (split == 'review'):
            raise ValueError('Unresolved images are review-only')
        if row['origin_partition'] not in {'SCREENED_POOL', 'QUARANTINE', 'EXCLUDE', 'EXTERNAL'}:
            raise ValueError('Unknown origin partition')
        if row['source_disease_split'] not in {'train', 'val', 'test', 'NONE'}:
            raise ValueError('Unknown source disease split')
        if row['fresh_unseen'] not in {'YES', 'NO'}:
            raise ValueError('Fresh holdout evidence is required')
        if label != 'UNRESOLVED' and row['origin_partition'] in {'QUARANTINE', 'EXCLUDE'}:
            if not str(row.get('reuse_approval_reference', '')).strip():
                raise ValueError('Quarantine/excluded reuse requires explicit scope-only approval')
        if split == 'train' and row['source_disease_split'] == 'test':
            raise ValueError('Disease test images cannot enter scope training')
        if split == 'holdout' and (row['origin_partition'] != 'EXTERNAL'
                                  or row['source_disease_split'] != 'NONE'
                                  or row['fresh_unseen'] != 'YES'):
            raise ValueError('Release holdout must be explicitly fresh and external')
        relative = PurePosixPath(row['relative_path'])
        if (relative.is_absolute() or '..' in relative.parts or ':' in row['relative_path']
                or '\\' in row['relative_path']):
            raise ValueError('Scope image path must remain within the dataset root')
        path = (root / relative).resolve(strict=True)
        if not path.is_relative_to(root) or not path.is_file():
            raise ValueError('Scope image path escapes dataset root')
        if not re.fullmatch(r'[0-9a-f]{64}', row['sha256']):
            raise ValueError('Invalid SHA256')
        if not re.fullmatch(r'[0-9a-f]{16}', row['phash']):
            raise ValueError('Audited 64-bit pHash evidence is required')
        if hashlib.sha256(path.read_bytes()).hexdigest() != row['sha256']:
            raise ValueError('Image bytes differ from approved scope manifest')
        if row['image_id'] in ids or row['sha256'] in hashes:
            raise ValueError('Duplicate scope image ID or exact image bytes')
        ids.add(row['image_id'])
        hashes.add(row['sha256'])
        previous = manual_groups.setdefault(row['group_id'], split)
        if previous != split:
            raise ValueError('Manual group crosses scope splits')
        row['absolute_path'] = str(path)
        checked.append(row)

    pairs, group_first = [], {}
    for index, row in enumerate(checked):
        for referenced in filter(None, str(row.get('near_duplicate_ids', '')).split(';')):
            if referenced not in ids:
                raise ValueError('Near-duplicate evidence references an unknown image ID')
            pairs.append((row['image_id'], referenced))
        first = group_first.setdefault(row['group_id'], row['image_id'])
        pairs.append((first, row['image_id']))
        for candidate in checked[:index]:
            if (int(row['phash'], 16) ^ int(candidate['phash'], 16)).bit_count() <= 4:
                pairs.append((row['image_id'], candidate['image_id']))
    # Existing helper joins source/farm/cow/capture/duplicate evidence transitively.
    grouped = group_images(checked, pairs)
    partitions = {}
    for row in grouped:
        previous = partitions.setdefault(row['group_id'], row['split'])
        if previous != row['split']:
            raise ValueError('Source, animal, farm or duplicate evidence crosses splits')
    return [row for row in grouped if row['scope_label'] != 'UNRESOLVED']


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    inventory = commands.add_parser('review')
    inventory.add_argument('--manifest', required=True, type=Path)
    inventory.add_argument('--partition', required=True, choices=('SCREENED_POOL', 'QUARANTINE', 'EXCLUDE', 'EXTERNAL'))
    inventory.add_argument('--output', required=True, type=Path)
    inventory.add_argument('--disease-manifest', type=Path)
    validation = commands.add_parser('validate')
    validation.add_argument('--manifest', required=True, type=Path)
    validation.add_argument('--root', required=True, type=Path)
    args = parser.parse_args()
    rows = read_csv(args.manifest)
    if args.command == 'review':
        candidates = review_candidates(rows, args.partition,
                                       read_csv(args.disease_manifest) if args.disease_manifest else ())
        if not candidates:
            raise ValueError('Empty inventory')
        fields = list(dict.fromkeys(key for row in candidates for key in row))
        # Exclusive create: an existing user review is never overwritten.
        with args.output.open('x', encoding='utf-8', newline='') as stream:
            writer = csv.DictWriter(stream, fields)
            writer.writeheader()
            writer.writerows(candidates)
        print(json.dumps({'status': 'REVIEW_ONLY', 'candidates': len(candidates)}))
    else:
        validated = validate_manifest(rows, args.root)
        print(json.dumps({'status': 'MANIFEST_VALIDATED_NOT_MODEL_ACCEPTED', 'images': len(validated),
                          'split_counts': {s: sum(r['split'] == s for r in validated)
                                           for s in ('train', 'val', 'test', 'holdout')}}))


if __name__ == '__main__':
    main()
