# Backend user-facing localization (VI / EN)

Source identifiers, error codes, JSON keys, enum values and business tool names remain English.
User-facing copy is localized separately. This change does not translate user input, business notes,
real conversation titles, stored chat history or provider-generated advice retrospectively.

## Language selection

- Send the application's selected `Accept-Language: vi` or `en`, not the browser/OS language by accident.
- Conversation title fallbacks, new system-authored Agent replies/draft messages, notification display
  and Core-rendered MCP/human-approval pages support regional and weighted preferences.
  Missing, invalid, unsupported or wildcard-only preferences use English as the technical fallback.
- This is a presentation policy, not a new global MVC locale resolver. Email keeps its separate
  recipient/configuration locale and time zone. The existing ADVICE language policy remains unchanged.
- New Agent exchanges save the generated language. Idempotent replay and history return the saved
  exchange without translating it, dispatching again or consuming additional quota. Changing language
  is not permission to replace the idempotency key after an uncertain response.
- Browser approval pages use the browser request's `Accept-Language`. Canonical locator URLs, query
  restrictions, native HTTPS, session lifetime, CSRF fields and authentication remain unchanged.
  No `lang` query parameter, token-bearing link or arbitrary return URL has been added.

## Notifications

V126 adds nullable `event_code` and object-valued `event_params`, without rewriting historical rows.
GET `/api/v1/notifications` and PATCH `/api/v1/notifications/{id}/read` retain all original fields and add:

```json
{
  "eventCode": "WORK_ASSIGNED",
  "eventParams": {},
  "title": "Task assigned",
  "content": "A task has been assigned to you. Open its details to see the schedule and instructions."
}
```

The fields are read-only. Codes are presentation metadata, never permissions or authority.
All reads still use the recipient plus the selected farm/platform scope. Mark-as-read remains idempotent.

| Event codes | Parameters |
| --- | --- |
| `WORK_ASSIGNED`, `WORK_COMPLETED`, `WORK_REPLAN_REQUIRED` | `{}` |
| `WORK_DUE` | `scheduledAt` (business-local ISO date-time), `dateOnly`, `replanRequired` |
| `UNASSIGNED_DUE` | `scheduledAt`, `dateOnly` |
| `HEALTH_RECORDED` | `severity`: `MILD`, `MODERATE`, `SEVERE` |
| `SUPPORT_REPLY`, `SUPPORT_STATUS_CHANGED`, `SUPPORT_AUTO_CLOSED` | `{}` |
| `FIELD_REQUEST_CREATED` | `requestType`: `SUPPLY`, `ISOLATION`, `CATTLE_MOVE`; `alreadyMoved` |
| `FIELD_REQUEST_DECIDED` | `status`; optional original `decisionNote` for a rejection |
| `DELEGATED_CREATED`, `DELEGATED_WITHDRAWN` | `{}` |
| `DELEGATED_DECIDED`, `DELEGATED_SUCCEEDED` | original decision/event code |
| `VACCINATION_REVIEW` | original verification `eventType` |

BE supplies localized `title`/`content` for recognized events. FE can display them directly, or use the
metadata for its own localization. For null/unknown codes, preserve returned text; do not match a
Vietnamese/English sentence to guess an event. Always render as escaped plain text. Do not translate
or parse the owner's `decisionNote`. Refetch/rekey cached notification responses when language changes.
Unknown parameter keys and explicit JSON `null` values remain readable for forward compatibility.

## Deployment and rollback

- Apply V126 through normal Flyway deployment **before** running code that reads/writes these columns.
  Historical rows stay readable with `eventCode: null`, `eventParams: {}`.
- Rolling back the application can leave the additive columns in place; old readers ignore them and
  old writers omit them. Do not delete notification history or edit an applied Flyway migration.
- Extending languages means adding reviewed message bundles, extending the supported-locale list
  in `UiLocale`, and testing placeholders, HTML escaping, fallback and replay. It does not require
  changing tenant/domain logic or translating machine-readable codes.
- FE must verify language switching and actual web/mobile rendering. This backend change does not
  certify browser navigation language, email inbox rendering or external MCP-client acceptance.
