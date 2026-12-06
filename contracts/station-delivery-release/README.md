# OPS-09.b actual Station release — accepted source/test LOCAL/TEST

Owner Hoang explicitly approved this exact bounded delta in chat on 2026-12-06: “Chốt source/test LOCAL/TEST đúng delta”. Approval is source/test only; shared-target deployment, grants and windows remain excluded. Migration ordering is coordinated in the existing PR124/131 comments, not inferred from this contract.
Base: M3 PR119/82d7b9c9 + assignment PR131/ea9a0ca4, keeping V71 and V72 separately coordinated.

## Existing facts retained

Hoang owns actual release/custody; Triet owns Dispatcher/Native UI and Delivery assignment.
The existing DeliveryAssignments detail/courierDetail issues the whole immutable assignment ID/version/Site/Courier/Parcel+Shipment set. Orders owns immutable labels and restriction/terminal facts. Candidate discovery is not release authority.
Existing pilot_custody, custody_movement/items and station_command_receipt/audit stay the only custody/history/receipt stores. No fake Trip, Seal, second holder table or mutable copied assignment.

## Accepted authorization increment

Policy reference M4-STATION-DELIVERY-RELEASE-LOCAL-20261206/version1. Two finite exact-Site action codes: DELIVERY_RELEASE for native OPERATIONS; DELIVERY_LOAD_CONFIRM for native COURIER. Both still require SITE_READ and DELIVERY_ASSIGNMENT_READ at that Station. Courier must be the current assigned Courier; Ops and Courier are distinct current native actors, original purpose/session/credential version/environment. No role label implies a grant.
Source/test LOCAL/TEST only, default OFF, current accepted assignment/source policies and current approved environment required. No principal/role/login/membership or shared-target grant, migration application, flag/window activation, Production, Finance, attempt/POD mutation.

## Accepted storage increment

Two new private append-only Dispatch tables: delivery_release_scan and delivery_release_confirmation. Each carries genuine assignment ID/version, Site/environment, exact actor/session/security version, command key/receipt/audit provenance. Scans bind Parcel+Shipment/current custody version and canonical original barcode. Confirmation binds the complete current assignment set, exact own scan IDs and actual side; Courier gives its explicit load-confirmed attestation. No partial release.

Extend existing custody_movement with four nullable typed-cause columns: delivery_assignment_id, delivery_assignment_version, release_ops_confirmation_id, release_courier_confirmation_id. Add movement_kind STATION_DELIVERY_RELEASE. Only this cause may have NULL trip_id/trip_version/linehaul assignment_id/linehaul confirmation IDs; all existing linehaul rows/causes keep their original NOT-NULL-equivalent checks/FKs and semantics. New cause references current genuine delivery assignment and the two release confirmations, one complete movement per assignment version, same Site/Courier. Reuse custody_movement_item and its previous+1 version/unique-current-holder keys. No new pilot_custody columns.

Forward-only extension of existing typed-cause/current-holder/deferred completion guards and receipt operation-to-permission checks. Preserve the old OUTBOUND_HANDOVER and DESTINATION_RECEIVING branches byte-for-byte semantically and every applied migration checksum/old ACL. Runtime gets no direct access to the two new private tables or existing custody private DML. No existing private-table grant or cross-domain private read added.

## Exact four proposed Runtime EXECUTEs

All SECURITY DEFINER under the existing Dispatch NOLOGIN owner, fixed pg_catalog search_path, PUBLIC denied. Reuse existing private Identity native Ops/Courier session-bound helpers and driver truth; no new Identity bridge or grant.

- dispatch.delivery_release_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)
- dispatch.delivery_release_courier_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB)
- dispatch.delivery_release_ops_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,JSONB)
- dispatch.delivery_release_courier_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,TEXT,JSONB)

Read modes are closed DETAIL/COMMAND/REPLAY, with required assignment reference for DETAIL and exact original-key/input recovery. Command operations are closed SCAN/CONFIRM. Native IDs come exclusively from admission. Closed fields, typed bounded body, canonical hash and exact idempotency key; no generic arbitrary action/SQL/session setter.
Only Ops CONFIRM may finalize after its current exact scans plus an already committed current assigned-Courier confirmation and all revalidation. Courier confirmation alone never moves custody. On finalization write the movement/items, update existing holder, persist one original receipt/audit atomically. Confirm response/reload exposes actual movement ID and whole released set, not an inferred delivery status.

## Java/HTTP and source/currentness

Dispatch StationDeliveryRelease is the public write/read port. Workflow coordinates existing public Orders routing/restriction/terminal/immutable-label and DeliveryAssignments capabilities. Discover the assignment reference first, then revalidate the whole unchanged reference under original native transaction: Identity -> registry/physical/Orders -> terminal -> assignment Site/ID/per-Parcel locks. No physical/terminal locks acquired inside an already issued assignment read callback.

Introduce a write-owned pending physical capability retaining the expected new state after its own release. Do not retain the old DestinationDeliveryFacts current-held view through an intentional custody transition or weaken that read contract. All source/session/grants, connection/holder/thread and assignment expected version stay current through private commit; unavailable source stays unavailable and delivered/conflicting assignment denies all writes.

Proposed closed HTTP: GET/POST scans/POST confirm on /api/v1/ops/sites/{siteId}/delivery-assignments/{assignmentId}/release and equivalent own-current /api/v1/courier/delivery-assignments/{assignmentId}/release. Command endpoints require original Idempotency-Key and current assignment version. Hoang supplies genuine Ops panel; Triet consumes public wire in Native camera/manual confirmation. Nothing starts Delivery or emits POD from assignment/release alone.

## Required verification before runtime readiness

Fresh Personal+Business same-target loads; 1-of-N/extra/wrong/duplicate scans; same-party/incomplete confirmations; expired/revoked/disabled/foreign-Site/native purpose; stale/reassigned/revoked assignment and custody changes; unavailable/terminal source; resource/connection/thread substitution and callback expiry; real expiry through commit; original retry/response-loss recovery and changed-key payload; concurrent finalization/assignment mutation; audit failure rollback; fresh+upgrade old ACL/checksums/causes preserved; exactly four new runtime EXECUTEs and zero new private Runtime DML. Genuine Web/Native/HTTPS/PG release and receipt reload, required exact-HEAD CI, legal merge/postmerge remain mandatory later under a separately approved target/window.

## Readiness

CONTRACT_READY / implementation in progress on feature/ops-09-release. The separate release approval covers exactly this write delta. Scoped source tests, genuine integration, exact-HEAD CI, ordinary merge and postmerge remain required; no runtime-ready or parent-DONE claim. A forward compatibility fragment outside Flyway may be verified on isolated disposable PostgreSQL before the coordinated complete release migration is assembled. No shared-target schema/grant/flag/window action is authorized.


## First verified bounded output

`contracts/identity-access/station-release-native-permissions.sql` extends only
the existing Workforce/Network engine with the two accepted codes. It remains
outside Flyway until the single coordinated forward release migration is ready.
Java public ABI: `dispatch.api.StationDeliveryRelease`; planned HTTP schema:
[`station-delivery-release.yaml`](../openapi/station-delivery-release.yaml).
31 scoped Java/real-IAM-PG/architecture cases PASS, source unchanged, zero skips.
This verifies IAM compatibility/contract boundaries only. Actual release SQL,
JDBC/workflow, Web/Native and same-target acceptance remain unimplemented here.
