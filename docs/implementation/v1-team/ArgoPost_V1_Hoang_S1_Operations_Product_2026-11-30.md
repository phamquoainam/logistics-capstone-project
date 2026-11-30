# Hoàng V1-B — S1 Station Operations product verification

30/11/2026 · Asia/Ho_Chi_Minh · SOURCE/TEST LOCAL/TEST simulation only.
Personal tested source **26be7885503cf1a1cbea24042a6f4e37084437a0**, base integrated8db9c62.
Subsequent integrated candidate/Business tested source
**b8b1f2c890d43d01efa4f488dedc00378b0d9a7d**, base746a519 after Nam merged PR55.
Current request is S1 Operations product completion; Spec012/013/NER do not gate it.

## Actual Personal agreement and correlated execution

[Source agreement SENT7273372371](https://github.com/phamquoainam/logistics-capstone-project/pull/59#issuecomment-7273372371)
confirms the existing dedicated Operations test source and approved contracts.
Fresh follow-up run **3e38399d54134b38bc35c9df1c354e30**, exact26be788, **1/1 PASS**,
Maven0, no error/failure/skip, source unchanged. Selector
`IdentityGrantApplicationTests#nwsRealHttpsBrowserAndPostgres` invokes existing
`S003CustomerBrowserRuntime.runOperations` and the enhanced V1-B
`runtime-tests/operations-entry.spec.ts`. Shared Identity/S003 source is unchanged.

The [sanitized manifest](evidence/hoang-s1-personal-operations-20261130.json)
contains **this browser journey's own** protocol, PDF hash/verification, actor,
site, Shipment/two Parcels, scans, acceptance, custody, receipt, audit and tracking
references plus independent read-only PG18 snapshots before/after acceptance.
These are not reused HTTP-security scenario IDs. The observer verifies exact
owned run/session labels and pinned PG18 image and performs no fixture/DB writes.
The browser asserts its IDs against both snapshots while that same DB exists.

- Shipment `2be6a2d6-b36a-4d55-8f0c-b4239eb4e8d2`.
- Parcels `fcd69a44-2821-4be1-86bf-d6d169c37ad4`, `0bec41c5-a298-4562-ada7-7b28aa069b92`.
- Genuine OPS actor `3087e597-0322-484e-9646-d917ec414e1e`, site
  `0f620750-e977-4501-b7cf-cde35fc54d36` / SIM-DROP-A1, SITE_READ + STATION_INTAKE.
- Acceptance `28fe3055-38db-4148-95ab-3e9ffa81cfc5`, tracking
  `24d09723-4af7-4bc2-bbed-6abd0a9c8ceb`; receipt/audit/scan keys in manifest.
- Before: no acceptance/custody/tracking. After:1 acceptance,2 custody,1 tracking
  event/two Parcel events,1 ACCEPT audit and matching committed receipt.
- Immutable Booking carrier_state remains NOT_ACCEPTED; current handling is
  AT_STATION. Same Finance obligation ID/amount remains UNPAID. No collection.
- Actual Customer UI download:2 pages100×150mm, both Code128 values decoded from
  rendered300dpi pages and matched to the exact two Parcels. Shipment, UNPAID and
  simulation markers verified. PDF SHA256
  `22287cd87bf447127c65decb1a1f4b2b7e95f7f073cf6c8e1337649e6790164b`.
- Zero owned containers remain after lifecycle completion. No shared DB used.

## Product changes and observed UX

The existing UI discarded the selected intake on reload and did not display a
verified receipt reference. StationOperations now restores the selected Shipment
through an authorized read after current site admission; only bounded navigation
hints are in the URL, no credentials/receipt keys/storage-based grants. It offers
explicit persisted read-back, validates receipt operation **and Shipment** before
reading its result, and displays the committed acceptance reference and genuine
tracking event. Parcel facts bind by canonical Parcel ID. Current-site and
foreign-resource denial clear stale private details. Keyboard focus is visible.

| Requested behavior | Actual proof / status |
|---|---|
| Staff activation/login/navigation | Genuine OPS UI and isolated purpose cookies; Customer/Staff token confusion denies; PASS |
| Station list and intake detail | Current assigned Station selector + exact current Shipment/Parcel list/detail; PASS in existing S1 scan-led contract. No global queue/history-list API invented |
| Barcode scan/search and validation | Actual two barcodes via keyboard Enter; one-scan acceptance disabled; exact set and MATCHED required; PASS |
| Atomic Accept/receipt/feedback | Actual UI POST + committed receipt GET + same-DB custody/audit/event verification; PASS |
| Loading/error/denied/conflict/unknown | Busy controls/announcements and reload action; actual unknown-write recovery, invalidation, empty/denied and receipt mismatch isolated UI regressions; PARTIAL for exhaustive real-browser fault matrix, existing unchanged backend negatives reused |
| Responsive/keyboard | Actual desktop/390px screenshots visually inspected; no overflow; Enter scan, labelled controls, confirmation checkbox and focus styles; PASS for tested interactions, no exhaustive accessibility audit claimed |
| Reload/persisted read-back | Actual same OPS Shipment GET after reload + displayed event, Customer tracking reload and UNPAID; PASS |
| PDF/protocol trace | Same Personal Shipment, download/render/decode and six actual HTTPS operations correlated to PG18; PASS |

New targeted UI regressions reproduced two RED gaps before the fix. Final
Station/Operations/Business read UI initially **10/10 PASS**, extended final suite
**13/13 PASS** including pending duplicate prevention, conflict/read-back and
revoked read clearing private details; typecheck, targeted ESLint and
customer build PASS. The initial sandbox-restricted UI process was stopped only
after its ownership/descendants were verified; the real RED/GREEN runs used the
required local-runtime permission. No assertion was weakened.
The first extended run was12/13: the new revoked-read test toggled denial while
the preceding scan's read was still pending. Waiting for the actual scan-success
precondition before revocation resolved the test setup race; all original denial,
private-detail clearing and no-write assertions remain. No runtime change for it.

## Backend integrity and acceptance limits

Production Backend, contracts, Identity/S003 Personal fixtures, migrations, ACL and
Workflow are byte-identical to integrated8db9 (also the prior accepted S1 runtime).
Candidateb8b1f2c inherits only Nam's legally merged PR55 test scheduler/diagnostic
changes from develop746a519; it does not claim all shared test files are unchanged.
The exact Personal IdentityGrant test, S003 host, Operations browser, all production
frontend/backend and contracts were compared between26be788 andb8b1f2c: byte-identical.
Existing focused backend/architecture16/16 and frontend transport11/11 evidence
at the [earlier packet](ArgoPost_V1_T2_Hoang_S1_Consumer_Handback_2026-11-30.md)
is reused only for unchanged owner/site/revocation, stale/replay/race/rollback,
exact-set and historical migration/ACL behavior. The new browser run adds genuine
product evidence; it does not substitute isolated UI fixtures for physical effects.

G0 applicable existing authority PASS; G1/G2 unchanged-source evidence plus fresh
Personal physical-chain PASS; G3/G4 Personal tested flow PASS; new-revision G5
handoff/consumer verification PENDING; G6 Personal correlated trace PASS, broader
fault-matrix limits above; G7/required exact-head CI/independent PR review pending.
No complete Slice/team/UAT/Production acceptance is declared here.

User-reported Business6fcb43f3 remains REPORTED until its packet is read; this
run does not claim that run's database or identities. Nam's additional LOCAL_ONLY
Personal PDF/protocol harness needs an accessible exact source packet if it
differs from the approved Operations journey agreed above. No unseen patch or
protected V1-A/shared writer assignment is approved by this report.

Independent Business regression on exactb8b1f2c: run
**00d8ea3fdedc44eca5cf2fd54a7ca541**, selector
`IdentityGrantApplicationTests#biaRealHttpsCustomerApplicationToBusinessStation`,
**1/1 PASS**, Maven0, no failure/error/skip, source unchanged;
`BUSINESS_AT_STATION_VERIFIED`. Actual independent reviewer/decider activation,
Business two-Parcel Booking → dedicated OPS Scan/Accept/receipt → Business current
tracking remains verified after the shared Station UI changes. Desktop/mobile
screenshots were visually inspected, including actual COMMITTED receipt feedback;
no overlap or overflow observed. This is an additional producer regression, not
Nam's6fcb43f3 run or Personal DB identities. Its report/source/hashes supplement
the same manifest. New-revision consumer verification and final CI are still pending.

[Initial fresh handback SENT7273709216](https://github.com/phamquoainam/logistics-capstone-project/pull/59#issuecomment-7273709216)
and [implementation PR61](https://github.com/phamquoainam/logistics-capstone-project/pull/61)
make the Personal source/refs accessible to Nam before S2/S3. Follow-up publication
adds13/13 UI coverage, the normal baseline merge and this Business regression.
No recipient ACK or formal full-S1 signoff is authored on Nam's behalf.

Reproduce using the checked-in focused runner with an available isolated Maven
cache, pinned Node24.13.0, current customer build and owned Docker PG18; set
`V1B_CAPTURE_OWNED_PG18=1` and run
[read-only observer](evidence/hoang-s1/capture-owned-personal.ps1) against the
reported private run directory. Validate the actual downloaded PDF with
[read-only PDF verifier](evidence/hoang-s1/VerifyPersonalStationLabel.java) and
the existing resolved PDFBox3/ZXing dependencies. Local execution used the
previously documented runner copy with relocated settings/cache paths only.

Shared traceability writer remains Nam for PR55; hand back this immutable packet
for its append-only integration rather than concurrently editing that shared file.
Review, CI, source agreement and actual consumer ACK remain distinct records.

## Subsequent independent review — PR61-F01 correction

Nam [review6109531335](https://github.com/phamquoainam/logistics-capstone-project/pull/61#pullrequestreview-6109531335)
reproduced stale private detail after an unknown Acceptance's receipt GET403.
His independent positive Personal run3ac8bcff/PDF proof does not waive that
negative finding. Hoàng reproduced403 and404 detail count1 where0 was required.

Correction **8f79bcfb6318a1f6d1b9c0a5a57734e8fbd7a24f** calls the existing
`clearDenied(e)` in `resolve()` catch, clearing view/matched/receipt on401/403/404.
It does not clear the pending operation/key or unknown flag, issue another write,
or modify current authorization, Backend, API, DB, shared source or timeouts.

Final **16/16 Station/Operations/Business-read UI regressions PASS**, including:
receipt403/404 explicitly asserted, no private detail/receipt/label remains,
scan stays disabled, later valid receipt GET uses the same original key, and
exactly one Acceptance POST. Receipt401 retains existing session-expiry redirect
to login with private controls removed and no additional Acceptance; no key
retention across an invalidated/unmounted session is invented. The first new401
test wrongly expected mounted controls after logout; corrected to the existing
authenticated-client behavior. The403/404 pre-fix RED reproductions remain valid.
Targeted ESLint and the UI runner's typecheck/customer build PASS.

The earlier positive producer traces remain scoped to their actual recorded SHAs;
this correction changes only the denial catch, with focused risk-based tests above.
No new genuine PG18 execution or byte-identical whole-component claim is made for
8f79bcf. Nam's re-review/consumer decision and required current-head CI remain
PENDING; his REQUEST_CHANGES is not dismissed or marked accepted by the writer.
