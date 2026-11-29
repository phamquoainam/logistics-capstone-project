# D9 approved wire and proposal parity controls

From repository root, with pinned Node24.13.0:

```powershell
node contracts/admin-work-notifications-review/validate.mjs
```

Uses existing `packages/api-client` Ajv8.20.0/ajv-formats3.0.1. No installation,
HTTP, DB, runtime registration or writes. Checks
[D9A–D9C](../../docs/implementation/admin-work-notifications.local-test.proposed.md)
and [proposed OpenAPI](../../docs/implementation/admin-work-notifications.contract.proposed.json).

Structural fixtures cover closed fields, exact source/category/scope/coverage,
safe errors, pagination and omission of private/read-tracking fields. Separate
semantic fixtures illustrate query/time/path/id/order invariants; JSON Schema
cannot prove them or current backend authority. Mutation controls reject loosened
auth/permissions/source/DB/effect policy. Prior Identity/D7/D8 accepted contract
fingerprints stay fixed.

Owner approved D9A–D9C on 2026-11-27. The validator also requires exact wire/policy
parity with [accepted API](../openapi/admin-work-notifications.yaml), allowing only
review/runtime lifecycle metadata to differ. Endpoint implementation and real
PG/HTTPS/browser evidence are recorded [separately](../../docs/implementation/admin-work-notifications.evidence.md).
PASS here is **APPROVED_WIRE_PARITY_NOT_RUNTIME_ACCEPTANCE**. No durable/read-tracked
inbox or full ADM-17/Spec028 acceptance is claimed.
