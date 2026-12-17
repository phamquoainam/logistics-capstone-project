# OPS-04 Inventory-first v1 — accepted LOCAL/TEST amendment

Status: ACCEPTED bounded policy; implemented with scoped LOCAL/TEST runtime PASS.
Feature source is integrated via PR98/developf301 after all5 premerge checks PASS.
Original Personal postmerge verification and all5 actual-develop checks PASS;
original Business integration and final Task Directory evidence synchronization
remain pending.
Decision: [NAM-M2-STATION-OPS-LOCAL-20261203](https://github.com/phamquoainam/logistics-capstone-project/pull/95#issuecomment-7364956843),
recorded by repository Owner Nam on03/12 against develop
`208a4596270ec97274d9e468ab942af0465d1be7`.
Scope: [OPS-04](../../docs/tasks/02-hoang/OPS-04.md) only. This document is not approval
for Sorting, Manifest, Transfer, Hub receiving, Courier, money or Production.

The separately [accepted Sorting/Manifest dependency contract](sorting-manifest-dependency.md)
records its distinct permissions and invariants under the same bounded decision.

## Accepted disclosure boundary

Allow an explicitly granted OPERATIONS Staff principal to read the current
inventory of one exact Station, including parcels accepted by other Staff at
that Station. Introduce `STATION_INVENTORY_READ`; it is not implied by the job
title, `SITE_READ`, `STATION_INTAKE` or the existing own-actor intake receipt.
Both current `SITE_READ` and `STATION_INVENTORY_READ` assignments are required.
No grant is created automatically or inherited from a region/Organization.

This deliberately amends the disclosure boundary: the earlier
[own-history contract](../m0-foundation/station-intake-history.md) deliberately
returns only the current actor's initial intake. The accepted
[M0-v1 allowlist](../m0-foundation/README.md) contains only SITE_READ and
STATION_INTAKE for OPERATIONS. The bounded decision above explicitly authorizes
this new permission, its exact-site disclosure and necessary forward migration;
it does not extend the old own-history endpoint or unrelated Spec012 operations.

## Existing authority and lifecycle

Reuse the existing immutable OPERATIONS purpose, invitation, activation,
audience, issuer, keys, secure cookies, CSRF and session engine. Current exact
SYSTEM IAM in the physically bound LOCAL/TEST Realm issues/revokes this permission
through the existing Workforce site command, target If-Match, original key,
receipt and audit. Only an existing active effective STATION with intake
capability in that Realm is eligible. No new DB login, role, membership or
operator privilege is proposed.

Assignments are exact site UUIDs with finite effective leases. For the initial
owned acceptance, use only the existing actor/site pair and a lease at most1h;
do not renew unrelated expired grants. Changes retain history, bump the target
security version and revoke affected sessions atomically as existing commands do.
Read requests never extend meaningful-activity idle or create business audit,
receipt, custody, sorting, tracking or financial facts.

## Accepted minimal wire

| Method and path | Closed input | Closed output |
|---|---|---|
| GET `/api/v1/ops/sites/{siteId}/inventory` | Optional exact `barcode` (1–64 characters), `limit` (1–100, default25), `after` (parcel UUID); no body | `{siteId,items,total,nextAfter}` |
| GET `/api/v1/ops/sites/{siteId}/inventory/{parcelId}` | No body/query | One inventory item |

An item is exactly `{parcelId,shipmentId,barcode,holder,lastCustody}`.
For counter intake, `holder` is `{siteId,stationCode}` and `lastCustody` stays
`{acceptanceId,scanId,occurredAt,provenance}`. These are the original intake
anchors. The holder reflects the current physical Site.

### OPS-10 Pickup at the receiving Station

[Approved disclosure](https://github.com/phamquoainam/logistics-capstone-project/pull/217#issuecomment-7764785231)
in isolated SOURCE/TEST only. With the existing Pickup Receiving configuration
active, Inventory list, exact search and detail also admit V90 Station v2 rows
at their original Station with a committed movement and no Courier holder.
V89 enforces mutually exclusive origins. This uses only existing readable columns.
For these parcels `lastCustody` contains exactly `{kind:"PICKUP",occurredAt}`.
The timestamp is the original collection time. The UI labels it “Thời gian lấy
hàng”. Never return proof, scan, actor or private receipt identifiers. Both
existing exact grants are required. Sorting, Manifest and Transfer retain their
previous source sets. This grants no eligibility or onward handling authority.

[880e6204](https://github.com/phamquoainam/logistics-capstone-project/commit/880e6204a65ed283da94960e6a85427e735ce39c)
passed the isolated PG18 V90 check with Edge over HTTPS and a packaged backend
for fresh Personal and Business shipments of two parcels each. Before receipt
both parcels were absent from inventory. After recovery of the lost confirmation
response, both appeared with the collection timestamp. Exact barcode search and
detail matched the list. Checked 390px document width, logout and zero active
grants after revocation. Courier used an HTTPS test client. Android camera and
integrated device acceptance remain open. Mixed-origin cursor coverage is at
the component level. SHA256 of the local test log
`A90FC4FFA1D1ADD87B6F58BB30C624F58646F38B51B0930A9B55CC717EAEB05C`.

### Shared response constraints

No Customer/Staff identity, contact, address, price, owner/Organization identity,
preparation/sort/manifest field or command key is disclosed.

Fixed ascending parcel UUID order, filtering before pagination and exact filtered
`total` in the same read transaction. `after` is only an ordering boundary, never
authority or proof of a parcel's existence. Every request re-applies current
account/session/version, both exact grants and site checks before disclosure and
through transaction completion. Reload/page navigation cannot preserve revoked
authority. No list cache or durable browser storage of private rows.

Status: 200 authorized read, including genuinely empty inventory; 400 malformed,
duplicate or unsupported input (including preparationState); 401 invalid or wrong
purpose session; 403 missing current site authority; 404 unknown/out-of-scope
parcel with indistinguishable response; 503 unavailable/inconsistent canonical
source. Existing no-store/nosniff/no-referrer headers apply. Missing prerequisites
fail closed. A new opt-in `shipping.pilot.station-inventory-enabled` defaults false
and is usable only with the existing LOCAL/TEST Operations/SANDBOX bindings.

## Ownership and current-holder proof

Dispatch owns custody and the inventory read. Use existing genuine
`dispatch.pilot_custody`, acceptance and scan bindings; do not build another
inventory truth or infer a holder from an arbitrary barcode scan. The Parcel PK,
acceptance/scan/shipment/site references and actual recorded timestamp must agree.
Orders supplies minimal parcel/barcode/handling references through a public port;
workflow composes ports in the issued current Operations transaction. No private
cross-domain SQL/import or use of the PII-bearing intake DTO for Inventory.

At this base, custody has only genuine initial Station acceptance, with no
implemented outbound release/receiving owner. Prove the current Station binding
from that canonical custody and current Orders handling; an unavailable or
contradictory binding is 503, not empty or a guessed holder. M3 release/receiving
must extend this same owning custody boundary and remove departed parcels from
current inventory atomically. This proposal does not claim a generic history or
invent Transfer/Hub/Return facts.

Any necessary permission constraint/index/function changes use a coordinated next
forward migration after published V57. No migration number is reserved here;
do not edit V21/V44/V53/V57 or seed grants/business rows in migrations.

## Orders projection preparation — Nam

Responding to [Hoang's exact request7360896285](https://github.com/phamquoainam/logistics-capstone-project/pull/95#issuecomment-7360896285),
[StationParcelReads](../../app/backend/src/main/java/com/elogistic/backend/orders/api/StationParcelReads.java)
defines the minimal Orders-owned boundary. `get(access, bindings)` accepts at most100
distinct exact `(parcelId,shipmentId)` pairs already verified as held by Dispatch;
it returns exactly `parcelId,shipmentId,barcode,parcelState,handlingState,handlingVersion`
in input order. `resolve(access, barcode)` decodes only the existing canonical
label and returns an optional exact pair after Dispatch verifies current holding.
These internal facts are not the Inventory wire DTO or a source of permissions.

The prepared [JDBC adapter](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcStationParcelReads.java)
reads only existing Orders tables. The caller verifies current Operations authority
on the actual transaction ConnectionHolder and current exact-site custody for every
pair before and after projection. Missing or inconsistent data fails the whole
read; a genuine empty input or unknown barcode does not invent an inventory result.
Current handling is supported only by the existing complete initial Station event
and exact parcel-event set/version. It never infers custody from a scan or creates
Sorting, Manifest, transit, Customer milestones or financial facts.

The original Nam preparation commit67d95d (final CI-inventory commitc6a1082 in
[PR96](https://github.com/phamquoainam/logistics-capstone-project/pull/96)) was
**unwired source/test preparation**: it introduced no runtime authority or mutation.
The accepted Hoàng implementation now supplies the Operations/Dispatch caller;
the isolated adapter tests alone still do not prove genuine M2 runtime acceptance.
Focused adapter6/6 and Architecture11/11 PASS on the preparation branch; required
feature CI and normal integration remain separate publication gates.

## Inventory implementation binding and scoped runtime evidence

M3 OPS08 additive continuation (PR116): current Inventory also admits a registered
Hub/Station with LINEHAUL_RECEIVING, current SITE_READ and the same explicit finite
STATION_INVENTORY_READ. The capability grants no Staff permission and initial
Customer STATION_INTAKE remains Station-only. Current holder is read from Dispatch
custody; Orders supplies only `labels` under the live current-held view, never S1
handling metadata as current Hub possession. No new route/DTO/table/EXECUTE/grant
or Runtime private relation access is introduced.

The legacy `lastCustody` wire object retains immutable initial acceptance/scan/
time/provenance for compatibility. It is explicitly initial-intake history, not
the latest movement or destination receiving time. UI labels now say initial
intake; current `holder` remains separate, with receiving receipts on
`/ops/receiving`. Original anchors and S1/price/financial/history data stay intact.
Actual8/8focused native-PG workflow/old finite-scope+revoke/schemaACL/HTTP cases
PASS/source unchanged/0skip, `transfer-focused-bc7b874555964d54a0582f269b9765e6`.
The real component chain checks no destination Inventory before receiving,
partial-only/current list+detail and denial for an unreceived Parcel, then full
Inventory with unchanged initial history.8intercepted Receiving/Hub Inventory
browser cases PASS, synthetic presentation evidence only. Named5743/19443 and
genuine same-target Mobile/UI/API/PG acceptance are still unchanged/incomplete.
The M2 records below remain historical evidence for their original scope.

`StationInventory.read` issues a synchronous Dispatch-owned `View` only after the
current OPS principal proves the same actual ConnectionHolder and both exact-site
grants. The View reads existing custody/acceptance/scan bindings without accepting
actor filtering; it rejects escaped, foreign-thread or substituted resources.
`StationInventoryQueries` composes that View and Nam's minimal Orders port. The
new physical-resource overload of `OperationalStaffAdmission.requireCurrent`
remains fail-closed by default and production verifies issued object identity.

Forward V58 extends only the accepted explicit Workforce permission codes and
adds owning lookup indexes. M2 permissions require an ACTIVE STATION with the
existing physical STATION_INTAKE capability; that capability never grants Staff
authority. Existing SYSTEM intent/version/session revocation/receipt/audit are
retained. No automatic grant, data rewrite, login/membership or persistent ACL
change. Nam confirmed the V58 reservation in
[comment7365282672](https://github.com/phamquoainam/logistics-capstone-project/pull/95#issuecomment-7365282672).

UI route `/ops/inventory` reuses the Operations shell/session, in-memory private
state only, strict minimal response parsers, server search/paging and read detail.
Canonical labels are `AP-P-` plus32 lowercase hexadecimal digits; the optional
barcode must have that shape (400 otherwise). Feature flag
`shipping.pilot.station-inventory-enabled` defaults false and requires existing
LOCAL/TEST OPS/SANDBOX prerequisites. Required CI/legal merge/postmerge remain
outstanding; this is not full M2, Business-cohort or Production acceptance.

Scoped runtime revision `ada01356860c439c0792925233499550f644f89c`, owned Compose
HTTPS5743/PG18.6, real `BackendApplication` and production Web: canonical list has
six genuinely held Personal parcels, including the original two-parcel M1 cohort.
No Booking, scan, acceptance, custody, Tracking or payment was replayed/created.
The original actor's read checks passed; a separate temporary Staff was then
invited through SYSTEM IAM, delivered by protected scheduled SMTP and activated
in the real browser without an automatic session or grant. Its exact-Station
read included parcels accepted by the other Staff. Future and expired leases
returned403 on the genuine current session; original-key replay and changed-body
conflict retained one grant effect. A before/after snapshot of all196 application
tables remained byte-identical during the Inventory GET block.

Full cross-actor browser acceptance passed desktop, search/detail/back, reload,
390px mobile, automatic drawer closing, real offline/error/recovery, current
revoke401/private-row clearing and fresh-login403. No browser storage or Inventory
UI business writes. Earlier test-driver failures are retained separately; the
final cross-actor browser run passed in full. Screenshots were masked and visually
inspected locally; raw credentials/proofs/records are not published.

After cleanup, PG confirmed all three temporary read grants REVOKED/v2 (including
the short future/expiry lease), six assignment receipts, eight Workforce command
receipts/eight mandatory audits, zero current scope/session/refresh/other-role
grants and the temporary viewer DISABLED. The original Staff remains ACTIVE.
All145 cargo/business tables outside Identity and the two explicitly changed
Dispatch authority tables retain their original hashes; holder/Tracking/UNPAID
are unchanged. V58 upgrade separately preserved all196 table hashes, all54 prior
checksums, role/membership/function ACLs and eight original volumes;55 scripts,
last58. V58 is now applied and frozen: any later SQL fix must be forward-only.

Focused Orders6, HTTP5, Architecture11, PG scope/upgrade/resource cases3 and
Finance/Courier/Workforce/cold-start regressions4 passed; frontend typecheck/lint
and parser/history tests passed. Full153 report-guard methods passed on c046,
whose Backend/CI trees are identical to ada. Exact feature-head required CI is
still mandatory. A strengthened PG scope recheck1 additionally passed foreign-
thread denial, expiry at beforeCommit and overlapping read/revoke with observed
pg_locks serialization and stale-session denial. The owned target has no Business cohort: the genuine original
Nam target19443 must consume the producer for that M2 integration; no Business
or full M2 PASS is inferred from these Personal-cohort proofs.

## Actual develop postmerge f301a28

PR98 normal merge `f301a28c0771388f390c11a741303e5f401e5623` includes original Nam
PR96 history. Its production/CI/verifier trees equal the verified97ea843 source.
All5 current premerge checks PASS. Independently digest-verified artifacts:
Architecture15689421173/24PASS, H215688911920/902PASS+17allowed skips,
PG15690539802/1553discovered/1548PASS+5allowed skips/0failure/error, with exact
qualified catalogs and all Inventory/routing/Network mandatory cases passing.
PG SHA256 `154bb4f9843e3572b046fa32f05f3a3c4b7c8328a3dccc1e6f2e5593a16c8fa8`.
Portable15687821584 independently verifies55 source-matching migrations, cold/
same-volume restart, health/security/no automatic accounts, Customer11 and public
estimate12 browser cases plus PG read-back. The previous count54 failure and Nam's
old2b browser-stage failure remain retained; their outcomes are not relabeled.

Owned Compose HTTPS5743/PG18.6 runs actual-f301 fresh production packages:
Backend image `sha256:3098eb83192ece9a8b7b5e9fbc4cb823a06b1ee96bb16a245bb4225e77406d9b`,
Web image `sha256:d294ea0aa6f5ef58dff6aa1e2376e6ba48b1c4c2095cd654a0823b643aafce6f`.
JAR SHA256 `6109dd40b1b0e4d9abb40341916a210611f42ec47d678c9521f8d801eda4be74`,
main tree `8e7f98d0783e74ff64125fc8278b1509e7d3ea6f`, frontend tree
`20a575818a35593372934d5371914c81f0c6cb35`.
Package inspection verifies the production BackendApplication entrypoint, all55
SQL resources byte-for-byte against source, required owning classes and no test
hosts. Existing runtime layers/secret volumes/flags remain bound; required clean
Dockerfile builds are separately covered by CI. Bootstrap remains off.

Actual postmerge Native/API/browser116 checks in4 groups PASS using the original
Staff/site and original two M1 Personal Parcels inside the canonical six-held set.
Only two10-minute read scopes were issued via real SYSTEM Workforce commands;
no new actor, Booking, scan, acceptance, custody or money fact was created.
Proof includes no-scope403, fresh OPS login after version bumps, minimal closed
list/detail/barcode/keyset/exact counts, unknown empty, wrong site/purpose and
unsupported input, desktop/detail/back/search, reload,390px mobile, revoke401/
private clearing and fresh-login403 while SITE_READ alone remains insufficient.
Inventory UI business writes and durable private browser cache both remain zero.
Original cross-Staff/future/expiry/real-offline/visual and PG race proofs are
source-compatible and retained; no extra invitation/permission renewal was needed.

The refresh preserved all196 exact table fingerprints. Another196-table snapshot
before/after the actual GET block proves no write. After the necessary IAM cycle,
all145 cargo/business table fingerprints match the original baseline, aggregate
SHA256 `6078bb2d8fb56e557278cb3c6fc930eaca69f42b3229bae22ebf64b1b18b80ea`;
holder/Tracking/UNPAID, all55 migration checksums through frozenV58, existing
function ACLs, roles/membership and8 volumes are unchanged. No migration rerun.
Final read-only PG verification: both new read scopes REVOKED/v2,4Dispatch
assignment receipts,4Workforce commands+4mandatory audits,0current site scope,
0nonrevoked Ops sessions/refresh, original Staff ACTIVE.

This is genuine original Personal postmerge acceptance on owned5743, which has
no Business cohort. Nam's separate original19443 target consumed the same
integrated producer after actual-develop handoff
[7369566168](https://github.com/phamquoainam/logistics-capstone-project/pull/96#issuecomment-7369566168).
The final attributed receipt below closes that consumer gap without recreating
Business upstream on Hoang's target.
Automatic actual-f301 CI now has all5 checks PASS. Its independent PG artifact
15693438798 has1553discovered/1548PASS+5allowed skips/0failure/error and an exact
qualified catalog; SHA256
`0138a7e67a246453769bf02b49b5dc50ba5cc899afebb0950313032e3c460be2`.
Portable15691718679 verifies cold/restart55, security/browser/PG; SHA256
`5614684ee759c7c87e745e664e114cd4137c8be5d9f3d79398d0583e5fceac5c`.
PR99 initial9aa PG job144057992359 failed before Java tests: exact CURL429/
RATE_LIMITED bootstrap marker and zero test-run markers. That failure is retained,
not a product-test failure or a reason to weaken the gate. PR99 head2d similarly
failed before Java at CURL429; a single PG-only retry followed the20-minute
backoff before the final Business receipt was read. This subsequent closure head
requires its own full mandatory CI; superseded results do not replace it.

[Nam final original Business19443 receipt](https://github.com/phamquoainam/logistics-capstone-project/pull/99#issuecomment-7371668151), source actualf301:
fresh production JAR SHA256
`30d13b2409db18a4cad2f5bfc5a90bed0de158c681051ff4f32f2f50c6ce7e36`,
55exact SQL resources/no test hosts; forwardV58 preserves54old checksums,
table/function ACLs and memberships. Only accepted Inventory opt-in, all5services
healthy,8original volumes/cohorts retained. Seven genuine Inventory UI/API/PG
groups PASS on exact original2Business+2Personal parcels in canonical total4:
native10-minute two-scope grants and old-session401; minimal closed DTO,
search/detail/keyset/count; unknown empty, wrong site/purpose and unsupported
query denial; desktop/reload/mobile390; no durable private cache; revoke401/
private clearing and fresh-login403 with SITE_READ alone. No new actor, Booking,
intake or artificial custody/financial facts.

Nam's independent PG read-back reports142tables unchanged across GET. Across
refresh/test/cleanup only native IAM assignment/receipt tables changed;
all140cargo/business fingerprints, original holder/acceptance/Tracking/UNPAID,
historical checksums/ACLs and8volumes remain unchanged. Both new scopes are
REVOKED/v2, original Ops ACTIVE,0OPS sessions/refresh. Separate6-group actual
Customer verification PASS covers original Personal/Business two-Parcel
AT_STATION/events, owner/Org denial, reload, immutable amount/UNPAID and genuine
PDF reprint. Evidence/sanitized screenshots/PDFs stay private on Nam's target;
Hoang verifies this attributed producer/consumer receipt, not independent access
to those private files. These results complement Hoang's own postmerge PG proof.

OPS-04 technical/runtime/consumer criteria are satisfied on integratedf301;
closure/DONE publication remains SYNC_PENDING until normal PR99 merge after
all current required CI PASS. Full M2 is not DONE; Sorting/Seal/E2E remain.


PR99 integration update03/12: closure heade1d passed all5 current checks;
independently verified PG15702476300/SHA256
`99fe0e51ccde88713c3f10b87dd070ce7c269680e286cb3dbd1983076befc66c`
contains1553discovered/1548PASS+5allowed skips/0failure/error and the exact
qualified catalog. H2/Architecture and Portable artifacts are also independently
verified. Before closure merge, PR100 normal-merged as develop46a923b;
PR99 now incorporates that actual base and preserves both members' traceability
and Nam's CUS-05.c TODO evidence. Current-head mandatory CI is required again.
The PR99 delta against46a remains four documentation files only. PR100 adds an
unused Operations Coverage interface/adapter/owner-local bean and8tests; it
changes no existing Inventory, Identity, Orders, Pricing, Network, frontend,
migration, role or ACL source. Existing public/Admin coverage readers are
unchanged. Inventory still has no caller of the new port: original-f301 genuine
Personal/Business evidence remains compatible, without a new scope/cohort cycle.
Full M2 Sorting/Seal remains separate; normal closure synchronization is pending.

## Additive booked routing facts for OPS-05/06

Nam supplies [StationParcelRoutingReads](../../app/backend/src/main/java/com/elogistic/backend/orders/api/StationParcelRoutingReads.java)
for Hoang's concrete request [comment7365685422](https://github.com/phamquoainam/logistics-capstone-project/pull/96#issuecomment-7365685422).
`get(StationParcelReads.Access, StationParcelReads.Binding)` accepts one exact
already-held pair. Its result has exactly parcelId, shipmentId, serviceCode,
datasetVersion, originCode, destinationCode, classification, dropOffCode and
handlingVersion. The existing six-field Inventory DTO and access contract remain
unchanged; this additive reader does not grant any Sorting/Manifest permission.

The [Orders adapter](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/infrastructure/JdbcStationParcelRoutingReads.java)
reuses `StationParcelReads` before/after disclosure, including the original complete
Parcel/event binding, current held pair and actual physical transaction checks.
It reads the immutable confirmed Booking Quote snapshot, verifies quote identity
and closed route shape, and rejects contradictory/missing facts or handling changes.
Quote JSON contains no service code: Orders calls the Pricing-owned public
[HistoricalTariffServices](../../app/backend/src/main/java/com/elogistic/backend/pricing/api/HistoricalTariffServices.java)
using only the stored tariff version and the same current-resource callback.
Pricing reads its own immutable `pilot_tariff_version` row, never a current tariff,
contract price, inferred ROAD_STANDARD constant or expired-Quote eligibility check.
No private foreign SQL, customer/contact/address/price/payment field is returned.

Owner-local composition for the existing adapters is supplied by
[StationParcelRoutingConfiguration](../../app/backend/src/main/java/com/elogistic/backend/orders/internal/StationParcelRoutingConfiguration.java)
and [HistoricalTariffServicesConfiguration](../../app/backend/src/main/java/com/elogistic/backend/pricing/internal/HistoricalTariffServicesConfiguration.java),
following [Hoang's PR102 request7374887844](https://github.com/phamquoainam/logistics-capstone-project/pull/102#issuecomment-7374887844).
Both expose only their public APIs under customer+identity profiles, using the
same injected DataSource and the existing constructors. Defaults, missing Sorting
opt-in, mismatched LOCAL/TEST bindings, non-SANDBOX and production/prod fail closed.
Existing Operations/Inventory opt-ins and explicit
`shipping.pilot.station-sorting-enabled=true` are all required. No HTTP endpoint,
migration, grant, new SQL or price/Quote behavior is introduced by this wiring.
Hoang supplies the genuinely issued OPS authority and exact held-pair verifier in
one physical transaction; use the same DataSource for both owner adapters. Current
Network route/site/link/coverage validation, Sorting, allocation and Seal remain
Hoang's decisions. Booked route facts do not prove a currently available route,
multi-hop plan, transit, custody transfer, Tracking event or payment transition.

Focused source preparation: Orders Inventory6 + routing4 + Pricing historical3 +
Architecture11 =24 PASS; both database CI inventories require all seven additive
cases without missing/renamed/failed/errored/skipped substitution. These isolated
tests do not prove genuine OPS-05/06 or M2 runtime acceptance; combined required
CI, normal integration and Hoang's real original-cohort acceptance remain required.
The bounded Owner decision is NAM-M2-STATION-OPS-LOCAL-20261203 /
[comment7364956843](https://github.com/phamquoainam/logistics-capstone-project/pull/95#issuecomment-7364956843),
ACKed by Hoang in comment7365203877. V58 remains reserved to Hoang; Nam adds no DDL.

03/12 owner-wiring verification:33 Java21 tests PASS (Orders5/Pricing4 and
Architecture24), including real Spring bean registration with unchanged scoped
historical reads and fail-closed configuration cases; five affected report-guard
methods PASS. The two additional cases are mandatory in H2/PG catalogs; all old
methods/skips are retained. These H2 fixtures do not prove genuine OPS admission
or Sorting runtime. Source publication/integration through the existing PR102,
its final exact-head required CI and real original-cohort acceptance remain pending.
V59 Sorting/V60 Manifest belong to Hoang; this change consumes no migration.

## Required verification after acceptance

- Real SYSTEM grant, native OPERATIONS session, list/search/detail/page/reload on
  the existing accepted two-Parcel Station cohort; distinct accepting Staff must
  not be required for site inventory authority.
- Missing new permission despite SITE_READ/STATION_INTAKE, wrong purpose/site,
  unknown/foreign parcel, future/expired lease, disable/revoke/current version,
  malformed or unsupported query all fail without private disclosure.
- Current authority through completion, concurrent revoke/read, no duplicate
  rows/counts, corruption/dependency failure closed; no mutation from any GET.
- Owned Compose, actual browser desktop/mobile, source binding and SELECT-only
  before/after preserve original bookings/custody/events/UNPAID/cohort hashes.
- Required CI, normal protected merge, actual develop verification and README
  synchronization. Until those pass, OPS-04 and M2 are not DONE.
