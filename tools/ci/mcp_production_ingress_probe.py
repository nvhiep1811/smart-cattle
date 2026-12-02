"""Unauthenticated production MCP discovery and challenge probe; emits no OAuth values."""

import argparse
import json
import re
import sys

try:
    from tools.ci.mcp_ingress_probe import HOSTNAME_PATTERN, run_probe_cli
except ModuleNotFoundError:  # Executed directly from a release bundle.
    from mcp_ingress_probe import HOSTNAME_PATTERN, run_probe_cli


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
        raise ValueError("Issuer or OAuth endpoint did not match production MCP origin")

    expected_scopes = {"mcp.read", "mcp.propose", "offline_access"}
    for path in ("/.well-known/oauth-protected-resource/api/v1/mcp", "/api/v1/.well-known/oauth-protected-resource"):
        doc = document(path)
        scopes = doc.get("scopes_supported")
        if (doc.get("resource") != resource or doc.get("authorization_servers") != [issuer]
                or not isinstance(scopes, list) or set(scopes) != expected_scopes):
            raise ValueError("Protected resource did not advertise the approved production read/write/refresh profile")

    status, headers, _ = request("POST", "/api/v1/mcp")
    challenge = re.match(r'^Bearer\b.*(?:[ ,])resource_metadata="([^"\s]+)"(?:\s*,|\s*$)',
                         headers.get("www-authenticate", ""), re.IGNORECASE)
    if status != 401 or not challenge or challenge[1] != metadata:
        raise ValueError("Anonymous MCP did not return the expected Bearer discovery challenge")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host")
    parser.add_argument("--origin-loopback", action="store_true",
                        help="Resolve the host to loopback and skip origin certificate chain validation")
    args = parser.parse_args()
    if not HOSTNAME_PATTERN.fullmatch(args.host):
        parser.error("Expected a dedicated lowercase DNS hostname")
    return run_probe_cli(
        "Production MCP", verify_ingress, args.host, origin_insecure=args.origin_loopback,
        success_message="Production MCP public HTTPS discovery, read/write/refresh scopes, and anonymous challenge passed",
    )


if __name__ == "__main__":
    sys.exit(main())
