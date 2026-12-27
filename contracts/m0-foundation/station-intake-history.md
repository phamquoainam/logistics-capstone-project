# OPS-02.b — current actor initial intake receipt

### SERVICE-DB-1 · isolated PostgreSQL TEST

With `Accept: application/vnd.argopost.station-cargo.v2+json`, the Operator
shipment view identifies the booked service from the original tariff edition.
For ECO and EXPRESS, `POST /api/v1/ops/sites/{siteId}/shipments/{id}/acceptance`
requires `measurements` alongside `scanIds` and `inspection`. Supply exactly
one object per scanned parcel, with `scanId` and positive integer `weightGrams`,
`lengthMm`, `widthMm`, `heightMm`. A change of chargeable 500 g band blocks
acceptance. A successful acceptance binds the measurements to its receipt and
custody in the same transaction. Reuse the original key and identical facts
for recovery. The service deadline `firstAttemptDue` requires complete intake
evidence. STANDARD retains its existing input. The receipt lookup below is unchanged.

### Receipt lookup

This additive LOCAL/TEST read completes the existing S1 initial Station intake
consumer. It uses the accepted M0-v1 OPERATIONS session and existing SITE_READ +
STATION_INTAKE assignments. It does not activate the broader blocked spec011
walk-in/transfer/Courier contract or introduce another custody engine.

`GET /api/v1/ops/sites/{siteId}/shipments/{id}/intake-receipt` has no query or body.
The response is `{shipmentId, stationCode, acceptance}`. `acceptance` is null when
the current actor has no initial acceptance at this exact site, including an
acceptance performed by another actor. No foreign actor or receipt is disclosed.
Otherwise it contains the stored `{receipt, actorId, occurredAt, parcels}`;
`receipt` retains the existing ACCEPT/COMMITTED/targetId/shipmentId shape and each
parcel contains `{parcelId, scanId, stationCode}`. Items are ordered by parcel UUID,
limited to the authoritative exact set of one to five parcels.

Workflow uses the existing current issued admission, physical local transaction,
organization eligibility lock, route coverage and UNPAID policy. Dispatch rechecks
current effective Station/site assignments before and after reading its own
acceptance, command receipt and immutable custody rows, matching the Orders public
carrier cargo. A missing or inconsistent stored binding fails closed; a handling
state alone never manufactures a receipt. No business facts, audit, receipt,
holder, assignment or tracking event are written by this read. Existing session
bookkeeping remains owned by Identity. There is no new migration or permission.

The existing Ops screen restores this evidence on reload or barcode lookup of an
already accepted shipment. It shows the actual receipt, own actor display name,
site and recorded time alongside the existing parcel/event view. URL values are
navigation hints only; tokens and operation keys remain absent from storage and
URLs. Errors use manual source reload and never repeat Acceptance. The legacy
Customer-carried Station surface retains its old contract and is not silently
treated as the new OPS producer.

Status codes follow the current Ops conventions: 200 read (including null),
400 invalid input/query/body, 401 invalid/wrong-purpose session, 403 unavailable
current site authority/policy, 404 cargo outside current site, 503 unavailable or
inconsistent source. Fixed no-store/nosniff/no-referrer transport headers remain.
The existing receipt-by-key and closed station-cargo v2 DTO stay unchanged.

This initial-intake projection does not claim a generic current-holder history
after Transfer, Hub, Courier or Return. Those parent OPS-02 transitions and genuine
Business intake acceptance remain subject to their existing producer dependencies.
