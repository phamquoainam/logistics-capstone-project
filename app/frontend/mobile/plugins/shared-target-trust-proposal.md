# Bounded shared-target Native trust

Status: Owner approved the exact SOURCE/TEST LOCAL/TEST TLS delta on 07/12/2026,
following PR132/5b8e03ec. Implementation and isolated verification are authorized;
shared-target activation remains separate. This does not change the existing
SourceTest validator or authorize starting/applying the shared target.

Requested by [Nam](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7480687799),
with [Hoang's Platform disposition](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7457076688).
The existing SourceTest profile accepts a self-signed one-day leaf with exactly
two loopback SANs. The existing shared Web uses a CA-issued 90-day leaf with
additional SANs. Replacing certificates or relaxing SourceTest is unnecessary.

## Exact approved policy delta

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
Generation requires the explicit local profile inputs below; it remains OFF by
default. Source/Test approval creates no genuine runtime READY authority.

## Consumer contract and registration

`app.config.js` registers `withNativeSharedTrust.cjs` alongside the unchanged
SourceTest plugin. The two profiles cannot be enabled together. No inputs means
OFF; partial/cloud/unbound configuration denies. `nativeSharedTrust.cjs` exports
`bindingDigest`, `readBuildDescriptor`, `readReadyDescriptor`, and `runtimePayload`.

The independently verified build `expected` inputs are `origin`, `sourceSha`
(Backend producer), `clientSourceSha` (Mobile), `helperSha256`, `jarSha256`,
`caDerSha256`, and `certificateDerSha256`. The descriptor has `schemaVersion:1`,
`profile:SHARED_TARGET`, `environment:LOCAL|TEST`, `phase:PREPARED|READY`, those
bindings, `caPemPath`, `certificatePemPath`, actual UTC `certificateNotBefore` /
`certificateNotAfter`, and `buildBindingSha256:bindingDigest(descriptor)`.
PREPARED has no `apkSha256`, `authorityReceiptSha256` or `authorityExpiresAt`.
READY adds the actual APK SHA256, SHA256 of the genuine authority receipt and
the original authority expiry. Unknown fields (including credentials) deny.

Prebuild environment variables use `ARGOPOST_NATIVE_SHARED_` with suffixes
`TRUST=1`, `DESCRIPTOR`, `ORIGIN`, `SOURCE_SHA`, `CLIENT_SOURCE_SHA`, `HELPER_SHA256`,
`JAR_SHA256`, `CA_DER_SHA256`, `LEAF_DER_SHA256`. Run the existing local Expo
prebuild/development-build flow; EAS/cloud is denied. These inputs generate only
`src/debug` public CA/leaf/build resources, three Java classes and a nonexported
provider. Main/Release and system/Metro policy are untouched. Invalid/disabled
next prebuild removes only this plugin's owned outputs. Foreign policies and
symlinked material/output paths deny.

After the APK is built and its installed hash independently verified,
`readReadyDescriptor` also requires the previously captured `buildBindingSha256`,
`apkSha256`, `installedApkSha256`, `authorityReceiptSha256` and exact
`authorityExpiresAt` in `expected`. Only its validated result can be passed to
`runtimePayload`; PREPARED or a hand-constructed object cannot produce a payload.
The owning controller transfers this **public, seven-field** JSON atomically to
the authorized debug app's private `files/argopost-native-shared-ready.json` before
any credential/action step. It contains no PEM paths, business IDs or secrets.
Never issue READY from this tooling or invent authority/expiry to fill fields.

The generated debug provider initializes React Native's existing OkHttp factory,
retaining its cookie container/default hostname verifier/system trust. The
private CA is only used for the exact frozen loopback host/port and exact leaf
DER; normal PKIX/validity/serverAuth and hostname checks still apply. Each TLS
handshake and each request/response (including redirects, retries and pooled
connections) rechecks the private READY file, actual installed single-APK hash,
immutable build binding and original expiry. Redirects out of the selected
business origin and coalescing the private leaf to its additional SANs deny.
Other requests retain normal platform trust and Metro behavior. Split APKs deny
in this bounded debug profile.

The first fully valid original receipt+deadline is latched together under the
Native binding's lock; every subsequent check requires that exact pair, including
after its expiry. Different receipts, extended **or shortened** expiry cannot
renew/replace that context. Failed first reads latch nothing. The debug Gate also
creates `files/argopost-native-shared-original.json` once from that validated
snapshot, syncs it, and never updates it from READY. Every check loads this
separate original before the mutable READY payload, so restarting the app restores
the old issued pair rather than accepting an edited deadline. Malformed/partial,
foreign/symlinked or expired retained context denies; there is no automatic reset.

The controller must re-read genuine readiness before each install/connection/
credential/action step and mirror CLOSED or remove the private READY file at
closure; the Native gate immediately rejects missing/CLOSED/expired/mismatched
input. Independently verify installed build/resources and remove the payload at
cleanup. Neither an installed debug APK nor an old READY file extends IAM/current
business authority. Shared provisioning and canonical runtime API guards remain.

For an explicitly **separately authorized new window**, the owning controller
must close/revoke the old context, force-stop the app, inspect the bound old
context, remove the old READY **and** retained-original files through the existing
authorized debug-app mechanism, and independently verify the new genuine receipt,
original deadline and build/APK bindings with `readReadyDescriptor` before writing
its payload and relaunching. A READY edit, receipt substitution or ordinary restart
does not perform this transition. Cleanup removes both public context files. No
new issuer/key/HMAC or business privilege is introduced; app-private context
storage is not proof of independently issued authority.

## Required verification and owner outputs

Triet owns the profile, fail-closed descriptor validation, generated debug-only
network binding and affected tests. Evidence must cover default OFF, bad/partial
inputs, wrong CA/leaf/host, same-CA wrong leaf (including same-key reissue), invalid
chain/serverAuth/key size/expiry, CLOSED/expired authority, source/JAR/build
mismatch, PREPARED runtime denial, and Release without test trust. Distinguish
component/handshake evidence from actual Android and shared business acceptance.

The optional `native-shared/AndroidTrustExtensionCases.java` runner uses the
existing Android SDK javac/D8 and an owned read-only emulator. It runs the same
seven TLS cases and runtime-binding lifecycle checks on actual Android/Conscrypt,
then verifies Android's `X509TrustManagerExtensions` ordered chain and rejection
of same-CA wrong leaf/same-key reissue/wrong host/CLOSED. It is never generated
into the app. The fixture password can be read from a private fixture file via
the second runner argument, keeping it out of process arguments/environment.
API36 actual execution passed; device DEX hash matched the host build, fixture
keys/password were removed locally and on-device, emulator/isolated ADB exited,
and the original AVD config hash remained unchanged. This is Android TLS-engine
component evidence; installed app/provider/OkHttp activation with the actual
shared CA/leaf and genuine READY still needs authorized runtime verification.

Nam supplies genuine public readiness/exporter bindings and the original finite
authority under the consolidated target proposal. Hoang supplies Platform/Network
compatibility feedback. Their technical handoffs do not issue authority.

This SOURCE/TEST amendment grants no shared deployment, target start, grant/session/role/login,
DB ACL/EXECUTE/migration, application feature flag, private-key access or Production
activation. The separate target proposal retains its own exact scope. Both old
5743/19443 windows remain CLOSED. Keep existing WIP, shared volumes and data.
