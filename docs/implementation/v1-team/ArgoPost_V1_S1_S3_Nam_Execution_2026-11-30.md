# Nam V1-A — S1–S3 execution evidence — 30/11/2026

## Verdict and baseline

**S1_ACCEPTANCE_BLOCKED; S2/S3 BLOCKED_CONTRACT.** Existing S1 implementation
has current integrated SOURCE/TEST evidence. Consumer verification, handback and
signoff remain missing. No Nam-owned production defect requiring a patch was
demonstrated in this scoped verification.

Acceptance source and actual develop:
`a9184adf1ecd367ebdf98687aa335ed1b2dde975`. Root remains clean on `develop`;
this separate documentation branch publishes evidence without changing runtime.
Its publication commit is not a new CI-tested acceptance SHA.

The Owner requests S1–S3. The supplied
`ArgoPost_S1_2026-11-30_Nam_V1-A_Full_Execution.md` defines S1 and explicitly
excludes Sorting/Manifest/Transfer/Hub from S1. Nam's additional S2/S3 duties
follow [Member 01](ArgoPost_V1_Member_01_Owner_Customer_Commercial.md): canonical
Orders input and Customer tracking consumption. Hoàng retains Operations source
and actor execution. No ownership is reassigned. Current L2 still requires
affected-owner agreement, one writer and a different reviewer for shared changes;
the Solo amendment is PROPOSED/NOT_EFFECTIVE. No shared lock is claimed/released.

## Exact-source test evidence

All four checks on `a9184ad` are completed SUCCESS:

| Check | Evidence |
|---|---|
| Architecture | [job 141461526982](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46299695695/job/141461526982) |
| Backend default / H2 | [job 141461526690](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46299695695/job/141461526690) |
| PostgreSQL 18 | [job 141461526981](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46299695695/job/141461526981): 1449 discovered, 1444 PASS, zero failure/error, five allowed skips |
| Portable Compose PG18 HTTPS | [job 141461526435](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46299695655/job/141461526435) |

Only sanitized `backend-postgres-1` evidence was downloaded. The
[evidence manifest](ArgoPost_V1_S1_S3_Nam_Evidence_2026-11-30.json) records exact
test names/results and artifact digests. Current actual catalog tests, rather than
historical file hashes, support G2. Existing CI commands, with workflow preparation:

```bash
bash scripts/ci/run-backend.sh architecture
bash scripts/ci/run-backend.sh h2
bash scripts/ci/run-backend.sh postgres
python3 scripts/dev/verify-compose.py --project "$COMPOSE_PROJECT_NAME"
```

The Compose workflow verifies both cold start and persisted restart. See unchanged
[backend workflow](../../../.github/workflows/backend-verification.yml) and
[Compose workflow](../../../.github/workflows/portable-baseline.yml).
These are reused CI executions, not new local runtime runs in this continuation.
If a new gap requires a focused reproduction, the existing command is:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\ci\run-cskh-focused.ps1 -Tests 'IdentityGrantApplicationTests#customerEntryBrowserUsesActualHttpsPostgresAndSmtp+nwsRealHttpsBrowserAndPostgres+biaRealHttpsCustomerApplicationToBusinessStation+biaBusinessIntakeUsesCanonicalTimestampOwnershipAndAtomicPipeline' -Offline
```

This focused command was NOT rerun: exact-source current CI already passes these
cases. Another producer run cannot supply consumer ACK or approved S2/S3 contracts.

## S1 — all Nam Task IDs

`ALREADY_VERIFIED` means producer SOURCE/TEST status, not Slice DONE. All rows
bind to `a9184ad` and the PG18 run above.

| Task | Actual reuse/verification | Status | Missing acceptance |
|---|---|---|---|
| A-S1-01 | Customer Entry browser: real public registration/mail verification/login and persisted Booking/labels; separate Personal Station browser: two Parcels, OPS acceptance, Customer reload. | ALREADY_VERIFIED | Current Hoàng consumer confirmation |
| A-S1-02 | BIA browser: Applicant, independent reviewer/decider, explicit test-only operator Shipping setup, Business Booking and Station read-back. Activation does not auto-grant Shipping. | ALREADY_VERIFIED | Genuine current B2A and signoff |
| A-S1-03 | Quote TTL/exact fee/route, immutable Booking, Business two-Parcel/UNPAID/private labels, replay/concurrency tests. | ALREADY_VERIFIED | Joint-case refs and consumer ACK |
| A-S1-04 | Existing approved `CarrierCargo`/`carrierLookup`/`carrierAtStation`, BIA-V1/V2 HTTP interface, current scoped intake/denial tests. | SOURCE_TEST_PASS / ACK_PENDING | Consumer SHA/runs/ACK and lock disposition before any future shared edit |
| A-S1-05 | Actual PG18 owners/catalog, cold start, forward upgrade, runtime denial, guard ACL and atomic rollback tests. | ALREADY_VERIFIED | Consumer environment catalog not yet verified; no producer DB patch required |
| A-S1-06 | Personal/Business HTTPS cases consume persisted Station transitions; Business canonical test retains the complete booked snapshot. | SOURCE_TEST_PASS / WAITING_FOR_HANDOFF | `B2A-S1-ACCEPTED-EVENT` with real event/custody/receipt refs and Hoàng verification |

Source-confirmed UI: `/register`, `/verify-email`, `/login`, `/personal/create`,
`/personal/shipments/:id`; Business components `BusinessPreparations`,
`PilotBookingPanel`, `BusinessShipments`; `/admin/login`, `/ops/activate`,
`/ops/login`, `/ops/station`.

**V1-S1-P producer proof:** `customerEntryBrowserUsesActualHttpsPostgresAndSmtp`
exercises public registration/verification. The separate
`nwsRealHttpsBrowserAndPostgres` uses a verified Customer fixture, books two Parcels,
accepts through a distinct OPS context, then reloads Customer tracking. These are
separate tests, not one joint run beginning with registration. Customer Entry's
`verifyDownloadedLabels` opens five real downloaded PDFs with PDFBox, asserts two
pages, decodes CODE_128, and compares the exact persisted two-Parcel set, UNPAID
and simulation marking. Personal Station asserts two custody rows and UNPAID.

**V1-S1-B producer proof:** `biaRealHttpsCustomerApplicationToBusinessStation`
exercises real admission, explicit setup, two-Parcel Booking, OPS and Business
AT_STATION. `biaBusinessIntakeUsesCanonicalTimestampOwnershipAndAtomicPipeline`
compares the complete persisted Booking snapshot before/after acceptance, two
custody rows, one acceptance event and two Parcel events, preserving UNPAID.
Historical PDF/Barcode/security proof remains in the
[S1 execution report](../v1-dual-audience-source-test-execution.md).

Sanitized current artifacts do not export Shipment/Parcel/event/receipt IDs.
Exact persisted mapping is asserted inside owned tests. No new live bookings or
invented IDs are supplied here. Hoàng must return genuine consumer-run refs by the
approved safe channel. Automatic separate test actors do not constitute his ACK.

### G2 — actual database evidence

- `PostgresTestcontainersTests.schemasAndObjectsBelongToOwner` queries actual
  schema/table owners, including `merchant.application_review_comment`.
- `coldStartAppliesV1AndV2` applies the actual current migration set to owned fresh
  PG18. `runtimeCannotDdlAssumeOwnerOrReadHistory` verifies denied runtime powers.
- `IdentityMigrationTests.nwsForwardUpgradePreservesV43RowsChecksumsAndPrivateGuardBoundary`
  upgrades populated V43, preserves prior rows/checksums, checks actual `pg_proc`
  OID/owner/ACL/invoker semantics of Orders tracking and Dispatch custody guards,
  and denies runtime mutation. Guards remain invoker with NOLOGIN owner and no
  PUBLIC EXECUTE. This is catalog evidence, not merely source-hash comparison.
- Current Station tests cover wrong actor/site, incomplete/stale scans, replay,
  two-staff race with one acceptance and late custody/audit/receipt/tracking
  faults rolling back atomically. Business chronology/owner/UNPAID tests PASS.
- V48/V49 hashes match the accepted baseline. No migration, guard, permission or
  production behavior was edited. These tests prove the owned test catalog,
  not Hoàng's environment. Exact selected tests are in the manifest.

## S2/S3 — independent work and hard dependencies

| Task | Actual result | Status / missing input |
|---|---|---|
| A-S2-01 | Approved V2 Orders port already published on develop: exact booked Parcel set, owner/Org/facility, route/input/quote/time and scoped handling facts. No duplicate port/engine. | SOURCE_TEST_PASS / ACK_PENDING: Hoàng confirms consumer compatibility/needs; extensions require L2 |
| A-S2-02 | Inspected Customer tracking and Dispatch public API; no approved Inventory/Sorting/Manifest event reader on canonical develop. | BLOCKED_CONTRACT: approved `B2A-S2/S3-EVENTS` version/reader and genuine events |
| A-S3-01 | Verified Spec013 and public boundaries; site/link configuration is not evidence of physical Transfer/Hub arrival. | BLOCKED_CONTRACT: scoped reader, event identity/order/version contract and real producer source/evidence |
| A-S3-02 | Current fee/route/time/UNPAID regressions and unchanged Business snapshot through genuine Station acceptance PASS. | PARTIAL: Hub movement and a new route-policy revision are not exercised; approved lifecycle/policy fixture needed |

[Spec012](../../../specs/012-sorting-hub-manifests/spec.md) and
[Spec013](../../../specs/013-linehaul-trip-hub-transfer/spec.md) remain
`CANONICAL_TARGET / NOT_STARTED / BLOCKED_FOR_IMPLEMENTATION`, with D-V3-05,
DEC-14 and permission decisions outstanding. The
[SPM-V1 proposal](../spec012-station-preparation-contract.proposed.md) is
PROPOSED/BLOCKED_CONTRACT. Current Dispatch public ports: `AdminNetworkFacts`,
`CarrierNetworkReads`, `OperationalStationIntake`, `StationIntake`. None is an
approved Manifest/Transfer event contract; `CarrierNetworkReads` explicitly does
not imply transport lifecycle. No matching published S2/S3 branch appeared in the
scoped check; this does not describe Hoàng's unpublished work.

The [Definition of Ready](../../codex/definition-of-ready.md) blocks business code
based on unapproved assumptions. No fake network event, inventory mirror, private
Dispatch read, guessed DTO/API/permission or new tariff policy was added. Nam does
not implement or perform Hoàng's Operations role to manufacture acceptance.

## G0–G7

| Gate | S1 | S2 | S3 |
|---|---|---|---|
| G0 authority/reuse | PASS: existing approved S1 source/test scope | BLOCKED: new SPM contract; existing Orders input reused | BLOCKED: Transfer/Hub contract |
| G1 backend | SOURCE_TEST_PASS | Orders input component PASS; Network missing | Booking component PASS; Transfer chain missing |
| G2 PG18 | SOURCE_TEST_PASS: actual catalog/upgrade/guards | Existing S1 custody only; S2 persistence unverified | Existing Booking only; Transfer integrity unverified |
| G3 actor UI | SOURCE_TEST_PASS: automated P/B/Admin/OPS | Inventory/Sort/Manifest acceptance missing | Transfer/Receiving/Customer acceptance missing |
| G4 wiring | SOURCE_TEST_PASS: HTTPS→PG18→read-back | Real S2 event wiring missing | Real Transfer/Hub event wiring missing |
| G5 cross-role | BLOCKED: Hoàng ACK + B2A | BLOCKED: contract, ACK, real event runs | BLOCKED: contract, ACK, real event runs |
| G6 Slice E2E | Automated source/test PASS; current joint P/B refs and Hoàng verification pending | BLOCKED: genuine sort/seal E2E absent | BLOCKED: genuine Transfer/Hub E2E absent |
| G7 signoff | BLOCKED: legitimate signoffs absent | BLOCKED | BLOCKED |

G7 retains the assignment's three-Co-Owner signoff. This report does not sign for
Hoàng/Triết or claim Slice PASS / T1_ALL_TASKS_ACCEPTED.

## Integration and continuation

- PR54 MERGED: tested HEAD `0f3d9c773b61318258c8ba50d9e4da00dc88143a`, actual
  merge `a9184ad`; post-merge checks above all PASS.
- PR55 OPEN/DIRTY at `b6c9d086a71847d5e39e44051a3619e415f15c8c`: historical four
  checks PASS, independent review absent. Not imported/merged. Not a blanket S1
  blocker on the currently passing canonical revision.
- PR57 remains draft `197a88196351eec2948a042ec350d5c612ade80b`. Independent PR58
  `841ff62222f8e35b8ce1276fc066510829694da1` has required PG18 FAIL: BIA ASSIGNMENT
  expected 200/actual 503. It is not this acceptance baseline. Its cause remains
  unproven; current develop PASS does not establish regression resolved.
- The [handoff annex](ArgoPost_V1_T1_Nam_P0_Handoffs_2026-11-29.md) provides current
  A2B evidence and the exact S2/S3 input request. No Hoàng/Triết reply was present
  in the scoped thread check. The published packet `5cefd1697e7f9ddd9aa180acb801b133a4ac70e6`
  was delivered directly to `@HiHonnn` in
  [comment 7269326458](https://github.com/phamquoainam/logistics-capstone-project/pull/54#issuecomment-7269326458).
  Delivery is confirmed; consumer ACK/B2A remains pending. No duplicate ping or
  repeated status polling was used.
- Next: Hoàng returns current consumer SHA/runs/ACK and genuine S1 handback, or
  REQUEST_CHANGES for a Nam-owned gap. Nam verifies Customer/Business read-back
  against that evidence. In parallel Hoàng supplies approved Spec012/013 event
  contracts and source-lock disposition for bounded Customer tracking work.

Today's requested full S1–S3 acceptance is BLOCKED on these named dependencies.
The existing calendar is not silently rewritten. No other executable Nam-owned
runtime gap was established in this scoped pass. Resume on real contract/evidence
or REQUEST_CHANGES; do not poll or rerun unchanged suites to simulate progress.

Publication validation: all 29 selected cases matched sanitized PASS results;
five canonical Git-blob fingerprints verified, four documentation-only paths,
264 existing/new relative links resolved, prior evidence text preserved and
`git diff --check` PASS. An initial raw working-tree fingerprint check rejected
one Windows line-ending difference; validation was corrected to compare exact
canonical Git bytes against both pinned commits. No source file was changed.
No new lint/typecheck/build/migration/runtime run applies to this docs-only diff.
