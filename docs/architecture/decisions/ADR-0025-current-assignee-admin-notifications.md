# ADR-0025 — Current-assignee Admin assignment notifications

Status: **ACCEPTED_FOR_SOURCE_TEST_D9** — Owner explicitly approved D9A–D9C on
2026-11-27. Not Production enablement or full ADM-17/Spec028 acceptance.

The approved [packet](../../implementation/admin-work-notifications.local-test.proposed.md)
and [contract](../../../contracts/openapi/admin-work-notifications.yaml) govern one
GET projection from current Merchant assignment and its immutable ASSIGN_REVIEWER
event. Notifications owns the closed response; Workflow composes public ports;
Merchant owns SQL and eligibility. Notifications has no Merchant compile dependency.

Current SYSTEM Admin requires entry + Merchant read and all three task.read,
application.read, application.review on one current POLICY assignment. Recipient
is the persisted current reviewer. Existing Identity read and referenced-subject
batch admissions are reused: read-only repeatable-read snapshots alternate with
READ_COMMITTED referenced-subject checks (not read-only transactions). No DML or
idle extension occurs in this GET. Compare authority and source versions before
publication. Bound scanning to 50/batch, 5,000 candidates, 10-second projection
deadline and 3-second source statements; failure returns no partial page.

Default-off notifications.admin-work-feed.enabled requires physically bound
LOCAL/TEST, SANDBOX, identity/customer/postgres, direct TLS, forwarded NONE and
existing Merchant governance composition. No new role, permission, migration,
provider, persistent inbox, unread/read tracking, history, delivery claim, read
audit, preferences or automatic polling. Staff-list audit stays paused.

Reassignment replaces the current event, command replay preserves it, and old
revision assignments disappear after resubmission. READ and audit links retain
their own current authority checks. Existing user preview databases/grants are
preserved; tests use isolated owned fixtures. Evidence and traceability must be
updated only after actual passing execution.
