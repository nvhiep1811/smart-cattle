# Production transport readiness

Status, 2026-10-30: HTTPS-only production configuration implemented; real-certificate/Cloudflare deployment acceptance is pending. This document does not authorize deployment or change the current LAN development setup.

## What the supplied configuration does

| Listener/template | Ordinary REST | MCP/OAuth/human approval/BYOK |
| --- | --- | --- |
| `nginx.prod.conf`, port 80 | Only exact `/health` and private `/ready` remain available; all other paths return 426 before upstream forwarding | Returns 426, even with forged forwarding headers |
| `nginx.prod.conf`, port 443 | TLS 1.2/1.3; existing REST/upload/CORS/body limits retained; forwards to private Core HTTP connector | Returns 426; must use the separately configured native TLS vhost |
| `mcp-tls-server.conf.example`, opt-in port 443 | Not a general REST virtual host; unmatched requests return 404 | Uses HTTPS to Core with CA and hostname verification |
| Production CD Compose | Publishes 80/443; requires a read-only certificate directory and the verified image digests from the release bundle | Does not automatically enable MCP or its additional Core TLS connector |

The offline Gateway fixture verifies these routing rules, not exposure of an actual production credential. Do not infer a deployed vulnerability or production acceptance solely from this table. The MCP TLS template remains a separate native-protocol vhost; configure its canonical hostname/origin distinctly from the REST vhost. Do not install two vhosts with the same hostname and port. Default production REST uses `api.smartcattle.id.vn`; operator changes require another reviewed release configuration.

The shared REST server checks native `$scheme` before selecting a route; it never relies on `Forwarded` or `X-Forwarded-Proto` to accept plaintext. HTTPS responses receive HSTS. The REST-to-Core hop remains HTTP only on the trusted private Docker network; Core has no published production host port. Do not expose that connector through another ingress. MCP/approval/BYOK still require native verified HTTPS to Core and cannot use this HTTP hop.

## Operator setup — not executed automatically

1. Store the certificate chain as `fullchain.pem` and matching key as `privkey.pem` in a protected directory outside the repository/build context. Restrict key ACLs; NGINX's master must be able to read it. See [NGINX certificate/key requirements](https://nginx.org/en/docs/http/configuring_https_servers.html).
2. In the protected production environment file, set `GATEWAY_TLS_CERT_DIR` to that absolute directory. CD supplies `GATEWAY_IMAGE_TAG` and the three image digests via the saved release bundle. Dev Compose does not require either TLS material or a new port.
3. Production Compose binds that directory read-only at `/run/gateway-certs` with `create_host_path: false`. A missing/blank variable fails Compose validation; a missing/invalid certificate or key fails NGINX startup. There is no generated self-signed certificate or HTTP API fallback.
4. Validate the proposed production configuration using both Compose files and the saved `release.env` (see the [production CD runbook](production-cd-runbook.md)); do not print the rendered secrets. Verify the release artifact with `nginx -t` and fake-certificate staging tests before separately approving activation.
5. Configure Cloudflare Full (strict), origin protection and HTTPS-only clients. These external operations and real certificate renewal remain operator tasks. A default HTTP connection from Cloudflare to this gateway cannot unlock REST; it receives 426.

For rollback, select a previously verified **HTTPS-capable** immutable release/configuration while retaining the protected certificate mount. Do not roll back to the old plaintext production API configuration or enable HTTP to work around a certificate failure. Replacing mounted certificate files requires a controlled NGINX reload/replacement and renewal validation; it is not performed by this application.

## Recommended target and release gate

Use Cloudflare HTTPS at the edge and a verified HTTPS origin for the API. Cloudflare **Full (strict)** validates the origin certificate; it is not a replacement for a configured HTTPS origin, restrictions on direct origin access, or HTTPS client URLs. See [Cloudflare Full (strict)](https://developers.cloudflare.com/ssl/origin-configuration/ssl-modes/full-strict/) and [origin protection](https://developers.cloudflare.com/ssl/origin-configuration/authenticated-origin-pull/).

Before exposing accounts or real data, the operator must verify:

1. The deployed HTTPS virtual host covers ordinary REST, multipart uploads, attachments and any required streaming routes, with the tested per-route limits and CORS ownership preserved. Verify the actual release/configuration, not just this source checkout.
2. API clients use `https://api.smartcattle.id.vn`; no credential-bearing request is initially sent over HTTP. A redirect cannot undo credentials already transmitted over plaintext.
3. HTTP cannot forward credential-bearing requests to Core on any publicly reachable entry point. Keep only explicitly justified non-sensitive HTTP exceptions. Restrict direct access to the origin; do not trust client-supplied forwarding headers as proof of HTTPS.
4. Origin certificates, hostname validation, listener bindings, firewall rules and the actual deployed image/configuration are checked without capturing credentials.
5. Preserve native verified HTTPS for MCP, browser approval and BYOK all the way to Core. Do not weaken their checks to accommodate a new REST ingress.
6. Validate the final ingress against isolated fixtures and then staging, including private readiness, uploads and streaming. Record the selected topology, immutable image/configuration and rollback path before production activation.

No domain probes, Cloudflare settings, real certificates, firewall rules, live container ports or `.env` values were changed. The repository production configuration has changed under explicit approval; running services have not been redeployed.

## Local evidence and limits

- Before the production fix, the new regression caught three failures: HTTP login/me reached Core instead of being refused, and the dummy Core count increased. Existing 244 assertions still passed; that RED run did not pass overall.
- The updated fixture tests REST HTTPS and native MCP TLS together on the same port using different names, plus HTTP refusal, CORS, upload bounds, invalid/missing TLS material and independent native upstream SNI/CA validation. See the latest run record in `infrastructure/nginx/tests/README.md` for verified counts.
- Dummy upstreams and one-day certificates ran in a single non-root container with no external network or published ports, read-only source/rootfs, bounded scratch/resources and a wall-clock deadline. The exact owned fixture and dummy material were removed.
- Follow-up packaging: the complete production Gateway target built successfully, including TypeScript/Vite. A minimal339file tracked-source snapshot excluded env/key files and matched the working tree after build. The built image's config hash matched source; its actual default entrypoint passed fake-certificate HTTPS/static/HSTS and HTTP-refusal checks, and missing certificates failed startup. The269assertion offline suite passed against this exact image too. Build inputs/versions stayed pinned; no local tag was pushed or deployed.
- These checks do not establish effective Cloudflare settings, production PKI, actual origin reachability or Spring authentication correctness. This deployment gate remains open until a real staging/production topology exists and is separately approved.
