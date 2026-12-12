# ArgoPost V1.6 — T3 Mobile consumer readiness and test design

Execution date: **01/12/2026 / T3 / Asia/Ho_Chi_Minh**.  
This is the T3 completion of the independent, design-only portions of
T1/T2 `C-S5-03` and `C-S4-09`. It is **PROPOSAL / NOT_IMPLEMENTED**: no UI,
API, identity, test fixture, business state, or runtime contract is approved by
this document.

## Current source boundary

- The Mobile app remains the Expo starter at
  [`App.tsx`](../../../app/frontend/mobile/App.tsx); no Courier login, task list,
  detail, accept, pickup, attempt, POD, or offline-sync screen is present.
- Spec 014, Spec 015 and Spec 029 remain `NOT_STARTED /
  BLOCKED_FOR_IMPLEMENTATION`. Dedicated Courier identity/session/scope and
  approved A2C/B2C contracts are absent.
- This design does not add a mock API or local “successful” task. It does not
  assert that customer request, assignment, pickup, acceptance, custody, attempt,
  POD, Delivered, retry, or return exists.

## C-S5-03 — proposed Mobile Pickup task UI map

The flow below is only a consumer screen map. It must not be built against
invented Pickup states or unapproved fields.

| Screen / step | Consumer purpose | Required owner decision before implementation |
|---|---|---|
| Courier session gate | Require the dedicated Courier audience and current session; do not reuse Customer, Admin, or OPS login. | Approved identity audience, session/refresh/revoke behavior, site and assignment scope. |
| Assigned Pickup list | Show only jobs assigned to the authenticated Courier, with a safe empty/unavailable state. | Approved assignment/read contract, status vocabulary, pagination and current-grant checks. |
| Pickup task detail | Show only the minimum authorized request and location/contact information for the assigned job. | PERSONAL account vs BUSINESS Organization/facility binding; approved address/contact visibility, service/coverage, time window and freshness/version rules. |
| Accept task | Submit an explicit server-authorized acceptance and show success only after a committed response/receipt. | Assignment/cancel/reschedule race, idempotency/replay, stale/revoked behavior and exact response contract. |
| Collection and Station handover | Not part of `C-S5-03` screen acceptance; no “collected” or “received” UI state is created by task acceptance. | Separate approved scan/proof, Sender→Courier custody, Courier→Station receipt and Hoang verification contracts. |

No recipient/contact/address field is proposed as an approved DTO. The UI must
not permit a customer to choose a Courier, let an unassigned Courier discover
an address, or imply physical collection before its owning event exists.

## C-S4-09 — proposed Mobile denial and recovery test matrix

All cases are **NOT_RUN**. Run them only against an approved consumer contract
and owned test target; they are not permission to build Courier runtime now.

| Case | Setup / action | Required observable outcome |
|---|---|---|
| Identity separation | Customer/Admin/OPS session attempts Courier task access. | Deny; no Courier task or private data is disclosed; no mutation. |
| Expired or revoked session | Courier session expires/revokes before list/detail/accept. | Deny or require approved reauthentication; no stale success or queued mutation. |
| Wrong assignment/site | Current Courier requests another Courier's job or a foreign-site task. | Deny without revealing existence, contact or proof; no mutation. |
| Stale/cancelled request | Assignment/request changes between list and accept. | Show conflict/reload state; preserve no false acceptance; server state remains authoritative. |
| Duplicate/replayed accept | Retry after lost response using the eventual approved operation binding. | Same approved binding recovers one receipt; changed binding conflicts; never create a second active assignment. |
| Offline/reconnect | Network loss around an action or app restart. | Until Spec 029 and command policy are approved, do not enqueue protected mutation or display server success; surface an unresolved state safely. |
| Partial or late failure | One item, audit, or receipt fails during an eventual multi-item action. | No partial success is shown; the approved transaction/recovery contract determines outcome. |
| Privacy/read-back | Unauthorized detail/proof read or revoked scope after prior list. | Recheck current authority on read-back; disclose no private address/contact/proof. |

The matrix is a test-design deliverable only. It does not choose retry limits,
reason codes, proof method, retention, offline queue policy, error codes, or
business lifecycle. A server-owned operation receipt, not a local UI flag, is
the only future basis for showing a completed mutation.

## T3 carry-over disposition

| Task | T3 result | Remaining gate |
|---|---|---|
| C-S5-03 — Pickup Mobile task-list design | `PARTIAL — DESIGN DELIVERABLE COMPLETE`; this screen map is proposal-only. | A2C approved fields/lifecycle and dedicated Courier identity before implementation. |
| C-S4-09 — Mobile smoke/denial plan | `PARTIAL — DENIAL/RECOVERY TEST DESIGN COMPLETE`; tests and build are `NOT_RUN`. | Approved identity/session, assignment API, source lock and owned integration target before test execution. |
| C-S4-03 — Mobile foundation/runtime | `BLOCKED / NOT_IMPLEMENTED`. | All runtime prerequisites in the T3 checkpoint remain mandatory. |

No code or tests changed in this task. This artifact is not Mobile, API, HTTPS,
PostgreSQL 18, Dispatch, Pickup, POD, or full-stack integration evidence.
