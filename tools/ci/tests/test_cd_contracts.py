"""Contract and shell behavior tests for CD workflow, VPS deploy script, and NGINX domain renderer."""

import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[3]


def find_posix_shell(executable):
    git = shutil.which('git')
    if git:
        candidate = Path(git).parent.parent / 'bin' / f'{executable}.exe'
        if candidate.is_file():
            return str(candidate)
    resolved = shutil.which(executable)
    if resolved and 'system32' not in resolved.lower():
        return resolved
    return None


class CdContractsTest(unittest.TestCase):
    def test_cd_workflow_pins_all_actions_to_sha_and_gates_production_environment(self):
        workflow_path = ROOT / '.github/workflows/cd.yml'
        self.assertTrue(workflow_path.is_file(), 'Missing .github/workflows/cd.yml')
        workflow = workflow_path.read_text(encoding='utf-8')

        staging = (ROOT / '.github/workflows/deploy-staging-vps.yml').read_text(encoding='utf-8')
        uses_lines = re.findall(r'uses:\s*(\S+)', workflow + staging)
        self.assertTrue(uses_lines)
        for target in uses_lines:
            if target == './.github/workflows/deploy-staging-vps.yml':
                continue
            self.assertRegex(
                target,
                r'^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+@[0-9a-f]{40}$',
                f'CD action reference must be pinned to a 40-char commit SHA: {target}',
            )

        self.assertNotRegex(workflow, r'(?m)^  push:')
        self.assertIn("github.ref == 'refs/heads/main'", workflow)
        self.assertIn('check_release_gate.py', workflow)
        self.assertIn('actions: read', workflow)
        self.assertIn('workflow_dispatch:', workflow)
        self.assertIn('cancel-in-progress: false', workflow)
        self.assertIn('packages: write', workflow)
        self.assertIn('environment:\n      name: production', workflow)
        self.assertIn('VITE_API_URL=/api/v1', workflow)
        self.assertIn('tools/ci/deploy_vps.sh', workflow)
        self.assertNotIn(':latest', workflow)
        self.assertIn('vision_smoke.py', workflow)
        self.assertIn('--release-image', workflow)
        self.assertNotIn('.incoming-sync', workflow)

    def test_staging_promotion_does_not_rebuild_or_consume_a_drill_bundle(self):
        workflow = (ROOT / '.github/workflows/cd.yml').read_text(encoding='utf-8')
        staging = (ROOT / '.github/workflows/deploy-staging-vps.yml').read_text(encoding='utf-8')
        rehearsal = (ROOT / '.github/workflows/staging-release.yml').read_text(encoding='utf-8')
        production = workflow.split('  deploy-production:', 1)[1]
        self.assertIn("if: inputs.operation == 'stage'", workflow)
        self.assertIn("needs.build-and-publish.result == 'skipped'", production)
        self.assertNotIn('packages: write', production)
        self.assertNotIn('docker/build-push-action', production)
        self.assertIn('check_staging_promotion.py', workflow)
        self.assertIn('artifact-ids: ${{ needs.resolve-release.outputs.artifact_id }}', production)
        self.assertIn('run-id: ${{ inputs.staging_run_id }}', production)
        self.assertIn('inputs.candidate_release && !inputs.rollback_drill', staging)
        self.assertIn('verify_running_images "$base/releases/$RELEASE_TAG/release.env"', staging)
        self.assertIn('if: inputs.candidate_release\n        uses: actions/upload-artifact@', staging)
        self.assertIn('candidate_release: false', rehearsal)
        self.assertIn('rollback_drill: ${{ inputs.rollback_drill }}', rehearsal)
        self.assertNotIn('head_commit.message', rehearsal + staging)

    def test_staging_callers_forward_only_the_staging_ssh_key(self):
        workflows = ROOT / '.github/workflows'
        staging = (workflows / 'deploy-staging-vps.yml').read_text(encoding='utf-8')
        call = staging.split('\npermissions:', 1)[0]
        self.assertIn('\n    secrets:\n      STAGING_SSH_PRIVATE_KEY:\n        required: true\n', call)
        self.assertIn('\n    environment: staging\n', staging)
        mapping = 'STAGING_SSH_PRIVATE_KEY: ${{ secrets.STAGING_SSH_PRIVATE_KEY }}'
        self.assertIn(mapping, staging)
        for filename in ('cd.yml', 'staging-release.yml'):
            with self.subTest(filename=filename):
                caller = (workflows / filename).read_text(encoding='utf-8')
                job = caller.split('uses: ./.github/workflows/deploy-staging-vps.yml\n', 1)[1]
                job = re.split(r'(?m)^  \S[^\n]*:\s*$', job, maxsplit=1)[0]
                self.assertRegex(job, rf'(?m)^    secrets:\n      {re.escape(mapping)}$')
                self.assertNotIn('secrets: inherit', job)

    def test_cd_checks_and_pushes_the_same_three_local_images(self):
        workflow = (ROOT / '.github/workflows/cd.yml').read_text(encoding='utf-8')
        smoke = workflow.split('- name: Smoke-test all three built images', 1)[1]
        smoke, publish = smoke.split('- name: Publish verified images and capture digests', 1)
        publish = publish.split('  deploy-production:', 1)[0]
        self.assertIn('docker create "$CORE_IMAGE"', smoke)
        self.assertIn(':/app/app.jar', smoke)
        self.assertIn(':/app/attachment-validator.jar', smoke)
        self.assertIn('tools/ci/check_core_artifacts.py', smoke)
        for component in ('core', 'vision', 'gateway'):
            self.assertIn(f'smartcattle-{component}', publish)
        self.assertIn('docker push', publish)
        self.assertIn('GITHUB_RUN_ID', publish)
        self.assertIn('GITHUB_RUN_ATTEMPT', publish)
        self.assertIn('sha256:', publish)
        self.assertNotIn('docker/build-push-action', publish)
        self.assertIn('upload-artifact', publish)

    def test_release_gate_requires_latest_main_push_for_exact_sha_and_required_job(self):
        import runpy
        gate = runpy.run_path(str(ROOT / 'tools/ci/check_release_gate.py'))
        sha = 'a' * 40
        entry = {'id': 123, 'head_branch': 'main', 'head_sha': sha, 'event': 'push',
                 'status': 'completed', 'conclusion': 'success'}
        jobs = {'jobs': [{'name': 'Backend required gate', 'conclusion': 'success'}]}
        check = gate['verify_release_gate']
        self.assertEqual(check({'workflow_runs': [entry]}, jobs, sha), 123)
        for overrides in ({'head_sha': 'b' * 40}, {'head_branch': 'develop'}, {'event': 'pull_request'},
                          {'conclusion': 'failure'}, {'status': 'in_progress'}):
            with self.subTest(overrides=overrides), self.assertRaises(ValueError):
                check({'workflow_runs': [dict(entry, **overrides), entry]}, jobs, sha)
        with self.assertRaises(ValueError):
            check({'workflow_runs': [entry]}, {'jobs': []}, sha)

    def test_gateway_domain_renderer_handles_default_custom_and_injection_inputs(self):
        sh = find_posix_shell('sh')
        if not sh:
            self.skipTest('POSIX sh unavailable on host')

        script = ROOT / 'infrastructure/nginx/docker-entrypoint.d/15-render-gateway-domains.sh'
        prod_conf = (ROOT / 'infrastructure/nginx/nginx.prod.conf').read_text(encoding='utf-8')

        with tempfile.TemporaryDirectory(prefix='sc-gw-domains-', dir=Path(__file__).parent) as tmp:
            conf_copy = Path(tmp) / 'nginx.conf'

            # 1. No env vars -> preserves default api.smartcattle.id.vn unchanged
            conf_copy.write_text(prod_conf, encoding='utf-8')
            env = {k: v for k, v in os.environ.items() if k in {'PATH', 'SYSTEMROOT', 'TEMP', 'TMP'}}
            env['GATEWAY_NGINX_CONF'] = str(conf_copy)
            res = subprocess.run([sh, str(script)], env=env, capture_output=True, text=True, timeout=15)
            self.assertEqual(res.returncode, 0, res.stderr)
            self.assertEqual(conf_copy.read_text(encoding='utf-8'), prod_conf)

            # 2. Custom domains -> deduplicates and renders valid server_name line
            conf_copy.write_text(prod_conf, encoding='utf-8')
            Path(str(conf_copy) + '.template').unlink(missing_ok=True)
            env.update({
                'GATEWAY_API_DOMAIN': 'api.smartcattle.com',
                'GATEWAY_ADMIN_DOMAIN': 'admin.smartcattle.com',
                'GATEWAY_APP_DOMAIN': 'app.smartcattle.com',
                'GATEWAY_WEB_DOMAIN': 'smartcattle.com',
                'GATEWAY_EXTRA_DOMAINS': 'api.smartcattle.com www.smartcattle.com',
            })
            res = subprocess.run([sh, str(script)], env=env, capture_output=True, text=True, timeout=15)
            self.assertEqual(res.returncode, 0, res.stderr)
            rendered = conf_copy.read_text(encoding='utf-8')
            self.assertIn('server_name api.smartcattle.com admin.smartcattle.com app.smartcattle.com smartcattle.com www.smartcattle.com;', rendered)
            self.assertNotIn('api.smartcattle.id.vn', rendered)

            # 2b. Container restart: the file is already rendered, the script must still succeed
            #     and must follow a changed domain list instead of failing to find the anchor.
            res = subprocess.run([sh, str(script)], env=env, capture_output=True, text=True, timeout=15)
            self.assertEqual(res.returncode, 0, res.stderr)
            self.assertEqual(conf_copy.read_text(encoding='utf-8'), rendered)
            moved = dict(env, GATEWAY_API_DOMAIN='api.example.org')
            for key in ('GATEWAY_ADMIN_DOMAIN', 'GATEWAY_APP_DOMAIN', 'GATEWAY_WEB_DOMAIN', 'GATEWAY_EXTRA_DOMAINS'):
                moved.pop(key)
            res = subprocess.run([sh, str(script)], env=moved, capture_output=True, text=True, timeout=15)
            self.assertEqual(res.returncode, 0, res.stderr)
            self.assertIn('server_name api.example.org;', conf_copy.read_text(encoding='utf-8'))

            # 3. Injection payload -> fails closed without mutating config
            conf_copy.write_text(prod_conf, encoding='utf-8')
            Path(str(conf_copy) + '.template').unlink(missing_ok=True)
            bad_env = {k: v for k, v in env.items() if not k.startswith('GATEWAY_') or k == 'GATEWAY_NGINX_CONF'}
            bad_env['GATEWAY_API_DOMAIN'] = 'api.smartcattle.com; return 200'
            bad = subprocess.run([sh, str(script)], env=bad_env, capture_output=True, text=True, timeout=15)
            self.assertNotEqual(bad.returncode, 0)
            self.assertEqual(conf_copy.read_text(encoding='utf-8'), prod_conf)

    def test_gateway_role_and_runtime_config_renderers(self):
        sh = find_posix_shell('sh')
        if not sh:
            self.skipTest('POSIX sh unavailable on host')

        roles_script = ROOT / 'infrastructure/nginx/docker-entrypoint.d/14-render-gateway-roles.sh'
        config_script = ROOT / 'infrastructure/nginx/docker-entrypoint.d/17-render-runtime-config.sh'
        template = (ROOT / 'apps/web-admin/public/runtime-config.js').read_text(encoding='utf-8')

        with tempfile.TemporaryDirectory(prefix='sc-gw-roles-', dir=Path(__file__).parent) as tmp:
            roles = Path(tmp) / 'roles.d' / 'roles.conf'
            env = {k: v for k, v in os.environ.items() if k in {'PATH', 'SYSTEMROOT', 'TEMP', 'TMP'}}
            env['GATEWAY_ROLES_CONF'] = str(roles)

            # No domains configured: legacy behaviour, every host serves everything.
            res = subprocess.run([sh, str(roles_script)], env=env, capture_output=True, text=True, timeout=15)
            self.assertEqual(res.returncode, 0, res.stderr)
            self.assertIn('default combined;', roles.read_text(encoding='utf-8'))

            # Each public name gets exactly one role; the first assignment of a host wins.
            env.update({
                'GATEWAY_API_DOMAIN': 'API.smartcattle.com',
                'GATEWAY_WEB_DOMAIN': 'smartcattle.com',
                'GATEWAY_APP_DOMAIN': 'app.smartcattle.com',
                'GATEWAY_ADMIN_DOMAIN': 'admin.smartcattle.com',
                'GATEWAY_EXTRA_DOMAINS': 'staging.smartcattle.test api.smartcattle.com',
            })
            res = subprocess.run([sh, str(roles_script)], env=env, capture_output=True, text=True, timeout=15)
            self.assertEqual(res.returncode, 0, res.stderr)
            lines = roles.read_text(encoding='utf-8').splitlines()
            self.assertIn('default unknown;', lines)
            for expected in ('api.smartcattle.com api;', 'smartcattle.com web;', 'app.smartcattle.com portal;',
                             'admin.smartcattle.com portal;', 'staging.smartcattle.test combined;'):
                self.assertIn(expected, lines)
            self.assertEqual(sum(line.startswith('api.smartcattle.com ') for line in lines), 1)

            env['GATEWAY_API_DOMAIN'] = 'api.smartcattle.com; return 200'
            bad = subprocess.run([sh, str(roles_script)], env=env, capture_output=True, text=True, timeout=15)
            self.assertNotEqual(bad.returncode, 0)

            # Runtime config: opt-in, https only, idempotent, and the template stays valid.
            web_root = Path(tmp) / 'html'
            web_root.mkdir()
            config = web_root / 'runtime-config.js'
            cfg_env = {k: v for k, v in os.environ.items() if k in {'PATH', 'SYSTEMROOT', 'TEMP', 'TMP'}}
            cfg_env['GATEWAY_WEB_ROOT'] = str(web_root)
            config.write_text(template, encoding='utf-8')
            res = subprocess.run([sh, str(config_script)], env=cfg_env, capture_output=True, text=True, timeout=15)
            self.assertEqual(res.returncode, 0, res.stderr)
            self.assertEqual(config.read_text(encoding='utf-8'), template)

            cfg_env['GATEWAY_PUBLIC_API_URL'] = 'https://api.smartcattle.com/'
            for _ in range(2):
                res = subprocess.run([sh, str(config_script)], env=cfg_env, capture_output=True, text=True, timeout=15)
                self.assertEqual(res.returncode, 0, res.stderr)
            rendered = config.read_text(encoding='utf-8')
            self.assertEqual(rendered.count('apiBaseUrl:'), 1)
            self.assertIn("apiBaseUrl: 'https://api.smartcattle.com/api/v1',", rendered)

            for bad_url in ('http://api.smartcattle.com', "https://x.com/'; alert(1); '", 'https://x.com/a b'):
                cfg_env['GATEWAY_PUBLIC_API_URL'] = bad_url
                config.write_text(template, encoding='utf-8')
                bad = subprocess.run([sh, str(config_script)], env=cfg_env, capture_output=True, text=True, timeout=15)
                self.assertNotEqual(bad.returncode, 0, bad_url)
                self.assertEqual(config.read_text(encoding='utf-8'), template)

    def test_cloudflare_realip_renderer_handles_toggle_and_rejects_bad_cidr(self):
        sh = find_posix_shell('sh')
        if not sh:
            self.skipTest('POSIX sh unavailable on host')

        script = ROOT / 'infrastructure/nginx/docker-entrypoint.d/16-cloudflare-realip.sh'
        prod_conf = (ROOT / 'infrastructure/nginx/nginx.prod.conf').read_text(encoding='utf-8')

        with tempfile.TemporaryDirectory(prefix='sc-gw-cf-', dir=Path(__file__).parent) as tmp:
            conf_copy = Path(tmp) / 'nginx.conf'

            # 1. Default false -> untouched
            conf_copy.write_text(prod_conf, encoding='utf-8')
            env = {k: v for k, v in os.environ.items() if k in {'PATH', 'SYSTEMROOT', 'TEMP', 'TMP'}}
            env['GATEWAY_NGINX_CONF'] = str(conf_copy)
            res = subprocess.run([sh, str(script)], env=env, capture_output=True, text=True, timeout=15)
            self.assertEqual(res.returncode, 0, res.stderr)
            self.assertEqual(conf_copy.read_text(encoding='utf-8'), prod_conf)

            # 2. Enabled true -> injects Cloudflare CIDRs + CF-Connecting-IP inside http block
            conf_copy.write_text(prod_conf, encoding='utf-8')
            env['GATEWAY_TRUST_CLOUDFLARE_REALIP'] = 'true'
            res = subprocess.run([sh, str(script)], env=env, capture_output=True, text=True, timeout=15)
            self.assertEqual(res.returncode, 0, res.stderr)
            rendered = conf_copy.read_text(encoding='utf-8')
            self.assertIn('set_real_ip_from 173.245.48.0/20;', rendered)
            self.assertIn('set_real_ip_from 2400:cb00::/32;', rendered)
            self.assertIn('real_ip_header CF-Connecting-IP;', rendered)
            self.assertNotIn('set_real_ip_from 127.0.0.1', rendered)

            # 3. Invalid toggle or injected CIDR -> fails closed
            conf_copy.write_text(prod_conf, encoding='utf-8')
            env['GATEWAY_TRUSTED_PROXY_CIDRS'] = '1.2.3.4;evil'
            bad = subprocess.run([sh, str(script)], env=env, capture_output=True, text=True, timeout=15)
            self.assertNotEqual(bad.returncode, 0)
            self.assertEqual(conf_copy.read_text(encoding='utf-8'), prod_conf)

    def test_deploy_vps_script_syntax_and_safety_contracts(self):
        script_path = ROOT / 'tools/ci/deploy_vps.sh'
        content = script_path.read_text(encoding='utf-8')
        self.assertIn('.env.prod', content)
        self.assertIn('release.env', content)
        self.assertIn('pg_dump', content)
        self.assertIn('activate "$PREVIOUS"', content)
        self.assertIn('probe_public', content)
        self.assertNotIn('docker image prune', content)
        self.assertIn('LAST_BACKUP_FILE', content)

        bash = find_posix_shell('bash')
        if bash:
            syntax = subprocess.run([bash, '-n', 'tools/ci/deploy_vps.sh'], cwd=ROOT, capture_output=True, text=True, timeout=15)
            self.assertEqual(syntax.returncode, 0, syntax.stderr)

    def test_real_deploy_script_handles_owned_fixture_failure_and_recovery(self):
        bash = find_posix_shell('bash')
        if not bash:
            self.skipTest('Bash unavailable on this host')
        for scenario in ('healthy', 'legacy-ai-baseline', 'first-install', 'rollback', 'public-failure', 'origin-failure',
                         'public-challenged', 'public-origin-error', 'rollback-failed', 'bad-config', 'ps-error',
                         'stopped-db', 'orphan-volume', 'corrupt-dump', 'gateway-unreadable-key',
                         'unverified', 'interrupted', 'locked', 'staging-healthy', 'staging-reject-prod',
                         'staging-candidate-update', 'staging-candidate-rollback',
                         'session-downgrade', 'session-cutover-failure', 'production-reject-staging-baseline'):
            with self.subTest(scenario=scenario):
                result = subprocess.run([bash, 'tools/ci/tests/deploy_vps_fixture.sh',
                                         'tools/ci/deploy_vps.sh', scenario], cwd=ROOT,
                                        capture_output=True, text=True, timeout=40)
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
                self.assertIn(f'Fixture passed: {scenario}', result.stdout)

    @unittest.skipUnless(hasattr(os, 'getuid'), 'Asset retention publishes a symlink on the Linux deployment host')
    def test_real_deploy_stages_assets_before_activation_and_retains_them_for_recovery(self):
        bash = find_posix_shell('bash')
        if not bash:
            self.skipTest('Bash unavailable on this host')
        for scenario in ('web-assets-promote', 'web-assets-rollback', 'web-assets-invalid'):
            with self.subTest(scenario=scenario):
                result = subprocess.run([bash, 'tools/ci/tests/deploy_vps_fixture.sh',
                                         'tools/ci/deploy_vps.sh', scenario], cwd=ROOT,
                                        capture_output=True, text=True, timeout=40)
                self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
                self.assertIn(f'Fixture passed: {scenario}', result.stdout)


if __name__ == '__main__':
    unittest.main()
