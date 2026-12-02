# M2 Sorting and Manifest — proposed dependency contract

PROPOSED, not accepted or enabled. Assessed on develop
`97ebb3fd8e4fb276f6cb175681957deafb57ab50` (product unchanged from380). This document prepares the next
dependencies of [Inventory-first](README.md); its pending Owner question covers
Inventory only. It does not approve Sorting or Manifest permission expansion.

## Source binding and authority gap

[OPS-05](../../docs/tasks/02-hoang/OPS-05.md) needs inventory plus versioned
route decisions; [OPS-06](../../docs/tasks/02-hoang/OPS-06.md) needs that exact
eligible set, durable Draft allocation and immutable Seal. Their outputs do not
depend on a completed trip. The current source has no Sorting/Manifest owner
implementation. Accepted ADR-0019 excludes both; Spec012 still states
`DECISION_REQUIRED (no runtime allowlist expansion)`. SITE_READ/STATION_INTAKE
and an accepting actor's own receipt cannot authorize these operations.

Proposed LOCAL/TEST authority, subject to a separate bounded Owner decision:
immutable OPERATIONS Staff, current SITE_READ and STATION_INVENTORY_READ at one
exact Station, plus explicit `STATION_SORT_WRITE`, `STATION_MANIFEST_READ`,
`STATION_MANIFEST_WRITE` or `STATION_MANIFEST_SEAL` for the corresponding action.
Draft write does not grant Seal; Seal does not grant Draft write. Read and receipt
recovery require current read scope. No automatic role-derived grant, Station
wildcard, region inheritance, SYSTEM business operation or new login/membership.
Existing SYSTEM Workforce finite grants, version bump, revocation, receipt and
audit remain the only management path. No runtime allowlist/DDL/grant change is
authorized by this proposal.

## Reuse and missing producer outputs

Dispatch owns current custody, Sorting decisions, allocation and Manifest.
Workflow coordinates public ports in one physical transaction. Orders must supply
a minimal public projection of parcel/shipment/barcode, immutable booked service
and route, current handling version and permitted hold/eligibility facts. The
existing `PilotHandling.CarrierCargo` exposes contact/price/owner information;
it must not become the Inventory/Sorting wire DTO or a new PII-bearing cache.

Merchant `NetworkCoverageReads.availability(fromAreaCode,toAreaCode,serviceCode)`
already returns current dataset/service and exact origin/destination/link/version.
Its public availability is not Operations authority and is not a durable route
plan. Dispatch `CarrierNetworkReads` owns current-effective site/link versions;
its Admin access context must not be forged for an Operations request. Define a
minimal Operations-compatible public route validation projection, retaining these
owners and their physical snapshot/version checks. Do not query private Merchant
tables from Dispatch, use a Customer/Admin session as a surrogate or infer a
multi-hop route from a registry link.

The booked destination/service snapshot must remain unchanged. A routing choice
must match the genuine held parcel, current route/coverage and an explicit
versioned destination; no hardcoded suggested route or rewrite of Booking fees.
Unavailable/contradictory source fails closed, without creating a decision.

## Proposed operation semantics

All paths are under `/api/v1/ops/sites/{siteId}`; these are proposed wires, not
existing endpoints. Closed inputs, trusted browser Origin/CSRF and current scope
apply. Commands use an original Idempotency-Key; updates use current If-Match.

| Operation | Proposed wire and result |
|---|---|
| Route/eligibility read | GET `/sorting/{parcelId}` returns minimal current holder, handling/version, current decision and admissible versioned route references; no mutation or PII |
| Confirm/re-sort | POST `/sorting-decisions` takes parcelId, handlingVersion, route reference/version, expected current decision version (0 for initial) and reason; returns immutable decision identity/version/actor/time/provenance receipt |
| Manifest list/detail | GET `/manifests` and `/manifests/{id}` return current scoped Draft/Sealed state, exact item IDs, route/destination versions, total/version and Seal receipt when present |
| Create Draft | POST `/manifests` takes exact destination and route reference/version; returns server ID and version |
| Replace Draft set | PUT `/manifests/{id}/items` takes the exact distinct parcel IDs and their current decision versions; empty Draft is allowed, changed allocation is atomic |
| Seal | POST `/manifests/{id}/seal` has no caller-supplied actor/state/count; current nonempty exact set and route versions are revalidated under lock and returned as an immutable Seal receipt |
| Lost command result | GET `/commands/{originalKey}` recovers the original caller/operation binding under current permission; it does not replay a command with a new key |

Dispatch retains immutable decision history. Re-sort requires a reason and is
rejected for any active Manifest allocation; the operator must first remove the
parcel from an editable Draft. A Sealed allocation cannot be edited/re-sorted.
One current valid decision and at most one active allocation per parcel are DB
invariants. Stale custody, route, decision or manifest version cannot be silently
overwritten. Seal locks the Manifest and exact parcel/decision/allocation rows in
stable order, rechecks current authority and dependencies through completion, then
commits state, receipt and mandatory audit atomically. Faults roll back all facts.

Same key plus same canonical command/version returns the original result under
current authority; changed binding conflicts. Distinct keys cannot double-seal or
double-allocate. Use existing safe error conventions: malformed400, invalid
session401, absent authority403, unknown/out-of-scope404, stale If-Match412,
missing precondition428, state/key/allocation conflict409, unavailable canonical
source503. A timeout is unknown outcome; recover by the original key.

Sorting and Seal never change custody, create a trip, mark IN_TRANSIT/DELIVERED,
generate a payment or rewrite Tracking history. A genuine immutable Seal public
port supplies M3 identity/version/origin/destination/route/exact set/receipt;
departure remains the later owner operation. Any public Customer milestone needs
its own accepted visibility contract before emission.

## Acceptance boundary

After actual authority acceptance, implement owner ports and a coordinated next
forward migration after V57, preserving applied history and all original volumes.
Required proof: current/revoked/cross-site scope, valid/re-sort/stale routes,
two-parcel genuine intake to Sorting to Draft/reload/Seal, concurrent allocation
and Seal, original-key recovery, forced late rollback, immutable Sealed set and
unchanged holder/UNPAID/Booking snapshot. Real UI/API/PG read-back, scoped negative
cases, required exact-head CI, normal merge and postmerge are mandatory.

This is dependency preparation only. No endpoint, permission, migration, runtime
PASS, OPS-05/OPS-06 DONE or full Spec012 acceptance follows from this document.
