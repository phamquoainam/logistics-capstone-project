# Local Native HTTPS test trust

This is tooling for the existing synchronous `ReleasedCompletionCohortConsumer`
and owning `CourierCompletionCustomerNativeHttpsRuntime` Host, under the
[Platform disposition](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7457076688)
and [Host contract](https://github.com/phamquoainam/logistics-capstone-project/pull/132#issuecomment-7468790691).
It does not activate a target or issue authority. Normal system trust remains the
application default. There is no test certificate in Git.

`app.config.js` registers the Expo plugin even when disabled. Prebuild generates
only a `src/debug` manifest reference, XML and public leaf PEM. The leaf applies
to exact `localhost` and `127.0.0.1`, without subdomains or an app-wide debug
anchor. Existing debug/Metro cleartext behavior is preserved verbatim; the
business API client still requires HTTPS. Main and Release receive no reference
or certificate. A disabled or invalid next prebuild removes only this plugin's
old debug outputs. An unrelated trust configuration is rejected, not replaced.

## Descriptor adapter

The following consumer field names implement the published Host semantics;
confirm/map them against Nam's actual exporter before claiming integration.
Descriptor and PEM are private local inputs. The public descriptor must not
contain passwords, tokens, private keys or cohort identifiers.

| Field | Required value |
| --- | --- |
| `schemaVersion` | `1` |
| `phase` | `READY`; unknown, PREPARED and CLOSED deny |
| `environment` | `LOCAL` or `TEST` |
| `mode` | `SOURCE_TEST` or `FULL_JAR` |
| `origin` | Exact `https://127.0.0.1:<explicit-port>`, no path or query |
| `certificatePemPath` | Absolute regular-file path to one public leaf PEM |
| `certificateDerSha256` | Lowercase hex SHA256 of DER, **not** browser SPKI |
| `certificateNotBefore`, `certificateNotAfter` | Actual UTC certificate timestamps |
| `authorityExpiresAt` | Actual callback/cohort grant deadline, no later than certificate expiry |
| `sourceSha` | Exact producer Git SHA, separately bound by the caller |
| `helperSha256` | Exact owning Host helper SHA256, separately bound by the caller |
| `jarSha256` | Required only for FULL_JAR; separately bound by the caller |

The certificate must match the existing helper: self-signed RSA3072 serverAuth,
exact SAN `localhost` + `127.0.0.1`, one-day validity. Time, phase, source/helper,
mode/JAR, PEM, DER and SAN mismatches deny. Validation never returns private
descriptor fields or embeds the descriptor in Expo's public app config.

Enable only through explicit local environment inputs:

```text
ARGOPOST_NATIVE_TEST_TRUST=1
ARGOPOST_NATIVE_TEST_DESCRIPTOR=<absolute owned READY descriptor path>
ARGOPOST_NATIVE_TEST_SOURCE_SHA=<verified producer Git SHA>
ARGOPOST_NATIVE_TEST_HELPER_SHA256=<verified owning helper SHA256>
ARGOPOST_NATIVE_TEST_JAR_SHA256=<verified JAR SHA256, FULL_JAR only>
```

Run the existing local `expo prebuild --platform android --no-install` and
assembleDebug tooling. EAS/cloud activation is denied. With no inputs the plugin
is disabled. Partial inputs are errors. Do not commit generated native files or
PEM/descriptor material. `npm run test:native-trust` uses temporary certificates
from JDK keytool; those tests prove consumer validation and generated-file scope,
not a live Host, actual Android TLS handshake or business acceptance.

## Runtime boundary

The build does **not** prove the Host is alive, and a certificate's one-day
validity does **not** extend callback/grant lifetime. The device controller must
re-read the original READY descriptor with `readReadyDescriptor` before install,
connection and any credential/action step, and stop on CLOSED/expiry/mismatch.
It must verify the installed APK's debug trust leaf matches that descriptor.
An old installed APK or cached descriptor is not authority. Use only the original
live callback, original records and four registered Native routes; never run a
second completion over records already delivered by the default consumer.

An adb reverse on the exact owned serial/port preserves the descriptor's
`127.0.0.1` origin and normal hostname checks. No global/user CA installation,
trust-all, LAN listener, `10.0.2.2` origin substitution or new IAM/storage grant is
part of this tooling. Native wrong-certificate/hostname, expired/CLOSED input,
actual camera/POD/real AV, same-record API/PG and Customer acceptance remain
runtime requirements. Keep exact readiness limits in the handoff.
