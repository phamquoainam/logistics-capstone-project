# Destination delivery eligibility — OPS-09.a

Owner: Hoàng / Operations. Consumers: Triết DSP-01 and CUR-03; OPS-09.b
revalidates the decision before an independently authorized actual release.

Policy: accepted `M3-OPS09A-LOCAL-20261204`, version `1`, in
[Spec006](../../specs/006-order-shipment-parcel-contract/design.md#destination-delivery-eligibility-policy-v1).
The accepted exact-site `DELIVERY_ELIGIBILITY_READ` and one runtime EXECUTE
`dispatch.destination_delivery_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)`
are separate from OPS08. They authorize no assignment, release, Delivery/POD,
new principal/membership/private-table access or Production activation. Existing
target-specific actor/grant/lease limits are retained, not multiplied.

## Current implementation and source boundary

`DestinationRestrictionChecks` composes the actual typed
[Orders source contract](../orders-delivery-eligibility/README.md) inside its live
callback. It verifies exact Parcel+Shipment, the current policy reference/version
and compatible restriction/hold/cancellation/Return reasons. All four predicates
must be complete. Missing provider/policy, missing result, unsupported policy or
incompatible reasons remain unavailable; a foreign binding denies the whole read.
Current issued authority and current holdings are checked before and after the
projection, including the unavailable path. The same actual physical resource is
passed to the owning view. Source locking/currentness through commit remains the
owning provider's responsibility; a copied revision is never later write authority.
The resource is captured only after the provider presents it to the genuinely
issued public Access; a callback before that binding or on a foreign resource is
rejected. Workflow needs no DataSource, ConnectionHolder or private SQL to compose
the public owning ports. Its held proof also guards the unavailable branch.

A verified Orders result is **one predicate**, not an eligible pool row. Its
blocker list retains every applicable blocking reason. Explicit N/A is accepted
only from the complete owning source under the current applicable policy; the
consumer does not infer N/A from dormant M5 features or missing records.

The initial10b component has no registered restriction provider, physical query,
HTTP endpoint, permission provisioning, migration or runtime activation. In
particular it does not supply an always-CLEAR fallback, initialize historical
Booking restrictions, infer final Receiving from ARRIVE, or treat all historical
OPEN discrepancies as current holds.

## Remaining producer composition

Hoàng supplies actual current final-Station Receiving/holder/custody version,
required physical path and applicable discrepancy facts through the approved
bounded read function. Nam supplies complete current restriction evidence;
Triết supplies complete current assignment/terminal-Delivery evidence, including
an authoritative NONE result distinguishable from an unavailable source.
Each owning view must bind exact authorized Parcel+Shipment and the same live
transaction; all applicable predicates are revalidated by later write workflows.

Planned OPS read routes remain the scoped list
`GET /api/v1/ops/sites/{siteId}/delivery-eligibility` and exact Parcel detail.
No route is advertised as implemented by this contract checkpoint. UUID keyset,
canonical barcode and maximum50 paging must filter authorized facts before paging;
unknown dependencies produce unavailable/503, never an empty successful pool.
Missing/foreign resources must preserve the existing privacy/error vocabulary.
Read operations must create no assignment, receipt, custody or business event.

Nam reserved V69 for the separately accepted one-table Orders persistence amendment
in existing PR111 comment7407012152; Hoàng coordinates V70 for the approved Dispatch
read. The initial restriction predicate creates no migration. Recheck actual source/version
collisions before SQL publication. Nam owns the genuine Booking writer/provider;
its storage authority is separate from the Dispatch read approval.

## Verification and readiness

Focused Java verification PASS:17 restriction cases plus24 architecture/negative
fixtures,41total/0skip/source unchanged. Evidence: local
`.demo/transfer-focused-024476116aec46e98411795593ede568` (initial) and
`.demo/transfer-focused-467b069db6ea4bdf9fce917428b45b68` (public-Access resource
binding correction, same41PASS/0skip/source unchanged). The3 affected source/
counter guards also PASS after the correction.
Scoped `DestinationRestrictionChecksTests` cover complete/blocking/unavailable
outcomes, exact binding/policy, malformed source, current authority/holder loss
and resource mismatch. Stub source evidence is not genuine producer acceptance.
The owning persistence, concurrent invalidation/rollback, same-target
Web/Mobile/API/PostgreSQL integration, required CI, legal merge/postmerge and
canonical M3/M4 cases remain necessary before full DoD.


Report-guard evidence: full165 tests completed; one aggregate-counter test had
two stale expected-total assertions (H2/Postgres) after the17-case addition.
Only those totals were corrected by+17, preserving every inherited/new case and
skip policy. All3 affected catalog/counter checks then PASS; the164 other full-run
tests passed unchanged. Source-catalog expectations are H21082+17allowed and
PG1742+5allowed, not results of a new full Backend CI/runtime run.

## V70 physical read — implementation checkpoint

`DestinationDeliveryFacts` supplies owning physical facts through
`JdbcDestinationDeliveryFacts` and the single accepted
`dispatch.destination_delivery_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)`.
It is distinct from the final eligibility decision. Configuration remains
default-off behind existing M2/handover/transport/receiving gates and explicit
`shipping.pilot.destination-delivery-read-enabled`; other environments/Production
profiles remain denied. No named-target activation or temporary grant is performed.

Modes are closed LIST/DETAIL. LIST input is `{parcelId,after,limit}` with optional
canonical nonzero UUID locators and integer limit1..50; DETAIL is `{parcelId}`.
Current native Operations session and exact SITE_READ, STATION_INVENTORY_READ,
RECEIVING_READ and DELIVERY_ELIGIBILITY_READ are required before disclosure and
after reading. The Site must be an active receiving-capable registered Site in
the admitted environment. Authority uses existing Identity→Network lock order.
The view is bound to the actual writable READ_COMMITTED connection/resource,
thread and callback. Source/authority changes invalidate it, including beforeCommit.

`DESTINATION_DELIVERY_FACTS_1` returns current Site id/code/type/area/version,
bounded current-held Parcel+Shipment rows, custody version/current movement,
nullable actual Receiving receipt/movement/Trip/version/arrival/time/sealed route,
completed-leg count, deterministic physical-history revision and exact affected
OPEN discrepancy id/kind/time only. Initial intake stays receipt-null/zero-leg;
HUB facts do not imply final-Station eligibility. No owner, contact, address,
Driver name, extra locator/foreign Parcel, price, Finance or raw private payload.

SQL walks the retained native chain from original intake, requiring consecutive
custody versions and alternating actual outbound/Receiving movements of the same
Trip/Driver, with exact receipt/item/arrival/current-holder bindings. It does not
construct proof or infer Receiving from ARRIVE. OPEN restriction metadata uses
persisted exact `held_parcel_ids` scope, not every historical OPEN case. The
revision is evidence metadata, never a token, assignment or release grant.
Original final destination and restriction completeness still come from owning
Orders ports; current assignment/terminal Delivery still comes from Triết.

V70 adds no table, role, membership, private Runtime SELECT/DML or business event.
It forwards existing finite permission whitelist/guards, preserves old function
OIDs/owners/ACL, and adds one partial GIN index for exact affected OPEN scope.
Old migrations remain unchanged. Nam V69 source must be normally integrated
before applying70 on either named target. Isolated component schema tests do not
establish that external provider or ordered named-target readiness.

The first53 Java/architecture cases had3 Mockito restub fixture failures, sharing
the same assertion-running-during-restub cause. The helper was corrected without
changing SQL assertions; all10 affected native boundary cases then PASS/0skip/
source unchanged. The43 other cases passed in the first run. Native PostgreSQL
fresh/upgrade/ACL/history verification is pending at this checkpoint.
HTTP/final eligibility/UI/full producer acceptance remain unfinished.
