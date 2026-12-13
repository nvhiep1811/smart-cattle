"""Select PR checks from the tested merge tree; never narrow release evidence."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys

SUITES = {'backend', 'web', 'mobile'}
BACKEND_JOBS = {'provider-free', 'tooling', 'backup-boundary', 'core-fast',
                'core-integration', 'core', 'vision-contract', 'docker'}
APP_DOCS = {'README.md', 'PRODUCT.md', 'DESIGN.md', '.impeccable/design-full.md',
            '.impeccable/design.json', '.impeccable/config.json'}


def is_document(path):
    # docs/api and operations files can be executable test inputs.
    return (path == 'README.md'
            or (path.startswith(('docs/thesis/', 'docs/architecture/', 'docs/superpowers/'))
                and path.endswith('.md'))
            or (path.startswith(('apps/mobile-field/', 'apps/web-admin/'))
                and path.split('/', 2)[2] in APP_DOCS))


def select(paths):
    selected = set()
    for path in paths:
        if any(part in ('', '.', '..') for part in path.split('/')) or '\\' in path:
            return SUITES
        if is_document(path):
            continue
        filename = path.rsplit('/', 1)[-1].lower()
        if (filename.startswith(('dockerfile', 'docker-compose', 'compose.'))
                or filename.endswith(('.dockerfile', '.dockerignore'))):
            return SUITES
        if path.startswith(('services/core-service/', 'services/vision-service/')):
            selected.add('backend')
        elif path.startswith(('apps/mobile-field/src/', 'apps/mobile-field/visual/',
                              'apps/mobile-field/assets/')) or path == 'apps/mobile-field/global.css':
            selected.add('mobile')
        elif path.startswith(('apps/web-admin/src/', 'apps/web-admin/tests/')):
            selected.add('web')
        elif path.startswith(('packages/i18n/src/', 'packages/i18n/locales/', 'packages/support-core/src/',
                              'packages/task-core/src/')):
            selected.update(('web', 'mobile'))
        else:
            return SUITES
    return selected if paths else SUITES


def changed_paths(base, head):
    if not all(re.fullmatch('[0-9a-f]{40}', sha) and sha != '0' * 40 for sha in (base, head)):
        return []
    # The PR merge commit's first parent is the event's base. Read both sides of
    # moves as delete/add, without GitHub's changed-file cap or newline splitting.
    try:
        raw = subprocess.check_output(
            ['git', 'diff', '--name-only', '-z', '--no-renames', '--no-ext-diff',
             '--ignore-submodules=none', base, head, '--'], timeout=60)
        return raw.decode('utf-8').rstrip('\0').split('\0') if raw else []
    except (subprocess.SubprocessError, OSError, UnicodeError):
        print('::warning::Diff unavailable; running all suites')
        return []


def check_document(path):
    if path.is_symlink():
        raise ValueError(f'Unexpected document link: {path!r}')
    if not path.exists():  # deletion
        return
    text = path.read_text(encoding='utf-8-sig')
    if not text.strip() or '\0' in text or re.search(r'^(<<<<<<< |>>>>>>> )', text, re.M):
        raise ValueError(f'Empty, binary or conflicted document: {path!r}')
    if path.suffix == '.json':
        data = json.loads(text)
        if not isinstance(data, dict):
            raise ValueError(f'Expected JSON object: {path!r}')
        if path.name == 'design.json' and not {'schemaVersion', 'extensions', 'components'} <= data.keys():
            raise ValueError(f'Incomplete design sidecar: {path!r}')
    elif path.parent not in (Path('apps/mobile-field'), Path('apps/web-admin')):
        return  # Ordinary docs can share filenames with the app design guides.
    elif path.name == 'PRODUCT.md':
        platform = 'adaptive' if path.parent.name == 'mobile-field' else 'web'
        if not re.search(rf'^## Platform\s+{platform}\s*$', text, re.M):
            raise ValueError(f'Expected {platform} platform in {path!r}')
    elif path.name == 'DESIGN.md' and not re.search(r'^# Design System: .+', text, re.M):
        raise ValueError(f'Missing design system title: {path!r}')


def plan():
    paths = []
    if os.environ['GITHUB_EVENT_NAME'] == 'pull_request':
        paths = changed_paths(os.environ.get('BASE_SHA', ''), os.environ['GITHUB_SHA'])
    selected = select(paths)
    for name in paths:
        if is_document(name):
            check_document(Path(name))
    print(f'Checked SHA: {os.environ["GITHUB_SHA"]}; suites: {sorted(selected) or ["documents only"]}')
    with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf-8') as output:
        for suite in sorted(SUITES):
            print(f'{suite}={str(suite in selected).lower()}', file=output)


def verify(jobs, event):
    expected_jobs = BACKEND_JOBS | {'scope', 'web', 'mobile'}
    if set(jobs) != expected_jobs:
        raise ValueError(f'Unexpected or missing job(s): {sorted(expected_jobs ^ set(jobs))}')
    if jobs['scope']['result'] != 'success':
        raise ValueError('Scope selection failed')
    flags = jobs['scope']['outputs']
    allowed = {'true', 'false'} if event == 'pull_request' else {'true'}
    if any(flags.get(key) not in allowed for key in SUITES):
        raise ValueError(f'Invalid scope for {event}')
    for job in sorted(set(jobs) - {'scope'}):
        suite = 'backend' if job in BACKEND_JOBS else job
        expected = 'success' if flags[suite] == 'true' else 'skipped'
        actual = jobs[job]['result']
        if actual != expected:
            raise ValueError(f'{job}: expected {expected}, got {actual}')


if __name__ == '__main__':
    if sys.argv[1:] == ['plan']:
        plan()
    elif sys.argv[1:] == ['verify']:
        results = json.loads(os.environ['JOB_RESULTS'])
        for name, job in results.items():
            print(f"{name}: {job['result']}")
        verify(results, os.environ['GITHUB_EVENT_NAME'])
    else:
        sys.exit('Expected plan or verify')
