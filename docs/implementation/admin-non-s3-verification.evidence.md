# Admin non-S3 verification —2026-11-29

Owner requested continuation of IAM filters, API authority/session and mobile
checks, explicitly deferring AWS/S3-dependent Merchant work. Existing approved
D4/D7/D8 verifiers run in new synthetic Docker projects. No production code,
accepted contract, permission, migration or user credential changed.

## Manual observations

Owner screenshot `codex-clipboard-3fe98049-e8c7-42c9-b07f-4c6c4f19cded.png`
shows the ordinary target audit route with Gửi lại lời mời filter and explicit
empty own-history state. The prior PROVISION row is cleared. Earlier screenshots
showed the positive PROVISION filter. Assisted Root security-history filtering
returned only two login rows. Full per-case limits are retained in the
[manual checklist](../quality/admin-core-manual-uat.md).

## Isolated fixture execution

The first fixture command:

```powershell
node scripts/dev/verify-staff-docker.mjs --owned-local-core-check
```

PASS: project `argopost-staff-check-9af30556397f`. Actual synthetic SMTP invitations,
activation and HTTPS login, PostgreSQL projections, ordinary provisioning and
IAM status/audit, disable/reactivate, own Profile/history and mobile390px.
Direct Staff requests to SYSTEM readers returned401; actor override on own
security history returned400; foreign targets404. Paused Staff list remains503.
Cookies retain their secure attributes; fixture pages have empty localStorage
and sessionStorage. These checks exercise fresh fixture sessions, not the user's
existing Root/ordinary/Staff credentials. No private token/proof is published.

Safe results under `.demo/menu6-review/argopost-staff-check-9af30556397f/`:
`safe-result.json`, `safe-account-result.json`, `safe-d7-result.json` and
`safe-cleanup.json`. Cleanup confirms fixture containers and volumes absent.

Second fixture command:

```powershell
node scripts/dev/verify-configuration-docker.mjs --owned-local-configuration-check
```

PASS: project `argopost-configuration-check-323b5916e9da`. Direct D8 API returned
403 for IAM Root and entry-only Admin,401 for Staff audience,400 for arbitrary
key query and401 for the former Technical token after UI logout. Dedicated
Technical read eight startup flags, refresh preserved the startup snapshot,
health/Profile/logout succeeded, keyboard table focus and390x844 overflow/storage
assertions passed. TLS trusted the fixture certificate and rejected a wrong host.
`safe-result.json` and `safe-cleanup.json` in that project's evidence directory
confirm success and absence of fixture containers/volumes.

## Evidence boundary

Read-only source fingerprint check matches all1,040 files of the existing core
regression baseline. The two prebuilt checker tags resolve to
`sha256:19dd879509ee7318fd2a50bd314ed5f6ceea04d567b5746aa07fef7bc3010e66`.
The preflight's port inspection returned no listener rows; its final PowerShell
exit code was1 for that no-result query, rather than a failing fixture test.
The first orchestration attempt used an unavailable JavaScript crypto global
and stopped before creating resources; the run was then initialized correctly.

This bounded batch is not a rerun of the15-gate core regression and is not full
manual UAT, Spec027/028 acceptance or Production readiness. Source/test checks
remain distinct from actual user-session API evidence. AWS/S3, Merchant target
enablement and Staff-list audit remain deferred/paused.

## Final bounded result

Both isolated verifier invocations passed with unchanged assertions. Snapshots
of existing IAM8443, Staff9443 and manual21443 container IDs/images/status/startedAt
match before/after. Both new projects' containers and volumes were removed.
All1,040 baseline fingerprints match. Bounded scan of15 selected safe-result/docs/
captured-log files against11 actual synthetic fixture secret values found none.
Private credentials/proofs and raw logs stay in ignored directories; this is not
an exhaustive repository/disk privacy audit. No unresolved selected test failure.

Aggregate safe receipt:
`.demo/menu6-review/non-s3-check-1795945223312-a344f581/safe-result.json`.
This closes the requested non-S3 source/test verification batch, including API
authority/logout/storage/mobile. The manual checklist retains the actual target's
partial cases and Owner-report limitations; no automated PASS is substituted for
unobserved manual branches or full Spec/portal acceptance.
