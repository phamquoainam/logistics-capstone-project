# CR-S1-PERSONAL-HISTORY-20261130 — PROPOSED / NOT ACTIVE

Task: protect unsaved Personal fields on History Back/Forward and programmatic
React Router navigation. Current PR62 link guard cannot intercept those paths.
This proposal does not authorize changes to shared source.

Affected owners: Nam V1-A Customer; Hoang V1-B for shared `src/main.tsx` and the
existing legacy Station route inside CustomerApp. Nam agrees to the bounded scope;
Hoang ACK/REQUEST_CHANGES is pending. Proposed CODE_WRITER Nam; independent REVIEWER
Hoang. No third S1 assignment. L2 agreement must precede shared source edits.

## Exact allowlist and smallest proposed correction

- `app/frontend/web/src/main.tsx`: import supported data-router primitives; change
  only the existing CustomerApp render branch from BrowserRouter to
  `RouterProvider` with `createBrowserRouter([{ path: '*', element: <CustomerApp /> }])`.
  InternalApp `/admin`, `/ops`, `/finance`, `/staff`, their invitation capture,
  current BrowserRouter branch, and demo HashRouter remain byte-identical.
- `app/frontend/web/src/customer/ShippingDrafts.tsx`: use the supported router
  blocker for dirty/uncertain Personal form navigation, retain native reload/close
  warning, and explicitly release only a known successful save's navigation to
  its authoritative persisted result. Cancel must retain fields and operation key;
  no auto-save, contact browser storage, global history monkey-patch or timer retry.
- `app/frontend/web/ui-unit-tests/pilot-ui.spec.ts` and, if necessary, a new
  Customer-owned history regression file: Back/Forward, programmatic navigation,
  Cancel/Confirm, successful save/recovery, pristine navigation and listener cleanup.
- Existing Nam report/manifest/traceability and private owned runner evidence.

All CustomerApp `<Routes>` and Personal/Business screens, menus, capabilities and
guard semantics remain; no route simplification/removal. No StationOperations,
operations-entry, Identity/S003 fixture, production Backend, API, DB, ACL, realm,
CI/security configuration or PR60 runtime edit.

## Exact quality gates

RED reproductions before implementation; focused history tests GREEN; all existing
Personal/Business targeted regressions, lint/typecheck/Customer build; genuine
Customer HTTPS/PG18 browser and Business E2E for the affected Customer provider;
dedicated OPS compatibility via the approved producer source, current source
fingerprints and independent review. Fresh required checks on final PR HEAD.

No artificial navigation success, forced trust, assertion/timeout reduction,
automatic retry, self-approval, protected-rule change or merge bypass. Revert the
small provider/helper change through normal review/CI for rollback; no data repair.

Requested decision: ACK the exact allowlist, source-lock availability and Nam
writer/Hoang independent reviewer, or give concrete REQUEST_CHANGES. Silence is
not approval; this file stays PROPOSED until that actual agreement exists.
