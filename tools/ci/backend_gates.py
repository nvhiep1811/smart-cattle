"""Repeatable, provider-free backend gates. No .env loading or Docker provisioning."""

import argparse
import os
from pathlib import Path
import subprocess
import sys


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


def plan(gate, root):
    core, ai = root / 'services/core-service', root / 'services/ai-service'
    python = ai / '.venv' / ('Scripts/python.exe' if os.name == 'nt' else 'bin/python')
    maven = ([str(core / 'mvnw.cmd')] if os.name == 'nt' else ['sh', './mvnw'])
    maven += ['-B', '-ntp', '-Dspring.config.import=',
              '-Dgemini.smoke.enabled=false', '-Dai.provider.e2e.enabled=false',
              '-Dfarm.workload.enabled=false', '-Dattachments.live=false',
              '-Dattachments.gateway.live=false', '-Dvision.scope.live=false',
              '-Dphase1c.demo=false', '-Dsync.retention.benchmark=false']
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
    if gate in ('mcp-ui', 'all'):
        add('MCP approval UI native Node regressions (no package installation)',
            ['node', '--test', 'tools/mcp/tests/proposal-view.test.cjs'], root)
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
    if gate in ('ai', 'all'):
        add('AI locked test install', ['uv', 'sync', '--locked', '--no-dev', '--group', 'test', '--no-editable'], ai)
        add('AI full test suite including real ONNX and NumPy/Pillow quality checks',
            ['uv', 'run', '--locked', '--no-dev', '--group', 'test', '--no-editable', 'python', '-m', 'unittest',
             'discover', '-s', 'tests', '-v'], ai)
        add('AI installed lean-runtime regression tests',
            ['uv', 'run', '--locked', '--no-dev', '--group', 'test', '--no-editable', 'python', '-m', 'unittest',
             'discover', '-s', '../../tools/ci/ai_tests', '-v'], ai)
        add('AI wheel and source distribution', ['uv', 'build', '--no-sources'], ai)
        add('AI real loopback Uvicorn smoke',
            ['uv', 'run', '--locked', '--no-dev', '--group', 'test', '--no-editable', 'python', '../../tools/ci/ai_smoke.py'], ai)
    if gate in ('contract', 'all'):
        add('Core-to-FastAPI contract (local process, model intentionally unavailable)',
            maven + ['-Dtest=Vision*ContractTest,VisionFastApiSmokeTest',
                     f'-Dvision.smoke.python={python}', 'test'], core,
            AI_DISABLE_MODEL='true')
    if gate in ('docker', 'all'):
        for service, directory in (('core', core), ('ai', ai)):
            add(f'{service} Dockerfile build checks',
                ['docker', 'build', '--check', str(directory)], root)
            add(f'{service} image build (disposable hosted runner only)',
                ['docker', 'build', '--tag', f'smartcattle-ci-{service}', str(directory)], root)
        add('AI built-image smoke (no external network)',
            ['docker', 'run', '--rm', '--network', 'none', '--entrypoint', 'python',
             '--mount', f'type=bind,source={root / "tools/ci"},target=/ci-tools,readonly',
             'smartcattle-ci-ai', '/ci-tools/ai_smoke.py'], root)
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
            ['docker', 'run', '--rm', '--network', 'none', '--entrypoint', 'sh',
             'smartcattle-ci-gateway', '-ec',
             'nginx -t && test -s /usr/share/nginx/html/index.html && '
             "test -n \"$(find /usr/share/nginx/html/assets -type f -name '*.js' -size +0c -print -quit)\" && "
             "test -n \"$(find /usr/share/nginx/html/assets -type f -name '*.css' -size +0c -print -quit)\""], root)
        # The runtime harness deliberately never pulls; cache its pinned fixture
        # explicitly on the disposable hosted runner before owned-container tests.
        add('Pinned Nginx fixture image for provider-free gateway runtime tests',
            ['docker', 'pull', 'nginx:1.30.4-alpine3.24'], root)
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
    parser.add_argument('gate', choices=('provider-free', 'mcp-ui', 'ml', 'api-contract', 'core', 'ai', 'contract', 'docker', 'all'))
    parser.add_argument('--dry-run', action='store_true', help='Print commands; execute nothing')
    parser.add_argument('--isolated-services', action='store_true',
                        help='Confirm dedicated loopback smartcattle_test and Redis :16379 are disposable')
    parser.add_argument('--postgres-port', type=int, choices=(55432, 15432), default=55432)
    parser.add_argument('--test-credentials-from-env', action='store_true',
                        help='Use only SMARTCATTLE_TEST_DB_USERNAME/PASSWORD with isolated-services acknowledgement')
    options = parser.parse_args()
    root = Path(__file__).resolve().parents[2]
    if options.test_credentials_from_env and not options.isolated_services:
        parser.error('--test-credentials-from-env requires --isolated-services')
    if not options.dry_run:
        if options.gate in ('core', 'all') and not options.isolated_services:
            parser.error('Core writes test fixtures: --isolated-services is required. Never use devDB.')
        if options.gate in ('docker', 'all') and not (
            os.environ.get('GITHUB_ACTIONS') == 'true'
            and os.environ.get('RUNNER_ENVIRONMENT') == 'github-hosted'
        ):
            parser.error('Docker gates require a disposable GitHub-hosted runner; no local daemon mutations.')
        if options.gate in ('core', 'contract', 'all'):
            try:
                require_no_dotenv(root)
            except ValueError as error:
                parser.error(str(error))
    steps = plan(options.gate, root)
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
    return execute(steps, environment)


if __name__ == '__main__':
    raise SystemExit(main())
