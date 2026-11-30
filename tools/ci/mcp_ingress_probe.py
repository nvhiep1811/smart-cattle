"""Unauthenticated staging gate; emit neither response bodies nor OAuth values."""

import argparse
import json
import os
import re
import subprocess
import sys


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


def https_request(host, origin_ca, method, path):
    command = ["curl", "--disable", "--silent", "--http1.1", "--include", "--proto", "=https",
               "--noproxy", "*", "--connect-timeout", "4", "--max-time", "8", "--max-filesize", "32768"]
    env = {name: value for name, value in os.environ.items()
           if name not in {"CURL_CA_BUNDLE", "SSL_CERT_FILE", "SSL_CERT_DIR"}}
    if origin_ca:
        command += ["--cacert", origin_ca, "--resolve", f"{host}:443:127.0.0.1"]
    if method == "POST":
        command += ["--header", "Content-Type: application/json", "--header", "Accept: application/json, text/event-stream",
                    "--data-binary", '{"jsonrpc":"2.0","method":"initialize","id":1,"params":{}}']
    response = subprocess.run(command + [f"https://{host}{path}"], capture_output=True, env=env, timeout=10)
    if response.returncode:
        raise ValueError(f"HTTPS request failed for {path} (curl exit {response.returncode})")
    head, separator, body = response.stdout.partition(b"\r\n\r\n")
    lines = head.decode("iso-8859-1").splitlines()
    status = re.fullmatch(r"HTTP/1\.[01] ([1-5][0-9]{2})(?: .*|$)", lines[0]) if lines else None
    if not separator or not status:
        raise ValueError("Invalid HTTPS response framing")
    headers = dict((name.lower(), value.strip()) for name, split, value in
                   (line.partition(":") for line in lines[1:]) if split)
    return int(status[1]), headers, body


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host")
    parser.add_argument("--origin-ca", help="Use this CA and resolve the host to loopback")
    args = parser.parse_args()
    if not re.fullmatch(r"(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z][a-z0-9-]{0,62}", args.host):
        parser.error("Expected a dedicated lowercase DNS hostname")
    try:
        verify_ingress(f"https://{args.host}", lambda method, path: https_request(args.host, args.origin_ca, method, path))
    except (ValueError, OSError, subprocess.TimeoutExpired) as exc:
        # Avoid JSONDecodeError and subprocess error context, which may embed response data.
        message = str(exc) if type(exc) is ValueError else "HTTPS probe could not parse or reach the response"
        print(f"Staging MCP: {message}", file=sys.stderr)
        return 1
    print("Staging MCP read-only HTTPS discovery and anonymous challenge passed (" +
          ("origin" if args.origin_ca else "public") + ")")
    return 0


if __name__ == "__main__":
    sys.exit(main())
