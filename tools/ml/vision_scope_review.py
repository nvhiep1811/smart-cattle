"""Offline-only visual proposals. Never approves labels, rights, splits or freshness."""
import argparse
from collections import Counter
import csv
import html
import json
from pathlib import Path
import re

from PIL import Image, ImageOps

from cattle_pipeline import file_digest, group_images, read_csv, write_csv, write_json
from vision_scope_collect import contained_path

LABELS = {'IN_SCOPE', 'OUT_OF_SCOPE', 'UNRESOLVED'}


def validate_observations(rows, notes, name, digest):
    if notes.get('batch') != name or notes.get('inventory_sha256') != digest:
        raise ValueError('Observation snapshot does not match inventory')
    if not isinstance(notes.get('reviewer'), str) or not notes['reviewer'].strip():
        raise ValueError('Missing proposal reviewer')
    pages = notes.get('pages', [])
    expected = set(range((len(rows) + 19) // 20))
    if (any(type(p.get('page')) is not int for p in pages) or
            len(pages) != len(expected) or {p['page'] for p in pages} != expected):
        raise ValueError('Missing, duplicate or out-of-range contact pages')
    proposals = {}
    for page in pages:
        if page.get('viewed') is not True:
            raise ValueError('Unviewed page cannot supply a visual default')
        slots = range(min(20, len(rows) - page['page'] * 20))
        exceptions = page.get('exceptions', [])
        if (any(type(e.get('slot')) is not int or e['slot'] not in slots for e in exceptions)
                or len({e['slot'] for e in exceptions}) != len(exceptions)):
            raise ValueError('Invalid or duplicate exception slot')
        overrides = {e['slot']: e for e in exceptions}
        closeups = page.get('closeups', [])
        if (len(set(closeups)) != len(closeups) or
                any(type(s) is not int or s not in slots for s in closeups)):
            raise ValueError('Invalid closeup slot')
        detail_ids = page.get('detail_image_ids', [])
        page_ids = {rows[page['page'] * 20 + s]['image_id'] for s in slots}
        quality_slots = page.get('quality_review_slots', [])
        if (len(set(detail_ids)) != len(detail_ids) or not set(detail_ids).issubset(page_ids)
                or len(set(quality_slots)) != len(quality_slots)
                or any(type(s) is not int or s not in slots for s in quality_slots)):
            raise ValueError('Detail or quality evidence refers to a different page')
        for slot in slots:
            value = overrides.get(slot, dict(label=page.get('default_label'),
                subtype=page.get('default_subtype'), reason=page.get('default_reason')))
            if (not isinstance(value.get('label'), str) or value['label'] not in LABELS or
                    not isinstance(value.get('subtype'), str) or not value['subtype'].strip() or
                    not isinstance(value.get('reason'), str) or not value['reason'].strip()):
                raise ValueError('Invalid proposal label, subtype or reason')
            subtype = value['subtype']
            if slot in closeups:
                if value['label'] != 'IN_SCOPE':
                    raise ValueError('Closeup cannot override OUT or UNRESOLVED')
                subtype = 'CATTLE_SKIN_CLOSEUP'
            if subtype == 'CATTLE_SKIN_CLOSEUP' and value['label'] != 'IN_SCOPE':
                raise ValueError('Skin closeup requires IN proposal')
            proposals[page['page'] * 20 + slot] = dict(
                proposed_scope_label=value['label'], proposed_subtype=subtype,
                proposed_reason=value['reason'], proposed_reviewer=notes['reviewer'],
                proposal_status='UNAPPROVED',
                visual_basis=('CONTACT_SHEET_AND_ORIGINAL_DETAIL' if rows[page['page'] * 20 + slot]['image_id']
                              in detail_ids else 'CONTACT_SHEET_ONLY'),
                visual_quality_review='REQUIRED' if slot in quality_slots else 'NOT_FLAGGED',
                contact_page=page['page'], contact_slot=slot)
    return proposals


def review_source_snapshot(batches):
    paths = set()
    for batch in batches:
        root = Path(batch['root']).resolve()
        paths.add(Path(batch['observations']).resolve())
        paths.update(root.glob('*.json'))
        paths.update(root.glob('*.csv'))
        paths.update((root / 'contact-sheets').glob('*.jpg'))
    return {str(p): file_digest(p) for p in sorted(paths)}


def link_review_groups(rows):
    """Conservative links, never a proof of independent animals or farm origins."""
    links, seen = [], {}
    for row in rows:
        tokens = [('old_group', row['batch'], row.get('group_id', '')),
                  ('baseline', '', row['image_id']),
                  ('baseline_group', '', row.get('group_id', '')),
                  ('original_identity', '', row.get('original_url', '').split('?')[0])]
        for ref in row.get('known_overlap_ids', '').split(';'):
            tokens.append(('baseline', '', ref.strip()))
        # Existing collectors may also name the shared baseline component.
        for ref in row.get('reference_group_links', '').split(';'):
            kind, _, value = ref.partition(':')
            if kind in {'image', 'reference-group'}:
                tokens.append(('baseline' if kind == 'image' else 'baseline_group', '', value.strip()))
        for kind, namespace, value in tokens:
            if not value:
                continue
            token = (kind, namespace, value)
            if token in seen:
                links.append((seen[token], row['instance_id']))
            seen[token] = row['instance_id']
    hashes = [(r['instance_id'], int(r['phash'], 16)) for r in rows if r.get('phash')]
    for index, (image_id, digest) in enumerate(hashes):
        for other_id, other_digest in hashes[index + 1:]:
            if (digest ^ other_digest).bit_count() <= 4:
                links.append((image_id, other_id))
    temporary = [dict(r, image_id=r['instance_id']) for r in rows]
    groups = {r['image_id']: r['group_id'] for r in group_images(temporary, links)}
    return [dict(r, review_group_id=groups[r['instance_id']]) for r in rows]


def review_gallery(rows, photos, output):
    (output / 'thumbnails').mkdir()
    cards = []
    for index, (row, path) in enumerate(zip(rows, photos)):
        thumb = f'thumbnails/{index:04d}.jpg'
        with Image.open(path) as image:
            image = ImageOps.exif_transpose(image).convert('RGB')
            image.thumbnail((240, 190))
            image.save(output / thumb, quality=85)
        label = row['proposed_scope_label']
        detail = html.escape(json.dumps(row, ensure_ascii=False, indent=2))
        cards.append(f'<article data-label="{label}"><img loading="lazy" src="{thumb}" alt="Review candidate {index}">'
                     f'<h3>{html.escape(row["instance_id"])}</h3><p>{label} / '
                     f'{html.escape(row["proposed_subtype"])}</p><p>{html.escape(row["proposed_reason"])}</p>'
                     f'<details><summary>Provenance / pending review</summary><pre>{detail}</pre></details></article>')
    (output / 'index.html').write_text('''<!doctype html><html lang="vi"><meta charset="utf-8">
<title>SmartCattle — unapproved scope proposals</title><style>
body{font:16px system-ui;margin:24px;background:#f6f7f9;color:#18202c}main{display:grid;grid-template-columns:repeat(auto-fit,minmax(270px,1fr));gap:16px}
article{background:white;padding:12px;border:1px solid #b5b9c1;border-radius:8px;overflow-wrap:anywhere}img{max-width:100%}pre{white-space:pre-wrap;font-size:12px}button{padding:10px;margin:4px}
</style><h1>Đề xuất nhãn — CHƯA DUYỆT</h1><p>Không dùng để train/holdout. Quyền, riêng tư, lineage và freshness còn chờ kiểm chứng. Có ảnh y khoa nhạy cảm.</p>
<nav aria-label="Filter"><button onclick="filter('ALL')">Tất cả</button><button onclick="filter('IN_SCOPE')">IN</button><button onclick="filter('OUT_OF_SCOPE')">OUT</button><button onclick="filter('UNRESOLVED')">Chưa xác định</button></nav><main>
''' + '\n'.join(cards) + '''</main><script>function filter(label){document.querySelectorAll('article').forEach(a=>{a.hidden=label!=='ALL'&&a.dataset.label!==label;});}</script></html>''', encoding='utf-8')


def build_external_review(batches, output):
    output = Path(output).resolve()
    if output.exists():
        raise ValueError('Output exists; choose a new derived version')
    names = [b['name'] for b in batches]
    if not batches or len(set(names)) != len(names) or any(not re.fullmatch(r'[A-Za-z0-9_-]+', n) for n in names):
        raise ValueError('Empty or duplicate/invalid batch names')
    for batch in batches:
        root = Path(batch['root']).resolve()
        if output == root or output.is_relative_to(root) or root.is_relative_to(output):
            raise ValueError('Output must be disjoint from source roots')
    before = review_source_snapshot(batches)
    combined, photos = [], []
    for batch in batches:
        root, name = Path(batch['root']).resolve(), batch['name']
        inventory = root / 'review-inventory.csv'
        rows = read_csv(inventory)
        if not rows or len({r['image_id'] for r in rows}) != len(rows):
            raise ValueError('Empty or duplicate inventory image IDs')
        notes = json.loads(Path(batch['observations']).read_text(encoding='utf-8'))
        proposals = validate_observations(rows, notes, name, file_digest(inventory))
        mismatch = root / 'rendition-dimensions-review.csv'
        mismatch_ids = {r['image_id'] for r in read_csv(mismatch)} if mismatch.exists() else set()
        for index, row in enumerate(rows):
            if (row.get('scope_label') != 'UNRESOLVED' or row.get('split') != 'review'
                    or row.get('fresh_unseen') != 'NO' or row.get('approval_reference')
                    or row.get('reuse_approval_reference') or row.get('reviewer') or row.get('reason')):
                raise ValueError('Official review/approval has changed; do not override')
            image = contained_path(root / 'images', root / 'images' / row['relative_path'])
            if file_digest(image) != row['sha256']:
                raise ValueError('Image checksum differs from audited inventory')
            item = dict(row, batch=name, instance_id=name + '::' + row['image_id'],
                        **proposals[index], training_eligible='NO', holdout_eligible='NO')
            priorities = ['RIGHTS_AND_LINEAGE_PENDING']
            if row.get('known_overlap_ids'): priorities.append('BASELINE_OVERLAP')
            if row.get('flags'): priorities.append('TECHNICAL_FLAGS')
            if item['visual_quality_review'] == 'REQUIRED': priorities.append('VISUALLY_OBSCURED')
            if row['image_id'] in mismatch_ids: priorities.append('RENDITION_DIMENSIONS')
            if item['proposed_scope_label'] == 'UNRESOLVED': priorities.append('VISUAL_ADJUDICATION')
            if item['proposed_subtype'] == 'HUMAN': priorities.append('HUMAN_PRIVACY')
            item['review_priorities'] = ';'.join(priorities)
            combined.append(item)
            photos.append(image)
    combined = link_review_groups(combined)
    if review_source_snapshot(batches) != before:
        raise ValueError('Source snapshots changed during preparation')
    output.mkdir(parents=True, exist_ok=False)
    write_csv(output / 'proposals.csv', combined)
    for label in sorted(LABELS):
        subset = [r for r in combined if r['proposed_scope_label'] == label]
        if subset:
            write_csv(output / (label.lower() + '.csv'), subset)
        else:
            with (output / (label.lower() + '.csv')).open('w', encoding='utf-8', newline='') as stream:
                csv.writer(stream).writerow(list(combined[0]))
    review_gallery(combined, photos, output)
    if (review_source_snapshot(batches) != before or
            any(file_digest(p) != row['sha256'] for p, row in zip(photos, combined))):
        raise ValueError('Source changed; output is incomplete, not evidence for use')
    counts = dict(Counter(r['proposed_scope_label'] for r in combined))
    groups = {}
    for row in combined:
        groups.setdefault(row['review_group_id'], set()).add(row['proposed_scope_label'])
    receipt = dict(status='UNAPPROVED_PROPOSALS_ONLY', rows=len(combined), counts=counts,
        by_batch={n: dict(Counter(r['proposed_scope_label'] for r in combined if r['batch'] == n)) for n in names},
        skin_closeup_proposals=sum(r['proposed_subtype'] == 'CATTLE_SKIN_CLOSEUP' for r in combined),
        exact_sha256_count=len({r['sha256'] for r in combined}), heuristic_groups=len(groups),
        mixed_proposal_groups=sum(len(labels) > 1 for labels in groups.values()),
        rendition_mismatch_rows=sum('RENDITION_DIMENSIONS' in r['review_priorities'] for r in combined),
        visual_quality_review_rows=sum(r['visual_quality_review'] == 'REQUIRED' for r in combined),
        original_detail_review_rows=sum(r['visual_basis'] == 'CONTACT_SHEET_AND_ORIGINAL_DETAIL' for r in combined),
        training_eligible=0, holdout_eligible=0, source_snapshots_before=before,
        source_snapshots_after=review_source_snapshot(batches), images_rehashed_after=True,
        proposal_sha256=file_digest(output / 'proposals.csv'))
    write_json(output / 'receipt.json', receipt)
    return receipt


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--batches', type=Path, required=True, help='Local JSON list: name, root, observations')
    parser.add_argument('--output', type=Path, required=True, help='New, disjoint derived directory')
    args = parser.parse_args()
    print(json.dumps(build_external_review(json.loads(args.batches.read_text(encoding='utf-8')), args.output),
                     ensure_ascii=True))
