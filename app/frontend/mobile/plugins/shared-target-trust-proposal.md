# Proposed bounded shared-target Native trust

Status: proposed contract, not activated. This does not change the existing
SourceTest validator or authorize starting/applying the shared target.

Requested by [Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7480687799),
with [Hoang's Platform disposition](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7457076688).
The existing SourceTest profile accepts a self-signed one-day leaf with exactly
two loopback SANs. The existing shared Web uses a CA-issued 90-day leaf with
additional SANs. Replacing certificates or relaxing SourceTest is unnecessary.

## Exact proposed policy delta

Add a separate, explicit default-OFF `SHARED_TARGET` LOCAL/TEST Android **debug**
profile. It accepts only the pre-existing verified public target CA and leaf:

| Binding | Public DER SHA256 reported by the owning read-only preflight |
| --- | --- |
| Target CA | `55bd6d89849b79cf93b85469f2632f7708316570505621631de0cb6ed191477e` |
| Target leaf | `13de858ca4fc28b6b97a3afa156dfb1e59ef306d751dbae912ce386ca29a5703` |

No hardcoded issuer or endpoint enters product logic. The independently verified
public values are private operator inputs bound to one build. Both certificates
must have valid signatures and validity intervals, RSA3072; the leaf must be
non-CA and permit serverAuth. Verify its chain against that exact CA and its SAN
against the exact requested `localhost` or `127.0.0.1` host. Additional existing
SANs do not expand trust or permitted endpoints. Do not create/rotate issuers,
keys or certificates, install global/user CAs, or expose LAN/subdomains.

Build inputs freeze exact origin (including port), producer source SHA, full JAR
digest, exporter/helper digest, public CA and leaf DER digests. PREPARED permits
build/configuration only. Runtime requires genuine READY with the original finite
target-authority expiry, installed APK digest and the same frozen build bindings.
Recheck before credential/action steps; CLOSED/expiry/mismatch denies immediately.
Certificate lifetime does not create or extend a target lease.

CA trust and a descriptor comparison alone are insufficient for leaf pinning.
The generated debug network client must perform normal chain/hostname validation
and enforce the **exact leaf DER at the actual TLS connection**, rejecting another
leaf from the same CA, including a reissued certificate using the same leaf key.
Preserve normal system trust for unrelated hosts and existing Metro policy.
Main/Release have no added trust anchor, client override, certificate or policy.
No source generation is enabled until this trust-policy delta is accepted.

## Required verification and owner outputs

Triet owns the profile, fail-closed descriptor validation, generated debug-only
network binding and affected tests. Evidence must cover default OFF, bad/partial
inputs, wrong CA/leaf/host, same-CA wrong leaf (including same-key reissue), invalid
chain/serverAuth/key size/expiry, CLOSED/expired authority, source/JAR/build
mismatch, PREPARED runtime denial, and Release without test trust. Distinguish
component/handshake evidence from actual Android and shared business acceptance.

Nam supplies genuine public readiness/exporter bindings and the original finite
authority under the consolidated target proposal. Hoang supplies Platform/Network
compatibility feedback. Their technical handoffs do not issue authority.

This proposal grants no shared deployment, target start, grant/session/role/login,
DB ACL/EXECUTE/migration, application feature flag, private-key access or Production
activation. The separate target proposal retains its own exact scope. Both old
5743/19443 windows remain CLOSED. Keep existing WIP, shared volumes and data.
