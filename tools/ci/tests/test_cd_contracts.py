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

        uses_lines = re.findall(r'uses:\s*(\S+)', workflow)
        self.assertTrue(uses_lines)
        for target in uses_lines:
            self.assertRegex(
                target,
                r'^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+@[0-9a-f]{40}$',
                f'CD action reference must be pinned to a 40-char commit SHA: {target}',
            )

        self.assertIn('branches: [main]', workflow)
        self.assertIn('workflow_dispatch:', workflow)
        self.assertIn('cancel-in-progress: false', workflow)
        self.assertIn('packages: write', workflow)
        self.assertIn('environment:\n      name: production', workflow)
        self.assertIn('VITE_API_URL=/api/v1', workflow)
        self.assertIn('tools/ci/deploy_vps.sh', workflow)
        self.assertNotIn(':latest', workflow)
        self.assertIn('ai_smoke.py', workflow)
        self.assertIn('--release-image', workflow)
        self.assertIn('.incoming-sync', workflow)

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

            # 3. Injection payload -> fails closed without mutating config
            conf_copy.write_text(prod_conf, encoding='utf-8')
            bad_env = {k: v for k, v in env.items() if not k.startswith('GATEWAY_') or k == 'GATEWAY_NGINX_CONF'}
            bad_env['GATEWAY_API_DOMAIN'] = 'api.smartcattle.com; return 200'
            bad = subprocess.run([sh, str(script)], env=bad_env, capture_output=True, text=True, timeout=15)
            self.assertNotEqual(bad.returncode, 0)
            self.assertEqual(conf_copy.read_text(encoding='utf-8'), prod_conf)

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
        self.assertIn('.env.release', content)
        self.assertIn('pg_dump', content)
        self.assertIn('rollback_release', content)
        self.assertIn('wait_for_stack_healthy', content)
        self.assertIn('prune_stale_release_images', content)
        self.assertIn('LAST_BACKUP_FILE', content)

        bash = find_posix_shell('bash')
        if bash:
            syntax = subprocess.run([bash, '-n', 'tools/ci/deploy_vps.sh'], cwd=ROOT, capture_output=True, text=True, timeout=15)
            self.assertEqual(syntax.returncode, 0, syntax.stderr)


if __name__ == '__main__':
    unittest.main()
