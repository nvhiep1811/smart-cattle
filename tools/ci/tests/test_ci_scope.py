"""Exercise scope selection on the checkout and enforcement at the release boundary."""
import os
from contextlib import chdir
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[3]
SCRIPT = ROOT / 'tools/ci/ci_scope.py'


class ScopeTests(unittest.TestCase):
    def test_required_gate_has_a_scope_dependency(self):
        workflow = (ROOT / '.github/workflows/backend-ci.yml').read_text(encoding='utf-8')
        gate = workflow.split('\n  backend-gate:\n')[1]
        self.assertRegex(gate, r'needs: \[scope, ')
        self.assertIn('if: always()', gate)
        self.assertNotIn('paths-ignore:', workflow)

    def test_changed_paths_select_all_consumers(self):
        select = runpy.run_path(str(SCRIPT))['select']
        cases = [
            (['README.md', 'docs/thesis/intro.md'], set()),
            (['apps/mobile-field/PRODUCT.md', 'apps/web-admin/.impeccable/design.json'], set()),
            (['apps/web-admin/DESIGN.md', 'apps/mobile-field/.impeccable/design-full.md'], set()),
            (['apps/mobile-field/src/app.tsx'], {'mobile'}),
            (['apps/web-admin/src/index.css'], {'web'}),
            (['packages/i18n/locales/vi.po'], {'mobile', 'web'}),
            (['services/core-service/src/app.java'], {'backend'}),
            (['services/vision-service/tests/test_api.py'], {'backend'}),
            (['apps/mobile-field/src/foo.ts', 'services/core-service/pom.xml'], {'mobile', 'backend'}),
            (['apps/web-admin/src/README.md'], {'web'}),
            (['apps/mobile-field/src/a\nb.ts', 'apps/web-admin/src/x.ts'], {'mobile', 'web'}),
        ]
        for pkg in ('i18n', 'support-core', 'task-core'):
            cases.append(([f'packages/{pkg}/src/index.ts'], {'mobile', 'web'}))
        for path in ('docs/api/README.md', 'docs/api/openapi.yaml', 'apps/web-admin/Dockerfile',
                     'services/core-service/Dockerfile', 'services/vision-service/Dockerfile',
                     'services/vision-service/.dockerignore', 'infrastructure/nginx/nginx.conf',
                     'apps/web-admin/public/runtime-config.js', '.github/workflows/cd.yml',
                     'pnpm-lock.yaml', 'tools/ci/ci_scope.py', 'apps/mobile-field/package.json',
                     'packages/new/index.ts', 'apps/web-admin/src/../Dockerfile', 'unknown.md'):
            cases.append((['README.md', path], {'backend', 'mobile', 'web'}))
        cases.append(([], {'backend', 'mobile', 'web'}))
        for paths, expected in cases:
            with self.subTest(paths=paths):
                self.assertEqual(select(paths), expected)

    def test_long_diff_keeps_the_last_change(self):
        select = runpy.run_path(str(SCRIPT))['select']
        paths = [f'docs/thesis/{i}.md' for i in range(3100)]
        self.assertEqual(select(paths + ['services/core-service/pom.xml']), {'backend'})

    def test_ordinary_documents_do_not_need_app_metadata(self):
        check = runpy.run_path(str(SCRIPT))['check_document']
        with tempfile.TemporaryDirectory() as tmp, chdir(tmp):
            for folder in ('docs/superpowers', 'docs/architecture/apps/web-admin', 'docs/thesis'):
                Path(folder).mkdir(parents=True)
                for name in ('PRODUCT.md', 'DESIGN.md'):
                    with self.subTest(folder=folder, name=name):
                        path = Path(folder) / name
                        path.write_text('# Notes', encoding='utf-8')
                        check(path)
                        path.write_text('<<<<<<< conflict', encoding='utf-8')
                        with self.assertRaises(ValueError):
                            check(path)

    def test_design_checks_reject_wrong_platform_and_broken_sidecars(self):
        check = runpy.run_path(str(SCRIPT))['check_document']
        with tempfile.TemporaryDirectory() as tmp, chdir(tmp):
            for app, platform, wrong in [('mobile-field', 'adaptive', 'web'),
                                         ('web-admin', 'web', 'adaptive')]:
                folder = Path('apps') / app
                folder.mkdir(parents=True)
                for name, valid, invalid in [
                    ('PRODUCT.md', f'# Product\n## Platform\n\n{platform}\n', f'## Platform\n{wrong}'),
                    ('DESIGN.md', '# Design System: SmartCattle', '# Incomplete'),
                    ('design.json', '{"schemaVersion":2,"extensions":{},"components":[]}', '{}'),
                    ('config.json', '{"buildPath":"comp"}', '{"buildPath":'),
                    ('README.md', 'Guide\n=======\n', '  \n'),
                ]:
                    with self.subTest(app=app, name=name):
                        path = folder / name
                        path.write_text(valid, encoding='utf-8')
                        check(path)
                        path.write_text(invalid, encoding='utf-8')
                        with self.assertRaises(ValueError):
                            check(path)

    def test_gate_rejects_unexpected_skips_and_incomplete_plans(self):
        verify = runpy.run_path(str(SCRIPT))['verify']
        backend = ['provider-free', 'tooling', 'backup-boundary', 'core-fast',
                   'core-integration', 'core', 'vision-contract', 'docker']
        for selected in (set(), {'mobile'}, {'web'}, {'mobile', 'web'}, {'backend'},
                         {'web', 'mobile', 'backend'}):
            flags = {k: str(k in selected).lower() for k in ('backend', 'web', 'mobile')}
            jobs = {'scope': {'result': 'success', 'outputs': flags}}
            for job in backend + ['web', 'mobile']:
                wanted = 'backend' if job in backend else job
                jobs[job] = {'result': 'success' if wanted in selected else 'skipped'}
            verify(jobs, 'pull_request')
            for event in ('push', 'workflow_dispatch'):
                if len(selected) == 3:
                    verify(jobs, event)
                else:
                    with self.assertRaises(ValueError):
                        verify(jobs, event)
            for job in jobs:
                for result in ('failure', 'cancelled', 'skipped', 'success', ''):
                    if jobs[job]['result'] == result:
                        continue
                    with self.subTest(job=job, result=result, selected=selected), self.assertRaises(ValueError):
                        verify({**jobs, job: {**jobs[job], 'result': result}}, 'pull_request')
                with self.assertRaises(ValueError):
                    verify({k: v for k, v in jobs.items() if k != job}, 'pull_request')
            for bad in ('', 'unknown', None):
                with self.assertRaises(ValueError):
                    verify({**jobs, 'scope': {'result': 'success', 'outputs': {**flags, 'web': bad}}},
                           'pull_request')

    def test_real_git_diff_and_event_fallbacks(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)

            def git(*args):
                return subprocess.check_output(['git', '-c', 'user.name=Fixture',
                                                '-c', 'user.email=ci@example.invalid',
                                                '-c', 'commit.gpgsign=false', *args],
                                               cwd=root, text=True).strip()

            def snapshot():
                git('add', '-A')
                git('commit', '-qm', 'fixture')
                return git('rev-parse', 'HEAD')

            def plan(base, head, event='pull_request', ok=True):
                with tempfile.TemporaryDirectory() as results:
                    output = Path(results) / 'output'
                    result = subprocess.run([sys.executable, str(SCRIPT), 'plan'], cwd=root,
                                            capture_output=True, text=True, env=dict(
                                                os.environ, GITHUB_EVENT_NAME=event, BASE_SHA=base,
                                                GITHUB_SHA=head, GITHUB_OUTPUT=str(output)))
                    self.assertEqual(result.returncode == 0, ok, result.stderr)
                    if ok:
                        return dict(line.split('=') for line in output.read_text().splitlines())

            git('init', '-q')
            src = root / 'apps/mobile-field/src/old.ts'
            src.parent.mkdir(parents=True)
            src.write_text('original\n')
            base = snapshot()
            src.rename(root / 'README.md')
            renamed = snapshot()
            (root / 'README.md').write_text('new text\n')
            current = snapshot()
            full = dict(backend='true', web='true', mobile='true')
            self.assertEqual(plan(base, current), dict(backend='false', web='false', mobile='true'))
            self.assertEqual(plan(renamed, current), dict(backend='false', web='false', mobile='false'))
            for event in ('push', 'workflow_dispatch', 'unknown'):
                self.assertEqual(plan(renamed, current, event), full)
            for before in ('', '0' * 40, '1' * 40, '--help', current):
                self.assertEqual(plan(before, current), full)
            (root / 'README.md').write_text('<<<<<<< HEAD\nconflict\n')
            plan(current, snapshot(), ok=False)
