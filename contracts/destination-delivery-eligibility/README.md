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

In isolated TEST, BL-405 / V112 validates the initial Pickup movement (1→2) and
every subsequent outbound/receiving pair. The physical count excludes Pickup
itself. A verified incoming Pickup stays visible in held totals and the V90
initial receipt stays immutable. OPS-08 retains the actual incoming receipt.
OPS-09.a withholds its use as last-mile authority, reports
`RESTRICTION_OUTSIDE_POLICY_SCOPE` and keeps the row out of Assignment and
Release. Existing Drop-off, Handback, authorization and API boundaries remain.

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

The initial10b component had no registered restriction provider, physical query,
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
This includes an authorized physical page containing zero rows: availability and
the current applicable policy still require the owning source attestation inside
the issued live transaction. Skipping per-Parcel lookups on an empty page does
not establish source availability or authoritative NONE. Triet owns the pending
typed protocol; this clarification adds no field, provider or authority.
Missing/foreign resources must preserve the existing privacy/error vocabulary.
Read operations must create no assignment, receipt, custody or business event.

### Triết-owned current assignment and terminal-delivery source — proposed port

`CurrentDeliveryFacts` defines the proposed `CURRENT_DELIVERY_FACTS_1` typed
boundary. `Available` carries exact Parcel+Shipment bindings, a versioned
assignment-source attestation, a separate versioned terminal-delivery-source
attestation, and one typed observation of each fact per binding:

- `Present<ActiveAssignment>` means a current active assignment; `None` means
  the owning source authoritatively found no current active assignment.
- `Present<Delivered>` means the owning source found a genuine terminal
  Delivered event and its attempt reference; `None` means the source authoritatively
  found no terminal Delivered event.
- `Unavailable(reason)` means the source could not provide a complete,
  current result. It is not equivalent to either `None`.

Both source attestations are mandatory in every `Available` snapshot, including
an empty authorized physical page. Providers must bind exact requested
Parcel+Shipment pairs to the current site and issued Operations access, read
within the same live transaction, and revalidate source currentness before
commit. A source revision is evidence metadata, not assignment, release, custody
or Delivery authority. No contact/address, proof payload, new route, permission,
table, migration or runtime activation is introduced by this port.

Consumers must call `Snapshot.requireExactRequest(siteId, exactBindings)` before
using an available snapshot; it verifies the exact site and ordered binding list,
including an empty request. The focused `CurrentDeliveryFactsTests` pass is
contract-only evidence and does not establish a provider or integrated readiness.

`CurrentDeliveryPoolEligibility.evaluate` consumes a live `CurrentDeliveryFacts.View`
and an exact requested binding set. It returns eligible only when both current
assignment and terminal-delivery observations are authoritative `None`; active
assignment, Delivered, and both blockers have distinct outcomes. An unavailable
source remains unavailable with its reason, and the view's currentness is checked
before and after the decision. This helper covers only these two predicates, not
the other Delivery Pool eligibility rules or a real provider.

This is a typed contract proposal only. The assignment and terminal-Delivery
providers do not exist on this revision; until they are implemented and
integrated, consumers must treat the dependency as unavailable. No OPS-09
eligibility or producer readiness is claimed.

### Hoàng consumer of the issued physical/current-delivery boundary — 05/12

`DestinationCurrentDeliveryChecks` now composes the published PR123/124 contract
with the actual `DestinationDeliveryFacts.list/detail` callback. It creates that
physical read using the same original native Access, forwards only the existing
native actor/session/securityVersion/request identity, and accepts a transaction
resource only after both original native admission and the live physical View
prove it. Exact held Parcel+Shipment bindings and site are checked before source
disclosure and after projection; an escaped/foreign-thread/foreign-resource Access
is denied. The source must invoke its projection exactly once while it is live.

The entire ordered binding set must match the source snapshot. An empty physical
page still calls the provider and requires both source attestations. Missing
provider/result or an explicit unavailable reason remains unavailable, including
empty pages; no inferred NONE/CLEAR or successful empty Delivery Pool is produced.
Existing `CurrentDeliveryPoolEligibility` maps assignment/terminal blockers, which
the consumer retains as independent predicates. A verified result here does not
evaluate the separate physical, routing or Orders restrictions and is not final
eligibility, assignment or release authority. Metadata retained after the callback
cannot authorize a later write. No JDBC/private SQL, schema/ACL/policy delta,
provider/bean registration, HTTP/UI placeholder or named-target activation is added.

Own16boundary cases plus the11published contract/helper,12physical,17restriction,
6Notice and24architecture cases PASS86/86/0skip/source unchanged:
`transfer-focused-f1ca9836f36b42b0973abaef6496e208`. These provider fixtures prove
consumer behavior, not a genuine assignment/terminal backend or Mobile acceptance.
The five affected inventory/count guards PASS; current expected catalog is
H21144+17allowed,PG1809+5allowed,Identity548/67migrations, not whole-head CI results.

Normal mergead31977 consumes Nam PR121af4b (owning correction1bf4113 and exact
CustomerEntry label fixture8b002ec) plus common Native23c/develop19a7; merge56706ad
consumes typed PR123b9ceabf/PR124dcea768. The catalog conflict retains both Nam
notice regressions and all11typed cases. Nam8b full PG artifact15931952368,
SHA256fb84f0a7899a0ae3026d4168519d5ac61166c7d853ae766cbcff85581fe2e1a5,
is independently requalified against all1787frozen identities/outcomes:
1782PASS+5allowed, including freshPersonal and freshBusiness two-leg cases and
all8Foundation checks. Seven exact owning consumer/fixture source files match
this composition, allowing scoped evidence reuse; that is not new-head fullCI
or a rerun claimed by Hoàng. Namaf4b's own live PG check remains separately tracked.

The whole local guard suite subsequently completes248discovered/235PASS/
13existing Windows-platform skips/0failures in911.308s; no skip policy changes.
Consumed Native source independently passes36/36tests across5suites, typecheck,
lint and target5743 Android export. The first Windows rootDir-glob invocation
discovers0tests and is retained as bootstrap evidence; correcting only the CLI
glob runs all5suites without passWithNoTests, assertion or source changes.
Locked offline dependency preparation first fails ENOTCACHED; a cache-preferring
locked install succeeds with lifecycle scripts disabled and unchanged package/lock.
The reused ownedAVD actually boots and reportsdevice/sys.boot_completed=1;
global ADB/key defaults remain unchanged, no agent permission click or app install.
These are source/build/device readiness results, not authenticated Native/API/PG
physical acceptance.

Native source is now available and the missing-Native/source descriptions in older
checkpoints are superseded. The remaining OPS09.a input is Triet's authoritative
provider implementing the typed contract, including currentness through commit
and empty-page availability. Hoàng has supplied physical facts and this consumer;
neither physical line-haul Trip assignment nor Receiving/Tracking can replace the
last-mile assignment/terminal source. Final HTTP/UI, actual named-target Native/
Web/API/PG, corrected-head requiredCI/legal integration/postmerge and M4 remain.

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
tests passed unchanged. Those initial source-catalog expectations were
H21082+17allowed and PG1742+5allowed, not new full Backend CI/runtime results.
After normal integration of Nam PR120 and the V70 cases, the combined catalog is
H21103+17allowed and PG1766+5allowed, with546 Identity cases and67 migration
resources. These remain source expectations until qualified required CI.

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
fresh/upgrade/ACL/history verification then PASS1/0skip/source unchanged
(`transfer-focused-26a3c552aed34835916cd9680fcdcbc1`), with selected five-stage
lifecycle/credential/resource-absence audit PASS. It preserves old data, roles,
memberships, function OIDs/owners/ACL, schema ACL and migration checksums, while
proving exactly one new Runtime EXECUTE and no new table.
HTTP/final eligibility/UI/full producer acceptance remain unfinished.

## Integrated Orders source and callback lifetime

Nam PR120 producer `eb41867b8d4e6fd7844f4efd53d1fc913506c03d` is normally
integrated at local merge7a8ea31; its V69 bytes are unchanged
(SHA256 `850bbd8c5a8cf1dc360e8ea493bf8e223b3c21e3664759a47530a378d70fded4`).
V70 SHA256 is `5e056ee2a4ea104ca047b3520cea39cf14e7d683cc0264b3532c346c8c389b7e`.
No69/70 named-target activation is implied by source integration.

The physical View composes the real V69 restriction provider on the same native
current-held transaction. Historical pre69 Bookings must remain SOURCE_INCOMPLETE;
neither Receiving nor a read can initialize a restriction source or imply CLEAR.
The callback is synchronous and expires before the issuer transaction commits.
Public Access is rechecked throughout that callback; beforeCommit instead checks
the same thread, writable READ_COMMITTED resource and the captured native actor
through the approved owner function, including current session/grants and exact
source equality. Identity independently revalidates its retained private admission
state. No expired public callback or synthetic admission is reused for commit.

The first combined64-case run retained63PASS/one error at the expired Access
beforeCommit boundary (`transfer-focused-fc840d210bcb4113a3dd1c56f886cbf0`). The
correction follows the existing Receiving transaction pattern and retains source
change, authority-loss, read-only and callback-expiry negatives. The affected
native two-leg verification then PASS11/11/0skip/source unchanged
(`transfer-focused-6cd1034a14d94b0894f46fc5b40b436a`):10 boundary cases plus the
existing genuine two-leg cohort with actual V69 historical consumer. The selected
five-stage lifecycle, container/volume/reaper absence and credential audit also
PASS. Actual final Station custody5/two completed legs/receipts, retired Hub
holdings, paging/detail/foreign denial, finite scope expiry and old physical
history preservation are checked. The other53 cases in the combined run passed
unchanged; this is evidence across two runs, not a claim of one64-case GREEN run.
Driver scan/checklist inputs remain explicit native-component fixtures; no real
Mobile, named-target activation or full producer claim follows from these proofs.

## Required report catalog correction

Published34203f8 retains the scoped native PASS above. Full local report guards
discovered244 cases:229PASS,13existing Windows platform skips and two exact-order
failures. Canonical Linux CI47395432760 independently discovered244 with242PASS/
two identical failures, zero skips: the new mandatory V70 schema case was appended
at the end of the catalog, while its Java method appears immediately after the
Planning schema case. The correction inserts only that same mandatory name at
the exact source position. All546 Identity names,67 migration resources, suite
membership, aggregate totals and existing negative/skip policies are unchanged.
Both failed guards and two related catalog/counter guards then PASS4/4. The
original failed run is retained; downstream Architecture/H2/PG stopped on their
failed guard prerequisite, not a Java discovery/result. Corrected-head required
CI still must qualify. Portable34203f8 was live and preserved at this checkpoint.

## Original booking and final-Station predicate — continuation

`DestinationPhysicalChecks.read(DestinationDeliveryFacts.View, Binding, projection)`
composes the issued physical View with the existing owning
`StationParcelRoutingReads` port. Workflow captures the physical resource only
after that port presents it to the actual View; there is no JDBC/private SQL,
new source, inferred route or duplicate custody engine. Current authority and the
exact held Parcel+Shipment are checked before and after projection. The bridged
Orders Access is thread-bound and expires at the end of this read, even if its
enclosing physical callback remains open. Copied metadata is not a capability.

The native physical source proves the consecutive genuine custody/receipt chain;
this predicate compares its final Site/Receiving with immutable original booked
service, dataset and destination area. A current Hub origin may differ from the
Customer origin; it must not be relabeled or rejected for that difference alone.
A Hub in the final booked area still has INTERMEDIATE_SITE. Intake without a
Receiving has NOT_RECEIVED. Wrong current area, last-leg service/dataset/final-area
mismatch and exact persisted affected OPEN discrepancies retain all applicable
blockers. Malformed/incomplete physical or booked source remains Unavailable;
foreign bindings/resources deny the whole projection.

A Verified result is only this physical/original-route predicate. Complete current
Orders restrictions and Triết current assignment/terminal source remain separate
mandatory inputs to a full eligibility decision. No new HTTP, assignment/release,
table, permission, DB EXECUTE or target activation is added by this composition.
The scoped12-case boundary catalog and actual two-leg original-route composition
PASS in one consolidated54/54/0skip/source-unchanged run
(`transfer-focused-42441135ac0540e6ac5314186cd7e95d`):12 physical/original-route,
17 restriction and24 architecture/negative cases plus the existing native-PG
two-leg wrapper. Selected five-stage lifecycle, credential audit and actual
container/volume/reaper absence PASS; all five compiled WIP source fingerprints
match. Actual original Orders/Pricing ports are consumed at the Hub and final
Station. The Hub shares the final booked area but retains INTERMEDIATE_SITE;
final Receiving matches original service/dataset/area, while exact affected OPEN
cases remain blocking. No old custody/receipt/history hashes change. Component
Driver observations/checklist remain fixtures, not Mobile or named-target UAT.
Combined source
expectations become H21115+17allowed / PG1778+5allowed; Identity546 and67 migration
resources stay unchanged. Four affected source/count guards PASS. Named5743/19443
and their existing actors/grants/leases/flags remain unchanged.

## V69/V70 upgrade inventory correction — 05/12

Parent9d4 Backend47396374222 completed with1741PASS/25assertions/0errors/
5allowed skips across1771 discovered cases. Digest-qualified PG artifact15881348879
(SHA256715712e5a947945abd86e3c8adc0c04e8e53375d9d9c8db2e44e2c40ecf14576)
identifies stale latest-upgrade/table inventory, not a timeout. All existing
preservation, data, checksum, owner, ACL, negative and rerun-zero checks remain.
Nam PR120 correction2bfed8da1daf1b322980a5a9ba487799e5b6ef75 is normally integrated;
its V69 producer has66 resources, while this V70 consumer has67. Eight numeric/
comment/version-list conflicts retain the exact nine-file locally verified V70
bytes. No production, SQL, test identity, skip policy or CI timeout is changed.

Local RED verifies four representative failures (schema inventory, two historical
upgrades and Merchant R01). Corrected selected native-PG run
`transfer-focused-df0a874ed787442094ed6d549ff7aff6` executes24/24PASS/0skip:
17 Identity migrations, four delegated Courier/Workforce/Finance/Merchant cases
and three schema/Tracking/Notice cases. All compiled WIP fingerprints are unchanged.
Three owner suites retain15 coherent lifecycle stages; actual container/volume/
reaper absence and credential audit PASS. Exact table-owner inventory additionally
cross-checks201 canonical-owner tables. The separate Foundation case was NOT
executed locally; it remains required in full corrected-head CI. This is selected
local evidence, not25/25 or full-CI success.

Application sourcec9e6a57 Portable47400212156 attempt2 is SUCCESS with qualified
artifact15877442147/SHA256f429082b7c04d0c6be21a55e3b3357bb9ddc536042404627f44eedc438854006:
67 exact source migrations, cold/restart, ACL/operator boundary and HTTPS foundation.
Original attempt1 HTTP429/zero Java and exactly one bounded recovery are retained.
Corrected integration-head required CI remains mandatory. Named5743 stays93eedbb,
V69/V70 uninstalled and new flags OFF; actors, grants, leases and volumes unchanged.
Native/privacy/transport/assignment/Delivery-POD and full same-target acceptance
remain open with their owning producers; no task or milestone DONE is claimed.
## Fresh Personal source through both physical legs — 05/12

The additive native-component case
`destinationDeliveryFreshPersonalSourceRemainsCompleteThroughBothPhysicalLegs`
starts with current schema and enables the existing V69 writer only in its
isolated TEST browser host. Actual Customer Booking creates four revision1
BOOKING_BASELINE rows for the original and untouched comparison Shipments.
The same original two held Parcels complete the existing native-component
handover/transport/Receiving/current-leg commands; Driver/checklist and policy
activation remain explicit fixtures, not genuine Mobile or named-target UAT.

At both Hub and final Station, the actual JDBC Orders provider is consumed inside
issued Operations current-held Views. Exact binding/policy/revision1 and no Orders
blockers are verified; Source rows remain byte-hash unchanged by reads. Hub remains
INTERMEDIATE_SITE and applicable physical OPEN discrepancy blockers remain at both
sites. Complete restriction source is not a full ELIGIBLE or assignment decision.

Fresh case PASS1/1/0skip/source unchanged:
`transfer-focused-90aa165329364c54950022fdbd6f1d7a`.
Historical case independently PASS1/1/0skip/source unchanged:
`transfer-focused-ed5abd5d51d644909f979725343186e0`; pre69 Bookings still return
SOURCE_INCOMPLETE. Both runs have the same8 compiled WIP fingerprints and each
passes five-stage lifecycle/credential/resource-absence audit. This is evidence
across two executions, not one2-case GREEN run. Seven affected finite inventory/
count guards PASS. The new mandatory case adds1 PG result: Identity547,
PG1779+5allowed expected; H21115+17allowed and67 migrations remain unchanged.
Production/SQL/authority and named5743 are unchanged; fresh Business composition,
final eligibility API/UI, Triet assignment/terminal/Native and full same-target
M3/M4 acceptance remain required. Parent ae90 required5checks are qualified;
this test follow-up needs its own exact-head required CI after publication.

## Fresh Business retained-notice reproduction — 05/12

The new mandatory `destinationDeliveryFreshBusinessSourceRemainsCompleteThroughBothPhysicalLegs`
case is a **RED reproducer**, not Business source-ready or M3 acceptance. It reuses
actual Customer enrollment/verification and Business browser Booking, labels and
site-bound Operations intake. Organization/IAM/tariff provisioning is explicit
isolated canonical operator setup, not Merchant approval UAT; Driver/checklists
remain native-component fixtures. Four fresh V69 baseline rows and two genuine
Business booking receipts are verified before the existing physical engine runs.

Business browser PASS reaches intake/Customer read-back. The existing first-leg
handover/transport/Receiving facts reach retained-notice composition, where the
worker-count assertion is RED (expected one notifiable event row, actual zero).
An explicit same writable READ_COMMITTED/10second first-event transaction exposes
`NOTICE_SOURCE_UNAVAILABLE` through repeated `LinehaulOccurrences.findLifecycle`
inside actual Initial-Owner/Identity/current-source verification. Root cause is
not yet classified as producer, consumer or timeout; no timeout/currentness/recipient
check is removed. The new Business two-leg eligibility assertions are **not reached**.

Evidence: `transfer-focused-b8f9839d009c4bcf9640ba1735b8f9c8` count RED, then
`transfer-focused-f9a47f711c8540a4bc44069af7e1bbfe` explicit-source ERROR;
both source unchanged/0skip. Each five-stage/actual container-volume-reaper
absence/credential audit PASS while the test remains FAIL/ERROR. Earlier browser
navigation RED and the uncorrected line-ending retry are retained separately;
the browser now uses the existing Documents tab for Business label download.
Report guards165PASS on the unchanged finite catalog: Identity548,
PG1780+5allowed expected, H21115+17allowed and67 migration resources.

The exact same original event-count, no-transport-notice, replay and custody
assertions remain. Recipient assertions now bind Personal to its actual owner,
and Business to its actual initial Owner plus exact Organization/facility;
no Personal owner_id or synthetic fallback is used for Business. The confirmed
failure/disposition request stays in the [existing handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/111#issuecomment-7402008502).
Production paths, SQL/ACL, named5743 activation and authority are unchanged.

Preserved Personal regression on the final reproducer helper is PASS1/1/0skip,
source unchanged: `transfer-focused-8d1ad5d2b3f14d859ae273189882e382`.
Its seven compiled WIP fingerprints exactly match the Business ERROR execution;
each execution has the qualified five-stage/cleanup/credential audit. The finite
CI catalog is byte-identical to the earlier165-guard PASS execution. These are
separate Personal PASS and Business ERROR runs, not one two-case GREEN execution.
The draft follow-up publishes the reproducible test failure; it is not an
installation-ready or CI-qualified replacement for the preserved cba source.

Parent cba required5checks are now independently qualified SUCCESS. PG artifact
15912527205 SHA2565311071fe73d0ddb44d2d7dc98801a0f3c24918724f51e0ee80a0ed4c70d4418
contains1779PASS+5allowed/1784 exact frozen identities, including all8Foundation
and fresh-Personal two-leg casePASS. This parent catalog excludes the Business
reproducer published at42f6933; it remains ERROR pending the owning diagnosis.
Nam ACK_RECEIVED and is measuring consumer currentness/source re-entry; exact42
reproducer and preserved Personal regression were acknowledged in the existing
handoff. No root cause, Business readiness or M3 completion is inferred.


## Measured Business deadline mechanism — 05/12

The actual Business first-notice transaction was observed with a test-only owning
source delegate, base42f6933 plus two exact-fingerprinted observation files. Every
call/result and source/currentness/recipient/timeout check remained unchanged.
Evidence `transfer-focused-d463a5d1579e443eb7709f1898061998`: ERROR1/1/0skip,
source unchanged, Business browserPASS; source1752 EVENT_LIFECYCLE calls in10040ms,
summed source6302ms and maximum individual call16ms. The last failing call took1ms;
the10second transaction deadline was already-1ms before it and-3ms afterwards.
Resource was present/unchanged, transaction active/writable READ_COMMITTED.
This confirms deadline expiry before the final read in this genuine execution;
it does not show one slow5second EVENT query or resource replacement. The owning
consumer is investigating repeated source/Identity/initial-Owner verification;
no timeout increase or currentness/recipient check removal is accepted as proof.

Canonical five-stage/actual container-volume-reaper absence/credential auditPASS
retains the testERROR. Both observation source files and fingerprints are archived
under that evidence's `observation-source`; the temporary observer was removed
from active app sources, which again match published42f6933. The exact reproducer
remains available to Nam. After user pause/resume, the same original5743 five
containerIDs/images/eight volumes were restarted in namespace dependency order;
full frozen V68 snapshot and strict existing-CA HTTPS login+9unauthorized boundaries
PASS.65migrations/220tables/209oldtable hashes and old authority remain unchanged.
No new login/grant/migration/physical action or Business/fullM3 readiness is implied.

## Peer integration verification — 05/12

Normal integration0cdaf102d742bbb665e986328484076bd41b22d9 consumes Nam Network
fixture correctionfb47058 and Tracking presentation tipe2af575 (UI source0ea5c2a).
All existing Hoang Task/Increment rows and both owning Customer evidence tails
are preserved. Backend production, SQL, finite CI catalog/workflows and portable
configuration remain identical to published42f6933; no named target is upgraded.

Tracking parser/summary10tests, lint and Customer build/typecheck PASS. The selected
presentation execution has30PASS/1FAIL; the unchanged exact Management read-error
case subsequently passes isolated. All31case identities are covered across two
executions, not one31GREEN run. The first failure is retained; its cause is not
established and no speculative product or assertion change is made. These are
intercepted presentation fixtures, not genuine M3 acceptance.

Genuine isolated Network verification first fails before browser at the valid
tariff snapshot assertion (expectedAVAILABLE/actualUNAVAILABLE), evidence
`transfer-focused-f00b98ea633f44c0a283179470e96b10`. This differs from Nam's fixed
coverageReady DOM race. A subsequent run with only failure-diagnostic test
instrumentation is PASS1/1/0skip/source unchanged, including all3 genuine
HTTPS/browser cases and API/PG invariants:
`transfer-focused-9c99961f00594b2d81e0da01936379eb`. Each execution independently
passes five-stage actual resource-absence/credential audit; the first remainsFAIL.
No failing-snapshot diagnostic is emitted in the PASS run. Thus the original
snapshot failure is NOT_REPRODUCED, not causally fixed or classified as an
environment defect. The diagnostic retains original timestamp, future-time guard,
assertion, timeout and permissions; only a future failed assertion records safe
clock offsets and owning catalog/rules read outcomes, without private records.

This is scoped integration evidence for the supplied Network/UI increments.
Business notice deadline/currentness correction, Triet typed current-assignment/
terminal source and Native privacy/transport integration, final eligibility
HTTP/UI, same-target acceptance and exact-head required CI remain incomplete.
Draft119 is not installation-ready or M3/M4 DONE; publication is SYNC_PENDING
until normal develop integration and post-merge acceptance.


### Owning Business notice correction handoff — Nam, 05/12

The published42Business RED is consumer callback amplification, with genuine
1752EVENTcalls reaching the unchanged10s transaction deadline. Nam's bounded
`RetainedShipmentNotices` correction uses the immutable initial-Owner reference
without recursive discovery during each nestedIdentityproof, while preserving
current source/scope/resource/thread, Identityeligibility/version/commit and
MerchantOrg/member/read/facility checks. Discovery is bracketed before/after the
synchronouscallback; no current authorization/source cache or timeout/SQL/ACL
change. See the canonical [Notification design](../../specs/028-notifications-analytics-sla/design.md).
The exact Personal+BusinessBrowser/native-component/PGregression is2PASS/0skip,
with original custody/receipt/restriction/notice mapping and unchanged fingerprints;
Driver/checklist inputs remain componentfixtures. Required candidateCI, legal
integration, consumerACK and named-target/Mobile/fullM3/M4 remain separate.
Nam's source handoff provides this verified scoped correction, never supplies Triet's
missing assignment/terminal/NONE facts or turns restrictionCLEAR intoELIGIBLE.


### Final OPS-09.a read wire — local consumer implementation

Status: `LOCAL_SOURCE_IMPLEMENTED`, **not PRODUCER_READY**. The original87-line
wire proposal is preserved with its exact47827b35 SHA256 in the private checkpoint
backup. This continuation implements the already accepted bounded Operations
read; it changes no policy or authority. Nam's [technical feedback](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7437755022)
confirms compatible minimal disclosure, physical total/cursor, per-row UNKNOWN,
known blockers and assignment-time revalidation. No extra approval chain.

Exact [OpenAPI](../openapi/destination-delivery-eligibility.yaml) documents:

- GET `/api/v1/ops/sites/{siteId}/delivery-eligibility`: optional exact `parcelId`
  OR `after`, plus `limit` default25/max50; canonical nonzeroUUID, closed query,
  no repeated keys or body. GET `/{parcelId}` has no query/body.
- Existing native OPERATIONS admission and exact-site SITE_READ,
  STATION_INVENTORY_READ, RECEIVING_READ, DELIVERY_ELIGIBILITY_READ; owning active
  Site/environment/capability checks and default-off deployment flags retained.
- `DESTINATION_DELIVERY_ELIGIBILITY_1` closed Page/Detail: Site, Parcel/Shipment,
  stored canonical barcode, custodyVersion, minimal immutable booked route,
  ELIGIBLE/INELIGIBLE/UNKNOWN and all closed reasons. No PII/Courier/source IDs,
  Finance, POD, new caller/permission/EXECUTE/table/membership or target activation.
- `totalHeld` counts authorized physically held rows, never eligible rows. Keyset
  operates over that exact Site/held projection. A genuine blocker establishes
  INELIGIBLE while retaining missing-source reasons; without a blocker incomplete
  per-row facts yield UNKNOWN. Only complete clear facts yield ELIGIBLE. DSP may
  admit only explicit ELIGIBLE and must revalidate in its own write transaction.
- Global absent/disabled/incompatible/unverified source/policy yields503
  ELIGIBILITY_UNAVAILABLE, including zero physical rows. Both current-delivery
  source attestations and owning Orders availability are required. No fabricated
  Parcel/binding, NONE/CLEAR, successful empty result or bean-presence inference.
- Existing finite failures:400VALIDATION_FAILED/401SESSION_INVALID/
  403AUTHORITY_REQUIRED/404RESOURCE_NOT_FOUND after authority/503unavailable;
  current no-store/private-read protections, no new generic error envelope.

`DestinationDeliveryEligibilityWorkflow` composes the original issued physical
View with Orders labels/routing, restrictions/availability and
`CURRENT_DELIVERY_FACTS_1`: one physical read, same native caller/resource/thread,
live nested projections, owning private currentness rechecks through commit. No
duplicate issuer/transaction/fallback provider and no read side effects.

`/ops/delivery-eligibility` reuses Operations session/shell/styles, exact barcode
locator, physical total/keyset, detail and all reasons. Missing source, lost
permission/session and late responses clear previous private decisions. Route/
status filters and assignment/release actions are omitted because this read
increment provides no such filter/write contract. A barcode is only a locator;
labels and custody/decisions always come from current server sources.

### Read consumer verification — 06/12

-80related Java +24Architecture PASS/0skip; typecheck/lint/Customer build,
8parser cases (5new),5intercepted UI cases and3catalog guards PASS.22new Java
identities are required in both DB modes. Expected complete catalog H21185+17
allowed and PG1850+5allowed is **not** a completed new fullCI result.
-Initial77/80 FAIL evidence is retained: repeated fixture reads used changing
`Instant.now`; fixed timestamp and explicit source-change-denial assertion correct
that fixture without weakening a production guard. Strict OpenAPI passes0errors/
0warnings/0ignored; initial localhost lint error retained/corrected to deployment
origin, no suppressed rule. A nonexistent architecture selector was not counted:
actual ArchitectureTests/ArchitectureNegativeFixtureTests separately executed24.
-Evidence `.demo/hoang-phase2-20261130/ops09-read-consumer-local-qualified-safe.json`;
fresh Java `transfer-focused-bd3c417535c0450b8b9f6ee644481351` and
`transfer-focused-ab0b9d20ebcb485495db0badd1c7c67d`; Web
`ops09-consumer-web-6695731089e84d97a5217d2e5d404388`. Post-run tracked line-ending
normalization has no semantic application changes; fingerprints verified.
-Remote PR119 remains Draft/e2d44 with its PG145788773375 live. Local source awaits
safe publication after that run terminates, then requires its own exact-head CI.
No push cancellation, stale-head substitution or full-workflow recovery.
-Nam Notice/currentness/Orders availability outputs are consumed; no redo requested.
Triết's actual assignment/terminal provider+registration (both source attestations,
even empty bindings) remains missing. No source/HTTP/UI deployment or genuine
same-target Personal/Business/Native acceptance is claimed. Legal merge/postmerge,
actual release/POD and shared fullM0–M4 DoD remain required. New grants/windows/
migrations/ACL and business mutations are zero.


Follow-up verification on the same Backend/CI source: **full local H21185PASS +
17allowed skips /1202exact identities**, no missing/duplicate/new skip; frozen
catalog and canonical Surefire-name mapping independently qualified in
`.demo/hoang-phase2-20261130/ops09-local076-full-h2-qualified-safe.json`.
All447Web unit cases PASS on076765d; this is local regression, not a GitHub check.
Initial Site-directory failure now has an explicit retry action instead of a
permanently disabled form or fabricated empty state. Current component
Typecheck/lint/Customer build and **6intercepted UI cases PASS**, including the new
directory-unavailable→retry case, in
`ops09-directory-retry-4e48e04b16284cc9bada2080ccc3080d`. Backend/CI source and
previous447unit inputs are unchanged by this component-only fix. Full remote
current-head CI and genuine producer/runtime acceptance remain required.


### Safe publication after e2d44 terminal and common b3 — 06/12

The earlier live-PG/push-hold statements are now historical. Exact e2d44 PG job
145788773375 endedFAIL: artifact15950799283/SHA256
`ce3b9084b7d8e042514dead8d83155e764c80b7dac087c0e7afaa913655c3a6e`
qualifies1833exact identities,1827PASS/1ERROR/5allowed, no missing/duplicate/newskip.
Only `PostgresTestcontainersTests.shipmentNoticeFreshUpgradeExactAclImmutableDedupStateRollbackAndConcurrency`
errored; both freshPersonalBusiness cases and every other required identity passed.
Sanitized runner classification is UNCLASSIFIED; private raw diagnostics are not
uploaded and no root cause is claimed. **This is not fullCI PASS.**

The exact failing case was separately reproduced on unchanged owning source in
isolated PG:1PASS/0skip, Maven35.781s, five selected lifecycle stages, owned
container/volume/reaper absence and credential audit PASS. Evidence
`transfer-focused-4b1c989c90b0403bbe67ad411b7a6ef8`; frozen artifact qualification
`.demo/hoang-phase2-20261130/ops09-e2d44-pg-failure-qualified-safe.json`.
Owning Notice composition/storage/case and SQL bytes match Nam235/e387, whose
exact PG1788+5 was independently reported qualified before legalmergeb3. A local
PASS does not explain/erase the CIERROR; no bootstrap/flake diagnosis is asserted.
No recovery/full-workflow dispatch or test/timeout/business-code weakening.

Smallest diagnostics gap: for this exact known Notice case only, CI may emit the
literal NOTICE_SOURCE_UNAVAILABLE kind when present and one allowlisted owning
test source file/line. No raw message/stack/SQL/identity/token/PII; unknown case,
frame, method, filename, range or injected suffix yields no context.48classifier
privacy/regression tests PASS. This locates a later failed observation, never
changes verifier outcome or authorizes a rerun. Full report guard suite separately
passes173tests on unchanged report/inventory source. The initial insertion into
the wrong browser helper was caught by tests and corrected before publication.

Normal merge37e8cde consumes actualdevelopb3b91404/PR125 with **identical whole
application/CI source** versus5da790b; two append-only empty-peer trace conflicts
were resolved retaining all local additions. Later changes are bounded diagnostics
and metadata, not backend business logic. Nam's exact CUS05.d/f requested evidence
is appended in the existing Task Directory, retaining actual IN_PROGRESS/history;
not independent Hoang19443 acceptance or a combined5743/19443 E2E.

Current UI6cases also pass desktop1280 and mobile390px overflow/navigation checks;
local fixture screenshots were visually inspected, not genuine runtime evidence.
Proof `ops09-responsive-ui-b9c0e7e46e104a05bc2e82860c60847e`. Shared cap remains0/43
per latest closed-target readbacks/ACK; no new window/renewal or19443 mutation.
The new API/UI/diagnostics/common-base publication requires its own6checks and
real current-provider/same-target acceptance before eligible producer readiness.


<a id="ops09b-release-boundary-20261206"></a>
### OPS-09.b release boundary — 06/12

Focused brownfield assessment against public consumer4b1dc31, actual developa30cc2e9,
[OPS-09](../../docs/tasks/02-hoang/OPS-09.md),
[CUR-03](../../docs/tasks/01-triet/CUR-03.md) and
[Spec014](../../specs/014-delivery-dispatch-and-route/spec.md), BC-071/072.
This section records an integration gap and executable handoff requirements. It
accepts no new wire fields, permission codes, schema, issuer, provider, EXECUTE,
activation or IAM window; no release implementation/runtime PASS is asserted.
Canonical task status remains only in the Task Directory.

**Pool admission and release have different assignment predicates.** Assuming
other physical/Orders predicates are complete/current, the existing contracts mean:

| Current authoritative observation | OPS-09.a / unassigned delivery pool | OPS-09.b prerequisite |
|---|---|---|
| Verified assignment `None`, terminal `None` | May be `ELIGIBLE` | No active assignment: release must deny |
| `Present(ActiveAssignment)` for this exact Site/Courier, terminal `None` | `INELIGIBLE` for the unassigned pool | Assignment predicate only is satisfied; genuine exact-set handover and its own write authority are still required |
| Active assignment for a different Courier/Site/version | `INELIGIBLE` | Deny; client-selected IDs do not authorize a handover |
| Genuine terminal `Present(Delivered)` | `INELIGIBLE` | Deny; operational events cannot override terminal delivery |
| Either global source `Unavailable` | Existing503, including empty pages | Fail closed without any release effect |
| Incomplete row with no known blocker | `UNKNOWN` | Deny; missing evidence is not a clear decision |

A copied `ELIGIBLE` status is not a write capability. Conversely, an assignment
which legitimately removed a Parcel from the pool must not by itself make a
correctly assigned handover impossible. Release must apply its positive exact
assignment predicate and freshly revalidate all remaining physical/Orders/terminal
conditions inside its own authorized, locked transaction.

**Smallest additional assignment input for CUR-03.**
[CurrentDeliveryFacts.read](../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/CurrentDeliveryFacts.java)
accepts caller-provided ordered Parcel/Shipment bindings and returns facts for
those bindings. It does not discover or attest the complete load of an assignment.
Its access extends the original native Operations physical reader; it is not a
Courier ingress or a source of Courier read/write permissions.

Triet's owning assignment contract therefore needs to issue the current assignment
identity/revision, exact Site and assigned Courier, complete canonical Parcel+
Shipment set and source-currentness proof to the properly admitted consumer.
Completeness must come from that source, not the visible50-row eligibility page,
UI selection, a caller-supplied set or a second independent custody query. Existing
CurrentDeliveryFacts calls retain their0..50 limit; the assignment contract must
define complete-load cardinality/paging and coherent revisions without truncation.
Keep the same original resource/thread/transaction and private commit-time checks;
reassignment, cancellation, revoked authority or any source change must invalidate
old scan/confirmation proofs before custody can move. Missing/unimplemented source
remains unavailable. **Do not delay the urgent OPS-09.a provider for this separate
M4 load contract or for full DSP-01/CUR-03 completion.**

**Reuse and actual write-boundary gap.** Existing
[LinehaulHandover](../../app/backend/src/main/java/com/elogistic/backend/dispatch/api/LinehaulHandover.java)
binds commands to a Trip and the approved linehaul actions. Frozen
[V64](../../app/backend/src/main/resources/db/migration/V64__linehaul_two_sided_handover.sql)
and forward
[V65](../../app/backend/src/main/resources/db/migration/V65__linehaul_transport_destination_receiving.sql)
retain Trip/assignment/confirmation foreign keys, typed movement causes and the
current-holder guard. The Site-to-Courier branch requires an actual
OUTBOUND_HANDOVER movement; Receiving has its own separate cause. These cannot
be repurposed by inventing a Trip/Seal or claiming TRANSFER_HANDOVER covers M4.

Reuse `pilot_custody`, `custody_movement`/items, operation receipts/audit, current
native admission and original-key recovery. A later exact forward amendment must
supply a typed last-mile cause, genuine two-party scan/confirmation binding,
assignment/currentness enforcement, exact new permissions/closed EXECUTEs and any
required source projection. Preserve every old guard/FK/history/ACL and immutable
migration; no parallel holder store, direct Runtime private DML or generic mutation.
The exact amendment depends on the real owning assignment/source contract and is
not manufactured by this assessment. Owner authority is required for a material
new IAM/DB/runtime delta under AGENTS8.1/Goal11, not a technical ACK or new reviewer
chain. No activation is authorized by this document.

**Acceptance inputs for the eventual accepted implementation (planned, not run):**

- CUR-03-U01/M4-02: genuine assignment of the same2Parcels, current Station and
  assigned Native Courier; each side scans/confirms its exact load. Only final
  valid two-sided commit creates one movement/receipt/audit and changes holder;
  assignment, either party's scans or Courier confirmation alone do not do so.
- A1: verified unassigned pool eligibility cannot release; a correctly assigned
  Parcel is absent from the unassigned pool yet may satisfy the release assignment
  predicate. A different/missing/stale assignment, delivered fact or unavailable
  source produces no custody movement.
- A2:1of2, extra/duplicate/wrong-barcode, incomplete load/paging or stale scans
  cannot satisfy an exact set. The owning label source supplies canonical labels.
- A3: reassignment/cancellation/revocation/source mutation between scan and commit,
  escaped/cross-thread proof and cross-Site/purpose requests deny or roll back the
  entire operation. Both current actors and all source/physical versions recheck.
- A4: same-key original-input retry/response-loss recovery has one effect; changed
  binding conflicts. Concurrent Couriers/final confirmations retain one holder,
  one committed exact set and no duplicate receipt/event; mandatory audit failure
  rolls back all effects. Current-held and recorded-own-receipt reads stay distinct.
- A5: reload both actual portals and read back the same PG records. Genuine release
  receipt/holder only enables the later Courier start workflow; it is not itself
  OUT_FOR_DELIVERY, an attempt, Delivered or POD. Old handover/Receiving histories,
  booking/finance snapshots and closed windows/volumes remain preserved.

Next executable producer request is the smallest assignment-issued load contract
and its currentness/authority boundaries, alongside the already pending priority
CurrentDeliveryFacts provider. Exact release API/schema/permission design follows
those owning facts; independent OPS-09.a work and its current CI continue.

### Owner-approved read-source supplement, 2026-12-06

Triết explicitly approved the bounded LOCAL/TEST proposal in this session after
[the concrete dependency disposition](https://github.com/phamquoainam/logistics-capstone-project/pull/124#issuecomment-7451662805).
This supplements the earlier exclusion of new Dispatch storage only for the
following four proposed source/revision objects and their immutable INVOKER guards.

- `dispatch.delivery_assignment_source` and `dispatch.delivery_assignment_revision`
- `orders.terminal_delivery_source` and `orders.terminal_delivery_revision`

Existing runtime SELECT/INSERT is limited to these new objects. Current Identity,
existing-table ACL, actor/membership, custody, payment and production boundaries
remain in force. A source catalog carries its own reference/revision, schema,
environment and policy availability. An exact Parcel+Shipment revision explicitly
records the initial absence of assignment or terminal Delivery. A missing catalog,
policy, schema, revision or unsupported history yields Unavailable, including on
empty authorized pages. Reads cannot initialize a source.

Only a newly committed-through-application Booking transaction can initialize its
complete new Parcel set, with its original receipt and current resource-bound
admission. Initialization joins that transaction and rolls back with it. Personal
and Business normal entry points both need this wiring. Existing cohorts require
a separately authorized owning reconciliation and receive no historical backfill.
The two domain owners expose public ports to workflow orchestration and retain
private currentness checks through commit. The composed reader joins the original
issued physical resource/thread/transaction and validates exact Site and ordered
bindings before/after projection. Empty input still verifies both source catalogs.

This supplement permits source initialization/read implementation first. Genuine
assignment/reassignment/release mutations and terminal Delivery/POD writes still
need their respective accepted operation authority and policy. DEC-15/16 and
BC-073 decisions continue to bound the later POD producer. Readiness and runtime
acceptance must be reported per actual evidence on PR123/124.
#### V71 implementation and configuration

The bounded initial-absence provider is implemented by
`JdbcCurrentDeliveryFacts` and the owning `JdbcTerminalDeliveryFacts` public port.
`CurrentDeliveryConfiguration` and `TerminalDeliveryConfiguration` register them
under `customer & identity`. `FreshDeliveryBaselineWorkflow` composes both public
owners inside each genuine first Personal/Business Booking transaction. Replay
returns its original receipt before initialization. The source registries carry
separate generated references/revision1 and explicit environment/schema/policy
metadata. The migration creates no Parcel observation or business event.

Compose forwards these settings, all inactive by default.

- `ARGOPOST_CURRENT_DELIVERY_FACTS_ENABLED=false`
- `ARGOPOST_CURRENT_DELIVERY_FACTS_POLICY_REFERENCE` requires `M4-CURRENT-DELIVERY-FACTS-20261206`
- `ARGOPOST_CURRENT_DELIVERY_FACTS_POLICY_VERSION` requires `1`

The environment must also be LOCAL/TEST, customer rollout SANDBOX and free of
production/prod profiles. Actual physical reads still require the existing native
DestinationDeliveryFacts gates and finite Site permissions. This source change
has not activated either shared target or a runtime authority window.

Lock ordering is terminal-source then assignment-source, ascending canonical UUID
text within each source, for both shared readers and exclusive initialization.
Locks remain held through commit. The callback view is resource/thread/lifetime
bound. Each owner privately verifies its source/policy through commit, while the
physical owner retains native identity and held-resource revalidation. The SQL
guards require the genuine same-transaction Booking receipt and complete new
Parcel set. Existing records keep missing history and yield Unavailable.

Supported observations in this approved increment are explicit fresh-Booking
NONE. Positive assignment or Delivered observations, complete Courier load,
Station release, DeliveryAttempt/POD and events still require their genuine
owning mutations and accepted authority. Unsupported state cannot become NONE.
The registration is a bounded initial-absence source, with native same-target
consumer acceptance still pending.

Scoped verification uses actual PostgreSQL18, production Booking HTTP/filter and
Personal/Business persistence. Physical admission in the aggregate source probe
is a clearly marked fixture, so these tests establish storage/transaction behavior
and do not establish native Operations eligibility or full Runtime Acceptance.
The two new mandatory PG cases cover initial absence/replay/history isolation,
exact binding and Site denial, escaped views, policy invalidation through commit,
shared locks, atomic rollback/retry, forward V70-to-V71 ACL/checksum preservation.
Source artifacts and readiness are published in existing PR123/124.

### Hoang consumer composition of initial-absence source — 06/12

Pinned producer `de33435429b8f27968b5197e39773c61001862dd` is normally
composed with public1194b/localdd87833. Scoped run77 gave75PASS+2ERROR/0skip:
explicit S003 browser testHost had not imported the new registration/Booking
initializer, so native consumer correctly returned ELIGIBILITY_UNAVAILABLE.
Only the fixture imports/configuration were completed; genuine Booking must now
persist4NONE revisions per owning source. No backfill/fallback/producer change,
permission or deadline relaxation. Both affected fresh Personal/Business native
component regressions then PASS/0skip/source unchanged. They compose the real
V71 provider with the consumer at Hub/finalStation/emptyHub, preserving known
OPEN holds as INELIGIBLE, verified initial absence, disabled-source failure,
original15s grant expiry, source/commercial fingerprints and real two-leg state.
The inherited75cases (including owning2PG) remain compatible;173reportguardsPASS.

Private qualified evidence is `producer123-de334-consumer-qualified-safe.json`
in the existing Hoang checkpoint; the original2ERROR run is retained. This is
component integration, not V71 Mobile/same-target/fullM3M4 E2E or new-headCI.
5743 genuine Web/Mobile/Receiving and cap0 evidence is separately published at
[existing119handoff](https://github.com/phamquoainam/logistics-capstone-project/pull/119#issuecomment-7440970767).
New owning Nam786/F01 and TrietF02/b777 output is received and must be consumed
at its own exact source; the results above do not replace its required checks.

Nam review F02 narrows effective V71 runtime privileges to SELECT on the two
migration-owned source catalogs and SELECT/INSERT on the two revision tables.
Catalog INSERT is denied by ACL as well as the immutable trigger. Fresh and
upgrade tests explicitly verify that denial. V71 remains an unmerged candidate
and has not been applied on a shared target. Historical migrations remain intact.

### Current Nam/Triet source consumption — 06/12

Normal composition now consumes PR123 `b77795c21f27c20ba429e7a127e4867b7978b934`,
which already normally includes Nam `786cfc1b2eda041d42bd31025e2264a2a0d84921`.
No duplicate Nam merge or rewritten owning source: F01 policy/environment guards,
immutable original BookingView/validated DTOs, F02 bounded item checks and V71
catalog SELECT-only/revision SELECT+INSERT remain exact supplied bytes.
Clean Maven compilation and85selectedJava cases PASS/0skip/source unchanged,
including24architecture, owning fresh/upgrade2PG and Nam10boundary cases.
Five affected catalog guards PASS with the full union: H21195+17allowed/1212,
PG1862+5allowed/1867, all550IdentityGrant identities. Full new-head requiredCI
is pending; those expected totals are not a fullCI PASS. The two native physical
component cases passed against de334 after the explicit testHost fix above;
the new-head requiredPG must execute them again. Their results are never relabeled
as b777 CI or genuine shared-target Native acceptance.

Qualified local record: `producer123-b777-consumer-qualified-safe.json` in the
existing checkpoint. 5743 remains CLOSED0/twoCouriersDISABLED/originalflags and
PG/volumes preserved; V71 and the current-source flags are not activated there.
Actual assignments/completeCourierload/release/DeliveryPOD and legal merge,
postmerge and fresh same-target acceptance remain separate. This unblocks source
composition; it does not declare the parent tasks or M3/M4 DONE.

### F03 original JDBC connection guard consumption — 06/12

Nam/Triet producer03d6a4b64b5676f9e05f936e16fd42b0672b2e11 is normally
composed after published0a. Only the two supplied Orders implementation/test files
change application/CI source: the private fresh-Booking proof now pins the original
physical JDBC connection as well as its holder/resource/thread. Strengthened
existing cases cover replacement during projection and before commit. Scoped
consumer/policy/DTO/currentness plus genuine freshBookingPG:43PASS/0skip/source
unchanged. No ABI, migration, table privilege, permission, flag or skip/count
change. Previous85clean/173local/5affected and exact0a5CI artifacts remain labeled
with their actual revisions; they do not replace the new HEAD's6requiredchecks.

New publication is justified by this transaction/resource guard fix. Existing
workflow concurrency may supersede the old0aPG run; no manual cancel/full rerun
or old-head recovery is requested. The old0a image/config remains an unactivated
artifact, not the current runtime candidate. SourceV71/flags/grants/windows are
still not activated on5743. Nam's actual ACK_RECEIVED of the original5743
Web/Mobile/Receiving proof is recorded; protected source and owning Customer/
Public acceptance remain distinct. New PR129assignment labels were received,
not used as a current-held or complete-load proof. Actual assignment/release/POD
and same-target freshPersonalBusiness scope remain separate.

### TEST V106 — mixed Station custody

Keep every held Parcel in the list and detail reads. A verified Pickup intake
before onward transport, Station Handback following Release, or reverse receipt
retains its current movement and custody version. It has no forward delivery
receipt and remains ineligible (`NOT_RECEIVED`). Only count verified line-haul
legs. A missing or inconsistent chain still fails closed. The existing read
signature, permissions, assignment commands and historical receipts are unchanged.
