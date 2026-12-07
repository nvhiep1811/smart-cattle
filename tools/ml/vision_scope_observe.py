"""Offline-only scope observations; never changes labels, thresholds or live mode."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path, PurePosixPath
import re

from vision_service.errors import VisionError
from vision_service.images import decode_image
from vision_service.onnx_scope_gate import OnnxScopeGate, _json
from cattle_pipeline import file_digest, read_csv, write_json

FILES = ('scope-gate.onnx', 'scope-gate.metadata.json', 'scope-gate.policy.json', 'scope_manifest.csv')
MAX_BYTES = 10 * 1024 * 1024


def verify_scope_candidate_lock(candidate):
    """A local checksum receipt detects drift; it is not signed deployment approval."""
    candidate = Path(candidate).resolve(strict=True)
    lock, digest = _json(candidate / 'candidate-lock.json')
    if (type(lock.get('schema_version')) is not int or lock['schema_version'] != 1
            or lock.get('status') != 'CANDIDATE_NOT_RELEASE_APPROVED'
            or lock.get('approved_for_enforce') is not False
            or not isinstance(lock.get('files'), dict) or set(lock['files']) != set(FILES)):
        raise ValueError('Unsupported candidate lock or release approval')
    for name, expected in lock['files'].items():
        path = (candidate / name).resolve(strict=True)
        if (not path.is_relative_to(candidate) or not path.is_file()
                or not isinstance(expected, str) or not re.fullmatch(r'[0-9a-f]{64}', expected)
                or file_digest(path) != expected):
            raise ValueError('Candidate artifact/reference checksum mismatch')
    return lock, digest


def observe_scope_candidate(candidate, manifest, image_root, output, *, gate_factory=None):
    """Score pending local review, excluding declared development overlap.

    Source groups/pHash are inventory declarations, not proof of biological
    independence. These rows stay UNRESOLVED/review/fresh NO, even when accepted.
    """
    candidate = Path(candidate).resolve(strict=True)
    manifest = Path(manifest).resolve(strict=True)
    image_root = Path(image_root).resolve(strict=True)
    output = Path(output).resolve()
    if (output.exists() or output == manifest or any(
            output == root or output.is_relative_to(root) or root.is_relative_to(output)
            for root in (candidate, image_root))):
        raise ValueError('Observation output must be new and disjoint from artifacts/images')
    lock, lock_digest = verify_scope_candidate_lock(candidate)
    reference = read_csv(candidate / 'scope_manifest.csv')
    if not reference or any(not r.get('image_id') or not r.get('source_group')
                            or not re.fullmatch(r'[0-9a-f]{64}', r.get('sha256', ''))
                            or not re.fullmatch(r'[0-9a-f]{16}', r.get('phash', '')) for r in reference):
        raise ValueError('Invalid locked development reference')
    known_ids = {r['image_id'] for r in reference}
    known_hashes = {r['sha256'] for r in reference}
    known_sources = {r['source_group'] for r in reference}
    known_phashes = {int(r['phash'], 16) for r in reference}
    manifest_digest = file_digest(manifest)
    rows = read_csv(manifest)
    if not rows or len(rows) > 2000:
        raise ValueError('Observation requires 1..2000 review rows')
    eligible, excluded, seen_ids, seen_hashes = [], [], set(), set()
    for row in rows:
        if (not row.get('image_id') or row['image_id'] in seen_ids or not row.get('source_group')
                or not re.fullmatch(r'[0-9a-f]{64}', row.get('sha256', ''))
                or not re.fullmatch(r'[0-9a-f]{16}', row.get('phash', ''))
                or row.get('scope_label') != 'UNRESOLVED' or row.get('split') != 'review'
                or row.get('fresh_unseen') != 'NO' or row.get('approval_reference')
                or row.get('reuse_approval_reference')
                or any(row.get(field, '') not in ('', 'NO') for field in (
                    'training_eligible', 'holdout_eligible',
                    'training_authorized', 'training_run_authorized'))):
            raise ValueError('Observation must retain pending labels and freshness')
        relative = PurePosixPath(row.get('relative_path', ''))
        if (not row.get('relative_path') or relative.is_absolute() or '..' in relative.parts
                or ':' in str(relative) or '\\' in str(relative)):
            raise ValueError('Observation image path must stay within the image root')
        path = (image_root / relative).resolve(strict=True)
        if not path.is_relative_to(image_root) or not path.is_file():
            raise ValueError('Observation image escapes the selected root')
        if path.stat().st_size > MAX_BYTES:
            raise ValueError('Observation image exceeds runtime byte limit')
        with path.open('rb') as stream:
            contents = stream.read(MAX_BYTES + 1)
        if len(contents) > MAX_BYTES or hashlib.sha256(contents).hexdigest() != row['sha256']:
            raise ValueError('Observation bytes differ from inventory')
        mime = {'jpg': 'image/jpeg', 'jpeg': 'image/jpeg', 'png': 'image/png'}.get(path.suffix[1:].lower())
        try:
            with decode_image(contents, mime):
                pass
        except VisionError as exc:
            raise ValueError('Observation image rejected by runtime decoder: ' + exc.code) from exc
        reason = None
        if row['image_id'] in known_ids or row['sha256'] in known_hashes:
            reason = 'KNOWN_DEVELOPMENT_ID_OR_SHA'
        elif row['source_group'] in known_sources:
            reason = 'KNOWN_DEVELOPMENT_SOURCE'
        elif any((int(row['phash'], 16) ^ old).bit_count() <= 4 for old in known_phashes):
            reason = 'NEAR_DEVELOPMENT_IMAGE'
        elif row['sha256'] in seen_hashes:
            reason = 'DUPLICATE_COHORT_IMAGE'
        seen_ids.add(row['image_id'])
        seen_hashes.add(row['sha256'])
        if reason:
            excluded.append({'image_id': row['image_id'], 'reason': reason})
        else:
            eligible.append((row, path, mime))
    observations = []
    if eligible:
        gate = (gate_factory() if gate_factory else OnnxScopeGate.from_files(
            candidate / FILES[0], candidate / FILES[1], candidate / FILES[2], threads=1))
        try:
            for row, path, mime in eligible:
                with path.open('rb') as stream:
                    contents = stream.read(MAX_BYTES + 1)
                if len(contents) > MAX_BYTES or hashlib.sha256(contents).hexdigest() != row['sha256']:
                    raise ValueError('Observation image changed after preflight')
                with decode_image(contents, mime) as image:
                    score = gate.predict(image)
                observations.append({**row, 'score': float(score),
                                     'decision': str(gate.policy.decide(score)),
                                     'observation_status': 'UNAPPROVED_LOCAL_REVIEW'})
        finally:
            gate.close()
    if file_digest(manifest) != manifest_digest or verify_scope_candidate_lock(candidate) != (lock, lock_digest):
        raise ValueError('Observation inputs changed during scoring')
    counts = Counter(r['decision'] for r in observations)
    report = {'status': 'OFFLINE_OBSERVATION_NOT_ACCEPTANCE', 'release_approved': False,
              'candidate_lock_sha256': lock_digest, 'input_manifest_sha256': manifest_digest,
              'input_images': len(rows), 'scored_images': len(observations), 'excluded': excluded,
              'decisions': {name: counts[name] for name in ('ACCEPTED', 'UNCERTAIN', 'OUT_OF_SCOPE')},
              'warning': 'Pending labels; no accuracy, new holdout, clinical validity or live OBSERVE mode. '
                         'Source/pHash exclusions rely on declared lineage, not independence proof.'}
    output.mkdir(exist_ok=False)
    write_json(output / 'observations.json', observations)
    write_json(output / 'observation-report.json', report)
    return report


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--candidate', type=Path, required=True)
    parser.add_argument('--manifest', type=Path, required=True)
    parser.add_argument('--root', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(observe_scope_candidate(args.candidate, args.manifest, args.root, args.output)))
