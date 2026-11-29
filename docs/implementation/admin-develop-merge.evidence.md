# Admin menus 6–9 integration with develop — 2026-11-29

Status: **CONFLICTS_RESOLVED / APPROVAL_NATIVE_GATE_OPEN**.

Owner requested checking both branches locally and resolving their conflicts.
Inputs: feature `921ef46cd36db8f9136b4c7fca2dd6d8166f6fe5` and
`origin/develop` `bb007e76cd3e846f17da937aacf6fef03097ac0f` (13 incoming commits).
The feature worktree was clean. Backup branch:
`backup/admin-personnel-security-before-develop-921ef46`.
This integrates develop into the feature locally; it does not merge the PR into
develop, push, deploy, enable AWS/S3, or accept the full specifications.

## Resolution

All 15 Git conflicts were resolved by combining the two implementations:

- Identity retains the new Carrier/Merchant route matchers and the approved
  IAM/configuration/notification surfaces, with existing deny-by-default guards.
- Admin shell/session retain IAM access, current profile, independent technical
  sources, Carrier directory and Merchant review features. Both portal invitation
  capture paths remain. Duplicate primary Merchant headings stay corrected.
- Organization URLs retain the new `view=lifecycle`/`owner-transfer` selectors
  plus exact audit target navigation, query validation and pending command binding.
  The existing deep-link UI test now exercises both directory and lifecycle views.
- Native fixtures retain both sets of endpoints, configuration and test methods.
  CI inventory explicitly preserves all 494 IdentityGrantApplicationTests methods,
  in source order, and both sets of required suites. Combined synthetic report
  totals are H2 837 passed/17 skipped and PostgreSQL 1444 passed/5 skipped; these
  are report-validator expectations, not a claim that full PostgreSQL CI ran.
- Docker ignore entries and traceability records from both branches are retained.
  Historical migrations match develop unchanged; no permission/schema amendment.

Two test-environment corrections were necessary: drain intercepted asset handlers
before disposing the IAM UI context, and use installed Edge for the Operations
native journey on Windows (Linux retains the existing browser). TLS preflight,
hostname checks, certificate pinning, API assertions and retry limits are unchanged.

## Verification

Private artifacts are ignored under
`.demo/menu6-review/merge-develop-20261129-921ef46/`.

| Check | Observed result |
|---|---|
| TypeScript, full frontend lint, normal build and Customer build | PASS |
| Frontend unit suite | 311 passed |
| Selected Admin/IAM/Operations intercepted UI suite | Final run 79 passed, retries=0 |
| Six approved contract validators | PASS; structural/wire checks, not runtime acceptance |
| Default backend `mvnw test` | 854 discovered, 837 passed, 17 opt-in database/foundation cases skipped; zero failures/errors |
| CI report guard suite | Final run 148 passed; source inventory subset 33 passed |
| Selected PostgreSQL/native batch | 35 executed, 33 passed, 2 failures, zero errors/skips |
| Operations native rerun with Edge | 1 passed, zero failures/errors/skips |
| Git integrity | No unresolved index entries or conflict markers; diff checks pass |
| Preservation | No migration changes relative to develop; no tracked private artifacts or high-confidence AWS/private-key patterns in changed files |

Selected PostgreSQL invocation uses the existing `testcontainers-postgres` profile
and IdentityGrantApplicationTests lifecycle. Exact method selection and the initial
JUnit report are saved in `selected-postgres-methods.json` and
`postgres-junit.private.xml`. Initial execution
`996f64e6-c1f4-44b2-8c3f-fe0c3c139b43`: core IAM, Staff, own security, D7/D8/D9,
Merchant reviewer/rejection/approval and new Merchant/Carrier/Business cases pass
except the two methods below. This is not a single all-green 35-method batch.

1. `nwsRealHttpsBrowserAndPostgres` initially failed because Chromium was absent.
   After the Windows Edge correction, fresh execution
   `9fd692b4-2520-4255-93e0-64f8acd1cf05` passed this method with genuine
   PostgreSQL/SMTP/HTTPS/Operations UI and unchanged assertions.
2. `biaRealHttpsCustomerApplicationToBusinessStation` remains failed:
   `BIA_SAFE_STAGE_APPROVAL`, HTTP503 on the approval request; step-up returned200.
   Therefore this integration does **not** establish Business cross-portal E2E or
   readiness to merge/release the PR.

## Develop comparison and remaining gate

A detached develop checkout was created under ignored
`.demo/merge-develop-baseline`. Its first comparison could not launch Chromium.
Only its Windows browser adapter was then aligned with Edge; business source and
assertions stayed at develop. Fresh comparison execution
`e9419c4e-9f10-45b6-9621-b480782a3cee` also failed at `APPROVAL`, before the decision
control became available, with HTTP503 on application detail, governance context
and revisions. The merged run reaches further and fails at the approval POST.
These are **different failure points**; this comparison does not prove an identical
root cause or absence of an integration regression.

Next gate: Merchant/Identity owner investigates this native admission/approval
failure using the bounded safe stage, HTTP facts and SQLSTATE-only fixture data.
Do not weaken authority, retry mutations with new operation keys, change released
migrations, or suppress this test to obtain a green result. Merchant feature
expansion and real AWS/S3 work remain outside this conflict-resolution task.

Initial failures remain in private artifacts: sandbox denied a hard-link fixture,
old merged inventory totals failed assertions, and one intercepted asset response
was disposed during UI teardown. Final corrected report/UI runs passed. No real
credentials or raw diagnostics are committed. Owned test containers/volumes were
absent after execution; existing preview containers remained stopped with their
volumes retained. Docker Desktop was started for isolated tests.
