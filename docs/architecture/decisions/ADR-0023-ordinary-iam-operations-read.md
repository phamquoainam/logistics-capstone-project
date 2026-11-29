# ADR0023 — Ordinary IAM operations reads

Status: ACCEPTED FOR BOUNDED SOURCE/TEST IMPLEMENTATION, Owner2026-11-27.
Owner explicitly replied “tôi duyệt” to the D7A–D7C approval request for
[the exact packet](../../implementation/admin-iam-operations-read.local-test.proposed.md).

Add only the two reviewed GETs: latest ordinary IAM invitation transport metadata
and the current actor's own four administration events on one currently manageable
ordinary account. Reuse exact current SYSTEM IAM admission/transaction, exclude
self/Root/registered dedicated Admin/Staff/Customer/mixed or foreign target.
Immutable read audit targets the actual account under existing V3 FK; atomic
final admission/binding checks. No secret/contact/reason/correlation fields.

Default-off `identity.iam-operations-read.enabled`; physically bound isolated
Admin LOCAL/TEST, identity/postgres/SANDBOX/direct TLS/NONE forwarded. Docker test
preview may explicitly opt in. No schema/ACL/grant/provider or sender-policy
change. No claim/purge/decrypt/retry on read or idle-session extension.

UI links menus6–7–8–9 without granting global Technical/Merchant audit/task rights.
Staff list audit remains paused. This approval does not accept full menus/specs,
authorize Production rollout, real grants, commit/push or reset user accounts.
