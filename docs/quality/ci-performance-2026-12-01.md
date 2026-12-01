# CI performance audit and bounded optimization — 2026-12-01

Status: **TESTING / NOT ACCEPTED**. Baseline is PR66 `08aa095a657234c76acd7b0bf459c8ecb842582f`,
develop `4fb09f659b9d4ab48f050d8b0c4b74c5d8b6b5a3`. This change uses a separate branch;
PR66 acceptance HEAD and its running PostgreSQL job are preserved. No production code,
discovery inventory, migration, ACL, timeout, retry or protection is changed. No existing
business/security assertion is weakened; two exact artifact allowlists now include the
new sanitized performance file, preserving secret checks across every artifact.

## Inventory and authority

Two workflows exist. Both trigger on PR to develop, push to develop and manual dispatch;
neither uses path filtering. Both use `contents: read`, pinned checkout with persisted
credentials disabled, separate concurrency groups, and existing obsolete-revision cancellation.
No workflow permissions, rulesets, Action pins or cancellation policy are changed here.

| Workflow/job | Dependency / runner / limit | Actual validation |
|---|---|---|
| backend-verification.yml / CI evidence guard tests | Ubuntu24.04, 5min | Full Python CI guard discovery, once |
| backend-verification.yml / Architecture gate | guard prerequisite + explicit success check; Ubuntu24.04, 30min | accepted Identity/OpenAPI validation; fresh Maven3.10.0, Java21; clean verify of both architecture suites, 23 required cases |
| backend-verification.yml / Backend default / H2 | same prerequisite; Ubuntu24.04, 30min | fresh Maven3.10.0/Java21, clean verify, H2 inventory854 including defined skips |
| backend-verification.yml / Backend PostgreSQL18 | same prerequisite; Ubuntu24.04, 45min | Node24.13.0 locked installs, API client build, frontend typecheck/lint/unit, both real bundles, Chromium install, development Organization and Merchant review UI tests; disposable PG18; full clean verify with testcontainers-postgres; report/privacy/owned cleanup audits |
| portable-baseline.yml / Portable Compose PostgreSQL18 HTTPS | independent Ubuntu24.04, 35min | pinned container images, actual Docker builds, clean cold start, readiness, same-volume restart, binding replay, synthetic real HTTPS registration/SMTP/login/security, owned project stop |

The active develop ruleset25049940 requires Architecture/H2/PG18 from GitHub Actions
integration15368, strict up-to-date checks, conversation resolution and no bypass.
Portable Compose is additionally retained as an acceptance requirement; it is not listed
as a required status in that ruleset. Minimum GitHub approvals0 does not itself activate
the pending Lean governance amendment. Independent technical review of this bounded patch
is recorded in the PR; it is not presented as a member's formal GitHub approval.

Java21 is Temurin via existing signature-verified pinned setup-java; JDK cache is disabled.
Node is pinned24.13.0; automatic npm cache is disabled. Maven has an intentionally fresh
owned user home/repository, empty settings, one `clean verify` invocation and a separate
wrapper version/bootstrap check. No custom Failsafe plugin, parallel Surefire configuration,
additional lifecycle invocation or Maven build cache exists in the POM. `verify` is kept.
The postgres profile enables Task-C; H2/architecture exclusions and allowed skips are unchanged.

## Historical measurements

Read-only collection: 35 recent run summaries and detailed jobs/steps for eight backend
runs plus four Compose runs. Seven of those backend snapshots are terminal, one is pending.
The selected PG18 terminal outcomes are3SUCCESS,2CANCELLED,2FAILURE; this is an observed
small selected sample, not a failure/flakiness estimate. Failed bootstrap and truncated
cancelled jobs are not complete runtime benchmarks. Attempts are kept distinct.

Successful PG18 jobs: run46554808466 1992s, run46477624040 2632s,
run46559462870 2665s. Median2632s (43:52), range33:12–44:25, n=3.
Their Maven verification steps are1808/2418/2485s (30:08–41:25).
Do not infer a p95 or an optimization effect from three different source revisions.
For those same sources, combined Backend+Portable creation→terminal-update spans are
1996/2636/2668s, median43:56, range33:16–44:28. These coarse wall spans include scheduling;
they are not isolated test CPU time or exact queue measurements.

Top ten observed terminal jobs (including failures/cancellations, which are labelled):

| Run | Job | Outcome | Seconds |
|---|---|---|---:|
| [46462516450](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46462516450) | Backend PostgreSQL 18 | cancelled | 2717 |
| [46580996274](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46580996274) | Backend PostgreSQL 18 | cancelled | 2717 |
| [46559462870](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46559462870) | Backend PostgreSQL 18 | success | 2665 |
| [46477624040](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46477624040) | Backend PostgreSQL 18 | success | 2632 |
| [46554808466](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46554808466) | Backend PostgreSQL 18 | success | 1992 |
| [46470121140](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46470121140) | Backend default / H2 | success | 222 |
| [46574077264](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46574077264) | Portable Compose PostgreSQL 18 HTTPS | success | 207 |
| [46574077255](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46574077255) | Backend default / H2 | success | 206 |
| [46559462874](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46559462874) | Portable Compose PostgreSQL 18 HTTPS | success | 197 |
| [46587842063](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46587842063) | Portable Compose PostgreSQL 18 HTTPS | success | 194 |

Top ten distinct job/step combinations by observed maximum (n, median, range):

| Job / step | n | Median seconds | Min–max seconds |
|---|---:|---:|---:|
| Backend PostgreSQL 18 / Clean Maven Wrapper verify and test discovery audit | 6 | 2451.5 | 1–2502 |
| Portable Compose PostgreSQL 18 HTTPS / Build and cold start the clean checkout | 4 | 103 | 91–114 |
| Backend default / H2 / Clean Maven Wrapper verify and test discovery audit | 8 | 84.5 | 78–111 |
| Architecture gate / Test fail-closed report guard | 7 | 75 | 51–99 |
| Backend default / H2 / Test fail-closed report guard | 7 | 51 | 50–98 |
| Backend PostgreSQL 18 / Test fail-closed report guard | 7 | 66 | 50–96 |
| Backend PostgreSQL 18 / Build and verify Spec003 browser client | 8 | 76 | 59–80 |
| CI evidence guard tests / Test fail-closed report guard | 1 | 53 | 53–53 |
| Portable Compose PostgreSQL 18 HTTPS / Synthetic HTTPS registration, SMTP verification, login and security | 4 | 43 | 35–46 |
| Architecture gate / Clean Maven Wrapper verify and test discovery audit | 8 | 32 | 2–41 |

Run46580996274 PG18 exceeded its45min job deadline after2502s in Maven; its79s repeated
guard step was already moved outside the matrix by08aa. That scheduling fix is retained,
not reimplemented or counted as a new measured speedup here. Customer20/20 had passed;
the truncated evidence did not identify the slow suite. Run46587842046 Architecture
failed before tests: wrapper DOWNLOAD_FAILED, wget8 and curl22. Exact HTTP status was
not exposed; a current successful download does not prove its historical cause.

API run-start→job-start includes scheduling/dependency delay; pure runner queue time is
not separately available. Historical CPU/memory, cold/warm cache flags, compilation,
dependency-resolution and individual backend class/SQL/context/migration timings are
not published. Existing sanitized tests.xml deliberately removes timing. Thus no honest
top-slowest-class list or DB contention attribution can yet be supplied. New timing
metadata closes part of this observability gap without exposing raw diagnostics.
On cancellation, only Surefire reports already flushed to disk are available; an
unfinished class/method can still be absent. Missing terminal phase/timing is never
interpreted as PASS or as proof that the preceding method caused the timeout.

## Implemented changes and quality equivalence

1. `scripts/ci/verify-reports.py`: publish performance.json only with already accepted
   canonical class/method names and bounded decimal→integer milliseconds. Missing/invalid
   durations become null. Inventory completeness and AVAILABLE/PARTIAL/UNAVAILABLE are
   explicit; timing never promotes failed/missing/skipped/duplicate reports to PASS.
   No properties, exception text, hostname, dynamic names, paths, HTTP bodies or private
   browser output are copied. Class time includes setup/teardown; do not add it to case
   time or call their sum wall-clock duration.
2. `scripts/ci/run-backend.sh`: fixed-label numeric phase elapsed-seconds/exit records for
   wrapper bootstrap, Maven clean verify and report/privacy/cleanup audits. Signals may
   prevent a final record; absence is not success. Original command arguments are intact.
3. Backend workflow: upload that sanitized timing file. On failure/cancellation, retain
   whatever validated Surefire reports exist, explicitly using nonzero Maven exit1.
   Even classifier failure cannot make this collector report success. Missing reports
   remain incomplete and FAIL; the required job does not use continue-on-error.
4. Frontend `build:bundles`: two actual Vite builds after the same unchanged source already
   passed mandatory typecheck immediately after lint/unit tests and before bundling.
   CI eliminates two duplicate tsc invocations. Normal
   developer `build`/`build:customer` scripts still typecheck. The later Merchant UI
   server's own customer rebuild is preserved.

Exact old/new required inventory equality: architecture2suites/23cases;
H2 102/854; PostgreSQL106/1449; foundation1/5. All test bodies and source inventories
are unchanged. Prior actual PG18 evidence is1444PASS/0failure/0error/5allowed skips;
this is baseline evidence, not a claimed result for the optimized revision.

New focused tests cover privacy, bounded/nonfinite/oversized timing, canonical export,
all four mode inventories, missing/failure/duplicate/unexpected reports, and a CLI
failure/cancellation snapshot invoked from backend cwd without import assumptions.
All required frontend/real HTTPS/DB/security/browser checks remain in their original jobs.

## Measured local frontend comparison

Node24.13.0, identical source/dependencies, Windows host; three pairs, order A/B then
B/A then A/B. Both output trees were SHA256-compared after each run and were identical.
These are focused build commands, not repeated full test suites. This does not measure
GitHub runner performance or predict equivalent PG18/total-CI improvement.

| Sample | Previous typecheck + build + build:customer seconds | Typecheck + build:bundles seconds |
|---|---:|---:|
| 1 | 31.875 | 10.983 |
| 2 | 28.015 | 10.056 |
| 3 | 28.273 | 10.502 |
| Median | 28.273 | 10.502 |

Local build-command median reduction: 62.86%, 17.771s. This is **not** a full-CI speedup claim.
Hosted optimized wall time, PG18 time, queue, cache hit ratio and cold/warm comparison
remain NOT_MEASURED until exact-revision CI completes. No dependency cache was introduced;
cache-miss correctness/fresh Maven verification are preserved.

## Deferred changes and next measurement

- Do not cache the Maven home/repository while the existing clean-home verification
  contract applies. Official pinned setup-node source was inspected: its npm cache
  covers the whole npm cache directory, not just content-addressed package blobs.
  No cache/trust-boundary change is justified by the present critical-path data.
- No PG18 sharding/parallelism: IdentityGrantApplicationTests explicitly requires SAME_THREAD;
  before-each uses fresh databases/roles and48 real migrations, with some delegated cases
  also creating owned databases. These are potential costs, not measured root causes.
  Lifecycle evidence expects the three Task-C suites. Changing this requires demonstrated
  isolation, disjoint inventory, per-shard ownership and a fail-closed aggregate; none is
  silently weakened here. Other suites also have global/runtime resource dependencies.
- Browser workers/retries remain1/0 where configured. Existing runtimes already reuse
  built static output and create fresh HTTPS/application/security resources. Do not replace
  them with mocks or shared sessions merely to improve timing.
- Compose is about3min and not the critical path. Dockerfiles already separate dependency
  layers from backend source and use multistage builds; .dockerignore excludes repository
  metadata, node_modules, target, private environment/key files and runtime evidence.
  dependency:go-offline then package is dependency preparation followed by the actual build,
  not proof of duplicate test execution. Actual cold/restart/HTTPS checks remain intact.
- Mobile has lint/typecheck/Jest/build commands but is not presently a job in these two
  workflows. This audit does not invent new mandatory scope or move tests to nightly.

## Acceptance and rollback

Local validation:

- `python -B -m unittest discover -s scripts/ci -p 'test_*.py' -v`:
  220run/207PASS/13POSIX-only skips,0failure/error,474.068s on Windows. Linux execution
  is not claimed; no Docker executable or installed WSL distribution exists on this host.
- `python -B -m unittest discover -s scripts/ci -p test_performance_metadata.py -v`:
  7/7PASS. Initial full run exposed two exact artifact allowlists requiring the intended
  third sanitized file; those were updated and the full final discovery passed.
- `npm --prefix app/frontend/web run lint`: PASS; `npm --prefix app/frontend/web run test`:
  320/320PASS. Typecheck and both builds: PASS in each benchmark pair, output hashes equal.
- Git Bash `bash -n scripts/ci/run-backend.sh`, parsed workflow YAML, `git diff --check`:
  PASS. Git blobs for confirmed Lean policy/AGENTS remain identical tof5c4e7a.
- Independent technical agent review: no blocking finding; not a formal human approval.

CI_OPTIMIZATION remains PARTIAL until independent technical review, exact optimized
Architecture/H2/PG18/Compose checks and hosted before/after evidence are recorded.
Do not merge while any required status is failed/pending. Do not relabel PR66 bootstrap
HTTP failure or45min cancellations as product defects/flaky tests without causal proof.
Revert this bounded optimization commit through the normal PR workflow to restore the
previous scripts/build commands; no data migration or runtime rollback is needed.

Next: use the new exact-revision class/method/phase timing to identify the dominant
PG18 fixture/runtime cost, then choose the smallest proven isolation-preserving change.
30–50% critical-path improvement remains a target, not an achieved benchmark.
