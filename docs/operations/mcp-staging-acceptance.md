# MCP read-only: VPS staging acceptance

Regular CD is unchanged. `stage` defaults to MCP off. The explicit `mcp_staging` input applies only to `stage` from `main`; it cannot be used with `promote`, `rollback` or the rehearsal workflow. The profile forces MCP sessions, Apps, refresh advertisement and proposal write/approval off. Configure the staging OAuth client for `mcp.read` only, with refresh disabled and the exact callback URI. There is no production MCP activation in this profile.

## Prepare the staging host (separate operator approval)

- Select a dedicated DNS hostname distinct from the staging REST/web hostname. Point it only at the staging gateway and confirm trusted public HTTPS on 443. Keep Core 8443, Postgres and Redis private. If proxied, require verified origin TLS and disable caching for the MCP hostname. The MCP gate does not treat a bot challenge as success; fix the narrow policy for the approved client rather than turning off security for the zone.
- Create `/opt/smartcattle/mcp-staging` owned by `deploy`, mode `0700`. Use only ordinary, nonempty files owned by `deploy`, mode `0600` or `0640`; do not ship them in release archives or GitHub Actions artifacts. For files read by Core's non-root user, use `0640` with the runtime container group (check the exact candidate image; do not guess a UID/GID).

| File | Contents |
| --- | --- |
| `hostname` | One lowercase DNS hostname, without scheme, path or port. |
| `operator.yaml` | Staging-only farm allowlist and registered OAuth client(s). Use `infrastructure/mcp/mcp-operator.yaml.example` as a reference. Ensure `app.mcp.tls.key-store-password: ${MCP_TLS_KEY_STORE_PASSWORD}` and set `app.mcp.oauth.key-id`. The overlay fixes issuer, resource, file paths and read-only flags. |
| `signing.pem` | Dedicated staging RSA signing key in unencrypted PKCS#8; readable by Core as above. No production key reuse. |
| `upstream.p12` | Core TLS server chain and key. The leaf must have `DNS:smartcattle-core` in its SAN; readable by Core as above. |
| `upstream-ca.pem` | Trust anchor for the Core certificate, checked by Nginx. |
| `gateway-chain.pem`, `gateway-key.pem` | Gateway leaf/chain and key for the dedicated staging MCP hostname. |
| `gateway-ca.pem` | Trust anchor for the direct local probe against the gateway certificate. The separate public probe uses system trust instead. |

For the [non-root gateway](production-transport-readiness.md#operator-setup--not-executed-automatically),
keep `gateway-chain.pem`, `gateway-key.pem` and `upstream-ca.pem` owned by `deploy`
with mode `0640` and the dedicated gateway group (GID `10081` without remapping).
These are individual read-only file mounts; keep the host directory at `0700`.
The mounted public MCP template must also be readable by the gateway. Do not
share the Core group, private signing key or keystore with the gateway.

Set `MCP_TLS_KEY_STORE_PASSWORD` only in the staging VPS's protected `.env.prod`. Do not copy production secrets or reuse a production OAuth registration. The release includes only code and the checked-in Nginx template; all files above remain on the VPS. Compose resolves the template bind relative to the base manifest. Nginx verifies the upstream CA and `smartcattle-core` name independently of the browser-facing hostname. See the [Compose merge rules](https://docs.docker.com/compose/how-tos/multiple-compose-files/merge/) and [Nginx upstream TLS directives](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_ssl_name).

## Accept the exact candidate

1. After CI passes on `main`, dispatch CD with `operation=stage`, `mcp_staging=true`, and both release inputs empty. Do not first stage the same SHA with a different bundle: the runner never replaces a saved release bundle for the same SHA.
2. Record SHA, staging run ID and three digests. The shared deploy runner must pass both direct-to-origin and public HTTPS discovery, exact resource and issuer, read-only scopes, and the anonymous `401` Bearer challenge before recording success. Do not save authorization URLs, codes, credentials, cookies or tokens in evidence.
3. In a real browser, connect one already-reviewed client to the staging-only account and approved fixture farm. Check login → consent → callback → read `barn_list`; verify the returned farm data, that another farm is not available and that no write tool is advertised. Revoke from **AI Connections** and verify the next read with that grant is denied. Record only statuses and non-sensitive fixture evidence. Local Chrome/CI fixtures are not evidence for this hosted client step.
4. Confirm ordinary web/API still work. This stage does not touch production and does not certify refresh, proposal creation or approval. Use the [isolated refresh pilot](mcp-local-pilot.md#verify-r09-renewal-with-chatgpt) when validating renewal changes. Production activation or retention uses separate configuration, approval and a [production canary](production-cd-runbook.md#production-mcp-canary); `staging-verified` is not that approval. Gemini web is not a staging release gate.

On a failed candidate with a verified baseline, automatic rollback restores the baseline with MCP off and keeps the PostgreSQL volume. If there is no verified baseline or recovery cannot pass, preserve `.release-pending` and follow the [release runbook](production-cd-runbook.md). For planned shutdown use the reviewed base manifests without the MCP overlay, verify REST health and confirm the MCP endpoint no longer responds as an active connector. Do not drop or downgrade the database.
