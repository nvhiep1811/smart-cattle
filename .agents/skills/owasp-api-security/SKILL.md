---
name: owasp-api-security
description: SmartCattle security implementation and review checklist aligned with OWASP API Security Top 10 (2023); requirements are not claims of verified enforcement.
---

# SmartCattle API Security

This is implementation guidance, not a security certification or a completed release checklist. Inspect current code, configuration names and relevant tests without exposing secret values.

## Tenant and function authorization
- Resolve authenticated actor, selected farm and current membership using existing guards. An account may own/join multiple farms; never assume User.getFarm().
- Scope reads and mutations to the authorized farm and resource. Test same-role cross-farm access, inactive/revoked membership and permission changes during long-running operations.
- Follow actual platform roles and operation permissions; a generic ADMIN annotation does not establish farm authorization.
- Preserve public DTO allowlists; never bind arbitrary request properties directly to entities or expose secret/internal fields.

## Authentication and approval
- Preserve existing password/passkey, verification, reset and invitation flows; do not make a generic authentication preference a new product requirement.
- Use current token TTL, hashing, revocation and rotation policies rather than hardcoded example durations. Never log credentials, approval links or bearer tokens.
- Preserve separate REST, OAuth/MCP and browser approval security chains, session binding and CSRF protections.
- MCP tokens cannot approve writes or impersonate application login. Validate current user/farm/client/scope and human approval, including replay and concurrent execution.

## Resource consumption and business abuse
- Reuse the existing Redis rate-limit implementation and trusted proxy/IP handling. Do not label separate INCR and EXPIRE calls a sliding-window algorithm or an atomic implementation.
- Preserve endpoint-specific byte/pixel/body/page/concurrency limits and configured quota policies; do not impose arbitrary universal 5 MB or 50-row defaults.
- Test provider timeouts, bounded response bodies, non-finite values, retry/failover classification and idempotent accounting.
- Preserve membership, purchased entitlement snapshots and quota checks at execution time where required. Do not retry side-effecting operations without the existing replay protection.

## Storage, SSRF and attachments
- Do not accept arbitrary user-controlled fetch URLs. Core authorizes and sends bounded image bytes to internal Vision; do not invent R2 fetching inside Vision.
- Reuse private object ownership, download authorization, scan/quarantine and cleanup policies. A syntactically valid object key is not proof of access rights.
- Keep attachment and backup credential/bucket perimeters separate. Never enable public access or destructive remote retention as part of an unrelated change.

## Configuration and external responses
- Sanitize external payloads and user-visible failures; do not leak stack traces or provider secrets.
- Preserve explicit CORS, trusted forwarding and route-appropriate CSP/frame policies. Embedded MCP Apps and human approvals may have different policies; do not apply one blanket header without checking the existing route.
- Restrict management endpoints appropriately while preserving the authenticated health/readiness endpoints needed by deployment checks.
- Keep OpenAPI and operation contracts synchronized; OAuth/MCP discovery endpoints follow their protocol rather than business REST wrapping.

## Evidence required for a release review

| Area | Evidence to collect |
|---|---|
| Tenant access | Cross-farm, revoked membership and role-specific tests |
| Authentication | Invalid/expired/revoked credentials; CSRF/session tests where applicable |
| DTOs and external input | Mass assignment, malformed payload and finite-value tests |
| Resource limits | Actual body/decoded image bounds, rate/quota and saturation tests |
| Business writes | Approval, concurrent replay and audit/accounting tests |
| Storage | Private download, ownership, scan/cleanup and SSRF boundary tests |
| Configuration | Sanitized failures and route-specific security/health configuration |
| Dependencies | Findings triage against the deployed lockfiles/images |

Record the command, date, scope, outcome and skips. Passing one test does not mark an entire OWASP category enforced.

Reference: https://owasp.org/API-Security/editions/2023/en/0x11-t10/
