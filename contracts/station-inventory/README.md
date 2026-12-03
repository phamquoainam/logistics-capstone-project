# OPS-04 Inventory-first v1 — proposed LOCAL/TEST amendment

Status: PROPOSED, not accepted or enabled. Base: develop
`97ebb3fd8e4fb276f6cb175681957deafb57ab50` (product unchanged from380).
Scope: [OPS-04](../../docs/tasks/02-hoang/OPS-04.md) only. This is not approval
for Sorting, Manifest, Transfer, Hub receiving, Courier, money or Production.

The separately [proposed Sorting/Manifest dependency contract](sorting-manifest-dependency.md)
records the next owner ports, invariants and authority gap. The pending
Inventory-only question does not approve that additional scope.

## Decision needed

Allow an explicitly granted OPERATIONS Staff principal to read the current
inventory of one exact Station, including parcels accepted by other Staff at
that Station. Introduce `STATION_INVENTORY_READ`; it is not implied by the job
title, `SITE_READ`, `STATION_INTAKE` or the existing own-actor intake receipt.
Both current `SITE_READ` and `STATION_INVENTORY_READ` assignments are required.
No grant is created automatically or inherited from a region/Organization.

This changes a real disclosure boundary: the accepted
[own-history contract](../m0-foundation/station-intake-history.md) deliberately
returns only the current actor's initial intake. The accepted
[M0-v1 allowlist](../m0-foundation/README.md) contains only SITE_READ and
STATION_INTAKE for OPERATIONS. Spec012 still marks new permissions
DECISION_REQUIRED. Technical implementation delegation does not silently
authorize this additional permission or disclosure.

## Existing authority and lifecycle

Reuse the existing immutable OPERATIONS purpose, invitation, activation,
audience, issuer, keys, secure cookies, CSRF and session engine. Current exact
SYSTEM IAM in the physically bound LOCAL/TEST Realm issues/revokes this permission
through the existing Workforce site command, target If-Match, original key,
receipt and audit. Only an existing active effective STATION with intake
capability in that Realm is eligible. No new DB login, role, membership or
operator privilege is proposed.

Assignments are exact site UUIDs with finite effective leases. For the initial
owned acceptance, use only the existing actor/site pair and a lease at most1h;
do not renew unrelated expired grants. Changes retain history, bump the target
security version and revoke affected sessions atomically as existing commands do.
Read requests never extend meaningful-activity idle or create business audit,
receipt, custody, sorting, tracking or financial facts.

## Minimal proposed wire

| Method and path | Closed input | Closed output |
|---|---|---|
| GET `/api/v1/ops/sites/{siteId}/inventory` | Optional exact `barcode` (1–64 characters), `limit` (1–100, default25), `after` (parcel UUID); no body | `{siteId,items,total,nextAfter}` |
| GET `/api/v1/ops/sites/{siteId}/inventory/{parcelId}` | No body/query | One inventory item |

An item is exactly `{parcelId,shipmentId,barcode,holder,lastCustody}`.
`holder` is `{siteId,stationCode}`; `lastCustody` is
`{acceptanceId,scanId,occurredAt,provenance}` from the stored custody evidence.
No Customer/Staff identity, contact, address, price, owner/Organization identity,
preparation/sort/manifest field or command key is disclosed. The UI calls this
the latest custody evidence, not the last global Tracking event.

Fixed ascending parcel UUID order, filtering before pagination and exact filtered
`total` in the same read transaction. `after` is only an ordering boundary, never
authority or proof of a parcel's existence. Every request re-applies current
account/session/version, both exact grants and site checks before disclosure and
through transaction completion. Reload/page navigation cannot preserve revoked
authority. No list cache or durable browser storage of private rows.

Status: 200 authorized read, including genuinely empty inventory; 400 malformed,
duplicate or unsupported input (including preparationState); 401 invalid or wrong
purpose session; 403 missing current site authority; 404 unknown/out-of-scope
parcel with indistinguishable response; 503 unavailable/inconsistent canonical
source. Existing no-store/nosniff/no-referrer headers apply. Missing prerequisites
fail closed. A new opt-in `shipping.pilot.station-inventory-enabled` defaults false
and is usable only with the existing LOCAL/TEST Operations/SANDBOX bindings.

## Ownership and current-holder proof

Dispatch owns custody and the inventory read. Use existing genuine
`dispatch.pilot_custody`, acceptance and scan bindings; do not build another
inventory truth or infer a holder from an arbitrary barcode scan. The Parcel PK,
acceptance/scan/shipment/site references and actual recorded timestamp must agree.
Orders supplies minimal parcel/barcode/handling references through a public port;
workflow composes ports in the issued current Operations transaction. No private
cross-domain SQL/import or use of the PII-bearing intake DTO for Inventory.

At this base, custody has only genuine initial Station acceptance, with no
implemented outbound release/receiving owner. Prove the current Station binding
from that canonical custody and current Orders handling; an unavailable or
contradictory binding is 503, not empty or a guessed holder. M3 release/receiving
must extend this same owning custody boundary and remove departed parcels from
current inventory atomically. This proposal does not claim a generic history or
invent Transfer/Hub/Return facts.

Any necessary permission constraint/index/function changes use a coordinated next
forward migration after published V57. No migration number is reserved here;
do not edit V21/V44/V53/V57 or seed grants/business rows in migrations.

## Orders projection preparation — Nam

Responding to [Hoang's exact request7360896285](https://github.com/phamquoainam/logistics-capstone-project/pull/95#issuecomment-7360896285),
[StationParcelReads](../../app/backend/src/main/java/com/elogistic/backend/orders/api/StationParcelReads.java)
defines the minimal Orders-owned boundary. `get(access, bindings)` accepts at most100
distinct exact `(parcelId,shipmentId)` pairs already verified as held by Dispatch;
it returns exactly `parcelId,shipmentId,barcode,parcelState,handlingState,handlingVersion`
in input order. `resolve(access, barcode)` decodes only the existing canonical
label and returns an optional exact pair after Dispatch verifies current holding.
These internal facts are not the Inventory wire DTO or a source of permissions.

The prepared [JDBC adapter](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcStationParcelReads.java)
reads only existing Orders tables. The caller verifies current Operations authority
on the actual transaction ConnectionHolder and current exact-site custody for every
pair before and after projection. Missing or inconsistent data fails the whole
read; a genuine empty input or unknown barcode does not invent an inventory result.
Current handling is supported only by the existing complete initial Station event
and exact parcel-event set/version. It never infers custody from a scan or creates
Sorting, Manifest, transit, Customer milestones or financial facts.

This is **unwired source/test preparation**: no Spring bean, HTTP route, permission,
grant, migration, runtime opt-in or positive M2 endpoint is added. A future approved
Operations/Dispatch caller must supply the issued authority and real current-holder
checks in one physical transaction. The isolated adapter tests do not prove genuine
M2 runtime acceptance or approve the Inventory/Sorting/Manifest disclosure proposals.
Focused adapter6/6 and Architecture11/11 PASS on the preparation branch; required
feature CI and normal integration remain separate publication gates.

## Additive booked routing facts for OPS-05/06

Nam supplies [StationParcelRoutingReads](../../app/backend/src/main/java/com/elogistic/backend/orders/api/StationParcelRoutingReads.java)
for Hoang's concrete request [comment7365685422](https://github.com/phamquoainam/logistics-capstone-project/pull/96#issuecomment-7365685422).
`get(StationParcelReads.Access, StationParcelReads.Binding)` accepts one exact
already-held pair. Its result has exactly parcelId, shipmentId, serviceCode,
datasetVersion, originCode, destinationCode, classification, dropOffCode and
handlingVersion. The existing six-field Inventory DTO and access contract remain
unchanged; this additive reader does not grant any Sorting/Manifest permission.

The [Orders adapter](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcStationParcelRoutingReads.java)
reuses `StationParcelReads` before/after disclosure, including the original complete
Parcel/event binding, current held pair and actual physical transaction checks.
It reads the immutable confirmed Booking Quote snapshot, verifies quote identity
and closed route shape, and rejects contradictory/missing facts or handling changes.
Quote JSON contains no service code: Orders calls the Pricing-owned public
[HistoricalTariffServices](../../app/backend/src/main/java/com/elogistic/backend/pricing/api/HistoricalTariffServices.java)
using only the stored tariff version and the same current-resource callback.
Pricing reads its own immutable `pilot_tariff_version` row, never a current tariff,
contract price, inferred ROAD_STANDARD constant or expired-Quote eligibility check.
No private foreign SQL, customer/contact/address/price/payment field is returned.

Composition remains unwired: no bean, endpoint, migration, grant or runtime opt-in.
Hoang supplies the genuinely issued OPS authority and exact held-pair verifier in
one physical transaction; use the same DataSource for both owner adapters. Current
Network route/site/link/coverage validation, Sorting, allocation and Seal remain
Hoang's decisions. Booked route facts do not prove a currently available route,
multi-hop plan, transit, custody transfer, Tracking event or payment transition.

Focused source preparation: Orders Inventory6 + routing4 + Pricing historical3 +
Architecture11 =24 PASS; both database CI inventories require all seven additive
cases without missing/renamed/failed/errored/skipped substitution. These isolated
tests do not prove genuine OPS-05/06 or M2 runtime acceptance; combined required
CI, normal integration and Hoang's real original-cohort acceptance remain required.
The bounded Owner decision is NAM-M2-STATION-OPS-LOCAL-20261203 /
[comment7364956843](https://github.com/phamquoainam/logistics-capstone-project/pull/95#issuecomment-7364956843),
ACKed by Hoang in comment7365203877. V58 remains reserved to Hoang; Nam adds no DDL.

## Required verification after acceptance

- Real SYSTEM grant, native OPERATIONS session, list/search/detail/page/reload on
  the existing accepted two-Parcel Station cohort; distinct accepting Staff must
  not be required for site inventory authority.
- Missing new permission despite SITE_READ/STATION_INTAKE, wrong purpose/site,
  unknown/foreign parcel, future/expired lease, disable/revoke/current version,
  malformed or unsupported query all fail without private disclosure.
- Current authority through completion, concurrent revoke/read, no duplicate
  rows/counts, corruption/dependency failure closed; no mutation from any GET.
- Owned Compose, actual browser desktop/mobile, source binding and SELECT-only
  before/after preserve original bookings/custody/events/UNPAID/cohort hashes.
- Required CI, normal protected merge, actual develop verification and README
  synchronization. Until those pass, OPS-04 and M2 are not DONE.
