# ArgoPost V1.6 - one consolidated S2/S3 L3 decision record

**DECISION_RECORD:** `V16-S2S3-L3-20261130`  
**STATUS:** `PROPOSED / NOT_EFFECTIVE / NO_RUNTIME_AUTHORITY`  
**Prepared by:** Nam V1-A execution session, at the Owner's explicit consolidated-decision request.  
**Integrated baseline:** `develop@d552dc19778d5fb3965f4e0a27e5b25964fcf9ac`, tree `2db5c597f4526126e005bb5cb91fdf25062007d1`; PR62 merged, exact-tree PG18 1444PASS/5allowed skips. This evidence does not approve S2/S3 policy, schema, ACL, issuer, key or proof.  
**Contract input:** exact PR60 `e20f199d3c2e43c9499b4868a096eed0ecd9f7c7`, still proposed.  
**Canonical authority:** Member01/02/03 Section0 L2/L3, DoR, approved decision precedence. All existing controls remain; no amendment/signature is implied by this proposal.

## A. One decision, bounded dispositions, no invented authority

### Latest bounded contract review - exact5de7dca

Hoang published the requested immutable amendment in existing PR60:
`5de7dca22bd680678d429bf348d6531f90227d4e`, SPM blob
`2b7b1e390a366682cdeac68b66bd0704e582d4c8`; one-file delta +86/-3 from e20f199.
Nam's [formal COMMENT review6117080069](https://github.com/phamquoainam/logistics-capstone-project/pull/60#pullrequestreview-6117080069)
records **APPROVE_BOUNDED_CONTRACT_ONLY** for section4.1's field/port projection,
Orders compatibility/privacy/current-custody cohort, and the exact transport
choice: current OPS/site authority first, then400 VALIDATION_FAILED whenever
unsupported `preparationState` appears, including empty. Two first GET methods
use InventoryReadQuery/InventoryReadPage/InventoryParcelDetail; full later SPM
signatures are not simultaneously activated or silently redefined.

This closes the immutable functional amendment review requested at7285823186;
it does not set blanket GitHub APPROVED for PR60, approve API exposure, supply
protected DDL/ACL/capability decisions, appoint a qualified reviewer, acquire a
source lock or authorize implementation. No runtime tests were run for this
docs-only review. All paths and boundaries of existing D01 reuse remain.

| Delta | Exact revision/reference | Current release gate |
|---|---|---|
| A Inventory-first reduced contract | 5de7dca / blob2b7b1e3 / bounded review6117080069 | Bounded consumer/privacy contract disposition recorded; protected activation still pending |
| B capability / C API exposure | Existing CR-SPM-INVENTORY-FIRST exact proposed scope | Effective capability/authority/path/writer/reviewer decisions missing |
| D forward DB guard/operator/ACL | Existing V45 forward-only proposal; no migration reserved | Exact SQL/ACL/registry and qualified independent review missing |
| E consumer integration | Existing approved readers/preparation retained | Approved producer/API runtime and exact implementation assignment missing |
| F Sorting/Manifest / G SPM-NER | Existing consolidated policy/issuer/key proposals | Protected decisions and genuine producers missing |
| H transport source/proof / I Hub/customer tracking | Existing TRH/NER proposals | Actual owning source/proof authority and genuine sealed S2 source missing |

No new protected runtime delta became READY_FOR_IMPLEMENTATION from this review.
Actual PR60 required PG18 run46470121140/job142029405199 on head5de7dca is
FAILURE at WRAPPER_VERSION/exit1/DOWNLOAD_FAILED (Linux/X64), before Backend
Maven/PG18 tests. Earlier frontend/UI/report-guard checks did execute successfully;
cleanup succeeded and artifact-upload failure is secondary. This is an observed
bootstrap/environment failure, not Inventory runtime evidence or a CI waiver.
No opaque rerun was requested. No blanket PR60 merge eligibility is claimed.
The following 0b87d80 disposition is historical; its requested immutable revision
and unsupported-filter functional choice are now addressed above, while L3 gates remain.

### Incremental disposition - 01/12/2026 (Asia/Saigon)

This addendum updates this same decision record; it is not another package or
an effective protected-contract amendment. Hoang's authenticated
[functional disposition7285362954](https://github.com/phamquoainam/logistics-capstone-project/pull/60#issuecomment-7285362954)
binds original package `ebc51cee4bdfc9104c413b6f69f5bdc4c6ba9584` and proposed
SPM source `e20f199d3c2e43c9499b4868a096eed0ecd9f7c7`, blob
`79ef54a70bf4edfd2557fe1a02fc02dd245d276f`. No newer formal L3 review was
observed at this refresh. Actual develop remains D552; S1 G7 and postmerge PG18
are external gates, not prerequisites for an otherwise authorized Inventory increment.

**Nam V1-A consumer/privacy disposition:**
`CR-SPM-INVENTORY-FIRST-20261130 = ACK_FUNCTIONAL_FIRST_SUBSET_INTENT`.
No blocking consumer/privacy objection to the following reduced operational
shape within genuine OPS/current authorized Station custody. This ACK is not
Nam's formal G7 signature, an L3 security approval, a source lock or a runtime grant.

| Item | Bounded first increment to bind in immutable contract revision |
|---|---|
| Operations | SPM-API01/02 and only the two GET methods of SPM-PORT01; list/detail/search/filter/paging/read-back |
| DTO01 | `{query?,serviceCode?,destinationArea?,page,size}`; code-only query max80, page>=0, size1-50; omit `preparationState` filter |
| DTO02 | Existing `{items,total,page,size,generatedAt}` unchanged |
| DTO03 | `{parcelId,barcode,shipmentId,shipmentCode,ownerType,parcelNumber,weightGrams,lengthMm,widthMm,heightMm,serviceCode,destinationArea,siteId,acceptanceId,acceptedAt}` |
| Absent fields | `preparationVersion,preparationState,sortDecision,manifestId`; no fabricated0/null/UNSORTED placeholders |
| Compatibility | Explicitly bind API01/02 to this first subset; do not silently redefine the full proposed ParcelDetail referenced by ManifestDetail. Sort/Manifest remain outside this increment. |
| Unsupported filter | Handling of a submitted `preparationState` is still a transport decision to bind. Proposed: existing `400 VALIDATION_FAILED`, rather than silently ignoring it. This proposal is not an already-approved error-policy change. |

Required source/privacy invariants for that amendment:

- List/count/search share the same authorized accepted-current-Station-custody
  cohort and filter predicates in a consistent read; detail checks the same base
  cohort by Parcel ID. One Parcel produces one item, without join-multiplied totals.
- Dispatch owns current custody and committed acceptance references; canonical
  Orders facts supply only operational metadata. Origin acceptance alone does
  not prove a later current holder. `generatedAt` is not a custody/source version.
- Current genuine OPS/site/assignment checks precede private existence/count;
  proposed `PARCEL_INVENTORY_READ` plus existing SITE_READ remains unactivated.
  No implicit STATION_INTAKE/Admin grant, Customer permission expansion, Hub
  reader or active-Org intake wrapper is introduced for existing physical custody.
- No contact/address/fee/account/Organization/facility/actor/proof/receipt-key
  payload is added. Preserve current authority/foreign-resource/source-unavailable
  boundaries: no denied cached detail and no unavailable-as-empty/zero result.
- No Sort/Manifest reservation, movement, second inventory balance, acceptance,
  network event or financial mutation belongs to this increment.

| Delta | Current disposition after this response | Remaining gate |
|---|---|---|
| Inventory-first functional subset | Provider requested exact reduction; Nam consumer/privacy intent ACK | Hoang-owned immutable SPM amendment and review of its exact revision, including unsupported-filter semantics |
| Inventory capability/API/DB guard/ACL | `CHANGES_REQUIRED` contract; `BLOCKED_BY_SOURCE_AUTHORITY` runtime | Effective capability/forward constraint/operator/ACL decisions, exact paths/registry, sole writer and accepted qualified different reviewer |
| Sort/Manifest | `BLOCKED_PROTECTED_DISPOSITION` | Exact policy/rule source/DDL/guard/ACL and per-path assignments |
| Transport Proof/TRH | `BLOCKED_MISSING_APPROVED_SOURCE_AND_PROTECTED_DISPOSITION` | Actual owning public source/authority/proof plus protected decisions; genuine sealed S2 source separately required |
| NER-D02-D05 / issuer/key | `BLOCKED_PROTECTED_AND_PRODUCER_DEPENDENCIES` | Trusted issuer/revisions/key lifecycle/paths and genuine producers; D01 bounded reuse unchanged |

Implementation CODE_WRITER and qualified L3 reviewer remain **NOT_EFFECTIVE**;
the proposed roster is not activated. Hoang remains the Network contract source
owner; Nam has not edited that shared SPM contract or acquired a lock. Next
contract action is the bounded immutable revision in the existing PR60 path,
not a new package, runtime patch or duplicate approval reminder.

After effective authority, targeted acceptance must prove list/count/detail/search
cohort agreement, Personal/Business custody, wrong-site/revoked/unaccepted/foreign
denials, source-unavailable behavior, absent four fields and no write side effect.
New-runtime tests: **NOT_RUN**. Existing reader-preparation8/8 is unchanged and
is not substituted for Inventory acceptance.

This is the sole consolidated approval package for the protected deltas below. The immutable SPM/TRH/NER/DEH proposals remain the detailed design inputs; this record does not silently edit their wire contracts or mark them accepted. Existing Task IDs/DoD/deadlines and domain ownership remain. Existing NER-D01 permission reuse and functional split/parity ACKs are recorded separately from missing L3 decisions.

Proposed cross-member independent review: Nam writes -> Hoang or Triet reviews; Hoang writes -> Nam or Triet reviews; Triet writes -> Nam or Hoang reviews. Affected Co-Owners must name the exact change-set, one writer, a different reviewer and the reviewer's accepted qualified scope/actual authority. **The roster is not an active policy/appointment.** A suitably qualified and legitimately appointed Co-Owner may cover technical/security review; this package does not require a new external person or certification by invention. If competence/authority for a protected part is absent, identify the actual qualified approver rather than infer it from a functional role. No writer reviews their own delta; multi-writer composition keeps a separate independent receipt per owned part.

No runtime edit/route/capability/grant/migration/key/proof is activated by publication. No migration filename/version or broad source lock is reserved. Exact path/DDL/key/source items still UNSPECIFIED below are explicit blocking decisions, not implementer discretion. Authority to prepare a reviewed draft is distinct from authority to apply/activate it.

### Decision coverage and proposed assignment

| Package item | Exact existing decision IDs / scope | Proposed sole writer / independent reviewer (NOT_EFFECTIVE) | Current gate |
|---|---|---|---|
| L3 reviewer mechanism | L2/L3 per-change-set appointment, competence, actual authority, reviewer acceptance | Three affected Co-Owners record the assignment; no self-review | New legitimate decision required |
| Inventory capability | CR-SPM-INVENTORY-FIRST; SPM-PERM01, SITE_READ reuse, V45 CHECK/operator forward allowlist | Hoang; Nam or Triet if appointed/qualified for exact protected delta | Functional split ACK only; L3 pending |
| Inventory API/privacy | SPM-API01/02, DTO01-03, public PORT subset, current site/cohort denial; first-subset DTO semantics | Hoang; Nam public Orders/privacy review accepted, protected scope appointment pending | API/capability/path approval pending |
| Inventory schema/guard | Existing accepted custody reuse; no second inventory table; exact capability constraint/operator forward amendment | Migration writer UNASSIGNED; propose Hoang only if registry/source scope accepted; different appointed reviewer | DDL/guard/registry approval pending |
| Inventory ACL/RBAC | Current genuine OPS/site assignment + new explicit read capability; no implicit intake/Admin inheritance | Hoang proposed; appointed independent security reviewer | Privilege/guard approval pending |
| Sorting/Manifest | CR-SPM-SORT-MANIFEST; POL01-04, remaining PERM/API/DTO/DB01-07/SQL01/ACL01 | Hoang; different appointed Nam/Triet reviewer by scope | Protected business/API/DDL/ACL decisions pending |
| NER issuer | NER-D02/D05, trusted admission bridge/private permit registry/current revisions | Nam Orders proposed; Hoang/Triet independent if appointed/qualified; Identity bridge owner unresolved | Trusted source/revisions/path and L3 decision pending |
| NER key lifecycle | NER-SEC-CURSOR-01: actual proposal is AES-GCM cursor protection, not a signing-key API | Key custodian/writer UNASSIGNED; independent qualified reviewer must be named | Purpose/provider/config/provision/rotation/revocation not approved |
| NER auth/scope/expiry/replay | D02/D03; current Personal/Org/facility authority, callback lifetime, cursor TTL/staleness/redaction/causal paging | Nam issuer/consumer, Hoang provider as distinct changesets; independent cross-review per part | D01 bounded reuse only; new runtime pending |
| Transport Proof/TRH | CR-TRH-PROOF-SOURCE, TRH-POL01-06/G0-SEC, independently authentic transport source/atomic handover/Hub subset receive | Hoang Network proposed; actual transport/Identity owner and public source MISSING; no automatic Triet ownership assignment | Missing approved source plus policy/privilege/DDL/ACL/path decisions |
| Shared code/consumer contracts | NER-D04/D05; SPM/TRH event provenance; Workflow/nav/client/migration exact per-path assignments | One named writer/different reviewer per path; logical role ownership is insufficient | Exact assignments/producer/source decisions pending |
| Required evidence | Existing SPM/TRH/DEH matrices + negative/replay/race/rollback/privacy/real UI/HTTPS/PG18/consumer ACK | Writer executes, independent reviewer verifies exact source; Co-Owners sign only their actual decision | All new S2/S3 runtime tests NOT_RUN |

### Nominative cross-member assignment proposal (no authority yet)

| Owned part | Proposed sole CODE_WRITER | Proposed lead independent reviewer | Still required |
|---|---|---|---|
| Dispatch Inventory/Sort/Manifest/Transfer/Hub + Inventory Workflow/Ops-only UI composition | Hoang | Nam; Triet reviews only affected downstream contract if appointed | Legitimate exact-path assignment and reviewer acceptance/qualified L3 scope; no assumed Identity/transport rights |
| Orders issuer/resource scope and Customer consumer | Nam | Hoang | Trusted bridge/revisions/contract and qualified protected review assignment |
| Courier-facing DEH consumer within its actual approved subdomain | Triet | Hoang | Effective DEH/source/permission boundary; no assignment as missing line-haul proof owner |
| Crypto adapter in proposed Orders issuer boundary | Nam, only if actual owning path is approved | Hoang if legitimately appointed/qualified; otherwise explicitly appointed qualified different reviewer | Exact implementation path, crypto/key decisions; key custodian/provisioner are separate UNASSIGNED operational roles |
| Forward Network migration registry/change-set | Hoang proposed, only after exact scope/registry agreement | Nam if appointed/qualified, with affected-owner/security decisions | No version/filename reserved; exact SQL/owner/ACL reviewed before application |
| Actual transport Identity/assignment/proof public source | UNASSIGNED ? owning module/source must first be identified | Different qualified reviewer chosen by actual owning authority | Cannot appoint a source owner from a Courier/OPS label or invent a current port |

This table proposes names, not qualifications or granted authority. Where the named candidate cannot independently cover the exact security risk, the legitimate decision must identify who can; there is no waiver and no automatic new external-review bureaucracy. The active writer is unique per accepted path, with no concurrent agents editing shared source.

### Activation and one consolidated response

Affected owners can disposition rows in parallel in **this same record**. An Inventory-only increment may proceed automatically once its own complete scope/contract/capability/paths/reviewer decisions are effective; it need not wait for unrelated TRH/key decisions or S1 G7. This is not permission to skip a hard dependency inside that increment.

Use one consolidated response: `RECORD_VERSION/SHA | DECISION_ID(s) | APPROVE_BOUNDED_DESIGN_AND_ASSIGNMENT / REQUEST_CHANGES / BLOCKED | exact immutable sections/paths/privilege/DDL/key/source scope | sole writer | different qualified reviewer + accepted authority reference | affected-owner decisions | tests/rollback | unresolved exceptions | effective date/revocation`. Existing proposals lack some final SQL/path/source inputs; approving a bounded draft/design cannot be relabelled as approval of unspecified executable DDL or runtime exposure. Normal independent source review/CI remains required after implementation; no repeated Owner permission is requested for work already inside a valid effective bounded assignment.

Specific first-subset gap: Inventory DTO03/query currently mentions preparationVersion/state/sortDecision/manifestId before Sort/Manifest sources exist. Reviewers must explicitly approve first-read field/filter semantics, or a bounded inventory-only contract revision excluding unavailable preparation fields. **No default0/null/fabricated UNSORTED fact is authorized.** Keep this decision within CR-SPM-INVENTORY-FIRST, not another scattered approval thread.


---

## B. Network protected manifest

### Network manifest source and scope

2026-11-30 · SOURCE/TEST LOCAL/TEST only · **DRAFT / NOT_EFFECTIVE / NOT_APPROVED**.
This section supplies the protected Network manifest for this single record. It does not activate a contract, acquire a writer lock, reserve a migration, assign a security approver, issue grants, authorize production or create another proposal PR. No runtime/test/source change or test rerun was performed for this section.

#### 1. Immutable authority and existing evidence

- **SPM:** [SPM-V1 immutable contract](https://github.com/phamquoainam/logistics-capstone-project/blob/e20f199d3c2e43c9499b4868a096eed0ecd9f7c7/docs/implementation/spec012-station-preparation-contract.proposed.md), unchanged blob `79ef54a70bf4edfd2557fe1a02fc02dd245d276f`. Sections2–8 contain POL01–04, PERM01–03, API01–11, DTO01–15, PORT01, DB01–07, SQL01/ACL01. All new objects remain PROPOSED.
- **TRH:** [TRH-V1 exact contract](https://github.com/phamquoainam/logistics-capstone-project/blob/e20f199d3c2e43c9499b4868a096eed0ecd9f7c7/docs/implementation/spec013-transfer-hub-receiving-contract.proposed.md), unchanged blob `0dab531a78d828b5c234a2fb5dbbc9303a976bae`; sections2–8, POL01–06 and API01–12. PROPOSED/BLOCKED/NOT_IMPLEMENTED.
- **NER:** [NER-V1 exact source/consumer boundary](https://github.com/phamquoainam/logistics-capstone-project/blob/e20f199d3c2e43c9499b4868a096eed0ecd9f7c7/docs/implementation/network-customer-event-contract.proposed.md), sections1/4.5/5. NER issuer/security/key details belong in the Orders/security section below; Network impacts are included below.
- [Nam review6108611530](https://github.com/phamquoainam/logistics-capstone-project/pull/60#pullrequestreview-6108611530) approves **NER-D01 bounded current read-permission reuse only**. [Review6109687706](https://github.com/phamquoainam/logistics-capstone-project/pull/60#pullrequestreview-6109687706) supplies CURRENT_READER_PARITY functional intent ACK only.
- [Latest functional disposition6112879876](https://github.com/phamquoainam/logistics-capstone-project/pull/60#pullrequestreview-6112879876), exact2d84: `CR-SPM-INVENTORY-FIRST-20261130=ACK_FUNCTIONAL_SPLIT`; `CR-SPM-SORT-MANIFEST-20261130=BLOCKED`; `CR-TRH-PROOF-SOURCE-20261130=BLOCKED/MISSING_APPROVED_SOURCE`; NER mapping/parity intent ACK, D02/D04/D05 BLOCKED. Neither capability nor runtime/schema/ACL activation follows.
- [Exact proposed Inventory path allowlist7279778777](https://github.com/phamquoainam/logistics-capstone-project/pull/60#issuecomment-7279778777), following [consolidated decision request7279554401](https://github.com/phamquoainam/logistics-capstone-project/pull/60#issuecomment-7279554401). **Proposed, no acquired runtime/shared/migration lock.**
- EXISTING: canonical `dispatch.pilot_custody`, `pilot_intake_acceptance`, scans/audit/receipts; `carrier_site`, `carrier_site_version`, `carrier_site_link`, `operational_site_assignment`; genuine `OperationalStaffAdmission`; Orders `PilotHandling.carrierAtStation/carrierLookup` at the booked Station. Existing S1 acceptance/BIA approvals do not approve Inventory, Sort, Manifest, Transport or Hub receiving.
- Actual source: `JdbcPilotHandling.carrierAtStation` checks immutable quote route `dropOffCode`; it is not Hub operational authority. `businessSelf` checks canonical Org + `scope.permits("shipment.draft.read", immutableFacility)`, with Org-wide scope for null facility. `BusinessPreparationHttp` currently returns404 with `BUSINESS_CONTEXT_UNAVAILABLE`; NER normalization is still a separate unapproved decision.

#### 2. Proposed writer/reviewer governance — no effective assignment

Latest Owner direction proposes cross-member review: Nam writes → Hoàng/Triết review; Hoàng writes → Nam/Triết review; Triết writes → Nam/Hoàng review. **This is a PROPOSED reviewer mechanism, NOT_EFFECTIVE until actual affected Co-Owner agreement names the exact change-set/paths and the reviewer accepts.**

For Network source below: **Hoàng PROPOSED sole writer**, **Nam/Triết PROPOSED independent functional reviewers** according to the affected boundary. Nam's existing accepted review scope is public Orders compatibility and Customer privacy only. Protected deltas additionally require a **named qualified authorized independent L3 technical/security reviewer**, different from writer, with legitimate assignment/authority and explicit accept/reject receipt. Co-Owner status and this proposal cannot supply that qualified review approval. Qualified reviewer assignment remains **UNASSIGNED**; no invented name or delegation.

Shared Workflow/nav/migration paths each need explicit sole-writer and different-reviewer disposition; one Network assignment cannot silently acquire them. No migration number or filename is reserved. Preserve all applied migrations, especially V45/V48/V49; forward-only SQL after exact approval and registry check across develop/branches/open PRs.

#### 3. CR-SPM-INVENTORY-FIRST-20261130 — bounded first increment

**Tasks:** B-S2-01 + applicable B-S2-05/06. **Existing approved:** source reuse within original Station scope and functional split ACK6112879876. **New decision:** approve/reject the exact first read contract/capability/operator/schema impact, path assignment and L3 manifest; the split ACK does not approve `PARCEL_INVENTORY_READ`.

##### Exact behavior/API and public boundary

- Read already accepted physical Station custody only; list/detail/search/filter/paging/reload. No second balance, new acceptance, sorting, manifest, reservation, movement or Customer network event. Sender Org suspension must not hide existing Carrier custody or widen Customer authority: SPM-POL-01 needs effective bounded physical-read disposition.
- SPM-API-01 `GET /api/v1/ops/sites/{siteId}/inventory`; API-02 `GET /api/v1/ops/sites/{siteId}/inventory/{parcelId}`. Existing genuine OPS HTTPS/session transport; authority before private existence/count.
- SPM-DTO-01 `InventoryQuery {query?,serviceCode?,destinationArea?,preparationState?,page,size}`; code-only query max80, size1–50/page>=0. DTO-02 `InventoryPage {items,total,page,size,generatedAt}`. DTO-03 `ParcelDetail {parcelId,barcode,shipmentId,shipmentCode,ownerType,parcelNumber,weightGrams,lengthMm,widthMm,heightMm,serviceCode,destinationArea,siteId,acceptanceId,acceptedAt,preparationVersion,preparationState,sortDecision,manifestId}`. **No invented replacement fields/defaults:** the effective first-subset decision must settle availability/representation/filter semantics for preparation/sort/manifest fields before that later source exists. Publishing DTO03 is not proof those facts exist.
- SPM-PORT-01 first methods only: `inventory(OperationalStaffAdmission.Context actor, UUID siteId, InventoryQuery query)` and `parcel(OperationalStaffAdmission.Context actor, UUID siteId, UUID parcelId)`. No client actor/holder/owner override, no SPM OPS context passed as Customer authority.
- Capability: proposed `PARCEL_INVENTORY_READ` plus EXISTING `SITE_READ`, effective ACTIVE site version/current assigned Staff/current genuine OPS. No implicit grant from STATION_INTAKE/Admin/role label. Do not broaden `OperationalStationIntake.require` into Inventory admission.

##### Existing affected paths versus proposed additions

Prefix below is `app/backend/src/main/java/com/elogistic/backend/` unless explicitly frontend/test.

| Status | Exact affected path/object | Proposed writer/review and limit |
|---|---|---|
| PROPOSED new | `dispatch/api/StationParcelPreparation.java`; `dispatch/internal/infrastructure/JdbcStationParcelPreparation.java`; `dispatch/internal/StationPreparationConfiguration.java` | Hoàng; Nam public Orders/privacy review, Triết downstream compatibility review; named L3 reviewer still required. GET subset only. |
| PROPOSED new shared | `workflow/internal/web/StationPreparationHttp.java` | Hoàng proposed; explicit shared writer assignment + different reviewer required. No new admission purpose/provider. |
| PROPOSED new UI/client | `app/frontend/web/src/customer/StationInventory.tsx`, `station-inventory.css`, `station-inventory-client.ts` | Hoàng; Nam/Triết proposed cross-review for relevant boundary. No Customer navigation/private sender data. |
| EXISTING shared | `app/frontend/web/src/customer/OperationsApp.tsx` | Ops-only import/route/composition; preserve login/activation/session/Station behavior. Exact assignment pending. |
| EXISTING shared | `app/frontend/web/src/internal/InternalShell.tsx` | Ops Inventory navigation item only; preserve Admin/Finance/portal context. Affected-owner ACK pending. |
| PROPOSED new tests | `app/backend/src/test/java/com/elogistic/backend/dispatch/internal/infrastructure/StationInventoryPostgresTests.java`; `app/frontend/web/ui-unit-tests/station-inventory.spec.ts`; `app/frontend/web/runtime-tests/station-inventory.spec.ts` | Hoàng; no shared IdentityGrant/S003/Customer fixtures/reporters edited by this allowlist. Missing helper needs exact additional assignment. |
| EXISTING read-only reuse | `orders/api/PilotHandling.java`; `orders/internal/infrastructure/JdbcPilotHandling.java`; `identity/api/staff/OperationalStaffAdmission` and existing public admission composition | No edit authorization requested here; scope-appropriate current reader only. No private Orders/Identity SQL. |
| PROPOSED new forward migration | under `app/backend/src/main/resources/db/migration/` | NOT_ASSIGNED; filename/version NOT_RESERVED. Exact capability/constraint/operator amendment required even for a query-only feature. No new Inventory business table is proposed. |

##### Protected DB/operator delta and risk

- EXISTING V45 source `V45__carrier_sites_operational_scope.sql`: `carrier_site_version.capabilities` CHECK and `operational_site_assignment.permission` CHECK currently allow only SITE_READ/STATION_INTAKE. Existing `configure_local_operational_assignment(UUID,UUID,UUID,TEXT,TEXT,TIMESTAMPTZ,TIMESTAMPTZ,BIGINT,TEXT)` validates this allowlist; `configure_local_carrier_site(UUID,UUID,BIGINT,JSONB,TEXT)` publishes capability versions. Forward amendment must enumerate the exact constraint/function changes for the **Inventory capability alone**; do not edit V45 bytes or import Sort/TRH privileges into this first increment.
- Preserve current operator signatures, audit/idempotency, owner `dispatch_network_writer` NOLOGIN, fixed `search_path`, existing operator EXECUTE boundary and runtime lack of assignment/config DML. Any SECURITY DEFINER change is exact-manifest L3 review, not a routine UI edit. Do not weaken existing intake predicates/guards.
- Existing runtime SELECT on NWS topology/assignment and canonical owned custody is reuse; no new Identity/Merchant/Finance SELECT, PUBLIC EXECUTE, role membership or owner bypass is authorized. No new runtime Inventory write grants.
- Security impact: new site-scoped read capability and data disclosure surface, authority before list/total/detail, current revoke/expiry checks, safe mixed-owner metadata, no label/contact/price payload. Exact cohort predicates must match list/count/search.
- Rollback/recovery: read has zero business effect. Invalid/revoked/foreign/unaccepted/source-unavailable must expose no private state. Before rollout, a rejected decision leaves feature unimplemented. After an approved forward migration, application rollback must deny/hide the new route and use an independently reviewed forward restriction if required; never drop audit/history or repair/rewrite applied migration to reverse it.
- Required tests/AC: real Personal and Business two-Parcel Booking→scan→Accept→Inventory list/detail/search→reload on owned HTTPS+PG18; exact accepted set/current site, no second custody/balance/event; wrong site/actor/current revocation/expiry/unaccepted/foreign/query/page/source-unavailable denial, list/count cohort/privacy. UI loading/empty/unavailable/error/deny/retry/responsive and persisted read-back. Cold/populated-forward/owner/ACL/constraint/preservation tests for capability delta; affected architecture and exact-head CI. SPM-T-02/05/06; readiness matrix SPM-T01/T02/T08/T09. Consumer source/version/run ACK separate from test PASS. All new tests NOT_RUN here.

#### 4. CR-SPM-SORT-MANIFEST-20261130 — remaining SPM protected increment

**Tasks:** B-S2-02/03/04 plus05/06. **New decisions:** SPM-POL-01…04; remaining PERM/API/DTO/PORT/DB/SQL/ACL. Functional exact whole-Shipment/Seal-not-movement constraints were retained; implementation and L3 authority remain BLOCKED.

##### Exact business/policy/public contract

- POL01: prepare already-held cargo after sender suspension; no new intake and no hold bypass; required unavailable hold source fails mutation closed. POL02:1–100 distinct Parcels, one origin Station/service/next Hub, entire still-held booked set per included Shipment; no split; mixed owners with redacted metadata. POL03: Draft replace/cancel with reason; immutable Seal, no unseal/sealed cancellation/release workaround. POL04: trusted Local/Test operator publishes explicit effective destination→next-hop rules based on actual approved NWS links/four SIM tuples; outgoing topology alone is insufficient.
- New capabilities `PARCEL_SORT`, `MANIFEST_PREPARE` plus `PARCEL_INVENTORY_READ` and existing SITE_READ/current site assignment. Sort requires SORT+INVENTORY; manifest mutation PREPARE+INVENTORY. No role-label or STATION_INTAKE inheritance.
- Under `/api/v1/ops/sites/{siteId}`: SPM-API03 POST `/sorting-decisions`;04 GET `/manifests`;05 POST `/manifests`;06 GET `/manifests/{manifestId}`;07 PUT `/manifests/{manifestId}/parcels`;08 POST `/manifests/{manifestId}/seal`;09 POST `/manifests/{manifestId}/cancellation`;10 GET `/manifests/{manifestId}/events`;11 GET `/preparation-receipts/{key}`. Exact fields are SPM-DTO04–15; no fields added by this section. PORT01 methods remain those in immutable §5.
- UUID Idempotency-Key all mutations; If-Match `"vN"` for replace/seal/cancel, explicit preparation version for sort. Same binding/current-authority receipt replay precedes stale ETag denial; changed actor/site/input conflicts. Create201/other200; proposed errors400/401/403/404/409/412/422/503 exactly per SPM§4. Seal produces no custody/IN_TRANSIT/tracking movement.

##### Exact proposed persistence/ACL manifest

SPM-DB01…07, all **NEW PROPOSED**, no current table or migration is asserted:

1. `dispatch.station_sort_rule`: rule UUID/version uniqueness; actual from/to/link version and dataset/service/origin/destination/effective interval; immutable published versions/no overlapping applicability.
2. `dispatch.parcel_sort_decision`: canonical Parcel/custody/Shipment/actor/assignment/site/rule/version provenance; UNIQUE(Parcel,preparation_version), immutable decisions; no reserved re-sort.
3. `dispatch.station_manifest`: legal DRAFT/SEALED/CANCELLED transitions, positive version/digest; immutable sealed/cancelled header.
4. `dispatch.station_manifest_parcel`: PK(manifest,version,Parcel); exact sort/custody FK, immutable reviewed revision/snapshot, no Merchant document substitution.
5. `dispatch.parcel_manifest_reservation`: Parcel PK and exact item/revision FK, one active allocation; Draft replace/cancel bounded release; Seal freezes. Grouping exclusivity, not physical inventory.
6. `dispatch.station_preparation_audit`: immutable mandatory actor/site/request/operation/target/version/time/digest/reason evidence.
7. `dispatch.station_preparation_receipt`: PK(actor,site,key); immutable operation/original version/input SHA256/result/audit binding.

- Only needed composite UNIQUEs on **Dispatch-owned** existing custody/link columns for exact FKs. Column types/catalog reconciliation and generated SQL remain implementation gates; proposal is not executable DDL review. No Orders private reads or missing-source defaults.
- SPM-SQL01 NEW `dispatch.configure_local_station_sort_rule(p_request UUID,p_rule UUID,p_expected BIGINT,p_config JSONB,p_reason TEXT) RETURNS TABLE(rule_id UUID,version BIGINT,replayed BOOLEAN)`. Exact config keys: `fromSiteId,toSiteId,linkVersionId,datasetVersion,serviceCode,originArea,destinationArea,state,effectiveFrom,effectiveTo,environment`. Existing trusted operator/NOLOGIN writer and bounded source binding reused, operation allowlist extends SORT_RULE only; no automatic real grant.
- NEW private `dispatch.guard_station_preparation()`, `dispatch.require_complete_station_preparation()`, `dispatch.require_station_preparation_authority()` trigger functions. First two SECURITY INVOKER under canonical owner; authority guard follows existing reviewed NWS SECURITY DEFINER/NOLOGIN/fixed-search_path pattern **only after exact L3 approval**. No PUBLIC/private-guard direct runtime/operator EXECUTE. Deferred completeness/current-authority recheck at commit.
- ACL01: runtime SELECT/INSERT new immutable facts/audit/receipts; SELECT/INSERT and column-bounded UPDATE Draft header/reservations; DELETE only matching guarded Draft reservation release. Runtime cannot write rules/assignments. Network writer only own rule/bounded sources; operator EXECUTE only new operator function. No extra Identity/Finance/Merchant SELECT, CREATEROLE, memberships, pg_control_system or definer owner bypass.
- Proposed affected Java: same new SPM public port/implementation/config/Workflow class as first increment, **expanded methods require later exact path scope**, not inherited from GET allowlist. Later Sort/Manifest UI/test filenames are **NOT_ASSIGNED/NOT_SPECIFIED**; do not treat Inventory files as blanket approval. Existing NWS allowlists/operator definitions require approved forward amendment; all applied migration files remain unchanged. Next-free migration version/filename **NOT_RESERVED**.
- Business/security reason: trustworthy operational preparation over actual held cargo; prevents double allocation, stale route decisions, forged scans, wrong site/source, mutable seals and hidden partial commits. Authority lock order existing Identity→Dispatch, then canonical sorted Parcel IDs/manifest; never call Merchant-active BIA intake wrapper after Dispatch locks. Revalidate before commit.
- Rollback/recovery: sort/manifest/items/reservation/audit/receipt commit together or full rollback; forced late failures leave original custody/Booking/UNPAID unchanged. Lost response scoped receipt GET/current-authority read-back, no duplicate command. No unseal/cancel-after-Seal workaround. App rollback leaves immutable history intact; forward reviewed schema/restriction amendment only, not migration repair/down-delete.
- Required tests: SPM-T-01…06 (immutable§8), readiness SPM-T03…T09: PG18 cold/populated-forward/direct-DML/FK/CHECK/owners/ACL/history; Personal/Business exact2Parcel flow; wrong/stale route/service/rule/link/holder; missing/duplicate/foreign/wrong-next-hop/full-set denial; competing manifests/no double reservation; replay/input binding/revocation races; injected audit/item/reservation/receipt rollback; real Ops sort→Draft→Seal→reload with denial/conflict/unknown recovery. No physical movement from Seal. Consumer event/source ACK distinct. All NOT_RUN here.

#### 5. CR-TRH-PROOF-SOURCE-20261130 and TRH-G0-SEC — physical handover/Hub

**Tasks:** B-S3-01…06. Requires effective SPM sealed source/current holder and TRH-POL01…06, transport source and protected manifest approvals. S1 G7 is not a prerequisite; its evidence also cannot supply any of these missing approvals.

##### Genuine transport authority/proof remains MISSING

- **Owning module, approved public transport identity/assignment/leg/checklist/seal/acceptance/arrival interface and tested source SHA: MISSING_APPROVED_SOURCE.** No module/name/API is invented here. A Hub registry row, Courier role/DeliveryRun, OPS body fields or a synthetic driver cannot replace it.
- Required source semantics already specified by TRH§1/3: independently current assigned line-haul actor; effective leg/from/to/expiry; genuine seal/checklist and transport acceptance receipt; later genuine destination arrival source. Station staff cannot ACK for driver; driver arrival is not Hub receiver acceptance. An opaque UUID alone is not proof.
- Affected Co-Owners and legitimate actual Identity/transport owning authority must identify/approve that source; independent L3 reviewer must assess privileges/proof/lifetime/transaction binding. Hoàng provider and Triết affected Dispatch/Courier reviewer are **proposed coordination roles only**; Triết is not assigned as transport owner by this record. Nam reviews only Customer/public Orders effects.

##### Exact policy/capability/API/fields

- POL01 one sealed revision/origin/Hub/service/leg and exact1–100 Parcels, no split outbound. POL02 exact scans plus independent transport ACK before atomic handover. POL03 actual nonempty observed expected subset may receive; unreceived stays transport, excess never changes identity/custody. POL04 further sessions receive remaining expected set only with valid current source; no receive twice. POL05 reconcile requires all expected received/no open discrepancy; no loss/damage/compensation waiver. POL06 SPM reservations remain immutable; transfer exclusivity/current custody prevents reuse.
- Proposed states `PREPARED→IN_TRANSIT→PARTIALLY_RECEIVED→RECEIVED→RECONCILED`, full first receive may go IN_TRANSIT→RECEIVED; PREPARED→CANCELLED only before handover, without unsealing SPM. Revision0 is proposed projection over genuine S1 acceptance; movement1 handover/movement2 Hub receipt, distinct from manifest/aggregate/S1/site versions. No later movement policy silently added.
- Proposed capabilities `TRANSFER_READ,TRANSFER_PREPARE,TRANSFER_HANDOVER,HUB_RECEIVE,TRANSFER_RECONCILE` + SITE_READ/current operation-specific origin/destination assignment. No inherited intake/Admin/Merchant role authority.
- API root `/api/v1/ops/sites/{siteId}`; TRH01 GET `/transfers`;02 POST `/transfers`;03 GET `/transfers/{transferId}`;04 POST `/transfers/{transferId}/handover-scans`;05 POST `/transfers/{transferId}/handover`;06 POST `/transfers/{transferId}/receiving-sessions`;07 POST `/transfers/{transferId}/receiving-sessions/{sessionId}/observations`;08 POST `/transfers/{transferId}/receiving-sessions/{sessionId}/confirmation`;09 POST `/transfers/{transferId}/reconciliation`;10 POST `/transfers/{transferId}/cancellation`;11 GET `/transfer-receipts/{operationKey}`;12 GET `/transfers/{transferId}/events`.
- Exact proposed command fields, unchanged from TRH§4: `PrepareInput {manifestId,manifestVersion,manifestSetDigest,transportLegRef}`; `BarcodeInput {barcode}`; `HandoverInput {scanIds,expectedCustodyVersions,transportAcknowledgementRef}`, version item `{parcelId,movementRevision}`; `ReceiveStartInput {transportArrivalRef}`; `ReceiveConfirmInput {sessionVersion,observationIds,receivedParcelIds,expectedCustodyVersions}`; `ReconcileInput {expectedSetDigest}`; `ReasonInput {reason}`. Actor/time/current holder derives server-side; no client force/waive/ready/owner flags.
- Read fields are exact TRH TransferDetail/Page/Scan/ReceiveSession/ReceiveObservation/Receipt/Event/EventPage in immutable§4; no extra fields authorized. In particular unknown/foreign observation returns `UNEXPECTED,parcelId:null`, lists omit proof/full Parcel arrays; receipts require original actor/site/key/current rights. Per-transfer immutable sequence, not global timestamp causality. Mutations UUID key plus If-Match transfer version (except Prepare), confirmation also session version; current-authority receipt recovery before stale-version rejection. Exact error/status/ETag semantics remain proposed §4, not a registered API.
- **Public transport port/class/method signature: NOT_SPECIFIED**, awaiting actual owning source. Workflow local-transaction composition is proposed; exact implementation Java/UI/test path allowlist **NOT_ASSIGNED**. Do not invent `TransportProof` Java API or concrete transport module to make this package appear complete.

##### Proposed TRH persistence/guards/ACL/transaction

TRH§6 ten **NEW PROPOSED Dispatch tables**: `network_transfer`, `network_transfer_parcel`, `network_handover_scan`, `network_receive_session`, `network_receive_observation`, `network_custody_movement`, `network_transfer_discrepancy`, `network_transfer_event`, `network_transfer_audit`, `network_transfer_receipt`.

- Exact source FKs/versions/digests and expected set immutable; one active Manifest transfer/nonterminal Parcel transfer; movement PK(Parcel,movementRevision) and prior acceptance/previous movement linkage; one current holder projected from original acceptance+latest movement, **no new inventory/current-holder balance table**. Lock original custody even before first movement. Transfer events UNIQUE(transfer,sequence), receipts PK(actor,site,key), confirmed sessions immutable.
- NEW private `guard_network_transfer()`, `require_complete_network_transfer()`, `require_network_transfer_authority()` trigger functions. First two INVOKER/canonical owner; authority predicate/fixed search_path and any needed definer exact owner/signature/ACL/read allowlist require independent L3 approval. No PUBLIC/private guard direct EXECUTE or new Identity/Orders/Finance SELECT/membership granted by proposal.
- Candidate runtime SELECT/INSERT new immutable facts/events/audit/receipts; column-bounded UPDATE only legal mutable transfer/session header transitions. No history UPDATE/DELETE, runtime DDL, rule/assignment configuration. Existing trusted operator functions unchanged except separately approved exact capability allowlist amendment. Existing NWS V45 objects are read/forward-amend candidates, **never historical migration edits**. Next-free migration number/filename NOT_RESERVED.
- Proposed lock order TRH§3: Identity authority→NWS authority→SPM Manifest→transfer→transport assignment/proof→sorted original custody. Actual transport owner must review its order before code; resolve cycles, never independent release-then-forget transactions. Current authority/both participants rechecked at commit.
- Security/business reason: authentic sender→transport→Hub responsibility; no teleport, duplicate receipt, silent shortage closure, excess-as-owned data, double custody or private foreign disclosure.
- Rollback/recovery: complete outbound movement/exact scans/event/audit/receipt all atomic; receive confirmation updates only actual expected subset. Missing stays transport/open discrepancy; already received stays Hub. Late fault/revoke/assignment race must be valid serialized commit or full rollback. Lost response uses scoped receipt and authoritative read-back, no second automatic physical command. Reverse/cancel after handover needs separate approved policy. Preserve immutable history on app rollback and use reviewed forward correction only.
- Required tests TRH§8 B-S3-01/02/03/04/05/06 and readiness TRH-T01…06: Personal+Business real S1→S2 sealed exact2Parcel→sender scans→genuine independent transport ACK→atomic movement; actual destination Hub UI/HTTPS/PG18 full and subset receive; explicit missing/excess/foreign/damaged discrepancy without fake identity/location; wrong site/actor/proof/expiry/version/duplicate; source-unavailable distinct from empty; concurrent sessions/replay/revocation/assignment change/late scan/event/audit/receipt failure; one holder or full rollback; cold/populated-forward/FK/guards/direct-DML/ACL/owners/checksum/architecture/exact CI; actual tested source+consumer ACK. **NOT_RUN; missing approved transport source prevents genuine E2E.**

#### 6. Consumer/source coupling and exact decisions still required

- `NER-D04`: authentic SPM sort/seal and TRH handover/receive/reconcile source references, immutable sequences/exact Parcel sets and actual S1 anchors/current custody. These producers do not yet exist under approved runtime authority. Network cannot fabricate producer events or widen origin-only CarrierCargo to Hub history.
- `NER-D02`: trusted admission→Orders issuer bridge/current revisions/private permit/lifetime/before-after validation and key lifecycle remain protected decisions; caller-created public Access/no-op requireCurrent is not genuine provenance. Network `NetworkExecutionFacts.shipmentEvents(NetworkEventReadAuthorization.Permit permit,String afterCursor,int size)` is **PROPOSED**, not a live port.
- `NER-D03`: deterministic DAG/authorized intersection/current reader parity intent accepted functionally only; final10000-node/64-watermark/source-cost/revision and adapter decisions require exact review. NER-FAC-HISTORY-01 intent is not an ACTIVE-facility new-grant policy. Existing404/code normalization is unapproved.
- `NER-D05`: Orders/Dispatch/Workflow/client per-path sole writer/different reviewer agreement and legitimate independent L3/security assignment still missing. Inventory path request is not NER implementation assignment.
- `DEH-D01…05`: later Hub→Courier eligibility/release signature/fields/permissions/custody version/proof/one transaction writer/source delivery still proposed; Inventory/Seal does not create ready-to-dispatch evidence. Do not fold unapproved Courier/DeliveryRun scope into this Network approval.

#### 7. Required consolidated disposition (actual approvers must complete)

Use existing decision IDs, no new blanket approval: `CR-SPM-INVENTORY-FIRST-20261130` (including exact first-subset DTO03 semantics + SPM-PERM01/API01–02/DTO01–03/PORT subset/operator-forward delta); `CR-SPM-SORT-MANIFEST-20261130` (remaining SPM-POL/PERM/API/DTO/DB/SQL/ACL); `CR-TRH-PROOF-SOURCE-20261130` (POL01–06 and named genuine owning source); `TRH-G0-SEC` (exact APIs/DDL/guards/ACL/lock order); `CR-NER-SEC-SOURCE-20261130`/NER-D02…05 for connected protected boundary. Exact affected-owner functional review and independent authorized L3 approval must be separate records.

Required reply per delta: `DECISION_ID | APPROVE_BOUNDED / REQUEST_CHANGES / BLOCKED | exact immutable contract/sections/blob | exact approved paths/SQL/privileges | sole CODE_WRITER | different functional reviewer and acceptance | independent qualified independent L3 reviewer identity/legitimate authority/assignment/decision receipt | required tests | unresolved exceptions`. Approval cannot be inferred from docs publication, CI PASS, S1 closure, proposed reviewer roster or presence of this package. Required missing source/SQL/path details are explicit BLOCKED exceptions, not permission for the implementer to invent them later.
---

## C. Orders/NER protected manifest

### Orders/Customer manifest source and scope

2026-11-30 · Nam V1-A consumer / Hoàng V1-B provider. **REVIEW PACKAGE ONLY / NOT_EFFECTIVE / NO RUNTIME AUTHORITY**. This section is part of this single package; it creates no separate approval or source change.

Immutable review input: [PR60 NER proposal at e20f199d3c2e43c9499b4868a096eed0ecd9f7c7](https://github.com/phamquoainam/logistics-capstone-project/blob/e20f199d3c2e43c9499b4868a096eed0ecd9f7c7/docs/implementation/network-customer-event-contract.proposed.md), read in full (312 split lines including final empty line / 23,171 UTF-8 bytes). PR60 is OPEN, docs-only. Actual inspected integrated source is `develop@d552dc19778d5fb3965f4e0a27e5b25964fcf9ac`. The proposal remains `PROPOSED / NOT_APPROVED / NOT_IMPLEMENTED`; no NER issuer, event port, route or cursor runtime was found by exact-name search in current backend/frontend production source. This decision record supplies no signatures or source locks.

#### 1. Decision boundary: existing bounded reuse versus new protected delta

| Decision | Existing authority / exact new decision | Current disposition |
|---|---|---|
| NER-D01 | Existing Personal current-owner check; Business current `shipment.draft.read` at immutable Shipment facility; null facility requires Org-wide authority. Nam review6108611530 approves only this bounded reuse. | `APPROVED_BOUNDED_REUSE_ONLY`; no issuer/API/ACL/key/runtime approval. |
| NER-D02 | Genuine admission-to-issuer provenance; private permit issuance/registry/lifetime; current authority before/after read; cursor authenticated encryption and key lifecycle. | `PENDING_INDEPENDENT_SECURITY`; exact bridge, owning revision sources, key registry/provisioning and source assignment unresolved. |
| NER-D03 | Reduced event envelope; causal deterministic pages; stable scope fingerprint; exact bounds/cost; immutable facility history and actual HTTP error mapping. | Nam6109687706 is functional parity intent only; exact adapter/revision/cost/security decisions still pending. |
| NER-D04 | Approved Spec012/SPM and Spec013/TRH source, schema, guards, sequence/predecessor guarantees and genuine events. | `BLOCKED_SPEC012_SPEC013`; current S1 intake approval does not authorize these producers. |
| NER-D05 | One writer for every Orders/Dispatch/Workflow/client/security path, with different qualified reviewer; separate protected technical approval. | `UNASSIGNED`; writer/reviewer suggestions below are `PROPOSED_NOT_EFFECTIVE`. |

Business purpose: Customer/Business can inspect the genuine Shipment-specific network history after Station acceptance. Security purpose: mixed-owner Manifests must never expose foreign Parcels, contacts, money, actor/driver PII, source counts/versions or private proof/receipt references. Reading never manufactures custody, `SORTED`, `MANIFESTED`, `IN_TRANSIT`, `AT_HUB`, Delivered or payment facts, nor updates immutable Booking/obligation/S1 Handling state.

#### 2. Exact existing paths and proposed affected paths

Paths in backend rows are relative to `app/backend/src/main/java/com/elogistic/backend/`.

| Source surface | Observed existence and behavior | Proposed change boundary / writer decision |
|---|---|---|
| `orders/api/ShippingDrafts.java`; `orders/api/BusinessPreparations.java` | **EXISTING** public Access interfaces with `requireCurrent`; not independently registered Identity capabilities and not sufficient proof for new issuance. | Preserve existing APIs unless an exact reviewed bridge amendment requires a bounded delta. Nam proposed Orders writer; approval pending. |
| `identity/api/customer/CustomerAdmission.java` | **EXISTING** `execute` owns physical admission transaction; `requireCurrent(Context)` rejects constructed/captured authority. Subject exposes `securityVersion`; Context contains session/account/correlation, not a complete NER authority-revision vector. | Trusted public composition is a review input. No new Identity API/private SQL/privilege is authorized. Any necessary exact Identity bridge delta requires assigned Identity writer and independent security approval. |
| `merchant/api/customer/BusinessWorkspaces.java`; `merchant/internal/infrastructure/JdbcBusinessWorkspaces.java` | **EXISTING** current context/scope and membership `authorityVersion`, Org-wide null-facility rule, active Org/member/initial-Owner eligibility. | Merchant owner must validate revision semantics; do not assume one membership version covers all grant/facility/account/session changes. No private Merchant read by Orders/Dispatch. |
| `orders/api/PilotHandling.java`; `orders/internal/infrastructure/JdbcPilotHandling.java` | **EXISTING** canonical Personal/Business handling, Shipment/Parcel ownership, current pre/post checks. `businessSelf` checks exact Org + `scope.permits("shipment.draft.read", immutableFacility)` without `requireActiveFacility`. | Reuse owner facts; no contact/price-rich CarrierCargo serialization into new event envelope. Nam proposed Orders writer only within approved delta. |
| `workflow/internal/web/StationIntakeHttp.java`; `workflow/internal/web/BusinessPreparationHttp.java` | **EXISTING** trusted Customer admission callback and Personal owning handling read / Business context composition. Business unavailable-context and resource denial currently map to HTTP404. | Shared composition requires an exact affected-path manifest and single writer. These are context references, not an assignment to modify intake. New NER adapter filename is **UNASSIGNED**, not claimed existing. |
| `orders/api/NetworkEventReadAuthorization.java` | **PROPOSED / NOT_IMPLEMENTED** exact proposal type, Personal/Business callback issuance and `requireCurrent(Permit)`. | Nam proposed Orders writer. Private implementation file/class and trusted bridge remain **UNSPECIFIED/PENDING_REVIEW**; do not invent or claim a current capability implementation. |
| `dispatch/api/NetworkExecutionFacts.java` | **PROPOSED / NOT_IMPLEMENTED** exact proposal type, `shipmentEvents(permit, afterCursor, size)`. | Hoàng proposed provider writer. Concrete internal source adapters/files require approved SPM/TRH manifest; no Orders/Identity private imports. |
| Personal `/api/v1/customer/shipments/{shipmentId}/network-events`; Business `/api/v1/merchant-organizations/{organizationId}/shipments/{shipmentId}/network-events` | **PROPOSED / NOT_IMPLEMENTED** paths from NER; not existing S1 endpoints. | Exact Workflow controller/bootstrap/test paths and shared writer must be accepted under D05 before edits. |
| `app/frontend/web/src/customer/ShipmentHandling.tsx`, `BusinessShipments.tsx`, `BusinessShipmentTabs.tsx`, `client.ts` | **EXISTING** Customer/S1 handling surfaces. | Candidate consumers only; new client DTO/functions/UI mappings are **NOT_IMPLEMENTED/NOT_ASSIGNED**. Final mapping must preserve UNKNOWN/UNAVAILABLE versus empty and partial per-Parcel history. |
| Cursor key registry, provisioning/storage, crypto adapter/configuration | **PROPOSED CAPABILITY / NOT_IMPLEMENTED / NO APPROVED PATH OR PROVIDER**. | Exact owning source/path, secret custodian, access and deployment configuration require independent crypto/security disposition. No implicit reuse of IAM/CSRF/mail/receipt keys. |

#### 3. NER-D02 — issuance provenance, lifetime and current authority

The immutable proposal lines54–78 separates two controls that must both be approved. First, authenticate the **input bridge** from genuine `CustomerAdmission.execute` and actual `BusinessWorkspaces.inOrganization` to the Orders issuer. A caller-created public Access object with matching account fields and no-op `requireCurrent`, even inside a transaction, must never obtain a real permit. RequestId, transaction presence, callback shape or caller-provided validator is not proof. Exact bridge signature, owning source writer, registration/current-context validation and physical transaction binding remain unresolved; this package requests a concrete design, not approval of an invented mechanism.

Second, the proposal's private final Permit plus issuer-private `IdentityHashMap` registry is only a **candidate** for validating permits already legitimately issued. It binds actual object identity, canonical Shipment/exact Parcel set, owner/resource/scope, issuing datasource, actual transaction/physical connection and active callback lifetime. A private transaction synchronization resource owns cleanup; callback exit invalidates in `finally`; transaction completion clears it. No exported constructor, static/global permit cache, client permit, custom validator or escaped reusable capability. Dispatch resolves the actual approved Orders issuer and checks current registry/connection/callback/owning authority before cursor/source queries and again before return. An exception, rollback, context expiry or revocation must not leave a usable permit.

Stable fingerprint inputs from NER4.2 require named **owning current revision sources and semantics**: realm, authenticated account, owner type/canonical owner, immutable facility-or-null, Shipment, sorted canonical Parcels, sorted current account/membership/permission-scope authority revisions and reviewed facility-policy ID. Existing `CustomerAdmission.Subject.securityVersion` (through the admitted Context actor) and Merchant `BusinessWorkspaces.Context.authorityVersion` are observed inputs, not proof of completeness. No fabricated revision constant, token jti, RequestId, physical transaction ID, callback/permit identity or cross-private table query may substitute for missing current sources. Repeated legitimate page requests get distinct short-lived permits with the same fingerprint only while actual resource/authority facts remain unchanged. Exact account/session/grant/facility/Org revision coverage remains D02/D03 approval work.

#### 4. “SigningKeyLifecycle” reconciliation: NER proposes authenticated encryption

The user's key-lifecycle review item is covered here, but the immutable NER candidate is **AES-256-GCM cursor authenticated encryption**, not an asymmetric digital-signature or signing-key API. Its authentication tag detects tampering while encryption hides operational watermarks/versions. No new signature algorithm, private/public signing-key pair, provider or key service is proposed as implemented. If reviewers require digital signing instead of, or in addition to, AEAD, that is a new exact cryptographic delta requiring its own approved purpose/threat model/wire change.

NER-SEC-CURSOR-01 candidate: dedicated cursor-only32-byte server key; `NER1.kid.base64url(nonce || ciphertext || tag)`; kid1–16 ASCII alphanumerics; random96-bit nonce; AES-256-GCM128-bit tag; AAD `ARGOPOST:NER-V1:cursor:` + kid. Canonical plaintext binds scope fingerprint, Shipment, graph digest, fixed size, emitted count, last node, issued/expires and sorted unique owning watermarks. Token≤4096 ASCII bytes, plaintext≤2048, lifetime15minutes from server issue with no sliding renewal; continuation size1–50 fixed. These parameters remain review candidates, not active defaults.

Required explicit key decisions, all **PENDING_INDEPENDENT_SECURITY / NOT_PROVISIONED**:

- Name owning key registry, approved configuration/storage path, authorized provisioner/custodian, runtime read privilege and isolated-test injection; choose no provider or secret-storage policy by inference. No keys/secrets in repository, logs, artifact payloads, cursor diagnostics or client bundles.
- Approve dedicated purpose and environment separation from IAM, CSRF, receipt, SMTP and other tokens; algorithm/tag/encoding/AAD/domain binding and nonce uniqueness must be reviewed. Exact key generation/entropy and nonce collision prevention must be demonstrated without invented benchmarks.
- Define active key selection, unique kid, rotation schedule/authority, overlap and retention. Proposal accepts current and previous kid only for the original remaining15minute lifetime; old tokens never get renewed by paging/rotation. Approve precisely when previous is retired and key material destroyed; do not claim a current registry supports this.
- Define emergency revocation/compromise behavior and operator authority. Retired/revoked/unknown kid denies; a compromised key must not remain accepted merely to finish the15minute window. Exact revocation propagation and bounded cached-key behavior must be specified/tested; no indefinite old-key fallback.
- Define server-clock trust and future/expired token handling. Malformed/oversize/bad tag/expired/future/unknown-version/key →400 CURSOR_INVALID after current resource authorization. Missing required protection/configured source →503 SOURCE_UNAVAILABLE. No unsigned/base64/plaintext fallback and no decrypt/foreign existence oracle.

Replay semantics are read-only deterministic replay, not a one-time financial/write nonce. Same valid cursor/current scope/watermarks yields the same page without mutation. Invalidated current session/account/member/grant denies before replay; authorized reader with changed resource/authority revision gets409 CURSOR_STALE. Foreign-resource cursor gets400 only after current resource authorization. No replay creates an event, receipt, meaningfulAction, custody or payment.

#### 5. NER-D03 — privacy, facility parity, causal pages and bounded work

Approve only the reduced envelope in NER3: Shipment-bound source event IDs, actual authorized Parcel intersection, reviewed sourceKind/type, occurredAt/site and authorized predecessor references. No mixed Manifest whole set/count, sourceId/version/sequence, contacts, money, actor/driver data, scan/private proof URL or receipt key. Dedup is `(sourceEventId, shipmentId)`; internal operational facts stay encrypted/internal. No new persisted mirror/dedup business table and no whole-Shipment stage inferred from a partial Hub receipt.

CURRENT_READER_PARITY is functional intent: current Business Org/member + draft.read at immutable facility may read that authorized immutable history even if facility later inactive; null facility still needs Org-wide scope. It grants no shipping-creation or physical-custody right. Current inactive/unavailable Business context remains unavailable; proposed normalization of existing `BUSINESS_CONTEXT_UNAVAILABLE`404 into new NER `RESOURCE_NOT_FOUND` needs explicit adapter review. Preserve actual Customer admission errors; no blanket401/403 rewrite or “stored creator is authorized” shortcut.

Approve exact consistent snapshot/watermark and causal graph algorithm before implementation: authorize/filter first; immutable monotonic owning sequences with no insertion below captured maxima; authentic S1 anchors, same-source predecessor, per-Parcel movement predecessor and referenced sealed-Manifest edges. Deterministic Kahn order uses source-kind rank then UUID among ready nodes, never timestamp order. Missing mandatory predecessor/cycle/corrupt source fails503, not a plausible partial history. Cursor continuation recomputes/verifies same graph digest/count/last node at the original watermarks; new events wait for fresh first page. No skip/duplicate/rebase across pages. Candidate≤10000nodes/64watermarks and token bounds require exact source/cost review and failure tests; exceeding approved bounds returns503 without partial data/count/cursor. No cost or benchmark acceptance is asserted here.

#### 6. Writer/reviewer/security decision — proposal is not appointment

| Change set | Proposed writer | Proposed different technical reviewer | Effective authority required before work |
|---|---|---|---|
| Orders issuer/resource scope and Customer consumer | Nam | Hoàng for affected-provider/interface review; Triết only if explicitly assigned and qualified for that exact scope | Affected Orders/Dispatch agreement and named independent security reviewer for D02; Nam's functional ownership is not security approval. |
| Dispatch facts/source projection | Hoàng | Nam for consumer/privacy contract; Triết only under exact assignment | Approved SPM/TRH source and affected-owner review; protected ACL/schema review remains independent. |
| Shared Workflow/admission composition/client/bootstrap | **UNASSIGNED** until exact-path manifest; propose one designated writer only | Different affected-owner reviewer, exact appointment pending | Shared lock; approved trusted-bridge and revision/error mapping; Identity/Merchant involvement assigned if those public contracts change. |
| Crypto/key lifecycle/provisioning | **UNASSIGNED** | **Independent crypto/security reviewer UNASSIGNED** | Explicit actual security/key-management authority; cross-member reviewer proposal alone is NOT_EFFECTIVE. No Nam/Hoàng/Triết security authority is inferred. |

Record one decision package with `DECISION_ID | IMMUTABLE_SOURCE_HASH | NER-D02…D05 + linked SPM/TRH IDs | EXACT_DELTA/PATHS | AFFECTED_DOMAINS | CODE_WRITER | DIFFERENT_REVIEWER | SECURITY_APPROVER/AUTHORITY | ACCEPT/REJECT/CONDITIONS | TEST_GATES | ROLLBACK`. Rejection or pending security review blocks the exact delta; no alternate tool, invented capability, borrowed key or private-read workaround.

#### 7. Acceptance evidence and rollback gates

All following new-boundary tests are **NOT_RUN / PENDING_APPROVAL**, not evidence of existing NER readiness:

1. Genuine PERSONAL/BUSINESS owning callback issuance and pre/post validation; foreign owner/Org/facility/null-scope denial; constructed Access/no-op validator, constructed/copied/escaped/expired/foreign-datasource permit, new physical connection, callback exit/rollback/transaction completion and concurrent revocation cannot read or leave usable authority. Capture genuine canonical set and current revision binding without PII.
2. Fingerprint uses approved complete owning revisions; fresh permit/current same facts continues; grant/session/Org/member/facility/resource change fails correctly before private existence/count; no fake revision or RequestId substitution. Current Business unavailable-context404 and any newly approved normalization verified separately.
3. AEAD round-trip and domain isolation; tamper/wrong AAD/kid/nonce/tag, invalid canonical encoding, future/expiry boundary, duplicate/oversize vectors/tokens, changed Shipment/size/authority and missing configuration all fail closed with approved error mapping. Rotation overlap≤originalTTL, retired/compromised revocation, no sliding renewal/no old-key fallback/no secret leakage; exact key lifecycle/source authority recorded.
4. Mixed-owner Manifest redaction; exact same-Shipment Parcel intersection and predecessor references; independent page requests, clock skew, ties, S1 anchors, causal pagination, replay/dedup, appended events and reordered/corrupt/missing predecessor sources; approved maximum-cost/bounds plus over-limit failure. No unauthorized counts or source version leaks.
5. Actual approved SPM sort/seal and TRH handover/partial Hub receipt source events; Seal does not move custody; partial receipt does not claim all Parcels or Delivered. Customer and Business UI→real HTTPS→same isolatedPG18→read-back, wrong audience/current scope, unavailable versus empty, privacy/loading/error/stale/retry. Bind exact producer/consumer revisions, event refs and consumer ACKs. Preserve S1, immutable Booking/UNPAID, transaction/DB ACL and architecture gates. Reuse unchanged valid evidence; do not fabricate new runs.

Rollback candidate is fail-closed withdrawal of **only newly approved NER runtime exposure**, using the deployment/configuration mechanism that the final package explicitly names; none is claimed existing. Preserve S1 readers/approved policy, immutable producer events, custody and Booking/finance facts. Disable new endpoint/consumer exposure on issuer/key/source validation failure; show truthful unavailable. Revoke cursor keys only by approved custodian decision; do not reactivate compromised keys or issue unsigned cursors to recover availability. Any applied DB migration is forward-only under its own approved rollback/repair plan; no historical edit, destructive data rollback, synthetic event deletion or Flyway repair. Deployment itself remains outside this section's authority.

#### 8. Hard dependencies and next permitted deliverable

S1 technical closure and source availability are inputs, **not extra S2/S3 formal-signature dependencies**. Required blockers are approved SPM/TRH policy/API/schema/ACL/guards and sole source writers; authentic append-only sequences/predecessors/current holder/received subsets; approved D02 bridge/current-revision mapping; exact cursor key/crypto decision; D03 envelope/error/facility/cost limits; D05 effective per-path assignments. `B2A-S2/S3-EVENTS` CONTRACT, INTEGRATION and EVIDENCE remain separate levels. D01 or S1 ACK alone does not establish CONTRACT_READY. Next safe deliverable is the single exact protected design/authority disposition with independently reviewed bridge/key/producer mapping; no new runtime patch while these decisions remain pending.
---

## D. Independent execution, UX and acceptance matrix

### S2/S3 execution, UX and acceptance preparation

2026-11-30 · Nam V1-A · **PREPARATION ONLY / NOT_RUN cho runtime S2/S3**.
Preparation only within this single record; no approval, assignment, source lock, runtime contract or PASS is supplied.
Không đổi task IDs, deadline, policy, endpoint/DTO/error/schema/permission hay
chọn key/storage/provider. Không tạo thêm engine hoặc bộ test trùng.

Nguồn: North Star; DoR; Member01/02/03 V.1–V.3/VI; lịch active
29/11–07/12; Hoàng T2 S2/S3 Readiness; SPM-V1/DEH-V1 proposals; Nam scoped
disposition trên PR60 revision `2d84e0ec1b69f8f3daf7bb9234f28c9b65198423`.
Lịch 28/11–05/12 là historical; S2 03/12 và S3 04/12 vẫn là target có điều kiện.
S1 G7 không là prerequisite cho một increment S2/S3 đã có đủ authority riêng.

#### 1. Reuse đã hoàn thành và delta thực sự của phần này

| Hạng mục | Evidence đã có / giới hạn | Xử lý hiện tại |
|---|---|---|
| Current Personal/Business reader boundary | `3f343a2b45f18646b548fb7eae3340a01e856c79`: 8/8 isolated client contract tests PASS, lint/typecheck PASS; exact two-Parcel Station event/current approved GET paths; reject foreign Shipment/unapproved Hub/event/paging payload; 403/404/503 vẫn là errors với một read | **REUSE, không rerun/viết lại**. Không phải Backend authorization, genuine SPM/TRH producer hoặc S2/S3 E2E proof; kiểm tra fingerprint khi tích hợp sau này |
| Hoàng UI gap/test-plan | Readiness đã có B-S2-05 UX map, SPM-T01…09, Spec013 boundary và TRH-T01…06 | **REUSE** toàn bộ acceptance intent; không tạo duplicate tests. Các ID này vẫn NOT_RUN cho runtime mới |
| Nam functional disposition | ACK_FUNCTIONAL_SPLIT Inventory-first; ACK_SOURCE_MAPPING_AND_PARITY_INTENT cho owning Customer reader; chưa cấp capability/security/runtime | **REUSE bounded ACK**, không nâng thành toàn bộ PR60/SPM/TRH/NER approval |
| Delta mới ở đây | Gắn exact member tasks vào một thứ tự gate, UX failure/recovery và AC coverage chung; tách authority blocker với producer dependency | Chỉ consolidation để review/execution sau approval. Không implementation/test run/benchmark mới |

#### 2. Task readiness theo phạm vi thực tế

Readiness của preparation không đồng nghĩa runtime ready. Một task có thể có
preparation sẵn làm nhưng runtime đồng thời bị chặn. **Không có new runtime gap
S2/S3 được xác minh READY_FOR_IMPLEMENTATION trong phần này**; existing reader
đã có test evidence nên không tạo việc implement lại chỉ để điền nhãn.

| Exact task IDs | Công việc độc lập hiện có thể làm | Runtime / hard dependency còn thiếu |
|---|---|---|
| A-S2-01 | **READY_FOR_CONTRACT_PREPARATION**: đối chiếu/đóng gói existing Orders public Parcel/Shipment/CarrierCargo semantics, exact booked set và consumer needs; reuse boundary 8/8. Chỉ xử lý concrete compatibility finding nếu có | API/field/scope expansion cần affected-owner contract + sole writer/reviewer; protected delta **BLOCKED_BY_L3_AUTHORITY**. Không invent Inventory/Hub reader từ current Station reader |
| A-S2-02 | **READY_FOR_CONTRACT_PREPARATION** + **READY_FOR_TEST_PREPARATION**: Customer sort/manifest timeline UX và event-provenance acceptance ở mục 3–4 | Wiring mới **BLOCKED_BY_L3_AUTHORITY** cho NER/admission/cursor/source/writer decisions; live outcome **BLOCKED_BY_HARD_DEPENDENCY** trên genuine S2 producer/read contract và delivered source+consumer ACK |
| A-S3-01 | **READY_FOR_CONTRACT_PREPARATION** + **READY_FOR_TEST_PREPARATION**: Transfer/Hub timeline, ordering/replay/privacy/unknown-state expectations | Cùng NER authority blocker; **BLOCKED_BY_HARD_DEPENDENCY** trên Spec013 approved implementation + actual transport handover/Hub receive events. Không mock Hub arrival |
| A-S3-02 | **READY_FOR_TEST_PREPARATION**: map existing immutable Booking route/pricing/obligation snapshot assertions vào SPM/TRH journeys, xác định change impact | Không phụ thuộc actual Hub event để soạn/review snapshot AC. Reuse existing PASS nếu fingerprint còn nguyên; chỉ viết/chạy test thiếu khi chứng minh gap và có authority, không sửa Booking snapshot |
| B-S2-01 / B-S2-05 (Inventory-only) | **READY_FOR_CONTRACT_PREPARATION** + **READY_FOR_TEST_PREPARATION**: tách list/detail already-accepted custody; UX cohort/privacy/failure matrix | **BLOCKED_BY_L3_AUTHORITY**: Inventory capability/admission, public port/transport path, exact path allowlist và independent security reviewer. Functional split ACK không cấp PARCEL_INVENTORY_READ |
| B-S2-02 / B-S2-03 / B-S2-04 / B-S2-05 | **READY_FOR_CONTRACT_PREPARATION**: SPM-POL/API/DTO/DB/SQL/ACL disposition; **READY_FOR_TEST_PREPARATION** theo SPM-T03…09 | **BLOCKED_BY_L3_AUTHORITY** cho policy, trusted route rule, sort/draft/seal/reservation/ACL contract; sau đó **BLOCKED_BY_HARD_DEPENDENCY** trên canonical accepted custody và approved rule source |
| B-S2-06 | **READY_FOR_TEST_PREPARATION**: reuse SPM-T01…09 và real HTTPS/PG18 harness planning | Execute runtime **BLOCKED_BY_L3_AUTHORITY**; full-stack **BLOCKED_BY_HARD_DEPENDENCY** trên implemented UI/API/custody/consumer integration |
| B-S3-01 / B-S3-02 | **READY_FOR_CONTRACT_PREPARATION** + **READY_FOR_TEST_PREPARATION**: independent transport actor/assignment, sender scan/handover/proof and one-holder transition | **BLOCKED_BY_L3_AUTHORITY** cho Spec013/transport Identity+proof+transaction; **BLOCKED_BY_HARD_DEPENDENCY** trên real sealed S2 set/current sender holder và approved transport proof source |
| B-S3-03 / B-S3-04 / B-S3-05 / B-S3-06 | **READY_FOR_CONTRACT_PREPARATION** + **READY_FOR_TEST_PREPARATION** theo TRH-T02…06: scan comparison, discrepancy, receive/reconcile, publication | **BLOCKED_BY_L3_AUTHORITY** cho partial receive/resolution/security/schema/publication; **BLOCKED_BY_HARD_DEPENDENCY** trên genuine handover and actual received subsets. Primary dependency là B-owned S2 + Spec013, không blanket wait Nam/Triết |
| B-S4-01; C-S2-01 / C-S2-02 | **READY_FOR_CONTRACT_PREPARATION** + **READY_FOR_TEST_PREPARATION**: DEH eligibility/candidate preview, missing/stale/nonlocal/exact-set deny expectations | **BLOCKED_BY_L3_AUTHORITY** cho approved DEH public interface/admission/version; physical runnable task **BLOCKED_BY_HARD_DEPENDENCY** trên actual Hub receipt. Manifest SEALED không đủ |
| C-S3-01 / C-S3-02; B-S4-02 / B-S4-03 | **READY_FOR_CONTRACT_PREPARATION** + **READY_FOR_TEST_PREPARATION**: network release vs Courier accept, atomicity/recovery, one custody writer, replay/race negatives | **BLOCKED_BY_L3_AUTHORITY** cho DEH/Spec014 Courier/transport privileges/proof/transaction boundary; physical accept **BLOCKED_BY_HARD_DEPENDENCY** trên genuine Hub holder/release. Không implement thay provider |

#### 3. Concrete UX actions/states để gộp vào existing acceptance

Các dòng dưới là acceptance intent từ existing assignment/SPM/TRH/DEH proposals,
không cấp route/field/permission mới. Tên logical state không tự thành wire enum.

| Actor / task | Actions và success read-back | Loading / empty / denied / error / unknown / retry |
|---|---|---|
| OPS Inventory — B-S2-01/05 | Mở site-scoped list, search/filter/page; xem Parcel/current holder từ canonical custody; item và total cùng authorized cohort | Loading không hiển thị cached data của site trước; empty chỉ khi successful authorized query thực sự không có kết quả; missing source = UNAVAILABLE, không số 0. Expired/revoked/wrong-site không lộ existence/count/receipt/PII. Error giữ đúng safe owning behavior; retry read kiểm tra current admission lại |
| Sort — B-S2-02/05 | Scan literal canonical barcode, xem approved effective rule/version, commit decision; reasoned re-sort history; reload chỉ hiện committed decision | Không auto-select route từ outgoing link; stale rule/holder/site/service -> deny/conflict, không success badge. Pending tránh double submit; lost response hiển thị unknown và đọc receipt theo surface đã được review; không tạo key mới để lặp command mù |
| Manifest — B-S2-03/04/05 | Chọn/review exact set; Draft create/replace/cancel có reason theo approved policy; Seal rồi read receipt/immutable version | Duplicate/foreign/held/partial set không silently bỏ item. Conflict giữ input để xem lại current set; disabled action không thay Backend authorization. Unknown outcome recover authorized receipt; successful Seal không hiển thị IN_TRANSIT/Hub/dispatch-ready. Không unseal/cancel sealed khi chưa có policy |
| Sender/transport — B-S3-01/02 | Review sealed set/current holder; actual scan, valid independently authorized transport acknowledgement/proof; xem committed handover receipt | Booking/registry/PDF/Seal không thay physical proof. Missing transport assignment/proof -> unavailable/blocked, không submit giả. Wrong actor/stale version/partial scan/late failure có feedback giữ prior holder; retry không move lần hai |
| Destination Hub — B-S3-03/04 | Arrival queue; so expected/scanned/received/discrepant sets; explicit missing/extra/wrong/damaged/partial reason; nhận đúng subset theo approved policy; reload holder/location | Không complete whole Manifest từ partial scan; extra barcode không tạo canonical Parcel. Chưa rõ command outcome -> unknown+reviewed receipt/read-back, không optimistic arrival. Denied/current grants/site thay đổi không lộ foreign set. Quyết định discrepancy chưa approved phải blocked, không tự bồi thường/mất hàng |
| Customer Personal/Business — A-S2-02/A-S3-01/02 | Existing Shipment/Parcel detail + timeline chỉ từ approved published facts; xem original Booking route/price/obligation snapshot tách live operational events | Loading/empty/error/unavailable phải phân biệt; no event không suy chưa có hàng hay zero balance. Existing owning errors giữ nguyên: BUSINESS_CONTEXT_UNAVAILABLE hiện 404 với code hiện hữu; không tự normalize toàn bộ 401/403/404. Không dùng creator thay current Org/member/facility scope; null immutable facility cần current Org-wide scope; permitted inactive historical facility không thành shipping grant mới. Retry read không duplicate timeline event |
| Dispatch preview / handover — C-S2-01/02/C-S3-01/02 | Hiện eligible/not-eligible theo approved current Hub facts; preview exact set; accept chỉ sau real authorized release và Courier context hợp lệ | Missing/SEALED-only source không show READY hay active runnable task. Stale/held/moved/returned/wrong Courier denies exact set; contract/mock preview chỉ UI_PROTOTYPE_READY. Không Customer/Admin/OPS impersonation thành Courier |

#### 4. Acceptance coverage (NOT_RUN cho increment S2/S3 mới)

Không tạo test IDs/suite mới ở đây. Gắn assertion vào SPM-T01…09/TRH-T01…06,
DEH proposed consumer matrix và existing reader tests khi có approved implementation.
Mỗi run sau này lưu exact source+contract revision, actor/site/owner, UI route thực,
sanitized request/event/receipt correlation, PG18 evidence và consumer ACK đúng level.

| Existing coverage / tasks | Functional AC | Security / replay / race / rollback AC |
|---|---|---|
| SPM-T01/T02/T09 — B-S2-01/05/06 + A-S2-01 | Given genuine accepted Personal/Business exact sets, Inventory list/detail chỉ cùng canonical current custody; filter/page total nhất quán; Browser→HTTPS→PG18 reload đúng | Wrong site/owner/audience, revoked/expired staff denied trước private existence/count; không client site override; read không mutate custody/receipt/financial state |
| SPM-T03 — B-S2-02 | Given approved current route rule + immutable Booking route facts, valid literal barcode creates đúng committed sort decision/history | Wrong route/service/site/current holder, stale rule, held/moved Parcel -> zero effect; route policy mới không rewrite Booking snapshot (A-S3-02) |
| SPM-T04/T05 — B-S2-03/04 | Exact whole-held Shipment set, distinct canonical Parcels; immutable Seal history; capacity/split boundary chỉ theo approved policy | Competing manifests/stale versions có tối đa một active reservation per Parcel; no duplicate/partial/foreign allocation. Seal không move holder hoặc emit movement |
| SPM-T06/T07 — B-S2-04/06 | Lost response + same authorized binding returns original receipt; changed payload/actor/site binding conflict | Inject late allocation/item/audit/receipt failure -> full rollback, không partial Seal/phantom inventory; Booking/UNPAID and prior custody intact |
| SPM-T08 — B-S2-06 | Cold + populated forward upgrade bảo toàn historical rows/checksums; exact PG18 owner/FK/CHECK/ACL | No PUBLIC/foreign private-read privilege expansion; direct-DML forgery rejected; no repair/historical migration edit/ORM update |
| TRH-T01/T04 — B-S3-01/02/06 | Actual scan + approved independent transport actor/ACK creates đúng một sender→transport transition/event/receipt | Seal/topology/Booking không đủ proof; same-key replay không duplicate; competing sender/receiver/revocation race one valid outcome hoặc complete rollback; audit/receipt late failure không orphan handover |
| TRH-T02/T03/T04 — B-S3-03/04/06 | Actual Hub scan compares expected vs observed; authorized receive updates đúng accepted subset; discrepancies explicit | Wrong destination/site/actor/stale transfer denied; missing/unreceived giữ prior holder; extra scan không tạo Parcel; receiver race/replay/late failure preserves one-holder invariant |
| TRH-T05 + DEH consumer matrix — B-S3-05/B-S4-01…03/C-S2-01…02/C-S3-01…02 | Chỉ real Hub-received eligible exact set có preview/approved handover; network release và Courier accept cùng atomic/reviewed recovery boundary | SEALED-only/missing source, held/returned/moved/stale/wrong Courier denied; competing assignments/partial scan không partial release/double holder; physical proof không từ fixture |
| Existing current-reader 8/8 + future source-joined SPM/TRH consumers — A-S2-01/02/A-S3-01/02 | Reuse approved Station transport boundary; future genuine SPM/TRH facts đúng Shipment/Parcel provenance và approved ordering, no duplicated timeline on replay; original route/price/obligation unchanged | Current Personal/Business admission before/after read theo reviewed owning adapter; foreign data/event/paging rejected; 403/404/503 remain errors. Approved ordering/cursor caps/key/admission revision decisions cần source-backed tests trước new reader activation; current fixture 8/8 không đủ chứng minh chúng |

Forbidden-event guardrails xuyên mọi AC: Customer/fixture không tạo SORTED,
MANIFESTED, IN_TRANSIT, AT_HUB, READY_FOR_DISPATCH, POD/DELIVERED hay PAID;
sort/Seal không movement; Hub registry không receiving; UNPAID không revenue;
ops custody visibility không mở rộng Customer admission. Không tạo inventory mirror,
second Parcel/Shipment engine, private SQL consumer hoặc fake zero khi source thiếu.

#### 5. Execution order và writer/reviewer proposal sau disposition

1. **Inventory-only review trước**: giữ functional split ACK, chốt exact read
   capability/admission/privacy/public port/path allowlist và independent L3
   review. Reuse accepted custody + approved Orders reader; B-S2-01/05/06 là
   increment đầu tiên có thể mở khi gate này đủ, không chờ cả S2/S3.
2. **Sort/Manifest**: approve SPM policy/rule/permissions/API/DB/ACL tối thiểu;
   canonical accepted set → valid sort → exact Draft/Seal; run SPM acceptance
   impacted gates rồi handoff S2 subset cho Nam. Không chờ S1 formal G7.
3. **Transport proof → Hub**: approve Spec013 transport assignment/independent
   proof/current-holder/discrepancy/partial-receive/transaction policy; real sealed
   set → sender handover → transport → actual Hub scan/receive. Run TRH gates;
   deliver genuine event/proof refs, không hợp thức hóa thiếu source bằng DTO.
4. **Customer reader**: contract preparation chạy song song ngay; new runtime
   adapter chỉ sau NER authority + genuine approved SPM/TRH source và delivered
   implementation hash. Nam source-joined read-back/tests+ACK đúng level;
   Triết DEH consumer độc lập theo gate riêng. Same revision mới xét slice G6/G7.

| Change-set boundary | Writer/reviewer **đề xuất**, không tự giao quyền |
|---|---|
| Dispatch Inventory/Sort/Manifest/Transfer/Hub source + owned UI/tests | Hoàng proposed sole writer; Nam chỉ independent review public Orders compatibility/Customer privacy; designated authorized security reviewer quyết capability/ACL/proof, chưa có tên được xác minh |
| Orders public facts / Customer owning reader+UI/tests | Nam proposed sole writer; Hoàng review genuine Network source/version/provenance; privileged admission/cursor/key changes vẫn cần designated independent L3 review |
| Courier consumer/acceptance | Triết proposed sole writer trong approved Courier boundary; Hoàng review Network release, Nam chỉ review affected Orders exposure |
| Shared Workflow/nav/generated client/migration registry/transaction composition | Affected Co-Owners phải chốt exact paths, **một writer + reviewer khác writer** mỗi change-set; chưa claim lock/migration number hoặc tự dùng logical ownership thay runtime allowlist |

Gộp các pending SPM Inventory/sort-manifest, TRH proof source, NER-D02…D05 và
DEH authority/dependency vào **một consolidated L3 packet hiện hữu**; giữ bounded
functional ACK riêng, ghi exact reviewer decision/source requirement còn thiếu.
Không tạo thêm approval thread/document hoặc gửi thay Co-Owner từ phần này.

#### 6. CI boundary

Read-only finding trước đó: PG workflow gọi tsc ba lần qua typecheck/build/
build:customer. Đây chỉ là optimization candidate chưa có causal performance
measurement; **không cần CI patch/rerun vì preparation S2/S3 này**. Giữ current
PASS evidence, test inventory, isolation, timeout/security/report gates; không
nhận classifier instrumentation là performance fix hoặc nguyên nhân old45min.

##### Existing accepted PG18 job: số đo step thực

Nguồn metadata có sẵn `accepted-pg18-step-times.json`, job `141974789610`
SUCCESS (1.444 tests theo accepted evidence), tổng job 33m29s; không tạo run mới.

| Stage | Thời gian UTC / duration | Kết luận có giới hạn |
|---|---|---|
| Setup trước Maven | Job start 15:49:54 → Maven start 15:52:56: **3m02s** | Gồm browser build/install **1m19s**, hai fixture UI regression **10s + 16s**, report guard **53s**, disposable PG prepare **8s**, checkout/tool setup phần còn lại |
| Clean Maven Wrapper verify + discovery/privacy/cleanup audits | 15:52:56 → 16:23:17: **30m21s**, khoảng **90,6%** tổng job | Đây là stage lớn nhất của run này. Metadata không tách wrapper/dependency download/compile/test/suite/migration/audit, nên chưa quy nguyên nhân cho phần nào bên trong |
| Artifact/post-job | Maven end 16:23:17 → job end 16:23:23: **6s** | Upload artifact step 2s; metadata cleanup step dưới độ phân giải giây, không suy chi phí bằng 0 |
| Failure classifier | **SKIPPED** | Không thực thi trên SUCCESS; không chứng minh instrumentation làm run nhanh hơn |

Số đo này giảm ưu tiên thay browser/setup pipeline để chữa old45min: toàn bộ
browser build+hai fixture steps là 1m45s; phần tiết kiệm tiềm năng từ 3×tsc chỉ
là một phần chưa đo của 1m19s. Không có suite-level causal evidence, benchmark
before/after hoặc lý do rerun/patch CI từ phần này. Post-merge automatic CI
trên D552 đang in progress tại handoff của root, không kế thừa SUCCESS của job cũ.
