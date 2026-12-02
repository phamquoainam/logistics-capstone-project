# Finance Charges Identity v1 — LOCAL/TEST

Authority: `NAM-M1-LOCAL-BUSINESS-FINANCE-20261203`, recorded by Owner Nam in
[Spec018](../../specs/018-billing-ledger-fees-invoices/design.md#m1-finance-charges-admission-20261203),
commit `ee5f733fcaa75a6a3940b0900e9630dd3a395acf`.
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
| CARRIER_SITE | Dispatch carrier-site UUID in the physical Realm | Owning public source must establish the charge's actual site binding |
| PERSONAL_OBLIGATION | Finance Personal obligation UUID | Personal obligation row, including its immutable Shipment binding |
| BUSINESS_OBLIGATION | Finance Business obligation UUID | Business obligation row, including its immutable Organization/Shipment binding |

The resource kind disambiguates the two obligation namespaces. Scope IDs are
locators. They do not establish actor, ownership or permission. A Merchant
facility UUID, route label or current holder cannot stand in for a carrier-site
UUID. If the owning source cannot establish a site binding, the Site grant
cannot authorize that row. Nam and Hoang must bind this owner port before Site
consumer acceptance; no permissive fallback or fabricated relationship.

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
