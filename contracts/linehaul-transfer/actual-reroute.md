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
The wire-only checkpoint reserved no migration. Subsequent actual inventory of167
remote heads found noV77+; Hoang announced forwardV77 ownership in
[the existing coordination thread](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7542789738).
No migration is created or applied by the current retained-reader increment.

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

## Accepted Carrier-planned Final and actual Orders source

Owner Nam explicitly accepted `OWNER-ACTUAL-REROUTE-PLANNED-FINAL-20261209` in
[PR138/7531370377](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7531370377),
refining exact accepted bb5 SOURCE/TEST only. Before the FIRST reroute,
authoritative Network must uniquely verify the Final Station in the immutable
booked destination AREA through the original continuation. Freeze that genuine
Carrier-planned Final and exact original source versions in the already-approved
route proof. Every alternative must lead back to that SAME Final. Missing or
ambiguous source fails closed. Do not label it Customer-booked Station or rewrite
booked AREA/service/pricing facts. The original next receiver may be a Hub and
original dropOff is the origin Station; neither may stand in for Final.

Nam delivered PR147/ca9b07a9c61d59d30dc5a59c44de5e85c99c4ac1 and it was normally
consumed at137cc6e. `bookedForTrip(TripAccess,List<Binding>)` returns eight immutable
booked fields, excluding historical S1 handlingVersion; exact ordered batches of100
fail as a whole. The complete Seal set must be assembled/verified by the consumer;
the batch bound never implies a checked complete load. Existing Inventory holding
semantics and historical-service provider remain unchanged. No duplicate Orders
reader, no-op requireHeld or expected-transfer label proof is introduced.

The actual issuer remains owning Dispatch: exact OPS TRANSFER_REROUTE and affected
Site authority, current Trip/assignment/Seal/exact Parcel+Shipment/causal holder,
ASSIGNED/HANDOVER_CONFIRMED/IN_TRANSIT and no ARRIVE/Receiving. Orders' two methods
requireCurrent(resource)/requireTripBinding(binding) must bridge that issued live
proof on the same physical READ_COMMITTED thread/connection. Pre-write callbacks
expire before legitimate mutation; owning locks/recorded checks survive through
commit, without comparing the old Trip version against its own intended update.
The ASSIGNED read-issuer/Orders consumer is genuinely verified below; approval and physical acceptance remain.

## Retained routing adapter increment

The existing `JdbcLinehaulOccurrences` now implements the three closed routing
modes through the same existing five-argument function. Its old constructors keep
routing disabled. Explicit `shipping.pilot.linehaul-routing-source-enabled` defaults
to false; activation requires matching LOCAL/TEST binding, SANDBOX and actual
customer/identity/postgres profiles with no prod/production profile. This retained
read flag is independent of physical writer/Native feature flags: stopping a writer
cannot erase a committed routing decision. The future owner SQL must verify real
catalog/accepted retained-source readiness even for an empty page; policy expiry
blocks new approval without reverting approved history.

Strict routing-only decoding checks the explicit version/type, safe IDs/versions,
exact distinct nonempty Parcel lists, event/group uniqueness, monotonic positions,
closed paging and exact EVENT/SHIPMENT selectors. It rejects scalar coercion,
float-to-integer conversion, missing/null fields, unknown physical or private actor/
reason fields, duplicate JSON and trailing content. Original physical V1/LifecycleV2
parser/gates/shapes remain intact. Same joined RC connection/resource and current
transaction are checked around owner SQL; missing function/schema, replacement,
late isolation change and database errors are unavailable with no private cause.

Current scoped verification:61Java cases PASS0skip (original physical source,
new8routing adapter+2configuration, Nam immutable reader/config and Architecture);
5required-catalogue guards PASS0skip, including missing/renamed/failed/errored/skipped
denial. Counts are additive:Identity573 unchanged, H21407+17allowed and PG2097+5allowed
are reviewed expectations, not full fresh suite execution. Four strict schema
groups/six definitions and Java serialized wire fixtures are reused unchanged.
The routing modes/storage producer are NOT implemented in SQL yet, so absence
remains UNAVAILABLE. No genuine routing approval or retained event has been claimed.

## Current Network source extension

The existing `StationNetworkRoutes` port and `JdbcStationNetworkRoutes` adapter now
supply `originalContinuation` and `alternateContinuation`, with no second route or
Transport engine. Old implementations/default constructors stay unavailable for
these methods. The independent reroute write-source gate is default OFF, requires
bound LOCAL/TEST/SANDBOX + Operations + postgres/non-production and does not enable
Inventory/Sorting/Coverage writes.

`RerouteAccess` must be issued from the actual current Trip/assignment/Seal/exact
Parcel+Shipment/causal holder and exact finite affected-Site scope. Its current
physical connection/resource/owner thread and writable READ_COMMITTED transaction
are checked before/after queries and proof calls. No actor/permission is inferred
from IDs or a caller-supplied no-op callback. The current read issuer and private commit checks are implemented below.
Approval-specific source joining/recorded completion remain to be implemented.

Before first approval, original source traversal starts at the immutable original
next receiver, considers only current eligible registered links in the verified
booked tuple, and verifies a unique reachable Final Station in the booked AREA.
Multiple valid paths converging to the SAME Final are allowed; distinct Finals,
missing/ineligible source or no policy-bounded continuation are unavailable. A
returned path is a deterministic **source witness**, not an automatic choice of a
future Manifest/Trip. Even a zero-link original continuation returns the actual
current Final Site version; it never reuses a guessed old destination version.

The proposed alternate is an explicit direct link from the actual Trip origin,
followed by up to the accepted policy's four continuation links to that frozen
Final. Every current link/Site version, booked dataset/service/origin-area/dropOff
and physical endpoint/capability/time window is checked. Current Hub area remains
separate from immutable booked origin area. Paths cannot repeat a link/Site, revisit
an owning actual visited Site, disconnect, transit through a Station or terminate
at an unverified Hub/wrong Final. Witnesses and plans are immutable data, never
physical arrival/Receiving/custody or a complete-Load attestation. Owning workflow
must verify the whole Seal set and group only exactly equal booked routing tuples.

Actual scoped verification:40Java PASS0skip (14Network including the original6,
2new configuration and24Architecture),3catalogue guards PASS0skip/7.949s. Tests
cover source immutability/current versions, converging versus distinct Finals,
zero-hop Final version, loops/visited/disconnected/over-bound/stale selection,
future/latest/expired registry revisions, receiving capability, exact scope,
read-only/wrong isolation/late revocation/resource-state change, default-OFF and
private SQL failure. This is compiled JDBC/H2/Architecture component evidence,
not genuine issued-Trip/Reroute/PostgreSQL/Native acceptance. Existing61 source
cases remain their exact prior verification; they were not freshly rerun here.
Reviewed counts are now H21417+17allowed/PG2107+5allowed, Identity573 unchanged.

## Issued Trip context and Orders consumer

SOURCE_READY for this **read-source phase only**, under the accepted bb5 scope.
Frozen V77 adds the three private tables, seven nullable references and guarded
original/approved destination bindings; V78 adds the finite Ops TRANSFER_REROUTE
action and exactly **one** of the accepted two Runtime EXECUTEs:
`dispatch.linehaul_reroute_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)`.
Its closed modes are CONTEXT/HISTORY/COMMAND. Helpers remain private; no new role,
membership, Identity bridge, private-table Runtime DML or policy seed is added.
The second approval command, approval operation and routing SQL feed are not ready.

`LinehaulReroutes.context` issues a synchronous TripView from genuine current Ops
session/credential/exact-Site authority, current Trip/assignment/Driver report,
sealed exact Parcel+Shipment set and current causal holder. Native SQL admits only
ASSIGNED/HANDOVER_CONFIRMED/IN_TRANSIT before any ARRIVE/Receiving. Original Trip
route/history stay immutable; explicit LINEHAUL_EFFECTIVE_ROUTE_2 carries the
current route. The source captures actual visited custody Sites and a cargo
revision, not historical S1 handling or delivery eligibility. Default-OFF LOCAL/TEST
configuration, actual writable RC resource/connection/thread, callback expiry and
private native checks through commit are mandatory. OpsAccess deliberately does
not inherit Inventory requireHeld. Values returned from a closed view grant no
authority. Later approval must close its pre-write source phase before legitimate
mutation and retain separate recorded completion checks.

`LinehaulRerouteSources` bridges only that actual issued TripView into Nam's exact
1c97cbf4 `bookedForTrip` and `readForTrip`. It assembles the whole Seal load with
ordered batches of at most100 and acquires restriction reads in unsigned PG UUID
order. Missing/foreign/incomplete/policy-unavailable source denies preparation;
any actual blocking restriction/hold/cancellation/return denies the whole load.
No missing source becomes CLEAR; no returned snapshot authorizes approval or
transfers custody. Network original/alternate continuation joining remains in the
future approval phase, with the already accepted frozen Carrier-planned Final.

Actual scoped verification: **21 Java PASS0skip** (6native adapter boundaries,
3whole-load join boundaries,11selected Architecture,1genuine PG consumer case).
The actual HTTPS Customer/Operations browser creates the upstream Booking/Intake;
existing genuine Sort/Seal/Planning and Native Ops admission continue the SAME
records into the closed source and actual Orders readers. Both exact Parcels are
SITE-held/ASSIGNED;19commercial/physical table digests stay unchanged. Missing
restriction policy is unavailable, unknown report/wrong origin anchor404. Receiver
capability is genuinely configured through existing Network commands before work;
Workforce and report-currentness guards are not relaxed to fit a fixture.
Proof `27092c7867a8467940b923266f950d865ac0b97207410a57a11397e46d480005`.

Two additional actual PG cases verify cold76-script stream throughV78, validation,
explicit version list and exact table ownership including219canonical-owner tables;
proof `6d2259ca9c0cd279050fa51149b6241094e17c8feea7d22bad0529db4c59e16c`.
Both executions have five-stage lifecycle, actual owned PG/Ryuk/volume/run-label
absence and canonical credential audit PASS. All285Linux CI guards PASS0skip;
old FAILs are retained separately. Reviewed totals1433H2+17allowed/2124PG+5allowed,
Identity574 are expectations, not executed full-suite totals. Portable exact76
resource/filename/ownership/header/no-auto-account gates remain strict.

This is not packaged-JAR Reroute approval, Courier-held phase, alternate receiving,
installed Native, shared target, full Task/Milestone or merge/postmerge acceptance.
No named5743/19443 apply/policy/grant/window, auto-renew or Production action follows.
Source/CI/README synchronization is pending normal integration.

## Remaining acceptance

Fresh/populated upgrade with every prior checksum/data/ACL preserved; NULL and
FK bypass rejection; actual role/effective grants/default-OFF policy; positive
same-record alternate receiving and onward original-final route; currentness,
revoke/expiry, approval-vs-ARRIVE/Receiving and competing approval races; late
source/audit rollback; original-key recovery/replay; real Ops/Native/API/PG,
required changed-head CI/protected merge/postmerge. Wire compilation/fixtures
alone are not SOURCE_READY producer or FullDoD. No target action follows.

<a id="whole-load-network-plan-20261209"></a>
## Whole-load current Network source preparation

The existing LinehaulRerouteSources now joins the actual Network source in the
same issued Trip callback. plan(...) reuses Ops native admission/context, all
immutable bookedForTrip batches and every owning restriction result; it returns
read-only Plan/ShipmentPlan data, never approval or custody authority. Selections
must cover every Shipment exactly once and every Parcel is verified. All booked
routing values within one Shipment must agree before any Network representative
can be accepted. The actual provider is called for each Parcel, not one assumed
representative for an unchecked load.

Before first reroute, originalContinuation uniquely verifies the Carrier-planned
Final in the booked AREA; exact original Site/link versions are retained. Every
explicit alternate must reach that same Final, match every selected link/version,
remain connected without revisiting physical history, and use ONE common new
effective direct leg for the whole sealed load. A no-op destination is denied.
Later plans retain the previously frozen Final and historical original witness
verbatim; the current alternate must still validate to that same Site. Current
Network facts do not overwrite the old witness. Missing/inconsistent source or
late Trip change denies the whole plan; no partial result/empty/CLEAR fallback.
All Network access delegates the genuine original Trip resource/Parcel/Site proof.

Actual evidence: eight additive source-unit cases, including complete200-Parcels,
second-Parcel unavailability, inconsistent booked/Final data, stale/disconnected
selection, differing direct legs, retained history and late Trip change.11source
cases PASS0skip;33 unchanged component/Architecture cases retain their compatible
PASS, exact44identity union across two executions, not one new44case run. Original
mock-setup failures remain retained. Qualification SHA256
0e2710058ca449328d3e47b08613b1abd1f50c533f37b64d9a61e6cc83cb8545.

One genuine PG18 case PASS0skip/257.677s on the SAME Customer HTTPS Booking/Intake
then Sort/Seal/ASSIGNED Trip. Real Admin Network commands create original Hub to
Final and origin to alternate Hub to the SAME Final after the original Trip;
no direct business DML. Actual Ops+Orders+Network source composition verifies all
two original Site-held Parcels, current exact-site access, original Hub distinct
from Final, immutable versions and selected stale-link denial. All19physical/
commercial digests stay unchanged, zero reroute approval/item rows. Exact stages,
actual owned PG/Ryuk/volume/run-label absence and credential privacy PASS; proof
264c6cbdef841ea11287e1a50e879bbfa66e94d697bd6a1ed55c249363ede5cb.

Normal SDKfeee consumption retains both independently added PG cases: composed
Identity575, H21441+17allowed/PG2133+5allowed. The first full287Linux guard run
reported281PASS/6count failures after the merge (both parents independently used
574); change only those six expected counts to575, then all11affected inventory/
total guards PASS. Other source inputs are byte-identical. This is compatible
reused coverage, not a new full287GREEN execution or weakened identity/skip rule.

No migration, function/EXECUTE, action, scope, policy or target delta in this
preparation. Frozen77/78bytes remain exact. ApprovalRPC2, atomic recorded completion,
Driver new-end phase prerequisites, route-aware actual physical consumers/routing
feed, Ops/Native UI, full scope/required current CI/legalmerge/postmerge remain.
Named19443/5743 remain CLOSED/cap43 unchanged. No full Reroute/CUR06/M3/M4 claim.

<a id="nam151-consumer-integrated-20261209"></a>
### Nam151 integrated Personal completion on V77/V78

Normally consumed exact46dd337db6d0e9286674986f6a045256518e06f7 atb9e41210.
Keep genuine V73-to-V74-to-V75 upgrades/checksum prefixes, then require pending
exactly[76,77,78]/three canonical resources and unchanged latest validation.
Storage/action guards add only reviewed77/78; pinnedV74/fresh71script equality,
every old ACL/data/checksum/currentness/physical/replay assertion remain exact.

Actual composed-source PG18: Personal completion339.727s, original released-record
Source/Test TLS HTTP consumer301.413s and canonical storage/history19.870s -- all
3PASS0skip. Both genuine browser upstreams PASS. Exact five-stage lifecycle,
actual owned PG/Ryuk/volume/run-label absence, all registered credential audits,
consumed preparation and private key/settings/handle retirement PASS. Qualified
consumer proof SHA256 b4342ec24807eeb02fd0660636b5f7302b8242f2571a6244c3275711e13a7b10.
Main/SQL/Web/API-client/CI bytes equal tested Network increment8926. This is Root
consumer verification, distinct from Nam's two-case proof661b101a; not a full Main
JAR/installed Android/shared-target acceptance. No further Nam Personal producer
or duplicate implementation/Owner approval is missing.

Owning PR138 now publishes the SAME46 source; Root independently content-qualified
its actual5/6 hosted checks: H21390+17allowed,Architecture24,287guards,Mobile150+
29trust,Portable74CRCs/restart/23browser. Proofd2212f844863e48465657dac0adeb9b1fab47a988fc830b2a3de204285c696da;
remaining exact46 PG is separate. Old reroute000595 CI remains only for000595,
never current-result proof. ApprovalRPC2/physical/Native/fullscope/current-head
requiredCI/legalmerge/postmerge remain. Named5743/19443 CLOSED/cap43 unchanged.


<a id="approval-rpc2-canonical-v79-20261209"></a>
## Approval RPC2 and retained routing producer — 2026-12-09

This increment supplies the accepted second closed Runtime RPC, using the existing
three private V77 tables, seven proof references and four generated destination
bindings. V79 adds no table, column, role, membership, account or private Runtime
DML. Its runtime SQL statements are byte-identical after the first comment and trailing
empty-line normalization to qualified
candidate e78de674ed7728a0165cb1ecbb632ff910350e29e3542b45aaba9ce4122285a9.
Canonical V79 SHA256 is
`f7634964a6c3ba9343173c4e2148c3c305dd47a6f3d6883d536b509145a70246`.
Frozen V77/V78 bytes remain unchanged. Fresh inventory is exactly77 migration
resources through79; pinned historical streams remain pinned.

The existing public `LinehaulReroutes` port now has approve/recover/history and the
owning workflow has `approve`. Command carries exact Trip/report/assignment/
Manifest/Seal/routing/cargo expected versions, a reason and selected links for
EVERY Shipment. The original key is a separate method argument. Actor/session/
security/request metadata comes only from issued admission. Preparation is built
inside the genuine native pre-write callback from actual Orders booked/restriction
and whole-load Network source, never from HTTP-supplied currentness claims.

`dispatch.linehaul_reroute_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,TEXT,JSONB)` has
exactly APPROVE; the envelope contains requestId/command/preparation. Existing
seven-argument read RPC keeps CONTEXT/HISTORY/COMMAND. There are exactly TWO
Runtime EXECUTEs across reroute functions. All helpers and the existing owner-only
policy configurator remain unavailable to Runtime. No policy is seeded by V79;
default flags/environment admission stay closed.

A successful Ops Result contains command, immutable-original Trip projection,
explicit effectiveRoute, revision and receipt. Revision includes its immutable
Policy snapshot/version/expiry. Trip and route versions advance once; original
Manifest, Seal, assignment, booked AREA/service/pricing, Carrier-planned Final,
original witness, custody, physical events and original report/SLA remain intact.
Approval requires real new-end Driver read AND phase permission; ASSIGNED needs
LINEHAUL_HANDOVER, HANDOVER_CONFIRMED/IN_TRANSIT need LINEHAUL_TRANSPORT. It never
grants permissions or transfers custody. Current native source must still have no
ARRIVE/Receiving. The complete selected alternate reaches the same frozen Final.

The pre-write capability closes before mutation; old Trip snapshots never become
post-write completion guards. Native recorded proof is scoped to the same physical
READ_COMMITTED transaction, owner thread, actor/session/security/request and original
key, expires after its callback, and keeps private checks through commit. Original
key lookup uses a bounded JDBC savepoint for the expected SQL404, so absence does
not leave PostgreSQL in an aborted transaction. Other failures never become absence.
SQL read/validation alone uses an EXCEPTION subtransaction; all business rows use
the actual root transaction XID. Mandatory receipt/audit/deferred xmin/source/policy
completion checks are retained. Replay skips new preparation, rejects changed
original intent, and original actor/affected-Site current authority is rechecked.

After commit, existing five-argument occurrence RPC supports the already published
FEED_ROUTING/SHIPMENT_ROUTING/EVENT_ROUTING modes. It returns only the strict11field
LINEHAUL_ROUTING_OCCURRENCE_1 metadata, stable per-Shipment event/position and exact
Parcel set; excludes the caller's own uncommitted row; uses indexed selectors and
one-statement lookahead. Environment/catalog/accepted retained-source readiness is
required even for an empty page. Expired approval policy blocks new approval but
never removes retained receipt/history/routing metadata. No movement, money, POD,
Actor or reason is emitted. The existing admitted Network open-work bridge retains
its owner/signature/ACL/old predicates and also protects current reroute receiver/
continuation Sites while the Trip is open, including after policy shutdown.

Actual verification:14native adapter +11workflow source +11Architecture cases PASS
(36total,0skip); canonical fresh/78-to79 upgrade/checksum-marker/owners/Runtime ACL
4PG PASS (proof88a83b633ce58454e32a8a1ed88a94a30d2e4b18ea4c32474ddb1a9dedf73c08).
Genuine same-cohort Booking/Intake/Sort/Seal/ASSIGNED Trip/Ops/Orders/Network canonical
Flyway V79 approval PASS1/1,0skip,258.543s, proof
`b552c61f5c375ef1b23c670a7850975da556cf2eb10ab92fd643e1e7187224fa`.
It verifies real missing Driver phase and stale-source denials, staged-before-commit
policy expiry rollback with zero partial rows, original-deadline retry/approval,
unchanged custody/Seal/assignment/commercial facts, replay/conflict/recovery/history,
uncommitted/committed routing metadata and retained reads after shutdown. Genuine
Admin deactivation of receiver/Final and continuation revision are denied while the
Trip stays open. All5stages, actual owned PG/Ryuk/volume/run-label absence and all
registered credential auditing PASS. Candidate genuine256.802s/proof53a0046e is
retained separately; neither is an installed Native or packaged Main-JAR run.

Linux full287 guards retained283PASS +4finite migration-fixture failures76!=77;
only those4fixtures were corrected and rerun PASS0skip, preserving prior counts,
renamed/duplicate/failed-script, privilege/owner/environment/header denials and
adding the correct unknown-future78 denial. This is explicitly compatible scoped
evidence, not a relabelled all-green full run. Final changed-head required CI must
still pass.

SOURCE_READY for approved RPC2/recorded completion/routing metadata only. Ops HTTP/UI,
explicit versioned route-aware Handover/Transport/Receiving/incident consumers,
Courier-held/new-Report/second-approval/race and alternate Receiving cases,
installed Native, full Actual Reroute, required CI/legal merge/postmerge remain.
Legacy projections that cannot represent approved routing must stay unavailable;
no missing source is NONE/CLEAR and no historical receipt grants current custody.
No named5743/19443 apply/policy/grant/window/renewal/cap43/Production action follows.


The unpublished V79 resource had one extra empty line at EOF; git diff --check
caught it before the first source commit. Final formatting removes only that
outside-statement newline. Both qualified pre-format source and its original
raw SHA2027a793 remain preserved; SQL statement bytes and all bound operations
are identical. No shared/applied target or history row was touched. Current-head
CI still verifies the exact final source; historical runtime evidence is reused
for this whitespace-only delta rather than relabelled as a new execution.

### V79 composition: finite migration fixture remediation

The old000595 hosted PG result and a current4f causal RED exposed latest-inventory
fixtures still pinned to V76 or V78. Correct only27positive latest/upgrade counts
and2exact version lists in8test files to canonical77resources through V79. Pinned
historical targets/checksum prefixes, data/owner/ACL snapshots, zero-rerun checks,
negative cases, all test identities and production/migration bytes remain unchanged.

Actual affected PG run:100cases,99PASS/1cold-start-listFAIL/0skip. Preserve this
result. Correct only that remaining finite cold-start list; closure2PG PASS/0skip
covers the failed case and the previously unselected Notification upgrade case.
Reuse the99passes by exact unchanged case/dependency fingerprints:101distinct
related cases covered, not a newly claimed single full green execution. Actual
selected five-stage lifecycles, owned PG/Ryuk/volume/run-label/bootstrap absence and
all registered credential audits qualified. Source binding proof
`ca30d24788859d3df9d8cc9af2d59b47d985c132c40f1b3a7d8ffbfa9d6ad224`;
closure proof `ef9bb96d672f1c8a30b1b251c3a580bc3cd0cf2fc637605e147c6f0a12cbc818`.

Exact previous4f source CI now has independently content-qualified H21449PASS plus
17allowed,24Architecture,287guards,150Mobile/29trust/Hermes, and Portable77source
CRCs/cold+same-volume restart/23browser groups. Portable attempt1 explicit parent
POM HTTP429 was retained; only its terminal failed job retried once on the sameSHA,
attempt2 qualified. PG remains a separate required result. These checks are bound
to4f, not silently relabelled onto this changed test revision. New-head required CI,
route-aware physical implementation, genuine acceptance/merge/postmerge and fullDoD
remain open. No shared target, policy, grants, window, cap43 or Production change.

### Route-aware native read component checkpoint

LinehaulPlanning now defines RoutedTrip/RoutedSummary/RoutedPage and a closed live
RoutedTripView. Original Trip/Summary route remains immutable; current effective
route is separate. New JDBC methods use LIST_ROUTING_2/DETAIL_ROUTING_2 on the SAME
existing six-argument Courier reader. Missing function/unsupported old catalogue
remains UNAVAILABLE, never a checked empty feed or caller validation result. Strict
projection checks exact Trip/assignment/Manifest/Seal/current route IDs, path/final
continuity, whole-page/cursor shape and no unowned Driver rows. Same writable PG/RC
ConnectionHolder/thread/native metadata are checked; public proof expires, private
captured native/owner-SQL currentness survives through commit. This is a component
checkpoint: existing SQL does NOT implement these modes and HTTP/UI is not wired.
No new EXECUTE/table/IAM/flag or runtime activation; V80 has not been created.

Original34Java PASS (8read/14reroute/1planning/11architecture) and6affected catalogue
guards qualified. Latest mode-readiness correction8run retained7PASS/1Mockito
restubERROR; test-only doThrow correction and exact1case closure PASS, preserving
all8required IDs and assertions. Do not relabel this as a fresh34run. Prior26other
Java bodies/dependencies remain unchanged. A separately reviewed Native fixture
adds ONLY79 to its supported74/74.1/75/76/77/78 boundary; actual full genuine
NativeHTTPS Personal Release/POD/Customer Tracking1PGPASS341.582s/0skip on ORIGINAL
ProtectedSessionCredentials, proof8411835b. Five-stage/ownedcleanup/credential and
private recording audit qualified. Installed Native/shared FullDoD remain separate.


### V80: explicit native read SQL producer — 2026-12-09

This supersedes only the preceding component-checkpoint statement that SQL modes
were missing. `V80__native_linehaul_explicit_route_reads.sql` replaces the SAME
six-argument `dispatch.courier_linehaul_trip_read` in place: `LIST_ROUTING_2` and
`DETAIL_ROUTING_2` now return the strict `LINEHAUL_TRIP_PAGE_ROUTING_2` /
`LINEHAUL_TRIP_ROUTING_2` DTOs. Original sealed Trip route and current effective route
stay separate. No additional function, EXECUTE, table, policy seed, IAM/purpose,
account or environment flag is introduced. V77/V78/V79 remain frozen.

The admitted current COURIER and actual assignment are mandatory, together with
SITE_READ + LINEHAUL_TRIP_READ at both actual endpoints. IAM/Network locks and the
existing physical writable READ_COMMITTED transaction are retained. Whole-list
candidate validation precedes cursor/limit; loss of the new endpoint permission
cannot become a checked empty page. Missing/foreign detail is not inferred as NONE.
Original/approved route proof binds the current Trip revision, assignment,
Manifest/Seal and exact expected set. Before handover the real source must still
hold the whole set at origin; later lifecycle reads use existing current remaining
Courier holdings plus actual received membership. Historical receiving never
asserts current holdings. No custody or physical state is mutated by this reader.
Approved metadata remains readable after approval-policy shutdown; every read and
private precommit recheck still requires current native account/session/grants and
active endpoint resources. Old unrepresentable views retain UNAVAILABLE semantics.

Genuine same-cohort current Native admission / PG18 / existing Orders immutable
expected-transfer-label consumer: ORIGINAL and approved REROUTED detail/list,
original route/Seal/assignment/exact Parcel preservation, expired public view,
foreign404, cursor behavior, legacy503, retained reads after policy shutdown,
and genuine new-endpoint IAM revocation followed by fresh-login403 PASS. Existing
approval receipt/replay/conflict/history/source/currentness assertions all retained.
Canonical method identities unchanged; owning context and approval cases2PASS0skip,
proof `f2304e3eeaec670a82992ee7159c9cfb7b483e05735f2814ed8caf3e26e9a6b9`.

Schema evidence is reused from the preceding frozen4case run: freshV80 and populated
V78-toV80 history/checksum-marker checks2PASS0skip. That run also retained2Native
fixture ERRORs: its new Orders adapter had been explicitly disabled. The only
closure delta enabled that adapter in the test fixture; SQL/Main/guards were not
weakened. Populated genuine V79-toV80 upgrade additionally compares exact function
OIDs/owner/ACL/security/search_path, role/membership/default privileges and business
rows before/after, including replay-zero and all historical checksums. Seven current
source/Portable inventory guards PASS0skip, source frozen/read-only network-none
container actually absent, proof1b65c9be837d187152386dfe57fbc6a74a9070806a3b9e83016374140bc564e6.
Both actual selected lifecycle sets and owned PG/Ryuk/volume/run-label absence plus
all registered credential audits are qualified. First4run2PASS2ERROR proofba2f425b
is retained; do not call this a new single4case green run.

SOURCE_READY is limited to the existing closed Native JDBC read producer. HTTP
version mapping/SDK integration, route-aware physical Handover/Transport/Receiving/
incident actions, actual alternate receiving/onward Final completion and installed
Android remain open, alongside changed-head requiredCI/legal merge/postmerge/fullDoD.
No named19443/5743 migration/policy/grant/window/renewal/cap43/Production action.

### ROUTING_2 Courier HTTP read contract — source/test component

The SAME existing Courier GET paths now support the explicit query selector:
`GET /api/v1/courier/trips?view=ROUTING_2&after=<uuid>&limit=1..50` and
`GET /api/v1/courier/trips/{tripId}?view=ROUTING_2`. No additional ingress,
permission, purpose, Runtime EXECUTE or flag is created. Default legacy and
TRANSPORT_1 selection keep their original contracts and fail closed where an
approved route cannot be represented; never fall back to original destination.

List returns LINEHAUL_TRIP_PAGE_ROUTING_2 with original Summary plus effectiveRoute;
it is the existing ASSIGNED planning list, not the Transport list. Detail returns
LINEHAUL_TRIP_ROUTING_2 and ETag `"i<trip.version>"`. Its original Trip route stays
immutable, while effectiveRoute carries the separately versioned current leg and
approved continuation. SQL expected item barcodes are NULL; the owning workflow
uses the existing admitted expected-transfer-label port in whole exact ordered
batches <=100, preserving every Parcel and adding only canonical immutable barcode.
No current-held claim, arbitrary lookup, receipt permission or physical operation
is issued. A mismatch/truncation/unavailable source denies the whole detail.

Existing default-off native planning/Orders/Courier-label gates remain. Native
context is obtained from the existing ingress; caller Driver/authority fields,
duplicate/unknown view/query/body inputs are denied. Missing catalogue503, stale
source412, invalid session401, insufficient authority403 and foreign404 stay finite.
32Java PASS0skip include actual Spring handler selection/ETag, native context,
101-item 100+1 batching, missing wiring/truncation/forged label denial and all prior
component/Architecture cases. Nine catalogue/negative guards PASS and owned guard
container actually absent; source frozen. Proof95998e103a70df3051315a5159f9288175bb6a1427864378445721779503f5cf.
This is CONTRACT_READY/SOURCE_READY_SCOPED; genuine full Main JAR HTTPS/PG read
consumer and installed Native remain to qualify. Physical route-aware actions,
new-head requiredCI/legalmerge/postmerge and full Actual Reroute remain open.

### Genuine Main HTTPS/JWT/PG read acceptance — 2026-12-09

Actual runtime source9dfc7cb8ce545ecdfadf9b3469fa19b580b5ac2a qualifies the above
ROUTING_2 read contract beyond component evidence. Main JAR0ff18570454b7a580785e5769efc3b01dbce6f5f45a7378cdd9c1eb21bb67ed7
was packaged from37f8; the9df delta is two test-helper files only, no Main/POM/SQL
change. All2392actual Main class/resource entries match the JAR exactly, no test
classes or replacement beans. Existing17-helper hash4ce7144f18a34a1ece5c0e566dcd685d253da422893ef3487c6a1dc7e9bd7df7
and the new3compiled consumer classes are bound in the proof; exact fresh leaf045761424779f11a2418696aa68276b74097c3d0a407e54d5b71a309bd61aaa9.

Fresh1owning genuine approval case PASS0skip269.199s, same real Booking/Intake/
Manifest/Seal/Trip/assignment/report/approval records. Actual packaged Main native
login/JWT/HTTPS requests return route-aware detail/list and original Trip ETag,
immutable original route, current effective leg and every expected Parcel/Orders
barcode. Unknown Trip404, duplicate selector400 and legacy/disabled Transport503
are verified. Genuine IAM new-endpoint revoke yields old-token401, then fresh-login
current-token403 for detail and list even with a cursor past the Trip. Actual logout
revokes that fresh session. Approval/physical writer flags stayOFF in this read Host;
retained approved metadata remains available after approval-policy shutdown.

TLS/JAR preparation precedes the genuine cohort. The original finite deadline is
retained exactly; descriptorCLOSED and actual owned Main process absent. Private
settings, keystore and preparation handle are retired. Selected exact five-stage
lifecycle, actual PG/Ryuk/volume/run-label absence, all registered DB/Native credential
audits and the Backend's own protected-key diagnostic check PASS. Source inputs
unchanged; no named19443/5743 policy/migration/grant/window/renewal/cap43 action.
Qualified proof `19b816d357328528cd0395c532da9f9b0f0a831df939b44a065b1f54850c5cf9`;
lifecycle/privacy proofc36e420ec6e63df3d1d91a21d2f5c4e2839b3a0e57812c686c97a8f42fcd2129.

PRODUCER_READY_SCOPED applies only to the Native route-aware READ contract in this
owned disposable Source/Test target, nowCLOSED. It is not an available shared runtime,
installed Android/camera proof, route-aware physical Handover/Transport/Receiving/
incident producer or full Actual Reroute/CUR06/M3/M4 acceptance. Those actions and
onward arrival at the frozen Carrier-planned Final remain required, alongside
changed-head requiredCI/legalmerge/postmerge. Subsequent documentation-only source
may reuse these exact Main/SQL/CI bytes; it must not relabel the runtime execution.

### V81 legacy phase-list integrity remediation — 2026-12-09

Focused physical-port assessment found an actual gap in the preceding claim that
all unrepresentable legacy projections fail before paging. The earlier19b Main
proof remains valid for ROUTING_2 and the tested legacy detail/disabled Transport;
it did not prove every enabled old phase list. V66 Handover LIST (Courier/Ops) and
V65 Transport/Receiving LIST could return an original-route summary or checked
empty page after an approved reroute. Native incident context consumes that same
Handover page; absence cannot be used as proof of no current Trip.

Causal RED used the same genuine approved Trip/current native roles, with every
existing phase-read prerequisite explicitly granted only in the owned fixture and
the original finite deadline. All5assertions failed because no denial was thrown:
Courier Handover, Courier Transport, origin Ops Handover, old receiver and approved
receiver, each with a cursor past the Trip. No authority/infrastructure error;
1FAIL0ERROR0skip262.065s, source frozen and owned cleanup/privacy qualified,
proof54efa6d5aa3ac9e25320a1805a20e837763c068e55251e6eb771d337037f34f6.

Forward V81 replaces only the SAME3existing reader functions, retaining all original
algorithms/keys/recovery/detail behavior. Existing native admission, exact Site and
phase-grant checks precede the route availability check. Then the existing
linehaul_reroute_legacy_guard runs before iteration/count/cursor/limit can conceal
or misproject a diverted Trip. No new function/RuntimeEXECUTE/table/column/permission/
purpose/account/policy/flag or custody mutation; V77–V80 remain frozen. Existing
checksums/historical targets/zero-rerun and negative gates are preserved; only exact
current latest/upgrade inventories advance to79resources through81.

Actual GREEN:3PGPASS0skip — fresh81, populated78to81 marker/checksum preservation,
and the same genuine approval/context/Native route-read flow with all5denials.
The populated79to80to81 path additionally compares all function OIDs/owner/ACL/
security/search_path, schemas/roles/members/default privileges and business rows
before/after, preserving every historical checksum and zero-rerun. Proof
`f8cb10c966e7b6e4242b01e56cff4a1900e38d9a489e6476191604646b9037a9`.
Nine source/Portable/catalogue/negative guards PASS0skip; all inputs frozen, actual
owned guard container absent, proofcfcae87763d332c8f7e763bef4a4f056dafe18359518ca2e05a57133dbd78780.
Selected5stage/actual PG-Ryuk-volume-run-label absence and allregistered credential
audit qualified for RED and GREEN. The correction preserves19b's own source/tuple;
it is not a retagged new Main JAR/installed Android execution.

REMEDIATION_SOURCE_READY for legacy availability only. Explicit route-aware physical
Handover/Transport/Receiving/incident and onward frozen-Final workflow, genuine
Native/Ops/current-JAR/integrated target, final changed-headCI/legalmerge/postmerge/
fullCUR06/M3M4 remain required. Named19443/5743 CLOSED/cap43 unchanged. No shared
migration/policy/grant/window/renewal or Production action. No task DONE transition.

<a id="ops07-v82-route-bound-handover"></a>
### Route-bound Handover on existing entrypoints — SOURCE/TEST

The existing Handover GET/POST paths accept explicit `view=ROUTING_2`.
Courier detail remains the existing ASSIGNED/HANDOVER_CONFIRMED phase; Ops origin
detail uses the explicit lifecycle read without presenting committed membership
as current holdings. The old default/LIFECYCLE_2 wire remains unchanged and denies
an approved route it cannot represent. No fallback to the original destination.

`LINEHAUL_HANDOVER_ROUTING_2` is the existing flat workspace (trip, scans,
driverConfirmed, handover, canHandover) plus schemaVersion and effectiveRoute.
The original trip.route, Booking, Manifest and Seal remain immutable. List uses
LINEHAUL_HANDOVER_PAGE_ROUTING_2 with siteId, items containing original Summary
and effectiveRoute, total, nextAfter and current canHandover. A list capability
never authorizes a command. ETag remains `"i<trip.version>"`.

Every new scan/confirmation body additionally contains exactly
`"routing":{"routeVersion":0,"routeRevisionId":null}` for ORIGINAL or a positive
routeVersion and nonzero approved revision UUID for REROUTED. Trip expectedVersion
still comes solely from If-Match; routeVersion is a distinct revision clock.
Courier scans retain kind/value; Courier confirmation retains literal true
vehicleChecked/loadChecked; Ops confirmation contains routing only. Existing
native admission, path Site/Trip, Idempotency-Key and finite action permissions
remain mandatory. Duplicate/unknown fields, scalar coercion, overflow and client
actor/coverage/authority fields deny. Same accepted Handover flag/defaults apply.

The same closed Runtime functions select SCAN_ROUTING_2/CONFIRM_ROUTING_2 and
LIST/DETAIL/LIFECYCLE_DETAIL/COMMAND/REPLAY_ROUTING_2. No new Runtime EXECUTE,
purpose, role, membership, account or table is introduced. New private helpers
have neither PUBLIC nor Runtime EXECUTE. Existing wrapper OIDs/owner/ACL remain.
Scan/confirmation uniqueness includes their existing trip_version: old rows remain
immutable, within-version duplicate attempts deny, and progress/Driver confirmation
from an earlier Trip revision cannot satisfy the current exact load.

Current Trip/assignment/approved route and actual causal holder are validated on
the original native physical READ_COMMITTED transaction. Origin source verification
accepts a version gap only when every intervening revision is a genuine approved
reroute on the same assignment. Ops final confirmation requires fresh whole-booked
service coverage for every immutable Orders binding and independently current
Network leg; stopped approval policy does not erase a retained approved route.
Driver checklist/confirmation alone never transfers custody. Only final Ops
confirmation after both exact scan sets and Driver confirmation atomically records
Trip revision, movement, exact current custody, occurrence, own receipt and audit.
Private guards/current admission survive callback expiry through commit.

Original-key replay is checked before fresh Inventory/coverage preparation. It
returns the original immutable result without requiring parcels to remain at the
origin after the committed transfer, and without repeating movement. Current native
and route endpoint authority still apply. Changed original intent conflicts;
stale Trip/reference is 412. No old receipt proves present possession.

SOURCE/TEST classification and exact SHA/evidence are recorded in the owning PR.
This increment does not by itself prove packaged Main HTTPS, installed Native,
route-aware Transport/Receiving/incident/onward frozen Final, shared target
availability, current-head required CI, legal merge/postmerge or full M3/M4.
Named19443/5743 remain CLOSED/cap43 unchanged; no target apply, policy, grants,
window, renewal or Production activation is included.

Owning private-candidate genuine typed PG PASS0skip proof `3d3c570fc0d361d56f7ff493d61603e1bbe618d0040d8c795ee05d3267738f31`; tested SQL and V82 are byte-identical SHA256 `7df0c59e4cf06a50a70253520ac7a962c097830370ca821795c7ef1357a1a8a6`.34Java/HTTP/Architecture PASS0skip proof `cdf2d711529ce22b0d12b7d638abab8e71256d6390e14c34c871029bcd03568e`. Canonical owning default case now PASS0skip (287.766s), including an early schema preflight and genuine populated V81→V82 upgrade: exact existing OIDs/owner/ACL/schema/roles/membership/default privileges,14private helpers with no PUBLIC/Runtime EXECUTE,only3existing function bodies and2revision-bound unique keys; old79migration bytes/history and business facts preserved. Qualified proof `699b682b37351811ac1b42b8b622a2ee0828bf7470b3cf8dc3adf4abb126b843`. The actual XML duration is authoritative if rounded here. Two fresh/populated-upgrade generic schema PASS are reused from the preceding2PASS1metadata-helperERROR run because every Main/SQL/POM/testsupport/Demo-suite input is unchanged; that failed run remains proof5168441b, not relabelled as one3caseGREEN run. The test-only snapshot CHAR cast is corrected and runs before the expensive cohort. Nine final source/inventory/negative guards PASS0skip/read-only network-none/nonroot; actual guard and owned PG/Ryuk/volume/run-label absence plus all registered credential audits qualified. Packaged Main HTTPS/Ops/installedNative, remaining route-aware phases, final-headCI/legalmerge/postmerge/fullActualReroute still remain. No Task DONE transition.

<a id="ops07-main-handover-web-routing2-20261210"></a>
### Scoped packaged Main Handover and owning Web consumer — 2026-12-10

Main consumer source `e00fb0dbfa2e057f879c8d9d67c9a17a6716b32c`
(implementation6ca, test-only follow-ups) now has genuine HTTPS Native JWT + Ops
cookie/Origin/CSRF + PG18 Handover **1PASS0skip298.181s**. Exact immutable JAR
`db306582ab3b821824fca268e7cc83de75dac68269a73ba39199048685707ce8`,2403Main
entries; fresh source/helper/new consumer/leaf and unchanged original expiry,
CLOSED/private settings+p12+handle retired/Main+PG+Ryuk+volume+run-label absent,
allregistered credential audit qualified. Proof
`e3f0ecb9c355bc03b306b798511f703f304ed668c199e811ffffa457e3f31067`.
Exactly2Courier-held/1movement/8receipt-audit pairs after both confirmations;
no premature move or replay duplication; stale412/legacy503/duplicate400/unknown404/
purpose401/missingCSRF403/prematureOps409/current post-read/IAMrevoke401/fresh
endpoint403 beforecursor/logout401. Original route/Manifest/Seal/assignment/exact
labels preserved. First causal Main failure retained1c991541: Java CookieManager
RFC2965 quoted/version1 wire, corrected consumer-only to browserRFC6265 version0;
productCSRF/auth unchanged. Not actual Android/browser UI/vehicle inspection.

The existing Operations Handover screen now uses ROUTING_2 for list/detail/scan/
confirm/own-key recovery. It shows current effective destination and immutable
original route separately. Strict shared route projection binds Trip/assignment/
Manifest/Seal/revision, typed versions, complete continuous noncyclic continuation
and original destination; absent/legacy/inconsistent source fails closed. Current
workspace captures routeVersion/routeRevisionId with the original key and Trip
If-Match; retry/recovery never silently substitutes a newer route. Legacy parsers
retain their original exact clocks. Current facts are refreshed separately from
immutable receipts, and revoked-site reads clear private screen state.

Owning Web source evidence: TypeScript/affectedESLint PASS;15parser/legacy cases
and6realEdge presentation-fixture cases PASS0skip (22.191s), including independent
Driver confirmation, lost-response recovery/current-source503, revoke clearing,
390px layout, historical Receiving and approved alternate destination/proof.
All app/scripts inputs frozen; actual own5181server absent. Served output is the
actual dist-customer tree with per-artifact hashes, not a default-dist manifest.
Web proof `f5cbb908b3ed8f6d24059989ecd97ccd73ccc8f7534ae92eaf0cc3aea5965ef8`. These intercepted UI units do not prove genuine
browser/Main/PG or installed Native acceptance. No new backend/SQL/IAM/flags or
activation authority. Transport/Receiving/incident/onward frozen Carrier-planned
Final, remainingRR01–07, genuine affected Web/Native/currentCI/legalmerge/postmerge
and fullActualReroute/M3M4 remain open. Named19443/5743 CLOSED/cap43 unchanged.

<a id="ops07-v83-route-bound-transport"></a>
### Route-bound Transport — SOURCE_READY_SCOPED, 2026-12-10

The same Courier Transport paths select explicit `?view=ROUTING_2`: GET
`/api/v1/courier/trips/{tripId}/transport`, POST the existing `departures` or
`arrivals` suffix, and GET `/api/v1/courier/transport-commands/{originalKey}`.
The existing trips list selects **`?view=TRANSPORT_ROUTING_2`** (after/limit stay
bounded); Planning `view=ROUTING_2` remains ASSIGNED-only and cannot substitute
for lifecycle visibility. List schema `LINEHAUL_TRANSPORT_PAGE_ROUTING_2` returns
`items: [{trip: originalSummary, effectiveRoute}]`, total and nextAfter.

The [Courier Transport JSON Schema](transport-routing.schema.json) defines the routed page, workspace, milestone request and result for these endpoints. The [legacy schema](transport.schema.json) still defines the default view.

Flat `LINEHAUL_TRANSPORT_ROUTING_2` retains original workspace fields and adds
`effectiveRoute`, `departureRoute`, `arrivalRoute`. The event projections are
null exactly when the corresponding event is absent; otherwise they describe the
captured event Trip/route revision. A reroute after DEPART does not rewrite its
destination, event reference, original receipt or immutable original trip.route.
Current detail/ETag is separate from an original-key historical result.

POST body contains exactly `routing: {routeVersion, routeRevisionId}`, captured
from the current effective route. ORIGINAL uses 0/null; REROUTED uses positive
safe-integer version/nonzero revision UUID. Trip expectedVersion comes only from
If-Match `"i<version>"`; original Idempotency-Key remains required. New commit201,
original replay200; recovery returns the same immutable workspace/receipt.
Changed intent409, fresh stale Trip/reference412, unknown404, unavailable503 and
denied current Native/endpoint authority remain distinct. No legacy fallback or
client-authored destination, holder, actor, event time or receiving set.

Unpublished V83 was reserved on the existing coordination thread after exact
191-ref/182-source/43-worktree inventory. Its SHA256 is
`015086b8bcf418dfd49e45678e53a61363ed1b0f3e139657263706a9091c304a`. It adds8private helpers and replaces3existing
function bodies, preserving all old OIDs/owner/ACL/security/search_path/roles/
membership/defaults, all tables/columns/constraints/business rows and old migration
checksums. No new Runtime EXECUTE, IAM permission, role, principal or public SQL
entrypoint. Same existing wrappers select routed modes; one versioned shared core
preserves legacy behavior. Published V77–V82 remain byte-frozen.

Current session/credential/assignment and both effective endpoint grants are
checked before list count/pagination and through the physical transaction commit.
Fresh current Network leg and genuine Handover/current exact Courier-held source
are required for new milestones. An intervening version gap is accepted only if
every revision is a genuine approved reroute on the same assignment. Stopped
approval policy does not erase the retained route. DEPART/ARRIVE write their own
Trip revision/event/occurrence/receipt/audit atomically and **never transfer custody**.
Original-key replay precedes fresh physical preparation, preserving history after
later route/holder changes while still requiring current admission/endpoint scope.

Genuine owning public-workflow/PG18 evidence: the mandatory existing approval
case passes once with all3fresh full upstream cohorts, approval at ASSIGNED,
HANDOVER_CONFIRMED and IN_TRANSIT, **785.026s/0skip**. Actual Booking,
Intake, sorting/seal, assignment, original incident, issued Orders/Network reads,
approval and two-sided Handover precede Transport. Exact DEPART/ARRIVE and original
departure recovery after reroute, stale/foreign/legacy/endpoint-before-cursor denial,
staged rollback, own-key replay/conflict and escaped view guards PASS. Each finishes
ARRIVED with2events/2Transport receipt-audit pairs, one genuine outbound movement,
exact2same-Courier-held Parcels and0Receiving. Other business digests/immutable Trip
facts remain preserved. Qualified proof `863c0935e9a956e618ae94fd595a53220ece3301baf40e9d61c85bf2ede7de55`;
cleanup/privacy proof37201176. All1779app/CI inputs frozen and matched; actual
owned PG/Ryuk/volume/run-label absent, allregistered credential audit PASS.

Two cold/populated schema cases,39Java/HTTP/Architecture cases and9Linux inventory/
missing-renamed-duplicate-failed-skipped guards are reused only after exact relevant
source compatibility comparison (original proofs6f68fe90/525661ff/dd126cda).
The3new HTTP cases include actual Spring mapping selection and strict input tests;
they are component wire evidence, not a packaged Main or installed Native run.
Retained causal SQL/compile/latest-version/disabled test-reader/outer fixture/
Planning-phase failures remain FAIL at their original bindings; only actual gaps
were corrected. Reviewed H21467+17/PG2160+5 are catalogue expectations, not observed
full CI totals. Current-head required CI has not yet qualified this increment.

Triet may integrate this explicit Transport contract now without waiting for parent
DONE; fresh Main/helper/APK/leaf bindings are still required for actual acceptance.
Receiving/current receiver/exact partial set, incident/current context, onward frozen
Carrier-planned Final, genuine Main/Web/installed Native, RR01–07 Personal/Business,
finalCI/legalmerge/postmerge/fullActualReroute/M3M4 remain open. Named19443/5743
CLOSED/cap43 unchanged;0shared apply/policy/grant/flag/window/renewal/Production.

<a id="ops07-v83-main-transport-20261210"></a>
### Genuine packaged Main Handover-to-Transport — 2026-12-10

Main implementation5d7a72b3 is now PRODUCER_READY_SCOPED for explicit routed
Transport on an owned disposable Source/Test target. Actual consumer source
`6b70e65cb4974c77071eb8e594cbe8a8199a3a0d`, original JAR
`9484205a20f94299e00ccc340641e12e8a6b8caa3a27e20184de5e0146f0eeef` packaged at7ac64bc8,2410exact
Main entries/no test classes or replacement beans. The6b70delta is test-only;
Main/resources/POM/SQL unchanged. Fresh source/17helper/consumer/leaf tuple retains
original deadline `2026-12-09T19:46:49Z`, now CLOSED.

Same genuine Booking/Intake/sort/seal/Trip/assignment/approved-reroute/Handover
records pass native JWT and Ops cookie/Origin/CSRF over HTTPS/PG18,
**1PASS0skip286.693s**. Real Main ROUTING_2 detail and distinct
TRANSPORT_ROUTING_2 list, DEPART/ARRIVE commits, original-key replay/conflict,
original departure recovery after arrival and current arrival refresh are verified.
Planning remains ASSIGNED-only. TwoTransport events/two own receipt-audit pairs;
unchanged exact2Courier-held/one genuine Handover/0Receiving, original route/Seal/
assignment/labels preserved. Stale412/unknown404/legacy503 before cursor/duplicate400/
wrong-purpose401/current endpoint403 and actual IAM revoke+logout401 are observed.
No installed Android, actual browser UI or vehicle inspection is claimed.

Qualified proof `96fa7a10d43bd53bb15d7f635f46b80832a7ec89f9a2b89b50eb5772369c095d`;
lifecycle/privacy proof8cbcbe24. Exact5stage, actual Main+PG+Ryuk+volume+run-label
absence/private settings+p12+handle retirement/allregistered credential audit PASS.
First actual Main failure284.775s/detail400 remains proof ff3c736d: the fixture
upgraded only through82 while the test Host deliberately disables Flyway.6b70
canonically upgrades THIS populated cohort82to83, proving unchanged metadata/
ACL/history/facts, and asserts actual83 before Main. No product rule or frozen SQL
was changed to make that run pass; no observation-timeout restart occurred.

Canonical developb7c1257a normal integration follows at safe checkpointeb92a216.
Three conflicts preserve both traceability histories, incoming MER04TESTING and
own SUP01IN_PROGRESS, and both source-bound Station/Network diagnostic guards.
Actual68Linux privacy/catalogue guards PASS0skip, source frozen/actual container
absent, proofaa003d4b. Incoming MER04 changes only existing tests/docs; Main/SQL/
POM/product UI/workflows remain byte-identical, so the above runtime keeps6b70
as its consumed SHA. It is not relabelled a new-head execution. Final changed-head
CI/legalmerge/postmerge/fullActualReroute/Receiving/incident/onwardFinal/genuine
Web/Native/M3M4 and full professional UX/UI acceptance remain required.

<a id="personal-reviewed-v83-regression-20261210"></a>
### Genuine Personal completion fixture compatibility at V83 — 10/12

Source `30346788945e7a814622df03021c44e2922621b9` corrects the explicit reviewed DeliveryAssignment test schema
set82→83; latest Flyway validation and all original workflow/security assertions
remain. First actual Personal failure at a080 is retained0dc10a6e: current V83
schema validated, but this older reviewed set rejected83 before new Delivery
grants/writes. No Main/SQL/POM change and no reapplication of historical fragments.

The SAME existing `courierCompletionPersistsFreshPersonalAfterGenuineRelease` now
PASS1/0skip/331.299s: genuine Booking/Intake/two Receiving legs/current
Assignment/two-sided Release and owning Orders terminal persistence. All1780
app/CI inputs unchanged; actual owned PG/Ryuk/volume/run-label absence and all
registered credential audit PASS. Qualified `bf0ba439c7885327f42b222b56c18d642c8206c60e2301319903d4b095aa26f3`, lifecycle ae4133de.
Inspection/photo are scoped component inputs; this is not actual camera,
installed Native, full packaged-Main shared E2E or full M4 acceptance. Other prior
source/runtime evidence keeps its own source binding; no Business rerun inferred.
Named5743/19443 CLOSED/cap43 unchanged; no target action or Task DONE transition.

<a id="receiving-routing2-api-component-20261210"></a>
### Route-aware Receiving API/JDBC/workflow increment — component checkpoint, 10/12

The existing Receiving port/adapter/workflow/HTTP now define explicit ROUTING_2
through the same entrypoints/native Ops admission and original physical engine.
This is **API/component verified**, not SQL producer readiness or runtime acceptance:
V84 is coordinated below, candidate SQL remains private/unverified/unapplied.
Without the owning SQL modes, sources fail503; no legacy fallback or checked empty
result is fabricated. Existing default-off feature/profile/environment gates remain.

- Existing GET incoming-trips, transfers/{id}/receiving and receiving-commands/{key}
  use `?view=ROUTING_2`. The list accepts only existing after/limit plus view and
  returns LINEHAUL_RECEIVING_PAGE_ROUTING_2 with siteId/items/total/nextAfter;
  items retain `{trip:originalSummary,effectiveRoute}`.
- Existing POST receiving scans/reconciliations/confirmations use that same view,
  existing exact fields plus captured `routing:{routeVersion,routeRevisionId}`.
  Original Idempotency-Key/Trip If-Match bind the intent; actor/site/holder/cargo,
  expectedVersion or other authority are not caller body fields. Existing limits,
  fresh201/replay200 and finite denial codes remain.
- Flat LINEHAUL_RECEIVING_ROUTING_2 retains every old Workspace field plus
  effectiveRoute/current version and arrivalRoute/captured actual arrival version.
  Original Trip.route stays immutable. Current site must match the effective
  endpoint; arrival/current proof revisions and physical leg agree, with distinct
  Trip versions after Receiving. Invalid/missing/coerced/foreign source is unavailable.
- One shared issued View retains current same physical writable RC resource/thread,
  native currentness and before-commit re-read. Original-key receipt membership is
  distinct from present Site-held items. Orders expected labels use the same live
  issued proof; values/Trip IDs do not issue authority. Original receipt replay
  remains immutable rather than being retargeted to a current destination.

Actual42Java/native-boundary/HTTP/Spring-mapping/Architecture component cases
PASS0skip, all1780inputs frozen, qualified `c0bdecf490108da041e14d9c2652478eaf0d3eeb23f7ba09389bb8b7307eeacc`. Every old nine Receiving and
nine HTTP case stays required; six new cases cover changed receiver/arrival route,
strict source/proof, original history/current holdings/escaped view, route-bound
commands and actual Spring selector separation. The first41PASS1FAIL run is retained:
Mockito when-restubbing invoked its old answer with matcher empty SQL. doAnswer
setup fixes that test fixture; product/expected assertions were not weakened.
Nine affected Linux source-inventory/negative guards PASS0skip, actual owned
container absent/read-only/nonroot/network-none, qualified `1b75b6a2829a42e733df4a50a4b0cb894316551994c02d982611a6c0e6268788`.
H21473+17/PG2166+5 are reviewed expectations, not a full CI execution claim.

Fresh all182remote-head/238ref/43worktree inventory found noV84+; existing
[coordination comment](https://github.com/phamquoainam/logistics-capstone-project/pull/138#issuecomment-7542789738)
reserves V84__version_bound_linehaul_receiving.sql for the accepted continuation:
seven private helpers/three existing bodies, zero new Runtime EXECUTE/IAM/table/
column/constraint. V77–V83 frozen, no shared apply. Genuine partial alternate
receiving/current held set, DB schema/upgrades/replay/currentness/race/rollback,
Web/Native/current route UI, onward frozen Final, exact-head CI/legal merge/
postmerge/full scope remain mandatory; Task stays IN_PROGRESS/SYNC_PENDING.

<a id="receiving-v84-genuine-partial-20261210"></a>
### V84 route-bound Receiving — PRODUCER_READY_SCOPED SOURCE/TEST, 10/12

V84__version_bound_linehaul_receiving.sql, published Git LF SHA256
`7e62e53d7ccae4a2280c3e8f49127b82a847724b2d54d2bad6e906118419412d` (original tested raw mixed-EOL SHA256
`87dc7744bb7d2e59732e500078c3d733331c836020c0ee52744933a74703471f`; byte-for-byte equal after CRLF normalization,
SQL not edited for this representation difference), implements the above API through the existing two Runtime wrappers
and one shared versioned physical core. Seven helpers are private/invoker-owned;
three existing bodies are replaced. Zero new Runtime EXECUTE, IAM action, table,
column, constraint, role/membership, activation flag or policy seed. All old SQL
stays frozen. Actual83→84 schema/fact/ACL/owner/defaults/roles/columns/constraints/
function-identity checks pass on fresh and the genuine populated pre-Receiving
cohort; schema proof91982808f85b1a947132860dbea1abd06a21a8f2f7c34097d046352cce429dec, original binding retained/838
relevant inputs unchanged. This is not a populated old-Receiving-history upgrade.

Actual same-record Booking/Intake/sort/Seal/original two-sided Handover/DEPART →
approved IN_TRANSIT reroute → actual ARRIVE → exact partial Receiving passes the
mandatory `linehaulRoutedReceivingUsesCurrentEndpointAndExactPartialCustody`,
**1PASS0skip270.431s**, proof `c30c468cc034a7203d318f0d0dd35a20a1a2dc2a72c01d54fe37b885696a494f`,
lifecycle1cda971711ec5db37fa329e47b42cec8e525e25d83ca2e04ab74ca7aa6615ff5. Native admission/public workflows and PG are genuine;
Native token verifier/physical observations are explicit Source/Test components,
not installed Android/camera or actual Receiving Browser/JAR acceptance.

Current new receiver list/detail/cursor and checked empty old receiver, foreign404,
legacy503-beforecursor, stale/wrong route, unknown-key404, staged rollback,
original-key replay/recovery and original seal receipt versus current partial
workspace are verified. Exactly one original Parcel is now SITE-held at the
approved receiver/version3 and the other remains held by the SAME Courier/version2;
one Receiving receipt/item/movement and OPEN MISSING, four receipt/audit pairs.
Original Trip.route/Seal/assignment/exact cargo/captured arrival stay immutable;
current holdings and historical receipt membership remain separate issued proofs.
Commercial/immutable parent digests and still-open future Network guards remain.
Actual owned PG/Ryuk/volume/run-label absence and all registered credential audits
PASS. No SQL-created custody or completed fake source is used to obtain PASS.

Failures remain scoped history: stale fresh-script count81→82 (02ec588b), unknown
test operation names rejected by existing IAM (8080976d), then the old outer
Native-report zero-Receiving contract (d63c3e29). The dedicated new partial path
now requires exact1Site/1Courier/one receipt-item-movement/one MISSING/four audits;
every old consumer defaults to its original zero-Receiving assertions. Fixture
uses ONLY existing RECEIVING_CONFIRM at the same Site/original deadline; IAM/
product allowlists were not expanded. Actual SQL has not changed after87dc7744.

Nine Linux source-inventory/negative guards PASS0skip, network-none/nonroot/read-only
and actual owned-container absence. First guard failure9a57263d incorrectly tested
new valid82 as unknown future; current82positive and all old invalid counts plus
stale81/future83 are now explicit. H21473+17/PG2168+5 are reviewed expectations,
not full CI totals. The single post-PG-run delta is that guard metadata; every
Java/SQL/POM and actual case assertion is unchanged.42previous affected components
keep their source-only attribution, not a relabeled full current-head execution.

At producer5da8a8d9, Web Receiving still used legacy endpoint/destination/exact
arrival-clock parsers. The later owning Web consumer and actual Main/Browser
qualification below close that integration gap; no fallback or destination
substitution is allowed. Remaining: Personal current84 regression, complete/onward
frozen Final/current-leg Eligibility/incident, actual same-record Receiving Web/
Native/UX, current required CI/legal merge/postmerge/fullRR01–07/full Goal.
Named5743/19443 CLOSED, cap43 unchanged, zero shared apply/grants/flags/policy/window/
renewal or Production action. This scoped producer does not mark OPS08/M3/M4 DONE.

V84 publication implementation is `5da8a8d97dc83e88524d9f3f574f4b39198a3902`; original genuine proof
`c30c468cc034a7203d318f0d0dd35a20a1a2dc2a72c01d54fe37b885696a494f` retains baseb918/WIP-input binding. Publication binding
`6c59f2f0aa7d74631d001f56c3256e57dc9cb973af97aaa01058f459ad25c701` explicitly distinguishes tested raw87dc and GitLF7e62; no source/
SQL/CI rerun is relabeled. The subsequent digest-label correction is docs-only.

<a id="personal84-compatibility-regression-20261210"></a>
### Personal V84 composed receiving/release/terminal compatibility — 10/12

Same existing Personal genuine case now **1PASS0skip329.083s** at base
`e4e051922730ad58b88a25f7b31c0b7a65bbed13` plus one reviewed test-helper patch. Genuine Booking/Intake/two physical
Receiving legs/current Assignment/two-sided Release and owning Orders terminal
persistence execute against84. All1783app/CI inputs unchanged and actual
owned PG/Ryuk/volume/run-label absence/all registered credential audit PASS;
qualified `37d9eed9172efc19d0c739de6a4534a8f38f657ffa6b03c390fcd0708d5c71c1`, lifecycle56b15a41.

Initial actual266.330s FAIL9b1f9bdc is retained: old83-only POD test reviewed-set
rejected current84 before the writer after original Receiving/Assignment/Release.
Smallest correction adds84 to the explicit current set and exact latest post-V74
history list in CourierCompletionStoragePostgresCases; every original history/
checksum/ACL/deny-default/writer assertion stays. No Main/SQL/POM/authority change;
V84 remains frozen GitLF7e62e53d/testedraw87dc7744. Inspection/photo are declared
test components, not camera/actual AV/installed Native/shared fullM4 acceptance.
This closes Personal84 compatibility only; current-route Receiving Web/Native,
complete/onward frozen Final/Eligibility/incident, Business/fullRR01–07/currentCI/
legalmerge/postmerge/full Goal and professional UX remain. No named window opened.

<a id="receiving-genuine-web-ux-20261210"></a>
### Receiving Web/Main/PG consumer and observed UX remediation — 10/12

Existing StationReceiving/client/validators now consume the explicit ROUTING_2
contract. Original next receiver, current effective receiver and captured ARRIVE
route stay distinct. Original pending key/body/Trip version/route reference are
retained through unknown outcomes; old receipt membership never supplies current
holdings. Existing validators are reused; all six legacy Receiving cases remain.
No duplicate physical engine, endpoint, IAM action or Runtime EXECUTE is added.

At source `d61c079d8f8b415cbad587f242ec6aeee469b8dc`, the existing genuine Booking/
Intake/Sorting/Seal/Handover/DEPART/in-transit reroute/ARRIVE fixture invokes the
actual built Ops Browser against packaged Main/PG18 for partial Receiving.
One owning Java test invoking one Browser case PASS0skip **283.072s**; qualified
**713840fb3c5b1b533fb7ad26327faf4cc66c3d846bd86aa9773bbbe8e221f2d3**.
JAR **58005400a67c8a67d0e481766de7cc87f640d16eda2dd9b06999f3bc57500d31**,
packaged e1cce802, matches all2419 Main/resource entries/82migrations, no test Host;
package proof337ee307bc28d7f96ae2ac6de91641b4ba116c0b0f451794cee7289b50c57e00. Later test/UI-only changes reuse it under exact
Main/POM/resources compatibility, never relabel an older JAR as new behavior.

Browser performs two scans/reconcile/final confirm through actual HTTPS with real
Ops cookie/JWT/CSRF. Lost confirmation response recovers its SAME original receipt,
then reload reads current partial state. Actual owning PG confirms one original
Parcel at the approved new receiver/custody3, one held by the same Courier/custody2,
one Receiving receipt/item/movement, one OPEN MISSING and four command/audit pairs.
Original Trip fields/route/Seal/assignment/exact cargo/arrival and commercial parent
facts stay unchanged. Unknown404, foreign403, wrong-route412, stale412, original
receiver checked-empty, keyboard table region, scan focus, no browser storage and
logout privacy pass. Upstream Native token/physical observations remain declared
Source/Test components; this is not installed Android/camera or a named-target E2E.

Actual five-stage PG/Ryuk/volume/run-label absence and all registered-credential
audit PASS, proofa0bffbda51f709cbfe2473144d67106f0db69691d8bf9d37923437afa375e893. Docker was unavailable after terminal;
it was restored under existing authorization and cleanup was then actually checked,
not inferred. Both named windows stayed CLOSED. First303.162s/zero-Receiving-write
FAIL19fff49d from missing test-only Handover/Transport flags is retained. Next
289.222sFAIL53888f9a completed four actual writes but its negative fixture used a
pre-reload CSRF challenge; the legitimate403 was not accepted as business412.
Only the test obtains current real CSRF; no security or deadline gate is weakened.

Three actual full-page captures manually viewed and hashed:
1440x1217 `7ccc530400982008f31772f8c6e49d1737bac199923a1c95f6bd40b8c6c77b86`,
1024x1217 `de8c7c6a7940db515be289113ff28f7b8bc2c4ef43d318497924d8db600aa15f`,
390x1611 `b38bfe77e6989b70737148a3f45d1b6f55496ed7d076469136b91d2f811f17f4`.
They prove this functional runtime, not Professional UX completeness. Actual
VISUAL_REFINEMENT/USABILITY_DEFECT: Receiving omitted established shared Ops
controls/table styling and its long duplicate action label hid the action in a
narrow scroller. Current remediation reuses existing sm-page/Manifest pattern,
keeps the same full accessible Trip name with a compact visible action, pins the
action within its scoped incoming table, and displays Site codes from the SAME
already-admitted directory. Original/current receiver facts and all mutation
semantics remain. No new palette/components or Public imports/selectors change.
Fresh lint/typecheck/build/Java-compile and9UI fixtures PASS, including the row
action entirely in390px viewport. Post-remediation actual runtime is qualified
below; this scoped result does not claim whole-product visual acceptance.

Earlier scan-focus usability RED (6FAIL/3PASS) is retained: clearing the workspace
unmounted the input. The smallest fix restores its focus only after a known
committed SCAN and successful current read; unknown/denial/navigation stay locked.
Nine UI fixtures PASS, proofd457e508a5c298f4739944a2da140b4847e581fe64ea89c0423a4dc7e7f79477.
Separate22Node/initial9UI/source proof609f2f9f remains component-only with exact
consumed-file compatibility, not relabeled whole current-source acceptance.

Nam [actual V84 ACK/correction](https://github.com/phamquoainam/logistics-capstone-project/pull/146#issuecomment-7566220893)
normally consumed e4 into localb4d3b147/checkpoint13570dfa,50Java and13Linux;
that is a real scoped ACK, not a published Host. Owning correction
**`c3d6d127064a0a734be0bdf047815a16eac349ec`** swaps ONLY the adjacent two
LINEHAUL_REROUTE_PG_REQUIRED literals into source order. Own one-case RED at index7
is retained20803ab3; the original runner plural-only parser reported0tests while
actual unittest log proves1FAIL, explicitly corrected in qualification metadata.
After the one-line change **13Linux PASS0skip20.818s**, nonroot/read-only/network-none,
all source frozen/actual containers absent; proof
**ed27aad8720c1daea3b25040d732fb7405e096c1ad079600f26484b2398e113f**.
No method/count/assertion/allowed skip/SQL/business change. Fix handed off immediately
through the existing comment, without waiting for UX/full parent task.

Full OPS08 remains TESTING/SYNC_PENDING, OPS07/actual-reroute remains incomplete.
Complete/onward frozen Carrier Final/current-leg Eligibility/incident, genuine
installed Native/camera, fullRR01–07 Personal+Business, exact-head required CI,
legal merge/postmerge and all-owned retrospective/final5-platform UX remain.
V77–V84 frozen; V85 not reserved/created/applied. Shared5743/19443 CLOSED/cap43,
no shared migration/policy/grants/flag/window/renewal/Production. Original Master
M0–M6/Accelerated Strategy/FullDoD and all WIP/cohorts/volumes/evidence persist.

Post-remediation source **882eee7c0b5cf1746dc901cda615134ec492e32d** closes the
observed controls/table/narrow-action gaps on the SAME existing workflow:
one owning Java test invoking actual Ops Browser/Main/PG18 **PASS0skip304.854s**,
qualified **eca4ee9d9a6101fa1cb7f577e57f2661e9b0c28132b74385a9f918848db8123e**.
All four commands/recovery/reload/negative/privacy and exact partial custody,
original physical/commercial invariants pass again; actual cleanup/credential audit
**65733104f3d4fcd4051b71452e4ce112f8ac954b6340e82d33c1b7a551740b8c**.
Source/HEAD frozen, original JAR58005400 reused under exact byte compatibility;
no shared target or lease reopened. Three actual post-remediation captures viewed:
1440x1251 **4b7ee15ee1bd96627a5e034e4bbd05b406d2d1394ac1bd1a3a16adcd59acb6a1**,
1024x1251 **6f904c365b175db559db3c88f64f7b628c20fb2f1c9695cb4815f7c275aeca3e**,
390x1659 **76c749732f76f66c2f69b2b7c7762e9f47bf2fe8d4902bf2f693415c149eddec**.
Actual Site code comes from the existing scoped directory, full accessible Trip
name remains, the compact row action stays entirely in the narrow viewport and
shared orange selected navigation/keyboard/scan focus are verified. Old713840fb
captures and every first failure remain. Classification: captured affected UX gaps
remediated; not all-owned/five-platform UX, installed Native, complete/onwardFinal,
fullOPS08/M3/M4, finalCI/legalmerge/postmerge or fullGoal completion.

<a id="unfinished-carrier-final-network-guard-20261210"></a>
### Complete intermediate Receiving preserves unfinished Carrier Final — 10/12

The genuine current reroute cohort now receives both original Parcels at the approved
alternate Hub: Seal + two Parcel scans, reconciliation, exact-set confirmation and
original-key replay/recovery. Trip becomes RECEIVED; both custody versions are3 and
Site-held, no Parcel remains with the Courier, no MISSING case is invented. Original
Trip route, Seal, assignment/items, arrival and commercial facts remain immutable.
This completes one physical leg, not its frozen onward Carrier Final.

The causal268.528s RED showed that V79's Network guard dropped the continuation when
the first Trip reached RECEIVED and then allowed Final deactivation. Forward-only
`V85__preserve_unfinished_carrier_final_network_guard.sql` replaces only the existing
`dispatch.network_site_has_open_custody` body. Current Site/Courier/open-Trip guards
remain. An exact Parcel in the current approved reroute keeps its frozen continuation
protected until a genuine receiving item/receipt/typed movement proves that Parcel
reached the frozen original Final after approval and beyond its captured custody
version. An old receipt from a previous journey cannot discharge the obligation;
receipt history does not imply current custody or delivery eligibility. Missing proof
keeps the obligation open. No new function/signature/OID/ACL/IAM/table/column/role,
flag/policy or Runtime EXECUTE; all82 prior SQL resources remain unchanged.

Actual PG18 Source/Test: full Receiving + future Final/continuation Network mutation
denials **276.297s PASS**, fresh84→85 schema proof **10.457s PASS**,0skip. The same
upgrade is also applied to the genuine populated full-Receiving cohort and preserves
all OIDs/owners/ACL/security/search_path/roles/members/defaults, columns/constraints,
old migration checksums and business/scan/receipt/audit facts. Preflight plans the
actual RETURN query without executing an actor command, covering PL/pgSQL lazy SQL
binding. The initial forward attempt's nonexistent movement destination column and
281.540s SERVICE_UNAVAILABLE failure remain retained; the corrected query uses the
existing FK-bound receiving receipt Site. Original RED and both cleanup/privacy
qualifications are preserved, never retagged.

Existing POD storage compatibility was independently RED6.078s on its reviewed-latest
version check, then PASS after only exact reviewed85/history metadata updates;
historical V74/V71 data/ACL tests remain. Six report guards also retained their stale
576 totals: full Linux198 ran192PASS/6FAIL219.024s; after finite total580 correction,
all six plus9source/portable guards PASS15/0skip1.480s. Existing methods, assertions,
allowed skips and historical inventories remain; expected full PG2170+5/H21473+17
are reviewed counts, not a full CI result. Broad Windows partial results are retained
as INTERRUPTED_SUPERSEDED, never PASS or an asserted platform-only cause.

Combined scoped proof **cf14a380cacdbdc2906e14ffafac7b3ec948a109ad95a32cf3a2b15814a71fe5**;
physical/schema/cleanup **0d682a2f2eea946d964ac73da8d226736db89a6e0bc129d6c980155901326752**;
storage/cleanup **26db56656b890362ebcadac67312d2ec8cf53dc6a68c8f45bc8a7ea34bc84992**.
V85 raw SHA256 **768e97c8217de7dbedb8738f86eab4b421265b0e1cd1654564f9c3022e77b573**.
After physical PASS, only the reviewed POD fixture and six numeric guard totals
changed; every Main, SQL and physical-test input remains identical. All registered
credentials and actual five-stage PG/Ryuk/volume/run-label absence qualified.

SOURCE/TEST producer handoff only. Actual onward Sorting/Manifest/Handover/Transport/
Final Receiving and release of the completed old continuation, authoritative Final
Eligibility/Release, installed Native/camera, exact-head full required CI, legal merge,
postmerge and full professional UX/M0–M6 remain. No old V84 Main JAR is presented as
containing V85. Named19443/5743 remain CLOSED/cap43 unchanged; no shared apply, grants,
activation, new window, renewal or Production. Task OPS08 remains TESTING/SYNC_PENDING.

<a id="routed-current-physical-v86-20261210"></a>
### Routed Receiving feeds the existing current physical reader — 10/12

V86 fixes a genuine consumer failure after complete alternate-Hub Receiving:
the old physical chain compared the immutable receipt against the original Trip
destination and failed ELIGIBILITY_UNAVAILABLE (266.673s causal RED, proof
a51ca7204fc64b9e91e47466347ef4635796a0b8735b82fef80ae5275834e5e6).
`V86__routed_destination_physical_read.sql` replaces only the existing
`destination_delivery_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB)` body.
Its route comes from the revision captured by each actual Receiving receipt,
bound to the matching ARRIVE and as-of Trip version, never the mutable current
route pointer. Original non-rerouted route/hash behavior remains byte-compatible.
SCHEMA DESTINATION_DELIVERY_FACTS_1 and every field/signature/OID/owner/ACL remain;
no new function/Runtime EXECUTE/IAM/table/column/role/flag/policy or business write.
All83 prior SQL resources through V85 are unchanged. V86 GitLF SHA256 is
d6e5b92c5305c05040f1b1129355d1b05b35efe612ed78eb32ff4ec6915354c6.

Actual owned PG18 **107PASS0skip**:87 Identity migration cases,12 foundation/
Testcontainers cases and8 genuine/upgrade cases. Routed full Receiving followed
by the real bounded JDBC physical reader passes261.030s: exact2 current Hub-held
Parcels at custody3, captured effective route, one completed leg, immutable
commercial/receipt/audit facts and explicit INTERMEDIATE_SITE blocker. Original
fresh Personal278.719s and Business280.312s still complete both physical legs.
Finance/Workforce/Native/POD-storage/Merchant historical compatibility also passes.
Proof **57ef0156ff3498432b0fe96c203a91d747112192fe7a96ac5dc248230301a647**:
source frozen, all three suites' five-stage lifecycle, actual PG/Ryuk/volume/run-label
absence and all-registered-credential audit PASS. Fresh85-to86 schema preflight
also passes (3cases including two original bootstrap regressions;35c0ea0e).

Finite test-only ReviewedMigrationBaseline lists all84 reviewed scripts, including
74.1; latest/pending expectations reuse this static list, not observed DB/report
counts. Historical target prefixes, checksums, data, ACL and every mandatory case
remain. Unknown future scripts fail the exact Java/portable source inventory.
Full Linux report/portable guard suite **199PASS0skip232.178s**, actual nonroot/
read-only/network-none container absent, proof7f7c44e46eeb645b440eb4bac4100384dac8283d063c4951e84e057c441c2ef2.
Current catalogues: IG582, PG2172executed+5allowed, H21473executed+17allowed.

This is a usable SOURCE/TEST physical producer, not frozen-Final eligibility,
assignment/NONE authority, onward Trip/Final Receiving, release or installed Native
acceptance. Those remaining consumers, fresh Main/Browser, exact new-HEAD CI,
legal merge/postmerge and final five-platform UX remain. Published7f CI is separate:
PG2098PASS/72FAIL/5allowed retained; H21473+17 and Architecture24 are content-qualified
(990915b5), Mobile150/14suite/real Hermes7ad07ab5; Portable job-only attempt2 is
content-qualified83GitCRCs/cold+same-volume restart/23Browser e020cc03. Original
parent-POM HTTP429 and first attempts remain; none is retagged as V86 CI.
Named19443/5743 remain CLOSED/cap43 unchanged; no shared apply/grants/window/
renewal/Production. Full M0–M6/Accelerated Strategy/FullDoD/UX lock and all history persist.

<a id="internal-focus-remediation-20261210"></a>
### Shared internal keyboard focus — scoped accessibility remediation, 10/12

Actual Edge keyboard focus on the existing Internal navigation link, all matching
CSS loaded, measured orange/white2.613301:1 with no border/underline/shadow indicator.
This author-defined indicator falls below the3:1 adjacent-background requirement
in [W3C Non-text Contrast](https://www.w3.org/WAI/WCAG22/Understanding/non-text-contrast.html#relationship-with-focus-visible).
Classification ACCESSIBILITY_GAP, coordinated in PR146/7577764656. The smallest
shared fix reuses existing --iw-navy/#0b2d5b for Internal and Admin focus, including
Admin shipment/chart overrides; selected orange and already-compliant Manifest
button focus remain. No new palette/component/DS, Public selector or business rule.

Same actual Edge/component programme now measures13.630609:1, keyboard and
focus-visible true; before/after captures reviewed and retained. Before proofce75c90b,
after **d25fab9c968576d47716805d4cdadc3354dd69a49a1d2eaa4ccce75a0732efb6**.
Fresh lint/source types, separate strict runtime types, Java test-compile, both
bundles,12original+routed parsers and13UI fixture cases (9Receiving recovery/privacy,
4PublicEstimate) PASS0skip/retries0, source frozen, owned UI server stopped.
Proof **a6ab62b64ddba8c1e5a65b1d7cdf3c3d6f8a8fa621a4c41d04a9ca012eaff453**.
Standalone TS6 CLI/type-def tooling failures remain; explicit ignoreConfig/strict
flags and cached Node24.13.3 types in private tooling resolve them without project
dependency changes. These are component/fixture results, not genuine actor acceptance.

The original genuine Receiving Browser case now checks current actor navigation
via Shift+Tab/Tab and computed indicator contrast, preserving all scan/recovery/
partial-custody/reload/denial/privacy assertions. Its Main fixture advances83->84->85->86
through the existing full upgrade invariants before starting the Backend; it cannot
pretend the V84/V85 JAR covers V86. Fresh V86 JAR/actual Browser acceptance is next,
not yet PASS. Full owned-screen audit/five-platform UX/current CI/merge/postmerge
remain; Public Website source/behavior is preserved, named targets CLOSED/cap43.

<a id="main86-genuine-receiving-focus-20261210"></a>
### Main V86 / actual Receiving keyboard acceptance — current closure, 10/12

Supersedes the preceding pending-Main86 statements for this scoped consumer.
Actual code/runtime **d1fa80912f568b4ff300a24bbab16191c36142eb**, fresh Main JAR
**140371f5803aaa3852fb8d69893b0d4ca5ae70ddbf38b11d317094262b4a8139**:
84exact SQL/2421Main entries, no Test Host, all V85 Main/classes/83resources exact;
package source proof5595cced305b01ae1758a4d8970cd612d151bab0298492af4ec7fcf617d7041a.
The genuine same-cohort83->84->85->86 upgrade preserves all original history,
data, OIDs/ACL/owners/security/roles/members/columns/constraints before Main starts.

Original owning Java test invokes actual authenticated Ops Browser/Main/PG18:
**1Java/1Browser PASS0skip291.090s**, source/HEAD frozen; proof
**09858e9371cfadb6c37fd64e25bcd51c9b40f66a2b3549b91353197a8a7f8061**.
The current actor's selected navigation passes actual Shift+Tab/Tab/focus-visible,
3px indicator and13.630609:1 computed adjacent-background contrast, while selected
orange remains. Original exact current/original receiver, scans/reconciliation,
lost CONFIRM response -> same-original-key receipt recovery, reload/persistence,
unknown404/foreign403/wrong-route412/stale412, scan focus and logout/storage privacy
all remain. Four real Browser commands produce one receiver-held Parcel/custody3
and one same Courier-held Parcel/custody2, one receipt/item/receiving movement,
one OPEN MISSING and four command/audit pairs; original Trip/commercial facts immutable.

Actual PG/Ryuk/volume/run-label absence, five-stage lifecycle, all registered
credentials and closed Backend/relay/retired p12/handles/input PASS:
**2ccfbfcef50908b00b76a2531281aded8193e020beb66016e9fe5f3a631dbeb9**.
Three actual captures viewed:1440x1251
**2c1a78e58af84f9f9dc7b10334e1f1b1b45423b41695704ab72bcf4bf9eb9886**,
1024x1251 **79601545c0535657150cd38085956fda3cb1d8c46eb47e4cdcc176ef2e819342**,
390x1659 **6021e2a6ad3b6c73bdf19e3c8378dfba945f462c007f06f99b81976d69a07363**.
Existing scoped table/header treatment, current Site labels and compact action
remain; deliberate table scrolling remains. No global th/Public styles change,
whole-screen WCAG certification or five-platform visual completeness claim.

This closes the captured shared focus gap and fresh V86 Receiving Web consumer,
not installed Android/camera, full Actual Reroute/onward frozen Final/current-leg
eligibility/release or full OPS08/M3/M4. Exact final-HEAD CI/legal merge/postmerge,
remaining owned-screen audit and final five-platform UX remain. Named19443/5743
CLOSED/cap43, no shared apply/grants/window/renewal/Production. Full M0–M6 persists.

## Onward Sorting at the alternate Hub (2026-12-10)

The source/test cohort contains two parcels received at the same alternate Hub. After complete Receiving, the scoped Sorting detail for each held parcel returned its own Parcel/Shipment binding, UNSORTED, and the exact approved onward link to the frozen Final, including both endpoint versions and link validity. Both parcels still had only one completed leg. Reading Sorting and Eligibility preserved the business snapshots. The fixture has one currently matching onward link.

The PostgreSQL 18 case `linehaulRoutedReceivingFeedsCurrentPhysicalFacts` passed in 270.290 s with zero skips. The first attempt stopped at the V85 schema probe on Windows CRLF before Sorting. The corrected probe still binds the stored function query with EXPLAIN and checks the original OID, privileges, data and migration history. Terminal cleanup and registered credential audit passed. Evidence SHA-256 `b769304eac318b4166fe378a577fe42d11f7b762767cc719c2a23e2904c116f6`.

The Station Eligibility list now keeps the current decision beside the parcel barcode at 390px. The Edge regression initially measured zero visibility for the decision. All 11 Eligibility/Release UI cases passed with the scoped change on c64bd558, including unavailable and denied states. These cases use intercepted API fixtures. Evidence SHA-256 `17a8979aa91fb890d472c158c4abe8d76f1ab6ad1e750de2260c4288fc111450`.

A subsequent isolated PostgreSQL 18 run followed the same two parcels from the alternate Hub through Sorting, Manifest, two-party Handover, departure, arrival and complete Receiving at their original Final. The Final inventory returned both original parcel IDs, custody version 5, two completed legs and a distinct onward Trip. The integrated Eligibility reader returned ELIGIBLE with no blockers for both parcels. The case passed in 289.224 s with zero skips. Terminal cleanup and credential audit passed. Evidence SHA-256 `ddcab2d72e1b837c7bfd79445bbb348fcbdfedf39e5bc8037bc752227bcd18b8`. The subsequent Station Release case reused both original parcel IDs and their frozen Final. It exercised assignment, whole-load scans, Courier confirmation, final Ops confirmation, rollback, concurrent confirmation and released-proof denial. A separate database read verified both parcels with custody version 6, the assigned Courier, and a STATION_DELIVERY_RELEASE movement from the original Final. PostgreSQL 18 passed 1/1 in 329.663 s with no skips. The first post-run check still observed transient Docker resources. The following observation confirmed that the registered containers and volume were absent and the credential audit passed. Evidence SHA-256 `b4119b9c33e1b7c1bb8bd5788247dce05531125869f181654f309bc897d3fb5f`. Installed Native and integrated browser presentation of Final Eligibility remain open.
