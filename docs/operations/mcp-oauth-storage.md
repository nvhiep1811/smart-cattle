# MCP OAuth storage and cleanup

This describes the current Core implementation. It is not an incident-response
substitute or a schema migration plan.

| Storage | What is persisted | Automatic cleanup |
| --- | --- | --- |
| `oauth2_authorization` | Spring's native flow stores authorization codes and code-exchange access tokens as application-level text values, not digests. It also holds transient authorization state. The normal MCP refresh path does not write the native `refresh_token_value` column. | Once the effective protocol deadline is more than 24 hours old, up to 200 eligible rows per pass. The deadline uses access-token expiry first, then code expiry, then creation time plus five minutes. |
| `mcp_oauth_refresh_tokens` | SHA-256 digests, grant binding and lifecycle timestamps, not the refresh credential. A consumed digest remains useful for replay detection even after its idle deadline. | Up to 1,000 rows per pass when the original grant deadline is reached; not on idle expiry or revocation alone. |
| `mcp_grants` and proposal audit | Durable consent and business history, not raw OAuth credentials. | Not deleted by the OAuth cleanup job. |

With MCP enabled, the first pass is scheduled five minutes after startup and
later passes 30 minutes after the previous pass finishes. Both deletes use
`SKIP LOCKED`, so rows eligible for cleanup can remain temporarily under load.
No retention pass shortens or extends token validity. Old snapshots or backups
are not redacted when the live row is removed: treat database exports and backups
as credential-bearing, enforce restricted access and encryption, and never load
production dumps into shared development fixtures.

## Operator-only read-only check

Run with approved read-only database access and the application's actual schema
on the search path. It returns only counts, not values, digests, actor IDs, URLs
or payloads. The timeout bounds a one-off check; do not scrape it at high
frequency on the production database.

```sql
BEGIN TRANSACTION READ ONLY;
SET LOCAL statement_timeout = '3s';

SELECT count(*) FILTER (
           WHERE COALESCE(access_token_expires_at, authorization_code_expires_at,
                          protocol_created_at + INTERVAL '5 minutes')
                 < CURRENT_TIMESTAMP - INTERVAL '24 hours'
       ) AS native_eligible_for_cleanup,
       count(*) FILTER (WHERE refresh_token_value IS NOT NULL) AS native_refresh_value_rows
FROM oauth2_authorization;

SELECT count(*) FILTER (WHERE grant_expires_at <= CURRENT_TIMESTAMP)
           AS refresh_eligible_for_cleanup,
       count(*) FILTER (WHERE consumed_at IS NOT NULL AND grant_expires_at > CURRENT_TIMESTAMP)
           AS refresh_replay_evidence_retained
FROM mcp_oauth_refresh_tokens;

COMMIT;
```

- Nonzero eligible counts can be normal between passes. If they grow over several
  scheduled passes, check Core and PostgreSQL health, scheduling and lock
  contention. Do not manually delete rows or widen database permissions.
- `native_refresh_value_rows` should be zero for the current MCP flow. A nonzero
  result calls for a review of deployed versions and migration history without
  selecting or copying the values.
- Retained replay evidence is expected and does not mean there are that many
  active connections or observed replay incidents.

For a suspected exposure, follow the [MCP incident guidance](ai-gateway-mcp-runbook.md#oauthmcp-incidents)
and preserve only sanitized evidence. Waiting for cleanup does not contain a
leak. If protection of the remaining native text fields is required, design it
separately: Spring's native lookup, PKCE redemption, replay/revocation semantics,
and rollback compatibility all need regression coverage. Do not rewrite token
columns in place.
