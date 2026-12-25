# Demo-001 OpenAPI contract

**C-03 checkpoint:** actual HTTP conformance PASS for all11 operations against
owned PostgreSQL/backend: two27-test runs,108 responses each, zero mismatches.
[Wire evidence and limits](../../docs/implementation/d1-07-c03-wire-evidence.md).
The contract itself is unchanged; C-04–06 remain unexecuted.

[demo-001.yaml](demo-001.yaml) records exactly the eleven existing
`/api/demo/v1` HTTP operations under accepted DEC-29. C-01 final technical
acceptance PASS; the user's conditional authorization opened C-02, now verified
locally. [C-02 evidence](../../docs/implementation/d1-07-c02-sdk-evidence.md). This is
not a full production `/api/v1` design, a new response envelope or a runtime
backend change. Implicit framework HEAD/OPTIONS are not added business APIs.

Run from `packages/api-client` with Node24.13.0 / npm11.6.2:

```powershell
npm.cmd ci --no-audit --no-fund
npm.cmd run verify:c01
```

The server prefix is `/api/demo/v1`; each path is relative to that prefix.
Explicit operation security, `x-roles`, `x-ownership` and `x-idempotency` document
existing server enforcement. They do not authorize a caller. Protected requests
use the verified JWT and current database account; owner/actor identity is never
accepted from request bodies. Health is the existing constant local-demo status,
not database/cache/broker readiness.

Component examples and application-error examples are synthetic schema fixtures,
not live response captures or credentials. `accessToken`'s example deliberately
is not a signed token. Actual backend HTTP conformance remains C-03, including
Java normalization, UTF-16 character limits, password UTF-8 byte limits, Jackson
coercion, errors and idempotent replay. Request schemas describe canonical typed
values: DraftInput strings are trimmed before validation and its BigDecimal is
normalized; CancelInput is validated before its reason is trimmed. A raw padded
reference can be accepted after backend trimming even though it fails the
canonical reference pattern. No client-side input validator is installed here.

OAS3.1 nullable fields use JSON Schema types including `null`; no OAS3.0
`nullable` keyword. Only AccountView.merchantId and ShipmentEvent.reason are
nullable in current output records. Application/security errors remain flat
`{code,message}`; `default` deliberately makes no flat-JSON promise for generic
framework/proxy/unhandled failures. Operation-specific statuses/error components
distinguish public invalid-token failures, protected missing credentials, role
denial and unavailable merchant scope.

Source inventory scans production RestControllers and freezes their explicit
eleven method/path pairs. The same checker verifies the reviewed DTO field sets,
constraints, security matchers, schemas, statuses, headers and error examples.
It is a bounded source-drift guard, not a Java compiler or proof of runtime
serialization. Unsupported controller mapping syntax fails closed and needs
review. Negative fixtures use the same checker/Redocly/Ajv as positive fixtures.

Redocly uses `recommended-strict`. Only `info-license` is disabled: the repository
has no approved project license, and a license must not be invented to satisfy
publishing metadata. Structural/reference/operation/security/unused-component
checks stay enabled, and any reported error, warning or ignored problem fails.

See [C-01 evidence](../../docs/implementation/d1-07-c01-contract-evidence.md),
[slice design](../../specs/001-platform-foundation/slices/demo-contract-client/design.md)
and [tooling](../../packages/api-client/README.md). C-01 final technical review
accepted this bounded demo schema source; SDK output is derived from it.

## Finance Charges — bounded LOCAL/TEST consumer

[finance-charges.yaml](finance-charges.yaml) records the two actual GET-only
Finance owner operations in FIN-01.b, separately from the Demo-001 SDK contract.
It documents current native FINANCE admission, scope before paging, actual stored
Resource/physical transaction checks, immutable Booking fee read-back and minimal
no-store responses. [Accepted scope and source binding](../../specs/018-billing-ledger-fees-invoices/design.md#m1-finance-charges-consumer-api).
Identity owns auth, invitation, session and provisioning contracts; this file
does not define another issuer or enable the unfinished producer. No payment,
ledger, COD or Production behavior is implied. Strict Redocly validation and
source/schema field checks are component evidence, not genuine runtime acceptance.

## Finance Charges Identity — bounded LOCAL/TEST producer

[finance-charges-identity.yaml](finance-charges-identity.yaml) records the isolated
Finance browser session/invitation and current SYSTEM Workforce grant/revoke/receipt
surface under [ADR0028](../../docs/architecture/decisions/ADR-0028-local-finance-charges-identity.md).
[Producer contract](../finance-charges-authority/README.md) binds exact Organization,
Merchant facility plus owning Organization, and typed Personal/Business obligation
scopes to the same physical transaction. Initial genuine UAT grants only the two
preserved exact obligations. Identity owns this authority wire; the Charges GET
DTOs above remain Finance-owned. Source/component evidence does not mark the
unfinished integrated runtime, feature CI, merge or full M1 DONE.

## Linehaul incident reports — accepted source/test increment

[linehaul-incident-reports.yaml](linehaul-incident-reports.yaml) describes the five native Courier/Ops HTTP operations and references the closed [versioned wire schema](../linehaul-transfer/incident-report.schema.json). The [accepted contract](../linehaul-transfer/incident-report.md) binds V75 source-only reservation, exactly two finite actions, one private table and three closed Runtime EXECUTEs. This default-OFF Driver declaration increment has no authority to activate a target/window, change custody or claim full CUR-06 escalation/SLA/reroute completion.

## Physical Return — isolated SOURCE/TEST

[return-handover.yaml](return-handover.yaml) records the six default-off recipient
and Operations POSTs under approved a71542d5. Current selection and original-receipt
lookups are read-only; recipient confirmation precedes independent Station
completion. Existing current session/CSRF, dedicated recipient mandate, Orders
coverage/decision and exact physical resource checks remain mandatory. This
contract adds no target activation, grants or Production authority.
