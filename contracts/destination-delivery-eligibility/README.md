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

This increment has no registered restriction provider, physical eligibility query,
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
read. No migration is created in this increment. Recheck actual source/version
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
