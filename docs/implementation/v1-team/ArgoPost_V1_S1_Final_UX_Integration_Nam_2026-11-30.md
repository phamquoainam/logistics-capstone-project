# S1 final UX and integration — Nam V1-A — 2026-11-30

## Actual source and review

Personal History protection is implemented and published in PR62 exact
`6892ea8aac4fa507c965bd9373dfedcf69b428e9`. Hoang's effective L2 scope agreement
is comment7274542379; Nam is sole writer. Hoang independently ran76/76 units
and issued formal **APPROVE6110258274 on that exact revision**. Nam's own76/76,
full lint/typecheck/Customer build PASS are retained. PR description was refreshed
as requested without source/HEAD churn. All Personal/Business features, route
maps and menus remain; only the permitted Customer provider and Personal guard
production files changed. InternalApp/demo/proof initialization remain intact.

PR61-F01 is closed by Hoang's source at exact
`9a7caaa3033c11b6039325cc59e6ad64e8840e72`. Nam independent17/17 checks PASS,
formal **APPROVE6109841734**. Original RED/REQUEST_CHANGES remains historical.
The combined provider also passes16/16 Station/Operations/Business regressions,
including current401/403/404 private-detail invalidation, retained uncertain key,
successful recovery and no second physical command.

## Fresh real candidate verification

Local candidate **`4e22a5ce97d1826e9a3ea2e38963a223da65ea24`** combines both
reviewed revisions and the existing Nam test-only Business observer helper.
Backend/contracts/specs/CI source is byte-identical to develop746a519. Only an
append-only traceability merge conflict occurred; both evidence histories were
preserved. This candidate is **not integrated develop**.

Commands use the existing `run-selected.ps1`, offline Maven cache and
`-Ptestcontainers-postgres`, without fixture/assertion/timeout changes:

```text
IdentityGrantApplicationTests#nwsRealHttpsBrowserAndPostgres+biaRealHttpsCustomerApplicationToBusinessStation+customerEntryBrowserUsesActualHttpsPostgresAndSmtp
IdentityGrantApplicationTests#nwsRealHttpsBrowserAndPostgres
IdentityGrantApplicationTests#customerEntryBrowserUsesActualHttpsPostgresAndSmtp
```

- **Business:** run`82e5ee02-c966-4152-9320-405f574b344b`, selected JUnit/browser
  case1/1 PASS. Same browser Quote→Booking→dedicated OPS scans/Acceptance→receipt
  read→Customer Tracking reload; four DB checkpoints verified. Shipment
  `162da579-2fc8-408d-80fd-5326487697aa`: immutable booking snapshots/UNPAID,
  two scans/custodies/Parcel events, one physical acceptance/receipt/audit/event.
  Own two-page PDF rendered/Code128 decoded to exact persisted Parcels, saved
  before first scan. Positive Facility remains null; no non-null claim.
- **Personal:** isolated run`b3061799-c93b-461b-aa45-5925729a63c3`, JUnit/browser
  1/1 PASS, both readonly observers exit0. Shipment
  `ce9d143c-3dfc-4df5-aa38-38cd92e6d107`: exact actor/site/Parcel-set,
  before0→after1 Acceptance, two custody records, one receipt/audit/tracking
  event, immutable UNPAID facts, dedicated OPS and Customer Tracking read-back.
  Independent PDFBox/ZXing verifier: two100×150mm pages/two exact Code128,
  Shipment binding/UNPAID/simulation PASS. PDF SHA256
  `a5818fcfd7eca78c7244a803f43a2f61566bb0641f1c54e8c1624a9a91853156`.
- **Failures are retained:** initial combined run is JUnit1PASS/2FAIL. Personal
  failed at `operations-entry.spec.ts:18:67`, expected owned DB snapshot true,
  actual false after10000ms. Observer exited on `orders.pilot_shipment` missing
  during an unrelated earlier schema lifecycle. The new isolated controller
  starts the unchanged observer only after the actual Personal trace appears;
  unchanged product source then passes. This is a local observation setup defect,
  not a proven product defect.
- **Customer regression remains FAIL:** both initial run82e5ee02 and isolated
  run`93f4332f-5b81-493e-992c-e4f66ccbf3a8` pass9 browser cases, time out the
  Facilities case at `HANDOVER`, then skip9 serial dependents. The safe reporter's
  aggregate10 non-pass must not be called10 assertion failures. Exact original
  error: `Test timeout of 25000ms exceeded`; subsequent cleanup error is
  `browserContext.close: Target page, context or browser has been closed` at
  `customer-entry.spec.ts:377:314`, not the root cause. Initial attempt had already
  saved the handover PDF; isolated attempt had not. The deadline expires at
  different points within the stage. Second run had no concurrent UI tests.
  **INSUFFICIENT_EVIDENCE / ROOT_CAUSE_UNPROVEN**; no flaky/runtime-defect claim,
  speculative production patch, increased deadline, relaxed assertion or retry.

All selected executions have owned lifecycle STOPPED. No raw HTTP, contact data,
tokens, private screenshots or PDFs are published. Sanitized IDs/enums/counters
and source/control hashes are in the linked manifest; original private artifacts
remain under the owned run directories. New controllers are archived separately;
historical controllers and evidence are not repinned or rewritten.

## Gates and remaining work

Closing GitHub read: both PR61/62 **OPEN/BLOCKED**, exact heads above. Architecture,
H2 and Compose SUCCESS; **PG18 IN_PROGRESS** for both. No merge/bypass/force.
Actual origin/develop remains **`746a5196886082c528448db4f58a02716e6e8f88`**.
Ruleset25049940 requires strict current-base Architecture/H2/PG18 checks and
resolved review threads; protections were read, not modified. Independent reviews
are now satisfied on the declared heads; later material deltas need review.

G0 scope/writer authority PASS. G1 affected UX/privacy units PASS but broad Customer
regression PARTIAL. G2/G4 fresh scoped HTTPS/PG18/PDF PASS; required hosted CI still
pending. G3 independent review PASS, CI/integration PARTIAL. G5 genuine source/trace
and scoped consumer verification PASS. G6 candidate Personal/Business positives
PASS, final integrated acceptance PARTIAL. **G7 PARTIAL**, no effective amendment,
proxy signature or new Triet assignment.

Next executable step is terminal exact-head CI review, then normal PR61 merge if
all gates permit; sync PR62 normally to actual develop and verify strict fresh
checks and source compatibility before its merge. No idle polling is needed.
Final verification must use actual integrated SHA, not this candidate or old-head
CI. Customer HANDOVER needs bounded substep/elapsed diagnostics to distinguish
deadline exhaustion, slow dependency and functional waiting. Any shared safe
reporter/harness edit first needs its exact writer/reviewer/scope authority; do not
disable its sanitizer or enable unreviewed artifact uploads. No third unchanged
reproduction/full-suite rerun is justified yet.

**`S1_REAL_FULL_STACK_E2E=PARTIAL`; `S1_FORMAL_G7=PARTIAL`.**

[Sanitized candidate evidence](evidence/nam-s1-final-ux-candidate-20261130.json).
