# Backend CI verification

**D1-05 DONE — post-merge verified 2026-10-14.** PR #5 merged to develop/f50c897;
[push run 38512345091](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/38512345091)
PASS: architecture 23/no skip, H2 40/eight named PG skips, PG18 48/no skip,
guard 14 each. Reports/digests, fresh Maven/JDK21 and isolated PG verified.
Active ruleset25049940 targets develop: three required GitHub Actions contexts,
strict policy/no bypass actors. [Official closure/evidence](../implementation/d1-05-ci-evidence.md#post-merge-verification-and-official-closure--2026-10-14).

Workflow: [Backend verification](../../.github/workflows/backend-verification.yml).
Scope: approved backend CI task; no deployment/business changes. Full Feature001/
Day1 remain open; no deliberately red production PR claim.

## Triggers and required checks

PR targeting `develop`, push to `develop`, and manual `workflow_dispatch`.
No path filter or privilege-bearing `pull_request_target`. Matrix jobs have stable
names: `Architecture gate`, `Backend default / H2`, `Backend PostgreSQL 18`.
Each runs independently on `ubuntu-24.04`; fail-fast is disabled so all results
remain visible. Timeout 30 minutes, read-only contents permission, checkout does
not persist credentials, concurrent superseded runs are canceled.

Actions use full commit SHAs for checkout v7.0.1, setup-java v6.0.0 and
upload-artifact v7.0.2, checked against official release tags. Review SHA updates
explicitly; do not replace them with floating tags. Java uses Temurin major `21`
as explicitly approved for the setup-java repair. The earlier `21.0.10+7` selector
failed resolution in the real runner. `Record resolved Java version` logs the
selected patch/build using `java -version`; the verify script still rejects any
major other than 21. Boot 4.1.1/Maven 3.10.0 remain unchanged.
Sources: [GitHub supply-chain guidance](https://docs.github.com/en/actions/reference/security/secure-use),
[checkout releases](https://github.com/actions/checkout/releases),
[setup-java v6](https://github.com/actions/setup-java/releases/tag/v6.0.0),
[upload-artifact releases](https://github.com/actions/upload-artifact/releases).

An executable workflow alone does not enforce merging. The maintainer has now
configured `Protect develop - Backend CI` /25049940 on `refs/heads/develop`.
Read-only API review verifies three contexts with GitHub Actions source/app15368,
strict policy, no exclusions/bypass actors. Effective branch rules require PR/
conversation resolution and deny force pushes/deletions; approval count is zero.
Codex did not change repository settings.
[Official required-status-check behavior](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches).

## Execution and discovery

All jobs run `python3 -B -m unittest discover -s scripts/ci -p 'test_*.py' -v`
then `bash scripts/ci/run-backend.sh <architecture|h2|postgres>`.
The Unix wrapper is tracked without execute permission; invoke it with Bash.
Do not replace it with a runner-installed Maven or use the Windows cmd script.

Every verification job starts with an empty `$RUNNER_TEMP/d1-05-maven`. A nonempty
home fails before bootstrap. The wrapper distribution is always downloaded and
verified separately. Explicit [settings](../../scripts/ci/maven-settings.xml)
exclude developer mirrors, profiles and credentials. Keep TLS and checksum verification.

### Verified public dependencies (Owner decision, 2026-12-16)

PR, push and explicitly selected manual `verified-cache` jobs can reuse only the
public Central POMs and JARs listed in the
[SHA-256 lock](../../scripts/ci/maven-public.sha256). The key includes the digest
of the entire lock. A successful Backend verification can populate the cache
on a miss. A miss always uses normal Maven resolution. No fallback keys.
[The copier](../../scripts/ci/maven-public.sh) checks each file in staging before
publishing a fresh directory. It rejects unsafe paths, links, missing files and
digest mismatches. No Maven home, settings, metadata, credentials, project output,
test results or private evidence enter this cache. Portable verifies the selected
files again inside the JDK build stage. The runtime image receives no repository.

For an independent cold run, dispatch Backend verification with its default
`maven_mode=cold`, or dispatch Portable baseline on the exact revision. Both
bypass restore and save. Backend's explicit `verified-cache` option provides the
same source verification as PR/push jobs, including both PostgreSQL lanes. It
does not replace the independent cold audit. A cache miss still resolves normally
and is saved only after successful verification; normal GitHub cache branch
isolation applies. No credentials or additional permissions are required.
The same checks, isolated databases, report inventory, cleanup and source binding
apply in both modes. The runner records the finite selected mode and rejects a
cache hit in cold mode before starting Maven. Record the selected mode with the
run and exact SHA. A cold run can still hit a Central rate limit.
When dependencies change, review the public release coordinates and hashes
against a clean trusted Central build before updating the lock. Keep one line
per repository-relative path in sorted `sha256sum` format. Never generate the
lock from an unverified cache or add local/SNAPSHOT artifacts.

The script verifies Java 21 and Maven 3.10.0, then from `app/backend` invokes:

```bash
bash ./mvnw -B -ntp -Dstyle.color=never \
  --settings "$root/scripts/ci/maven-settings.xml" \
  "-Dmaven.repo.local=$MAVEN_USER_HOME/repository" -Ddebug=false -Dtrace=false \
  -Dtest=ArchitectureTests,ArchitectureNegativeFixtureTests clean verify
# H2/default: omit -Dtest. PostgreSQL: omit -Dtest, add -Ddemo.test.database=postgres.
```

PostgreSQL lanes first package the Main JAR from that same checkout into the
runner-private directory, outside target so the subsequent clean cannot remove
it. The preparation skips test execution only for packaging; the mandatory
clean verify then executes the complete lane with that artifact bound to the
automatic COD assignment test. Packaging failure fails the gate. Both private
Maven logs undergo the same credential audits; neither JAR nor raw logs are
uploaded. No Android operator or business acceptance window runs in CI.

Surefire inherited from Boot runs existing Jupiter `*Tests`; no Failsafe or new
engine is required. The report guard requires every named production architecture
test and every negative-fixture test, verifies counters, rejects duplicates,
malformed/unknown reports, missing tests and skipped architecture tests, and
propagates a nonzero Maven exit. Inventory changes need an explicit update to
`REQUIRED` in `verify-reports.py`; do not loosen discovery checks to permit zero
tests. A single exact alias handles Surefire's `CapturedOutput` parameter name.

| Mode | Required discovered / executed | Allowed skips |
|---|---|---|
| architecture | 23 / 23: 11 production/scope, 12 fixture | None |
| h2 | 48 / 40 | Exactly eight named PostgreSQL-only tests, conditional by existing test annotation |
| postgres | 48 / 48 | None |

Eleven negative fixtures evaluate the same production ArchUnit rules and assert
the actual forbidden dependency/cycle/direction result plus thrown assertion;
the twelfth is an allowed actor control. They are test scope only. A fixture test
passes when detection works; it does not itself make a valid production build
red. If production violates a rule, `ArchitectureTests.check` fails, Maven exits
nonzero and the job fails. A remote deliberate-red PR is a separate experiment
requiring approval; no intentional violation was added to production.
Six business modules without code remain NOT YET IMPLEMENTED / N/A for coverage.

## Disposable PostgreSQL

`python3 -B scripts/ci/prepare-postgres.py start --directory "$RUNNER_TEMP/d1-05-postgres"`
starts only a new labeled container, pinned to the same D1-03 image:
`postgres:18.6-bookworm@sha256:afc7e2d441324c0388fa80c3d24f733b4194a4eb7f47dd8ee2b08eb1a24a647c`.
Runner-only host binding is `127.0.0.1:5433`, server port 5433; data is tmpfs at
the PG18 data root, with no named or developer volume. This does not require
Docker Desktop on a developer's machine; the hosted Ubuntu runner supplies Docker.

The helper reuses the owner/migrator/runtime policy from
`infra/postgres/prepare-test.py`, but never targets its fixed development container.
The existing bootstrap SQL names `elogistics_dev`, so CI deliberately provisions
two newly named `elogistics_test_*`/`elogistics_test_upgrade_*` databases instead.
It creates a NOLOGIN owner, migration role with owner membership, DML runtime
role and owner-managed platform schema. Existing tests execute unchanged V1/V2,
permission, constraints, rollback/concurrency, validate/rerun and V1-to-V2 upgrade.
No `clean`, `repair`, Hibernate update or H2 substitution for PostgreSQL tests.

Random bootstrap/migrator/runtime passwords exist only in runner-private files
and process environment. Bootstrap uses `POSTGRES_PASSWORD_FILE`; SQL is passed
via stdin with captured output, never password-bearing command-line arguments.
GitHub masks are registered before test execution and values passed via GITHUB_ENV.
State files contain only container identity. Cleanup always runs, validates the
recorded name and ownership label and removes only that ephemeral container;
no `-v`, prune, development Compose down or database reset. Every retry requires
fresh databases; the complete suite is not a fixture reset mechanism.

## Evidence privacy and failures

Maven and raw Surefire diagnostics can include MockMvc tokens during failures.
They stay in `$RUNNER_TEMP/d1-05-private`/backend target and are never streamed or
uploaded. Published artifacts include **only** `summary.json` and `tests.xml`
from `$RUNNER_TEMP/d1-05-reports`, retained seven days. These contain allowlisted
class/method/status/counts, no properties/system output/failure bodies/passwords.
The private Maven log is also checked for the generated PG passwords; a match
fails the job without printing its value. Sanitizer tests verify secret removal.
Missing reports/artifacts fail; uploads and cleanup cannot hide a prior failure.

Use the sanitized failed method and stage to reproduce locally. Do not upload raw
Maven logs, Surefire XML/TXT, private env files, containers logs or settings to
debug a failed run. Wrapper/network failures may have no test artifact; this is
a failure, not a zero-test PASS. Hosted runner disposal removes remaining private
files; local simulations retain provisioning env/state only in ignored `.demo`.
Raw diagnostics are discarded when their disposable runner containers are removed.

## Remote completion procedure

After the user authorizes publishing, commit the reviewed diff on
`feature/d1-05-ci-verification`, push it and create a PR with base `develop`.
Observe all three real check runs and download only sanitized artifacts. Record
run/attempt URL, tested SHA, runner/toolchain, counts/skips and result in D1-05
evidence. Set and verify the `develop` required checks through an authorized
maintainer. Do not merge while any mandatory job is red or absent.

D1-05 requires actual clean hosted execution and required-check enforcement;
both are evidenced and the accepted PR is merged. Task scope is DONE. Hosted
backend PASS does not complete AC-001-01/05 for
web/mobile/full infrastructure or independent developer onboarding.

### Evidence guard job budget (2026-12-24)

PR237 run51532148321 on649d9b1d reported all334guard tests OK in298.488s,
then exceeded its five-minute job budget including checkout/startup. Its cancelled
prerequisite correctly blocked Architecture/H2 and the PostgreSQL lanes before
application tests. Give only the report_guards job ten minutes. Preserve its exact
full discovery command, zero retries, fail-closed dependencies, checkout pin,
permissions, Backend/partition timeouts and all report/inventory assertions.
This fixes the measured scheduling budget; it does not qualify an unexecuted
Backend test or substitute old-head CI evidence.
