# D4 Local Test Staff identity reads

Owner approved D4A–D4C on2026-11-26; [ADR-0021](../../docs/architecture/decisions/ADR-0021-local-staff-directory.md).
The [contract](../openapi/admin-staff-directory.yaml) freezes two target GET
operations with masked DTOs and existing Identity error schemas. This does not
mean both operations are delivered.

Owner retained original D4B and paused list audit after the V3 target_id account
FK conflict. The [D4B-1 alternative](../../docs/implementation/admin-staff-directory-audit-binding.delta.md)
was not chosen. List returns503 after current IAM admission, reads no source,
writes no audit and never returns an empty-success fallback. The200 list schema
remains a target contract, not current runtime behavior. No audit/schema workaround
or list acceptance is claimed.

Implemented scope is `GET /api/v1/admin/staff/{accountId}` and lookup by supplied
Staff ID. It requires exact current SYSTEM IAM and both matching physical
Admin/Staff LOCAL/TEST bindings. Read and immutable detail audit share the existing
transaction; account/principal/business grants remain unchanged. Full email,
proofs, credentials, employment/site facts and session inventory are not exposed.

`identity.staff-directory.enabled` defaults false. Isolated profiles, direct TLS,
SANDBOX and matching physical bindings are prerequisites. Enabling cannot bind
or provision anything. The user's existing Docker preview stays unbound for Staff
unless separately configured by its owner.

Run `node contracts/admin-staff-directory/validate.mjs` from repository root.
This uses the existing pinned API-client Ajv/format dependencies for local schema
and policy checks only, reports CONTRACT_ONLY_NOT_RUNTIME, and changes no files.
Real runtime/PG/browser evidence is recorded separately in
[implementation evidence](../../docs/implementation/admin-personnel-security-v1.md).
