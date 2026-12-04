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

## Readiness and remaining work

**CONTRACT_READY** only. The interface exists; there is no registered provider,
new source record, migration, grant or activation in this change. Existing Orders
records prove immutable Booking/Parcel association but cannot prove current
restriction completeness. The separate bounded storage proposal in Spec006 is
not yet an approved ACL/schema change. Until a genuine provider is verified,
consumers remain fail-closed. No SOURCE_READY/PRODUCER_READY or M3 DONE claim.

Genuine eligible Personal/Business, blocking/missing/stale/NULL source, wrong
binding/current scope, concurrent invalidation/rollback and no business mutation
must be verified with actual source persistence before producer acceptance.
