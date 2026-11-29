# D7 ordinary IAM operations read — review only

Owner approved D7A–D7C on2026-11-27, recorded in
[ADR0023](../../docs/architecture/decisions/ADR-0023-ordinary-iam-operations-read.md).
[Accepted OpenAPI](../openapi/admin-iam-operations.yaml) freezes the exact reviewed
paths/schemas. Runtime source/test verification is recorded separately in the
[implementation evidence](../../docs/implementation/admin-personnel-security-v1.md).
[Review packet](../../docs/implementation/admin-iam-operations-read.local-test.proposed.md)
defines D7A authority/transaction, D7B two exact GETs/closed DTOs/read audits and
D7C bounded Local/Test UI. [OpenAPI proposal](../../docs/implementation/admin-iam-operations-read.contract.proposed.json)
is intentionally outside accepted `contracts/openapi`.

Source is existing ordinary IAM invitation outbox plus the current actor's four
administration events on a currently manageable ordinary target. Not global
queue health, email delivery confirmation, other-actor audit, session history,
raw reason, credential/provider configuration or Staff directory authorization.
Both reads require the same exact current SYSTEM IAM admission; restricted target
and immutable read audit fit current account FKs. New flag defaults off; physical
Admin Local/Test binding and strict TLS are required. No new schema/ACL/grants.

Run from the repository root:

```powershell
node contracts/iam-operations-review/validate.mjs
```

Uses existing pinned Ajv8.20.0/ajv-formats3.0.1 from API-client dependencies, no
package installs or lockfile changes. No HTTP/DB/child process/runtime writes.
Checks exact routes/auth/error headers, strict schemas, positive/negative DTO
fixtures, extra-field/PII rejection,12 policy mutation controls, local links and
the unchanged accepted Identity contract fingerprint. Latest114 checks/9 schemas/
7 links PASS were **PROPOSAL_CONTRACT_ONLY_NOT_RUNTIME** before approval. Current
validator also compares accepted paths/schemas and checks the packet's new links;
its result is **CONTRACT_ONLY_NOT_RUNTIME** (current127 checks after evidence links,
12 mutation controls/9 schemas/11 links). Canonical timestamps,
relative temporal invariants, target/current authority, SQL privacy, transaction
rollback, paging and actual PG/HTTPS remain implementation gates after approval.

One intermediate validation caught missing explicit integer type on a conditional
minimum; fixed the schema and reran strict validation without relaxing Ajv.
No proposal result promotes full menu6–9, Spec027 or platform acceptance.
