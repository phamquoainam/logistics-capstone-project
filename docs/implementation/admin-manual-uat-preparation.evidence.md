# Admin manual UAT — preparation evidence

2026-11-28. **OWNED_SANDBOX_PREPARED / OWNER_MANUAL_UAT_PENDING**.
Task: continue the agreed next step after combined core6–9 regression, following
North Star, Admin Full DOCX and approved D4/D7/D8/D9 boundaries. No new business
API, permission, role, schema, notification category, provider or authority engine.

## Prepared outcome

An owned synthetic sandbox is running, separate from both existing IAM/Staff
previews. It is test tooling for manual observation, not a deployment/acceptance
claim. [Launcher](../../scripts/dev/admin-uat.ps1),
[Compose overlay](../../infra/compose/admin-uat.yaml),
[user steps](../runbooks/admin-manual-uat.md),
[blank manual checklist](../quality/admin-core-manual-uat.md).

- Project: `argopost-admin-uat-91602e2d6fc0`.
- Admin: `https://127.0.0.1:21443/admin/login`.
- Staff: `https://127.0.0.1:21443/staff/login`.
- SMTP loopback test inbox: `http://127.0.0.1:21025`.
- Metadata: `.demo/admin-uat/current/instance.json`, with no credentials.
- Dedicated image `argopost-admin-uat:local`, identity
  `sha256:27039abe900d4bc59e64ee4c6ab1f80f7840354c1f646c0ee0ade8dc664bdf71`.

Initial preparation checkpoint (superseded by the recipient/assisted records below):
the observed app, PostgreSQL and inbox containers are healthy. Root and Staff
remain **PENDING_ACTIVATION**; Realm activation and Technical invitation have not
been requested. No invitation has been consumed, password chosen/seeded or
verification performed for the user. Root/Staff verification and password choice
belong to the recipient, using the new sandbox's actual email links. The existing
offline activation command continues to enforce its canonical prerequisites.

## Focused verification executed

All checks below ran on a separate disposable probe before the handoff sandbox:

- PowerShell parser and Compose configuration passed. New-session `config` did
  not write an instance marker. Image built from the unchanged application source
  using the existing pinned Dockerfile; only a separate UAT tag was introduced.
- Fresh `up` and `info`: Root/Staff invitations pending; explicit ports21843/21825
  and an owned project isolated from preview metadata and volumes.
- Four denials passed: Technical invitation before Root/Realm activation,
  canonical activation before Root verification, changing persisted ports and
  cleanup without the explicit data-removal flag. Pending accounts and metadata
  remained unchanged.
- Two ownership guards passed: a marker pointing to an existing IAM project was
  rejected, and a changed-image marker could not implicitly upgrade/restart.
  Only probe metadata was temporarily changed and restored for these checks.
- Real `stop`→`up` preserved instance, Root username, Staff UUID and both pending
  activation states. No new password or duplicate identities were created.
- Cleanup removed exactly the owned probe and volumes, retired its metadata and
  rejected implicit recreation of that retired session. Probe project was
  `argopost-admin-uat-9563ea96e2c4`, session `probe-168ec790d5`.
- Real HTTPS with the fixture CA and hostname validation passed; wrong hostname
  was denied. Anonymous users/configuration/notifications APIs returned401
  SESSION_INVALID with no-store. Both genuine invitation emails were found in
  the owned mailbox without opening activation pages or consuming proofs.
- Edge headless opened both real login pages with SPKI-limited fixture trust,
  `ignoreHTTPSErrors=false` and empty local/session storage. No API interception,
  trust-all TLS, login credential or generated user password was used.
- The same public-page/TLS/mail/anonymous checks passed on the handoff sandbox
  at21443/21025. Final Root and Staff remain pending; environment is available
  for the recipient's manual steps, not marked accepted.

Artifacts under `.demo/menu6-review/manual-uat-preparation-20261128/` include
`safe-denials.json`, `safe-resume.json`, `safe-cleanup.json`,
`safe-probe-public.json`, `safe-manual-public.json`, snapshot files and private
command logs. Public certs and fixture metadata are ignored artifacts. No secret
or activation link is copied into this document.

## Preservation and reuse

The earlier combined core evidence covers150 backend tests,39 frontend units,
69 intercepted UI cases and two Docker verifiers. All **1,040 files** in that
source checkpoint remain byte-identical; this task only adds launcher/overlay/
manual-checklist documentation. North Star requires change-based verification,
so those unchanged application/backend/browser suites were not rerun needlessly.
Today's focused checks validate the new launcher and its actual owned sandbox.

Both previous preview ID/image/status/startedAt snapshots matched before/after;
they remain stopped as observed, without rebuild/restart or credential/grant/
mailbox/database modification. Only the new handoff sandbox is retained for the
user; the separate probe has been removed. No S3/AWS operation, commit, push,
merge, full CI or Production rollout was performed.

## Unfinished manual acceptance and dependency

The recipient must verify Root/Staff, choose passwords and execute the checklist;
all manual cases remain NOT_RUN or BLOCKED. Do not copy automated PASS into these
rows. `LOCAL_UAT_READY`, full Spec027/028 and full portal/platform acceptance are
not claimed.

Merchant/D9 manual cases need their own canonical application/policy/evidence and
dedicated reviewer/decider target. This IAM/Staff sandbox deliberately has no such
source. Domain owners: Merchant and Identity; consumer: Admin work/notifications/
audit. Existing native Merchant evidence remains valid, but does not create a
manual target. Next smallest step is the recipient's Root verification and first
IAM provision→invitation→own audit→account/logout UAT journey in this sandbox.

## Follow-up checkpoint — recipient verification observed (2026-11-28)

On the same prepared instance, info now observes both Root and Staff ACTIVE.
The agent then executed the existing canonical Realm activation successfully and
created the dedicated Technical invitation through the approved D8 operator.
Metadata is now realmActivated=true and technicalInvitation=REQUESTED. The new
invitation is present for d8-technical@example.invalid in the owned local inbox.
No existing password was read/reset, no activation URL consumed and no Technical
password chosen by the agent. The earlier pending-state evidence remains a
historical preparation checkpoint, not the current account state.

No second invitation was requested; no Technical/Merchant grant was attached to
Root or Staff. Manual login/lookup/source behavior was not observed in this step,
so checklist rows are PARTIAL or invitation-ready, not accepted. The next required
human step is Technical invitation verification/password choice, followed by D8
read→health→profile/logout on that separate actor. Safe metadata receipt:
`.demo/menu6-review/manual-uat-preparation-20261128/safe-technical-invitation.json`.

## Assisted Technical browser observation (2026-11-28)

Recipient completed activation and sign-in themselves; agent observed live LOCAL
Technical identity. Assisted actions verified D8 eight flags, owner/search/empty
filters, refresh retaining startup timestamp, keyboard table focus and health
refresh with explicit missing telemetry. The live account route correctly denied
Technical My Queue and Merchant assignment Notifications in the UI. No backend
mutation, schema/permission change or secret extraction occurred.

The next Profile/logout actions were interrupted by loss of browser access. Tab
handles were gone, browser inventory was unavailable, and one reset plus native
fallback did not recover access. No successful Profile/logout was observed; it
is not recorded as PASS. Checklist UAT-09/10/14 records only partial observed
branches, and manual/full acceptance remains pending. Prior pending/activation
snapshots above are historical; they are not the current Technical login state.

## Read-only resume readiness — 2026-11-28 13:26 UTC+07:00

Current project/image match the prepared target above. App, PostgreSQL and inbox
are healthy; canonical operator info reports Root/Staff ACTIVE. No new invitation,
activation, restart, password operation or grant change was made. All1,040 source
fingerprints and the Admin Full DOCX hash match the existing verified baseline.

With the sandbox certificate explicitly trusted and hostname validation enabled,
Admin/Staff login documents returned200. Anonymous configuration/users/notifications
API reads returned401/SESSION_INVALID with Cache-Control:no-store. The first
request was blocked by the execution sandbox (EACCES); the authorized local-network
retry passed without changing TLS/auth guards. No cookies/tokens or mailbox
messages were read. This is a server check, not browser or authenticated UAT.

Browser inventory still reports local access unavailable for this chat. No further
native capture retry was attempted. Profile/logout remain NOT_OBSERVED and owner
acceptance PENDING. The runbook now resumes directly at those steps instead of
asking the already activated Technical recipient to repeat activation.
Safe receipt: `.demo/menu6-review/manual-uat-preparation-20261128/safe-resume-readiness.json`.


## Assisted Technical Profile and logout completion — 2026-11-28

Native Chrome was available again. The authenticated Technical profile showed
only `ADMIN_DASHBOARD_READ` and `ADMIN_TECHNICAL_READ` under SYSTEM, LOCAL; the
UI profile did not expose email. Logout redirected to `/admin/login`, and a fresh
navigation to `/admin/account?tab=profile` again resolved to login. This closes
the previously missing manual D8 Profile/logout observation and updates UAT-10.
UAT-09 IAM denial and UAT-14 mobile remain partial; Merchant target remains blocked.
No credential/token was read, no grant/runtime/source change occurred.
