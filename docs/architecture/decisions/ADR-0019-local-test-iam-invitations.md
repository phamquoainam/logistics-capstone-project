# ADR-0019 — Bounded Local/Test ordinary IAM onboarding

Status: ACCEPTED FOR SOURCE/TEST IMPLEMENTATION, Owner 2026-11-25.
Authority: explicit approval of [D1–D3](../../implementation/admin-personnel-security-iam-onboarding.proposed.md).
This amendment supersedes ADR-0011/0012's uninstalled ordinary invitation boundary
only inside the existing physically bound isolated Admin Local/Test environment.
Historical evidence/acceptance in those ADRs is unchanged.

Use existing provision/resend/accept APIs and Application transactions. Only a
current exact IDENTITY_MANAGEMENT/IDENTITY/current ACTIVE SYSTEM realm may create
a new pending IAM account with that same explicit pair. No Staff/Carrier/Admin
READ grants, Realm activation/bootstrap, new schema/ACL or meaningful-activity
extension. Dedicated Admin/Root and Staff onboarding stay separate.

Ordinary delivery emits `v1.<proof UUID>.<canonical 32-byte base64url verifier>`
inside the existing opaque token field. Selector is never authority. Bare old
verifiers are rejected by the new HTTP admission; an authorized resend is required.
Do not bulk invalidate/rewrite old proofs, scan proofs, decrypt at HTTP admission,
add proofId to this wire request or assume old invitations expired.

Frontend route `/admin/iam/activate` scrubs a token-only fragment before session
restore, keeps secrets in memory, uses SYSTEM preauth CSRF and never auto logs in.
Current HTTPS/Origin, HMAC/AES-GCM, BCrypt, transaction/receipt/replay semantics and
PostgreSQL invitation/resend quota policies are reused.

`identity.iam-onboarding.enabled` and `.delivery-enabled` default false; sending
requires onboarding. Enabling requires identity/postgres, SANDBOX, LOCAL/TEST,
no forwarded trust, existing physical DB binding and externally configured keys.
Ordinary outbox excludes dedicated Admin/Root/Staff partitions. Maintenance runs
every second, at most ten100-row batches, even with sending off; issuance fails
closed if maintenance is unavailable/stale. Sending is at most ten claims/tick
with the existing3-attempt/30-second lease/retry policy and approved transport.

No real mailbox/account/realm or production deployment is authorized. Executed
tests, environmental limits and remaining acceptance gates must be recorded in
the [implementation evidence](../../implementation/admin-personnel-security-v1.md).

Implementation checkpoint2026-11-25: Backend137 PASS including23 architecture and
one real owned PG18/SMTP loopback scenario; frontend unit38 and Personnel11 +
activation2 browser fixtures PASS; focused report/inventory controls8 PASS. No
historical migration/OpenAPI bytes changed. Infrastructure503 remains an explicit
contract-review gap for the three operations; contract-only530 PASS does not close
it. Full fault/concurrency/HTTPS/CI and live acceptance remain open; this is not
SOURCE_CI_VERIFIED or a deployment authorization.

Bounded follow-up2026-11-26: [ADR-0020](ADR-0020-iam-invitation-unavailable-contract.md)
closes the three-operation503 modeling gap and records genuine HTTPS browser/PG/
SMTP verification. Earlier checkpoint statements above remain historical; full
Feature002/menu6/CI/live acceptance is still not implied.
