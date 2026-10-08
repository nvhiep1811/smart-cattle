"""Offline, permission-bound V5 packaging. Never downloads or trains a model.

Explicitly adjudicates train-only source reuse; does not relax the V4 allocator.
All base row values and image bytes are preserved. No split is optimized here.
"""
import argparse
import copy
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
import shutil
import zipfile

from cattle_pipeline import file_digest, group_images, read_csv, write_csv, write_json
from vision_scope_dataset import validate_manifest

TRAINING_REFERENCE = 'operator-private-development-v5-20261007'
DATA_REFERENCE = 'evidence/operator-data-approval-v5.json'


def merge_locked_rows(base, proposals, policy, approval, hashes):
    for key in ('base_manifest_sha256', 'cohort_sha256', 'policy_sha256', 'lineage_audit_sha256'):
        if not re.fullmatch('[0-9a-f]{64}', hashes.get(key, '')) or approval.get(key) != hashes[key]:
            raise ValueError('Data approval does not bind to unchanged inputs: ' + key)
    if (not approval.get('approval_reference') or
            any(approval.get(key) is not True for key in
                ('label_approval', 'private_development_rights_approval', 'reuse_approval')) or
            policy.get('keep_base_splits') is not True or policy.get('model_scores_used') is not False):
        raise ValueError('Explicit local data approval and immutable, score-free allocation required')
    reused = set(policy['new_train_only_reuse_ids']) | set(policy['legacy_train_only_reuse_ids'])
    if set(approval.get('approved_reuse_ids', [])) != reused:
        raise ValueError('Train-only reuse approval differs from policy')
    proposals = [dict(r) for r in proposals]
    for row in proposals:
        if (not row.get('proposed_reviewer') and row.get('batch') == 'legacy-adjudication'
                and row['image_id'] in policy['legacy_train_only_reuse_ids']
                and row['image_id'] in policy.get('legacy_original_details_viewed', [])):
            row['proposed_reviewer'] = approval.get('legacy_adjudication_reviewer', '')
    base_ids = {r['image_id'] for r in base}
    new_ids = {r['image_id'] for r in proposals}
    combined = [dict(r) for r in base] + [dict(r) for r in proposals]
    if (not proposals or not reused <= new_ids or base_ids & new_ids or
            len({r['image_id'] for r in combined}) != len(combined) or
            len({r['sha256'] for r in combined}) != len(combined)):
        raise ValueError('Empty/duplicate cohort or ID/byte overlap')
    for row in proposals:
        if (row.get('proposed_scope_label') not in {'IN_SCOPE', 'OUT_OF_SCOPE'} or
                not all(row.get(k, '').strip() for k in ('proposed_subtype', 'proposed_reason',
                                                       'proposed_reviewer', 'conservative_component')) or
                row.get('split_proposal') not in {'train', 'val'} or
                row.get('origin_partition') != 'EXTERNAL' or row.get('source_disease_split') != 'NONE' or
                row.get('component_kaggle_ids') or
                row.get('privacy_proposal') != 'NO_IDENTIFIABLE_PERSON_OBSERVED_ON_VIEWED_IMAGE' or
                not re.fullmatch(r'https://creativecommons\.org/licenses/by(?:-sa)?/[1-4]\.0/',
                                 row.get('license', ''))):
            raise ValueError('Unresolved/unsupported label, rights, privacy or lineage')
        old_splits = set(filter(None, row.get('component_v4_splits', '').split(';')))
        if old_splits and (old_splits != {'train'} or row['image_id'] not in reused):
            raise ValueError('Only explicitly approved V4 train components may be reused')
        if row['image_id'] in reused and (old_splits != {'train'} or row['split_proposal'] != 'train'):
            raise ValueError('Reuse must retain its V4 train lineage and allocation')
    # Combine recorded review links with actual source/byte/pHash links. A single
    # unexpected transitive connection must fail, not silently reallocate a row.
    pairs, seen = [], {}
    for index, row in enumerate(combined):
        token = ('base', row['group_id']) if index < len(base) else ('new', row['conservative_component'])
        pairs.append((seen.setdefault(token, row['image_id']), row['image_id']))
        if index >= len(base):
            pairs.extend((row['image_id'], old) for old in
                         row.get('component_known_image_ids', '').split(';') if old in base_ids)
        for other in combined[:index]:
            if (int(row['phash'], 16) ^ int(other['phash'], 16)).bit_count() <= 4:
                pairs.append((row['image_id'], other['image_id']))
    grouped = group_images(combined, pairs)
    components = {}
    for index, row in enumerate(grouped):
        components.setdefault(row['group_id'], []).append(index)
    result = [dict(r) for r in base]
    assigned = {}
    for group, indices in components.items():
        old = [base[i] for i in indices if i < len(base)]
        new = [proposals[i - len(base)] for i in indices if i >= len(base)]
        splits = {r['split'] for r in old} | {r['split_proposal'] for r in new}
        if len(splits) != 1:
            raise ValueError('Connected component crosses locked splits')
        if old and new and (splits != {'train'} or any(r['image_id'] not in reused for r in new)):
            raise ValueError('Unexpected base overlap without train-only reuse approval')
        if new and any(r['image_id'] in reused for r in new) and not old:
            raise ValueError('Approved reuse has no supporting base component')
        chosen = min(r['group_id'] for r in old) if old else 'v5::' + group
        for row in new:
            assigned[row['image_id']] = chosen
    for proposal in proposals:
        image_id = proposal['image_id']
        # A flat, ID-derived path avoids both basename collisions and path traversal.
        if not re.fullmatch(r'commons-[0-9]+|new(?:-[0-9]+)?', image_id):
            raise ValueError('Unexpected V5 image ID')
        extension = PurePosixPath(proposal['relative_path']).suffix.lower()
        if extension not in {'.jpg', '.jpeg', '.png', '.webp'}:
            raise ValueError('Unsupported image extension')
        result.append(dict(
            image_id=image_id, relative_path=image_id + extension,
            sha256=proposal['sha256'], phash=proposal['phash'],
            source_group=proposal['source_group'], group_id=assigned[image_id],
            source=proposal['source'], license=proposal['license'],
            reviewer=proposal['proposed_reviewer'] + '; operator accepted local cohort 2026-10-07',
            reason=proposal['proposed_reason'], subtype=proposal['proposed_subtype'],
            scope_label=proposal['proposed_scope_label'], split=proposal['split_proposal'],
            origin_partition='EXTERNAL', source_disease_split='NONE',
            approval_reference=DATA_REFERENCE,
            reuse_approval_reference=DATA_REFERENCE if image_id in reused else '',
            fresh_unseen='NO', usage_scope='PRIVATE_THESIS_DEVELOPMENT_ONLY',
            privacy_status='NO_IDENTIFIABLE_PERSON_OBSERVED',
            privacy_review_reference='evidence/cohort-proposal-v5.csv',
            scope_not_disease='YES', clinical_region_verified='NO', clinical_label_verified='NO',
            training_run_authorized='NO', holdout_eligible='NO',
            original_relative_path=proposal['relative_path'],
            visual_basis=proposal.get('visual_basis', ''),
            attribution_reference='evidence/attribution-v5-additions.csv',
            split_constraint='TRAIN_ONLY_APPROVED_REFERENCE_REUSE' if image_id in reused
                             else 'LOCKED_GROUP_TRAIN_OR_VAL_NO_NEW_TEST'))
    return result


def build_v5_notebook(template, manifest_sha256):
    if not re.fullmatch('[0-9a-f]{64}', manifest_sha256):
        raise ValueError('V5 requires the locked manifest SHA256')
    notebook = copy.deepcopy(template)
    tagged = {}
    for tag in ('configuration', 'preflight', 'training-dependencies'):
        matches = [c for c in notebook['cells'] if c.get('metadata', {}).get('tags') == [tag]]
        if len(matches) != 1:
            raise ValueError('Notebook boundary changed: ' + tag)
        tagged[tag] = matches[0]
    config = tagged['configuration']
    for name, value in dict(TRAINING_APPROVAL_REFERENCE=TRAINING_REFERENCE,
                            EXPECTED_MANIFEST_SHA256=manifest_sha256,
                            MODEL_VERSION='scope-gate-v5-supplement-bn-frozen').items():
        matches = [i for i, line in enumerate(config['source']) if line.startswith(name + ' = ')]
        if len(matches) != 1:
            raise ValueError('Notebook configuration changed: ' + name)
        config['source'][matches[0]] = f'{name} = {value!r}\n'
    # Version-specific, executed before Torch import, dependency probing, run
    # creation or pretrained loading. No old approval file is consulted.
    guard = """if not isinstance(TRAINING_APPROVAL_REFERENCE, str) or not TRAINING_APPROVAL_REFERENCE.strip():
    raise ValueError('Record explicit V5 training approval before loading Torch')
approval_path = BUNDLE / 'evidence' / 'training-run-approval-v5.json'
if not approval_path.is_file():
    raise ValueError('Missing V5 training approval; historical approvals are not sufficient')
approval = json.loads(approval_path.read_text(encoding='utf-8'))
actual_manifest_sha256 = hashlib.sha256(MANIFEST.read_bytes()).hexdigest()
if (not isinstance(approval, dict) or approval.get('approval_reference') != TRAINING_APPROVAL_REFERENCE
        or actual_manifest_sha256 != EXPECTED_MANIFEST_SHA256
        or approval.get('approved_manifest_sha256') != actual_manifest_sha256
        or approval.get('training_authorized') is not True
        or approval.get('colab_private_upload_authorized') is not True
        or (ALLOW_PRETRAINED_DOWNLOAD and approval.get('pretrained_download_authorized') is not True)):
    raise ValueError('Training approval does not bind to this manifest/run/private-provider scope')
missing = [name for name in ('torch', 'torchvision', 'onnx', 'onnxruntime', 'numpy', 'PIL')
           if importlib.util.find_spec(name) is None]
if missing:
    raise ValueError('Prepare training dependencies first: ' + ', '.join(missing))
print('TRAINING_DEPENDENCIES_PRESENT; data approval is not final model approval')
"""
    tagged['training-dependencies']['source'] = guard.splitlines(keepends=True)
    notebook['cells'][0]['source'] = [
        '# SmartCattle — scope gate V5, private development only\n',
        '732 images: preserve V4 661; add 71 (59 train / 12 validation). '
        'Nine approved source-reuse images are train-only; no new test/holdout.\n',
        'Same MobileNetV3-Small/ImageNet restart, seed 42, batch 32, head 2 + fine 8, '
        'BN statistics frozen. Checkpoint and policy selected on validation only.\n',
        'V5 upload/pretrained/train permissions are separate and initially DENIED. '
        'Do not toggle approval flags yourself. Do not use historical V4 permissions.\n',
        'Historical test is development regression, not independent release acceptance. '
        'No disease-model replacement or ENFORCE approval.\n']
    for cell in notebook['cells']:
        if cell['cell_type'] == 'code':
            cell['outputs'], cell['execution_count'] = [], None
            compile(''.join(cell['source']), 'portable-v5-cell', 'exec')
    return notebook


def prepare_bundle(base_root, proposal_root, image_roots, approval_path, output):
    """Create a new root exclusively; inputs are read-only and no cleanup deletes."""
    base_root, proposal_root, output = map(Path, (base_root, proposal_root, output))
    archive = output.with_suffix('.zip')
    if output.exists() or archive.exists():
        raise ValueError('Output already exists; preserve it and choose a fresh task root')
    manifest = base_root / 'scope_manifest.csv'
    hashes = dict(base_manifest_sha256=file_digest(manifest),
                  cohort_sha256=file_digest(proposal_root / 'cohort-proposal.csv'),
                  policy_sha256=file_digest(proposal_root / 'cohort-proposal-policy.json'),
                  lineage_audit_sha256=file_digest(proposal_root / 'lineage-audit.csv'))
    approval = json.loads(Path(approval_path).read_text(encoding='utf-8'))
    policy = json.loads((proposal_root / 'cohort-proposal-policy.json').read_text(encoding='utf-8'))
    if any(policy.get(key) != hashes[key] for key in ('base_manifest_sha256', 'lineage_audit_sha256')):
        raise ValueError('Policy changed its base/lineage binding')
    base, proposals = read_csv(manifest), read_csv(proposal_root / 'cohort-proposal.csv')
    validate_manifest(base, base_root / 'images')
    rows = merge_locked_rows(base, proposals, policy, approval, hashes)
    paths = []
    for row in proposals:
        root = Path(image_roots[row['batch']]).resolve()
        relative = row['relative_path']
        if '\\' in relative or ':' in relative or '..' in PurePosixPath(relative).parts:
            raise ValueError('Unsafe source path')
        path = (root / relative).resolve()
        if not path.is_relative_to(root) or file_digest(path) != row['sha256']:
            raise ValueError('Source image changed or outside approved root')
        paths.append(path)
    template = json.loads((base_root / 'vision_input_scope_gate_training.ipynb').read_text(encoding='utf-8'))
    # Materialize only after all source files and approval bindings are verified.
    output.mkdir(parents=True, exist_ok=False)
    bundle = output / 'vision_scope_gate'
    shutil.copytree(base_root, bundle)
    for path, row in zip(paths, rows[len(base):]):
        destination = bundle / 'images' / row['relative_path']
        if destination.exists():
            raise ValueError('New image path collides with immutable base')
        shutil.copyfile(path, destination)
    write_csv(bundle / 'scope_manifest.csv', rows)
    locked = read_csv(bundle / 'scope_manifest.csv')
    if [{k: r[k] for k in base[0]} for r in locked[:len(base)]] != base:
        raise ValueError('Base manifest values changed')
    validate_manifest(locked, bundle / 'images')
    expected_paths = {r['relative_path'] for r in rows}
    actual_paths = {p.relative_to(bundle / 'images').as_posix() for p in (bundle / 'images').rglob('*') if p.is_file()}
    if actual_paths != expected_paths:
        raise ValueError('Bundle contains missing/unapproved image files')
    digest = file_digest(bundle / 'scope_manifest.csv')
    write_json(bundle / 'vision_input_scope_gate_training.ipynb', build_v5_notebook(template, digest))
    evidence = bundle / 'evidence'
    shutil.copyfile(approval_path, evidence / 'operator-data-approval-v5.json')
    for filename in ('cohort-proposal.csv', 'cohort-proposal-policy.json', 'lineage-audit.csv',
                     'lineage-receipt.json', 'cohort-proposal-receipt.json', 'verification-receipt.json'):
        shutil.copyfile(proposal_root / filename, evidence / (Path(filename).stem + '-v5' + Path(filename).suffix))
    # Full source attribution preserves author, publisher rendition, license and
    # derivative metadata. This is a declaration register, not rights certification.
    write_csv(evidence / 'attribution-v5-additions.csv', proposals)
    write_json(evidence / 'training-run-approval-v5.json', dict(
        status='V5_UPLOAD_PRETRAINED_TRAIN_PENDING', approval_reference=TRAINING_REFERENCE,
        approved_manifest_sha256=digest, colab_private_upload_authorized=False,
        pretrained_download_authorized=False, training_authorized=False,
        final_model_approved=False, enforce_authorized=False))
    write_json(evidence / 'split-lock-v5.json', dict(**hashes, manifest_sha256=digest,
        rows=len(rows), additions=len(proposals), immutable_base_rows=len(base),
        splits={s: sum(r['split'] == s for r in rows) for s in ('train', 'val', 'test', 'holdout')},
        approved_reuse_ids=approval['approved_reuse_ids'], model_scores_used=False,
        historical_test_only=True, new_holdout_rows=0))
    guide = ('V5 LOCAL DATA BUNDLE; upload/pretrained/train permissions are pending.\n'
             'Use this bundle notebook, not the historical V4 notebook.\n'
             f'Manifest SHA256: {digest}\n'
             '732 images: 543 train / 109 validation / 80 historical test.\n'
             'Historical V4 evidence/permissions retained for provenance only.\n'
             'No fresh holdout, clinical diagnosis certification, runtime promotion or ENFORCE.\n')
    (bundle / 'README.md').write_text(guide, encoding='utf-8')
    with zipfile.ZipFile(archive, 'x', compression=zipfile.ZIP_DEFLATED) as zipped:
        for path in sorted(bundle.rglob('*')):
            if path.is_file(): zipped.write(path, path.relative_to(output).as_posix())
    with zipfile.ZipFile(archive) as zipped:
        if zipped.testzip() is not None:
            raise ValueError('ZIP integrity verification failed')
    receipt = dict(status='LOCAL_DATA_LOCKED_TRAINING_PENDING', **hashes,
                   manifest_sha256=digest, archive_sha256=file_digest(archive),
                   archive_bytes=archive.stat().st_size, rows=len(rows),
                   base_preserved=True, images_verified=True, archive_crc_verified=True,
                   upload_executed=False, training_executed=False, enforce_authorized=False)
    write_json(output / 'packaging-receipt.json', receipt)
    return receipt


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base', required=True)
    parser.add_argument('--proposal', required=True)
    parser.add_argument('--image-roots', required=True, help='Local JSON batch-to-images-root map')
    parser.add_argument('--approval', required=True)
    parser.add_argument('--output', required=True)
    args = parser.parse_args()
    print(json.dumps(prepare_bundle(args.base, args.proposal,
        json.loads(Path(args.image_roots).read_text(encoding='utf-8')), args.approval, args.output), indent=2))
