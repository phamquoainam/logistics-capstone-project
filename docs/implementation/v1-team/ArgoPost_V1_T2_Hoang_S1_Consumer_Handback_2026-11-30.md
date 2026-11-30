# Hoàng V1-B — S1 consumer ACK and B2A handback — 30/11/2026

**A2B-S1-BOOKED-CARGO: ACK_ACCEPTED / INTEGRATION_READY** by Hoàng V1-B,
based on newly executed consumer tests below, not producer publication alone.
Original deadline 29/11; actual consumer verification completed **30/11/2026**.
This closes Hoàng's overdue incoming verification; it does not backdate T1 PASS.

**B2A-S1-ACCEPTED-EVENT: source/test evidence supplied for Nam verification;
Nam ACK_PENDING. S1_ACCEPTANCE_BLOCKED at joint G5/G7, not S1_FULL_STACK_ACCEPTED.**
The publication/delivery receipt is recorded in the daily checkpoint; preparing
this packet does not itself prove delivery or Nam acceptance.

## Source, approval and execution context

- Consumer integrated source **`a9184adf1ecd367ebdf98687aa335ed1b2dde975`**,
  remote develop verified after fetch; original producer **`bb007e76cd3e846f17da937aacf6fef03097ac0f`**.
- Contract **BIA-V1 / `application/vnd.argopost.station-cargo.v2+json`**;
  BIA-TIMESTAMP-01, BIA-OWNER-01 and exact BIA-DB-GUARD-01 isolated SOURCE/TEST
  authority retained in [final execution record](../v1-dual-audience-source-test-execution.md).
  Historical proposal headings do not supersede that recorded approved continuation.
- Public Orders `PilotHandling.CarrierCargo`, `carrierLookup`, `carrierAtStation`;
  server-created genuine current actor/site access; dedicated OPS admission.
- Dispatch/Orders/Station HTTP/UI/migrations are unchanged from the supplied
  producer baseline. Identity and shared tests changed through merged PR56;
  this is why fresh consumer verification was executed on actual develop.
- Test host: Windows, Java21.0.11, Maven wrapper3.10.0, pinned Node24.13.0/npm11.6.2.
  Docker initially unavailable, then `docker desktop start --detach` succeeded.
  Fresh PG18.6 + Ryuk immutable approved images, loopback-only ports, owned
  lifecycle/cleanup; no shared/demo/UAT/Production database or real accounts.
- All application/test source remained unchanged. No Orders/Merchant/Identity,
  shared fixture, guard, role, permission or migration was edited.

## Newly executed evidence

Commands execute at repository root unless noted. `run-s1-focused.ps1` is an
untracked local copy of the approved `scripts/ci/run-cskh-focused.ps1`; only its
settings path is relocated and Maven cache points to existing workspace
`.demo/iam-onboarding/m2`. Test selection/assertions/lifecycle/security flags,
Maven profile and private ACL setup are unchanged. Exact selectors/results and
runner hashes are in the [sanitized validation manifest](evidence/hoang-s1-validation-20261130.json).
For another machine use the checked-in runner and an available isolated cache.

| Run / scope | Actual result |
|---|---|
| `79b5278bc48745879bf5d0ceca49542a` / six S1 cases | **6/6 PASS**, Maven0, no failure/error/skip; source unchanged |
| `64dd2e8c4ff846b59192174d5cfaac6d` / upgrade+architecture | **5/5 PASS**: populated V43→latest, guard/ACL/history, four public-boundary/cycle checks |
| `c205c63fe77a484b84accd62583d637c` / cold/validate/rerun | **1/1 PASS**, complete 48 migrations through V49, checksums/data preserved |
| `3fab8e2e09bb470a82ee7dd2a5cce74c` / exact object ownership | **1/1 PASS**, `PostgresTestcontainersTests#schemasAndObjectsBelongToOwner` |
| `066bd23837c74f9396a6ebd3607b4cba` / compatibility/negatives | **3/3 PASS**: missing/revoked/wrong-site/unknown barcode; foreign Shipment/revocation after lookup; two-staff race, exactly-once events |
| Frontend consumer units at a9184ad | **11/11 PASS**, business-intake-read, operations-authority, station-client; parser/transport units only |
| Pinned frontend typecheck and `npm run build:customer` | **PASS**; existing large-chunk build advisory retained |

Total newly executed backend/architecture cases **16/16 PASS**, no skips;
frontend units **11/11 PASS**. No full-suite or S2/S3 acceptance is inferred.
The first upgrade command contained an unmatched owner-test selector; its actual
five discovered cases are listed. The owner gate was then run in its correct
PostgresTestcontainersTests suite (one actual PASS), never counted twice.

Six-case S1 batch:

```text
IdentityGrantApplicationTests#
biaRealHttpsCustomerApplicationToBusinessStation+
nwsRealHttpsBrowserAndPostgres+
biaBusinessIntakeUsesCanonicalTimestampOwnershipAndAtomicPipeline+
nwsScopedIntakeReusesAtomicCustodyAndCurrentAuthority+
biaBusinessHandlingRetainsOrganizationOwnershipAndUnpaid+
biaOwnershipSchemaBindsCarrierEventsToCanonicalOwners
```

Both genuine HTTPS browser reports have one case PASS; Business reaches
`BUSINESS_AT_STATION_VERIFIED`. Personal uses dedicated OPS activation/login,
real Customer Quote/Booking two Parcels, both scans/Accept and Customer tracking
reload. Business uses genuine independent application review/activation,
explicit operator shipping/pricing setup, two-Parcel Booking/PDF, dedicated OPS
login/scan/Accept and Business AT_STATION read-back; immutable Booking/UNPAID stay.
TLS CA/hostname/SPKI validation, real SMTP/scanner and all original assertions stay.

Security cases cover wrong audience/site/owner, forged Org/facility/quote/amount,
Booking-time mismatch/pre-Booking scan, incomplete/duplicate/foreign scans,
stale version, current admission/revocation, same-key replay, competing staff,
eleven malformed direct-DML groups and five injected late failure points.
Positive Business browser scenario uses allowed null facility; no non-null
facility browser journey or new operating route is claimed.

## B2A actual committed references

[Sanitized actual event manifest](evidence/hoang-s1-consumer-20261130.json) contains
exact Parcel/scan/actor/site, acceptance, tracking, audit and receipt-key binding,
source hashes and browser report/screenshot hashes. Example refs below originate
from committed **HTTP security scenarios in the same six-test execution**;
they are not claimed to be the separate browser databases' identifiers.

| Binding | PERSONAL example | BUSINESS example |
|---|---|---|
| Shipment | `dc0bf59b-4479-4894-81b1-dae36169011e` | `9072e7f5-16d0-49ba-8a93-1fb86443a666` |
| Exact Parcel set | `0c8f146f-8748-41f2-8501-8fa663903abb`, `2128e11f-c12f-4a66-b208-dd3ebf2b5518` | `69161470-e867-48d7-8e4a-28e5475cf4b6`, `6e12186e-d7c8-464f-8e7e-28adf4c386b3` |
| Acceptance | `ad80728b-2142-4518-ba54-611c00753fb8` | `4cf8ba1e-e63a-4d45-b373-10a938902ab1` |
| Tracking event | `d6db2532-72a5-4267-83c5-3193861efea8` | `a7a99a28-bd32-4b1b-bb99-9a943ae3e914` |
| ACCEPT receipt operation key | `8ba7adac-61c9-4d7f-859e-502933aeb046` | `40c9d8dc-9660-4a3f-a515-ec3f1733e398` |
| ACCEPT audit | `747aa7b1-07ea-4204-94b4-881607e3bd1e` | `cf817b48-19bc-47e6-9f7d-e5bf7a2c858c` |

Each example has two canonical custody rows/Parcel events and one Shipment event
version1 linked to its acceptance. Current station custody binds actor and
`SIM-DROP-A1`; it is not Hub/transport readiness or a new movement-version model.
Capture used read-only SELECT on the exact run/session-labelled owned test
container, not a runtime application private-table bypass. No contacts, tokens,
mail, keys, raw browser payload or synthetic passwords are published.
Both guard catalog observations show SECURITY INVOKER, owner-owned functions,
runtime EXECUTE and no PUBLIC EXECUTE. Fresh upgrade/catalog tests supplement
these observations. Owned test databases are torn down; refs are evidence, not
retained live API targets. Nam should reproduce on its owned environment.

## Canonical read paths and Nam action

- OPS V2: `GET /api/v1/ops/sites/{siteId}/parcels/{barcode}` and
  `/shipments/{shipmentId}` with the exact V2 Accept header; dedicated OPS token.
- Receipt: `GET /api/v1/ops/sites/{siteId}/receipts/{operationKey}` with current
  original actor/site authority; response binds ACCEPT/targetId/shipmentId/COMMITTED.
- Orders public handling: `PilotHandling.self` for Personal and `businessSelf`
  for current scoped Business access; HTTP Personal
  `/api/v1/customer/shipments/{shipmentId}/handling`, Business
  `/api/v1/merchant-organizations/{organizationId}/shipments/{shipmentId}/handling`.
  Nam verifies its actual owning route/adapter and current grants; no direct
  cross-domain private SQL in application code.
- Nam receives the tested source SHA, runs matching consumer tracking tests or
  verifies reproducible event/receipt evidence in its owned fixture, then replies
  B2A ACK_ACCEPTED/REQUEST_CHANGES with tested SHA/run IDs and exact mismatch if any.
- Preserve WAITING_FOR_HANDOVER→AT_STATION read projection and immutable Booking
  NOT_ACCEPTED/fee snapshot; no PAID/revenue/IN_TRANSIT/DELIVERED inference.

## Source coordination and G0–G7

PR54/#56 are merged. Hoàng has **no active edit or retained writer lock from
merged #56** in today's execution on `IdentityGrantApplicationTests.java`.
This is a current source-availability statement, not a retroactive grant or
assignment of Nam/Triết roles. Nam's scoped Business test source is in #58;
its PG18 failure is exact #58 evidence, not an assumed S1 regression.
No broad shared guard/V48/Workflow lock is reassigned. PR55 independent review
and any new shared/protected change-set remain separately governed.

| Scope | G0 | G1 | G2 | G3 | G4 | G5 | G6 | G7 |
|---|---|---|---|---|---|---|---|---|
| A2B approved Station-cargo dependency | PASS | PASS | PASS | PASS | PASS | PASS | PASS scoped | PARTIAL |
| S1 full joint closure | PASS | PASS | PASS | PASS | PASS | PARTIAL | PASS scoped S1 | BLOCKED |
| B-S1-05/06 DB-only verification | PASS reuse/no edit | PASS | PASS | N/A DB-only | N/A DB-only | PARTIAL handback | PASS scoped | BLOCKED joint |

G0 includes approved existing boundary and no runtime edit. G1–G4/G6 are actual
tests above on a9184ad. G5 incoming is Hoàng's actual ACK, outgoing still needs
Nam verification. G7 required role/team signoffs are not supplied by test PASS.
Historical S1 SOURCE/TEST acceptance remains; **no S1 FULL_STACK_ACCEPTED or
S2/S3/whole-platform PASS is declared by this packet**.
