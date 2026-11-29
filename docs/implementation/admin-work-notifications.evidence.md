# D9 — Approved implementation and Local/Test evidence

2026-11-27. **IMPLEMENTED_SOURCE_TEST_D9** on branch
`feature/admin-personnel-security`, uncommitted working tree above base
`d5a0c240841bdb35d9ef6064cddba696a5b2fa62`.
Owner explicitly approved D9A–D9C. [ADR-0025](../architecture/decisions/ADR-0025-current-assignee-admin-notifications.md),
[accepted wire](../../contracts/openapi/admin-work-notifications.yaml),
[approved packet](admin-work-notifications.local-test.proposed.md) and
[runbook](../runbooks/local-admin-work-notifications.md) define the boundary.

## Result

Merchant-owned current assignment/event facts are projected through public ports
into Notifications. GET `/api/v1/admin/notifications` applies current dedicated
Identity + same-policy review/task/read authority, recipient/referenced-subject
eligibility, canonical current revision, exact event binding, closed time/query
and filter-before-page rules. A bounded failure does not return a partial page.
The UI at `/admin/account?tab=notifications` opens the exact application and
retains independent current source/audit authority checks. Separate policies
cannot be combined to mount the reader. Errors and context changes clear rows.

No DML, idle extension, notification read audit, schema/ACL/grant/provider,
Customer email recipient change or durable inbox was added. Existing Staff-list
audit pause remains. Default-off startup gate rejects opt-in outside physically
bound Local/Test/SANDBOX/direct TLS. Missing notification categories, historical
inbox, read tracking, preferences and delivery claims stay unimplemented.

## Executed gates

- `node contracts/admin-work-notifications-review/validate.mjs`: **110 checks
  PASS**, 15 mutation controls, eight schemas, nine links; accepted wire/policy
  equals the approved proposal except lifecycle metadata. Prior Identity/D7/D8
  accepted contract hashes remain exact. These are contract controls, not runtime
  acceptance by themselves.
- Pinned Maven offline/cache, `-Ptestcontainers-postgres`, selecting
  `IdentityGrantApplicationTests#adminNotifications*+merchantV42RealHttpsReviewerFlow,CurrentAdminWorkNotificationsTests,AdminWorkNotificationsHttpTests,AdminWorkFeedBindingTests,ArchitectureTests`:
  **31 distinct selected cases PASS** across the final checkpoint and focused
  retest. This includes 11 architecture, 14 D9 application/config/HTTP tests,
  five real PostgreSQL cases and one genuine HTTPS/Edge fixture. The checkpoint
  had 30 PASS and one fixture failure (canonical expiry mismatch); the corrected
  fixture-only focused retest passed at 20:06:12 +07:00. Runtime source stayed
  unchanged between those runs. This is not one 31-case all-green invocation.
- PostgreSQL **18.6** pinned image and existing three-suite lifecycle: canonical
  event ID, replay/reassignment, foreign-reviewer empty, IAM denial, flag-off,
  revoked/expired policy scope, concurrent source replacement →409, real
  NEEDS_INFORMATION→resubmit excludes old revision, source statement timeout→503
  and recovery, injected projection deadline failure without partial results,
  and post-batch policy revocation→409. Read-state snapshots assert no
  audit/event/receipt/session DML.
  EXPLAIN ran on the small synthetic candidate-join fixture; no production-scale
  performance or latency claim is made. Canonical 42 migration contents unchanged.
- Real owned PostgreSQL/SMTP/direct HTTPS/Edge: dedicated invitation/activation,
  login → Notifications → exact assigned application → My Queue → BEGIN/checklist/
  READY_FOR_DECISION → scoped audit → exact source/Back → Profile/logout; existing
  foreign-resource/anonymous/mobile/storage/TLS checks retained. **Safe browser
  reporter: one passed, zero failed**, no API interception in this native test.
- `npm.cmd test -- work-notifications.spec.ts platform-configuration.spec.ts`:
  **six discovered unit tests PASS** (D9 decoder and D8 transport/decoder).
- `npm.cmd run test:customer-ui -- work-notifications.spec.ts platform-configuration.spec.ts admin-dashboard.spec.ts`:
  **40 PASS**, including six D9 cases. These are explicitly intercepted UI units,
  separate from the genuine native evidence above. Covered headers/link binding,
  malformed/401/403/409/503 row clearing, IAM-only no source call, same-policy
  requirement, late response/unmount, keyboard and 390px layout.
- `npm.cmd run lint`, `npm.cmd run build`: **PASS**. Customer-mode build also
  passed through the UI runner; it retains the existing chunk-size warning.
- `python -m unittest discover -s scripts/ci -p test_verify_reports.py -k inventory`:
  **22 PASS**. D9's 14 unit methods and five PG wrappers are registered; existing
  three Task C suites retained, IdentityGrant inventory now 478 exact methods.

Supplemental source checks bind the same session/authVersion/environment across
admissions, including a real same-account/different-session rejection. Signed
Customer/Staff audiences are rejected by the SYSTEM guard before the source.

The first timeout assertion expected a raw SQL exception; existing Identity
correctly normalized it to SERVICE_UNAVAILABLE. The corrected final test asserts
that finite code and successful recovery. Initial TypeScript glue error was also
fixed before the final successful builds. The added post-batch revocation
fixture initially passed a new expiry to the operator function, which correctly
rejected it. The focused retest uses the canonical stored expiry; both assignment
change and final scope revocation assertions passed. No unresolved failing
selected gate remains.
Full repository CI, merge-SHA regression and full Spec acceptance were not run.

## Provenance and preservation

Final runtime checkpoint directory:
`.demo/menu6-review/pg-d9-complete-20b37214-b093-4811-9155-aa8ea3179aba`;
browser directory `admin-browser-0ad4f0a7-1a38-481f-8ced-3740d41551f0`.
Focused fixture-only retest directory:
`.demo/menu6-review/pg-d9-revoke-final-7fa24fe9-57a1-4330-ad01-b47c1c0e9307`.
Safe gate logs and selected-source hashes are recorded under
`.demo/menu6-review/d9-complete-backend.log`, `d9-revoke-final.log`,
`d9-final-checkpoint.json`, `d9-final-ui.log`,
`d9-source-fingerprints.json`, `d9-inventory.log`, `d9-privacy-check.json`.
Private fixture credentials/certificates and raw browser diagnostics remain in
ignored fixture directories. The bounded scan covered 27 diagnostic files and 30 selected source/test files
against eight actual fixture secret values, without finding one. It does not substitute
for a general privacy certification.

At the 15:xx checkpoint, Docker inspection found no Task C labeled containers
or volumes and both user previews were healthy. At the resumed 19:xx check, Docker
Engine was stopped. Docker Desktop was opened for isolated tests; existing preview
containers remained stopped and were not restarted. The failed Engine-off test
attempt is retained separately from passing runtime evidence. No image rebuild/restart, real grant, password reset, invitation
consumption, S3 mutation, commit, push, merge or deployment was performed on them.
Final Docker inspection after the retest again found no Task C labeled
containers or volumes. Both previews remained stopped, without restart/rebuild.
D9 is not enabled on those previews. ADM-17/Spec027/Spec028 breadth and full
portal acceptance remain open; this closes only approved component D9.
