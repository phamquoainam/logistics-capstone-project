# Orders restriction source for Destination Delivery Eligibility

Owner: Nam / Orders. Consumer: Hoàng OPS-09.a, then Triết DSP-01.
Policy authority: authenticated Owner approval **M3 OPS-09.a Destination Delivery
Eligibility Policy & Bounded Read Authority**, 04/12/2026.

Canonical policy: [Spec006 design](../../specs/006-order-shipment-parcel-contract/design.md#destination-delivery-eligibility-policy-v1).
Typed port: [DeliveryRestrictionReads](../../app/backend/src/main/java/com/elogistic/backend/orders/api/DeliveryRestrictionReads.java).

## Version 1 contract

`ORDERS_DELIVERY_RESTRICTIONS_1` supplies an exact existing
`StationParcelReads.Binding(parcelId, shipmentId)` and a complete Orders-only
restriction snapshot. Policy reference `M3-OPS09A-LOCAL-20261204`, version `1`.
No HTTP route or private Orders SQL is exposed to Dispatch.

`read(issuedAccess, binding, projection)` must compose on the same actual writable
READ_COMMITTED transaction/Connection, with current issued Operations exact-held
proof before/after projection and source-currentness through commit. `View`
expires outside its callback/thread/transaction. A provider must serialize its
current revision against restriction writers; a late unlocked SELECT is not a
concurrency protocol. The result never supplies custody or eligibility authority.

- `Available` contains exact binding, stable authoritative source reference,
  positive revision, policy reference/version and four non-null dispositions:
  restriction, hold, cancellation and Return.
- Each disposition is `CLEAR`, `BLOCKING` or `NOT_APPLICABLE`, with a compatible
  closed reason. `CLEAR` needs an authoritative complete source; N/A additionally
  needs the explicit applicable policy and enforceable service/environment scope.
- `Unavailable` carries a closed source/policy/incomplete/stale/outside-scope
  category. Missing row, NULL, unsupported or unknown facts never become CLEAR.
- Wrong/foreign binding or lost issued authority denies the whole read before
  disclosure. Dependency unavailability maps to existing unavailable/503 behavior.
- No owner/contact/address/price/financial/raw private payload is returned.

Dispatch independently verifies current final-Station receiving/custody/path,
required legs, discrepancy restrictions, terminal Delivery and assignment facts.
Only all applicable genuine sources can yield ELIGIBLE. This port alone cannot.
Assignment/release must recheck current sources in their owning transaction.

### Authorized empty-page availability

`readAvailability(issuedAccess, projection)` is the additive metadata-only
boundary for a genuine authorized physical page, including zero held bindings.
`AvailabilityView.result()` returns `SourceAvailable(schemaVersion, policy)` or
`SourceUnavailable(reason)`. It does not return a Parcel snapshot, source
revision, CLEAR disposition or combined eligibility. Bean presence is not an
attestation. Legacy providers without this implementation fail closed.

The caller must enter through the owning native Operations/site issuer and keep
its private authority/physical-resource checks through transaction completion.
The same writable READ_COMMITTED transaction, ConnectionHolder/Connection and
thread are required. The callback expires immediately after projection; it
cannot be retained or reused for a later read/write. No fake binding or held
Parcel is required for availability. Every nonempty row still requires the
existing exact-held `read` and all other owning eligibility predicates.

The provider checks activation, current compatible policy and the actual V69
source-column ABI/effective SELECT using a prepared zero-row query. An empty
source table can be available without establishing completeness for any
historical Parcel. Disabled/missing/incompatible/inaccessible source or policy
remains unavailable (whole-source503 at the eligibility boundary, including an
empty physical page). A historical missing revision remains per-row
SOURCE_INCOMPLETE/UNKNOWN. No record is initialized by either read.

Recheck authority/source before returning and retain the private source/policy
check through commit for an available result. That private commit check must not
reuse the issuer's already-expired public callback. The issuer retains its own
native authority/holder checks. No table, migration, ACL, policy, permission,
HTTP route, writer or target activation is added by this public-port extension.
An available Orders attestation alone does not justify HTTP200 empty: the
physical issuer and both current assignment/terminal owning sources must also
attest availability under their respective contracts.

## Provider and transaction protocol

The V69 implementation is `JdbcDeliveryRestrictionReads`, registered by the
Customer configuration. Exactly one metadata table is added. Existing runtime
has SELECT/INSERT only; no old ACL, role/membership or SDEF expansion. Every
INSERT takes the exact-Parcel exclusive advisory transaction lock in its INVOKER
guard; reads acquire the matching shared lock before querying current data.
Namespace: `orders.delivery_restriction_revision/v1:` plus canonical Parcel UUID;
PostgreSQL derives the key using `hashtextextended(...,0)`. The caller cannot
choose arbitrary lock keys. Batch consumers must lock distinct Parcel UUIDs in
PostgreSQL UUID order (canonical lowercase UUID string order), not Java's signed
UUID.compareTo order. Keep all locks through actual transaction completion.
The query budget defaults to5seconds (configured1..30); timeout/deadlock means
transaction rollback/unavailable, never clearance. Do not downgrade to snapshot
isolation or escape the live Connection/thread.

Only the original new Personal/Business Drop-off non-COD Booking receipt path
initializes revision1 with its genuine exact Parcel set. Same-transaction parent,
receipt/key/quote binding, immutable source identity and deferred complete-set
constraints are checked. Mandatory source failure rolls back the whole Booking.
Old-key replay never calls the initializer; historical missing source remains
SOURCE_INCOMPLETE, with no backfill. Future Hold/Cancel/Return mutations are not
activated. Their typed blocking dispositions are reader fixture coverage only.

Activation remains default-off via
`ARGOPOST_ORDERS_DELIVERY_RESTRICTIONS_ENABLED`, with explicit policy reference
and version. The accepted release activation catalog is
M3-OPS09A-LOCAL-20261204/version1 in LOCAL/TEST SANDBOX, never prod/production.
Unknown/inactive policy fails closed. Core reader/writer data is not bound to
synthetic actors/sites/cohorts. Schema readiness alone is not activation authority.

## Fresh-cohort Origin4 authority (19443 only)

Owner Nam approved the bounded Origin4 supplement in the authenticated execution
chat on05/12/2026, recorded in the existing [coordination thread](https://github.com/phamquoainam/logistics-capstone-project/pull/111#issuecomment-7407012152).
Only existing Ops `cf6bd55d-5362-444e-a3b8-8a890b24587a`, Origin SIM-DROP-A1
`4c69f3bc-e55e-44f0-a377-4c1bf92b112a`, target nam-m0-pricing-current/19443:
STATION_INTAKE, STATION_SORT_WRITE, STATION_MANIFEST_WRITE and
STATION_MANIFEST_SEAL, at most45minutes **within the existing shared cap43**.
This adds no actor/SYSTEM/DB authority or other target/window entitlement.
Use the existing current authorized SYSTEM HTTPS workflow only after required
CI, legal merge, ordered migrations, exact target/actor/site/cap and readiness
verification. Revoke only the temporary grants and relevant sessions immediately
after use/error, verify denial/count and preserve the existing actor/unrelated
grants and all business records/volumes. No automatic renewal. This authority
supports genuine fresh Booking-to-Seal cohorts, never historical CLEAR backfill;
Transport/Receiving/Assignment/Release/Delivery/POD authority remains separate.
The decision is not evidence of activation or producer acceptance.

## Readiness and remaining work

05/12 follow-up to [Hoang PR119 request](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7440970767):
metadata-only availability is implemented on `feature/orders-delivery-restrictions`
from actual develop965f628. Fifteen reader/negative unit cases, seventeen unchanged
restriction-consumer cases and24architecture checks PASS. One targeted PG18
Booking/source wrapper PASS (23.442s), including available empty storage without
initialization, unavailable policy/source, callback expiry and commit-time policy
invalidation; five lifecycle stages, exact test-resource absence and credential
audit PASS. Identity/Org/issued Operations Access are explicit fixtures. No
native zero-binding HTTP consumer or named19443 activation is claimed for this
extension. Required CI/legal integration/postmerge/consumer verification remain.
This is SOURCE_READY upon publication, not PRODUCER_READY or combined eligibility.

Historical initial V69 source checkpoint (superseded integration details retained):

SOURCE_READY on feature/orders-delivery-restrictions once this revision is
published; required CI and genuine producer acceptance remain pending. Fresh/upgrade V69 + exact ACL/old object/role/member
preservation PASS. Native HTTP Booking/PG scoped verification PASS for both
Personal/Business2-Parcels, replay, no historical initialization, rollback,
historical/foreign/invalid SQL denial, real persisted reads, live callback expiry,
shared/exclusive contention, policy invalidation before commit and bounded lock
timeout/deadlock recovery. Nine reader/config/negative unit cases plus24architecture
cases PASS; Identity/Org and
Operations Access in these cases are explicit fixtures. No real Browser or named
19443 native Operations acceptance, PRODUCER_READY or
M3/M4 DONE is claimed yet. Required CI, legal merge, current native consumer,
fresh genuine Personal/Business runtime and post-merge verification remain.

### Current Reroute Trip caller

`readForTrip(StationParcelRoutingReads.TripAccess,Binding,projection)` is the
additive exact-Parcel source read for a genuine Reroute Trip whose holder may now
be a Courier. See the [canonical protocol](../../specs/006-order-shipment-parcel-contract/design.md#orders-trip-restriction-read).
It reuses existing `View`, source/revision/policy/dispositions and shared advisory
lock. Legacy providers fail unavailable. Do not bridge through a no-op held proof;
the original held reader and availability attestation remain separate and intact.
Same writable physical READ_COMMITTED transaction/resource/thread/Connection,
pre/post issued current Trip binding and private source/policy commit checks are
mandatory. Dispatch retains its private Trip/authority/holder guards through
commit; Orders must not reuse an expired public callback then. Complete Seal-set
composition and ordered locks remain the consumer responsibility. No new source
facts, schema/ACL/policy/permission/HTTP/writer/target authority is introduced.
Genuine issued-Trip/PG/Reroute consumer verification is still required; boundary
fixtures alone do not prove physical acceptance or full producer readiness.
