# Finance Charges Identity v1 — LOCAL/TEST

Authority: `NAM-M1-LOCAL-BUSINESS-FINANCE-20261203`, recorded by Owner Nam in
[Spec018](../../specs/018-billing-ledger-fees-invoices/design.md#m1-finance-charges-admission-20261203),
commit `ee5f733fcaa75a6a3940b0900e9630dd3a395acf`.
Canonical scope clarification: `877298392e9df0b2c789f76bca93227ae6a3ba3e`.
[ADR-0028](../../docs/architecture/decisions/ADR-0028-local-finance-charges-identity.md)
binds the approved purpose to the existing Identity implementation. This contract
defines the producer boundary; implementation/runtime readiness needs separate evidence.

## Identity and management

An immutable `FINANCE` Staff principal uses the existing invitation, proof,
credential, issuer, key ring and session engines. Its browser audience, cookies,
CSRF binding and request context are isolated from all other purposes. Access
stays in memory; refresh uses the existing secure HttpOnly browser transport.
Session deadlines, strict refresh rotation/reuse revocation and password rules
stay unchanged. Finance reads, paging and receipt recovery do not extend idle.

Current exact SYSTEM `IDENTITY_MANAGEMENT/IDENTITY/<physical Realm>` manages the
Finance target through the dedicated workforce surface. Ordinary IAM exclusions
remain unchanged. Invitation creates no Charges grant. Finance cannot provision,
grant itself authority, convert another purpose or obtain authority from a job label.
Grant/revoke has a current actor/target/Realm, bounded lease, immutable receipt and
audit, original-key replay, version checks and atomic session invalidation.
The existing `identity_staff_writer` owns the new authorization facts; Backend
receives fixed EXECUTE/read privileges only. No new operator login or owner membership.

## Public read boundary

[FinanceChargesAdmission](../../app/backend/src/main/java/com/elogistic/backend/identity/api/finance/FinanceChargesAdmission.java)
owns `execute(access, requestId, work)` and its callback Context. Context exposes
the current subject/session/Realm/environment, permission version and exact
`FINANCE_CHARGES_READ` grants. It cannot be constructed, escaped, nested, moved
to another thread or used on another physical transaction. The owner verifies
`requireCurrent(context, physicalTransactionResource)`; equal connection settings
do not establish that binding. Current session, grants, effective times and
version must still hold before disclosure and through commit.

| Scope kind | Exact canonical ID | Consumer binding |
|---|---|---|
| ORGANIZATION | Merchant Organization UUID | Business obligation's owning Organization |
| FACILITY | Merchant facility UUID plus its owning Organization UUID | Both stored Organization and non-null facility must match |
| PERSONAL_OBLIGATION | Finance Personal obligation UUID | Personal obligation row, including its immutable Shipment binding |
| BUSINESS_OBLIGATION | Finance Business obligation UUID | Business obligation row, including its immutable Organization/Shipment binding |

The two obligation kinds represent canonical OBLIGATION scope with an explicit
Personal/Business namespace. Scope IDs are locators, not actor or ownership
authority. FACILITY is a Merchant facility; null/unavailable facility cannot
satisfy it. This bounded contract activates no Carrier Station authority.
Initial genuine UAT uses exact finite OBLIGATION grants for the two accepted
Personal/Business charges only, with no wildcard or Organization-wide grant.

`Resource(ownerType,obligationId,shipmentId,organizationId,facilityId)` contains
the actual immutable Finance-row references. Personal has no Organization or
facility; Business requires its actual Organization and permits a null facility.
The Finance adapter constructs this from its own persisted facts in the bound
transaction and calls `context.require(resource,FINANCE_CHARGES_READ)` before
disclosure. Matching an Organization grant is Business-only; FACILITY matches
both Organization and facility; exact obligation grants match their namespace
and obligation ID. An HTTP body/cursor cannot establish these bindings.

Finance owns Charges queries/DTOs and authorizes actual stored bindings before
filtering/paging and before each returned detail. Query selectors or cursor
contents cannot supply authority. Cursor/reload binds the current actor, Realm,
filter and permission version; revoke/expiry cannot retain a wider snapshot.
Wrong resource/scope denies without disclosure; dependencies fail closed.
No financial amount, payer, contact or snapshot enters Identity grant/audit data.

## Browser transport binding

The fixed namespace is `/api/v1/finance-auth`: existing csrf bootstrap,
login, refresh, logout, invitation acceptance and current `me` transport. The
private owner namespace is GET-only `/api/v1/finance-operations/charges` and its
detail route. Production enables these only under explicit default-off
`identity.finance-charges.enabled`, matching LOCAL/TEST Admin/Staff physical
bindings, SANDBOX and trusted direct HTTPS. Missing prerequisites deny access.
[OpenAPI v1](../openapi/finance-charges-identity.yaml) binds the implemented source
DTOs, headers, cookies and errors. Source implementation is not a runtime-ready
claim; genuine integrated acceptance/CI/merge still needs its own evidence.

The SMTP invitation uses the configured trusted HTTPS origin and
`/finance/charges/activate#proofId=<uuid>&token=<proof>`. The existing protected
delivery stores no plaintext token. The consumer scrubs the fragment before
router/render and retains only temporary in-memory proof; acceptance creates no
session or grant. Login/refresh returns exactly `accessToken,expiresAt,accountId`;
refresh stays in the isolated HttpOnly cookie. `me` returns exactly
`accountId,realmId,principalType,purpose,environment,permissions,permissionVersion`.
Each permission scope has `kind,id,organizationId`; non-FACILITY kinds use null
Organization. `financeRequests` supplies server-issued request metadata for the
owner callback, with the actual bound ConnectionHolder verified through commit.

## SYSTEM management wire

Reuse `/api/v1/admin/workforce/invitations` with purpose `FINANCE`; the existing
workforce lifecycle/query surface manages this immutable target. Creating a new
Finance invitation also requires the Finance feature opt-in. Management of an
already-issued Staff lifecycle does not restore Charges grants or old sessions.
Ordinary IAM role replacement and Carrier site assignment still exclude Finance.

| Route under `/api/v1/admin/workforce/{accountId}` | Behavior |
|---|---|
| GET `/finance-capabilities` | Current unrevoked finite grants and target security version; includes future/expired leases without claiming effective permission |
| POST `/finance-capabilities` | Exact kind/ID/owning Organization, permission, UTC lease and reason; original Idempotency-Key plus target If-Match |
| POST `/finance-capabilities/{id}/revoke` | Target If-Match plus body `expectedVersion` for the capability and reason |
| GET `/finance-capability-commands/{originalKey}` | Current same actor/Realm/target original receipt; no mutation replay or idle extension |

Strong ETag/If-Match uses `"vN"` for the target security version. The closed
eight-field receipt includes `operationId,targetId,capabilityId,operation,
committedVersion,capabilityVersion,outcome,replayed`; original versions stay
unchanged on exact replay. Missing precondition428, stale412 and changed-key
content409 are distinct. A lease is positive and finite, at most24h, with expiry
no more than24h from commit; at most128 unrevoked grants. Revoke an old scope
before regranting. Grant/revoke increases target auth_version once and revokes
existing FINANCE sessions/refresh tokens atomically with immutable evidence.

V57 uses the existing NOLOGIN `identity_staff_writer`; no new role or membership.
The owning Merchant/Finance roles provide only boolean fixed predicates
`merchant.finance_charge_scope_bound(kind,id,organizationId,environment)` and
`finance.charge_obligation_scope_bound(kind,id)`. PUBLIC/runtime cannot execute
these owner predicates or read private command/audit tables; Identity's writer
receives narrow EXECUTE/USAGE. Unknown IDs/kinds fail closed. Finance data-owner
[ACK](https://github.com/phamquoainam/logistics-capstone-project/pull/76#issuecomment-7355098388)
confirms the exact canonical obligation namespace and immutable binding.

## Acceptance

Required evidence: genuine SYSTEM invitation/SMTP/activation/Finance login;
explicit exact-scope grant/revoke; cross-purpose, unknown/foreign scope,
future/expired lease, stale version, escaped/forged context, wrong physical
resource, paging/reload, concurrent revoke and rollback/privacy tests. Preserve
all historical migrations, accounts, receipts and business cohorts. Required CI,
normal protected merge and actual integrated verification remain mandatory.

The increment reads genuine Personal/Business obligations, immutable pricing
snapshots and UNPAID. Payment, ledger, collection, refund, balance, COD, credit,
settlement, providers and Production remain outside this contract. Identity
delivers authorization; Nam owns Finance Charges and its genuine consumer acceptance.

## Goal 3 · LOCAL/TEST amendment approved by Nam on 29 December 2026

The existing GET detail accepts an optional `balance=current` under the same
exact resource check. Omitting it preserves the original response. Finance may
return amounts for that obligation only. An effective pre-service cancellation
of a verified unpaid shipment releases the obligation without a cash movement.
A reviewed DEC-19 balance distinguishes an allocation from a discharged
deduction. Only the linked, verified settlement chain can discharge it. No COD
details or cross-organization facts are exposed. Missing evidence means an
unverified balance, never a presumed amount due.

DEC-09 simulated refunds require an original collection, effective cancellation
and eligible service evidence, current document authority, independent approver
and executor, bounded amount, immutable audit and original-key recovery. This
amendment grants no IAM permission or Station scope. The read admission cannot
authorize execution. Forward migrations are restricted to isolated TEST.

The `refund-migration` TEST location branches from V98.6 on its own disposable
database. It shares version V98.7 with the separate `cod-review-migration`
TEST location. Combining the two locations would cause a Flyway version conflict.

The isolated V98.7 migration records one full simulated reversal per original
DEC-11 Station cash receipt. It uses the original balanced pair with opposite
directions. The original payment, obligation and audit trail remain immutable.
A unique operation key recovers only the same approval, executor, amount,
reason, cancellation and proof. DEC-19 approvals cannot serve as cash.

The internal adapter has no registered issuer or HTTP route. Activation still
needs an authorized source for locked pre-service cancellation of paid Station
orders, independent approval and execution with verified success, plus scoped
database access. No runtime role receives access in this migration. Absence
of those sources or a separate adjustment prevents execution. Personal and
Business Charges v1 never admit a WALK_IN receipt through their read scope.
