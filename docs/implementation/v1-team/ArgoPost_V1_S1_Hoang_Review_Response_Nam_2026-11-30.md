# S1 Hoang response and independent Nam consumer verification — 2026-11-30

Role Nam V1-A. S1 only; all existing Personal/Business features retained.
Actual integrated develop remains `746a5196886082c528448db4f58a02716e6e8f88`.
This packet records actual new review/consumer work; **whole-product completion,
PR61/62 integration and formal G7 are PARTIAL**.

## New actual responses and Nam handback

- Hoang PR59 source agreement
  [7273372371](https://github.com/phamquoainam/logistics-capstone-project/pull/59#issuecomment-7273372371),
  followed by genuine dedicated Personal producer packet
  [7273709216](https://github.com/phamquoainam/logistics-capstone-project/pull/59#issuecomment-7273709216).
- Current producer supplement
  [7273968656](https://github.com/phamquoainam/logistics-capstone-project/pull/61#issuecomment-7273968656):
  exact current PR61 `a8af91ca57d4f401da4b3a6da6a08efd4bf02312`, synced develop746a519;
  correlated Personal runtime `26be7885503cf1a1cbea24042a6f4e37084437a0` and original
  published `7622c1f7c54d695a9dce6a5e58b4fd698244ba33`. Later tests/docs and upstream
  PR55 changed, but relevant production/UI, shared NWS host and Operations browser
  files remain byte-identical to the original Personal trace. Hoang also published
  a separate positive Business regression `00d8ea3fdedc44eca5cf2fd54a7ca541`.
- PR62 initially and at closing has **no Hoang issue comment/formal review/inline
  comment**. Review threads were empty. Do not interpret that as APPROVED.
- PR60 reply
  [7273889358](https://github.com/phamquoainam/logistics-capstone-project/pull/60#issuecomment-7273889358)
  is a revised NER proposal `912906ef0aa8faf0d20aeb79d10d40092b6cd273`. Its future
  cursor/issuer/security decisions are separate from S1; no NER runtime was added.

Hoang requested accessible exact Nam harness sources. Nam published the previously
local source bytes on the existing test branch, immutable
`e958600c6b96a3341f70797c07f7ee046a8a9b3b`, with an eight-file SHA256 index matching
the actual Git blobs. See [packet README](evidence/nam-s1-review-harness/README.md)
and [source index](evidence/nam-s1-review-harness/source-index.json). Historical
Business/Personal browser source commits, commands, read-only ownership checks,
SQL and PDF verification are explicit. No private screenshots, PDFs, PII, tokens
or raw logs were sent. Publication does not retroactively approve unseen source;
the separately unrecorded historical Personal controller self-hash is disclosed.

Nam's single substantive PR62 reply
[7274060066](https://github.com/phamquoainam/logistics-capstone-project/pull/62#issuecomment-7274060066)
provides that requested packet, retained PR62 evidence and the bounded router
decision request. Existing requests are updated instead of repeated.

## Independent genuine dedicated Personal E2E

Nam independently ran the unmodified Hoang producer source `7622c1f7` using its
actual `IdentityGrantApplicationTests#nwsRealHttpsBrowserAndPostgres` →
`S003CustomerBrowserRuntime.runOperations` → `operations-entry.spec.ts`.
No shared Java, Operations test or Station production source was edited by Nam.

Run **`3ac8bcff-7dc6-4e16-91d8-ccee596c6a5a`**, Maven0, **JUnit1/1 + browser1/1 PASS**,
observer exit0, unchanged source, owned lifecycle STOPPED. Genuine Customer
Quote/Booking two Parcels → UI PDF download → dedicated OPS activation/login →
two keyboard scans → exact-set MATCHED/Accept → committed receipt/OPS reload →
Customer tracking reload. Hoang's checked-in observer independently SELECTs the
matching before/after facts in that exact labelled disposable PG18, no mutation.

Own Shipment `904ce70b-ab48-44b6-bffb-8936b30eb122`. Exact browser/PG18 actor/site,
two Parcels/scans/custody, acceptance/receipt/audit/tracking refs match. No early
custody/event; distinct OPS actor; immutable owner/obligation/amount and UNPAID;
Booking carrier fact NOT_ACCEPTED retained while current handling is AT_STATION.
Own PDF independently compiled/read/rendered/decoded using the published Hoang
verifier: two100×150mm pages, both exact canonical Code128 values, Shipment code,
UNPAID/LOCAL-TEST marks; SHA256
`e8b164e5b3a83f5ad9785bea6616bb35208628fe1a91ee111aa33954792a545c`.
Actual 390px Operations screenshot was inspected locally; public packet has only
artifact hashes. No exhaustive accessibility/fault-matrix PASS is inferred.

[Sanitized independent trace/PG18/PDF manifest](evidence/nam-s1-personal-ops-consumer-20261130.json)
contains this new run's own IDs, not Hoang's run or earlier HTTP-security IDs.
[Review verification](evidence/nam-s1-hoang-response-verification-20261130.json)
records the exact source compatibility and outstanding negative findings.
Controller/verifier sources are archived beside the existing Nam packet.

This closes the absence of genuine dedicated Personal source/trace evidence.
**Option A applies: Hoang remains V1-B writer.** Existing producer source agreement
is RECEIVED/VERIFIED; it is not a grant for Nam to change Operations or shared
Identity/S003 source. Positive scenario evidence and whole-product acceptance
are separate: the blocking negative below still needs correction/review.

## PR61-F01 — actual negative regression / REQUEST_CHANGES

Nam's independent existing Station/Business-reader UI regressions: **9/9 PASS**.
Additional current-receipt-denial regression: **FAIL**, actual receipt response
asserted403, expected `.so-intake` count0 but observed1. Existing `resolve()` catch
does not call `clearDenied(e)`, retaining prior private contact/Parcel/label UI.
This is UI invalidation/privacy behavior, not a proven Backend authorization bypass.
The current a8af91c component bytes are unchanged, so the finding remains open.

Formal independent review
[6109531335 — REQUEST_CHANGES](https://github.com/phamquoainam/logistics-capstone-project/pull/61#pullrequestreview-6109531335)
and [exact minimal reproduction](evidence/nam-s1-review-harness/PR61-F01-receipt-denial.md)
were delivered to Hoang. Expected bounded correction uses current denial
invalidation for 401/403/404 recovery failures while retaining uncertain command/
key and blocking another physical command. No expected denial, timeout, assertion,
grant or engine-policy weakening. Hoang owns the fix; Nam has not self-approved it.
Initial isolated review-config/selector setup failures were corrected; only the
subsequent exact403/detail-count failure is defect evidence.

## Personal History UX — reproduced, authority gate

Two new isolated Customer regressions at PR62 exact `e3bcb135` reproduce both
History Back and Forward leaving a dirty Personal form: expected one confirmation,
actual zero. The existing link guard cannot intercept router POP/programmatic
transitions. These are RED reproductions, not PASS evidence or retries.

The supported blocker requires a data-router provider. Shared `src/main.tsx` also
owns InternalApp/Operations entry branching, and CustomerApp includes legacy
Station routing. [Member01 L2](ArgoPost_V1_Member_01_Owner_Customer_Commercial.md)
requires affected owners to agree one writer and a different reviewer before
shared changes. Current task does not waive that rule.

[CR-S1-PERSONAL-HISTORY-20261130](evidence/nam-s1-review-harness/PROPOSED-personal-history-router.md)
specifies Nam writer/Hoang reviewer, exact file allowlist, CustomerApp-only provider
delta, Personal blocker/known-success navigation release and regressions. All
route maps/screens/features and the InternalApp/demo provider branches stay.
Nam agrees; **Hoang ACK/source-lock agreement was not observed**. No shared router
patch or history monkey-patch was applied. This is a real authority blocker,
not an activated policy or refusal to implement authorized V1-A code.

## CI, existing evidence and disposition

PR62 exact `e3bcb1350901e4773fdac843adba05b4a6adce29` remains OPEN/BLOCKED,
Architecture/H2/Compose SUCCESS, PG18 IN_PROGRESS; independent review absent.
PR61 current `a8af91ca57d4f401da4b3a6da6a08efd4bf02312` remains OPEN/BLOCKED,
Architecture/H2/Compose SUCCESS, PG18 IN_PROGRESS and Nam REQUEST_CHANGES.
Neither is merged. No old-head check substitution, protection change, admin merge,
force push, duplicate full-suite rerun or continuous CI polling.

Existing PR62 source correction `6b07a595`, 67/67 UI units, lint/typecheck/build,
legacy Customer browser19/19 and five Personal PDFs remain valid for unchanged
source. All420 Customer runtime assertions/timeouts/retries and all existing
Personal/Business menus/routes/features are preserved. Business real run6fcb43f3
is retained for its tested baseline; changed Station UI is separately covered by
Hoang's new Business regression, not relabeled as Nam's same run. New integrated
revision acceptance still depends on the actual reviewed/CI-passing integration.

| Required field | Actual status |
|---|---|
| PR62_REVIEW | WAITING_HOANG, no formal review observed |
| PR62_CI | 3 SUCCESS; exact-head PG18 IN_PROGRESS |
| PR62_MERGE | OPEN / NOT_MERGED |
| HOANG_NEW_COMMENTS | Source/trace supplied PR59; current PR61 supplement; NER proposal reply |
| HOANG_REQUESTS_FULFILLED | Exact accessible Nam source/path/commands/hash packet; independent producer verification; concrete privacy finding |
| PERSONAL_OPS_SOURCE_AGREEMENT | RECEIVED/VERIFIED, Option A Hoang writer; no new Nam protected-source grant |
| PERSONAL_DEDICATED_OPS_E2E | Positive scenario PASS at source762, compatible relevant source at a8 |
| PERSONAL_FORM_HISTORY_UX | Back/Forward RED reproduced; BLOCKED_L2_HOANG_ACK |
| PERSONAL_REAL_E2E | Scenario PASS; final product/integration PARTIAL due PR61-F01/review/CI |
| BUSINESS_REAL_E2E | Existing6fcb43f3 retained + separate current producer Business regression; final integration pending |
| S1_FRONTEND | PARTIAL, privacy recovery and history guard unresolved |
| S1_BACKEND | Existing scoped canonical Backend unchanged; positive consumer execution PASS |
| S1_POSTGRESQL18 | Actual same-run persistence/bindings PASS; full hosted CI still pending |
| S1_REAL_FULL_STACK_E2E | PARTIAL_FINAL_ACCEPTANCE |
| S1_FORMAL_G7 | PARTIAL, no effective scoped amendment/waiver |

G0: existing producer authority verified; new shared router authority pending.
G1/G3: scoped regressions PASS with actual new negative FAILs; review/CI pending.
G2/G4: genuine dedicated OPS/Customer HTTPS/PG18/PDF PASS at declared source.
G5: genuine existing A2B/B2A preserved, new positive source/trace independently
verified; whole producer change-set REQUEST_CHANGES rather than fabricated ACK.
G6: both audience positive evidence retained; whole-current-product gate PARTIAL.
G7: PARTIAL under effective governance; no Triet S1 work or signature requested.

Next executable steps require actual external state: Hoang fixes PR61-F01 and
returns review/source-lock decision for the bounded router change; then Nam
implements that approved scope, verifies changed-source integration and observes
required exact-head checks. No S2–S8 implementation or extra docs-only PR.
