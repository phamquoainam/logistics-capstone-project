# Customer Tracking contract-boundary preparation - Nam V1-A

2026-11-30. Test-only change based on reviewed PR62 source
`94aa778842578d66e3b8de890fd552e7ad84211b`; no Network runtime activation.

The current typed `PilotHandling` and actual `createCustomerClient` Personal/
Business read methods are reused. New transport-isolated contract tests verify
both audiences preserve exactly two Parcels and the genuine Station event shape,
use only their existing scoped GET path, reject foreign Shipment identity,
unapproved Hub/state/event payloads and proposed paging metadata, and propagate
403/404/503 as errors rather than empty Tracking or a blind retry. They do not
prove Backend authorization or new S2/S3 integration; those require their own
approved interfaces, genuine producer source/events and HTTPS/PG18 evidence.

Changed file:
`app/frontend/web/unit-tests/customer-tracking-contract-boundary.spec.ts`.

Executed from `app/frontend/web`:

```text
node node_modules/@playwright/test/cli.js test --config playwright-unit.config.ts customer-tracking-contract-boundary.spec.ts
node node_modules/eslint/bin/eslint.js unit-tests/customer-tracking-contract-boundary.spec.ts --max-warnings 0
npm.cmd run typecheck
```

**8/8 PASS**, targeted ESLint/typecheck PASS. Initial preparation had7PASS/1FAIL:
the synthetic successful Business response omitted the existing mandatory
`Cache-Control: no-store` header and was correctly rejected before decoding.
Only that new test fixture was corrected. Final Business negative payload tests
also supply the legitimate header so they exercise the intended decoder boundary,
not the unrelated header guard. No production behavior/expected assertion changed.

No frontend production build or migration rerun is needed for this isolated
test-only delta. Existing source-compatible History76/76, privacy16/16 and
Personal/Business genuine evidence remain separate; no unchanged full suite or
Customer Facilities reproduction was rerun.

Effective Network contract remains blocked: PR60 exact912906ef still has NER-D02
independent security/key lifecycle, D03 final contract activation, D04 approved
SPM/TRH producer source and D05 writer/reviewer gates pending. No new public DTO,
cursor, endpoint, status, permission or event projection is activated by these
tests. No private OPS SQL or Ops admission is consumed as Customer authority.

Facilities collector29636ea remains prepared/6reporting units PASS. Direct read
of comment7276026345 and all current issue/inline/formal replies found no effective
ACK for CR-S1-FACILITY-TIMING-20261130 at this stage. Hoang comment7276335059 is
baseline CI/producer evidence, not that allowlist ACK. Shared runtime stays
untouched. PR62 exact94aa is independently approved but its own PG18 was still
running; baseline4288 CI PASS does not replace it. Actual integration, causal
Facilities resolution and formal G7 are not claimed.
