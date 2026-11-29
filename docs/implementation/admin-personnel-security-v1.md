# Mục 6 Nhân sự và Bảo mật

**Latest Owner direction2026-11-27:** prioritize a working core across menus6–9
before completing each menu's advanced functions. This supersedes the earlier
menu6-first completion order, not existing security/contract controls. See
**Core delivery across menus6–9** below. Full menu/spec acceptance remains separate.

Owner task 2026-11-25: implement parent menu 6 (ADM-12, ADM-15, ADM-23),
on branch `feature/admin-personnel-security`. Scope is source/test; no live
provisioning, grants, database migration, deployment or publication.

Current checkpoint: Owner approved D1–D3 on2026-11-25 and ordinary IAM onboarding
is implemented for isolated Local/Test SOURCE/TEST. See **Approved IAM onboarding
implementation** below for current code/evidence and remaining gates. Earlier
frontend-only statements/counts describe their historical checkpoints.
Latest2026-11-26: invitation503 contract and genuine HTTPS lifecycle now verified;
see **IAM contract and genuine HTTPS closure** below. Full menu acceptance stays open.
Subsequent runtime direction from Owner/lead: PostgreSQL, Amazon S3 for images,
application services entirely on Docker Engine in Docker Desktop. Existing host
Node/JVM verification does not claim Docker application readiness. The later
Local Docker preview section records the bounded packaging and missing S3 configuration.

## First task and implementation boundary

First missing task: ADM-12 frontend for the already accepted SYSTEM IAM APIs
in `contracts/openapi/identity-access.yaml` and `ProductionIdentityReads`.
Reuse the existing SYSTEM browser session, HTTPS, locking and current `/auth/me`.
Only the exact `IDENTITY_MANAGEMENT` grant from that response opens the workspace.
Dedicated Admin READ, Customer and SUPPORT identities do not acquire IAM authority.

Files: `admin/session.ts` adds bounded readers/lifecycle commands; new
`admin/identity-data.ts` and `admin/PersonnelSecurity.tsx` provide validated
responses and the UI. Existing Admin routing and InternalShell expose this
separate capability. Tests cover parsing, authorization, lost responses,
stale versions, pagination and UI recovery. No Backend contract/DDL changes.

| Capability | Classification | Outcome / limit |
|---|---|---|
| SYSTEM IAM directory/detail | MISSING_APPROVED | Existing scoped `/admin/users`, cursor pagination; not an all-company Staff directory |
| Roles/scopes | MISSING_APPROVED | Read the existing catalogs; no invented R28–R32 mappings or broader grants |
| Disable/reactivate | MISSING_APPROVED | Existing APIs, required reason/version/key, no automatic retry; self/last-admin guards stay on Backend |
| Provisioning/invitations | LOCAL_TEST_HTTPS_VERIFIED | ADR-0019/0020 implement and verify ordinary same-realm IAM provision/resend/accept, protected sender/maintenance, declared infrastructure503 and genuine HTTPS browser lifecycle. Default off, physical binding required. Full acceptance remains open; broad Staff provisioning remains BLOCKED_CONTRACT. |
| Staff employment/Station/Hub assignments | BLOCKED_CONTRACT | Separate source-owner APIs/permission review required |
| Security incidents / privileged reviews | BLOCKED_CONTRACT | No accepted incident reader, incident workflow, recertification or MFA/step-up management API |
| Privacy/retention/legal hold | BLOCKED_CONTRACT | ADM-23 remains proposed; no retention period, disclosure/deletion policy or mutation contract is invented |

## Acceptance scenarios

- IAM-only authenticated account can read directory/detail/catalogs without a
  Dashboard grant or a request to the Carrier Dashboard data API.
- Admin READ cannot list or mutate IAM accounts by direct URL; changing the UI
  or a role label creates no Backend privilege.
- Keep server cursor pagination; local search is labelled as searching the
  current page, never a global count or server-side directory search.
- Reject unknown response fields, duplicate identities/grants, malformed IDs,
  missing ETags/version bindings and foreign detail/command responses.
- Writes require a fresh detail version, reason and a stable UUID operation key.
  Network loss, 503 or malformed success retains the exact request for explicit
  retry; reading matching state alone is not proof that this command committed.
- Stale/conflicting/last-admin/self-management denial does not show success.
  Changed account, page, tab, logout or authority invalidates displayed private data.
- Unavailable modules expose their dependencies and no fake incident counts,
  retention periods, security-health results or enabled action buttons.

## Tasks and evidence

- [x] Inspect canonical contracts and create the feature branch.
- [x] Implement existing-contract directory, catalog and lifecycle UI.
- [x] Run impacted unit/UI tests, lint, typecheck and both builds.
- [x] Record exact results and remaining real Backend/PG/HTTPS integration gates.

Full parent-menu acceptance needs the blocked contracts and genuine isolated
Backend/PG/HTTPS evidence. A UI fixture run is not full-stack acceptance.

## Observed verification 2026-11-25

Node24.13.0/npm11.6.2 were downloaded to ignored `.demo/toolchain` from the official
Node distribution and the archive SHA-256 was checked against SHASUMS256.txt.
No global tool version or project dependency pin/lockfile was changed.

Commands below run from `app/frontend/web` with that portable directory on the
process PATH. SDK dependencies/build were prepared first using the accepted
`packages/api-client` lockfile. All fixtures use synthetic identities only.

| Command | Observed result |
|---|---|
| `npm.cmd run typecheck` | PASS |
| `npm.cmd run lint` | PASS, zero errors/warnings |
| `npm.cmd run build` | PASS |
| `npm.cmd run build:customer` (also executed by the UI runner) | PASS; existing >500kB bundle warning retained |
| `npm.cmd test -- admin-identity.spec.ts admin-session.spec.ts admin-dashboard.spec.ts admin-v2.spec.ts admin-governance.spec.ts admin-audit.spec.ts admin-invitation.spec.ts internal-navigation.spec.ts` | 58 PASS, 0 failures |
| `npm.cmd run test:customer-ui -- admin-personnel-security.spec.ts admin-login.spec.ts admin-dashboard.spec.ts` | 38 PASS, 0 failures, real Edge with intercepted API fixtures |
| `git diff --check` | PASS |

The new IAM suite contributes9 unit and8 UI cases to these totals. It covers
same-key retry after lost response, exact ETag and response binding, last-admin
denial, current IAM-vs-Dashboard authority, revoked/late-body rejection, scoped
cursor pagination, local-only filtering, catalog/dependency routes and masking.
Desktop1280px and mobile390px screenshots were visually inspected. Table content
scrolls within its container on mobile; the document itself does not overflow.

Retained initial UI run:34 PASS/2 failures. One new locator ambiguously matched
both an account cell and its action cell; replaced it with the exact accessible
button name. The existing Dashboard keyboard test expected Decisions immediately
after Overview, although HEAD already contains Operational Risk between them.
It now asserts both transitions, focus, panels and unchanged request counts; no
production navigation/security assertion was removed. Earlier lint caught an
effect-ref cleanup warning; explicit component-lifetime tracking resolved it.
The first UI invocation used the wrong working directory, and the sandboxed
server launch did not become reachable; the corrected owned loopback/Edge run
used process-scoped execution permission. These are not Backend test failures.
Ignored failure artifacts remain in `.demo/personnel-security-first-ui-run`.

Backend source, contracts, migrations, real accounts/grants and runtime are
unchanged. Maven/Backend/real PostgreSQL/full HTTPS integration, mail delivery,
live UAT and hosted CI were NOT RUN. There is no new migration to apply.
This checkpoint is existing-contract frontend SOURCE/TEST verified, not full
ADM-12, ADM-15, ADM-23 or parent-menu acceptance. The historical disabled-state
rows in the broader Admin coverage CSV predate this bounded IAM screen.

## Continuation review — 2026-11-25

Reread North Star, AGENTS/DoR, menu specifications and accepted Identity decisions.
Correction to the dependency classification: ordinary IAM provisioning has an
accepted contract and the explicit same-realm initial-pair approval in ADR-0010.
It is not an absent-contract problem. ADR-0011's issuance/maintenance gate and
ADR-0012's legacy invitation transition/HTTP gate are still open. ADR-0013 solves
shared limiter persistence only; ADR-0017 separately admits marked Admin/Root
onboarding, not ordinary IAM or general Staff onboarding.

Prepared a [bounded Local/Test proposal](admin-personnel-security-iam-onboarding.proposed.md)
with existing API shapes, invitation transition, runtime boundaries and ordered
verification tasks. Status PROPOSED: no Backend implementation/runtime policy,
OpenAPI, historical ADR or task acceptance has been changed. The provisioning UI
now accurately states the unavailable server flow and current IAM-only scope.
A focused browser assertion covers absence of provisioning/private-source calls
and navigation back to the working directory. Current results are recorded below.

Staff/site governance still needs its own principal/scope/permission review. The
bounded IAM proposal does not make an IAM administrator an ordinary logistics
employee and does not complete ADM-12/15/23 or parent menu 6.

Continuation verification, same portable Node24.13.0/npm11.6.2, commands from
`app/frontend/web`:

| Command | Observed result |
|---|---|
| `npm.cmd run typecheck` | PASS |
| `npm.cmd run lint` | PASS, zero errors/warnings |
| `npm.cmd run test:customer-ui -- admin-personnel-security.spec.ts` | 9 PASS, 0 failures; includes Customer build PASS and intercepted Edge browser fixtures |
| `git diff --check` | PASS |
| Resolve all9 relative links in the new proposal against its directory | PASS |

Existing >500kB bundle and NO_COLOR/FORCE_COLOR warnings retained. Backend,
contracts/migrations, real PostgreSQL, actual invitations/SMTP, real HTTPS E2E
and CI were not exercised in this continuation. Earlier58 unit/38 UI counts are
historical evidence for the preceding checkpoint, not newly rerun totals.

## Approved IAM onboarding implementation — 2026-11-25

Owner explicitly approved the D1–D3 packet. Recorded in ADR-0019; the packet's
`.proposed.md` filename is retained to preserve the review link. This approval
admits Local/Test source/test implementation, not live account/realm/mail delivery
or production/full-spec acceptance. Broader Staff/Station/Courier/Finance grants
and ADM-15/23 are excluded.

Changed Backend: default-off `ProductionIamOnboardingConfiguration`, guarded
ordinary `ProductionIamInvitationHttp` and access-guard integration; inward
`IamInvitationEnvelope`; protected SMTP content and `IamInvitationJobs` with two
independent threads. Every second purge is at most10 x100 rows, even without a
sender, and sending is at most10 claims. Physical binding, current realm and
maintenance health are checked before HTTP admission and again inside invitation
prepare/append under the owned administration transaction. An outage after waiting
for locks therefore aborts/rolls back issuance. Existing Application commands,
proof/receipt/outbox/SQL invariants and current authorization remain authoritative.

Changed frontend: explicit same-realm IAM provision form, pending-account resend
with reason/ETag/key, private session transport with201 Location/ETag binding and
exact202 generic message. `/admin/iam/activate` scrubs a token-only v1 fragment
before SYSTEM restore, checks UTF-8 password policy and uses preauth CSRF. It never
auto logs in. Lost/5xx/malformed successful write outcomes freeze the original
request for explicit retry. No browser persistence stores proof, password or bearer.
Desktop/mobile form screenshots were reviewed; no horizontal overflow at390px.

### Verification commands and results

Frontend commands use portable Node24.13.0/npm11.6.2. Backend uses Java21.0.11 and
the pinned Maven3.10.0 wrapper, with `MAVEN_USER_HOME` and `maven.repo.local` beneath
ignored `.demo/iam-onboarding`. Python3.13.0 embedded was obtained from official
python.org solely for offline report controls; archive SHA256 recorded locally
`01c32d0737432240adcf0bbc1d32327f0976d3a1e1427774bc8febc8f1c03111` (not an
independent upstream checksum-verification claim). No global tool pin changed.

| Command / scope | Observed result |
|---|---|
| `node contracts/identity-access/validate.mjs` | PASS:530 checks,0 failure/skip,45 mutation controls,17 operations; CONTRACT_ONLY_NOT_RUNTIME |
| `npm.cmd test -- admin-identity.spec.ts iam-invitation.spec.ts admin-session.spec.ts admin-invitation.spec.ts` | PASS:38 unit cases |
| `npm.cmd run typecheck`; `npm.cmd run lint`; `npm.cmd run build` | PASS; lint zero errors/warnings |
| `npm.cmd run test:customer-ui -- admin-personnel-security.spec.ts iam-activation.spec.ts` | Corrected run: Personnel11 PASS, activation legacy1 PASS, activation success1 failed on fixture teardown; subsequent activation-only run2/2 PASS |
| `npm.cmd run test:customer-ui -- iam-activation.spec.ts` | Final2/2 PASS after waiting for actual unknown-outcome state and network-idle teardown |
| UI `--grep 'provisioning requires\|IAM activation scrubs'` | Final2/2 PASS, desktop/mobile screenshots and390px overflow assertions; Customer build PASS |
| Initial broader UI scope also including `admin-login.spec.ts admin-dashboard.spec.ts` |30 unchanged login/dashboard regressions PASS; whole initial run39 PASS/4 failures, corrected as described below |
| Focused Maven test scope: IamInvitationHttpTests, IamInvitationJobsTests, IamOnboardingConfigurationTests, ProductionIdentitySecurityTests, ProductionAuthenticationHttpTests, IdentityInvitationActivationTests, InvitationProtectionTests, ArchitectureTests, ArchitectureNegativeFixtureTests |136 PASS/0 failures/errors/skips before final in-transaction maintenance recheck; repeated with owned PG case in final combined run below |
| Same Maven scope plus `IdentityGrantApplicationTests#iamOnboardingProvisionResendActivationAndDelivery`, `-Ptestcontainers-postgres` | Final combined run137 PASS/0 failures/errors/skips, including23 architecture checks and1 real PG18/SMTP case, after in-transaction health and CSRF duplicate/missing-header fixes |
| `-Ptestcontainers-postgres -Dtest=IdentityGrantApplicationTests#iamOnboardingProvisionResendActivationAndDelivery test` |1 PASS/0 failures/errors/skips on pinned PG18.6, real BCrypt/HMAC/AES-GCM/browser-state/limiter/SMTP loopback; cleanup lifecycle verified/stopped |
| `python scripts/ci/test_verify_reports.py IamOnboardingInventoryTests IdentityGrantApplicationInventoryTests AdminP0InventoryTests` |8 PASS; exact methods/order, new18 unit cases +1 PG case registered, missing/skipped cases fail closed; three existing suite lifecycles unchanged |
| `git diff --check`; `git diff --exit-code HEAD -- app/backend/src/main/resources/db` |PASS; no migration changes |

The PG case creates only owned synthetic fixtures via canonical Root bootstrap,
then exercises201 creation/replay,202 resend/replay before stale version, real
ordinary delivery envelope, revoked old proof denial,204 activation/replay/login,
one activation audit, quota/Retry-After, rejected Finance/Admin READ assignment,
exclusion of pending dedicated Admin mail and purge with sender off. It uses
servlet secure metadata, not a real HTTPS/browser deployment. Baseline latest42
migrations and isolated39 migrations through V40 execute on fresh owned databases.
No real/shared database or account was migrated/provisioned.

Runtime private fixture password audit over the PG log and raw JUnit XMLs PASS;
raw diagnostics and private lifecycle/credentials stay ignored in `.demo`.
Final audit includes all Backend logs/current raw XMLs and both private fixture
runs: PASS. Both owned PG lifecycle records reached `verified` and `stopped`,
including Docker-owned container/volume absence checks in the existing harness.
Final implementation/ADR/runbook relative links16/16 and whitespace checks PASS.
Full hosted CI/report publication was not run from this partial test scope.
The full Python report suite inside the restricted sandbox showed no progress and
was interrupted; the affected8-control suite passed with process-scoped execution.
This is not an all-controls PASS claim.

Retained failures: initial Backend84 run had1 failure because the disabled
ordinary activation adapter changed uninstalled-route denial; installation is now
explicit/default-off and the original guard test remains unchanged. The next136
run had1 architecture failure because the envelope helper lived in infrastructure;
moved it inward to Application port and all136 passed. No architecture rule was
weakened. Initial UI timing assertions counted requests while the form was only
busy, a resend assertion matched loading and success statuses, and activation
fixture teardown raced static requests. Assertions now wait for actual retry state,
select the precise result and finish network activity; request equality/privacy/
authority checks remain. Earlier logs/failure artifacts are retained ignored.

### Remaining acceptance gates

Three accepted business APIs do not yet enumerate infrastructure503 in OpenAPI.
The adapter safely uses503 for unavailable maintenance/storage and the client keeps
an uncertain write; it does not misclassify these as invalid credentials or claim
success. OpenAPI remains byte-identical and its530 checks do not verify that
runtime error extension. An exact contract amendment/review is still required
before strict contract/full-spec acceptance. Full fault/concurrency/lease rotation,
real HTTPS browser/PG flow, hosted CI, live UAT and any deployment remain unclaimed.
No Feature002/ADM-12/15/23/parent-menu6 DONE or acceptance checkbox is promoted.

Use the [Local/Test runbook](../runbooks/local-test-iam-onboarding.md) for exact
default-off flags, physical environment prerequisites, UI routes and recovery.
Next scope is closing these bounded acceptance gates; broader Staff/site contracts,
incidents/privileged review and privacy/retention remain separate decisions.

## IAM contract and genuine HTTPS closure — 2026-11-26

Owner continued menu6 after the explicit recommendation to close503 and verify
HTTPS end to end. ADR-0020 records this bounded additive contract amendment.
No new business authority, role, principal, database table/migration/ACL, provider
or credential channel. Default-off Local/Test and existing physical binding remain.

Only three responses/components were added:503 SERVICE_UNAVAILABLE for provision,
resend and accept invitation. Existing request/success/business status/policy and
all other operations are semantically identical to HEAD. Independent checker and
fixtures now enforce exactly seven operations with503 (four previously accepted,
three here), missing/mislabeled503 and unexpected Recovery503 mutations. No default
response or weaker contract validation. Exact current contract SHA256 is
`499b9134871b38250e8056096dc9415c8b6b522531484325c9d3922846335171`.
Historical mixed CRLF/LF bytes on unchanged lines were preserved; new/changed lines
use LF and whitespace checks pass.

HTTP edge corrections found during contract alignment: resend actor/target denial
maps to404 ACCOUNT_NOT_ACCESSIBLE before precondition disclosure, including a
non-IAM actor; missing/invalid Origin for Bearer administration uses the existing
401 SESSION_INVALID guard convention. Preauth activation retains403 Origin/CSRF.
Storage failures on all three adapters are verified as503, never fake credentials,
quota or success. Existing current-session/domain checks remain unchanged.

New test-only `IamBrowserRuntime` boots the actual ProductionIdentity configuration
with its Spring TLS servlet/filter chain, externally supplied synthetic RSA/proof/
limiter keys, already-bound isolated database and scheduled ordinary delivery/
maintenance. It reuses the existing owned certificate utility and TLS preflight.
No controller/application/issuer/authority is replaced by a stub. A private inbox
bridge reads actual received SMTP bytes, validates destination/origin/envelope and
writes test-only mail files; it cannot manufacture an activated account or expose
a product endpoint. Current Customer build is served by Spring.

One genuine browser scenario proves: Root login -> explicit IAM create201 -> actual
SMTP invitation -> pending-account resend202 -> replacement SMTP invitation ->
old proof rejected400 -> new proof activation204 without refresh-cookie/session
creation -> login -> IAM directory -> disable200 -> old member session rejected ->
reactivate200 -> old session still rejected -> fresh login. Final canonical account
is ACTIVE/verified with exactly one activation audit. Browser storage stays empty;
fragments are scrubbed before auth restoration. No API route interception/fulfill,
fake response, demo fallback or blanket ignoreHTTPSErrors is used. TLS preflight
checks cert/SPKI/IP/hostname/expiry and rejects an unapproved hostname; the browser
pin is restricted to that freshly generated certificate. Windows uses real Edge.

| Current verification | Observed result |
|---|---|
| `node contracts/identity-access/validate.mjs` |550 PASS,0 failure/skip,52 mutation controls,17 operations,93 schemas; CONTRACT_ONLY_NOT_RUNTIME |
| Remove only three503 response/schema additions and structurally compare with HEAD |PASS; no other API semantics changed |
| Maven `-Ptestcontainers-postgres -Dtest=IamInvitationHttpTests,IamInvitationJobsTests,IamOnboardingConfigurationTests,ProductionIdentitySecurityTests,ArchitectureTests,ArchitectureNegativeFixtureTests,IdentityGrantApplicationTests#iamOnboardingRealHttpsBrowserLifecycle test` |86 PASS/0 failure/error/skip; includes23 architecture and1 genuine HTTPS/PG/SMTP/browser scenario |
| Safe browser report |1 PASS/0 failures, no retries; actual prod-path runtime/configuration |
| `python scripts/ci/test_verify_reports.py IamOnboardingInventoryTests IdentityGrantApplicationInventoryTests AdminP0InventoryTests` |8 PASS; two IAM PG cases now registered in the unchanged three-suite owned lifecycle; no mocked-API browser regression accepted |
| `npm.cmd --prefix app/frontend/web run build:customer` |PASS, includes typecheck; existing >500kB bundle warning retained |
| `npm.cmd run lint` |PASS, zero errors/warnings |
| Credential audit over current JUnit XMLs, Maven log and private browser log |PASS; actual random fixture passwords are not in diagnostics |

Current artifacts are ignored under `.demo/iam-onboarding`: `https-first.log`,
`identity-contract-503-final.log`, `https-report-controls.log`, `https-web-build.log`
and fresh `pg-https-*` private directories. Safe browser report and actual UI
screenshot live in the corresponding private `iam-browser-*` directory. Do not
publish fixture-login/mail/certificate/private diagnostics as review artifacts.

No application frontend behavior needed changing for the bounded503 amendment;
its existing unknown-outcome handling is retained. Previous fixture/unit PASS
evidence is reused where unchanged. No DB migration bytes changed, real/shared
account/mailbox/site was modified, or commit/push/deployment performed.

Closed here: three-operation503 contract gap and genuine HTTPS/PG/SMTP IAM lifecycle.
Still open: full concurrency/fault/lease/rotation regressions, hosted CI/PR integration,
general Staff/site authority and ADM-15/ADM-23 contracts/acceptance. This verifies
the bounded IAM core, not whole Feature002 or all of parent menu6/Local UAT/Production.

## Local Docker preview — 2026-11-26

Owner requires PostgreSQL, Amazon S3 for images and application services running
under Docker Engine/Desktop. Bucket/region are not provisioned yet. Added the
bounded [manual Docker IAM runbook](../runbooks/local-iam-docker.md), Compose,
pinned multi-stage image, PowerShell launcher and test-only `DockerIamLocalRuntime`.
Spring serves the compiled frontend; no host application JVM/Node is needed.
The image contains test support/dependencies and is explicitly not for Production.

The fresh owned PostgreSQL18 cluster uses the existing IAM fixture prerequisites
and migrations through V40, independent runtime/admin/realm roles, existing LOCAL
physical binding, real protected invitation and explicit offline realm activation.
Root starts pending, has no preset password and must verify actual SMTP mail.
Setup re-entry preserves data and credentials. App is non-root, has no bootstrap
volume, and its runtime volume is read-only. Mailpit shares app networking so the
accepted TEST_LOOPBACK SMTP restriction remains unchanged; mail is persisted in a
separate project volume. Host ports bind only127.0.0.1.

Observed verification: Docker image build PASS (frontend build/typecheck and Java
test-compile inside Docker); Compose config PASS; initial setup PASS; app/PostgreSQL/
inbox healthy. Premature offline activation rejected before Root verification.
A second isolated project on18443/18025 passed real Root SMTP acceptance204,
explicit and repeated realm activation, then the existing genuine HTTPS Edge IAM
scenario (provision201, resend202, old proof400, accept204, login, disable/revoke,
reactivate/fresh login); TLS preflight passed. Re-running setup reported already
initialized. That validation project and its volumes were removed; the user's
separate preview remains running with Root still awaiting their chosen password.

Evidence is ignored under `.demo/iam-onboarding/argopost-iam-check-4d0d571f0c71`:
`docker-result.json`, `safe-browser-results.json`, `browser.log`. Private fixture,
mail and certificate material must not be published. These are local checks, not
a new CI/whole-platform acceptance claim. No S3 upload, real AWS resource, existing
Docker project/database, migration, or business contract was changed by packaging.

## Dashboard fallback preserves the IAM session — 2026-11-26

Owner observed `/admin` reporting unauthenticated and disabling IAM navigation
after successfully using `/admin/security/staff`. `AccessBoundary` still admitted
the authenticated account, but `Dashboard` failed to pass its authenticated and
IAM flags to `InternalShell` when the independent Dashboard context was absent.
The Docker IAM preview intentionally does not package the operational Dashboard
source. A missing/error response was also mislabeled as a permission denial.

`Dashboard.tsx` now preserves the authenticated session/IAM navigation from the
existing session, distinguishes403 from missing/unavailable sources and retries
the context read on explicit Refresh. Environment remains unknown without its
context; no environment value or Dashboard permission is fabricated.401 still
clears the session and redirects to login. No backend, schema, grant or credential
change is involved.

Regression reproduced before the fix with a failing404 UI case. After the fix,
`admin-dashboard.spec.ts` plus `admin-personnel-security.spec.ts`:38 PASS,0 failures;
includes403/404/503 retry/navigation and401 invalidation. Frontend build/typecheck,
lint and `git diff --check` PASS. Docker rebuild/startup healthy, same user volumes
retained. Fresh owned validation project `argopost-iam-check-de991f0b84ce` passed
the real Root SMTP/bootstrap and HTTPS Edge IAM scenario, extended to navigate
from failed Dashboard context back into IAM through the sidebar. Safe browser
report:1 PASS/0 non-pass; only that validation stack/volumes were removed.
Evidence: ignored `.demo/iam-onboarding/dashboard-before.log`,
`dashboard-ui-after.log`, `dashboard-lint.log`, `docker-dashboard-update.log`, and
the validation project's `docker-result.json`/`safe-browser-results.json`.

## Owner manual IAM verification — 2026-11-26

Owner confirmed "tôi đã kiểm tra thành công" after the requested manual sequence:
reload the corrected preview and reopen IAM, log in as the synthetic account
`iam.test01` in a private window, disable it as Root and verify the member window
returns to login, reactivate it and verify a fresh login succeeds. This result is
Owner-reported manual PASS for that bounded sequence. Earlier screenshots also
showed successful Root login and the created IAM account ACTIVE/email verified.

The manual checkpoint supplements the automated evidence above. It does not close
all IAM concurrency/fault/lease/key-rotation gates or accept all of menu6. Remaining
Staff/site employment governance, ADM-15 security incidents/privileged review and
ADM-23 privacy/retention/legal hold still require their source-owner contracts and
permission review. Next planning step is to reconcile those requirements against
the Admin functional specification before implementing another business workflow.

## Staff Directory review and IAM worker fault gates — 2026-11-26

Owner requested continued menu6 work following the source documents. Reread North
Star, AGENTS/DoR, Spec002/027 and targeted ADM-12/15/23 sections of the supplied Full
Admin DOCX; the outside-repo and checked-in DOCX hashes match. Carrier Staff
assignment source reinforces that Ops cannot create Identity or grant authority.

New finding: V36 already grants runtime SELECT on `identity.local_staff_principal`.
It is a dedicated SUPPORT principal source, not an employment/site directory.
There is no approved reader exposing that source to SYSTEM IAM. Prepared the
[D4 review packet](admin-staff-directory-local-test.proposed.md) and its
[exact OpenAPI proposal](admin-staff-directory-contract.proposed.json): two masked
read-only Staff CSKH endpoints, existing current IAM admission, both physical
LOCAL/TEST bindings, audit, no migration/ACL/business grant changes, default off.
Employment/unit/security facts remain explicitly unavailable. This is PROPOSED;
no production source, accepted API, grant, flag or UI/runtime was changed for D4.
Spec027/ADM-15/ADM-23 full acceptance remains blocked on their own decisions.

Independently extended the already approved IAM worker tests for provider outcome
handling, owned delivery closure before acknowledgement, provider exception,
uncertain acknowledgement without a blind resend and two actual scheduled
threads proving maintenance progresses while SMTP is blocked. Revoked physical
binding denies issuance during that blocked send. These are worker orchestration
unit tests with mocked transport/outbox; they do not close actual PG lease/race,
key-rotation or full fault acceptance. Existing production code remains unchanged.
Exact H2/Postgres report inventories now require all7 worker methods,22 IAM unit
methods total; missing/skipped cases remain rejected.

| Check in this continuation | Observed result |
|---|---|
| Maven `-Dtest=IamInvitationJobsTests,IamInvitationHttpTests,IamOnboardingConfigurationTests test` |22 PASS,0 failure/error/skip; includes7 worker tests and real scheduled-thread starvation regression |
| `python scripts/ci/test_verify_reports.py IamOnboardingInventoryTests IdentityGrantApplicationInventoryTests AdminP0InventoryTests` |8 PASS |
| D4 JSON structure,2 GET operations,24 local/external references and5 document links |PASS; structural review, not a full OpenAPI semantic or runtime acceptance claim |
| Four recorded North Star/V36/V37/accepted API SHA-256 values |PASS; accepted Identity OpenAPI unchanged |
| `git diff --check` |PASS |

Logs/checks are ignored under `.demo/menu6-review`: `iam-jobs-regression.log`,
`report-controls.log`, `proposal-checks.json` and extracted source DOCX paragraphs.
No fresh browser/PG E2E, production build, Docker rollout or S3 test was needed
for these test/docs-only changes. Prior genuine Docker IAM evidence remains its
separate checkpoint. Next: Owner review of D4A–D4C before adding the Staff reader.

## D4 implementation with Owner paused list audit — 2026-11-26

Owner approved D4A–D4C with “tooi duyet”; recorded in
[ADR-0021](../architecture/decisions/ADR-0021-local-staff-directory.md).
During implementation, V3 inspection found `audit_entry.target_id` references
`user_account`, so the original list target SYSTEM Realm UUID cannot be inserted.
The initial packet missed this FK constraint. Prepared the concrete
[D4B-1 mapping delta](admin-staff-directory-audit-binding.delta.md); Owner chose
“Giữ D4B cũ, tạm dừng phần audit danh sách”. That decision controls this delivery.

Implemented approved **detail lookup only**:

- `IdentityAdministration.staffDirectory` reuses the exact current SYSTEM IAM,
  active Realm, account/session/authVersion and transaction checks. It verifies
  physical Admin AND Staff bindings before/after the projection and audit; final
  current-session validation still controls commit. No new auth engine or grants.
- `JdbcStaffDirectoryProjection` selects only registered SUPPORT principal in the
  matching LOCAL/TEST environment with exact account/email binding. Email masking
  happens in SQL; raw contact/proof/credentials are absent from DTO. It appends
  `STAFF_IDENTITY_READ` with the Staff account UUID, fitting the existing FK.
- `ProductionStaffDirectoryHttp` handles GET detail behind the persisted Bearer
  guard; authority precedes validation/object lookup. Closed query/path/body
  checks, no-store/correlation,401/403/404/503 and generic safe errors are retained.
- `ProductionStaffDirectoryConfiguration` defaults off; isolated profiles,
  SANDBOX, direct TLS, matching physical bindings and existing runtime privilege
  checks are required to enable. No binding/provisioning/migration is performed.
- `StaffDirectory.tsx` adds **Staff CSKH** lookup by supplied UUID. No list request
  or Staff mutation button, no fake employment/site/MFA/session facts, no private
  browser storage. Invalid/foreign response is rejected; leaving the tab, changing
  target or losing authority clears the detail and ignores late responses.

List GET remains503 after IAM admission and basic input validation. It invokes
neither projection nor audit; no fallback mapping, missing-audit success, schema
change or permission expansion is installed. The approved list200 target contract
remains documented but unimplemented/paused. It is not a completed Staff Directory
or full D4/ADM-12 acceptance. The original review JSON is preserved; a separate
[accepted contract](../../contracts/openapi/admin-staff-directory.yaml) and
[runtime-scope README](../../contracts/admin-staff-directory/README.md) identify
the implemented subset. Existing Identity API bytes remain unchanged.

### Verification and evidence

| Check | Observed result |
|---|---|
| Final Maven `StaffDirectoryTests,StaffDirectoryHttpTests,StaffDirectoryConfigurationTests,IdentityAdministrationTests,ProductionIdentitySecurityTests,ArchitectureTests,ArchitectureNegativeFixtureTests` |114 PASS/0 failure/error/skip |
| Fresh PG18 `StaffDirectoryTests,StaffDirectoryHttpTests,StaffDirectoryConfigurationTests,IdentityGrantApplicationTests#staffDirectoryScopeMaskAuditAndRollback+staffDirectoryGenuineHttpsLifecycle` |13 PASS/0 failure/error/skip |
| Genuine HTTPS Edge scenario inside the latter PG test |1 PASS/0 non-pass; real Staff SMTP, canonical activation, masked lookup/mobile detail, member disable/revocation and fresh login; no API mocks |
| Staff+IAM frontend parser/session unit selection |33 PASS/0 failure |
| Staff+Personnel UI selection |18 PASS; then final4 Staff UI PASS including late-response/tab departure, with prior unaffected15 Personnel cases reused |
| `node contracts/admin-staff-directory/validate.mjs` |48 PASS,2 target operations/4 schemas; CONTRACT_ONLY_NOT_RUNTIME; list200 remains paused target |
| Report inventory controls `IamOnboardingInventoryTests IdentityGrantApplicationInventoryTests AdminP0InventoryTests StaffDirectoryInventoryTests` |9 PASS;11 D4 units and2 PG cases required in unchanged three-suite lifecycle |
| Frontend build/typecheck, lint, Docker image build/health, `git diff --check` |PASS; existing bundle-size warning retained |
| Actual random credential scan of selected diagnostics |19 files/20 registered fixture secrets, no matching values; bounded scan, not exhaustive PII audit |
| Read-only owned resource cleanup audit |PG, volume helper, Ryuk and PG volume absent after test; user Docker preview healthy |

Failure history retained: first PG run136 PASS/2 errors because the new fixture
used Staff operator for the schema-owner-only bind function. Corrected only the
fixture to `database().ownerExecute` as existing Staff tests do; no ACL/SQL/function
change. Rerun13/13 PASS above. Initial UI run17 PASS/1 failure expected two exact
masked-email text elements but found one: the list cell also contained verification
text, so it was not an exact match. Final detail-only UI has one masked-email
element and verifies that exact count; all cases pass. The updated
final UI run additionally covers late-body disposal after leaving the Staff tab.

Ignored artifacts under `.demo/menu6-review`: `d4-backend-first.log`,
`d4-backend-final.log`, `d4-pg-first.log`, `d4-pg-second.log`, `d4-web-build.log`,
`d4-web-unit.log`, `d4-ui.log`, `d4-ui-detail.log`, `d4-ui-final.log`, `d4-lint.log`,
`d4-report-final.log`, `d4-docker-update.log`, `d4-privacy-check.json`,
`d4-cleanup-check.json`. Fresh passing runtime evidence is under
`pg-d4-73eac3d0-a781-4cbf-9407-2e94bf055ff7/iam-browser-0001abfa-7120-4d11-9523-c5bc0f8f901d`:
safe-browser-results.json and staff-directory-real-https.png (mobile inspected).
Private mail/login/keys/diagnostics are not publication artifacts.

Docker preview updated with the tab and default-off service; existing Root/IAM
accounts/passwords/volumes retained. No Staff binding/account/grant is created on
that preview, so positive detail lookup there remains unavailable until an
authorized Staff environment exists. [Runbook](../runbooks/local-iam-docker.md#staff-cskh-sau-d4)
gives current behavior and a reproducible fresh test command. No new migration,
DDL/ACL, legal policy, S3 upload, commit/push, hosted CI or Production rollout.

Next dependency: the paused list audit mapping cannot proceed without a new Owner
decision consistent with the unchanged V3 FK. Do not silently reopen that decision.
Employment/site, ADM-15 and ADM-23 remain separate contract/policy work.

## Separate Staff Docker manual preview — 2026-11-26

Owner explicitly requested the proposed next step: a separate Docker environment
to activate a synthetic Staff account by actual email and manually verify detail
lookup using Root. Extended only the test entrypoint `DockerIamLocalRuntime`,
added `infra/compose/iam-staff-local.yaml` and `scripts/dev/staff-docker.ps1`.
No new production auth/sender/activation/business implementation was introduced.

The new stack uses image `argopost-staff-preview:local`, project prefix
`argopost-staff-`, pointer `.demo/staff-docker/instance.json`, ports9443/9025 and
separate Docker volumes. Its explicit `ARGOPOST_STAFF_PREVIEW=true` is persisted
and verified against state on initialization/restart/operator calls, so an old
IAM environment cannot be silently converted. The old IAM project,8443/8025,
accounts, passwords and volumes remain untouched.

Fresh-cluster setup reuses the accepted role prerequisites/migrations throughV40,
existing Admin binding, schema-owner Staff LOCAL bind and a separate login with
the existing local Staff operator role. It creates only pending Root plus one
pending SUPPORT Staff (`staff-local@example.invalid`). There is no direct
password/verified/ACTIVE seed, business grant or automatic realm activation.
Staff web configuration/guard/activation/sender are the existing production-path
components, with distinct SYSTEM/Staff signing keys, audience/cookies and limiter.
Web runtime remains non-root, with runtime config read-only and no operator keys.

The new launcher has up/status/info/activate/resend-root/resend-staff/stop/config;
no reset or volume deletion command. Safe info exposes only synthetic Root
username/state and Staff UUID/email/state, never proof/password. Resend is explicit
and uses existing pending-invitation operations. Stop/up preserves both accounts,
config, certificates and inbox; idempotent setup does not issue replacement mail.

| Current verification | Observed result |
|---|---|
| Maven `DockerIamLocalRuntimeTests,StaffDirectoryConfigurationTests,ProductionStaffConfigurationTests,ProductionStaffGuardTests,ArchitectureTests,ArchitectureNegativeFixtureTests` |32 PASS/0 failure/error/skip; explicit mode and mismatch guards included |
| Inventory controls `StaffDirectoryInventoryTests IamOnboardingInventoryTests IdentityGrantApplicationInventoryTests` |8 PASS; new preview test registered in both H2/Postgres inventories |
| Compose config and pinned multi-stage Docker build |PASS, backend test-compile and frontend typecheck/build inside Docker |
| Fresh separate Docker/Edge HTTPS validation |PASS: Root/Staff actual SMTP and UI activation204, explicit Root realm activation, Root login, masked Staff detail, reload/mobile, no browser storage |
| Same validation security checks |PASS: Staff login with secure Staff cookies; Staff token denied401 at Admin detail; SYSTEM token denied401 at Staff me; foreign Staff404; list remains503/no items |
| Same validation negative bootstrap checks |PASS: premature Root activation and mismatched preview mode rejected; repeat setup already initialized |
| User Staff stop/up |PASS, same Root/Staff IDs still pending, two actual invitations persist; services healthy |
| Owned validation cleanup |Both attempted validation projects' containers/volumes absent; read-only label queries confirmed; IAM8443 project still healthy |
| Selected diagnostic credential audit |4 diagnostic files checked against4 random validation passwords: no matches; bounded audit only |
| `git diff --check` |PASS |

Passing validation project was `argopost-staff-check-609521754913` on19443/19025;
its ignored `safe-result.json` records actual checks. Its screenshot
`staff-docker-real-https.png` was inspected at390px, no page overflow or masking
defect. The first validation reached successful real activation/detail, then its
Playwright APIRequestContext rejected the self-signed cert (browser pin does not
configure API client trust). Corrected only the validation client to trust the
exact copied cert with rejectUnauthorized=true and hostname checks; no blanket
TLS bypass or application change. That earlier stack was also cleaned.

Evidence is ignored under `.demo/menu6-review`: `staff-docker-backend.log`,
`staff-docker-up-first.log`, `staff-docker-restart.log`,
`staff-docker-report-controls.log`, `staff-docker-privacy.json`, and
`argopost-staff-check-*` private directories. Do not publish credential/mail/private
error files. No hosted CI or full acceptance claim is made from these local runs.

The user-facing Staff preview is running with Root and Staff still PENDING,
awaiting their chosen passwords; invitations have not been consumed by tests.
[Manual runbook](../runbooks/local-staff-docker.md) provides the exact two-email,
offline activation and detail lookup steps. D4B-1/list remains paused. No new
migration, accepted API change, S3 resource/upload, business privilege, commit,
push or Production deployment. Next: Owner manually verifies this separate Staff
preview; further menu6 contract/policy work remains as previously classified.

## Owner delegated Staff verification and next ADM-15 contract — 2026-11-26

Owner requested the agent to perform the Staff check and continue the next steps.
Read-only status checks found both user previews healthy; new Staff Root and
Staff were still pending. Ran the full Docker/PG/Edge/TLS Staff scenario on a fresh
owned project rather than consuming the user's private activation invitations or
choosing their passwords. Project `argopost-staff-check-960b32cca58a` PASS, all
checks in its ignored safe-result.json; its stack/volumes were removed by the
existing validation runner.

Promoted the reusable check into
`scripts/dev/verify-staff-docker.mjs --owned-local-staff-check`, documenting it in
the Staff runbook. It requires the explicit local-test argument and already-built
Staff image, uses a random new project and own19443/19025, verifies no prior
project containers/volumes exist, and only deletes its owned validation resources.
It trusts only the copied fixture certificate for API requests and uses the
corresponding SPKI browser pin; tests wrong-host rejection. Secrets and raw errors
are private ignored files; console/safe report use finite outcome values.

The permanent runner was actually executed: project
`argopost-staff-check-f9f14d075257` PASS. Checks include actual SMTP/UI Root+Staff
activation204, explicit Root realm activation, separate logins, masked Staff
detail, paused list503/no items, foreign404, cross-audience401 in both directions,
secure Staff cookies, reload/mobile, empty browser storage, idempotent setup,
wrong-mode rejection and premature realm activation denial. Read-only project
label queries confirmed no remaining validation containers/volumes. User Staff
Root/Staff remain pending and their two original letters remain in inbox9025.
This is an agent-executed local integration verification, not an Owner manual or
full platform acceptance claim.

For the next ADM-15 step, source inspection confirmed canonical own SYSTEM
session events only: IDENTITY_LOGIN/REFRESH/REFRESH_REPLAY/LOGOUT, actor=target
account, source IDENTITY_APPLICATION. There is no approved security-event reader;
Feature002 tasks explicitly exclude activity-feed/query pagination from its
existing slice, and Spec027 permissions remain DECISION_REQUIRED.
Prepared [D5A–D5C](admin-security-events-local-test.proposed.md) and the
[exact proposed API/schema](admin-security-events-contract.proposed.json) for
**own-account-only SYSTEM session history**, with current IAM/physical LOCAL/TEST
admission, bounded filtered keyset pages and immutable account-target read audit.
Other people's history, failed-auth/anomaly/incident feeds, MFA, export, incident
mutations and retention remain outside that packet. No D5 runtime or accepted API
change is installed before approval; D4 list audit remains paused.

Current checks: permanent-runner syntax and genuine Docker scenario PASS; D5
proposed-schema/reference/link checks30 PASS/3 schemas/4 links using pinned Ajv;
`git diff --check` PASS. Those proposal checks are structural/schema evidence,
not approval or runtime behavior. Prior unchanged backend/UI/PG results are reused
at their recorded scope rather than rerunning the platform. No migration, grant,
production feature, secret reset, AWS resource, commit/push or deployment changed
in this continuation. D5 approval question remains pending Owner response.

## D5 own SYSTEM session history — 2026-11-27

Owner's subsequent “tiếp tục thực hiện”, after the D5A–D5C question and menu6
clarification, authorized this bounded source/test work. [ADR-0022](../architecture/decisions/ADR-0022-own-system-security-events.md)
records the decision. The preceding proposal/pending paragraphs are historical.
Current result: **COMPONENT_SOURCE_TEST_READY for own SYSTEM history only**;
full ADM-15, Spec027, menu6 and platform acceptance remain open.

Implemented [accepted GET contract](../../contracts/openapi/admin-security-events.yaml)
at `/api/v1/admin/security-events`, reusing exact current IAM admission and the
administration transaction. Actor/target are fixed to the admitted account;
source and four SYSTEM session types are fixed server-side. Canonical UTC range
is bounded to31 days; type/limit and actor/Realm/window-bound keyset cursor are
validated. Only event ID/type/time and explicit source coverage leave the source.
Every successful read, including empty, commits one self-target immutable audit
with final authority and physical binding checks; faults/expiry roll back. No
session idle extension, new DDL/index/ACL/grant or account/session mutation.

`SecurityEventWindow`, JDBC projection, HTTP and default-off configuration live
inside Identity; shared admission is reused rather than copied into another
domain. Frontend adds **Sự kiện của tôi** with date/type filters, paging, refresh,
distinct empty/unavailable states and discarded late responses. UI storage stays
empty. Existing local Docker test entrypoint opts in explicitly; both user
previews were rebuilt without resetting their persisted credentials/data.

| Verification actually executed | Result |
|---|---|
| Maven D5 application/HTTP/configuration plus architecture tests |34 PASS, zero failures/errors/skips; final D5-only rerun11 PASS after timestamp assertion refinement |
| Real PostgreSQL `IdentityGrantApplicationTests#securityEventsOwnHistoryScopePaginationReplayAndRollback` |1 PASS; real login/refresh/replay/logout, own scope, filter/keyset, exact DTO, audit FK, final expiry/audit fault rollback and physical binding denial |
| Frontend event parser + existing identity/session units |33 PASS |
| Personnel + D5 UI |18 PASS; final D5 suite4 PASS after accessibility/late-response fixes, including expired session and late body |
| Report inventory Python controls |9 PASS; exact11 D5 methods and required PG method registered |
| New D5 contract / unchanged Identity contract validators |31 PASS/3 schemas/5 links; Identity550 PASS. Schema checks are CONTRACT_ONLY_NOT_RUNTIME |
| ESLint, frontend typecheck/build, both Docker builds |PASS; pre-existing frontend chunk-size warning remains |
| Fresh owned PostgreSQL + SMTP + Edge HTTPS Docker scenario |PASS on `argopost-staff-check-48414e1d72fa`; own events200/closed fields, Staff401, actor override400, real UI filter/authorized empty/mobile |
| Existing Staff flow in the same genuine scenario |PASS: actual mail + activation, separate logins/secure cookies, masked detail, cross-audience401, foreign404, paused list503, reload/storage and bootstrap denials |
| Cleanup/preservation |Owned Docker validation containers/volumes and PG fixture containers/volume/Ryuk absent; both user previews healthy; Staff Root/Staff still pending with original IDs |
| Selected diagnostics credential check / fingerprints / whitespace |PASS at bounded recorded scope; Identity API, V36 and V37 fingerprints unchanged; `git diff --check` PASS |

PG run directory is `.demo/menu6-review/pg-d5-a85ff761-5afd-42c4-9c01-ef94446aeecf`.
Docker `safe-result.json` records finite outcomes; mobile screenshot
`security-events-real-https.png` was inspected at390px with no page overflow.
These are agent-executed local checks, not hosted CI or Owner manual acceptance.

Retained initial failures: one Mockito restubbing error fixed in test setup;
one UI accessible-select locator failure fixed with an explicit accessible label;
one ESLint cleanup warning fixed by effect-local cancellation; first PG attempt
failed because Docker Engine was stopped (zero assertion failures). Engine was
started and the real PG test rerun successfully. The prior automatic approval
usage-limit interruption no longer blocks this verification. None of these
failures was converted into a skip or relaxed production security assertion.

Ignored diagnostic evidence is under `.demo/menu6-review/d5-*.log`,
`d5-privacy-check.json`, `d5-source-fingerprints.json` and the owned run directory.
Do not publish private credentials, invitation/mail contents or private errors.
No secret reset, S3 provisioning/upload, commit/push or Production deployment.

[Usage runbook](../runbooks/local-security-events.md): existing IAM preview8443,
or separate Staff preview9443, `/admin/security?tab=events`. Use separate browser
contexts when opening both Admin previews because host cookies span ports.
D4B list audit remains paused under the Owner's explicit choice. Further ADM-15
incident/failed-auth/anomaly/privilege-review and ADM-23 privacy/retention require
their canonical sources and approved policies; this read does not open them.
Next: Owner checks the new tab on the existing IAM account; then resolve the
remaining menu6 source/policy gap before moving to menu7.

## Core delivery across menus6–9 — 2026-11-27

Owner wants the main functions across all four menus to form a real workflow
first, then deeper completion per menu. Several remaining functions are important
in the full specification but can be later increments for this isolated
Local/Test core. Authentication, current scope, protected secrets, audit and
transaction integrity remain mandatory throughout.

| Menu | Core target for the first connected workflow | Current observed implementation / later scope |
|---|---|---|
|6 Personnel & Security |Scoped IAM directory/provision/invite/activate/disable/reactivate; role/scope visibility; own session history |Implemented and locally verified at recorded scope. Full Staff administration, broader role assignments, incidents/recertification/privacy/retention remain separate. Staff list audit stays paused. |
|9 Account & Work |Own current account/context/permissions, login/logout, existing canonical assigned work and approval links where actually authorized |`AdminWorkCenter` already has capability-gated Merchant work and Dashboard-context account read. IAM-only access must be checked separately. Notifications and MFA/session inventory have no approved Admin source; not counted as delivered. |
|7 Platform & Integrations |Truthful authorized environment/service availability and the integration needed by the core invitation flow; masked operational diagnostics where an approved source exists |Navigation declares technical read; real invitation sender exists. Config registry/flag editor, general queue/webhook control and runtime telemetry cannot be inferred from the current availability view. Exact missing read contracts need review before implementation. |
|8 Audit & Reports |Trace actual core actions through approved audit views, filters/detail and source links; existing Merchant audit reused at its current scope |`MerchantAudit` and existing audit capability are present. D5 self history is not a general IAM audit explorer; a new reader needs its exact actor/scope/privacy contract. Enterprise reports/exports/lineage can follow. |

Suggested dependency order: reuse verified menu6 core → complete/check menu9
shared account navigation → smallest real menu7 observation/integration source →
menu8 trace of those actual actions → one consolidated HTTPS/PG browser scenario.
This is a delivery target, not a new approved endpoint/schema/permission packet.
No advanced control is silently represented as implemented or accepted.

Connected scenario target: authorized login → see own context/allowed work →
provision and activate an ordinary IAM account → exercise permitted lifecycle →
observe actual delivery/service result → inspect authorized immutable evidence →
logout and verify subsequent access denied. Other roles must be denied each
privileged step. Where duties require separate identities, the test uses separate
authorized contexts; it never grants a universal role to make navigation pass.
This covers an Admin core workflow, not the full shipment E2E in North Star.

First next task is the menu9 account/context admission and navigation gap for the
existing IAM-only identity. Reuse `/auth/me` and the accepted session contract;
inspect its DoR and current tests before code. Existing work/audit features retain
their independent capabilities; no union with IAM is implied by this roadmap.

## Core implementation checkpoint — menus7/9 and existing menu8

Owner2026-11-27 requested execution according to the supplied files after the
core-first direction. Scope is the first independent missing task: ADM-17 own
account access for the already admitted SYSTEM IAM identity, plus the existing
ADM-14 availability screen's unnecessary dependency on business aggregates.
This changes frontend composition and test adapters only; it creates no new
public API, data schema, role/permission or policy. Existing accepted Feature002
`GET /api/v1/auth/me`, session lifecycle and Dashboard technical read are reused.

Source mapping: supplied Admin Full DOCX paragraphs0097–0126 require nine parent
menus, paragraph0125 includes My Queue/Notifications/MFA-Sessions/My Profile/
Help/Logout; paragraphs0602–0624 require current context and separately scoped
work. ADM-14 paragraphs0522–0546 require truthful observability. Full DOCX SHA256
still matches `58f43be7ba88255fb1483fe3c3222f02822e2a668c6079d785d168f4d7987a46`.
North Star sections2/3/6 retain small real increments, no union of permissions and
explicit unavailable sources. Existing Feature002 self/session contract supplies
the bounded implementation; full Spec027 permissions remain unaccepted.

Before this fix, `adminGroups` had eight groups, placing ADM-17 only under
Overview despite the source's ninth parent. Restored **Tài khoản & Công việc**
as parent9 while keeping the source's Overview shortcuts/module IDs. Existing
tests expecting eight groups were corrected to the authoritative nine.

Changes: `session.ts` adds fixed self-profile read under the existing SYSTEM lock,
with bounded closed account validation, subject/version consistency, masked email
and immutable presentation projection. No bearer/raw email is returned to the
new screen or persisted. `IamAccountCenter` supports own profile/context/grants,
security-history link, truthful preferences/help and logout. IAM-only Queue/
Approvals deny without work-source requests; notifications and MFA/session-list
remain unavailable. Dashboard/governance identities keep the existing work center
and its independent capabilities. Shared shell retains nine groups and separate
Customer/Staff/Operations/Finance admission.

ADM-14 now composes the existing `ServiceHealth` directly after technical admission,
without requesting/depending on shipment aggregate success. Its result covers
Administration API availability only, with real checkedAt; queues/jobs/integration
telemetry stay SOURCE_NOT_IMPLEMENTED. UNAVAILABLE is not green; failed refresh
clears prior result; unknown route filters cannot initiate the health read.
ADM-16 Merchant audit/ADM-17 work implementations are reused, not duplicated into
a new general IAM audit or universal task inbox. Broad menu7/8 contracts remain
separate missing dependencies.

Verification tasks for this increment:

- [x] Scope/source/accepted contract inspection and focused unit/UI fixtures.
- [x] Unit40 PASS for self account/session/IAM/navigation.
- [x] Final affected UI29 PASS for account/Dashboard/health/audit; previous run
  retained45 PASS/1 failed broad button selector. The selector matched disabled
  sidebar “Chưa được cấp quyền” text; narrowed to the profile panel, not weakened
  authorization assertions. Unchanged Personnel and D5 UI19 PASS in that run.
- [x] Final lint/build and genuine PG/HTTPS browser verification.
- [x] Docker image/owned scenario, preserved user state, cleanup/privacy checks.
- [x] Record final traceability/evidence and smallest next source contract.

No full menu6–9, Spec027, Local UAT or Production readiness claim is made by this
checkpoint. The user's paused D4 list/audit choice remains in force.

### Final observed verification — 2026-11-27

| Gate / exact executed command | Observed result |
|---|---|
| `npm test -- admin-own-profile.spec.ts admin-session.spec.ts admin-identity.spec.ts internal-navigation.spec.ts` |40 PASS |
| `npm run test:customer-ui -- admin-own-profile.spec.ts admin-dashboard.spec.ts` |29 PASS after the retained first selector failure; includes technical denial, unavailable/recovery, scope-safe account and existing audit filtering |
| Earlier same-source Personnel/D5 UI in the first46-case run |19 PASS, reused because their production components remained unchanged |
| `npm run lint`, `npm run typecheck`, `npm run build`, UI-runner `build:customer` |PASS; existing Customer bundle-size warning retained |
| Maven `-o -Ptestcontainers-postgres -Dtest=IdentityGrantApplicationTests#adminDashboardRealHttpsBrowserAndPostgres+adminCoreRealHttpsCustomerToIndependentActivation test` |2 PASS, zero failures/errors/skips; safe browser reports6 PASS plus1 PASS |
| `node scripts/dev/verify-staff-docker.mjs --owned-local-staff-check` after the Staff image rebuild |PASS; own account, nine groups, mobile/reload, own-history link and work denial plus all existing Staff/security-event checks |
| Existing Identity contract validator |550 PASS; CONTRACT_ONLY_NOT_RUNTIME |
| Owned cleanup checks |First failed and final PG container/volume/Ryuk absent; Docker validation project containers/volumes absent |
| Limited actual-credential diagnostics audit |42 files checked against50 registered fixture values; no matches. Private diagnostic/credential/mail artifacts excluded; not an exhaustive PII audit |
| Source fingerprints / whitespace |17 selected source/test files fingerprinted; accepted Identity API and historical V36/V37 unchanged; `git diff --check` PASS |

Final PG run is
`.demo/menu6-review/pg-account-core-258ab2ca-bd28-4c5f-9df5-168a7484d3c5`.
Its genuine browser6-case suite includes authorized direct technical health200,
SOURCE_NOT_IMPLEMENTED for all three missing telemetry sources, no business
filter on the health page, own Dashboard-context account and logout denial.
The separate one-case Customer→independent review/decision→Organization activation
scenario passed existing scoped My Queue and immutable Merchant audit with real
SMTP notices. This reuses existing business implementation; no new Merchant
workflow or broad IAM audit is claimed.

The first two PG test methods failed because the configured Playwright Chromium
headless executable was absent, before UI actions. Preserved failed reports show
the blocked/skipped browser cases rather than counting them as passes. Windows
runtime config now selects installed Edge; Linux keeps Chromium. Exact TLS cert
pin, trusted-CA API client and wrong-host checks remain. Rerun both methods in a
fresh owned PG target passed. No browser binary download or TLS bypass was added.

Docker verification project `argopost-staff-check-6f41d64a67ba` passed both finite
`safe-result.json` and `safe-account-result.json`. Screenshots
`own-account-real-https.png` and PG `admin-platform-real-mobile.png` were inspected
at390px; content fits without document overflow. Docker8443/9443 are healthy;
Staff Root/Staff remain PENDING with the original IDs and both original letters
still present. User passwords/invitations were not consumed by tests.

Evidence is private ignored `.demo/menu6-review/d6-*.log`,
`d6-privacy-check.json`, `d6-source-fingerprints.json` and owned run directories.
No hosted CI, Owner manual acceptance, full Spec027, full menu6–9 or shipment E2E
acceptance is inferred. No commit/push, new grants, new migration, S3 operation or
Production deployment. [Manual core runbook](../runbooks/admin-core-menus-6-9.md).

Current core map: menu6 scoped IAM lifecycle/history verified; menu9 own account
now reachable for IAM plus existing scoped work verified; menu7 API availability
now independent and verified; menu8 existing scoped Merchant audit verified.
Missing core sources remain material: ordinary IAM administration audit browsing
and invitation/integration operational status are not supplied by these readers.
Next smallest packet should define those exact scoped read contracts from their
canonical owners before adding a general audit or jobs/integration dashboard.
Advanced config/rollout/recovery, notifications, reports/exports, MFA/incident and
privacy work retain their previously recorded contract/policy dependencies.

## D7 next core readers — review preparation, 2026-11-27

Owner requested continuation. Re-read North Star/AGENTS/DoR, ADM-12/14/16/17
source paragraphs and Spec002/027; Full Admin DOCX hash still matches the recorded
source. Inventory confirms ordinary IAM outbox metadata and four canonical
administration audit types exist, but no reviewed read API/capability exposes
them. Existing D5 authorizes own session history only and cannot be widened into
an administration reader silently. This step therefore prepares a reviewable
packet rather than changing runtime authorization.

[D7A–D7C proposal](admin-iam-operations-read.local-test.proposed.md) and
[exact OpenAPI](admin-iam-operations-read.contract.proposed.json) define two GETs
for one currently manageable ordinary IAM target: latest persisted invitation
transport metadata and the current actor's own provision/resend/disable/reactivate
events. Self, bootstrap Root, registered dedicated Admin, mixed/foreign Realm and
Staff/Customer targets are excluded. No other-actor audit or original reason,
proof/token/contact/provider diagnostics leave the source. Read audits target
the account (valid V3 FK), commit with final admission/binding checks and have
fixed non-user reasons. No list Staff audit mapping is changed.

Status SENT explicitly means provider acceptance persisted, not inbox receipt or
activation. No worker/SMTP health is invented from one row; stale persisted state
stays distinguishable from effective invitation eligibility. Queries never claim,
purge, decrypt or retry delivery. Neither a read nor a matching account state
resolves an OUTCOME_UNKNOWN POST. A future ordinary sender/worker console remains
outside this narrow read; no global queue, webhook, config or recovery authority.

Review controls executed: `node contracts/iam-operations-review/validate.mjs`
**114 PASS,12 mutation controls,9 schemas,7 local links**, pinned Ajv strict mode.
Intermediate conditional-number schema error corrected by adding explicit integer
types; no validator weakening. `node --check` and whitespace checks PASS. Results
are **PROPOSAL_CONTRACT_ONLY_NOT_RUNTIME**, not live DB/HTTP/UI evidence. Runtime
tests were not rerun because this increment changes proposal/review artifacts
only; previous verified implementation remains at its recorded scope.

No accepted OpenAPI, production source, DDL/migration, grant, Docker flag/image,
account, mailbox, private key, sender policy, S3, commit/push or deployment change.
Both new API/capability definitions await Owner review under AGENTS: “Các path/
DTO/bảng ghi [PROPOSED] phải được duyệt trước khi làm production feature.”
DoR also requires a decision for blocked contracts before business code. Existing
approved IAM/D4/D5/core authorization is preserved; approval is requested only
for the concrete new D7 scope. Full menu6–9 acceptance remains open.

## D7 approved implementation and verification — 2026-11-27

Owner explicitly replied **“tôi duyệt”** to D7A–D7C. This closes the preceding
review gate for this packet only. [ADR0023](../architecture/decisions/ADR-0023-ordinary-iam-operations-read.md)
and [accepted OpenAPI](../../contracts/openapi/admin-iam-operations.yaml) record
the exact two read operations and authority. Result:
**COMPONENT_SOURCE_TEST_READY for bounded ordinary IAM operations reads**.
Full ADM-12/14/16/17, menus6–9, Spec027 and platform acceptance remain separate.

### Delivered behavior

`GET /api/v1/admin/users/{accountId}/invitation-delivery` returns the latest
persisted ordinary invitation's reviewed transport metadata. It does not claim,
decrypt, purge, retry or send. SENT is labelled provider acceptance, never inbox
receipt, opening or account activation. Null is an authorized no-row result, not
an unavailable source. Worker maintenance may be stopped while reading persisted
state. No proof/message/lease IDs, contact, ciphertext, key IDs or provider error
text are selected for the response.

`GET /api/v1/admin/users/{accountId}/my-administration-events` returns only the
current actor's provision/resend/disable/reactivate events on the current ordinary
target. Canonical bounded UTC/type/keyset filters are applied before LIMIT;
cursor binds actor, Realm, target, time window and type. Closed event rows expose
only ID/type/time, not raw reason, correlation, contact or other people's events.

`IdentityAdministration.iamOperations` reuses the current SYSTEM admission and
administration transaction/target lock. Current target checks additionally reject
self, bootstrap Root, registered dedicated Admin, Staff/Customer principals,
foreign Realm and mixed grants. HTTP performs an admission-only target preflight
before query/body diagnostics; every actual read rechecks inside its own complete
transaction. Each200 appends exactly one fixed-reason account-target read audit;
final authority/binding/expiry or audit failures cannot publish the result. No
meaningful activity extension or session/account/grant/outbox mutation by reads.

`ProductionIamOperationsConfiguration` defaults off and shares D5's existing
isolated profile/TLS/environment checks through a flag-parameterized helper.
No change to the independent D5 flag semantics. Enabled Local/Test requires the
existing physical Admin binding, not Staff binding. `JdbcIamOperationsProjection`
uses reviewed SELECT columns, timeout3s and existing runtime privileges/indexes.
No migration, index, role/ACL or sender-policy addition.

Frontend `IamOperations`/closed parsers/private session transport add the two
separate routes under existing ADM-14/16, with current-target lookup, filters,
paging, manual refresh and null/empty/error separation. Detail links in menu6
are shown after the same D7 read establishes ordinary-target eligibility; they
stay hidden for unavailable/excluded targets. Busy/OUTCOME_UNKNOWN workflows do
not expose those links as an alternate receipt/retry path. Menu9 links back to
the two reads. Sidebar keeps9 parent groups/all23 module IDs; existing Technical,
Merchant audit and work admission remain independent. Late bodies cannot refill
data after leaving, and editing a target hides the previous result.

Docker's existing test entrypoint explicitly opts in with
`ARGOPOST_IAM_OPERATIONS_PREVIEW=true`. Both existing preview images were updated,
preserving their volumes, credentials, accounts and invitations. Standard runtime
still defaults off. No Production rollout is authorized by this preview.

### Verification actually run

| Command / gate | Observed result |
|---|---|
| Focused Maven `IamOperationsTests,IamOperationsHttpTests,IamOperationsConfigurationTests,SecurityEventsTests,SecurityEventsConfigurationTests,ArchitectureTests,ArchitectureNegativeFixtureTests` |41 PASS at the initial source checkpoint, including10 D7 methods,8 existing D5/config tests and23 architecture gates; later HTTP preflight revision also passed its10 D7 unit methods in the PG-profile run |
| `IdentityGrantApplicationTests#iamOperationsScopeTransportAuditAndRollback+iamOperationsReadTimeoutFailsClosedAndRecovers` under `-o -Ptestcontainers-postgres` |2 PASS on final production projection; real SMTP/SENT, resend/activation/disable/reactivate, other-actor exclusion, current target denial, state outcomes, filter/keyset/privacy, correct audit, expiry/audit fault rollback and source timeout/recovery |
| `IdentityGrantApplicationTests#iamOperationsReadTimeoutFailsClosedAndRecovers+iamOperationsConcurrentReaderRevocationIsSerialized` under the same profile |2 PASS; three distinct D7 PG methods total across these runs, with timeout repeated after adding delivery-stopped read and real concurrent revocation |
| Concurrent PG authority scenario |Observed waiting advisory lock; in-flight read completes, independent Root disable commits, old reader bearer then401; exactly one account-target read audit. Owned threads stop |
| Frontend `npm test -- iam-operations.spec.ts admin-session.spec.ts admin-identity.spec.ts admin-own-profile.spec.ts internal-navigation.spec.ts` |44 PASS, including private JSON/ETag transport regression for D7 |
| Final UI `npm run test:customer-ui -- iam-operations.spec.ts` |4 PASS: provider wording/links/mobile/old-target hiding; window paging/filter empty;503/retry/401 and READ denial; late response/invalid route |
| Existing Personnel/own-account UI and D5 UI |19 PASS in initial combined run; D5 four cases PASS in later transport-fixed combined run. Results retained at their source scope, not counted as new D7 cases |
| `npm run lint`, `npm run typecheck`, `npm run build`, UI/Docker `build:customer` |PASS; existing Customer chunk-size warning retained; final normal build PASS |
| `node contracts/iam-operations-review/validate.mjs` |127 PASS/12 mutation controls/9 schemas/11 links, with exact accepted/proposed paths/schemas comparison; CONTRACT_ONLY_NOT_RUNTIME |
| Python focused report inventory controls |10 PASS; exact10 unit methods and all3 D7 PG methods required in both report inventories |
| `node scripts/dev/verify-staff-docker.mjs --owned-local-staff-check` |PASS on fresh owned project `argopost-staff-check-299b458bde44`, actual PG/SMTP/Edge/TLS; no API interception |
| Docker genuine D7 journey |Root UI provisions ordinary IAM→actual Mailpit letter→actual IAM UI activation204→Root UI disable/reactivate200→own audit shows real events→account view→logout. Source target/Audience denials, mobile and storage checks PASS |
| Existing flow in same Docker journey |Prior Staff real mail/activation/login/detail masking, secure cookies, audience401/foreign404, paused Staff list503, mode/activation gates and own SYSTEM history checks PASS |
| Source/credential/cleanup checks |34 selected source/test/contract/config files fingerprinted;51 selected diagnostic files checked against49 registered actual fixture credentials, no matches; bound scan only. Four attempted PG targets and owned Docker stack resources absent after checks |

The PG runs use `.demo/menu6-review/pg-d7-*`: final scope/timeout run
`73ca6276-8979-4b3a-b942-e3b750b994d4`, and final timeout/concurrency run
`9e62bd6a-ce75-4a7a-9201-82d6dedbbf38`. Their safe logs and lifecycle metadata
are ignored private artifacts. Docker `safe-d7-result.json`, `safe-result.json`
and `safe-account-result.json` contain finite outcomes. Its390px
`d7-operations-real-https.png` was inspected: document fits; table/nav scroll
inside their own containers, not the document. The user-facing8443/9443 services
are healthy. Staff Root/Staff retain their original pending IDs and both letters
remain in9025; fixture tests did not consume user invitations or choose passwords.

Real EXPLAIN evidence on the small isolated fixture records a representative
actor/target ordered audit query using Index Scan and a representative latest
account/Realm outbox query using Seq Scan+Sort. These are not throughput/scale
claims or the full production query plan. No account/time index was silently
added. The actual endpoint timeout gate proves503/no-success-audit when the
outbox table is exclusively locked, and recovery after release. Production-scale
query/index review remains outside this Local/Test source/test result.

### Retained failures and corrections

- First local Maven attempt could not attach Mockito's agent through the sandbox
  named pipe; stopped that owned process and reran with the required process
  execution permission. No assertion or architecture guard disabled.
- First PG scenario incorrectly expected all session activity timestamps to
  equal session creation even after genuine IAM commands. Changed the assertion
  to compare all timestamps immediately before versus after D7 reads/faults.
  Final scope and expiry/audit rollback scenario passed; production code unchanged
  for that correction.
- Initial D7 UI exposed a real client transport bug: a prefix match treated the
  new operation DTO as a versioned account detail and demanded ETag. Tightened the
  check to the exact account-detail URL, retaining command/detail ETag checks;
  added a focused transport regression and reran unit/UI/Docker.
- Separate UI fixture runs found unfinished asset response disposal during
  context teardown and a cold auth initialization under concurrent builds. Added
  fixture teardown waiting and explicit wait for the authenticated D7 heading;
  kept the data assertions unchanged. Final four-case UI PASS; failures retained.
- An initial all-migration byte comparison against Git blobs detected Windows
  CRLF versus tracked LF. Verified Git reports no migration changes, then compared
  all42 historical SQL contents normalizing only CRLF/LF. V36/V37 exact recorded
  byte fingerprints also unchanged. No SQL file was rewritten for that check.

`d7-privacy-check.json` documents the bounded credential scan; it excludes private
credential/mail/diagnostic artifacts and is not an exhaustive PII audit.
`d7-source-fingerprints.json` records uncommitted source fingerprints and base HEAD.
Existing accepted Identity API bytes remain unchanged; no Flyway repair/new DDL,
new grants/provider, S3 activity, commit/push or Production deployment. No full
hosted CI or full platform acceptance is inferred from these local checks.

[Runbook](../runbooks/local-iam-operations.md) provides the current menu6→7→8→9
journey on the existing IAM preview. This completes the approved D7 core read
packet. General other-actor IAM audit, enterprise jobs/webhooks/configuration,
notification inbox, MFA/incident/privacy/retention remain separate contracts and
the D4 Staff-list/audit pause remains in force.

## Menu9 work-center hardening and D8 review packet — 2026-11-27

Historical pre-approval checkpoint. The D8 approved implementation section below
supersedes its proposed/not-implemented status; menu9 UI evidence stays scoped.

The next increment changes `AdminWorkCenter.tsx` and its existing Dashboard UI
suite: account tabs now have roving focus (Left/Right/Home/End), linked tab/panel
semantics, and a closed query allowing only one recognized `tab`. Duplicate,
unknown or foreign query keys render an alert before mounting private work data;
selecting a valid tab recovers to the canonical URL. Existing Backend authorities
and Merchant work source remain unchanged. The IAM-only account center uses its
own existing navigation and is unaffected.

`npm run test:customer-ui -- admin-dashboard.spec.ts`: **27 PASS**, including two
new regressions. This is an Edge UI suite with intercepted fixtures and its own
loopback static server, not a fresh real Backend/Docker acceptance run. Its
Customer-mode build completed; `npm run lint` and `npm run build` (including
TypeScript checking) also PASS. Existing chunk-size/NO_COLOR build warnings are
retained. No backend, SQL, migration or accepted API changes in this increment;
Maven/PostgreSQL/migration/Docker checks are not repeated for these UI-only edits.
The two existing user preview images have not been rebuilt by this increment.
Local logs: `.demo/menu6-review/d8-work-center-{ui,lint,build}.log`.
Proposal controls: **112 PASS**, including15 mutation controls across7 schemas;
not runtime evidence. All34 previously fingerprinted D7 files and the canonical
Admin DOCX fingerprint remain unchanged. Safe scoped checkpoint:
`.demo/menu6-review/d8-safe-result.json`; no preview/data mutation was performed.

Next proposed scope is [D8 startup configuration inventory](admin-platform-configuration-read.local-test.proposed.md),
with its [exact proposed OpenAPI](admin-platform-configuration-read.contract.proposed.json)
and [review controls](../../contracts/platform-configuration-review/README.md).
It reads eight fixed, non-secret startup booleans for an existing dedicated
Technical Admin; it does not edit flags or supply absent config version/approval/
rollout sources. D8 is **BLOCKED_CONTRACT / NOT_IMPLEMENTED**, pending explicit
review of D8A–D8C under AGENTS/DoR. No new grant or runtime flag has been registered,
and Staff-list/audit remains paused. Menu6–9/Spec027 full acceptance remains open.

## D8 approved startup configuration read — 2026-11-27

Owner explicitly approved D8A–D8C. [ADR-0024](../architecture/decisions/ADR-0024-local-test-startup-configuration-read.md)
and [accepted OpenAPI](../../contracts/openapi/admin-platform-configuration.yaml)
freeze the implementation. **COMPONENT_SOURCE_TEST_READY only for D8**, not full
ADM-13, BC350/351, menus6–9, Spec027 or shipment/Production acceptance.

### Implemented source and boundaries

- Platform public `AdminConfigurationFacts` and `StartupConfigurationFacts`
  capture eight exact non-secret Boolean keys once after successful startup.
  Source is immutable, no arbitrary environment enumeration/provider calls,
  false-success rows, versions, approvals or rollout records invented.
- Identity startup binding check and existing `AdminAdmission` retain current
  dedicated SYSTEM entry+technical authority, physical LOCAL/TEST binding and
  read-only RR/lock/expiry boundaries. Workflow `AdminConfigurationHttp` composes
  public ports, rejects query/body after authority, checks snapshot time/shape,
  and returns safe finite errors/private headers. Exact GET is explicitly admitted
  by the Spring Security chain; no mutation method/permission expansion.
- Default-off `platform.admin-configuration-read.enabled`, SANDBOX/direct TLS/
  forwarded NONE. No schema, DB role/ACL, business data/command or provider change.
  No persisted configuration-read audit or idle extension; safe request trace.
  Staff-list/audit stays paused. Configuration true does not imply runtime health.
- UI ADM-13 has strict environment-bound decoding, local key/owner filters,
  refresh of the same snapshot, health link and explicit missing-source coverage.
  Failures clear rows; unmount/authority invalidation blocks late response. Table
  scrolls locally at390px and has labels/keyboard focus. No browser storage.
- Docker test host composes current source. A separate image/tag and owned
  verifier create fresh dedicated Admin invitations using existing offline owner
  interfaces. Existing IAM/Staff launchers/images/volumes/accounts are preserved;
  they do not opt into D8 or get new grants. [Runbook](../runbooks/local-platform-configuration.md).

### Verification and exact evidence scope

Run root `.demo/menu6-review/`; Node24.13.0/npm11.6.2, Java21, PostgreSQL18.6,
native Edge and Docker Engine. No hosted CI or exhaustive platform regression.

| Command / gate | Result and artifact |
|---|---|
| Maven offline `-Dtest=StartupConfigurationFactsTests,AdminConfigurationHttpTests,ArchitectureTests,ArchitectureNegativeFixtureTests,DockerIamLocalRuntimeTests test` |35 PASS at initial full D8 checkpoint: source6, HTTP5, architecture11+12 negatives, Docker mode1; `d8-backend-final.log` |
| Maven offline `-Dtest=AdminConfigurationHttpTests test` after adding Customer audience negative |6 HTTP PASS, supersedes the five-case HTTP checkpoint; `d8-http-audience-final.log`. Combined distinct focused backend methods36, not one36-case run |
| Maven `-Ptestcontainers-postgres -Dtest=IdentityGrantApplicationTests#adminConfigurationScopeSnapshotBindingAndNoWrites+adminConfigurationFinalExpirySourceFailureAndClockBack+adminConfigurationTimeoutRecoveryAndConcurrentRevocation test` |3 PASS on final source; `d8-postgres-final.log`, owned `pg-d8-249ee309-2b97-4484-aacc-d5d7b7be418c/d8-junit.xml` |
| `npm test -- platform-configuration.spec.ts internal-navigation.spec.ts admin-own-profile.spec.ts iam-operations.spec.ts` |17 PASS, `d8-frontend-regression.log` |
| `npm run test:customer-ui -- admin-dashboard.spec.ts platform-configuration.spec.ts` + final D8 rerun |Existing Dashboard27 PASS; initial D8 two failures corrected; final D8 four PASS in `d8-ui-final.log`. Intercepted UI fixtures, not native Backend evidence |
| `npm run lint`, `npm run build` including typecheck; Customer-mode build via UI runner and Docker |PASS, `d8-lint-current.log`, `d8-build-current.log`, `d8-ui-final.log`, `d8-docker-build-final.log`; retained chunk-size/NO_COLOR and dependency metadata warnings |
| `node contracts/platform-configuration-review/validate.mjs` |Strict schemas/negative/mutation checks and accepted/proposed equality PASS; `d8-contract-final.log`. Structural evidence only |
| Python report inventory controls |10 targeted PASS in `d8-report-inventory-final-complete.log`; source list exactly473 registered PG methods. Full145-case control suite was stopped before completion; no full-control-suite PASS claim |
| `docker build -f infra/docker/iam-local.Dockerfile -t argopost-configuration-check:local .` then `node scripts/dev/verify-configuration-docker.mjs --owned-local-configuration-check` |PASS on final image; `d8-docker-runtime-final.log`, project `argopost-configuration-check-5775eb41365f` |

Real PG proves current scope/physical binding and readonly RR, stable startup
snapshot, unknown query rejection before source, no audit/activity/idle changes,
source fault/clock reversal/final expiry without published flags, bounded pool
timeout and recovery, and serialized concurrent canonical Admin revocation.
Technical permission is separate; entry-only read denied before source. Isolated
startup context wrong physical environment fails, correct environment succeeds.
Customer bearer with valid signature but different issuer/audience is rejected
before current-session/admission/source in a focused guard test; this is not a
genuine Customer signup browser acceptance claim.

Native owned Docker has genuine Root/Staff and dedicated Technical/entry-only
Admin mail invitations, UI verification/password selection and real login. It
proves Technical configuration→health→own profile→logout, IAM403, entry-only403,
Staff401, arbitrary-key400, eight exact flags, restart snapshot time retained,
safe headers, pinned browser TLS + trusted CA/wrong-hostname denial, local filters,
keyboard/mobile390px/no browser storage. `safe-result.json`,
`safe-configuration-response.json`, `configuration-real-https.png` and
`safe-cleanup.json` are in the owned project directory. Actual native DTO also
passes the accepted JSON Schema. Screenshot was visually inspected.

### Failures retained and corrected

- Initial PG scope fixture tried to log in Root with the dedicated Admin fixture
  password; Root had its own generated password. Removed that invalid fixture
  assumption. IAM denial is instead proven by genuine Root login in native Docker.
  Reran scope then consolidated all3 PG cases on final source; assertions kept.
- Initial UI had a malformed option tag, unsupported matcher and missing `/me`
  fixture. Corrected them before successful typecheck/unit. UI label association
  is now explicit `htmlFor`/ID; denial assertion targets visible page content.
  Final4 UI PASS, prior Dashboard27 evidence retained.
- First native run failed before exact diagnostic capture; second isolated run
  showed403 `AUTHORITY_REQUIRED` before the new controller. Added the reviewed
  exact GET to Spring Security's authenticated allowlist. No role/permission
  bypass. Final owned Docker flow passes; both failed projects cleaned too.
- Broad report-control run exposed stale inventory totals/prefix grouping after
  the new PG methods. Updated exact total473 and included the D8 prefix group,
  keeping source-list equality and no-skips guards. Corrected10 focused inventory
  controls PASS. Broad run was stopped after39 markers, not reported as passed;
  an attempted focused command used a nonexistent test name and was corrected.
- The previous turn's scope rerun was not executed when automatic approval review
  could not complete due its usage limit. It was executed successfully after the
  user's continuation; no approval check was bypassed.

Bounded privacy/fingerprint artifacts: `d8-privacy-check.json`,
`d8-source-fingerprints.json`, `d8-owned-cleanup.json`. Selected logs/JUnit/safe JSON
were checked against actual private fixture values; this is not an exhaustive
PII audit. All42 historical SQL contents remain unchanged after CRLF/LF-only
normalization against HEAD; accepted Identity API bytes and Admin DOCX fingerprint
unchanged. Three owned PG/Ryuk/volume runs and three native projects absent after
cleanup. Both user preview app/PG/mail containers remain healthy at8443/9443;
no credential change, preview rebuild/restart, S3 action, commit/push or deploy.

Next work remains deeper menu7 job/webhook/config mutation sources or separately
reviewed menu8/9 capabilities; D8 itself adds no change approval, rollout, rollback,
enterprise audit/report/export, Admin notifications or MFA/session inventory.

## Core work → scoped audit → source navigation — 2026-11-27

Owner requested continued core delivery across menus6–9. This increment reuses
existing Merchant work/audit/detail APIs and approved current assignments; no new
wire, permission, role, SQL, source or ADR is introduced. Mapping: Admin Full DOCX
ADM-16 paragraphs0577–0583 (explorer/approval history/source drill-through), ADM-17
0604/0606/0624 (own queue, handoff history, current context), existing Spec003
Merchant governance contracts. Spec027/full ADM-16/17 acceptance remains open.

Implemented `audit-navigation.ts` closes local URL parsing to domain/targetId/
from/to/page, enforces current existing bounds and maps Vietnam calendar days to
the same half-open UTC API interval/page size20. Query/page survives canonical
navigation and browser history. Unknown/duplicate/invalid query never silently
falls back to a broad audit read. No body/URL actor authority or arbitrary return
URL is accepted.

`MerchantApplications` links the selected policy-authorized record to menu8 only
when its current context includes audit.read and no command is busy/uncertain.
`MerchantAudit` binds the response to domain/target/page and clears old rows on
refresh/error; late responses cannot populate another query. Source links require
the existing Merchant entry plus application.read/org.read hint, with fresh
Backend authority on the destination. Audit-only readers do not gain source read
or mutation rights. Applied filter/date window is explicit; no export controls
or comprehensive historical coverage is invented.

`MerchantOrganizations` accepts an exact organizationId deep link, reads only
that source, blocks malformed/duplicate/foreign query and suppresses stale target
detail. Browser Back/Forward query changes while a lifecycle command is busy or
OUTCOME_UNKNOWN retain the original selected command/receipt binding. The
existing same-key retry and one step-up proof survive; source-link work does not
silently reset a pending command.

Verification:

- Node24.13.0 `npm test -- audit-navigation.spec.ts internal-navigation.spec.ts`:
  nine PASS. Lint/typecheck/normal build and Customer-mode UI build PASS.
- Edge fixture suite `admin-dashboard.spec.ts`:29/30 PASS at the full checkpoint;
  new organization fixture used an invalid origin enum. Fixed it to the accepted
  `LOCAL_OPERATOR_PROVISIONED` without weakening decoder. Final focused two-case
  organization run PASS (including enhanced uncertain-command Back/Forward),
  completing30 distinct current UI cases across runs. Native application flow
  is independent evidence; intercepted fixtures alone are not acceptance.
- Real PG18.6/SMTP/HTTPS/Edge `merchantV42RealHttpsReviewerFlow` PASS on final
  application-navigation source, after the initial native checkpoint also PASS.
  Owned fixture grants existing task.read/audit.read via canonical offline scope
  operator, not production grants. My Queue→assigned source→BEGIN/checklist/READY
  commands→exact target audit with persisted BEGIN_REVIEW/READY_FOR_DECISION→fresh
  source→Back→Profile/logout. Exact foreign resource404/anonymous401, mobile390px/
  storage/TLS gates retained; DB still checks one event per command, version6,
  and no Organization created. The browser host composes existing audit/work
  controllers through public ports; no new runtime production code.
- Two targeted report/source-inventory controls PASS; no new test method/suite
  identities or guard exclusions. Full hosted CI/full platform suite not run.
- Local artifacts prefix `core-audit-*`; final native directory
  `pg-core-audit-4d17922b-f4d6-46b9-909e-5cb77ee86a3c`, private browser subdirectory
  `admin-browser-5f115c1b-abf9-4fbb-ade4-b73ae9d3a22e`. Safe browser report PASS;
  `audit-source-real-mobile.png` visually inspected from the initial passing run.
  `core-audit-privacy-check.json` passes19 selected diagnostics against26 actual
  fixture values;10 source fingerprints and six unchanged D8 production Backend
  files recorded. Accepted API bytes and42 historical migration contents remain
  unchanged. `core-audit-owned-cleanup.json` verifies both owned PG/Ryuk/volume
  runs absent; both user preview app/PG/mail stacks remain healthy.

No full audit/report/export, Admin notification feed, account MFA/session
inventory, jobs/webhooks or configuration mutation is completed by this change.
IAM D7/D8 authority contracts and Staff-list/audit pause remain unchanged. User
preview images were not rebuilt/restarted, and no account/password/mail/S3 state
was modified there. [User flow](../runbooks/admin-core-menus-6-9.md).
