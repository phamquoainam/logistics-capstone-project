# ADR-0020 — IAM invitation infrastructure503 and genuine HTTPS verification

Status: ACCEPTED FOR BOUNDED SOURCE/TEST IMPLEMENTATION, 2026-11-25.
Owner task: “tiếp tục làm mục 6”, following the explicit next-step recommendation
to close the invitation503 contract and verify the genuine HTTPS lifecycle.
This is a controlled, additive amendment to ADR-0019's remaining contract gate;
not an approval of live provisioning, broader grants or production deployment.

Exactly provisionIdentityAccount, resendIdentityInvitation and
acceptIdentityInvitation add response503 with the existing flat Error envelope,
code SERVICE_UNAVAILABLE only, required no-store and X-Request-Id. All existing
operations, request/success schemas, business statuses, auth/CSRF, version/key,
realm, receipt and transaction semantics remain unchanged. No default response,
new schema table, role, provider, credential channel or retry policy.

503 means a required storage/security/maintenance dependency could not establish
a trusted outcome; it is neither invalid credentials nor a verified rate limit.
Clients retain original POST key/body/If-Match for explicit receipt-based retry.
429/Retry-After stays reserved for confirmed quota. A response lost after commit
does not justify repeating effects under a new key.

Verify the additive contract with independent status/code inventories and mutation
controls. Verify existing production-path Spring configuration, current frontend,
real TLS certificate pin/hostname preflight, owned PostgreSQL and actual protected
SMTP loopback delivery in one browser lifecycle. Test-only mail access reads only
the synthetic inbox, never a forged activation state or mocked business endpoint.
No browser interception or trust-all TLS fallback is accepted as HTTPS evidence.

Acceptance/evidence is recorded after actual execution. This does not accept full
Feature002, ADM-12/15/23, parent menu6, live UAT or Production readiness.

Verification2026-11-26:550 contract checks/52 mutation controls PASS; exact additive
semantic comparison PASS. Backend86/86 PASS includes23 architecture checks and a
genuine Edge + Spring HTTPS + owned PG18 + protected SMTP lifecycle: create,
resend, reject old proof, activate, login, disable/revoke, reactivate and fresh
login. TLS preflight verifies the correct key/hostname and rejects a wrong hostname.
Focused report/inventory controls8/8 PASS. Full hosted CI/acceptance remain separate.
