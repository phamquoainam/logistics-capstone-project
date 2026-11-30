# ArgoPost V1.6 — Nam T1 evidence matrix / reuse audit

> Current follow-up: [approved execution checkpoint](ArgoPost_V1_T1_Nam_Approved_Execution_Checkpoint_2026-11-29.md).
> Exact c9d4794 PG18 CI46281083539 now1347 PASS/0 FAIL/error/5 allowed skips;
> Architecture/H2/Compose PASS. Personal, Business BIA and Admin Core PASS.
> The older failure descriptions below are historical observations retained.
> P-DROP/B-DROP have current producer Station/read-back evidence; P-PICK/B-PICK
> remain NOT_RUN/BLOCKED_APPROVAL and downstream/consumer/joint gates remain open.

Date: 29/11/2026, T1, Asia/Saigon. ROLE_ID: V1-A. Tasks: A-S8-01,
A-S1-05/06 and A-S7-01; supporting A-S7-02/A-S6-02 source inventory.
Runtime/test baseline: `bb007e76cd3e846f17da937aacf6fef03097ac0f`.
This is a gap/evidence register, not full Spec or Slice acceptance.

## Four journeys — same canonical downstream pipeline

| Journey ID | Actor/login and actual current UI/API source | Evidence available | Missing acceptance / provider |
|---|---|---|---|
| V1-E2E-P-DROP | Verified Personal Customer `/login`, `/personal/create`, `/personal/shipments/:id`; `PilotShippingHttp` quote/book/read; dedicated OPS `/ops` via `OperationalStationHttp` | Historical Personal HTTPS/PG18 run `4221778d40bc40d29782196b94f8ae62`; current CI46226688065 `nwsRealHttpsBrowserAndPostgres` PASS. Genuine two-Parcel Station intake/tracking, UNPAID. | Full Inventory/Sort/Manifest/Transfer/Hub from Hoàng; Dispatch/Courier/POD from Triết; approved payment/reconciliation and current consumer ACKs. Station PASS is not Delivered. |
| V1-E2E-B-DROP | Verified Customer application; independent Admin reviewer/decider; explicit authorized test shipping setup; Business workspace `BusinessPreparations` → `PilotBookingPanel` → `BusinessShipments`; same OPS intake | Historical Business run `2e00170d4f234bbfb9897d3dd72262c8` PASS. Current CI BIA FAIL at Assignment before downstream shipping; separate `adminCoreRealHttpsCustomerToIndependentActivation` PASS. | Current Business browser regression; Hoàng S1 ACK/accepted-event packet; same downstream, payment and final same-SHA gates as Personal. Preserve historical S1 acceptance separately. |
| V1-E2E-P-PICK | Reuse Personal identity/Booking/Parcel/labels; no approved Pickup request UI/API contract verified | Request/assignment/collection/Station convergence integrated evidence NOT_RUN. Current availability explicitly reports `PICKUP_NOT_SUPPORTED`. | Nam/Triết request contract, coverage/window/fee/cancel rules; dedicated Courier authority/collection from Triết; Station receiving from Hoàng; shared downstream/POD. |
| V1-E2E-B-PICK | Reuse Organization/facility grants and Business Booking; no approved Pickup request UI/API contract verified | Request/assignment/collection/Station convergence integrated evidence NOT_RUN | Same Pickup chain, plus current Org/facility revocation and price snapshot tests. Creator account is not Business owner; no auto shipping grants on activation. |

All four final journeys still require actor-facing UI → HTTPS → PG18 → read-back,
negative security/tenant/site/current-grant checks, replay/concurrency/rollback,
canonical physical event/proof provenance, exact integrated revision and three
Co-Owner signoffs. No mock source can close a missing gate.

## A-S1-05/06 — tracking and integrity reuse

- Orders [`PilotHandling`](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/PilotHandling.java)
  and its JDBC owner implement canonical `Handling`/events and current owner/site
  checks. `BusinessShipments` shows real management status, original Booking time
  and Finance obligation; Booking is not overwritten with live Station status.
- [`JdbcPilotHandling`](../../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcPilotHandling.java)
  scopes Business reads by Organization/facility and projects accepted Parcel
  events. [`BusinessShipments.tsx`](../../../app/frontend/web/src/customer/BusinessShipments.tsx)
  distinguishes waiting/AT_STATION, preserving UNPAID. No SORTED/POD/DELIVERED
  state is inferred from Booking.
- V48/V49 SOURCE hashes match accepted evidence; Phase 1 checked all 48 migration
  files, zero mismatches. No DB migration, ownership/ACL or live catalog changes
  were made in T1. Current consumer DB catalog is not independently verified.
- Historical schema/security/replay/race/late rollback evidence is in
  [S1 acceptance](../v1-dual-audience-source-test-execution.md). The current CI
  failed Business browser gate remains open, not relabeled by those old results.
- [`A2B` / requested `B2A` packet](ArgoPost_V1_T1_Nam_P0_Handoffs_2026-11-29.md)
  records consumer ACK and current event references still missing. A-S1-05/06
  are not declared newly PASS by this audit.

## A-S7-01 — Business XLSX/CSV → Booking reuse and actual gaps

| Stage | Existing implementation and evidence | Disposition |
|---|---|---|
| Parse/validate/preview | `business-import.worker.ts`, `business-import-excel.ts`, `BusinessImportPage.tsx`; `BusinessImportHttp` → Orders `BusinessImports`/`JdbcBusinessImports`. Existing accepted contract is bounded BUSINESS_CSV_V1. | REUSE; no new importer/DTO/provider. XLSX is parsed in the same-origin Worker, server validates canonical CSV rows. |
| Commit Draft | `JdbcBusinessImports.commit`: explicit selection up to 20 rows per command, version/key/receipt, current facility checks, deterministic row keys, source-reference conflict outcomes; transaction persistence remains canonical. | REUSE. Import completion refers to Draft staging, not Booking completion. |
| Draft → Quote → explicit Booking | `BusinessPreparations.tsx` links saved/imported Drafts to `PilotBookingPanel`; `BusinessShippingHttp` and existing Quote/Shipment owners confirm Booking. | EXISTS; do not rebuild a booking engine. |
| Persisted imported Booking | CI46226688065 `businessManagementImportSourcesLiteralSearchAndSortUseBookedSnapshot` PASS: import row → real Draft → Quote → Booking → management filter, preserving import job/source attribution. | One imported row is proven by real HTTP/PG18. Not proof of full multi-row browser acceptance. |
| Retry/deny/rollback | Same CI: `businessImportPreviewChunksReplayAndSourceConflictsPersistRealOutcomes` and `businessImportParserIsolationRevocationAndFaultsCannotCreateUnconfirmedData` PASS. Tests cover chunks, key replay/stale versions, duplicate source conflict, tenant/facility/current grants, race and late audit-write rollback; import alone creates zero Shipments/obligations. | REUSE_CURRENT_CI_EVIDENCE for unchanged source/test definitions. |
| Real browser Worker/Draft | CI `customerEntryBrowserUsesActualHttpsPostgresAndSmtp` PASS; historical [import checkpoint](../business-import-grid-checkpoint.md) documents Worker XLSX/CSV round-trip and explicit persisted Draft. | REUSE with stated scope. Intercepted component tests are not PG18 evidence. |
| Full bulk acceptance | No current evidence located that multiple imported valid rows proceed through real UI explicit Quote/Booking and actual Parcel/PDF labels, invalid rows remain unbooked and replay produces no duplicate Bookings. | TEST/INTEGRATION_GAP, not a proven missing runtime capability. Next patch must first reproduce this existing path with current authorized grants/fixtures. |

The supported path can be operated today by saving valid imported Drafts and
opening each Draft for an explicit quote/booking. A-S7-01 remains PARTIAL until
its full actor-to-UI/PG18/label/replay acceptance is demonstrated. This audit
adds no batch auto-book command or unapproved scope.

## A-S7-02 / A-S6-02 — bounded supporting inventory

[`PilotObligations`](../../../app/backend/src/main/java/com/elogistic/backend/finance/api/PilotObligations.java)
provides server-owned UNPAID creation/read and existing handover validation.
Personal and Business fee/tariff snapshots already exist; no paid receipt,
collection, reconciliation or COD policy is approved by this T1 work.

[`OrganizationClaimIntakes`](../../../app/backend/src/main/java/com/elogistic/backend/orders/api/OrganizationClaimIntakes.java),
`OrganizationClaimIntakes.tsx`, `StaffClaimIntakes.tsx` and existing Support Desk
are reuse candidates. This source inventory does not prove a claim linked to
genuine failed delivery/POD; Triết proof/privacy contract and the real physical
facts are still dependencies. No payment/Claims policy or compensation execution
is changed, and neither supporting task is newly accepted.

## Acceptance and source ownership

G0: documentation/source audit completed within Owner's Phase 2 scope; no runtime
patch or shared lock transfer. G1/G2: component PASS evidence reused as explicitly
listed, no new runtime acceptance. G3/G4/G6: Business current CI FAIL, Pickup/full
downstream NOT_RUN; historical S1 remains accepted at its historical scope.
G5: consumer ACK pending. G7: final same-SHA three-Co-Owner signoff NOT_YET_DUE.
A-S8-01 has this matrix and the CI investigation as deliverables under one Task
ID; it is not counted twice or declared fully DONE.

## Fresh T1 focused execution and CI investigation

Executed on docs-only commit `6aa40575a3f113eeb7a409a419ac23f615b00a95`:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\ci\run-cskh-focused.ps1 -Tests 'IdentityGrantApplicationTests#biaRealHttpsCustomerApplicationToBusinessStation+nwsRealHttpsBrowserAndPostgres+adminCoreRealHttpsCustomerToIndependentActivation' -Offline
```

Run ID: `4f35b1ef72944a0fb9f3bb98899d9a9e`. Genuine isolated Backend HTTPS,
PostgreSQL18 and browser fixtures: **3/3 PASS, zero fail/error/skip, Maven exit0,
sourceUnchanged=true**. Private logs/summary remain under the owned ignored
`.demo/cskh-focused-4f35b1ef72944a0fb9f3bb98899d9a9e` directory; credentials,
proofs and browser diagnostics are not published.

The helper's `sourceSnapshotSha256=4f53cda18c2baa0c0354bb5f9a3ecbe5ed12ab4d8e11ba873c2f11161202b945`
hashes its empty uncommitted source-change list, **not the entire source tree**.
Exact Git revision plus these tree IDs bind the tested unchanged source:
Backend `c3f58ee7b4d1aa37e07c58f633f5110271c376de`, Web
`09e9e06d364d51070a3d61702083637b07ded062`, identical to `bb007e7`.
`admin-core.spec.ts` SHA256:
`db116a571c39bac7deda8217e348136884d2f650e1a95120ca2aa04ec1127307`.

Full available masked logs and all three sanitized artifact sets from
CI46226688065 were downloaded to ignored `.demo/t1-nam-20261129`. Private browser
DOM/trace is deliberately not uploaded by that workflow and cannot be recovered
from the public artifacts. The safe classifier establishes Assignment timeout,
not a proven production, fixture or environmental root cause.

Source investigation: line74 starts a reviewer-candidates response wait;
`MerchantApplications` requests candidates only after selected application and
current `application.assign` admission. Missing/failed upstream selection or
admission, response ordering and resource contention remain hypotheses. The fresh
local run did not reproduce the CI failure. No timeout/assertion/security change,
production patch or shared CODE_WRITER reassignment was made.

Disposition: **CI_REGRESSION_OPEN / ROOT_CAUSE_UNPROVEN / NOT_REPRODUCED_LOCAL**.
Fresh local PASS does not replace the failed exact-develop CI. At the docs
publication `6aa4057`, CI46232024422 Architecture PASS, PG18 still running;
H2 failed at `MAVEN_BOOTSTRAP_DIAGNOSTIC stage=WRAPPER_VERSION
category=DOWNLOAD_FAILED` before H2 tests. Portable Compose CI46232024359 PASS.
This additional bootstrap failure is environmental evidence, not an assertion
failure or a reason to change application source. Final PR checks are live at
[PR54](https://github.com/phamquoainam/logistics-capstone-project/pull/54).
## 30/11/2026 — SOLO carry-over evidence update

Historical29/11 rows above/below retain their original revision and failure
observations. Current develop is `a9184ad` after PR54 merge. Its production
Backend/Web/contracts/specs match the b6 runtime source; b6 test-only fixture
correction is still unmerged. Reuse component evidence without equating it with
new integrated CI or full journey acceptance.

| Journey | Actual evidence available | Current full journey status / missing owner input |
|---|---|---|
| Personal × Drop-off | Personal HTTPS/PG18 Station acceptance and Customer read-back; exactb6 CI `nwsRealHttpsBrowserAndPostgres` PASS | PARTIAL; Hoang S1 consumer/B2A verification and Hub/Transfer; Triet Dispatch/Courier/POD; final Finance/joint acceptance |
| Business × Drop-off | Actual BIA Organization→Business Quote/Booking→Station/read-back; exactb6 BIA PASS; no auto production grants inferred | PARTIAL; same downstream/consumer gates; independent55 correction review and final integrated revision remain separate |
| Personal × Pickup | Existing Personal Booking/Parcel/labels; source explicitly reports unsupported Pickup | NOT_RUN / BLOCKED_APPROVAL for Pickup; Triet/Hoang contract and physical collection/acceptance needed |
| Business × Pickup | Existing Organization/facility scoped Booking; exact tariff/UNPAID/read/replay component evidence | NOT_RUN / BLOCKED_APPROVAL for Pickup; approved window/coverage/fee/cancel/version/replay and Courier/Station lifecycle absent |

Producer component source/tests may be ALREADY_VERIFIED while consumer delivery
remains ACK_PENDING. A-S1-05 ownership/catalog acceptance is not replaced by UI
tracking PASS. No false physical event, Delivered, PAID, COD or compensation fact.

A-S7-01 unique two-test-file patch has an independent candidate from develop;
genuine acceptance result and publication are recorded in the SOLO close. It does
not create Pickup/POD or close S8. Controlled Merchant Facilities/HANDOVER2CPU
baseline/patch failures stay FAIL, separate from normal multi-row PASS.

[PR55 self technical audit](../PR55_SELF_TECHNICAL_AUDIT.md) is SELF_AUDIT only.
No independent approval/consumer ACK exists. Full S7/S8 still require G5–G7.
## Final T1 matrix deliverable check — 30/11/2026

The T1 matrix deliverable is verified separately from TASK_FULL_ACCEPTANCE and
SLICE_FULL_STACK_ACCEPTANCE. Current production source `a9184ad` has unchanged
S1 ports relative to acceptedbb007e7; regression evidenceb6/CI46287531153 belongs
to its exact test revision. Pickup request contracts below remain unapproved.

Let `C=/api/v1/customer`, `B=/api/v1/merchant-organizations/{organizationId}`.
Personal Quote/Booking routes are `C/shipment-drafts/{id}/quotes|bookings`;
Business routes are `B/shipment-preparations/{id}/quotes|bookings`. Read-back is
`C/shipments/{id}` or `B/shipments/{id}` and Business `B/shipments/{id}/handling`.
Station V2 reads use `/api/v1/ops/sites/{siteId}/shipments/{id}`. These are existing
approved routes, not a proposed Pickup API. Do not expand the abbreviated routes
into a new interface or infer permissions from them.

| Journey | Actor | UI | API | PG18 | Source SHA | Evidence | Missing Step | Owner / milestone | G0–G7 | Next Action |
|---|---|---|---|---|---|---|---|---|---|---|
| V1-E2E-P-DROP | Verified Personal Customer; dedicated OPS actor | `/personal/create`, `/personal/shipments/:id`, `/ops` | Personal routes above + Station V2 read | Canonical Shipment/Parcel/UNPAID, actual test acceptance and read-back | Currenta9184ad; historical6aa4057/acceptedbb007e7 | Current CI46299695695 `nwsRealHttpsBrowserAndPostgres` PASS; historical4221778d; T1run4f35b1ef3/3 | Consumer/B2A; Hub/Transfer, Courier/POD, Finance/joint | Hoang S2–S3; Triet S4; Finance/team S7–S8 | P-DROP full-gate row below | Hoang verifies source/tests/ACK, supplies B2A; then consume authentic downstream facts |
| V1-E2E-B-DROP | Customer application; independent Admin actors; explicit shipping setup; Business/OPS actors | Business create/shipment workspace and `/ops` | Business routes above + Station V2 | Org/facility-owned Booking + exact2Parcels, custody/tracking, immutable fee/read-back | Currenta9184ad; historical6aa4057/acceptedbb007e7 | Current CI46299695695 BIA + canonical timestamp/ownership/atomic-pipeline PASS; historical2e00170d; T1run3/3 | Consumer SHA/tests/ACK/B2A; physical downstream/POD and joint evidence | Hoang S2–S3; Triet S4; Finance/team S7–S8 | B-DROP full-gate row below | Hoang returns actual consumer evidence; track55 review/integration separately; preserve immutable Booking |
| V1-E2E-P-PICK | Existing verified Personal Customer | Existing Personal Booking; request UI unapproved | Existing Personal Booking routes only; Pickup API NOT_APPROVED | Booking facts available; Pickup request/collection→Station NOT_RUN | a9184ad existing Booking; no approved request source | No genuine Pickup run; unsupported-Pickup source recorded | Approved request contract, physical collection/acceptance and downstream | Triet/Hoang T2 contract; Nam T3–T4; Courier/Station S5; team S8 | P-PICK full-gate row below | Obtain exact affected-owner contract before runtime wiring; no fabricated receipts |
| V1-E2E-B-PICK | Current Organization/facility-authorized Business Customer | Existing Business Booking; request/cancel unapproved | Existing Business routes only; Pickup API NOT_APPROVED | Booking/UNPAID/tenant facts available; Pickup custody chain NOT_RUN | a9184ad existing Booking; no approved request source | No genuine Pickup run; pricing/current-grant tests are component evidence only | Same Pickup chain plus facility revocation/immutable price acceptance | Triet/Hoang T2; Nam T3–T4; Courier/Station S5; team S8 | B-PICK full-gate row below | Agree Org/facility/price/cancel/replay contract and then prove real UI/HTTPS/PG18 request |

| Full journey scope | G0 | G1 | G2 | G3 | G4 | G5 | G6 | G7 |
|---|---|---|---|---|---|---|---|---|
| P-DROP | PASS | PARTIAL | PARTIAL | PARTIAL | PARTIAL | BLOCKED | BLOCKED | BLOCKED |
| B-DROP | PASS | PARTIAL | PARTIAL | PARTIAL | PARTIAL | BLOCKED | BLOCKED | BLOCKED |
| P-PICK | BLOCKED | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN | BLOCKED | NOT_RUN | BLOCKED |
| B-PICK | BLOCKED | NOT_RUN | NOT_RUN | NOT_RUN | NOT_RUN | BLOCKED | NOT_RUN | BLOCKED |

These rows deliberately retain full-journey gaps; they do not prevent verifying
that the T1 audit matrix itself has all four actors/UI/API/PG18/evidence/source,
provider, milestone and current gate fields. That document deliverable is PASS;
S8_FULL_STACK_PASS is not granted. Reused facts are genuine isolated SOURCE/TEST
transactions, not a new B2A consumer handback or real production physical event.

Current-source supplement: sanitized actualdevelopa9184ad PG18 CI46299695695 has
1444PASS/0failure/error/5allowed skips. PersonalDrop-off, BusinessBIA and canonical
timestamp/ownership/atomic-pipeline cases were read and verified PASS; current
pricing/UNPAID/import/Claims/support guards also PASS. Thus existing P/B-DROP
producer component evidence is current, while full journey/consumer rows remain
PARTIAL/BLOCKED. New Bulk multi-row source2519472 has1JUnit/19browser/fullJava
postconditions PASS and is published independently as PR58HEAD841ff62; own CI
still pending. This does not turn PickupNOT_RUN, historical FacilitiesFAIL or
missing physical/consumer/joint acceptance into PASS.
