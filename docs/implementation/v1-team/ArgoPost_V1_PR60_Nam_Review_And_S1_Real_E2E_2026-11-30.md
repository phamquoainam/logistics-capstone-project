# Nam — PR60 consumer review and S1 real-E2E continuation

## PR60 exact review and actual decisions

Reviewed HEAD `e24d163d55707c4fbc10b89c224c6b3fcc38af6b`, base/integrated
`8db9c621aa5ad0cb4c5cadf796017a811804dd8d`. Hoàng's four issue comments were
read in full; no inline review or formal approval existed at the initial check.
Three Markdown proposals only, not a production implementation.

Nam submitted [formal COMMENT review6108611530](https://github.com/phamquoainam/logistics-capstone-project/pull/60#pullrequestreview-6108611530),
read back and verified as `phamquoainam`, on exact e24d163.

| Item | Actual decision / remaining gate |
|---|---|
| A-S2-01 | Hoàng receipt7271624728 accepts existing booked-Station Orders input in its original actor/site/purpose scope. No new Orders lock/engine. |
| A-NET-EVENT-READ-01 | NER-V1 answers the missing reader at proposal level; not APPROVED/IMPLEMENTED. |
| NER-D01 | Nam APPROVES bounded reuse of genuine Personal owner admission and Business same-Org `shipment.draft.read` at the immutable facility; null facility requires Org-wide authority. Only this A-owned policy decision is approved. |
| NER-D02 | Exact issuer-owned instance/source/transaction/callback/current-authority enforcement and independent security decision still required. No constructed/no-op/escaped permit. |
| NER-D03 | Minimal owner-safe envelope/projection/privacy requirements accepted in principle; exact causal merge/page/cursor policy pending findings below. |
| NER-D04 | Approved SPM/TRH source, sealed set, actual transport actor/assignment/proof and receiver source missing. No private SQL or fake physical facts. |
| NER-D05 | Writer/reviewer per Orders/Dispatch/Workflow/client path UNASSIGNED; no source lock claimed by Nam's review. |

Three concrete findings were delivered:

- **NER-C01:** define deterministic causal source-page merge/tie-break and cursor
  continuation, including skewed timestamps and predecessor on another page;
  stable no-skip/no-duplicate projection must not invent global timestamp causality.
- **NER-C02:** cursor scope must be stable across fresh request/transaction permits,
  excluding requestId/object identity while revalidating grants/revocation. Specify
  bounded protected encoding/key/expiry and authorization of previousMovementRefs;
  mixed-manifest counts/version/ref privacy is not assumed safe automatically.
- **NER-C03:** `requireActiveFacility` is not already performed by current S1
  `businessSelf`, which checks current scope permission. Decide that additional
  historical event-read restriction explicitly; do not mislabel it as unchanged
  permission reuse. Existing S1 behavior remains intact.

TRH/SPM physical policy, transport identity/proof, permission/DDL/ACL and source
assignments are not approved by this Customer review. S1 release-level G7 does
not hold otherwise approved S2/S3 work; their actual G0 contract/source/security
gaps still block runtime. No S1 work is assigned to Triết.

## PR60 CI — distinguish attempts

Initial e24d163 PG18 attempt1 failed Maven bootstrap WRAPPER_VERSION /
DOWNLOAD_FAILED before discovery, as Hoàng reported. Nam inspected the actual
attempt2 sanitized artifact `backend-postgres-2` id15356539348 and classifier:

- Run46372883772, job141695783393, exact e24d163: **1449 discovered /1444 executed /
  1443 PASS /1 FAIL /0 ERROR /5 allowed skips**.
- Failing test `biaRealHttpsCustomerApplicationToBusinessStation`.
- `SAFE_FAILURE_KINDS`: **BIA_STAGE_REVIEW**.
- `SAFE_BROWSER_FAILURES`: **CORE / ACTION_TIMEOUT / line:null**.
- Raw assertion details are sanitized from tests.xml. This attempt is an actual
  browser/test failure after discovery, not a bootstrap-only failure. Its root
  cause remains UNPROVEN; no flaky/product-fault conclusion or retry was made.

Architecture/H2/Compose succeeded on this head. Required PG18 FAIL blocks PR60
merge; documentation CI success would still not approve runtime contracts.
The [actual follow-up7272514682](https://github.com/phamquoainam/logistics-capstone-project/pull/60#issuecomment-7272514682)
delivered the distinction and concrete review findings to Hoàng.

## Real S1 acceptance — new evidence target, actual failures preserved

New Owner order requires each audience's **same browser journey** to correlate
UI→HTTPS→PG18→UI using its own Shipment/Parcel/operation/event refs, including
PDF before intake. Prior component/HTTP/browser aggregate PASS is retained but
does not supply this stricter trace automatically. Formal G7 remains a separate
S1_PARTIAL_G7 with inactive scoped amendment; no third-owner S1 assignment.

Runtime source is exact8db9c62. Node24.13.0/npm11.6.2, Java21.0.10, Edge and
local Docker/approved owned PG18 are available. Frontend and Backend builds
PASS in isolated `.demo/nam-s1-real-e2e` worktree. Each run metadata pins source,
frontend tree digest, backend JAR/classes digests, test-harness commit, execution
UUID and UTC start/end. Runtime/production/contracts/migrations are unchanged.

The finite external observer validates the exact lifecycle execution/run/session
labels and PostgreSQL container identity, uses **BEGIN READ ONLY**, exports only
UUID/enum/count/time/hash facts and observes canonical data produced by UI commands.
It never INSERTs/UPDATEs custody/acceptance/events. Private credentials, tokens,
contacts, raw response bodies and private screenshots are not published.

| Run / harness | Actual result | Scope/limit |
|---|---|---|
| e4fb8940-140a-4430-8a6f-f5f64379cdf3 / f99cb60 | Selected Personal PASS, Business FAIL; Maven1, 1/2 | Personal observer captured its actual booked-before-acceptance and accepted DB; same-browser PDF/protocol trace not yet complete. Business REVIEW waitForResponse15s at admin-core.spec.ts93; no Business Shipment. |
| 08d7cb42-28a7-4ae0-ac6f-0f904be86ff2 / 3c4baf8 | Business FAIL; Maven1, 0/1 | New diagnostics persisted before checkpoint: POST review-assignment expected200/actual503 at line84; application SUBMITTED/version7. No custody/Shipment fabricated. |

No assertion, timeout or retry was changed to hide either failure. The new helper
privacy checks PASS; original65 browser assertion calls preserved before approved
PR55 integration, with four additive checks. Test-only lint and product typecheck
PASS. A standalone test-source tsc command was unavailable because current repo
does not install `@types/node`; no dependency was added to mask that limitation.

### Domain/source gate

Nam sent exact bounded writer/reviewer/lock
[request7271762115](https://github.com/phamquoainam/logistics-capstone-project/pull/59#issuecomment-7271762115)
for Operations browser instrumentation. No affected-owner ACK was recorded in the
checked channel; `operations-entry.spec.ts` remains unchanged. No broad authority
is inferred from PR60 proposals or PR55 approval. Personal real-E2E remains
PARTIAL_EVIDENCE until its actual pre-intake PDF/protocol/DB/UI trace is complete.

## Approved PR55 continuation directly relevant to current S1 fixture

Hoàng [independently APPROVED6108340408](https://github.com/phamquoainam/logistics-capstone-project/pull/55#pullrequestreview-6108340408)
on exact b6c9d086a71847d5e39e44051a3619e415f15c8c. Nam performed a normal
non-force merge of actual8db9c62 into writer-owned PR55:
**e5abf20c822e347ed858ab17e9c3bfa05809b764**. Two traceability conflicts retained
both histories; four reviewed source files remain byte-identical to b6. No new
production/security/CI policy delta; no self-review or Solo exception.

Fresh run5280e076d2be4721aee067d42e2f41eb: **BIA + Admin Core 2/2 PASS**, Maven0,
no skips/errors, source unchanged. Both mandatory real CUSTOMER_DELIVERY probes
show heldRead=false/releasedRead=true with actual workers; both approval200 and
cleanupCLOSED, exact owned lifecycle STOPPED. Privacy/classifier14/14 PASS.
Frontend artifact is from the unchanged runtime8db9c62 source.

PR55 e5abf20 was pushed normally with
[actual receipt7272595624](https://github.com/phamquoainam/logistics-capstone-project/pull/55#issuecomment-7272595624).
New required checks are running: Backend46379530923 and Compose46379531042.
No old-head CI or targeted PASS substitutes for exact e5 required CI; no merge.
This does not prove the historical PR60 failure or45m postmerge timeout cause.

Nam's separate local same-browser harness1fcc641 combines the reviewed test-only
scheduler with trace collection; two import/observer conflicts preserved both
sides. No Operations-owned or production source edit. Its new Business run is
recorded below when complete; this local harness is not represented as integrated
develop or reviewed PR55 HEAD. Required review/CI remain separate from local proof.

### Observer correction — actual fixture identity, not product behavior

Runs15d99923-c08d-4f9c-8677-3b3f0fc4e67b and
db00b422-8197-4756-b384-cb4ee4db0f69 reached real Business Quote201 after successful
approval, then failed `S1_READ_ONLY_DB_CORRELATION_NOT_CAPTURED_QUOTE_READY`.
This is an instrumentation failure, not evidence that Quote did not persist.
Enhanced last-read/timing diagnostics showed observer cycles below0.5s with the
parent DB empty while the browser was querying a real child database.

Exact source explains the mismatch: `AdminDashboardPostgresCases` constructs
`AdminOnboardingPostgresFixture`, which owns a separate `IsolatedAdminTestDatabase`
named `argopost_admin_uat_*` inside the same container and canonical parent owner.
The observer originally selected only `task_c_*`. Its new read-only discovery
requires the exact owned lifecycle/container labels and canonical child owner
bound to an existing `task_c_*` parent; it does not enumerate arbitrary databases
or relax application/DB ACLs. Pure observer checkpoint/duplicate-ACK unit check
PASS. Browser/product assertions,10s observer checkpoint bound and security
remain unchanged. All failed runs are retained, not relabelled PASS.

Rune739e8fb-aa52-46ed-be46-7f0d8f7fe8af then captured QUOTE_READY,
BOOKED_WAITING and ACCEPTED against the actual same owned Business child DB.
The next helper check failed because it expected `/handling`, while the real
Business detail consumes canonical management-list handling projection. Captured
HTTP200 data contains this exact Shipment, AT_STATION, both Parcel IDs and its
persisted tracking event; the original UI assertion had passed before the helper
failed. The collector was corrected to match that actual projection and exact
Shipment, not to weaken state/event validation or issue a substitute write.
This failed test remains an instrumentation failure, not a complete E2E PASS.

## Business same-browser result — independently verified PASS

**S1_BUSINESS_REAL_E2E: PASS**, isolated LOCAL/TEST runtime8db9c62, actual run
**6fcb43f3-9689-4b1f-87e4-30d6ae4d322e**, test harness
**7f8a302647392103aaa201f183e83168da12ab65**. JUnit/browser1/1 PASS, Maven0,
no skips/errors; frontend/backend artifact hashes unchanged. Same owned
`argopost_admin_uat_*` browser DB,48 migrations throughV49, with verified parent/
run/session/container ownership and completed exact cleanup.

[Full sanitized same-browser manifest](evidence/nam-business-same-browser-20261130.json)
contains this browser's actual HTTP methods/status/operation keys, exact Shipment/
Parcel IDs, source/build/test SHA and digests, DB request/acceptance/custody/
receipt/audit/tracking refs, and four correlated checkpoints:

1. QUOTE_READY: real UI Quote201, canonical exact quote,900s TTL, unconsumed,
   no Shipment for that Quote yet.
2. BOOKED_WAITING: real UI Booking201, one exact Shipment/two distinct Parcel IDs,
   BUSINESS Org ownership/accountId null, immutable facility (permitted null),
   no acceptance/custody/tracking and UNPAID.
3. ACCEPTED: dedicated authorized OPS UI scans both Parcels and sends one real
   Accept command. Its idempotency key matches persisted ACCEPT receipt; receipt
   target/audit request/custody rows/source tracking all bind the same acceptance.
   Exactly two custody rows, one Shipment event/two Parcel events scoped to that
   operation; same Station/actor/time, no duplicate physical acceptance.
4. UI_READBACK: actual Business navigation/reload reads management-list handling
   projection with this Shipment AT_STATION and the exact same tracking event ID.
   Browser assertion and DB observation agree; original Booking state/snapshot,
   quote/fee/time/Org/facility hashes remain unchanged and UNPAID.

The PDF saved by **this same browser before scans** was independently opened with
PDFBox: two pages, UNPAID/Local-Test policy markings; ZXing decoded two distinct
CODE_128 values exactly matching this journey's persisted Parcel IDs. No barcode
from another test is substituted. Real public OPS receipt GET200 returns the
same committed acceptance target. No SQL writes create business outcomes.
Original mandatory worker-held/released probes PASS; all65 reviewed browser
assertions are retained with four additive correlation checks.

| Journey | Real UI | HTTPS | PG18 persisted | UI read-back | Negative proofs | Current result |
|---|---|---|---|---|---|---|
| Personal Drop-off | Existing selected actual browser PASS | Actual TLS backend | Same owned DB proof captured | Original actual UI assertion PASS | Existing compatible tests reused | BLOCKED_EVIDENCE: own pre-intake PDF/protocol trace incomplete; Operations source agreement pending |
| Business Drop-off | New real independent Applicant/Admin/OPS journey PASS | Actual requests/status/key refs | Own four correlated checkpoints PASS | Own actual event ID/AT_STATION PASS | Existing compatible owner/tenant/replay/race/rollback tests + actual worker probes reused | PASS, scoped real full-stack journey |

| Operational requirement | Business actual result |
|---|---|
| Booking + two Parcels | PASS; exact Shipment/set/Org ownership and pre-Accept WAITING |
| PDF/barcodes | PASS; own saved PDF/PDFBox/ZXing exact Parcel mapping |
| Station scan / exact-set Accept | PASS; dedicated OPS UI and one committed command |
| Atomic custody/receipt/audit/events | PASS; exact acceptance/request/key refs, not global DB totals |
| Current custody and UNPAID | PASS; Station/actor bindings, two rows; no PAID/transport inference |
| Persisted AT_STATION read-back | PASS; actual management response/event ID and UI checkpoint |
| Negative ownership/replay/race/rollback | Existing compatible actual PG18 tests retained; no new fake negative success |
| Frontend validation/responsive | Original browser assertions retained; desktop/mobile width/screenshots executed; no independent visual inspection claimed |

Published test harness is a **review candidate branch**, not integrated source
or exact-HEAD required CI acceptance: `test/nam-s1-real-e2e` at7f8a302. It contains
reviewed PR55 fixture plus Nam trace helper; protected Operations file and all
production/permission/schema source are unchanged. No new PR or merge was made.
The record separates local integration proof from required CI on PR55/PR60.

**Overall S1_TECHNICAL_DECISION remains PARTIAL**: Personal still lacks its
own complete same-browser PDF/protocol trace and affected-owner source approval.
**S1_FORMAL_DECISION remains PARTIAL_G7.** No Triết S1 assignment, no effective
G7 amendment, no whole-S1 REAL_FULL_STACK_E2E_PASS or FULL_STACK_ACCEPTED claim.
[Preserved failures/consumer decisions/Personal partial proof](evidence/nam-pr60-review-s1-real-e2e-20261130.json)
retain all earlier failures, exact reviewed revisions and limitations.

## Next

Resolve the concrete NER proposal findings/security/source decisions with Hoàng.
Business same-browser trace/PDF validation is complete as above. Personal needs the pending bounded
Operations source agreement or equivalent owner-produced same-browser evidence.
Do not rerun full suites, fabricate event IDs/ACKs, or declare
S1_REAL_FULL_STACK_E2E_PASS / S1_FULL_STACK_ACCEPTED from incomplete traces.
