# Portable ArgoPost Local/Test baseline

This root Compose stack is separate from the legacy Windows demo launcher and
its database/JAR. Prerequisites: Git, Docker Engine/Desktop with Compose v2.20+
(including Linux containers), internet for initial image/build downloads, roughly
6GB Docker memory and10GB free Docker storage. No host Java/Node, AWS profile,
Gmail secret or private `.demo` artifact is required to start it.

## Start

After cloning the released revision (see PR/Owner release report), from its root:

```sh
docker compose up --build -d
docker compose ps
```

Compose builds the project tools image once through `material`. Both
`bind-local` and `bind-admin` use that same local image. They keep their
own commands and volume mounts. To build separately before starting a new
installation, use the same project name and environment for both commands.

```sh
docker compose build material migrate backend web
docker compose up --no-build -d --wait --wait-timeout 420
```

The optional `.env` file can supply the project name, ports and the explicit
Backend inputs listed in `compose.yaml`. Start from `.env.example`. Keep the
feature switches off and policy fields empty until the target is authorized.

The commented Spring inputs in `.env.example` are optional. Compose forwards
them to the backend only when supplied. An unset key preserves the mounted
runtime setting or the application default. Sorting depends on both Network
and Coverage, and Trip planning also requires Manifest and a Courier environment
matching the site environment. Incident handling and destination reads have
separate switches. These settings do not provision accounts, site grants or
policies. Do not enable them on an unapproved target.

The default project is `argopost-baseline`, with
Web `https://localhost:5443`, Mailpit `http://localhost:8025`. Use exactly
localhost for browser origin/cookies; changing the port after initialization
fails closed rather than rotating credentials. Use a separate project for a
different isolated installation. PostgreSQL/backend/scanner ports are not
published. The mail UI is loopback-only and holds synthetic Local/Test mail.

First boot builds Web and the one Spring Boot artifact; generates unique keys,
private CA/certificates and DB credentials into named volumes; creates canonical
NOLOGIN prerequisites in a NEW PostgreSQL18 cluster; applies the Flyway migrations from this revision;
binds LOCAL Staff/Admin physical environments; then starts the application.
The existing BRC-ACL-01 operator is separate from runtime/migrator, has only its
approved membership and performs canonical idempotent ENV_BIND. SYSTEM remains
INACTIVE. No Root/Admin/Staff/Customer, Merchant, permission or Shipment is seeded.

Current accepted pilot is ROAD_STANDARD, four SIM routes, Station Drop-off and
UNPAID. Booking is not acceptance, label is not custody, acceptance is not
transport/delivery/payment. This baseline does not activate Pickup, COD, Finance
collection, Spec012 or deferred Menu2 execution.

## Trust the generated local CA

The CA is unique to this installation. Export only its public certificate:

```sh
mkdir .local
docker compose cp web:/run/web/ca.crt .local/argopost-local-ca.crt
```

If `.local` already exists, keep it. Import this certificate using your OS/browser
trusted local certificate procedure, then open `https://localhost:5443/`.
Verify the exported fingerprint belongs to this exact local Compose project.
Never export the CA private key, database passwords, runtime properties or
invitation proofs into Git/chat. No trust-all TLS or HTTP authentication fallback.

The frontend terminates HTTPS and proxies `/api` to Backend HTTPS with certificate
verification and original Host/Origin. No X-Forwarded authority is accepted.
Mailpit and real ClamAV share Backend's network namespace so existing strict
127.0.0.1 transport/screening guards stay intact. Neither is a cloud adapter.
Merchant evidence uses private filesystem storage outside all public roots.
Do not disable the scanner to make an upload pass; unhealthy scanner means the
Merchant-evidence path is unavailable. Antivirus databases may require an initial
public signature update; no customer/cloud credential is used.

## Initialization and use

### Retaining an existing LOCAL/TEST installation

An initialized installation can use the same Backend/Web Dockerfiles with
`infra/local/compose.existing.yaml`. The override requires Compose 2.24.4+,
explicit existing PostgreSQL/Mailpit/scanner volume names, the original bootstrap
password file and private container-ready runtime/TLS directories. It excludes
fresh-install bootstrap and migration jobs from a normal `up`. Do not enable
the `fresh-install-only` profile on imported data. Do not regenerate signing
keys, substitute database credentials or seed completed business outcomes.

The import retains a loopback-only PostgreSQL setup connection on 25433 by
default (`ARGOPOST_EXISTING_PG_PORT`). The fresh-install stack remains unexposed.

The runtime properties must retain the original database, runtime principal,
issuers and keys, use `postgres:5432` and port 8443 inside the network, and use
loopback SMTP 1025/scanner 3310 in the Backend namespace. Nginx must verify the
actual imported Backend certificate name and chain. Keep private material out
of Git and Docker build contexts. Set `COMPOSE_FILE` in the ignored local `.env`
to `compose.yaml;infra/local/compose.existing.yaml` on Windows (colon on Linux).
Then normal `docker compose up -d`, `ps`, `logs` and `stop` manage the whole stack.
Verify effective configuration before switching and compare business IDs after
restart. Importing storage does not create missing accounts, Merchant memberships
or grants; those still use their canonical provisioning and acceptance workflows.

The existing-install override also forwards the existing Pickup and Cashier
`VITE_` build inputs listed in its `web.build.args`. They default to disabled.
Set only authorized features after Backend/schema/provider readiness is verified;
Cashier requires the exact Station UUID, display name and business timezone.
Rebuild Web after changing these inputs. UI switches never replace server-side
permission, membership, policy, custody or financial checks.

### Explicit persistent M5.2 compatibility

`persistent-exception-compatibility/V99__persistent_exception_compatibility.sql`
is an opt-in TEST migration location after96.3. It reuses the reviewed failure,
reattempt and Handback definitions in one forward transaction. Existing migration
files/checksums remain unchanged. Bind Flyway placeholder `persistentTestDatabase`
to the exact authorized `argopost_admin_uat_…` installation; another target fails
before schema changes. Normal `docker compose up` does not apply this location.

The current eleven-table Finance coverage retains the original non-COD freight
source and proves the seven FIN-03 relations through their exact columns,
constraints/FKs, immutable/commit trigger definitions and function fingerprints.
Unknown relations or lost proof fail closed. No historical Booking or financial
fact is backfilled. Cancellation remains fresh non-COD Drop-off only; a known
excluded historical/COD/Pickup Booking can still pass the independent Intake
cancellation check. An existing cancellation continues to block Intake and its
original receipt remains recoverable.

The four new exception permissions are finite/exact-site and purpose-bound.
`identity.workforce-management.exceptions-enabled` defaults off and requires the
existing TEST Cashier/workforce composition. It admits definitions, never grants.
Use only approved actors, sites, cap and original expiry. Site capabilities and
versions need no change. The pre-Intake profile requires
`shipping.pilot.cancellation-database` for this exact persistent installation.
Failure, reattempt, Courier Handback and Station Handback keep their independent
existing opt-ins. The Operations browser guard also requires the existing
reattempt or Station Handback opt-in, respectively, with the `test` profile,
TEST environment and enabled failed-delivery parent. Admission rechecks that
switch with the original HTTP operation; turning it on grants no site authority. Customer/physical Return remains disabled until its own
prerequisites and authority are satisfied.

Web build args `VITE_DISPATCH_REATTEMPT_ENABLED`, `VITE_PRE_INTAKE_TEST`,
`VITE_STATION_HANDBACK_ENABLED` and
`VITE_WORKFORCE_EXCEPTIONS_ENABLED` default to `false`. Rebuild Web after an
authorized change. The grant form exposes only the four new purpose-appropriate
options when explicitly enabled; reading current Pickup/COD/Cashier grant history
does not authorize issuing those grants. These switches confer no server authority.

`VITE_CUSTOMER_RETURN_ENABLED=false` separately controls the existing Customer
Return request consumer in Personal/Business shipment detail → Support. With an
authorized TEST activation, it reads own request history, verifies the selected
Parcel set through `/actions/preview`, requests explicit confirmation and uses
the original command for receipt recovery. Business requires current
`shipment.actions.manage` at the shipment Facility. The Backend still verifies
all current sources and permissions. A request receipt is not Return approval,
physical receipt, custody transfer or RETURNED. This input does not activate
`shipping.pilot.customer-return-enabled`, migrations, grants or physical Return.

The approved successor/POD amendment is
`persistent-reattempt-pod-compatibility/V100__reattempt_pod_release_compatibility.sql`.
Use its explicit TEST location after V99 with the same exact
`persistentTestDatabase` binding. It preserves existing signatures/ACLs while
resolving a committed same-Courier V94 successor against its original two-party
Release and enforcing failed history on POD inserts and deferred commit. It adds
no Release, custody movement, grant or Return writer. Both old function-body
fingerprints are checked before atomic replacement. Reuse final-source CI,
backup/readiness and the canonical migrator; do not edit or repair applied files.

Create a synthetic personal account at `/register`, read its actual OTP in the
local mail UI, verify and log in at `/login`. Do not use real customer data.
No shared password exists in the repository. Contacts do not become accounts.

Business and internal identities retain their canonical controlled onboarding.
Merchant Application needs a published policy, independent reviewer/decider,
genuine contact/evidence, Organization activation and explicit approved shipping
grant/contract. Admin needs verified isolated Initial Root/SYSTEM workflow and
dedicated READ grants; Operations needs dedicated verified OPERATIONS purpose
and current exact-site assignments. A fresh `/admin/login` or `/ops/login` is
reachable but does not itself grant authority. BRC environment binding is not
approval to provision identities or activate SYSTEM. Use the existing approved
operator runbooks and appropriate exact target authorization, never INSERT/UPDATE
accounts/grants/custody to manufacture a demo. Actual isolated S1 test fixtures
exercise those workflows separately; they do not seed this persistent volume.

## Health, restart, and read-only verification

```sh
docker compose ps
docker compose stop
docker compose up -d
```

Ordinary restart reuses all named volumes, keys, role credentials and immutable
Flyway history. Jobs rerun validation and the same bound requests; no duplicate
account/grant/binding audit. Backend health checks actual runtime SQL connectivity
and HTTPS; Web health checks HTTPS through its verified Backend proxy. These are
container probes, not invented Admin platform-health metrics.

If Compose reports a host port in use, match the failed loopback binding to
`web` (`ARGOPOST_WEB_PORT`, default 5443) or `backend` (`ARGOPOST_MAIL_PORT`,
default 8025). Mailpit shares the backend network namespace. Check who owns
the port before retrying. Keep an existing installation's origin and volumes intact.
For a new installation, select free, distinct ports before first boot.

Mailpit and ClamAV share the backend's loopback network. Stop and start the
project as a unit. A standalone backend restart can strand both services in
the previous network namespace even while their own probes still pass.
If the verifier reports `sharedLoopback=false` after such a restart, check
the selected project and keep the same Compose files and environment.
For an unchanged backend container, run `docker compose restart mail scanner`
once the backend is ready. If the backend container was replaced, recreate
both companions with `docker compose up -d --no-deps --force-recreate mail scanner`.
Wait for healthy services and repeat verification before processing uploads
or requesting email codes. Keep the named volumes.

If the backend is unhealthy, inspect its latest probe on the selected project.

```sh
docker inspect --format '{{range .State.Health.Log}}{{println .ExitCode .Output}}{{end}}' "$(docker compose ps -q backend)"
```

| Probe output | What to check |
| --- | --- |
| `ARGOPOST_BACKEND_RUNTIME_MISSING` | Check the read-only runtime mount and the material service. The database name, password file and CA certificate must exist and be readable. |
| `ARGOPOST_BACKEND_DATABASE_UNAVAILABLE` | Check PostgreSQL readiness and the backend database connection. The HTTPS check has not run. |
| `ARGOPOST_BACKEND_HTTPS_UNAVAILABLE` | SQL succeeded. Check backend startup and the local TLS certificate. Keep certificate verification enabled. |

A successful probe exits with code 0 and no output. The probe does not print
credentials, connection errors or response bodies.

Optional developer verification (Python3, with Docker available):

```sh
python scripts/dev/verify-compose.py --project argopost-baseline
```

It reads the explicit target only and prints non-secret role/ACL, history and
health metadata. Record cold and restart results; migration scripts/checksums,
operator boundary, environment receipts and data must remain consistent. The
initial empty-account snapshot is distinct from later explicitly created test
accounts. No scripts repair roles, clean Flyway, truncate or reset volumes.

Optional synthetic Customer smoke (Node24, frontend npm dependencies and
Playwright Chromium, required only for the test): export public leaf certificate
`docker compose cp web:/run/web/web.crt .local/argopost-web.crt`, then run
`node infra/local/browser-smoke.mjs`. It pins that certificate's SPKI and uses real
local SMTP OTP. Each invocation creates one new example.invalid Customer without
privileged grants or deletion of account history. On Windows process-local
ARGOPOST_BROWSER_CHANNEL=msedge uses installed Edge; CI uses Chromium. Custom
ports use ARGOPOST_SMOKE_ORIGIN and ARGOPOST_SMOKE_MAIL. No secrets are output.

Rollback is target-only `docker compose stop`; retain volumes and investigate.
The old Windows `scripts/dev/local.cmd` remains unchanged for its existing demo
and must not be pointed at this database or updated with a WIP JAR.

## Resource and data preservation

Image/build/DB storage follows Docker Desktop's configured disk image location;
do not move it or prune unrelated resources. Container build caches stay in the
daemon. Host verification logs/Maven evidence should use a workspace directory
on a disk with capacity. No AWS credentials, home directory, Docker socket or
host database volume is mounted into an application container.

**Destructive reset is not an ordinary command.** No reset helper is enabled in
this release. If a developer separately consents to discarding one disposable
installation, first verify its project/container/volume labels, export and test
a backup, and list the exact local volumes to remove. Never copy a generic
`down -v`/prune command into routine startup or operate on another team's project.

## Optional dedicated Courier POD storage

The default Compose file does not create or mount Courier POD storage. When the
exact LOCAL/TEST target has separate activation authority, add the optional
`infra/compose/courier-pod-storage.yaml` overlay to its existing Compose command.
It selects the existing filesystem provider at `/app/private-courier-pod`, backed
by the project-scoped `courier_pod_evidence` named volume. The Backend image creates
that empty directory as UID/GID10001 with mode0700; Docker initializes a new empty
volume from those image attributes. There is no root/init container or runtime
chmod/chown of an existing volume. Wrong existing ownership/mode must fail closed;
do not repair or reset another feature's data to make startup succeed.

Configuration-only inspection (does not create volumes or start services):

```sh
docker compose -f compose.yaml -f infra/compose/courier-pod-storage.yaml config --quiet
```

The overlay sets only `ARGOPOST_COURIER_POD_PRIVATE_ROOT` and
`ARGOPOST_COURIER_POD_EXCLUDED_ROOTS`. It preserves all eight original volumes,
Merchant/Claim storage at `/app/private-evidence`, public media, and the existing
pinned ClamAV/network-namespace wiring. POD remains disjoint from both public and
other-feature private roots; a nested path such as
`/app/private-evidence/courier-pod` is rejected by the existing production guard.
No static/HTTP route exposes the new volume. SourceTest/Native TLS is separate.

This prepares storage only: it does not enable POD/Delivery/retention workers,
change accepted policies, apply migrations, provision actors/scopes, or open a
finite business window. Required backend flags, exact target permissions and
readiness remain independently fail closed. Merely publishing or inspecting this
overlay authorizes no shared-target create/mount/start, Production use or data
cleanup. Retain an existing volume on stop/recreate; never use a generic reset or
volume prune as part of this workflow.

## Courier/mobile

Mobile is an Expo57 host/device process, not an Android emulator inside Compose.
The existing host commands remain `npm ci`, `npm run typecheck`, `npm run lint`,
then `npm run start:go` from `app/frontend/mobile` where applicable. No Courier
admission/DeliveryRun/POD capability is created by containerizing Web. A physical
device needs separately reviewed network binding and CA trust; do not expose
this loopback stack to LAN or claim device validation without testing it.

## Release and handoff

Use the exact release SHA from the execution report/PR; do not assume dirty local
source equals develop. Hoàng and Triết must verify that SHA and their own clean
start before claiming three-machine parity. Spec012 stays PROPOSED/BLOCKED.
Temporary baseline integration writer is Nam; operational domain source handback
requires explicit path/version and independent consumer ACK. No team ACK is
implied by this document or by a single-host clean-clone test.

## Final stabilization · existing TEST restore

A fresh root deployment provisions the baseline. It does not recreate the
historical demonstration users, grants, shipment receipts or private evidence.
Keep the existing stack and its Compose project intact. Use a different project,
new volumes and an unused loopback port for recovery. Never point two PostgreSQL
processes at the same data directory.

For a historical V110 TEST backup, use the exact release checkout for both
build contexts. The existing profile already builds from the repository root.
An external worktree-specific build overlay is unnecessary. Prepare a private
environment file outside Git with the variables required by
[compose.existing.yaml](../../infra/local/compose.existing.yaml). Supply
the restored PG, mail and scanner volume names, restored private runtime and
Web TLS directories, nginx configuration, bootstrap file and approved build
flags. Bind the new origin in both Web and staff/customer settings. Preserve
the original deployment binding. Verify TLS, permissions, expiry and signatures.
Keep POD and evidence stores separate. A PG-only restore cannot certify file
availability or prove new delivery.

1. Verify the physical backup with PostgreSQL 18 `pg_verifybackup`. Restore it
   into an empty isolated volume. Match the server identity, database OID,
   current version, object permissions and business-table fingerprints before
   allowing test actions. A logical import alone cannot preserve those bindings.
2. Use a fresh checkout that preserves Git line endings. On Windows, clone with
   `git clone --config core.autocrlf=false --single-branch --branch <release-ref> <source> <new-directory>`
   and verify the exact release SHA before exporting. Changing this setting
   after checkout leaves existing files unchanged. Some historical migrations
   contain CRLF, so converting every file to LF also breaks archive hashes.
   Reconstruct the historical SQL archive in a new directory from the repository
   root with `python scripts/runtime/export_restore_sql.py <new-directory>`.
   This offline step does not execute SQL or start a service. It reproduces
   the 105 historical files including the three pinned TEST variants. Validate
   filenames and SHA-256 hashes against the preserved archive, then validate
   against the backup's Flyway history. V110 follows V108 on this path.
   V109 belongs exclusively to the disposable road-service fixture. Never
   substitute V109, edit history, or repair a checksum to match.
3. Render the existing configuration with the command below. Before starting
   any services check the project, all volume names, loopback bindings, network
   isolation, active image revisions and the foreground checkout. Explicitly
   set the same unique COMPOSE_PROJECT_NAME in the private environment file
   to avoid reusing image tags. Keep one-shot fresh installation jobs off.

   ```sh
   docker compose -p ap-test-restore --env-file <private-env> -f compose.yaml -f infra/local/compose.existing.yaml config --services
   docker compose -p ap-test-restore --env-file <private-env> -f compose.yaml -f infra/local/compose.existing.yaml config --volumes
   ```

   Expect only backend, mail, postgres, scanner and web. The three external
   volumes above do not contain the private evidence. Changing the project name
   also changes the two project-scoped volumes. For `ap-test-restore` these are
   `ap-test-restore_private_evidence` (Merchant and Claims) and
   `ap-test-restore_private_courier_pod` (Courier POD). Inspect the resolved
   volume names locally with `config --format json` under `volumes.*.name`.
   Do not publish the full configuration.

   Before starting the Backend, restore both private volumes from the same
   checkpoint as PostgreSQL. Verify file counts, digests and ownership against
   the backup. Never attach the live volumes. If either backup is missing or
   mismatched, stop here. Compose can otherwise create empty volumes while the
   database still reports accepted evidence.

4. Only on a verified isolated copy use that same command prefix with
   `up --build --wait -d`. Recheck all five services, certificate chain, original
   receipts, negative permissions and the stored evidence. Stop and start
   this project only, then compare again. To roll back, stop the isolated
   project and return to the untouched original stack and revision. Keep
   the failed clone and its evidence. Never downgrade the database in place.
