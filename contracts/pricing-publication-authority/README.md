# R28 Pricing publication — Identity producer contract

Status: **ACCEPTED FOR LOCAL/TEST SOURCE/TEST**, Owner01/12/2026.
Authority: Owner explicitly replied **“Chốt R28 LOCAL/TEST, triển khai producer”**
to the concrete purpose/session/scoped capability contract in this file.
Nam separately approved the bounded technical scope at proposal84a0844 in
[comment7319844795](https://github.com/phamquoainam/logistics-capstone-project/pull/76#issuecomment-7319844795).
This permits implementation; it is not Nam signing producer acceptance.
Base `fafae52a3ccf365ff5cfca6bb508c03dbce48eca`.
Request: [Nam PR74 comment7316069141](https://github.com/phamquoainam/logistics-capstone-project/pull/74#issuecomment-7316069141).
Current consumer branch `feature/prc-01`, observed HEAD `f243adda534971b32770a129e07874e92b5684ca`.

## 1. Accepted business scope, no repeat approval

Nam's four M0 decisions in PR74 remain accepted: R28 scoped draft/publish, R29
proposal only, LOCAL/TEST D1/D3/four simulated routes, immutable unexpired issued
Quote snapshots, redacted Guest estimate without owner-bound Booking authority.
Preserve R25, delegated authority, RBAC/SoD, existing issuer/key/session isolation.
This contract supplies the missing Identity producer; it does not implement or
accept Nam's tariff mutation, public estimate or full PRC-01.a.

## 2. Actual source conflict and bounded choice

Current SYSTEM session eligibility is the exact IAM pair or a registered dedicated
Admin read purpose (`JdbcIdentitySessionStore`/`AdminSessionPolicy`). Staff purposes
are SUPPORT and OPERATIONS; their audiences/admission cannot issue a Pricing
permission. `ADMIN_FINANCE_READ`, Customer context, role label R28 or a temporary
IDENTITY_MANAGEMENT grant are not publication authority.

Choose a separate **PRICING Staff purpose**, database audience `PRICING` and fixed
JWT audience `argopost-local-pricing-staff`, with the current Staff key ring/issuer
and RS256 validator. No new issuer, key provider, password/session engine or
Customer/ordinary IAM conversion. This adds a purpose; it does not union contexts.

Browser endpoints `/api/v1/pricing-auth/{csrf,login,refresh,logout,me}` and
`/api/v1/pricing-auth/invitations/accept` reuse current Staff browser transport,
exact trusted Origin, purpose-specific `__Host-argopost.pricing.csrf` and
`__Host-argopost.pricing.refresh` cookies, existing CSRF binding/challenge and strict
single-flight rotating refresh. Access<=900s, absolute28800s, idle1800s; no grace.
Login uses `{email,password}`; invitation uses existing `{proofId,token,password}`
and `Idempotency-Key`; response/error shapes reuse Staff auth with Pricing purpose.
No pricing cookie/token is accepted by Customer/SUPPORT/OPS/SYSTEM endpoints.

Default flag `identity.pricing-publication.enabled=false`; explicit environment
`identity.pricing-publication.environment=LOCAL|TEST`. Enabling requires
identity/customer/postgres, LOCAL/TEST, SANDBOX, same bound database/Realm, trusted
direct HTTPS and no forwarded-header trust; missing prerequisites fail closed.
No production activation, real account seed or live SQL fixture acceptance.

The change requires a bounded amendment to ADR-0009/0019/0021's purpose/transport,
provisioning/target exclusions and fixed audience/schema constraints. M0-v1 approval
for Courier + Network/Staff does not by itself manufacture Pricing authority.

## 3. Public callback port for Nam

Owning module: Identity. Exact public file:
`app/backend/src/main/java/com/elogistic/backend/identity/api/pricing/PricingPublicationAdmission.java`.

```java
public interface PricingPublicationAdmission {
    enum Permission { TARIFF_PROPOSE, TARIFF_DRAFT, TARIFF_PUBLISH }
    record Scope(String serviceCode, String datasetVersion,
                 String originCode, String destinationCode) {}
    record ScopedPermission(Scope scope, Permission permission, long version) {}
    interface Context {
        UUID accountId();
        UUID sessionId();
        String environment();
        String permissionVersion();
        Set<ScopedPermission> permissions();
        void requireCurrent();
        void require(Scope scope, Permission permission);
        void meaningfulAction();
    }
    <T> T execute(String encodedAccess, UUID requestId,
                  Function<Context,T> work);
    void requireCurrent(Context context);
    void requireCurrent(Context context, Object physicalTransactionResource);
}
```

A JDBC owning adapter also calls
`admission.requireCurrent(context, TransactionSynchronizationManager.getResource(ownDataSource))`
inside the callback. Identity checks the exact bound resource object; a separately
configured DataSource/connection is not the same physical transaction. One-argument
validation alone does not attest the owning adapter's connection.

The record Scope is a value, never authority. Context is an issuer-owned object,
valid only inside its callback on its exact physical DataSource/transaction.
Constructed/copied/escaped Contexts, nested admission, transaction suspension,
resource replacement, expiry, purpose mismatch and stale/revoked grants deny.

The adapter starts/owns the transaction; Pricing joins that same physical
transaction through its public application/adapter ports. Pricing must resolve
the persisted target's canonical scope, call `require(scope,permission)` before
emitting protected data or changing it, and call `requireCurrent` after work.
Do not use a client body role/amount/service claim to replace persisted target
validation. Identity rechecks authority at the callback boundary and before commit.

Permission mapping is explicit persisted capability, not a job label:

| Profile | Allowed issued capability | Cannot infer |
|---|---|---|
| R28 | TARIFF_DRAFT, TARIFF_PUBLISH in granted exact scopes | other service/route/Realm or Finance authority |
| R29 | TARIFF_PROPOSE only | draft/publish from proposal or Admin READ |
| R25 | only explicitly issued/delegated capabilities under existing R25 policy | implicit superuser or rights removed by this package |

For M0, scope references ROAD_STANDARD/ARGO-SIM-COVERAGE-1 and the four approved
canonical routes; this is pilot scope, not a permanent product limit. Future
services need real canonical resource registration and explicit grants.
The controlled issuer binds one R25/R28/R29 capability profile per new Pricing
principal; profiles cannot be mixed, including after revocation, to turn an R29
proposal principal into a publisher. Every capability still needs its explicit
operation and exact scope; the profile itself is never a runtime permit.
The current pilot tariff is service-wide across the four directed routes.
An owning global draft/publication command must resolve **all affected persisted
canonical scopes** and require DRAFT/PUBLISH for every one. A grant for one route
cannot change prices for the others. Workflow may map this callback into a
Pricing-owned Access port, preserving module direction and all snapshot rules.
No wildcard, prefix/region inheritance, body-selected actor, claims-only grant,
machine principal, Admin-read fallback or cached forever permit.

## 4. Provision, activation, grant and revoke producer

1. A controlled LOCAL/TEST provisioner creates a **new** PRICING principal and
   protected STAFF_INV invitation with existing Identity proof/outbox algorithms.
   A new NOLOGIN operator role has no runtime membership and no PUBLIC EXECUTE.
   Existing SUPPORT/OPERATIONS operators cannot provision Pricing implicitly.
2. Actual sandbox SMTP proof and invitation acceptance activate the verified
   principal. Provisioning does not grant publication. No direct state/password/
   proof/capability INSERT is acceptance evidence.
3. The controlled issuer grants explicit profile + exact service/dataset/route
   capability, effective interval and monotonic version with reason, operation ID,
   immutable audit and bound receipt. It validates the canonical reference registry
   via an owner-approved public predicate/port, not private Merchant DML.
4. Issuance cannot exceed issuer's controlled Realm/scope/delegation; no self-grant
   or changing Customer/Admin/IAM purpose. Runtime Staff cannot become the issuer.
5. Revoke is terminal, audited and idempotent, retains history, bumps security
   version and revokes affected Pricing sessions in the same physical transaction.
   A later grant has a new ID; old sessions/receipts do not restore authority.

New protected capability table belongs to Identity, with account/permission/exact
scope keys, ACTIVE/REVOKED state, effectiveFrom/effectiveTo, version and immutable
issuer/operation/audit provenance. Staff purpose remains immutable/exclusive and
never uses ordinary identity.account_grant to bypass Staff exclusions.

Only new migrations, no historical bytes changed. Fixed audience columns must
support PRICING7chars; existing browser values remain unchanged. A matching new
namespace/proof/receipt evidence branch is mandatory. Operator DataSources/roles
never become runtime beans. No default account or grant seed.

Architecture: Workflow composes the callback and Pricing owner commands. If a
Pricing adapter needs direct owner verification of Context, add only the exact
public PricingPublicationAdmission type/nested types to the architecture policy;
no broad Identity dependency or internal-package import. Canonical service/route
validation remains an owner public port/predicate, not cross-domain private SQL.

## 5. Transaction and error contract

- Lock order: Identity population/administration → ordered affected accounts →
  session → capability rows in stable order → Pricing owning resources/receipts.
  Revoke/provision use the same protocol. A command serialized before revoke can
  commit; one obtaining authority afterward denies, including receipt replay.
- Callback admission, mandatory read audit, owning mutation/audit/receipt/outbox
  are atomic. No network call in the transaction; delivery occurs after commit.
- `permissionVersion` binds account authVersion and the admitted current scoped
  capability versions. It is a snapshot identifier, not a portable bearer permit.
- Refresh/me/permission polling do not extend idle. Only explicit actual business
  user action records meaningful activity under existing rules.
- Wrong/expired/revoked audience/account/session:401 `SESSION_INVALID`.
  Current principal without operation:403 `AUTHORITY_REQUIRED`.
  Out-of-scope protected resource:404 `RESOURCE_NOT_FOUND` before disclosure.
  Dependency/binding/audit failure:503 `SERVICE_UNAVAILABLE`, never empty/allow.
  Malformed400, stale412, missing precondition428, conflict409 and rate429 keep
  existing operation semantics. No token/password/proof/raw exception in evidence.

## 6. Validation and handoff boundary

| Case | Required real producer result |
|---|---|
| R28-A01 | Provision→SMTP invitation→activation→Pricing login; no automatic publication capability |
| R28-A02 | Explicit scope grant → callback DRAFT/PUBLISH accepts own exact scope; R29 publish, Customer/Admin-read/IAM/OPS tokens and foreign scope deny |
| R28-A03 | Current account/session/grant expiry/revocation/version checked before read/replay and through commit; copied/escaped/suspended Context denied |
| R28-A04 | Concurrent revoke linearizes; audit/receipt faults roll back capability/session changes; raw DML/foreign runtime/operator membership denied |
| R28-A05 | Fresh+upgrade/checksum, architecture negatives, real owned HTTPS/PG18/SMTP, required CI + normal merge + integrated verification |

Nam plugs the public port into its own draft/publish transaction, retains all
tariff/quote/Finance invariants and proves actual publish→new Quote + historical
Quote consumption. A producer test callback is not tariff publication acceptance.
Identity does not write tariff/quote/ledger facts or mark PRC-01.a DONE.

Owner decision: **“Chốt R28 LOCAL/TEST, triển khai producer”**. Technical choice2
is accepted; source/test implementation is now authorized, not already complete.
Actual producer/runtime/CI/merge evidence remains required. No further approval
of this same bounded choice or the four Pricing business decisions is requested.

## 7. Producer composition and consumer handoff

`ProductionPricingConfiguration` exposes `PricingPublicationAdmission` and qualified
`StaffRequestContext("pricingRequests")`. The `/api/v1/pricing-operations/**` filter
authenticates the fixed purpose and verifies TLS/Origin/CSRF only. Each owning
controller must enter the callback and call `require` with the **persisted target**
scope; successful transport authentication never means publication permission.
No tariff command/controller is supplied by this Identity increment.

`Context` is issuer-owned; `admission.requireCurrent(context)` also rejects an
implementation created by a caller. `PricingPublicationAdmission.Failure` exposes
only `SESSION_INVALID`, `AUTHORITY_REQUIRED`, `RESOURCE_NOT_FOUND` or
`SERVICE_UNAVAILABLE`; translate to the statuses in section5 at the owning HTTP
boundary. Scope construction failures are malformed400, not an inferred permission.

Controlled offline composition uses `LocalSupportStaffProvisioner.pricing` with
an independently authorized `elogistics_local_pricing_operator` DataSource and the
existing configured `InvitationProtection`. `LocalPricingCapabilityProvisioner`
accepts typed `Grant`/`Revoke` commands and returns bound immutable receipts.
Neither operator DataSource nor provisioner is a runtime bean. Existing runtime
credentials cannot issue capabilities or become this operator.

Pricing delivery uses the existing protected outbox/worker and configured sandbox
SMTP. The private email carries proofId/token for the configured LOCAL/TEST API
client to call the accepted invitation endpoint and choose its own password. It
does not link to an unimplemented Pricing UI; a complete publisher UI remains
with the Pricing consumer. Never copy mail/token/password into shared evidence.
