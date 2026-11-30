# Nam S1 existing harness — source packet for Hoang review

This directory publishes the exact previously local controller/observer/verifier
source bytes. It grants no writer, security or execution approval. It contains no
private browser artifacts, credentials, contact data or raw HTTP logs. Scripts
are archived review sources, not automatically executed repository tooling.

## Exact accessible sources and evidence

- Business browser/test helper: commit
  `7f8a302647392103aaa201f183e83168da12ab65`,
  `app/frontend/web/runtime-tests/admin-core.spec.ts` and
  `runtime-tests/support/s1-real-evidence.ts` (under the same web directory).
- Business runtime source `8db9c621aa5ad0cb4c5cadf796017a811804dd8d`, run
  `6fcb43f3-9689-4b1f-87e4-30d6ae4d322e`. Sanitized evidence at immutable
  `a2c1623f76f6fbcc06aa7348378e3552b3519930`,
  `docs/implementation/v1-team/evidence/nam-business-same-browser-20261130.json`.
- Personal Customer browser/source `6b07a595859b1a8ab8525245ebdbdf3dce6e4e2c`,
  `app/frontend/web/runtime-tests/customer-entry.spec.ts`; existing shared Java
  selector `IdentityGrantApplicationTests#customerEntryBrowserUsesActualHttpsPostgresAndSmtp`.
  Run `425ae11d-e6d3-4cfd-bb8c-03d0ac252521`, Maven1/1, browser19/19, five own
  Personal PDFs PASS. Manifest in PR62 exact `e3bcb1350901e4773fdac843adba05b4a6adce29`,
  `docs/implementation/v1-team/evidence/nam-s1-personal-pdf-ux-20261130.json`.

Both are SOURCE/TEST simulations on labelled disposable owned PG18 with actual
HTTPS/UI commands. Personal's earlier trace uses the approved legacy Staff UI;
it is not relabeled dedicated OPS. Hoang's independent PR61 producer trace is a
separate journey. All original source assertions/timeouts/retries are preserved.

## Actual commands and review boundary

Historical local root: `D:/TLCN/e-logistic`. Controllers deliberately pin the
source/worktree and environment rather than accept an arbitrary external DB.
The Business command was
`python .demo/t1-nam-20261129/s1-real-e2e/run-real-e2e.py --tests IdentityGrantApplicationTests#biaRealHttpsCustomerApplicationToBusinessStation`.
The Personal command was
`python .demo/t1-nam-20261129/s1-real-e2e/run-personal-ux.py`.
The Personal PDF/PG consistency check was
`python .demo/t1-nam-20261129/s1-product/collect-personal-proof.py`.
Their exact source snapshots are now here; `source-index.json` fingerprints them.

These commands require the matching historical checkout, built Customer artifact,
offline resolved Java21/Maven/PDFBox/ZXing cache, Node24.13.0, local Docker and an
ACL-protected parent `.demo/nam-s1-real-e2e-evidence`. A current branch containing
different approved changes may fail a historical controller's strict source guard;
do not loosen that guard or run against another target merely to reproduce PASS.
The indexed Personal controller did not separately record its own hash at run
start; publication now is not represented as a historical signed fingerprint.

`run-selected.ps1` runs only the selected real Maven test and places raw output
inside the explicitly supplied private directory. `observe-owned-browser-db.py`
verifies execution/run/session/container ownership, then observes only canonical
owner-bound test databases. Its SQL starts `BEGIN READ ONLY` and exports only
UUIDs/enums/counts/timestamps/hashes. It cannot create a scan, acceptance or event.
`test_observer_checkpoints.py` checks only JSON observer plumbing, not business E2E.
The PDF verifier only reads/renders/decodes the actually downloaded bounded file.

No browser trace/video/screenshot public upload, no production engine or shared
Identity/S003 edit, no permission/provider/schema change, and no implicit consumer
ACK or formal G7 approval follows from this packet.
