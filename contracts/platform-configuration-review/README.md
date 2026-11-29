# D8 proposal controls

Run from the repository root, using the pinned Node 24.13.0:

```powershell
node contracts/platform-configuration-review/validate.mjs
```

Uses the existing `packages/api-client` dependencies Ajv 8.20.0 / ajv-formats
3.0.1. No dependency installation, HTTP, database, runtime registration or writes.
Checks the [proposed packet](../../docs/implementation/admin-platform-configuration-read.local-test.proposed.md)
and [OpenAPI 3.1](../../docs/implementation/admin-platform-configuration-read.contract.proposed.json).

Strict schema fixtures cover closed fields, the eight ordered key/owner pairs,
booleans, Local/Test classification, unavailable coverage and safe errors.
Negative fixtures and mutations check that loosening auth/source/shape/methods
fails review controls. A separate fixture compares UTC instants at microsecond
precision: it illustrates the proposed cross-field invariant, not server code.
The OpenAPI schema cannot enforce environment binding, runtime admission,
snapshot immutability or timestamp ordering by itself.

A PASS remains **PROPOSAL_ONLY_NOT_RUNTIME** structural evidence. Owner approved
D8A–D8C on 2026-11-27; [ADR-0024](../../docs/architecture/decisions/ADR-0024-local-test-startup-configuration-read.md)
records acceptance. The validator also compares the accepted API paths/components
and policy metadata against the original reviewed proposal. It does not prove
runtime admission, implementation readiness or full ADM-13/BC350 acceptance.
