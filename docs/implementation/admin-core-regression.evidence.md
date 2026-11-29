# Admin 6–9 — combined core regression

2026-11-27. **PASSED_SELECTED_CORE_REGRESSION / MANUAL_UAT_PENDING**.
Owner requested continuation after approved D9 and priority delivery of core
menus6–9. This task consolidates verification of existing accepted components;
it does not introduce a new business contract, authority or runtime capability.

[Runner](../../scripts/dev/verify-admin-core.ps1),
[runbook](../runbooks/verify-admin-core.md),
[core flow](../runbooks/admin-core-menus-6-9.md).

Planned gates: six accepted-contract validators, source/report inventory,
frontend lint/build/decoder/UI units, architecture and existing backend units,
19 registered PG/native methods in the existing IdentityGrantApplicationTests
lifecycle, owned Docker Staff/IAM/D7 and D8 configuration verifiers, source and
existing-preview preservation, owned cleanup. No new test suite alias or changes
to CI report acceptance. Staff list/audit stays paused; missing categories,
MFA/session inventory, config mutation, jobs/webhooks and enterprise exports
remain separate requirements. Manual UAT and full portal/spec acceptance stay open.

## Changes

- One explicit `-OwnedLocalCheck` command runs sequential gates with finite
  safe progress/status and private artifacts under a fresh UUID directory.
- Exact selected PG method names and all-green JUnit/safe browser receipts are
  checked before success. Failures/skip/stale or missing report cannot count as
  success. Source hash and existing preview ID/image/status/startedAt checked.
- Staff Docker verifier accepts a separate core-check image override and emits
  a cleanup receipt after verifying owned containers/volumes absent. Existing
  Staff mode retains its original argument/image behavior. No preview tag is
  rebuilt, no existing instance pointer read, no credential/grant changed there.
- The Docker image is test-classpath tooling, not a Production backend artifact.
  D9 Merchant native flows remain distinct from IAM Docker sources; no fake
  Notification feed is enabled on an IAM Root.

## Final result

Command executed from repository root:

```powershell
.\scripts\dev\verify-admin-core.ps1 -OwnedLocalCheck
```

Final execution: `core-check-2d3f984b-b013-4c20-ba79-083ed3c549c9`.
All **15 gates PASS in one invocation**, no automatic retries or accepted skips:

| Gate | Observed result |
|---|---|
| Six accepted-contract validators | PASS; Identity, Staff/list-pause, own security, D7, D8, D9 |
| CI source/report inventory |22 PASS; three existing Task C suites retained |
| Frontend lint/typecheck/normal build | PASS; Customer-mode build passed in the UI gate |
| Frontend units |39 PASS |
| Intercepted UI units |69 PASS; kept separate from native evidence |
| Backend/architecture/HTTP/PG/native |150 PASS, zero failure/error/skip;21 selected classes, exact19 PG methods |
| Native PG/SMTP/direct HTTPS/Edge | Five safe browser groups, each1 PASS and zero non-pass; no API interception |
| Dedicated Docker image build | PASS; separate core/configuration tags, user preview tags untouched |
| Docker Staff/IAM/D7/core-account | PASS, project `argopost-staff-check-d091c6d21161` |
| Docker D8 configuration | PASS, project `argopost-configuration-check-732615795aaf` |
| Final preservation/cleanup | Source and preview snapshots equal; owned PG and both Docker projects/volumes absent |

Native groups were genuine IAM lifecycle, genuine Staff lookup and Merchant
Reviewer/Reject/Approve flows. D9 Notifications participates in Reviewer→exact
application→work/audit/source→Profile/logout. Docker Staff uses real invitations,
activation, ordinary IAM provision→delivery→own audit, own security/profile and
logout; D8 uses a separate dedicated Technical Admin and checks IAM/entry-only/
Staff denials, startup flags/health/profile/logout. Roles remain independent.
No IAM Root was granted Merchant or Technical capability for these checks.

The final safe result reports **1,040 source/test/config/contract files unchanged**
between start/end. Source fingerprints and copied JUnit reports are in the same
ignored execution directory.42 historical migration contents match HEAD after
CRLF/LF-only normalization; canonical Admin DOCX checksum unchanged. Six contract
validators separately keep their accepted schema/policy checks. No Flyway repair,
DDL/index/DB ACL change or schema grant was introduced by this increment.

The bounded privacy check covered54 selected diagnostics/safe JSON/JUnit files
and the1,040 source files against19 actual final-fixture secret values, finding
none. This is not an exhaustive privacy certification. Private credentials,
mail/certs and raw diagnostics stay under ignored fixture directories.

Artifacts relative to repository:

- `.demo/menu6-review/core-check-2d3f984b-b013-4c20-ba79-083ed3c549c9/safe-result.json`
- `source-fingerprints.json`, `junit/`, `*-safe-browser-results.json`
- `safe-preservation-and-privacy.json` in the same directory
- Docker projects' `safe-result.json` and `safe-cleanup.json` beneath their own
  `.demo/menu6-review/<project>/` directories

Final source/preview checks passed. Existing user preview container IDs, images,
status and startedAt were not changed; no restart/rebuild, password/grant/invitation
operation or database action was performed on them. Fixture cleanup inspected
only its owned execution/project labels. Test images/build cache may remain.
No commit, push, merge, deployment, provider/S3 action or full repository CI run.

## Corrections verified before the final passing run

- PATH discovery initially returned multiple Node executables; runner now selects
  the first explicit executable. That attempt stopped before creating fixtures.
- The first full test checkpoint passed all150 backend tests but checked cleanup
  before Ryuk finished. The runner now observes only the same execution labels
  for up to30 seconds, with no fallback deletion, and rejects stale/wrong-class
  JUnit reports. The final cleanup gate passed.
- One combined UI attempt had68 passed and one D9 static-response teardown error.
  The fixture now waits for network-idle before teardown, retaining assertions
  and retries=0. Focused6/6 D9 and final69/69 combined UI passed.
- The Docker D8 verifier overlapped standalone API assertions with pending browser
  reads, producing expected fail-fast503 from existing admission contention. It
  now waits for browser network-idle after login and before hard profile navigation.
  Safe context/status metadata and private diagnostics distinguish this from a
  source failure. No backend lock/admission rule or permission changed. Focused D8
  Docker and the final whole-command D8 gate passed.

These earlier partial runs remain recorded as failed coordinator attempts;
only the final execution above is the all-green whole-command evidence.

## Remaining acceptance

This closes selected core regression and the one-command verifier only. It does
not close manual real-target UAT, full Spec027/028/ADM-12/13/16/17 acceptance or
Production readiness. Missing-source features in the core runbook stay open,
Staff list/audit stays paused, and D8/D9 remain default-off on user previews.
