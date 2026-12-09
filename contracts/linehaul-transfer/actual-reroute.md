# Actual Network Reroute â€” accepted SOURCE/TEST implementation binding

Owner Nam accepted the exact original bb5 artifact in
[PR138/7531370377](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7531370377).
Original SHA256: `bb5f6c32c72eee9f2b65416db04d3be7f88f5adfbf81f861aecedb6c089a06dc`.
The original proposal bytes/history are unchanged. This branch starts at composed
ba95686c; latest actual develop is4d3c7a0e (CUS02 test-only merge; canonical instructions unchanged). This is one remaining BC240/CORE increment,
not a physical reroute activation or full CUR06/M3/M4 completion.

## Fixed accepted boundaries

One finite `TRANSFER_REROUTE` action with exact affected-Site READ/TRANSFER authority;
three Dispatch-private policy/revision/item tables; seven nullable proof references;
four generated legacy destination columns with guarded composite FKs; exactly two
additional closed Runtime EXECUTEs:

- `dispatch.linehaul_reroute_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)` â€” CONTEXT/HISTORY/COMMAND.
- `dispatch.linehaul_reroute_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,TEXT,JSONB)` â€” APPROVE.

Owner-only `configure_local_reroute_policy(TEXT,BIGINT,TEXT,TIMESTAMPTZ)` uses the
existing NOLOGIN owner/explicit LOCAL/TEST/CAS. Empty/default-OFF. Approved profile
NETWORK_REROUTE_LOCAL_V1 bounds continuation paths to4links and the exact set to200
Parcels. No shared migration/policy/grant/window/renewal/cap43/Production action.
No version is reserved or migration created by this wire increment.

Allowed ASSIGNED/HANDOVER_CONFIRMED/IN_TRANSIT before ANY ARRIVE/Receiving scan.
The genuine current-assignment Driver report is the basis. Same original Trip,
Seal/exact cargo, assignment and booked facts; a versioned routing amendment and
ordinary Trip revision; no custody or physical event from approval. Currentness
must hold through the actual transaction commit, including Network/Orders/current
holder/assignment/IAM/policy and every affected Site. Missing source is unavailable.
Original keys replay the immutable original result; changed intent conflicts,
stale version fails, unknown404 never means permission to create a replacement.
Policy expiry blocks new approval, never reverts a recorded effective destination.

## Consumer wire increment

[effective-route.schema.json](effective-route.schema.json) and the public
`LinehaulEffectiveRoute` record define an explicit LINEHAUL_EFFECTIVE_ROUTE_2.
ORIGINAL has routeVersion0/null revision/NOT_CAPTURED/empty continuation: only the
already captured original direct leg is known; an empty continuation makes no
claim that a complete future journey is absent. REROUTED has a real positive
revision, effective direct leg and approved continuation plans. A later approved
amendment may return to the original next receiver; it remains REROUTED/versioned.
No original/effective destination may be substituted on failed source reads.

The immutable original destination is the original NEXT receiver, possibly a Hub,
not a Customer-booked final Station. Native shows the effective destination/path
and proof version; actual transport/Receiving still requires its existing current
permission, assignment, exact set, state and matching route proof. Old unrepresentable
views fail503 before paging, rather than dropping the amendment or returning an
apparently checked empty result. Original receipts/history keep their original
view. Exact transport/handover/Receiving command views/adapter wiring follow in
the implementation increment; this file does not claim those endpoints exist.

`LinehaulRoutingOccurrence` is a separate LINEHAUL_ROUTING_OCCURRENCE_1 with only
LINEHAUL_REROUTE_APPROVED metadata, original event/Shipment/Parcel/Trip IDs and route
revision/version. No movement ID, Driver/Ops reason/actor, PII or physical milestone.
`LinehaulOccurrences.readRouting/forShipmentRouting/findRouting` have fail-closed
Unavailable defaults, so old providers cannot invent a checked empty feed.
Implementation uses closed FEED_ROUTING/SHIPMENT_ROUTING/EVENT_ROUTING modes on the
EXISTING five-argument `linehaul_occurrences_read`, with a separate checkpoint.
No additional Runtime EXECUTE or new notification/disclosure permission.

The private item table can group the exact approved Parcels per Shipment (one row
per revision/Shipment), with one stable event ID/position for that group. This
keeps metadata indexed and idempotent within the accepted three-table scope;
no fourth outbox or physical event is fabricated. Exact immutable group/cargo
binding, sequence/commit ordering and indexed FEED/SHIPMENT/EVENT need PG tests.

Wire shape alone proves no authority. Owning adapters/consumers must check distinct
IDs/versions, full exact sets, path continuity/no cycles, original-final binding,
policy limits/current Network, and whole-source availability. The public values
are data, not live issued transaction/custody proofs.

## Actual source seams being resolved with Nam

[Concrete focused request](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7542789738).
Existing Orders Routing has booked destination AREA and original origin dropOff;
no finalStationId is persisted there. An original Hub receiver cannot be called
that final Station. Clarify/reuse the genuine original carrier plan/final binding
before validating an alternate continuation; do not invent a booked Station fact.

Nam acknowledged this seam and is implementing additive
`bookedForTrip(TripAccess,List<Binding>)`: the same eight immutable booked routing
fields, without historical handlingVersion; exact ordered batches of100 with
whole-read failure and the separate default-OFF reroute gate. Hoang issues the
actual proof. No source-ready Orders SHA has been handed off yet.

Existing StationParcelRoutingReads.get uses current-held-at-Site Inventory proof.
HANDOVER_CONFIRMED/IN_TRANSIT need a genuine issued current-Trip/exact-set/actual
holder routing reader, rather than a no-op requireHeld. Reuse delivered immutable
Routing/booked-service/current-delivery outputs; coordinate only that missing
caller binding. No private Orders SQL, duplicate engine or permissions expansion.

## Remaining acceptance

Fresh/populated upgrade with every prior checksum/data/ACL preserved; NULL and
FK bypass rejection; actual role/effective grants/default-OFF policy; positive
same-record alternate receiving and onward original-final route; currentness,
revoke/expiry, approval-vs-ARRIVE/Receiving and competing approval races; late
source/audit rollback; original-key recovery/replay; real Ops/Native/API/PG,
required changed-head CI/protected merge/postmerge. Wire compilation/fixtures
alone are not SOURCE_READY producer or FullDoD. No target action follows.
