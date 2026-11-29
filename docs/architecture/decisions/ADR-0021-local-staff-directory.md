# ADR 0021 Local Test Staff Directory

Status: ACCEPTED FOR SOURCE/TEST IMPLEMENTATION, Owner2026-11-26.
Authority: explicit approval of [D4A–D4C](../../implementation/admin-staff-directory-local-test.proposed.md).

Permit current exact SYSTEM IAM to read a masked projection of registered SUPPORT
Staff identities on the same physically bound Admin AND Staff LOCAL/TEST database.
Reuse existing Identity admission/transaction, V36 runtime SELECT and V3 immutable
audit INSERT. No schema/ACL/migration/grant changes, Staff mutations, business
privileges, employment/site facts or extra meaningful activity are approved.

Two approved GET operations and exact DTO/error/cursor semantics are frozen in
[Staff Directory OpenAPI](../../../contracts/openapi/admin-staff-directory.yaml).
The proposal JSON remains the historical review artifact. Configuration defaults
off; enabling requires isolated identity/postgres, SANDBOX, trusted direct HTTPS
and both matching physical bindings. Missing dependencies fail closed.

UI adds Staff CSKH separately from the IAM directory. Employment/unit/security
sources remain explicitly unavailable. List and detail reads append immutable
audit in the same transaction; no private DTO is emitted if audit or final
authorization fails. Acceptance uses a fresh owned PG18/SMTP/TLS/browser fixture.
Never bind/provision/seed the user's existing preview to manufacture Staff data.

This amendment changes only the approved bounded Staff read capability; dedicated
Staff login/onboarding/business authority and all IAM target mutation exclusions
remain unchanged. Full ADM-12/15/23 or Spec027 acceptance is not implied.

Owner continuation2026-11-26: retained original D4B and explicitly paused list
audit after discovering V3's target_id FK permits account UUIDs, not a Realm.
[D4B-1](../../implementation/admin-staff-directory-audit-binding.delta.md) was not
chosen. Therefore list remains503/fail-closed with no projection or audit write;
only detail lookup may be delivered. No FK/migration/audit mapping workaround is
authorized. UI may use the already approved detail GET with a supplied Staff ID.

Owner continuation2026-11-26: explicitly requested a separate Docker Staff test
environment for manual verification. A NEW owned cluster/project may reuse the
existing schema-owner Staff LOCAL binding and isolated offline Staff provisioner,
alongside pending Root, with genuine invitation delivery and manual password
setup. This does not authorize converting the existing IAM preview, creating real
Staff/business grants, changing D4B/list audit or Production rollout. See
[Staff Docker runbook](../../runbooks/local-staff-docker.md).
