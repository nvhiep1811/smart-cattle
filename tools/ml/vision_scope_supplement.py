"""Offline V4 allocation/portable configuration, never approval or training.

Caller must verify the operator-approved proposal hash and local image evidence.
Old rows remain untouched; known scored components cannot enter validation/test.
"""
import copy
import re

from cattle_pipeline import group_images


def allocate_supplement(base, proposals, scored_sources, *, seeds=(42, 43)):
    import numpy as np
    from sklearn.model_selection import GroupShuffleSplit

    new = sorted((dict(row) for row in proposals), key=lambda row: row['image_id'])
    if not new or any(r.get('proposed_scope_label') not in {'IN_SCOPE', 'OUT_OF_SCOPE'}
                      or r.get('source_disease_split') != 'NONE' for r in new):
        raise ValueError('Supplement requires resolved external scope proposals without disease-test lineage')
    all_rows = [dict(r) for r in base] + new
    if (len({r['image_id'] for r in all_rows}) != len(all_rows)
            or len({r['sha256'] for r in all_rows}) != len(all_rows)):
        raise ValueError('Supplement ID/byte overlap')
    pairs, seen = [], {}
    for index, row in enumerate(all_rows):
        # Existing manual groups and reviewed new components are authoritative links.
        token = ('base', row['group_id']) if index < len(base) else ('new', row['proposed_component'])
        first = seen.setdefault(token, row['image_id'])
        pairs.append((first, row['image_id']))
        for other in all_rows[:index]:
            if (int(row['phash'], 16) ^ int(other['phash'], 16)).bit_count() <= 4:
                pairs.append((row['image_id'], other['image_id']))
    grouped = group_images(all_rows, pairs)
    base_groups = {r['group_id'] for r in grouped[:len(base)]}
    new = grouped[len(base):]
    if any(r['group_id'] in base_groups for r in new):
        raise ValueError('Supplement source/component overlap with immutable base; adjudicate separately')
    forced = {r['group_id'] for r in new if r['source_group'] in scored_sources
              or r.get('v3_previously_scored') == 'YES'
              or r.get('split_constraint') == 'TRAIN_ONLY_SCORED_SOURCE_GROUP'}
    eligible = [r for r in new if r['group_id'] not in forced]
    if not eligible:
        assignments = {}
    else:
        labels = np.array([int(r['proposed_scope_label'] == 'IN_SCOPE') for r in eligible])
        groups = np.array([r['group_id'] for r in eligible])
        if len(set(groups)) < 2 or set(labels) != {0, 1}:
            raise ValueError('Insufficient independent eligible groups for both train/val labels')
        options = []
        for seed in seeds:
            splitter = GroupShuffleSplit(n_splits=300, test_size=.2, random_state=seed)
            for left, right in splitter.split(np.zeros(len(eligible)), labels, groups):
                if set(labels[left]) == {0, 1} and set(labels[right]) == {0, 1}:
                    error = abs(len(right) / len(eligible) - .2) + abs(labels[right].mean() - labels.mean())
                    options.append((error, left, right))
        if not options:
            raise ValueError('No label/size-only group allocation is feasible')
        _, left, right = min(options, key=lambda option: option[0])
        assignments = {eligible[i]['image_id']: split
                       for split, indices in (('train', left), ('val', right)) for i in indices}
    return [dict(r) for r in base] + [dict(r,
        split='train' if r['group_id'] in forced else assignments[r['image_id']], fresh_unseen='NO',
        split_constraint='TRAIN_ONLY_SCORED_SOURCE_GROUP' if r['group_id'] in forced
                         else 'GROUP_TRAIN_OR_VAL_NO_NEW_TEST') for r in new]


def build_v4_notebook(template, manifest_sha256):
    if not re.fullmatch('[0-9a-f]{64}', manifest_sha256):
        raise ValueError('V4 requires final manifest SHA256')
    notebook = copy.deepcopy(template)
    configurations = {
        'TRAINING_APPROVAL_REFERENCE': "'operator-private-development-v4-20261006'",
        'EXPECTED_MANIFEST_SHA256': repr(manifest_sha256),
        'MODEL_VERSION': "'scope-gate-v4-supplement-bn-frozen'",
    }
    for cell in notebook['cells']:
        tags = cell.get('metadata', {}).get('tags', [])
        if tags == ['configuration']:
            for name, value in configurations.items():
                matches = [i for i, line in enumerate(cell['source']) if line.startswith(name + ' = ')]
                if len(matches) != 1:
                    raise ValueError('Notebook configuration boundary changed')
                cell['source'][matches[0]] = f'{name} = {value}\n'
        if tags == ['training-dependencies']:
            # Rebuild the version-specific boundary; replacing V3 text silently
            # retained the V5 approval path when the shared template advanced.
            guard = """if not isinstance(TRAINING_APPROVAL_REFERENCE, str) or not TRAINING_APPROVAL_REFERENCE.strip():
    raise ValueError('Record explicit V4 training approval before loading Torch')
approval_path = BUNDLE / 'evidence' / 'training-run-approval-v4.json'
if not approval_path.is_file():
    raise ValueError('Missing V4 training approval; historical approvals are not sufficient')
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
            cell['source'] = guard.splitlines(keepends=True)
        if cell['cell_type'] == 'code':
            cell['execution_count'], cell['outputs'] = None, []
            compile(''.join(cell['source']), 'portable-v4-cell', 'exec')
    notebook['cells'][0]['source'] = [
        '# SmartCattle — scope gate V4: bổ sung dữ liệu, giữ pipeline V3\n',
        '\n',
        '661 ảnh: giữ nguyên 537 hàng/split V3 và bổ sung 124 ảnh đã duyệt. '
        'Ảnh/nguồn đã được V3 score chỉ vào train; không thêm test/holdout.\n',
        'MobileNetV3-Small từ ImageNet pretrained, seed 42, head 2 + fine-tune 8 epoch, '
        'BatchNorm running statistics frozen. Không warm-start V3, không thay model bệnh.\n',
        'Preflight không train. Quyền upload Colab private/download pretrained phải được duyệt '
        'riêng theo manifest V4, không tự sửa cờ approval. Notebook không tự cài/upload.\n',
        'Chọn checkpoint/ngưỡng bằng validation; test cũ chỉ đối chiếu development lịch sử. '
        'Không phải final model approval, không bật ENFORCE.\n',
    ]
    return notebook
