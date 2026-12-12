"""Repeatable, provider-free backend gates. No .env loading or Docker provisioning."""

import argparse
import hashlib
import heapq
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import time
import xml.etree.ElementTree as ET


SUREFIRE_TEST_CLASS_PATTERN = re.compile(r'^(Test.*|.*Test|.*Tests|.*TestCase)\.class$')
CLASS_ACC_NON_CONCRETE = 0x0200 | 0x0400 | 0x2000 | 0x4000 | 0x8000
INTEGRATION_PREFIX = 'com/smartcattle/core_service/integration/'
PACKAGE_ESTIMATED_SECONDS = {
    'com/smartcattle/core_service/integration/agent/': 19.0,
    'com/smartcattle/core_service/integration/ai_settings/': 22.0,
    'com/smartcattle/core_service/integration/subscription/': 12.5,
    'com/smartcattle/core_service/integration/business_tool/': 16.5,
    'com/smartcattle/core_service/integration/fieldrequest/': 14.0,
    'com/smartcattle/core_service/integration/sales/': 15.5,
    'com/smartcattle/core_service/integration/farm/': 13.5,
    'com/smartcattle/core_service/integration/mcp/': 12.0,
    'com/smartcattle/core_service/integration/diagnosis/': 11.5,
    'com/smartcattle/core_service/integration/notifications/': 10.0,
    'com/smartcattle/core_service/integration/operations/': 7.0,
    'com/smartcattle/core_service/integration/auth/': 8.5,
    'com/smartcattle/core_service/integration/cattle/': 7.5,
    'com/smartcattle/core_service/integration/attachment/': 6.0,
    'com/smartcattle/core_service/integration/reporting/': 6.0,
    'com/smartcattle/core_service/integration/foundation/': 5.8,
    'com/smartcattle/core_service/integration/communication/': 5.5,
    'com/smartcattle/core_service/integration/catalog/': 4.8,
    'com/smartcattle/core_service/integration/retention/': 4.2,
    'com/smartcattle/core_service/integration/support/': 3.9,
    'com/smartcattle/core_service/integration/sync/': 3.5,
    'com/smartcattle/core_service/integration/ai/': 3.3,
    'com/smartcattle/core_service/integration/platform/': 2.9,
    'com/smartcattle/core_service/integration/email/': 1.7,
}
CLASS_ESTIMATED_SECONDS = {
    'com/smartcattle/core_service/integration/subscription/LegacyEntitlementCoverageIntegrationTest.class': 158.0,
    'com/smartcattle/core_service/integration/agent/AgentDelegatedDraftIntegrationTest.class': 103.0,
    'com/smartcattle/core_service/integration/mcp/McpSessionHttpsSdkIntegrationTest.class': 63.0,
    'com/smartcattle/core_service/integration/subscription/AiMonthlyPolicyIntegrationTest.class': 57.0,
    'com/smartcattle/core_service/integration/ai_settings/FarmAiCredentialRewrapIntegrationTest.class': 56.0,
    'com/smartcattle/core_service/integration/operations/work/WorkTimeAvailabilityBatchIntegrationTest.class': 52.0,
    'com/smartcattle/core_service/integration/attachment/AttachmentCrashRecoveryIntegrationTest.class': 52.0,
}


def test_environment(inherited, postgres_port=55432, test_credentials=None):
    if type(postgres_port) is not int or postgres_port not in (55432, 15432):
        raise ValueError('Only dedicated PostgreSQL test ports 55432 and 15432 are allowed')
    credentials = {'username': 'smartcattle_ci', 'password': 'ci-disposable-only'}
    if test_credentials is not None:
        if (not isinstance(test_credentials, dict)
                or set(test_credentials) != {'username', 'password'}
                or any(not isinstance(value, str) or not value.strip()
                       for value in test_credentials.values())):
            raise ValueError('Explicit dedicated test credentials are incomplete')
        credentials = test_credentials
    # Do not forward provider credentials, JVM flags, Spring JSON/config overrides,
    # model overrides or proxy credentials from a developer/runner environment.
    allowed = {
        'PATH', 'SYSTEMROOT', 'WINDIR', 'COMSPEC', 'PATHEXT', 'TEMP', 'TMP', 'TMPDIR',
        'HOME', 'USERPROFILE', 'APPDATA', 'LOCALAPPDATA', 'PROGRAMFILES',
        'PROGRAMFILES(X86)', 'JAVA_HOME', 'LANG', 'LC_ALL', 'UV_CACHE_DIR',
    }
    environment = {key: value for key, value in inherited.items() if key.upper() in allowed}
    environment.update({
        'SPRING_CONFIG_IMPORT': '',
        'SPRING_DATASOURCE_URL': f'jdbc:postgresql://localhost:{postgres_port}/smartcattle_test',
        'SPRING_DATASOURCE_USERNAME': credentials['username'],
        'SPRING_DATASOURCE_PASSWORD': credentials['password'],
        'POSTGRES_PASSWORD': credentials['password'],
        'SPRING_DATA_REDIS_HOST': 'localhost',
        'SPRING_DATA_REDIS_PORT': '16379',
        'SPRING_DATA_REDIS_DATABASE': '15',
        'SPRING_DATA_REDIS_PASSWORD': '',
        'MAIL_HOST': '127.0.0.1', 'MAIL_PORT': '1',
        'EMAIL_OUTBOX_DELIVERY_ENABLED': 'false',
        # The origin invariant applies even when transport is disabled; no
        # merchant credentials are forwarded, so this cannot enable live calls.
        'PAYOS_ENABLED': 'false', 'PAYOS_BASE_URL': 'https://api-merchant.payos.vn',
        'ATTACHMENTS_ENABLED': 'false', 'ATTACHMENTS_WORKER_ENABLED': 'false',
        'AI_INPUT_GATE_MODE': 'OFF',
        'UV_LINK_MODE': 'copy',
    })
    return environment


def core_maven_command(core):
    """Return base Maven wrapper command with live provider opt-ins disabled."""
    maven = ([str(core / 'mvnw.cmd')] if os.name == 'nt' else ['sh', './mvnw'])
    return maven + [
        '-B', '-ntp', '-Dspring.config.import=',
        '-Dgemini.smoke.enabled=false', '-Dai.provider.e2e.enabled=false',
        '-Dfarm.workload.enabled=false', '-Dattachments.live=false',
        '-Dattachments.gateway.live=false', '-Dvision.scope.live=false',
        '-Dphase1c.demo=false', '-Dsync.retention.benchmark=false',
    ]


def _read_class_access_flags(class_path):
    """Parse JVM access_flags from a compiled .class file using stdlib only."""
    data = class_path.read_bytes()
    if len(data) < 10 or data[:4] != b'\xca\xfe\xba\xbe':
        raise ValueError(f'Invalid classfile magic in {class_path}')
    cp_count = struct.unpack_from('>H', data, 8)[0]
    offset = 10
    index = 1
    while index < cp_count:
        tag = data[offset]
        offset += 1
        if tag == 1:  # CONSTANT_Utf8
            length = struct.unpack_from('>H', data, offset)[0]
            offset += 2 + length
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            offset += 4
        elif tag in (5, 6):  # Long / Double occupy two constant-pool slots
            offset += 8
            index += 1
        elif tag in (7, 8, 16, 19, 20):
            offset += 2
        elif tag == 15:
            offset += 3
        else:
            raise ValueError(f'Unsupported constant pool tag {tag} in {class_path}')
        index += 1
    if offset + 2 > len(data):
        raise ValueError(f'Truncated classfile header in {class_path}')
    return struct.unpack_from('>H', data, offset)[0]


def class_path_to_fqcn(relative_class_path):
    """Convert POSIX relative .class path to Java binary FQCN."""
    if not relative_class_path.endswith('.class'):
        raise ValueError(f'Expected .class entry, got: {relative_class_path}')
    return relative_class_path[:-6].replace('/', '.')


def discover_compiled_test_classes(test_classes_dir):
    """Discover all concrete top-level compiled Surefire test classes under test-classes."""
    root = Path(test_classes_dir)
    if not root.is_dir():
        raise ValueError(f'Missing compiled test-classes directory: {root}')
    discovered = []
    for path in root.rglob('*.class'):
        if '$' in path.name or not SUREFIRE_TEST_CLASS_PATTERN.match(path.name):
            continue
        flags = _read_class_access_flags(path)
        if flags & CLASS_ACC_NON_CONCRETE:
            continue
        discovered.append(path.relative_to(root).as_posix())
    discovered.sort()
    if not discovered:
        raise ValueError(f'No concrete Surefire test classes compiled under {root}')
    return discovered


def _estimated_class_seconds(relative_class_path):
    if relative_class_path in CLASS_ESTIMATED_SECONDS:
        return CLASS_ESTIMATED_SECONDS[relative_class_path]
    for prefix, weight in PACKAGE_ESTIMATED_SECONDS.items():
        if relative_class_path.startswith(prefix):
            return weight
    return 10.0


def compute_universe_sha256(compiled_classes):
    """Return stable SHA-256 digest of the sorted compiled test class universe."""
    payload = '\n'.join(sorted(compiled_classes)).encode('utf-8')
    return hashlib.sha256(payload).hexdigest()


def partition_core_classes(compiled_classes, integration_shards=4, require_non_empty=True):
    """Partition compiled concrete test classes into fast lane + balanced integration shards."""
    if integration_shards < 1:
        raise ValueError('integration_shards must be >= 1')
    normalized = sorted(compiled_classes)
    if len(set(normalized)) != len(normalized):
        raise ValueError('Duplicate class entries in compiled universe')
    for entry in normalized:
        if not entry.endswith('.class') or not entry.strip():
            raise ValueError(f'Invalid compiled class entry: {entry!r}')

    fast = [entry for entry in normalized if not entry.startswith(INTEGRATION_PREFIX)]
    integration = [entry for entry in normalized if entry.startswith(INTEGRATION_PREFIX)]

    heap = [(0.0, shard_idx) for shard_idx in range(1, integration_shards + 1)]
    heapq.heapify(heap)
    buckets = {f'shard-{shard_idx}': [] for shard_idx in range(1, integration_shards + 1)}
    weighted = sorted(integration, key=lambda item: (-_estimated_class_seconds(item), item))
    for entry in weighted:
        load, shard_idx = heapq.heappop(heap)
        buckets[f'shard-{shard_idx}'].append(entry)
        heapq.heappush(heap, (load + _estimated_class_seconds(entry), shard_idx))

    partition = {'fast': sorted(fast)}
    for shard_idx in range(1, integration_shards + 1):
        key = f'shard-{shard_idx}'
        partition[key] = sorted(buckets[key])

    if require_non_empty:
        empty_lanes = [lane for lane, items in partition.items() if not items]
        if empty_lanes:
            raise ValueError(f'Empty core test partition lane(s): {empty_lanes}')
    return partition


def validate_manifest_file(manifest_path, test_classes_dir):
    """Validate manifest existence, uniqueness, non-emptiness, and compiled class targets."""
    manifest = Path(manifest_path)
    root = Path(test_classes_dir)
    if not manifest.is_file():
        raise ValueError(f'Missing Surefire manifest file: {manifest}')
    raw_lines = manifest.read_text(encoding='utf-8').splitlines()
    entries = [line.strip() for line in raw_lines if line.strip() and not line.strip().startswith('#')]
    if not entries:
        raise ValueError(f'Surefire manifest is empty: {manifest}')
    if len(entries) != len(raw_lines):
        raise ValueError(f'Unexpected blank or comment line in generated manifest: {manifest}')
    if len(set(entries)) != len(entries):
        raise ValueError(f'Duplicate entries in manifest: {manifest}')
    for entry in entries:
        if '*' in entry or '?' in entry or not entry.endswith('.class'):
            raise ValueError(f'Invalid manifest pattern (must be explicit .class path): {entry!r}')
        target_class = root / entry
        if not target_class.is_file():
            raise ValueError(f'Manifest entry missing from {root}: {entry}')
        if _read_class_access_flags(target_class) & CLASS_ACC_NON_CONCRETE:
            raise ValueError(f'Manifest entry is not a concrete class: {entry}')
    return entries


def prepare_lane_manifest(test_classes_dir, output_dir, lane, integration_shards=4):
    """Discover compiled classes, partition deterministically, and write validated manifest."""
    expected_lanes = ['fast', *(f'shard-{idx}' for idx in range(1, integration_shards + 1))]
    if lane not in expected_lanes:
        raise ValueError(f'Unknown lane {lane!r}; expected one of {expected_lanes}')

    universe = discover_compiled_test_classes(test_classes_dir)
    partition = partition_core_classes(universe, integration_shards=integration_shards, require_non_empty=True)
    lane_classes = partition[lane]

    out = Path(output_dir)
    out.mkdir(parents=True, exist_ok=True)
    receipt_path = out / f'receipt-{lane}.json'
    if receipt_path.exists():
        receipt_path.unlink()

    manifest_path = out / f'manifest-{lane}.txt'
    manifest_text = '\n'.join(lane_classes) + '\n'
    manifest_path.write_text(manifest_text, encoding='utf-8')
    validated = validate_manifest_file(manifest_path, test_classes_dir)
    if validated != lane_classes:
        raise ValueError('Manifest roundtrip mismatch')

    return {
        'lane': lane,
        'integration_shards': integration_shards,
        'manifest_path': manifest_path,
        'manifest_sha256': hashlib.sha256(manifest_text.encode('utf-8')).hexdigest(),
        'universe_classes': universe,
        'universe_sha256': compute_universe_sha256(universe),
        'expected_classes': lane_classes,
    }


def parse_surefire_reports(reports_dir):
    """Parse all TEST-*.xml reports into a class-keyed summary dict."""
    reports = Path(reports_dir)
    if not reports.is_dir():
        raise ValueError(f'Missing Surefire reports directory: {reports}')
    xml_files = sorted(reports.glob('TEST-*.xml'))
    if not xml_files:
        raise ValueError(f'No Surefire XML reports produced in {reports}')
    suites = {}
    for xml_file in xml_files:
        root = ET.parse(xml_file).getroot()
        name = root.attrib.get('name', '').strip()
        if not name:
            raise ValueError(f'Missing testsuite name in {xml_file}')
        if name in suites:
            raise ValueError(f'Duplicate testsuite report for {name}')
        tests = int(root.attrib['tests'])
        errors = int(root.attrib['errors'])
        failures = int(root.attrib['failures'])
        skipped = int(root.attrib.get('skipped', '0'))
        suites[name] = {
            'xml_file': xml_file.name,
            'tests': tests,
            'errors': errors,
            'failures': failures,
            'skipped': skipped,
        }
    return suites


def verify_lane_reports(reports_dir, prepared, output_dir, maven_exit_code=0, git_sha=None):
    """Verify executed Surefire XML reports match manifest exactly and write receipt JSON."""
    expected_fqcns = [class_path_to_fqcn(item) for item in prepared['expected_classes']]
    expected_set = set(expected_fqcns)
    suites = {}
    parse_error = None
    try:
        suites = parse_surefire_reports(reports_dir)
    except (ValueError, ET.ParseError, KeyError) as exc:
        parse_error = str(exc)

    actual_set = set(suites)
    missing = sorted(expected_set - actual_set)
    extra = sorted(actual_set - expected_set)
    zero_test_suites = sorted(name for name, meta in suites.items() if meta['tests'] <= 0)
    failing_suites = sorted(
        name for name, meta in suites.items() if meta['errors'] > 0 or meta['failures'] > 0
    )
    tests_total = sum(meta['tests'] for meta in suites.values())
    errors_total = sum(meta['errors'] for meta in suites.values())
    failures_total = sum(meta['failures'] for meta in suites.values())
    skipped_total = sum(meta['skipped'] for meta in suites.values())

    verified_complete = (
        parse_error is None
        and maven_exit_code == 0
        and not missing
        and not extra
        and not zero_test_suites
        and not failing_suites
        and tests_total > 0
    )

    receipt = {
        'schema_version': 1,
        'lane': prepared['lane'],
        'integration_shards': prepared['integration_shards'],
        'git_sha': git_sha or '',
        'maven_exit_code': maven_exit_code,
        'universe_sha256': prepared['universe_sha256'],
        'universe_classes_count': len(prepared['universe_classes']),
        'universe_classes': prepared['universe_classes'],
        'manifest_sha256': prepared['manifest_sha256'],
        'expected_fqcns': expected_fqcns,
        'actual_fqcns': sorted(actual_set),
        'missing_fqcns': missing,
        'extra_fqcns': extra,
        'zero_test_suites': zero_test_suites,
        'failing_suites': failing_suites,
        'tests_total': tests_total,
        'errors_total': errors_total,
        'failures_total': failures_total,
        'skipped_total': skipped_total,
        'parse_error': parse_error,
        'verified_complete': verified_complete,
    }
    out = Path(output_dir)
    out.mkdir(parents=True, exist_ok=True)
    receipt_path = out / f"receipt-{prepared['lane']}.json"
    receipt_path.write_text(json.dumps(receipt, indent=2) + '\n', encoding='utf-8')
    return receipt


def _locate_lane_evidence(evidence_root, lane):
    """Locate receipt JSON, manifest TXT, and surefire XML directory for one lane."""
    root = Path(evidence_root)
    receipt_name = f'receipt-{lane}.json'
    manifest_name = f'manifest-{lane}.txt'
    receipt_matches = sorted(root.rglob(receipt_name))
    manifest_matches = sorted(root.rglob(manifest_name))
    if len(receipt_matches) != 1:
        raise ValueError(f'Expected exactly 1 {receipt_name} under {root}, found {len(receipt_matches)}')
    if len(manifest_matches) != 1:
        raise ValueError(f'Expected exactly 1 {manifest_name} under {root}, found {len(manifest_matches)}')
    receipt_path = receipt_matches[0]
    manifest_path = manifest_matches[0]
    # Artifact upload stores ci-sharding/ and surefire-reports/ as siblings under the lane folder
    # (or directly in evidence_root/target during local runs).
    lane_root = receipt_path.parent
    candidate_reports = [
        lane_root / 'surefire-reports',
        lane_root.parent / 'surefire-reports',
        receipt_path.parents[1] / 'surefire-reports' if len(receipt_path.parents) > 1 else lane_root / 'surefire-reports',
    ]
    reports_dir = next((path for path in candidate_reports if path.is_dir() and any(path.glob('TEST-*.xml'))), None)
    if reports_dir is None:
        raise ValueError(f'Missing Surefire XML reports for lane {lane} near {receipt_path}')
    return receipt_path, manifest_path, reports_dir


def verify_core_evidence(evidence_dir, integration_shards=4, require_git_sha=None):
    """Cross-verify all lane receipts, manifests, and raw Surefire XMLs for 100% class completeness."""
    expected_lanes = ['fast', *(f'shard-{idx}' for idx in range(1, integration_shards + 1))]
    universe_sha = None
    expected_universe = None
    seen_fqcns = {}
    total_tests = 0
    total_skipped = 0
    lane_summaries = {}

    for lane in expected_lanes:
        receipt_path, manifest_path, reports_dir = _locate_lane_evidence(evidence_dir, lane)
        receipt = json.loads(receipt_path.read_text(encoding='utf-8'))
        if receipt.get('lane') != lane or not receipt.get('verified_complete'):
            raise ValueError(f'Lane {lane} did not complete verification cleanly: {receipt.get("parse_error") or receipt.get("failing_suites")}')
        if require_git_sha and receipt.get('git_sha') != require_git_sha:
            raise ValueError(f'Lane {lane} git_sha mismatch: expected {require_git_sha}, got {receipt.get("git_sha")!r}')

        manifest_text = manifest_path.read_text(encoding='utf-8')
        manifest_sha = hashlib.sha256(manifest_text.encode('utf-8')).hexdigest()
        if manifest_sha != receipt.get('manifest_sha256'):
            raise ValueError(f'Manifest digest mismatch for lane {lane}')
        manifest_entries = [line.strip() for line in manifest_text.splitlines() if line.strip()]
        manifest_fqcns = [class_path_to_fqcn(item) for item in manifest_entries]
        if not manifest_fqcns or len(set(manifest_fqcns)) != len(manifest_fqcns):
            raise ValueError(f'Invalid or duplicate entries in manifest for lane {lane}')

        suites = parse_surefire_reports(reports_dir)
        xml_fqcns = set(suites)
        if xml_fqcns != set(manifest_fqcns):
            missing = sorted(set(manifest_fqcns) - xml_fqcns)
            extra = sorted(xml_fqcns - set(manifest_fqcns))
            raise ValueError(f'Lane {lane} XML mismatch against manifest (missing={missing}, extra={extra})')
        for suite_name, meta in suites.items():
            if meta['tests'] <= 0 or meta['errors'] != 0 or meta['failures'] != 0:
                raise ValueError(f'Lane {lane} suite {suite_name} failed or ran 0 tests: {meta}')

        lane_universe = sorted(receipt.get('universe_classes', []))
        if not lane_universe or compute_universe_sha256(lane_universe) != receipt.get('universe_sha256'):
            raise ValueError(f'Corrupt universe digest in receipt for lane {lane}')
        if universe_sha is None:
            universe_sha = receipt['universe_sha256']
            expected_universe = {class_path_to_fqcn(item) for item in lane_universe}
        elif receipt['universe_sha256'] != universe_sha or {class_path_to_fqcn(item) for item in lane_universe} != expected_universe:
            raise ValueError(f'Lane {lane} compiled a different test universe than earlier lanes')

        for fqcn in manifest_fqcns:
            if fqcn in seen_fqcns:
                raise ValueError(f'Duplicate test execution for {fqcn} in lanes {seen_fqcns[fqcn]} and {lane}')
            seen_fqcns[fqcn] = lane

        lane_tests = sum(meta['tests'] for meta in suites.values())
        lane_skipped = sum(meta['skipped'] for meta in suites.values())
        total_tests += lane_tests
        total_skipped += lane_skipped
        lane_summaries[lane] = {
            'classes': len(manifest_fqcns),
            'tests': lane_tests,
            'skipped': lane_skipped,
        }

    actual_universe = set(seen_fqcns)
    if actual_universe != expected_universe:
        missing = sorted(expected_universe - actual_universe)
        extra = sorted(actual_universe - expected_universe)
        raise ValueError(f'Aggregated lanes do not match compiled universe (missing={missing}, extra={extra})')

    return {
        'status': 'PASS',
        'git_sha': require_git_sha or '',
        'universe_sha256': universe_sha,
        'total_classes': len(actual_universe),
        'total_tests': total_tests,
        'total_skipped': total_skipped,
        'lanes': lane_summaries,
    }


_MAVEN_COLOR = re.compile(r'\x1b\[[0-9;]*m')
_CENTRAL_RATE_LIMIT = re.compile(
    r'Could not transfer artifact\b[^\r\n]*?\s+'
    r'from/to central \(https://repo\.maven\.apache\.org/maven2/?\):\s*status\s+code:\s*429\b'
)


def _compile_core_lane(compile_cmd, core, environment):
    # Retry dependency resolution only, never the subsequent Surefire invocation.
    for delay in (15, 45, None):
        rate_limited = False
        tail = ''
        with subprocess.Popen(
            compile_cmd, cwd=core, env=environment, stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT, encoding='utf-8', errors='replace',
        ) as process:
            for line in process.stdout:
                print(line, end='', flush=True)
                if not rate_limited:
                    tail = (tail + _MAVEN_COLOR.sub('', line))[-4096:]
                    if '429' in line:
                        rate_limited = bool(_CENTRAL_RATE_LIMIT.search(tail))
            exit_code = process.wait()
        if exit_code == 0 or not rate_limited or delay is None:
            return exit_code
        print(f'Gate: Maven Central returned HTTP 429; retrying Core test compilation in {delay}s', flush=True)
        time.sleep(delay)


def _core_lane_compile_goals(core):
    # Core's build outputs all live below target. A fresh checkout needs no
    # clean lifecycle (and no clean plugin download). lstat also sees symlinks.
    try:
        (core / 'target').lstat()
    except FileNotFoundError:
        return ['test-compile']
    return ['clean', 'test-compile']


def run_core_lane(core_dir, environment, lane, integration_shards=4, git_sha=None):
    """Compile cleanly, partition compiled classes, execute Surefire with includesFile, and verify XML reports."""
    core = Path(core_dir)
    target = core / 'target'
    compile_goals = _core_lane_compile_goals(core)
    shutil.rmtree(target / 'surefire-reports', ignore_errors=True)
    ci_dir = target / 'ci-sharding'
    shutil.rmtree(ci_dir, ignore_errors=True)
    maven = core_maven_command(core)

    compile_cmd = maven + compile_goals
    print(f'Gate: {" ".join(compile_goals)} core-service for lane {lane}', flush=True)
    compile_exit = _compile_core_lane(compile_cmd, core, environment)
    if compile_exit:
        return compile_exit

    prepared = prepare_lane_manifest(
        target / 'test-classes', ci_dir, lane, integration_shards=integration_shards
    )
    manifest_abs = str(prepared['manifest_path'].resolve())
    test_cmd = maven + [
        f'-Dsurefire.includesFile={manifest_abs}',
        '-DfailIfNoTests=true',
        'test',
    ]
    print(
        f'Gate: Execute Surefire lane {lane} ({len(prepared["expected_classes"])} classes)',
        flush=True,
    )
    test_res = subprocess.run(test_cmd, cwd=core, env=environment, check=False)
    receipt = verify_lane_reports(
        target / 'surefire-reports',
        prepared,
        ci_dir,
        maven_exit_code=test_res.returncode,
        git_sha=git_sha,
    )
    print(
        f'Lane {lane} receipt: verified={receipt["verified_complete"]} '
        f'classes={len(receipt["actual_fqcns"])}/{len(receipt["expected_fqcns"])} '
        f'tests={receipt["tests_total"]} skipped={receipt["skipped_total"]}',
        flush=True,
    )
    if test_res.returncode:
        return test_res.returncode
    if not receipt['verified_complete']:
        print(
            f'Lane {lane} completeness failure: missing={receipt["missing_fqcns"]} '
            f'extra={receipt["extra_fqcns"]} parse_error={receipt["parse_error"]}',
            file=sys.stderr,
        )
        return 1
    return 0


def plan(gate, root, shard_index=None, shard_count=4):
    core, ai = root / 'services/core-service', root / 'services/vision-service'
    python = ai / '.venv' / ('Scripts/python.exe' if os.name == 'nt' else 'bin/python')
    maven = core_maven_command(core)
    steps = []

    def add(name, command, cwd, **environment):
        steps.append(dict(name=name, command=command, cwd=cwd, environment=environment))

    if gate == 'api-contract':
        # Explicit context-free tests only: no Spring application, local dotenv,
        # database fixtures, network providers or model loading.
        add('OpenAPI graph, controller/DTO contracts and public wire projections',
            maven + ['-Dtest=com.smartcattle.core_service.contract.*Test,'
                     'EmailDeploymentConfigurationTest,AgentAdviceOpenApiContractTest,AttachmentContractTest',
                     'test'], core)
    if gate in ('provider-free', 'all'):
        add('Architecture domain boundary tests',
            [sys.executable, '-m', 'unittest', 'discover', '-s',
             'tools/architecture/tests', '-v'], root)
        add('Backup automation with in-memory provider boundary and owned temporary fixtures',
            [sys.executable, '-m', 'unittest', 'discover', '-s',
             'tools/database/tests', '-p', 'test_backup_automation.py', '-v'], root)
        add('Nginx Compose contract (synthetic env, config rendering only)',
            [sys.executable, '-m', 'unittest', 'discover', '-s',
             'infrastructure/nginx/tests', '-p', 'compose_contract_test.py', '-v'], root)
        add('Attachment Compose defaults and scanner pin (synthetic config only)',
            ['pwsh', '-NoProfile', '-NonInteractive', '-File',
             'services/core-service/scripts/test-attachment-compose.ps1', '-Run'], root)
    if gate in ('mcp-ui', 'all'):
        add('MCP approval UI native Node regressions (no package installation)',
            ['node', '--test', 'tools/mcp/tests/proposal-view.test.cjs'], root)
    if gate == 'mcp-browser':
        add('Chromium MCP login, consent, callback and approval presentation fixtures',
            maven + ['-DfailIfNoTests=true',
                     '-Dtest=McpHttpsSdkIntegrationTest#chromeSubmitsSameOriginFormsAndReachesBothRegisteredCallbacks,'
                     'McpProposalApprovalIntegrationTest#chromeRendersTheBoundFarmAndKeyboardFocusFromTheApprovalResponse',
                     'test'], core, SMARTCATTLE_MCP_BROWSER_SMOKE='1')
    if gate in ('ml', 'all'):
        add('ML tooling locked test environment (no training dependencies)',
            ['uv', 'sync', '--locked', '--no-dev', '--group', 'test', '--no-editable'], ai)
        add('Offline ML manifests, approvals, split and notebook regressions (no training)',
            ['uv', 'run', '--locked', '--no-dev', '--group', 'test', '--no-editable',
             'python', '../../tools/ml/run_tests.py'], ai)
    if gate in ('core', 'all'):
        add('Core full suite (unit, isolated PostgreSQL migrations, Redis, HTTP contracts)',
            maven + ['test'], core)
        add('Core executable and standalone attachment-validator artifacts',
            maven + ['-DskipTests', 'package'], core)
    if gate == 'core-fast':
        add('Core fast lane (non-integration compiled classes with Surefire includesFile)',
            maven + _core_lane_compile_goals(core) + ['&&', 'surefire(manifest-fast, -DfailIfNoTests=true)'], core)
    if gate == 'core-shard':
        lane = f'shard-{shard_index}'
        add(f'Core integration {lane}/{shard_count} (compiled classes with Surefire includesFile)',
            maven + _core_lane_compile_goals(core) + ['&&', f'surefire(manifest-{lane}, -DfailIfNoTests=true)'], core)
    if gate == 'core-package':
        add('Core executable and standalone attachment-validator artifacts',
            maven + ['-DskipTests', 'package'], core)
        add('Verify production Core JARs exclude test-only evaluation classes',
            [sys.executable, str(root / 'tools' / 'ci' / 'check_core_artifacts.py'),
             'target/core-service-0.0.1-SNAPSHOT.jar',
             'target/core-service-0.0.1-SNAPSHOT-attachment-validator.jar'], core)
    if gate in ('vision', 'all'):
        add('Vision Service locked test install', ['uv', 'sync', '--locked', '--no-dev', '--group', 'test', '--no-editable'], ai)
        add('Vision Service full test suite including real ONNX and NumPy/Pillow quality checks',
            ['uv', 'run', '--locked', '--no-dev', '--group', 'test', '--no-editable', 'python', '-m', 'unittest',
             'discover', '-s', 'tests', '-v'], ai)
        add('Vision Service installed lean-runtime regression tests',
            ['uv', 'run', '--locked', '--no-dev', '--group', 'test', '--no-editable', 'python', '-m', 'unittest',
             'discover', '-s', '../../tools/ci/vision_tests', '-v'], ai)
        add('Vision Service wheel and source distribution', ['uv', 'build', '--no-sources'], ai)
        add('Vision Service real loopback Uvicorn smoke',
            ['uv', 'run', '--locked', '--no-dev', '--group', 'test', '--no-editable', 'python', '../../tools/ci/vision_smoke.py'], ai)
    if gate in ('contract', 'all'):
        add('Core-to-FastAPI contract (local process, model intentionally unavailable)',
            maven + ['-Dtest=Vision*ContractTest,VisionFastApiSmokeTest',
                     f'-Dvision.smoke.python={python}', 'test'], core,
            AI_DISABLE_MODEL='true')
    if gate in ('docker', 'all'):
        for service, directory in (('core', core), ('vision', ai)):
            add(f'{service} Dockerfile build checks',
                ['docker', 'build', '--check', str(directory)], root)
            add(f'{service} image build (disposable hosted runner only)',
                ['docker', 'build', '--tag', f'smartcattle-ci-{service}', str(directory)], root)
        add('Vision Service built-image smoke (no external network)',
            ['docker', 'run', '--rm', '--network', 'none', '--entrypoint', 'python',
             '--mount', f'type=bind,source={root / "tools/ci"},target=/ci-tools,readonly',
             'smartcattle-ci-vision', '/ci-tools/vision_smoke.py'], root)
        add('Core built-image non-root user and both packaged artifacts',
            ['docker', 'run', '--rm', '--network', 'none', '--entrypoint', 'sh',
             'smartcattle-ci-core', '-c',
             'test "$(id -u)" != 0 && test -s /app/app.jar && '
             'test -s /app/attachment-validator.jar'], root)
        gateway_dockerfile = root / 'apps/web-admin/Dockerfile'
        add('Gateway release-artifact Dockerfile checks',
            ['docker', 'build', '--check', '--file', str(gateway_dockerfile),
             '--target', 'gateway', str(root)], root)
        add('Gateway release-artifact image build (config and Web Admin assets together)',
            ['docker', 'build', '--file', str(gateway_dockerfile), '--target', 'gateway',
             '--tag', 'smartcattle-ci-gateway', str(root)], root)
        add('Gateway built-image nginx syntax and non-empty compiled assets (no external network)',
            [sys.executable, 'infrastructure/nginx/tests/gateway_smoke.py',
             '--release-image', 'smartcattle-ci-gateway'], root)
        # The runtime harness deliberately never pulls; cache its pinned fixture
        # explicitly on the disposable hosted runner before owned-container tests.
        add('Pinned Nginx fixture image for provider-free gateway runtime tests',
            ['docker', 'pull', 'nginx:1.30.9-alpine3.24'], root)
        add('Gateway dev/prod runtime smoke (16 tests, uniquely owned containers and cleanup)',
            [sys.executable, 'infrastructure/nginx/tests/gateway_smoke.py'], root)
    return steps


def execute(steps, environment):
    for step in steps:
        print(f'Gate: {step["name"]}', flush=True)
        try:
            result = subprocess.run(step['command'], cwd=step['cwd'],
                                    env=dict(environment, **step['environment']), check=False)
        except OSError as error:
            print(f'Gate could not start: {error}', file=sys.stderr)
            return 1
        if result.returncode:
            return result.returncode
    return 0


def require_no_dotenv(root):
    # ConfigData imports are processed per document. In addition to the Spring
    # overrides, refuse a checkout containing either configured local import.
    # Check existence only; never read or change the user's configuration.
    if any(path.exists() for path in (root / '.env', root / 'services/core-service/.env')):
        raise ValueError('Core/contract gates require a clean checkout without .env; leave local files untouched.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        'gate',
        choices=(
            'provider-free', 'mcp-ui', 'mcp-browser', 'ml', 'api-contract',
            'core', 'core-fast', 'core-shard', 'core-package', 'verify-core-evidence',
            'vision', 'contract', 'docker', 'all',
        ),
    )
    parser.add_argument('--dry-run', action='store_true', help='Print commands; execute nothing')
    parser.add_argument('--isolated-services', action='store_true',
                        help='Confirm dedicated loopback smartcattle_test and Redis :16379 are disposable')
    parser.add_argument('--postgres-port', type=int, choices=(55432, 15432), default=55432)
    parser.add_argument('--test-credentials-from-env', action='store_true',
                        help='Use only SMARTCATTLE_TEST_DB_USERNAME/PASSWORD with isolated-services acknowledgement')
    parser.add_argument('--shard-index', type=int, default=None, help='1-based shard index for core-shard')
    parser.add_argument('--shard-count', type=int, default=4, help='Total integration shard count')
    parser.add_argument('--evidence-dir', type=Path, default=None, help='Artifact directory for verify-core-evidence')
    parser.add_argument('--git-sha', default=None, help='Expected git SHA recorded in lane receipts')
    options = parser.parse_args()
    root = Path(__file__).resolve().parents[2]
    if options.shard_count < 1:
        parser.error('--shard-count must be >= 1')
    if options.gate == 'core-shard':
        if options.shard_index is None or not (1 <= options.shard_index <= options.shard_count):
            parser.error('--shard-index must be between 1 and --shard-count for core-shard')
    if options.gate == 'verify-core-evidence' and options.evidence_dir is None:
        parser.error('--evidence-dir is required for verify-core-evidence')
    if options.test_credentials_from_env and not options.isolated_services:
        parser.error('--test-credentials-from-env requires --isolated-services')
    if not options.dry_run:
        if options.gate in ('core', 'core-fast', 'core-shard', 'mcp-browser', 'all') and not options.isolated_services:
            parser.error('Core writes test fixtures: --isolated-services is required. Never use devDB.')
        if options.gate in ('docker', 'all') and not (
            os.environ.get('GITHUB_ACTIONS') == 'true'
            and os.environ.get('RUNNER_ENVIRONMENT') == 'github-hosted'
        ):
            parser.error('Docker gates require a disposable GitHub-hosted runner; no local daemon mutations.')
        if options.gate in ('core', 'core-fast', 'core-shard', 'core-package', 'mcp-browser', 'contract', 'all'):
            try:
                require_no_dotenv(root)
            except ValueError as error:
                parser.error(str(error))

    if options.gate == 'verify-core-evidence':
        if options.dry_run:
            print(f'Verify core evidence in {options.evidence_dir} (shards={options.shard_count})')
            return 0
        try:
            summary = verify_core_evidence(
                options.evidence_dir,
                integration_shards=options.shard_count,
                require_git_sha=options.git_sha,
            )
        except ValueError as error:
            print(f'Core completeness verification failed: {error}', file=sys.stderr)
            return 1
        print(json.dumps(summary, indent=2))
        return 0

    steps = plan(options.gate, root, shard_index=options.shard_index, shard_count=options.shard_count)
    if options.dry_run:
        for step in steps:
            print(f'{step["name"]}\n  cwd: {step["cwd"]}\n  command: {step["command"]}')
        return 0
    credentials = None
    if options.test_credentials_from_env:
        credentials = {'username': os.environ.get('SMARTCATTLE_TEST_DB_USERNAME'),
                       'password': os.environ.get('SMARTCATTLE_TEST_DB_PASSWORD')}
    try:
        environment = test_environment(os.environ, options.postgres_port, credentials)
    except ValueError as error:
        parser.error(str(error))

    if options.gate in ('core-fast', 'core-shard'):
        lane = 'fast' if options.gate == 'core-fast' else f'shard-{options.shard_index}'
        return run_core_lane(
            root / 'services/core-service',
            environment,
            lane,
            integration_shards=options.shard_count,
            git_sha=options.git_sha or os.environ.get('GITHUB_SHA'),
        )
    return execute(steps, environment)


if __name__ == '__main__':
    raise SystemExit(main())
