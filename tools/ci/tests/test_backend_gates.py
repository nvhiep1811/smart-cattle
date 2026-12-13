"""Safety and execution contracts for the backend gate runner (stdlib only)."""

import importlib.util
from contextlib import redirect_stdout
import io
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile


RUNNER = Path(__file__).resolve().parents[1] / 'backend_gates.py'


class BackendGatesTest(unittest.TestCase):
    def setUp(self):
        self.assertTrue(RUNNER.is_file(), 'Missing repeatable backend gate runner')
        spec = importlib.util.spec_from_file_location('backend_gates', RUNNER)
        self.runner = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.runner)

    def test_environment_drops_provider_credentials_and_config_overrides(self):
        environment = self.runner.test_environment({
            'PATH': os.environ.get('PATH', ''),
            'GEMINI_API_KEY': 'must-not-leak', 'R2_SECRET_ACCESS_KEY': 'must-not-leak',
            'SPRING_APPLICATION_JSON': '{"spring.datasource.url":"unsafe"}',
            'JAVA_TOOL_OPTIONS': '-Dgemini.smoke.enabled=true',
            'MAVEN_OPTS': '-Dattachments.live=true',
            'AI_MODEL_PATH': 'not-the-packaged-model',
            'SPRING_DATASOURCE_URL': 'jdbc:postgresql://localhost:5432/dev',
        })
        for variable in ('GEMINI_API_KEY', 'R2_SECRET_ACCESS_KEY', 'SPRING_APPLICATION_JSON',
                         'JAVA_TOOL_OPTIONS', 'MAVEN_OPTS', 'AI_MODEL_PATH'):
            self.assertNotIn(variable, environment)
        self.assertEqual(environment['SPRING_CONFIG_IMPORT'], '')
        self.assertEqual(environment['SPRING_DATASOURCE_URL'],
                         'jdbc:postgresql://localhost:55432/smartcattle_test')
        self.assertEqual(environment['SPRING_DATA_REDIS_PORT'], '16379')
        self.assertEqual(environment['SPRING_DATA_REDIS_DATABASE'], '15')

    def test_core_refuses_unacknowledged_database_writes(self):
        result = subprocess.run([sys.executable, str(RUNNER), 'core'],
                                capture_output=True, text=True)
        self.assertEqual(result.returncode, 2)
        self.assertIn('--isolated-services', result.stderr)
        self.assertNotIn('unrecognized arguments', result.stderr)

    def test_explicit_alternate_test_port_preserves_environment_boundary(self):
        environment = self.runner.test_environment(
            {'SPRING_DATASOURCE_PASSWORD': 'dev-secret', 'GEMINI_API_KEY': 'not-forwarded'},
            postgres_port=15432,
            test_credentials={'username': 'test-role', 'password': 'fixture-only'})
        self.assertEqual(environment['SPRING_DATASOURCE_URL'],
                         'jdbc:postgresql://localhost:15432/smartcattle_test')
        self.assertEqual(environment['SPRING_DATASOURCE_USERNAME'], 'test-role')
        self.assertEqual(environment['SPRING_DATASOURCE_PASSWORD'], 'fixture-only')
        self.assertNotIn('GEMINI_API_KEY', environment)
        self.assertEqual(environment['PAYOS_ENABLED'], 'false')

    def test_test_environment_rejects_dev_ports_and_incomplete_credentials(self):
        for port in (5432, 0, 65536, '15432', True):
            with self.subTest(port=port), self.assertRaises(ValueError):
                self.runner.test_environment({}, postgres_port=port)
        for credentials in ({'username': 'test-role'}, {'username': '', 'password': 'x'},
                            {'username': 'test-role', 'password': ''}):
            with self.subTest(credentials='redacted'), self.assertRaises(ValueError):
                self.runner.test_environment({}, test_credentials=credentials)

    def test_cli_accepts_alternate_dedicated_port_for_dry_run_only(self):
        result = subprocess.run([sys.executable, str(RUNNER), 'core', '--dry-run',
                                 '--postgres-port', '15432'], capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_explicit_credentials_opt_in_requires_isolated_services(self):
        result = subprocess.run([sys.executable, str(RUNNER), 'contract',
                                 '--test-credentials-from-env'], capture_output=True, text=True)
        self.assertEqual(result.returncode, 2)
        self.assertIn('--isolated-services', result.stderr)
        self.assertNotIn('unrecognized arguments', result.stderr)

    def test_disabled_payos_environment_still_satisfies_core_origin_validation(self):
        # Disabled transport does not bypass PayOsProperties' HTTPS origin check.
        # A loopback URL here breaks every Spring context before tests can run.
        environment = self.runner.test_environment({})
        self.assertEqual(environment['PAYOS_ENABLED'], 'false')
        self.assertEqual(environment['PAYOS_BASE_URL'], 'https://api-merchant.payos.vn')
        for credential in ('PAYOS_CLIENT_ID', 'PAYOS_API_KEY', 'PAYOS_CHECKSUM_KEY'):
            self.assertNotIn(credential, environment)

    def test_suite_environment_does_not_configure_runtime_service(self):
        environment = self.runner.test_environment({'AI_SERVICE_TOKEN': 'inherited-token'})
        self.assertNotIn('AI_SERVICE_TOKEN', environment)

    def test_dotenv_checkout_is_rejected_without_reading_contents(self):
        self.assertTrue(hasattr(self.runner, 'require_no_dotenv'), 'Missing .env checkout guard')
        with tempfile.TemporaryDirectory(dir=RUNNER.parent) as temporary:
            root = Path(temporary)
            self.runner.require_no_dotenv(root)
            (root / '.env').touch()
            with self.assertRaisesRegex(ValueError, 'clean checkout'):
                self.runner.require_no_dotenv(root)

    def test_docker_refuses_local_daemon_mutation(self):
        environment = dict(os.environ, GITHUB_ACTIONS='false', RUNNER_ENVIRONMENT='self-hosted')
        result = subprocess.run([sys.executable, str(RUNNER), 'docker'],
                                env=environment, capture_output=True, text=True)
        self.assertEqual(result.returncode, 2)
        self.assertIn('GitHub-hosted', result.stderr)

    def test_core_runs_full_suite_and_package_with_live_opt_ins_disabled(self):
        steps = self.runner.plan('core', Path('repo').resolve())
        tests, package = steps
        self.assertIn('test', tests['command'])
        self.assertFalse(any(arg.startswith('-Dtest=') for arg in tests['command']))
        for flag in ('-Dgemini.smoke.enabled=false', '-Dai.provider.e2e.enabled=false',
                     '-Dattachments.live=false', '-Dvision.scope.live=false', '-Dphase1c.demo=false'):
            self.assertIn(flag, tests['command'])
        self.assertIn('package', package['command'])
        self.assertIn('-DskipTests', package['command'])
        self.assertIn('-Dspring.config.import=', tests['command'])

    def test_package_check_rejects_evaluation_classes_in_either_production_jar(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            artifact_dir = root / 'target'
            artifact_dir.mkdir()
            boot = artifact_dir / 'core-service-0.0.1-SNAPSHOT.jar'
            validator = artifact_dir / 'core-service-0.0.1-SNAPSHOT-attachment-validator.jar'
            check = self.runner.plan('core-package', RUNNER.parents[2])[-1]['command']

            def write_jar(path, entry):
                with ZipFile(path, 'w') as jar:
                    jar.writestr(entry, b'synthetic fixture')

            def run_check():
                return subprocess.run(check, cwd=root, capture_output=True, text=True)

            write_jar(boot, 'BOOT-INF/classes/com/smartcattle/core_service/CoreServiceApplication.class')
            write_jar(validator, 'com/smartcattle/core_service/validation/Validator.class')
            clean = run_check()
            self.assertEqual(clean.returncode, 0, clean.stderr)

            for path, entry in (
                (boot, 'BOOT-INF/classes/com/smartcattle/core_service/integration/ai/gateway/CoArenaGatewayTestConfig.class'),
                (validator, 'com/smartcattle/core_service/integration/ai/gateway/CoArenaLiveEvaluationIntegrationTest$Harness.class'),
            ):
                with self.subTest(artifact=path.name):
                    with ZipFile(path, 'a') as jar:
                        jar.writestr(entry, b'synthetic test-only fixture')
                    rejected = run_check()
                    self.assertNotEqual(rejected.returncode, 0)
                    self.assertIn(entry, rejected.stderr)
                    write_jar(path, 'META-INF/MANIFEST.MF')

    def test_contract_starts_real_loopback_ai_without_a_model(self):
        step, = self.runner.plan('contract', Path('repo').resolve())
        self.assertIn('-Dtest=Vision*ContractTest,VisionFastApiSmokeTest', step['command'])
        self.assertTrue(any(arg.startswith('-Dvision.smoke.python=') for arg in step['command']))
        self.assertEqual(step['environment']['AI_DISABLE_MODEL'], 'true')

    def test_api_contract_gate_runs_only_explicit_context_free_contracts(self):
        steps = self.runner.plan('api-contract', Path('repo').resolve())
        self.assertEqual(len(steps), 1, 'Missing explicit context-free API contract gate')
        step = steps[0]
        selector = next(arg for arg in step['command'] if arg.startswith('-Dtest='))
        self.assertEqual(selector, '-Dtest=com.smartcattle.core_service.contract.*Test,'
                         'EmailDeploymentConfigurationTest,AgentAdviceOpenApiContractTest,AttachmentContractTest')
        self.assertEqual(step['command'][-1], 'test')
        self.assertIn('-Dspring.config.import=', step['command'])
        self.assertNotIn('package', step['command'])
        self.assertFalse(any('vision.smoke' in arg for arg in step['command']))
        self.assertEqual(step['environment'], {})

    def test_api_contract_cli_dry_run_accepts_without_service_or_provider_opt_ins(self):
        result = subprocess.run([sys.executable, str(RUNNER), 'api-contract', '--dry-run'],
                                capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('OpenApi', result.stdout)
        self.assertNotIn('docker', result.stdout)
        self.assertNotIn('VisionFastApiSmokeTest', result.stdout)

    def test_ai_runs_existing_suite_smoke_and_locked_build(self):
        steps = self.runner.plan('vision', Path('repo').resolve())
        commands = [step['command'] for step in steps]
        self.assertIn(['uv', 'sync', '--locked', '--no-dev', '--group', 'test', '--no-editable'], commands)
        self.assertIn(['uv', 'run', '--locked', '--no-dev', '--group', 'test', '--no-editable', 'python', '-m', 'unittest',
                       'discover', '-s', 'tests', '-v'], commands)
        self.assertTrue(any('../../tools/ci/vision_smoke.py' in command for command in commands))
        self.assertTrue(any(command[:2] == ['uv', 'build'] for command in commands))

    def test_provider_free_gate_selects_only_architecture_backup_and_compose_contract(self):
        root = Path('repo').resolve()
        steps = self.runner.plan('provider-free', root)
        self.assertEqual([step['command'] for step in steps], [
            [sys.executable, '-m', 'unittest', 'discover', '-s',
             'tools/architecture/tests', '-v'],
            [sys.executable, '-m', 'unittest', 'discover', '-s',
             'tools/database/tests', '-p', 'test_backup_automation.py', '-v'],
            [sys.executable, '-m', 'unittest', 'discover', '-s',
             'infrastructure/nginx/tests', '-p', 'compose_contract_test.py', '-v'],
            ['pwsh', '-NoProfile', '-NonInteractive', '-File',
             'services/core-service/scripts/test-attachment-compose.ps1', '-Run'],
        ])
        self.assertTrue(all(step['cwd'] == root for step in steps))
        self.assertTrue(all(step['environment'] == {} for step in steps))

    def test_provider_free_cli_needs_no_database_or_docker_mutation_opt_in(self):
        result = subprocess.run([sys.executable, str(RUNNER), 'provider-free', '--dry-run'],
                                capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('test_backup_automation.py', result.stdout)
        self.assertIn('compose_contract_test.py', result.stdout)
        self.assertIn('test-attachment-compose.ps1', result.stdout)
        self.assertNotIn('test_role_isolation', result.stdout)

    def test_mcp_ui_gate_executes_native_node_regressions_without_installing_packages(self):
        root = Path('repo').resolve()
        steps = self.runner.plan('mcp-ui', root)
        self.assertEqual([step['command'] for step in steps], [
            ['node', '--test', 'tools/mcp/tests/proposal-view.test.cjs'],
        ])
        self.assertEqual(steps[0]['cwd'], root)
        self.assertEqual(steps[0]['environment'], {})

    def test_ml_gate_runs_offline_tooling_with_the_locked_ai_test_environment(self):
        root = Path('repo').resolve()
        steps = self.runner.plan('ml', root)
        self.assertEqual([step['command'] for step in steps], [
            ['uv', 'sync', '--locked', '--no-dev', '--group', 'test', '--no-editable'],
            ['uv', 'run', '--locked', '--no-dev', '--group', 'test', '--no-editable',
             'python', '../../tools/ml/run_tests.py'],
        ])
        self.assertTrue(all(step['cwd'] == root / 'services/vision-service' for step in steps))
        self.assertTrue(all(step['environment'] == {} for step in steps))

    def test_all_gates_include_ml_and_mcp_ui_regressions(self):
        steps = self.runner.plan('all', Path('repo').resolve())
        commands = [step['command'] for step in steps]
        self.assertIn(['node', '--test', 'tools/mcp/tests/proposal-view.test.cjs'], commands)
        self.assertTrue(any('../../tools/ml/run_tests.py' in command for command in commands))

    def test_ml_and_mcp_ui_cli_allow_dry_runs_without_service_opt_ins(self):
        for gate, expected in (('ml', 'tools/ml/run_tests.py'),
                               ('mcp-ui', 'tools/mcp/tests/proposal-view.test.cjs')):
            with self.subTest(gate=gate):
                result = subprocess.run([sys.executable, str(RUNNER), gate, '--dry-run'],
                                        capture_output=True, text=True)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn(expected, result.stdout)

    def test_docker_builds_gateway_release_target_and_smokes_packaged_assets(self):
        root = Path('repo').resolve()
        commands = [step['command'] for step in self.runner.plan('docker', root)]
        self.assertIn(['docker', 'build', '--check', '--file',
                       str(root / 'apps/web-admin/Dockerfile'), '--target', 'gateway',
                       str(root)], commands)
        build = ['docker', 'build', '--file', str(root / 'apps/web-admin/Dockerfile'),
                 '--target', 'gateway', '--tag', 'smartcattle-ci-gateway', str(root)]
        self.assertIn(build, commands)
        smoke = next((command for command in commands
                      if command[:2] == [sys.executable, 'infrastructure/nginx/tests/gateway_smoke.py']
                      and '--release-image' in command), None)
        self.assertIsNotNone(smoke, 'Missing gateway release-artifact smoke')
        self.assertEqual(smoke, [sys.executable, 'infrastructure/nginx/tests/gateway_smoke.py',
                                 '--release-image', 'smartcattle-ci-gateway'])
        self.assertLess(commands.index(build), commands.index(smoke))

    def test_gateway_release_image_smoke_mounts_ephemeral_tls_certs_and_cleans_up(self):
        smoke_path = Path(__file__).resolve().parents[3] / 'infrastructure/nginx/tests/gateway_smoke.py'
        spec = importlib.util.spec_from_file_location('gateway_smoke', smoke_path)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)

        observed = []
        created_cert_dirs = []
        original_docker = module.docker
        original_create = module.create_ephemeral_tls_material
        try:
            def capturing_create():
                tls_dir, material, ca_file = original_create()
                created_cert_dirs.append(material)
                self.assertTrue((material / 'fullchain.pem').is_file())
                self.assertTrue((material / 'privkey.pem').is_file())
                return tls_dir, material, ca_file

            module.create_ephemeral_tls_material = capturing_create
            module.docker = lambda *args, check=True: observed.append(args)
            module.smoke_release_image('smartcattle-ci-gateway')
        finally:
            module.docker = original_docker
            module.create_ephemeral_tls_material = original_create

        self.assertEqual(len(observed), 1)
        args = observed[0]
        self.assertEqual(args[:4], ('run', '--rm', '--network', 'none'))
        self.assertEqual(args[4], '--mount')
        self.assertTrue(args[5].endswith(',target=/run/gateway-certs,readonly'))
        self.assertEqual(args[-5:-2], ('--entrypoint', 'sh', 'smartcattle-ci-gateway'))
        self.assertEqual(args[args.index('--cap-drop') + 1], 'ALL')
        self.assertEqual(args[args.index('--sysctl') + 1], 'net.ipv4.ip_unprivileged_port_start=80')
        self.assertIn('nginx -t', args[-1])
        self.assertIn('test -s /usr/share/nginx/html/index.html', args[-1])
        self.assertIn('/usr/share/nginx/html/assets', args[-1])
        self.assertIn("-name '*.js'", args[-1])
        self.assertIn("-name '*.css'", args[-1])
        self.assertEqual(len(created_cert_dirs), 1)
        self.assertFalse(created_cert_dirs[0].exists())

    def test_gateway_smoke_chooses_non_overlapping_explicit_subnet(self):
        smoke_path = Path(__file__).resolve().parents[3] / 'infrastructure/nginx/tests/gateway_smoke.py'
        spec = importlib.util.spec_from_file_location('gateway_smoke_subnet', smoke_path)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)

        original_docker = module.docker
        try:
            def fake_docker(*args, check=True):
                class Result:
                    def __init__(self, stdout):
                        self.stdout = stdout
                if args[:2] == ('network', 'ls'):
                    return Result('net1\n')
                if args[:2] == ('network', 'inspect'):
                    return Result(json.dumps([{'IPAM': {'Config': [{'Subnet': '172.30.0.0/24'}]}}]))
                raise AssertionError(f'Unexpected docker call: {args}')

            module.docker = fake_docker
            chosen = module.choose_isolated_subnet()
        finally:
            module.docker = original_docker

        self.assertEqual(str(chosen), '172.30.1.0/24')

    def test_docker_pulls_pinned_nginx_before_running_owned_gateway_fixtures(self):
        root = Path('repo').resolve()
        commands = [step['command'] for step in self.runner.plan('docker', root)]
        pull = ['docker', 'pull', 'nginx:1.30.9-alpine3.24']
        runtime = [sys.executable, 'infrastructure/nginx/tests/gateway_smoke.py']
        self.assertIn(pull, commands)
        self.assertIn(runtime, commands)
        self.assertLess(commands.index(pull), commands.index(runtime))
        self.assertFalse(any('compose' in command for command in commands))

    def test_execution_stops_after_first_failure_and_preserves_exit_code(self):
        steps = [
            {'name': 'intentional failure', 'command': [sys.executable, '-c', 'raise SystemExit(7)'],
             'cwd': RUNNER.parent, 'environment': {}},
            {'name': 'must not run', 'command': [sys.executable, '-c', 'raise SystemExit(9)'],
             'cwd': RUNNER.parent, 'environment': {}},
        ]
        self.assertEqual(self.runner.execute(steps, self.runner.test_environment(os.environ)), 7)

    def test_dry_run_is_read_only_without_database_acknowledgement(self):
        result = subprocess.run([sys.executable, str(RUNNER), 'all', '--dry-run'],
                                capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('VisionFastApiSmokeTest', result.stdout)
        self.assertIn('docker', result.stdout)

    def _write_synthetic_classfile(self, root, rel_path, access_flags=0x0021):
        # Minimal valid JVM classfile with 1 CONSTANT_Utf8 + 1 CONSTANT_Long (2 slots) + access_flags
        utf8_bytes = b'Fixture'
        payload = (
            b'\xca\xfe\xba\xbe'
            + struct.pack('>HHH', 0, 69, 4)  # minor=0, major=69, cp_count=4 (slots 1..3)
            + b'\x01' + struct.pack('>H', len(utf8_bytes)) + utf8_bytes  # slot 1
            + b'\x05' + struct.pack('>q', 42)  # slot 2..3 (Long takes 2 cp slots)
            + struct.pack('>H', access_flags)
        )
        target = root / rel_path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(payload)

    def _write_surefire_xml(self, reports_dir, fqcn, tests=1, errors=0, failures=0, skipped=0):
        reports_dir.mkdir(parents=True, exist_ok=True)
        xml = (
            '<?xml version="1.0" encoding="UTF-8"?>\n'
            f'<testsuite name="{fqcn}" time="0.1" tests="{tests}" errors="{errors}" '
            f'skipped="{skipped}" failures="{failures}"/>\n'
        )
        (reports_dir / f'TEST-{fqcn}.xml').write_text(xml, encoding='utf-8')

    def test_discovery_skips_abstract_interface_enum_and_nested_classes(self):
        with tempfile.TemporaryDirectory(prefix='sc-class-disc-', dir=Path(__file__).parent) as tmp:
            tc = Path(tmp) / 'test-classes'
            self._write_synthetic_classfile(tc, 'com/smartcattle/core_service/domain/FastTest.class', 0x0021)
            self._write_synthetic_classfile(tc, 'com/smartcattle/core_service/CoreServiceApplicationTests.class', 0x0021)
            self._write_synthetic_classfile(tc, 'com/smartcattle/core_service/integration/agent/ModeOffIntegrationTest.class', 0x0000)
            self._write_synthetic_classfile(tc, 'com/smartcattle/core_service/integration/agent/ModeOffIntegrationTest$NestedCase.class', 0x0021)
            self._write_synthetic_classfile(tc, 'com/smartcattle/core_service/integration/agent/AbstractBaseTest.class', 0x0421)
            self._write_synthetic_classfile(tc, 'com/smartcattle/core_service/integration/agent/MarkerTest.class', 0x0601)  # interface
            self._write_synthetic_classfile(tc, 'com/smartcattle/core_service/integration/agent/KindTest.class', 0x4011)    # enum
            self._write_synthetic_classfile(tc, 'com/smartcattle/core_service/integration/agent/HelperFixture.class', 0x0021)

            discovered = self.runner.discover_compiled_test_classes(tc)
            self.assertEqual(discovered, [
                'com/smartcattle/core_service/CoreServiceApplicationTests.class',
                'com/smartcattle/core_service/domain/FastTest.class',
                'com/smartcattle/core_service/integration/agent/ModeOffIntegrationTest.class',
            ])

    def test_sharding_cli_guards_and_dry_run(self):
        missing_idx = subprocess.run([sys.executable, str(RUNNER), 'core-shard'], capture_output=True, text=True)
        self.assertEqual(missing_idx.returncode, 2)
        bad_idx = subprocess.run([sys.executable, str(RUNNER), 'core-shard', '--shard-index', '5', '--shard-count', '4'],
                                 capture_output=True, text=True)
        self.assertEqual(bad_idx.returncode, 2)
        unisolated = subprocess.run([sys.executable, str(RUNNER), 'core-fast'], capture_output=True, text=True)
        self.assertEqual(unisolated.returncode, 2)
        self.assertIn('--isolated-services', unisolated.stderr)
        dry = subprocess.run([sys.executable, str(RUNNER), 'core-shard', '--shard-index', '2', '--shard-count', '4', '--dry-run'],
                             capture_output=True, text=True)
        self.assertEqual(dry.returncode, 0, dry.stderr)
        self.assertIn('shard-2/4', dry.stdout)

    def _run_lane_with_maven_fixture(self, compile_results, test_exit=0, fresh=False):
        # Run the real lane and its report verifier; only Maven is simulated.
        fake_maven = """
import json, os, shutil, sys
from pathlib import Path

calls = Path('calls.txt')
previous = calls.read_text().splitlines() if calls.exists() else []
goal = sys.argv[-1]
with calls.open('a') as output:
    print(goal, file=output)
if sys.argv[1:] in (['clean', 'test-compile'], ['test-compile']):
    clean = 'clean' in sys.argv
    fresh = os.environ['FRESH_TARGET'] == 'true'
    if clean and fresh:
        print(os.environ['CLEAN_PLUGIN_UNAVAILABLE'], file=sys.stderr)
        sys.exit(1)
    code, text = json.loads(os.environ['COMPILE_RESULTS'])[previous.count('test-compile')]
    print(text)
    if not code:
        if clean:
            Path('target/test-classes/com/smartcattle/core_service/domain/StaleTest.class').unlink()
        shutil.copytree('fixture-classes', 'target/test-classes', dirs_exist_ok=True)
    sys.exit(code)
if goal != 'test' or not any(arg.startswith('-Dsurefire.includesFile=') for arg in sys.argv):
    sys.exit(99)
code = int(os.environ['TEST_EXIT'])
if code:
    print(json.loads(os.environ['COMPILE_RESULTS'])[0][1], file=sys.stderr)
suite = 'com.smartcattle.core_service.domain.FastTest'
reports = Path('target/surefire-reports')
reports.mkdir(parents=True)
(reports / f'TEST-{suite}.xml').write_text(
    f'<testsuite name="{suite}" tests="1" errors="0" failures="{int(bool(code))}"/>')
sys.exit(code)
"""
        with tempfile.TemporaryDirectory(prefix='sc-maven-retry-') as tmp:
            core = Path(tmp)
            tc = core / 'fixture-classes'
            self._write_synthetic_classfile(tc, 'com/smartcattle/core_service/domain/FastTest.class')
            self._write_synthetic_classfile(
                tc, 'com/smartcattle/core_service/integration/FarmIntegrationTest.class')
            if not fresh:
                self._write_synthetic_classfile(
                    core / 'target/test-classes', 'com/smartcattle/core_service/domain/StaleTest.class')
            env = {
                **self.runner.test_environment(os.environ),
                'COMPILE_RESULTS': json.dumps(compile_results), 'TEST_EXIT': str(test_exit),
                'FRESH_TARGET': 'true' if fresh else 'false',
                'CLEAN_PLUGIN_UNAVAILABLE': self.CENTRAL_RATE_LIMIT,
            }
            output = io.StringIO()
            with (patch.object(self.runner, 'core_maven_command', return_value=[sys.executable, '-c', fake_maven]),
                  patch('time.sleep'), redirect_stdout(output)):
                result = self.runner.run_core_lane(core, env, 'fast', integration_shards=1, git_sha='fixture-sha')
            report = core / 'target/ci-sharding/receipt-fast.json'
            return (result, (core / 'calls.txt').read_text().splitlines(),
                    json.loads(report.read_text(encoding='utf-8')) if report.is_file() else None, output.getvalue())

    CENTRAL_RATE_LIMIT = (
        '\x1b[31m[ERROR]\x1b[0m Plugin org.apache.maven.plugins:maven-clean-plugin:3.5.0 '
        'could not be resolved:\norg.apache.maven.plugins:maven-clean-plugin:pom:3.5.0 (absent): '
        'Could not transfer artifact org.apache.maven.plugins:maven-clean-plugin:pom:3.5.0 '
        'from/to central (https://repo.maven.apache.org/maven2): status\n'
        'code: 429, reason phrase: Too Many Requests (429)'
    )

    def test_fresh_core_lane_runs_surefire_when_clean_plugin_is_unavailable(self):
        result, calls, receipt, _ = self._run_lane_with_maven_fixture(
            [(0, '[INFO] BUILD SUCCESS')], fresh=True)
        self.assertEqual(result, 0)
        self.assertEqual(calls, ['test-compile', 'test'])
        self.assertTrue(receipt['verified_complete'])

    def test_core_lane_with_prior_output_cleans_stale_classes_before_surefire(self):
        result, calls, receipt, _ = self._run_lane_with_maven_fixture([(0, '[INFO] BUILD SUCCESS')])
        self.assertEqual(result, 0)
        self.assertEqual(calls, ['test-compile', 'test'])
        self.assertTrue(receipt['verified_complete'])
        self.assertEqual(receipt['actual_fqcns'], ['com.smartcattle.core_service.domain.FastTest'])

    def test_core_lane_recovers_from_maven_central_compile_rate_limit(self):
        result, calls, receipt, output = self._run_lane_with_maven_fixture(
            [(1, self.CENTRAL_RATE_LIMIT), (0, '[INFO] BUILD SUCCESS')])
        self.assertEqual(result, 0)
        self.assertEqual(calls, ['test-compile', 'test-compile', 'test'])
        self.assertTrue(receipt['verified_complete'])
        self.assertEqual(receipt['git_sha'], 'fixture-sha')
        self.assertIn('Too Many Requests (429)', output)

    def test_core_lane_caps_repeated_maven_central_compile_rate_limits(self):
        result, calls, receipt, _ = self._run_lane_with_maven_fixture([(17, self.CENTRAL_RATE_LIMIT)] * 3)
        self.assertEqual(result, 17)
        self.assertEqual(calls, ['test-compile'] * 3)
        self.assertIsNone(receipt)

    def test_core_lane_does_not_retry_other_errors_or_a_noncentral_rate_limit(self):
        for message in (
            '[ERROR] Compilation failed at source line 429',
            self.CENTRAL_RATE_LIMIT.replace('429', '403'),
            self.CENTRAL_RATE_LIMIT.replace('repo.maven.apache.org', 'mirror.invalid'),
        ):
            with self.subTest(message=message):
                result, calls, receipt, _ = self._run_lane_with_maven_fixture([(6, message)])
                self.assertEqual(result, 6)
                self.assertEqual(calls, ['test-compile'])
                self.assertIsNone(receipt)

    def test_core_lane_does_not_retry_surefire_even_if_it_prints_a_rate_limit(self):
        result, calls, receipt, _ = self._run_lane_with_maven_fixture([(0, self.CENTRAL_RATE_LIMIT)], test_exit=7)
        self.assertEqual(result, 7)
        self.assertEqual(calls, ['test-compile', 'test'])
        self.assertFalse(receipt['verified_complete'])

    def test_manifest_partition_and_cross_lane_evidence_verification(self):
        classes = [
            'com/smartcattle/core_service/CoreServiceApplicationTests.class',
            'com/smartcattle/core_service/domain/DomainIntegrationTest.class',
            'com/smartcattle/core_service/integration/agent/AlphaIntegrationTest.class',
            'com/smartcattle/core_service/integration/agent/BetaIntegrationTest.class',
            'com/smartcattle/core_service/integration/subscription/GammaIntegrationTest.class',
            'com/smartcattle/core_service/integration/operations/DeltaIntegrationTest.class',
        ]
        with tempfile.TemporaryDirectory(prefix='sc-evidence-', dir=Path(__file__).parent) as tmp:
            root = Path(tmp)
            tc = root / 'test-classes'
            for rel in classes:
                self._write_synthetic_classfile(tc, rel, 0x0021)

            evidence_dir = root / 'evidence'
            partition = self.runner.partition_core_classes(classes, integration_shards=2)
            self.assertEqual(set(partition), {'fast', 'shard-1', 'shard-2'})
            combined = [item for items in partition.values() for item in items]
            self.assertEqual(len(combined), len(classes))
            self.assertEqual(set(combined), set(classes))

            for lane in ('fast', 'shard-1', 'shard-2'):
                lane_root = evidence_dir / f'core-lane-evidence-{lane}'
                ci_dir = lane_root / 'ci-sharding'
                reports_dir = lane_root / 'surefire-reports'
                prepared = self.runner.prepare_lane_manifest(tc, ci_dir, lane, integration_shards=2)
                for rel in prepared['expected_classes']:
                    self._write_surefire_xml(reports_dir, self.runner.class_path_to_fqcn(rel), tests=2)
                receipt = self.runner.verify_lane_reports(reports_dir, prepared, ci_dir, maven_exit_code=0, git_sha='abc123')
                self.assertTrue(receipt['verified_complete'])

            summary = self.runner.verify_core_evidence(evidence_dir, integration_shards=2, require_git_sha='abc123')
            self.assertEqual(summary['status'], 'PASS')
            self.assertEqual(summary['total_classes'], len(classes))
            self.assertEqual(summary['total_tests'], len(classes) * 2)

            # Negative 1: wrong git SHA must fail
            with self.assertRaisesRegex(ValueError, 'git_sha mismatch'):
                self.runner.verify_core_evidence(evidence_dir, integration_shards=2, require_git_sha='deadbeef')

            # Negative 2: missing XML report in one shard must fail
            shard2_xml = next((evidence_dir / 'core-lane-evidence-shard-2' / 'surefire-reports').glob('TEST-*.xml'))
            saved_name = shard2_xml
            saved_bytes = shard2_xml.read_bytes()
            shard2_xml.unlink()
            with self.assertRaisesRegex(ValueError, 'XML mismatch'):
                self.runner.verify_core_evidence(evidence_dir, integration_shards=2, require_git_sha='abc123')
            saved_name.write_bytes(saved_bytes)

            # Negative 3: universe drift on one lane receipt must fail
            receipt_file = evidence_dir / 'core-lane-evidence-shard-1' / 'ci-sharding' / 'receipt-shard-1.json'
            receipt_data = json.loads(receipt_file.read_text(encoding='utf-8'))
            receipt_data['universe_sha256'] = '0' * 64
            receipt_file.write_text(json.dumps(receipt_data), encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'Corrupt universe digest|different test universe'):
                self.runner.verify_core_evidence(evidence_dir, integration_shards=2, require_git_sha='abc123')

    def test_validate_manifest_rejects_empty_duplicate_wildcard_and_abstract(self):
        with tempfile.TemporaryDirectory(prefix='sc-manifest-val-', dir=Path(__file__).parent) as tmp:
            root = Path(tmp)
            tc = root / 'test-classes'
            self._write_synthetic_classfile(tc, 'com/smartcattle/core_service/domain/ConcreteTest.class', 0x0021)
            self._write_synthetic_classfile(tc, 'com/smartcattle/core_service/domain/AbstractBaseTest.class', 0x0421)

            manifest = root / 'manifest.txt'
            manifest.write_text('', encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'empty'):
                self.runner.validate_manifest_file(manifest, tc)

            entry = 'com/smartcattle/core_service/domain/ConcreteTest.class'
            manifest.write_text(f'{entry}\n{entry}\n', encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'Duplicate'):
                self.runner.validate_manifest_file(manifest, tc)

            manifest.write_text('com/smartcattle/**\n', encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'Invalid manifest pattern'):
                self.runner.validate_manifest_file(manifest, tc)

            manifest.write_text('com/smartcattle/core_service/domain/AbstractBaseTest.class\n', encoding='utf-8')
            with self.assertRaisesRegex(ValueError, 'not a concrete class'):
                self.runner.validate_manifest_file(manifest, tc)

    def test_backend_ci_workflow_sharding_and_sha_pinning_contract(self):
        workflow_path = Path(__file__).resolve().parents[3] / '.github/workflows/backend-ci.yml'
        workflow = workflow_path.read_text(encoding='utf-8')
        import re
        uses_lines = re.findall(r'uses:\s*(\S+)', workflow)
        self.assertTrue(uses_lines)
        for target in uses_lines:
            if target == './.github/workflows/frontend-ci.yml':
                continue
            self.assertRegex(
                target, r'^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+@[0-9a-f]{40}$',
                f'Action reference must be pinned to a 40-char commit SHA: {target}',
            )
        self.assertIn('fail-fast: false', workflow)
        self.assertIn('shard: [1, 2, 3, 4]', workflow)
        self.assertIn('name: Core tests, isolated migrations and package', workflow)
        self.assertIn('verify-core-evidence', workflow)
        self.assertIn('core-package', workflow)
        self.assertIn('name: Backend required gate', workflow)
        self.assertIn('needs: [scope, web, mobile, provider-free, tooling, backup-boundary, '
                      'core-fast, core-integration, core, vision-contract, docker]', workflow)


if __name__ == '__main__':
    unittest.main()
