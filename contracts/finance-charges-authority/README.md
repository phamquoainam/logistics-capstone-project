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

The planned fixed namespace is `/api/v1/finance-auth`: existing csrf bootstrap,
login, refresh, logout, invitation acceptance and current `me` transport. The
private owner namespace is GET-only `/api/v1/finance-operations/charges` and its
detail route. Production enables these only under explicit default-off
`identity.finance-charges.enabled`, matching LOCAL/TEST Admin/Staff physical
bindings, SANDBOX and trusted direct HTTPS. Missing prerequisites deny access.
Wire DTOs/OpenAPI and endpoint implementation must be delivered together; these
paths are not evidence that a running endpoint exists.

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
