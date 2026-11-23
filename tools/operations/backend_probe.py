"""Bounded, secret-free liveness/readiness probe; no Docker mutations or provider calls."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, build_opener


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def validate_url(url):
    parsed = urlsplit(url)
    if parsed.scheme not in ('http', 'https') or not parsed.hostname or parsed.username or parsed.password:
        raise ValueError('An absolute HTTP(S) URL without embedded credentials is required')
    if parsed.query or parsed.fragment:
        raise ValueError('Health URLs must not contain query tokens or fragments')


def read_status(url, timeout):
    # urllib's socket timeout alone can be extended forever by a dripping body.
    # Isolate the read in one owned child: subprocess.run kills and waits on timeout.
    validate_url(url)
    try:
        result = subprocess.run([sys.executable, '-B', str(Path(__file__).resolve()),
                                 '--status-reader', url, '--timeout', str(timeout)],
                                capture_output=True, text=True, timeout=timeout + .25,
                                creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
        return 'UP' if result.returncode == 0 and result.stdout.strip() == 'UP' else 'DOWN'
    except (OSError, subprocess.TimeoutExpired):
        return 'DOWN'


def read_status_in_child(url, timeout):
    # No ambient proxy credentials, redirects, response-body printing or TLS bypass.
    with build_opener(ProxyHandler({}), NoRedirect()).open(url, timeout=timeout) as response:
        body = response.read(4097)
        if response.status != 200 or len(body) > 4096:
            return 'DOWN'
        data = json.loads(body)
        return 'UP' if isinstance(data, dict) and data.get('status') == 'UP' else 'DOWN'


def probe(base_url, core_readiness_url, timeout):
    validate_url(base_url)
    validate_url(core_readiness_url)
    if not 0 < timeout <= 60:
        raise ValueError('Timeout must be positive and at most 60 seconds')
    # Both must pass within one overall budget, not two independently extendable reads.
    deadline = time.monotonic() + timeout
    outcomes = []
    for url in (base_url.rstrip('/') + '/health', core_readiness_url):
        try:
            remaining = deadline - time.monotonic()
            outcomes.append(remaining > 0 and read_status(url, remaining) == 'UP')
        except Exception:
            outcomes.append(False)
    return all(outcomes)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-url')
    parser.add_argument('--core-readiness-url',
                        help='Private/loopback Core readiness endpoint; gateway /ready is container-local only')
    parser.add_argument('--timeout', type=float, default=3)
    parser.add_argument('--status-reader', help=argparse.SUPPRESS)
    args = parser.parse_args()
    if args.status_reader:
        try:
            validate_url(args.status_reader)
            if not 0 < args.timeout <= 60:
                raise ValueError('Invalid timeout')
            result = read_status_in_child(args.status_reader, args.timeout)
        except Exception:
            result = 'DOWN'
        print(result)
        return 0 if result == 'UP' else 1
    if not args.base_url or not args.core_readiness_url:
        parser.error('--base-url and --core-readiness-url are required')
    try:
        healthy = probe(args.base_url, args.core_readiness_url, args.timeout)
    except ValueError as error:
        parser.error(str(error))
    print('PASS: gateway live and Core ready' if healthy else 'FAIL: gateway liveness or Core readiness unavailable')
    return 0 if healthy else 1


if __name__ == '__main__':
    raise SystemExit(main())
