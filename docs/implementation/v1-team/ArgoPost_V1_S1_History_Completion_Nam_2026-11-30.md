# S1 Personal History completion — Nam V1-A — 2026-11-30

This entry supersedes the earlier History/source-agreement pending status only.
It does not rewrite historical test failures or certify final integrated S1.

## Authority and source preservation

Hoang's effective [L2 ACK 7274542379](https://github.com/phamquoainam/logistics-capstone-project/pull/62#issuecomment-7274542379)
accepts CR-S1-PERSONAL-HISTORY-20261130, proposed at immutable
`e958600c6b96a3341f70797c07f7ee046a8a9b3b`. Nam is sole writer; Hoang is the
independent reviewer. This permits the Customer provider branch in `main.tsx`,
Personal `ShippingDrafts.tsx`, existing/new Customer navigation regressions and
Nam evidence. It does not approve this code for merge or alter G7/security rules.

Only CustomerApp moves to the supported `createBrowserRouter`/`RouterProvider`.
Proof capture and initialization order, InternalApp BrowserRouter, demo HashRouter,
Customer/Business route maps, menus and all existing product screens are preserved.
No StationOperations, Backend, Identity fixture, API, DB, ACL, CI or dependency
change. No global history monkey-patching or automatic personal-data storage.

Personal dirty/unknown state now uses `useBlocker` for history, links and
programmatic navigation. Cancel retains the form and pending key; Confirm leaves
without saving. Native unload warning remains. Known successful save/receipt
releases only its exact result route. Same-page anchors, new tabs and modified
clicks retain their browser behavior.

## Executed verification

From `app/frontend/web`:

```text
npm.cmd run test:customer-ui -- pilot-ui.spec.ts personal-history-navigation.spec.ts shipping-tools-ui.spec.ts management-ui.spec.ts shipment-entry-parity.spec.ts
npm.cmd run lint
npm.cmd run typecheck
```

Selected UI regression: **76/76 PASS**, zero retries; Customer build PASS.
Full product ESLint and typecheck PASS. Back and Forward each cover desktop1280
and mobile390: Cancel preserves route/input; Confirm leaves; zero mutations.
Known save and unknown receipt recovery preserve exact keys and avoid duplicate
POST/extra warning. Keyboard link, same-page anchor and modified new-tab checks
PASS. Two programmatic units compile the actual private hook into an isolated
test-only memory router; no product export/global/test endpoint was added.
These intercepted UI units are not real HTTPS/PG18 acceptance evidence.

Historical RED expected a History confirmation but observed none. Intermediate
new test harness attempts failed on asynchronous dialog/receipt observation,
new-tab event selection and Vite virtual-entry setup. Those harness errors were
corrected; assertions, product timeouts and original expected behavior remain.
The consolidated final result directory `.last-run.json` reports passed/no failures.

PR61-F01 independent re-review at `9a7caaa3033c11b6039325cc59e6ad64e8840e72`:
16 existing/new Station/Operations/Business units plus Nam's original403 RED
regression now **17/17 PASS**. Formal [APPROVE 6109841734](https://github.com/phamquoainam/logistics-capstone-project/pull/61#pullrequestreview-6109841734)
closes that finding on that exact revision. Hoang remains its writer.401/403/404
clear private detail; unknown key remains for valid recovery; no duplicate command.

## Remaining gates

PR62 needs fresh exact-head CI and Hoang's independent technical review after
publication. Old `e3bcb135` CI PASS is historical and cannot certify this patch.
PR61 PG18 was still in progress at the latest read; no merge is claimed.
Fresh genuine Personal/Business HTTPS/PG18 verification and actual integration
compatibility remain required for the changed provider. Previous own PDF/PG18
proof is retained for its declared source, not relabeled a new integrated run.
`S1_REAL_FULL_STACK_E2E=PARTIAL`; `S1_FORMAL_G7=PARTIAL`.
