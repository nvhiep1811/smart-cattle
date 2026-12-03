# Rotate the MCP OAuth signing key

This is a planned maintenance procedure for the current single-key, single-host
configuration. It is not a zero-downtime key rollover and does not authorize a
production change. Rehearse the procedure with isolated keys and fixture
accounts before scheduling production.

| Changes at cutover | Does not change just by rotating the key |
| --- | --- |
| Core reloads `signing.pem` and the `key-id` from `operator.yaml`. The public JWKS carries the new key. Otherwise-valid access tokens signed by the old key stop working. | Issuer, resource, registered redirects, allowlist, scopes, grants, proposal history, TLS certificates and application JWT keys. An eligible refresh credential may still renew the same grant with a newly signed access token. |

### Prepare

1. Record the verified release SHA, expected Compose project, MCP hostname and
   old/new public key IDs. Check there is no unresolved deployment and arrange
   one operator to hold the deployment lock for the change. Plan for a short
   interruption to ordinary Core APIs and the browser sessions on that host.
2. Prepare a new **dedicated RSA key** (at least 2048 bits, unencrypted PKCS#8 PEM
   for this loader) and a distinct `app.mcp.oauth.key-id`. Use the production
   filenames and permissions in the [CD runbook](production-cd-runbook.md#optional-production-mcp-explicit-activation-and-rollback).
   In the production overlay the signing file path is fixed; set only its matching
   key ID in the protected operator configuration. Verify format without
   displaying the private key and confirm container runtime read access.
3. For planned maintenance only, retain the previously verified key/config pair
   in approved protected storage until the change is accepted. Never put either
   key into version control, logs, screenshots, build artifacts or a shared
   release bundle. Do not reuse staging material, Origin CA, upstream TLS or the
   ordinary app JWT key.

### Apply and verify

1. Under the deployment lock, install the new key file and matching operator
   configuration as a pair before starting Core. Use the verified production
   release, the same Compose project and the production MCP overlay. Do not
   publish a candidate that changes the release identity or PostgreSQL volume.
2. Ensure Core is **recreated**, including both file mounts. The normal
   deploy runner uses `compose up` without forcing recreation. A same-SHA
   deploy with unchanged Compose configuration is not proof that Core picked
   up a new file or key ID. If needed, the approved operator procedure can
   use `up -d --no-build --pull never --no-deps --force-recreate core-service`
   with the exact verified production Compose inputs; do not use an ad-hoc
   project or stop/remove the stack. See [Docker Compose up](https://docs.docker.com/reference/cli/docker/compose/up/).
3. Verify Core readiness, ordinary API health and MCP discovery through the
   current ingress, without relaxing TLS. Check the public `jwks_uri` from
   authorization metadata matches the configured HTTPS issuer's
   `/oauth2/jwks` endpoint. Expect exactly the new public RSA key ID, no old
   key or private parameters. Do not treat the key ID alone as proof of cutover.
4. Use an approved test connection on an allowed test farm for a fresh
   `barn_list` call. To check continuity, use an eligible test connection
   established before the change and confirm a fresh read after observed
   renewal. If the connector requires sign-in, record that result separately;
   do not manually replay its refresh credential. One successful new sign-in
   does not prove existing grants can renew. No production proposal write is
   needed. Record outcomes and timestamps, never tokens or response payloads.

### If validation fails

- **Planned rotation:** If the previous key is still trusted, restore its key and
  operator configuration together, recreate Core using the verified inputs, and
  repeat the checks. An image-only rollback does not restore the operator-owned
  files. Do not edit release markers, token rows, proposals or database volumes.
- **Suspected compromise:** Do not restore the suspect key. Coordinate containment
  with the operator and disable MCP if safe recovery is not ready. Rotate to clean
  material and explicitly revoke affected grants when renewal must stop. Verify
  denial on a representative affected test connection before resuming. A new
  signing key alone does not revoke stored refresh credentials.

The [local token codec fixture](../../services/core-service/src/test/java/com/smartcattle/core_service/integration/mcp/McpTokenCodecTest.java)
checks the single-key signature cutoff without real keys. The [OAuth integration fixture](../../services/core-service/src/test/java/com/smartcattle/core_service/integration/mcp/McpOAuthAuthorizationIntegrationTest.java)
also renews a pre-change refresh credential under the replacement signer against
the same PostgreSQL grant. The new access token is accepted only by the new key;
the refresh credential rotates, and the grant binding, scope and deadline stay
the same. The fixture recreates the signer and refresh provider, not the whole VM.

A separate local Compose rehearsal used placeholder files in the same read-only
mount layout: ordinary `up` kept the same startup snapshot; targeted recreation
loaded the new pair and left the other service untouched; restoring and recreating
loaded the old pair again.

The [opt-in Core restart test](../../services/core-service/src/test/java/com/smartcattle/core_service/integration/mcp/McpSigningRestartRehearsalTest.java)
closes and starts a second complete Core/Tomcat context in the same JVM, bound
to the same loopback HTTPS endpoint and disposable PostgreSQL schema. It verifies
the new public JWKS, a `401` for the old access token, successful HTTP renewal
without browser cookies, and a real MCP `barn_list` on the same fixture farm.
For local runs, set `SMARTCATTLE_MCP_RESTART_FIXTURE=1` and select
`McpSigningRestartRehearsalTest` with Maven using the dedicated local test
PostgreSQL/Redis environment. Do not point this test at a shared or deployed DB.
This is not an image deployment or hosted connector test. Use the [isolated renewal pilot](mcp-local-pilot.md#verify-r09-renewal-with-chatgpt)
and rehearse the exact release on a non-production host before a live cutover.
