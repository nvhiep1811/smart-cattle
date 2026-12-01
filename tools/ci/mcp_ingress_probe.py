"""Unauthenticated staging gate; emit neither response bodies nor OAuth values."""

import argparse
import json
import os
import re
import subprocess
import sys
import time


DEFAULT_CONNECT_TIMEOUT_SECONDS = 4
DEFAULT_MAX_TIME_SECONDS = 12
DEFAULT_RETRY_ATTEMPTS = 3
DEFAULT_RETRY_BACKOFF_SECONDS = 2.0
TRANSIENT_CURL_EXIT_CODES = frozenset({6, 7, 28, 35, 52, 56, 92})
TRANSIENT_HTTP_STATUSES = frozenset({502, 503, 504})
HOSTNAME_PATTERN = re.compile(r"(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{0,62}")
_CURL_ERROR_LINE = re.compile(r"^\s*curl:\s*\(\d+\)\s+(.+?)\s*$")
_TRANSIENT_EXIT_PATTERN = re.compile(r"\bcurl exit (\d+)\b")


def sanitize_curl_error(stderr_bytes):
    """Extract curl's diagnostic reason without exposing URL queries, headers, or bodies."""
    if not stderr_bytes:
        return ""
    text = stderr_bytes.decode("utf-8", errors="replace") if isinstance(stderr_bytes, (bytes, bytearray)) else str(stderr_bytes)
    for line in text.splitlines():
        match = _CURL_ERROR_LINE.match(line)
        if not match:
            continue
        cleaned = re.sub(r"\?[^\s]*", "", match[1])
        cleaned = re.sub(r"[\x00-\x1f\x7f]+", " ", cleaned).strip()
        return cleaned[:160]
    return ""


def verify_ingress(origin, request):
    issuer = origin + "/api/v1"
    resource = issuer + "/mcp"
    metadata = issuer + "/.well-known/oauth-protected-resource"

    def document(path):
        status, _, body = request("GET", path)
        if status != 200:
            raise ValueError(f"Discovery {path} returned HTTP {status}")
        parsed = json.loads(body)
        if not isinstance(parsed, dict):
            raise ValueError("Discovery did not return a JSON object")
        return parsed

    auth = document("/.well-known/oauth-authorization-server/api/v1")
    if (auth.get("issuer"), auth.get("authorization_endpoint"), auth.get("token_endpoint")) != (
        issuer, issuer + "/oauth2/authorize", issuer + "/oauth2/token"
    ):
        raise ValueError("Issuer or OAuth endpoint did not match staging MCP origin")
    for path in ("/.well-known/oauth-protected-resource/api/v1/mcp", "/api/v1/.well-known/oauth-protected-resource"):
        doc = document(path)
        if (doc.get("resource"), doc.get("authorization_servers"), doc.get("scopes_supported")) != (
            resource, [issuer], ["mcp.read"]
        ):
            raise ValueError("Protected resource did not advertise the expected read-only profile")

    status, headers, _ = request("POST", "/api/v1/mcp")
    challenge = re.match(r'^Bearer\b.*(?:[ ,])resource_metadata="([^"\s]+)"(?:\s*,|\s*$)',
                         headers.get("www-authenticate", ""), re.IGNORECASE)
    if status != 401 or not challenge or challenge[1] != metadata:
        raise ValueError("Anonymous MCP did not return the expected Bearer discovery challenge")


def https_request(host, origin_ca, method, path, *, origin_insecure=False,
                  max_time=DEFAULT_MAX_TIME_SECONDS, runner=subprocess.run):
    """Execute one bounded HTTPS/1.1 probe request and parse framing without body leakage."""
    if origin_ca and origin_insecure:
        raise ValueError("Specify either origin_ca or origin_insecure, not both")
    command = [
        "curl", "--disable", "--silent", "--show-error", "--http1.1", "--include",
        "--proto", "=https", "--noproxy", "*",
        "--connect-timeout", str(DEFAULT_CONNECT_TIMEOUT_SECONDS),
        "--max-time", str(max_time),
        "--max-filesize", "32768",
    ]
    env = {name: value for name, value in os.environ.items()
           if name not in {"CURL_CA_BUNDLE", "SSL_CERT_FILE", "SSL_CERT_DIR"}}
    if origin_ca:
        command += ["--cacert", origin_ca, "--resolve", f"{host}:443:127.0.0.1"]
    elif origin_insecure:
        command += ["--insecure", "--resolve", f"{host}:443:127.0.0.1"]
    if method == "POST":
        command += ["--header", "Content-Type: application/json", "--header", "Accept: application/json, text/event-stream",
                    "--data-binary", '{"jsonrpc":"2.0","method":"initialize","id":1,"params":{}}']
    started = time.monotonic()
    response = runner(command + [f"https://{host}{path}"], capture_output=True, env=env, timeout=max_time + 3)
    elapsed = time.monotonic() - started
    if response.returncode:
        detail = sanitize_curl_error(response.stderr)
        suffix = f": {detail}" if detail else ""
        raise ValueError(f"HTTPS request failed for {path} after {elapsed:.2f}s (curl exit {response.returncode}{suffix})")
    head, separator, body = response.stdout.partition(b"\r\n\r\n")
    lines = head.decode("iso-8859-1").splitlines()
    status = re.fullmatch(r"HTTP/1\.[01] ([1-5][0-9]{2})(?: .*|$)", lines[0]) if lines else None
    if not separator or not status:
        raise ValueError("Invalid HTTPS response framing")
    headers = dict((name.lower(), value.strip()) for name, split, value in
                   (line.partition(":") for line in lines[1:]) if split)
    return int(status[1]), headers, body


def _is_transient_probe_error(exc):
    match = _TRANSIENT_EXIT_PATTERN.search(str(exc))
    return bool(match and int(match[1]) in TRANSIENT_CURL_EXIT_CODES)


def retrying_https_request(host, origin_ca, method, path, *, origin_insecure=False,
                           attempts=DEFAULT_RETRY_ATTEMPTS, backoff_seconds=DEFAULT_RETRY_BACKOFF_SECONDS,
                           requester=None, sleep_fn=time.sleep, err_stream=sys.stderr, label="MCP probe"):
    """Retry bounded transient transport or gateway-warmup errors while failing fast on contract/TLS rejections."""
    if attempts < 1:
        raise ValueError("attempts must be at least 1")
    call = requester or (lambda m, p: https_request(host, origin_ca, m, p, origin_insecure=origin_insecure))
    for attempt in range(1, attempts + 1):
        try:
            status, headers, body = call(method, path)
        except subprocess.TimeoutExpired:
            if attempt >= attempts:
                raise ValueError(f"HTTPS request timed out for {path} after {attempts} attempts")
            print(f"{label}: subprocess timeout for {path} (attempt {attempt}/{attempts}); retrying", file=err_stream)
        except ValueError as exc:
            if not _is_transient_probe_error(exc) or attempt >= attempts:
                raise
            print(f"{label}: transient transport failure (attempt {attempt}/{attempts}): {exc}; retrying", file=err_stream)
        else:
            if status in TRANSIENT_HTTP_STATUSES and attempt < attempts:
                print(f"{label}: transient HTTP {status} for {path} (attempt {attempt}/{attempts}); retrying", file=err_stream)
            else:
                return status, headers, body
        if backoff_seconds > 0:
            sleep_fn(backoff_seconds)
    raise AssertionError("Unreachable retry termination")


def run_probe_cli(label, verify_fn, host, *, origin_ca=None, origin_insecure=False,
                  success_message, err_stream=sys.stderr, out_stream=sys.stdout):
    """Run discovery/challenge verification against origin or public ingress with safe error reporting."""
    scope = "origin" if (origin_ca or origin_insecure) else "public"
    try:
        verify_fn(
            f"https://{host}",
            lambda method, path: retrying_https_request(
                host, origin_ca, method, path, origin_insecure=origin_insecure,
                err_stream=err_stream, label=f"{label} ({scope})",
            ),
        )
    except (ValueError, OSError, subprocess.TimeoutExpired) as exc:
        # Avoid JSONDecodeError and subprocess error context, which may embed response data.
        message = str(exc) if type(exc) is ValueError else "HTTPS probe could not parse or reach the response"
        print(f"{label} ({scope}): {message}", file=err_stream)
        return 1
    print(f"{success_message} ({scope})", file=out_stream)
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host")
    parser.add_argument("--origin-ca", help="Use this CA and resolve the host to loopback")
    args = parser.parse_args()
    if not HOSTNAME_PATTERN.fullmatch(args.host):
        parser.error("Expected a dedicated lowercase DNS hostname")
    return run_probe_cli(
        "Staging MCP", verify_ingress, args.host, origin_ca=args.origin_ca,
        success_message="Staging MCP read-only HTTPS discovery and anonymous challenge passed",
    )


if __name__ == "__main__":
    sys.exit(main())
