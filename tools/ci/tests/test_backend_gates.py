"""Safety and execution contracts for the backend gate runner (stdlib only)."""

import importlib.util
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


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
        steps = self.runner.plan('ai', Path('repo').resolve())
        commands = [step['command'] for step in steps]
        self.assertIn(['uv', 'sync', '--locked', '--no-dev', '--group', 'test', '--no-editable'], commands)
        self.assertIn(['uv', 'run', '--locked', '--no-dev', '--group', 'test', '--no-editable', 'python', '-m', 'unittest',
                       'discover', '-s', 'tests', '-v'], commands)
        self.assertTrue(any('../../tools/ci/ai_smoke.py' in command for command in commands))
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
        ])
        self.assertTrue(all(step['cwd'] == root for step in steps))
        self.assertTrue(all(step['environment'] == {} for step in steps))

    def test_provider_free_cli_needs_no_database_or_docker_mutation_opt_in(self):
        result = subprocess.run([sys.executable, str(RUNNER), 'provider-free', '--dry-run'],
                                capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn('test_backup_automation.py', result.stdout)
        self.assertIn('compose_contract_test.py', result.stdout)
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
        self.assertTrue(all(step['cwd'] == root / 'services/ai-service' for step in steps))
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
                      if command[:2] == ['docker', 'run']
                      and 'smartcattle-ci-gateway' in command), None)
        self.assertIsNotNone(smoke, 'Missing gateway release-artifact smoke')
        self.assertEqual(smoke[:8], ['docker', 'run', '--rm', '--network', 'none',
                                    '--entrypoint', 'sh', 'smartcattle-ci-gateway'])
        self.assertIn('nginx -t', smoke[-1])
        self.assertIn('test -s /usr/share/nginx/html/index.html', smoke[-1])
        self.assertIn('/usr/share/nginx/html/assets', smoke[-1])
        self.assertIn("-name '*.js'", smoke[-1])
        self.assertIn("-name '*.css'", smoke[-1])
        self.assertLess(commands.index(build), commands.index(smoke))

    def test_docker_pulls_pinned_nginx_before_running_owned_gateway_fixtures(self):
        root = Path('repo').resolve()
        commands = [step['command'] for step in self.runner.plan('docker', root)]
        pull = ['docker', 'pull', 'nginx:1.30.4-alpine3.24']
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


if __name__ == '__main__':
    unittest.main()
