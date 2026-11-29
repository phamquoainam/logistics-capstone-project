# ADR 0022 Own SYSTEM session security history

Status: ACCEPTED FOR SOURCE/TEST IMPLEMENTATION, Owner2026-11-26.
Authority: Owner directed “tiếp tục thực hiện” after the D5A–D5C review request
and clarification that this remains menu6/ADM-15. This admits the exact
[D5 packet](../../implementation/admin-security-events-local-test.proposed.md),
not broad audit/incident authority or all-menu acceptance.

Reuse exact current SYSTEM IAM administration admission and the existing same-
datasource transaction. Read only canonical session audit with actor=target=
current actor, source IDENTITY_APPLICATION and four approved event types.
GET `/api/v1/admin/security-events` has bounded UTC filters and subject/Realm/
query-bound keyset pagination. DTO contains only event ID, type, timestamp and
explicit coverage; original audit reason, contact, session/token data are absent.

One `SECURITY_SELF_EVENTS_READ` audit targets the actor account, fitting V3 FK,
and commits with final current-authority/binding validation. No mutation to
accounts, sessions, grants, receipts or historical audit; no DDL/ACL/index change.
Runtime flag defaults false, only physically bound isolated Admin LOCAL/TEST
with direct TLS and SANDBOX. Staff binding is not a dependency for own SYSTEM data.

UI adds “Sự kiện của tôi” inside existing menu6/ADM-15. Incident, anomaly, privilege
review, MFA and retention workflows remain unavailable without their contracts.
D4 Staff list/audit remains paused; rejected D4B-1 is not used. No Production
deployment, real grants, full Spec027 or full ADM-15 acceptance is authorized.
