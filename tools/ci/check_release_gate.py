"""Require exact-SHA evidence from the trusted main-push backend workflow."""

import argparse
import json
import re
import subprocess
import sys


def verify_release_gate(runs, jobs, sha):
    if not re.fullmatch(r'[0-9a-f]{40}', sha):
        raise ValueError('Expected a full lowercase Git commit SHA')
    entries = runs.get('workflow_runs', [])
    run = entries[0] if entries else {}
    if (run.get('head_branch'), run.get('head_sha'), run.get('event'),
            run.get('status'), run.get('conclusion')) != ('main', sha, 'push', 'completed', 'success'):
        raise ValueError('Latest Backend gates run for this main push must be complete and successful')
    matches = [job for job in jobs.get('jobs', []) if job.get('name') == 'Backend required gate']
    if len(matches) != 1 or matches[0].get('conclusion') != 'success':
        raise ValueError('This run does not have a successful Backend required gate job')
    return run['id']


def read_api(path, *fields):
    result = subprocess.run(['gh', 'api', '--method', 'GET', path, *fields],
                            check=True, capture_output=True, text=True, timeout=30)
    return json.loads(result.stdout)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('repository')
    parser.add_argument('sha')
    args = parser.parse_args()
    prefix = f'repos/{args.repository}/actions'
    try:
        runs = read_api(f'{prefix}/workflows/backend-ci.yml/runs', '-f', 'branch=main',
                        '-f', 'event=push', '-f', f'head_sha={args.sha}', '-F', 'per_page=1')
        entries = runs.get('workflow_runs', [])
        jobs = read_api(f'{prefix}/runs/{entries[0]["id"]}/jobs', '-F', 'per_page=100') if entries else {}
        run_id = verify_release_gate(runs, jobs, args.sha)
    except (ValueError, KeyError, OSError, subprocess.SubprocessError) as error:
        sys.exit(f'Production release blocked: {error}')
    print(f'Backend required gate passed for {args.sha} (run {run_id})')


if __name__ == '__main__':
    main()
