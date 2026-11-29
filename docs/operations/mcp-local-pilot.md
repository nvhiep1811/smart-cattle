# MCP local pilot

This is a test run, not production activation. Use disposable farm data, a new
MCP signing key, and a private TLS certificate chain. Do not import dev or prod
application secrets. Leave proposals, human proposal approval, MCP sessions and
MCP Apps off for the first external-client trial.

## Run the browser gate first

Use the existing Core HTTPS fixture, a dedicated `smartcattle_test` PostgreSQL
database (loopback on port 55432 or 15432), and an isolated Redis instance. Use the
CI test environment whitelist in `tools/ci/backend_gates.py`; set
`SMARTCATTLE_MCP_BROWSER_SMOKE=1` in that environment. Then run from the repository root:

```powershell
mvn -B -ntp -f services/core-service/pom.xml "-Dtest=McpHttpsSdkIntegrationTest" test
```

The optional case needs Python with Playwright and an existing Chrome install.
Chrome uses a fresh profile and pins only the fixture certificate's public key.
It submits the actual Core login and consent forms, then follows the redirect
to a registered HTTPS or loopback callback handled by the test fixture. No
authorization code is sent to an external service. The Java SDK case in the
same class exercises code exchange, discovery and an authorized farm read.

## Before connecting a hosted client

1. Use `infrastructure/mcp/mcp-operator.yaml.example` with a separate configuration
   for the demo server. Allowlist one demo farm, use an active member of that farm,
   and bind the OAuth issuer to exactly `https://mcp-dev.smartcattle.id.vn/api/v1`.
   The MCP resource is the issuer plus `/mcp`, not the bare hostname.
2. Use the dedicated Nginx MCP vhost as the starting point. Forward only
   `/api/v1/mcp`, the MCP login/consent/logout/connections endpoints,
   `/api/v1/oauth2/authorize`, `/api/v1/oauth2/token`, `/api/v1/oauth2/jwks`, and the
   two discovery documents (including their root RFC aliases). Omit BYOK,
   generic delegated approvals, normal REST and actuator routes. Keep Core TLS
   verification enabled and preserve the canonical Host. Do not expose Core's
   private listener to the Internet. Keep this vhost's access log off so
   authorization query parameters and approval locators are not logged.
3. Use the existing named dev tunnel, not a random-hostname quick tunnel. Copy
   `infrastructure/mcp/cloudflared-local-pilot.yaml.example` outside the repo and
   replace the example hostname, CA and credentials paths before validation.
   Point it at the local Nginx HTTPS listener. Set `originServerName` to the
   certificate name and `caPool` to the demo CA; end the ingress rules with
   `http_status:404`. Do not use `noTLSVerify` or route directly to Core.
   Verify the two root discovery documents (200), MCP without credentials (401),
   and the public auth REST and actuator routes (404) before adding a client.
4. Register Claude's hosted connector as its own public PKCE client with
   `https://claude.ai/api/mcp/auth_callback`. For a read-only pilot, grant only
   `mcp.read` and check that both protected-resource discovery and the
   connector request list only that scope. Claude otherwise uses the scopes
   advertised by discovery when the 401 challenge does not specify them. In Claude,
   choose **Use your own OAuth client**; this server issues no client secret.
   Start with one known farm read. Record which client and app version actually
   completed the flow, not merely whether its configuration was accepted.
5. Stop the demo tunnel after the session. Keep local TLS material, credentials,
   tokens and test output containing request bodies out of Git.

For a proposal lookup pilot, verify `feed_type_list` with a normal read grant.
If the client can explicitly request additional scopes, use a separate demo
registration for `mcp.read mcp.assignees.read` and consent as the demo farm Owner.
Verify the old read connection still cannot discover or call `work_assignee_list`,
and the new connection returns only the demo member's ID and display name.
If the client cannot opt in, leave the lookup unavailable in that client.

## Verify R09 renewal with ChatGPT

Use a separate disposable connection and enable `refresh-enabled: true` only
on that registered client in the protected operator file. Keep the business
scope at `mcp.read`. On the dedicated ChatGPT pilot, set
`app.mcp.oauth.advertise-offline-access-in-resource-metadata: true`. This setting
defaults to false and requires every registered client on the endpoint to opt in
to refresh, since the discovery response is shared. Check that the authorization
server advertises `refresh_token`, and that both protected-resource metadata URLs
include `offline_access` as a hint. Do not require it in the bearer challenge or
add it as a tool permission. Connect again with fresh consent; an old read-only
authorization without renewal consent cannot refresh.

1. Sign in, consent to continuing access, and call a known farm read through
   ChatGPT. Confirm the authorization request included `offline_access`, without
   saving its full URL or OAuth credentials.
2. After the original token expires (allow six minutes for the five-minute
   token and clock tolerance), request a fresh farm read without signing in.
   Confirm the server processed a new tool call and replaced the original
   refresh credential. Record event times and outcomes, not token values or
   digests. A conversational answer alone does not prove renewal.
3. Revoke only that connection in SmartCattle and verify the next read is denied
   and cannot be restored by refresh. Remove the pilot opt-in and close the
   pilot tunnel after the session. This does not accept another client or prod.

Before tearing down the disposable stack, save a sanitized summary of OAuth
issuance, rotation and revocation times, and the MCP operation/status for the
observed read and denial. Use no access tokens, digests, authorization codes,
user/farm IDs, request bodies, or tool results in the report. If the browser
shows a reconnect prompt without a new request at Core, record the prompt and
the missing request separately.

If a client presents a refresh token twice, including a retry after a lost
response, SmartCattle revokes that connection. Reconnect with fresh consent
instead of repeatedly retrying. Tokens cannot refresh after one hour without
successful renewal or past the original consent deadline.

## What this does not prove

The local Chrome/SDK fixture and the Nginx routing fixture test separate
boundaries. They do not prove the live tunnel or hosted client works. Treat the
first read in the actual client, followed by a revoke-and-reconnect check, as a
separate acceptance step. The local SDK verifies protocol behavior, not feature
support in Claude, ChatGPT or VS Code. Do not broaden OAuth grants simply to
make a client connect.

References: [Cloudflare origin TLS parameters](https://developers.cloudflare.com/tunnel/reference/origin-parameters)
and [Claude connector authentication](https://claude.com/docs/connectors/building/authentication).
