# S1 product execution — Nam V1-A — 2026-11-30

Owner order: S1 Personal/Business Drop-off only; implement actual gaps and retain
valid prior evidence. **Overall PARTIAL**, not a full-product or Production signoff.

## Implemented correction and verification

On baseline `8db9c621aa5ad0cb4c5cadf796017a811804dd8d`, reproduced a genuine
Customer UX defect: following the address-book link from an edited Personal form
discarded unsaved fields with no confirmation. The new regression expected one
confirmation but observed zero. `ShippingDrafts.tsx` now intercepts same-window
link navigation while this Personal form has unsaved/uncertain state. Cancel keeps
the entered fields; confirm leaves without an implicit save. Keyboard navigation
from the surrounding Customer sidebar is covered. Clean forms retain normal
navigation; modified clicks, new tabs, downloads and same-page anchors are exempt.
The existing native reload/close warning remains.

This is a bounded link guard. Browser History Back/Forward and programmatic router
navigation are not covered. Complete navigation-loss prevention remains a V1-A UX
gap; changing a shared router/provider requires a separately scoped ownership and
compatibility check. No automatic persistence or browser storage of contacts was
introduced.

Changed implementation/test paths:

- `app/frontend/web/src/customer/ShippingDrafts.tsx`
- `app/frontend/web/ui-unit-tests/pilot-ui.spec.ts`
- `app/frontend/web/ui-unit-tests/shipment-entry-parity.spec.ts`
- `app/frontend/web/runtime-tests/customer-entry.spec.ts`

The existing Business UI fixture also failed: schema V1 omits current handling, so
the UI correctly reports an unavailable Carrier source instead of an empty
timeline. The fixture now supplies the already implemented
`ORGANIZATION_MANAGEMENT_2` with the exact waiting Parcel set and zero events.
Original assertions remain unchanged. An intermediate wrong-schema fixture and a
hidden-sidebar selector failure were corrected; the interrupted run is not PASS.

Source correction commit: `6b07a595859b1a8ab8525245ebdbdf3dce6e4e2c`.
Normal integration with actual PR55 merge produced
`ed887234f51f2fbe80a6cd96155854812f51c6a1`; Customer production source, Customer
browser source and backend production source are byte-identical to the tested
correction. The incoming PR55 delta is reviewed test/diagnostics code and docs.
No production API, schema, grants, financial policy, acceptance engine, workflow
settings or `operations-entry.spec.ts` changes.

## Actual tests and Personal PDF

| Command / evidence | Result |
|---|---|
| `npm.cmd run test:customer-ui -- pilot-ui.spec.ts shipment-entry-parity.spec.ts` | 35/35 PASS |
| `npm.cmd run test:customer-ui -- shipping-tools-ui.spec.ts management-ui.spec.ts` | 32/32 PASS |
| `npm.cmd run lint` | PASS |
| `npm.cmd run typecheck` | PASS |
| `npm.cmd run build:customer` (executed by each UI server) | PASS; existing chunk-size warning |
| `npm.cmd run build` in `packages/api-client` | PASS |
| `python .demo/t1-nam-20261129/s1-real-e2e/run-personal-ux.py` | Maven 0; JUnit 1/1; real browser 19/19 PASS |
| `python .demo/t1-nam-20261129/s1-product/collect-personal-proof.py` | Five PDFs rendered/decoded, exact two PG18 Parcels, all before first scan |

Real selected test:
`IdentityGrantApplicationTests#customerEntryBrowserUsesActualHttpsPostgresAndSmtp`.
Its existing Maven invocation is offline, profile `testcontainers-postgres`, using
the owned test runtime and local Maven cache; it does not rerun the full suite.
All **420 original Customer runtime `expect` calls**, assertions, timeout
expressions and retries=0 are preserved. The only Customer runtime edit confirms
one existing intentional navigation away from an edited form.

Run `425ae11d-e6d3-4cfd-bb8c-03d0ac252521`, source/Frontend/harness `6b07a595`,
Backend source `8db9c621` (unchanged production tree), actual HTTPS/Chromium,
PostgreSQL18, real SMTP, real UI mutations and persisted read-back. Existing fault
tests discard an actual committed response and recover through its receipt; they
do not fulfil a fabricated success. The entire existing Customer scenario passes,
including Java PDFBox render/ZXing verification after the browser completes.

Personal Shipment `a912ca78-c3f2-4715-828f-439c83aae4fa`, Parcel IDs
`f4016b6e-6449-4974-a8ef-132f5350a5e4` and
`c432df56-db78-469c-8ea1-b43582bc0c40`. Five independent UI PDF reads each return
200/application-pdf/no-store/attachment, save an actual two-page PDF, and decode
exactly these two distinct Code128 IDs. File timestamps precede the first actual
scan. PDF dimensions, Shipment code, LOCAL/TEST and UNPAID marks are verified.
This closes the **Personal own-journey PDF/barcode gap** without borrowing Business
PDF evidence.

Read-only observer confirms before/after state for that exact Personal Shipment:
no early custody/event; actual distinct Staff actor at matching SIM-DROP-A1;
two scans/two custody facts, one acceptance, receipt, audit and tracking event,
two Parcel events; all acceptance/request/target references agree. Booking and
price snapshots, quote, two Parcels, owner and UNPAID obligation remain unchanged.
Actual Customer reload/timeline reads AT_STATION. Owned lifecycle ends STOPPED.
The observer's aggregate accepted slot is null because two other Business
shipments in this broad Customer fixture remain unaccepted; exact Personal
acceptance is verified from the last snapshot, not inferred from aggregate status.

[Sanitized Personal manifest](evidence/nam-s1-personal-pdf-ux-20261130.json) includes
UUIDs/enums/counts/hashes, migration/build fingerprints and private screenshot
hashes. [Verification manifest](evidence/nam-s1-product-verification-20261130.json)
records assertion preservation and test results. Credentials, contact data, raw
HTTP, PDFs and screenshots are not uploaded.

## Existing evidence, handoff and integration

Business real E2E remains **PASS in its established scope**, run
`6fcb43f3-9689-4b1f-87e4-30d6ae4d322e`, runtime `8db9c621`, harness `7f8a302`.
No Business production, backend runtime, contract, migration or permission delta
invalidates it. Reuse its independent Admin approval, explicit shipping setup,
Business Quote/Booking, own PDF decode and dedicated OPS acceptance/read-back.
Its positive facility context is permitted null; do not claim a new positive
non-null-facility journey. Existing compatible scope/race/replay/rollback evidence
is retained; this execution does not claim a fresh full security-suite run.

Personal's new run uses the existing approved **legacy Staff station UI**, not the
dedicated OPS journey being proposed. Its protocol evidence is actual browser
assertions plus correlated DB/files; it does not supply the requested complete
dedicated-OPS per-request transcript. Therefore `S1_PERSONAL_REAL_E2E` remains
**PARTIAL**, even though own PDF/barcode and this real regression now PASS.

One existing request to Hoang was updated, not duplicated:
[PR59 comment 7271762115](https://github.com/phamquoainam/logistics-capstone-project/pull/59#issuecomment-7271762115).
It requests exact source/test/contract/actor/Parcel-set and acceptance/custody/
receipt/audit/tracking/run evidence, or bounded Nam-writer/Hoang-reviewer agreement.
No new Hoang ACK was observed at the closing read. No protected Operations edit,
invented ACK or new Triet S1 assignment.

PR55 exact `e5abf20c822e347ed858ab17e9c3bfa05809b764`: Architecture, H2,
[PG18](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46379530923/job/141715019631)
and Compose **SUCCESS**. Hoang's formal independent APPROVED review 6108340408 is
retained; all four reviewed source files are byte-identical to reviewed `b6c9d08`.
Fresh-baseline checks and targeted gates satisfy the review's sync conditions;
no unresolved review threads, no stale-review dismissal requirement. Normal merge
with exact-head match completed 2026-11-30T09:00:08Z, no admin/force/bypass.
Actual integrated develop: **`746a5196886082c528448db4f58a02716e6e8f88`**,
tree identical to exact tested PR55 head. Root develop fast-forwarded cleanly.
Postmerge checks require their own observed result; no global regression-resolved
claim follows from local PASS or diagnostic PR success. PR54/59 remain merged;
unapproved PR60 runtime is not part of S1.

## Acceptance disposition

| Area | Frontend UX/UI | Backend | PG18 | E2E | Status |
|---|---|---|---|---|---|
| Personal | Actual link-loss correction; selected desktop/mobile checks PASS | Existing Quote/Booking/labels/receipts PASS | Exact own before/after facts | Existing real journey 19/19; five own PDFs PASS | PARTIAL: dedicated OPS agreement/trace; remaining navigation gap |
| Business | Scoped existing UI and new regression PASS | Existing runtime reused | Existing exact same-browser proof | `6fcb43f3` reused PASS | Scoped Business real E2E PASS; whole UX not certified |
| Admin Approval | Existing independent Admin UI evidence retained | No applicant self-approval | Existing activation/configuration proof retained | Business run PASS | Scoped reuse PASS |
| Station Operations | Actual existing UI tested; dedicated OPS Personal not rerun/edited | Owning V1-B engine unchanged | Actual acceptance/custody/event refs | Business dedicated OPS PASS; Personal legacy regression PASS | PARTIAL: Hoang dedicated Personal agreement |
| Tracking | Actual Customer reload and Business prior read-back | Canonical existing readers only | Exact acceptance-derived events | Both existing proofs retained | Scoped checks PASS; whole-S1 decision PARTIAL |

G0: bounded V1-A correction authorized; protected Ops gate pending.
G1/G3: 67 UI units + lint/typecheck/build PASS locally; final PR CI/review pending.
G2/G4: real selected HTTPS/PG18/SMTP/browser and own PDF PASS; no migration changes.
G5: prior genuine A2B/B2A ACKs remain valid; new Ops source agreement pending.
G6: Business scoped PASS; stricter Personal target PARTIAL.
G7: **PARTIAL**, scoped amendment not effective; no waiver or sign-on-behalf.

Final: `S1_PERSONAL_REAL_E2E=PARTIAL`, `S1_BUSINESS_REAL_E2E=PASS_SCOPED`,
`S1_FRONTEND_UX=PARTIAL`, `S1_BACKEND=PASS_EXISTING_SCOPED`,
`S1_DATABASE=PASS_SCOPED_OWNED_PG18`, `S1_REAL_FULL_STACK_E2E=PARTIAL`,
`S1_FORMAL_G7=PARTIAL`.

Next: publish this product correction through its own PR and required exact-head
CI/review; Hoang supplies or approves dedicated Personal Operations evidence.
No S2–S8 execution, repeated full suite or extra docs-only PR is needed here.
