# BIA REVIEW — bounded diagnostics, 29/11/2026

Tasks: A-S8-01 / A-S1-06. Owner explicitly assigns Nam as CODE_WRITER for the
four-file diagnostics change-set. Independent review is still required; request
the verified fallback Co-Owner Triết (`trietnguyenminh1502-nmt`). This document
does not record an approval or consumer ACK. PR54 remains documentation-only.

## Scope and privacy boundary

`admin-core.spec.ts` records fixed REVIEW substeps and up to16 observations of
existing responses: operation label, HTTP status, allowlisted error code and
last-observed application state/version. Observation step is captured when the
response arrives; it is not a server transaction timestamp. Unknown values stay
UNKNOWN/OTHER/null. The recorded assertion identifies the most recent HTTP
comparison, not automatically the failing assertion. No extra API requests.

`AdminCoreBrowserRuntime.java` supplies a fresh test-only correlation reference
and records HOST_STARTED, browser EXITED/TIMED_OUT and bounded exit code. Browser
context cleanup outcome is recorded separately. Diagnostic I/O cannot replace
the original harness assertions. No fixture identity or business ID is exported.

`classify-failures.py` emits additional metadata only for the exact failed CORE
case. It validates finite exact schemas, file/array/number bounds and correlation
binding; malformed/sensitive/foreign data remains unavailable. Original failure
classification and report acceptance remain authoritative. `test_classify_failures.py`
adds positive schema and adversarial privacy/type/bounds/symlink/source tests.

No raw error/stack, path, PII, cookie/token, request/response payload or credentials
is published. Sanitizer, artifact upload policy, traces, screenshots and video
settings are unchanged. No production code, grant, API or migration changes.

## Actual verification

```powershell
python -B -m unittest discover -s scripts/ci -p test_classify_failures.py -v
# app/frontend/web working directory:
npm.cmd run typecheck
npx.cmd --no-install eslint runtime-tests/admin-core.spec.ts --max-warnings 0
# repository working directory:
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\ci\run-cskh-focused.ps1 -Tests 'IdentityGrantApplicationTests#biaRealHttpsCustomerApplicationToBusinessStation' -Offline
```

- New schema/privacy tests first reproduced RED before implementation. Final
  classifier tests13/13 PASS. Typecheck and focused ESLint PASS. An initial lint
  command used the repository rather than Web working directory and found no
  file; the corrected command above passed.
- Genuine isolated HTTPS/PG18/browser run
  `4674994a6fee49f6a70759e5414d9f36`: **1/1 PASS**, Maven0, no fail/error/skip,
  sourceUnchanged=true. Modified-source manifest SHA256:
  `b17ea2a24757c18661428ea40756d493642b996ba06120d023c6b29f094649fe`.
  This hashes the helper's modified source list, not the complete repository.
- Actual output passed strict schema validation. Java/browser correlation
  matched; HOST_STARTED, exit0, REVIEW_DONE, last REVIEW_COMPLETE_HTTP expected200
  / actual200, cleanup CLOSED. Observed SUBMITTED→UNDER_REVIEW is a read-back
  observation, not proof of state at the failed historical CI execution.
- Original assertion counts unchanged: browser62, Java harness12; timeout
  literals unchanged. `git diff --check` PASS. Historical migrations untouched.

## Disposition and next gate

**NOT_REPRODUCED / ROOT_CAUSE_UNPROVEN / CI_REGRESSION_OPEN.** No behavioral fix
is claimed. The one instrumented full CI execution is justified by the prior
full-suite-only failure and new observability: compare substep/status/state with
the passing local targeted run and inspect ordering/isolation/environment if it
fails. Do not repeat full suites without new evidence or a concrete hypothesis.

Publish on a separate diagnostics PR; require independent review and exact-HEAD
mandatory CI before merging. Repository auto-merge was observed disabled; no
setting or branch protection is changed. Only after a proven correction and
valid integration should PR54 be synchronized and revalidated. Local PASS or
producer publication is neither a correction nor consumer ACK.

## Instrumented CI follow-up — c918369 / run46239210971

Required PG18 job141271975924 failed one case (1346 PASS/one FAIL/five allowed
skips): BIA at **APPROVAL**, `admin-core.spec.ts:163`, HTTP expected200/received503.
Step-up assertion at162 passed. New metadata proves REVIEW completed200 at
observed UNDER_REVIEW version10, contexts CLOSED and browser exit1. This is
stronger evidence than the previous coarse REVIEW failure, not proof that every
historical failure shared one cause. Source state at the failed approval response
was not captured by the original reviewer-only observer.

The read-admission code explicitly returns503 on failed population try-lock;
the command boundary also maps SQL failures to503. Neither reason can be selected
from HTTP503 alone. No blind retry, wait increase or runtime correction is made.

The bounded follow-up observes both existing actor contexts through APPROVAL,
records exact step-up/approval HTTP comparisons and includes fixed resource reason
codes. The existing JDBC test proxy now observes ResultSet.getBoolean(1) only
for the exact existing `SELECT pg_try_advisory_lock(?)` query. A false result is
recorded as operation_READ_LOCK_BUSY; selected SQLSTATE classes map to closed
CHECK/FK/UNIQUE/DENIED/DEADLOCK/TIMEOUT/OTHER codes. Request paths/SQL/identifiers
are never emitted, no extra SQL is executed and return values/exceptions are
unchanged. Reasons are scoped to APPROVAL/STEPUP/REVIEW/OTHER, deduplicated and
bounded to8; the reducer accepts only that finite set. Legacy metadata remains
readable. This tests the admission-versus-SQL hypothesis rather than changing
production admission policy.

Classifier/privacy tests14/14, typecheck and focused lint PASS. Original62/12
assertion counts and timeout literals remain unchanged. The existing Admin Core
held-admission503/replay scenario is used alongside BIA to validate the probe's
causal signal under a controlled real PG18 condition; its original denial and
same-key/body assertions are preserved.

Fresh run `23fca53bd4ba41e7a9d4a09a83a091aa`: **2/2 PASS**, Maven0, no skips,
sourceUnchanged=true; source-change manifest SHA256
`e012eaeabcf2fb4b320fd4181122a5d249e9096a69735efb45216ea291857466`.
Command uses the same focused runner with
`IdentityGrantApplicationTests#biaRealHttpsCustomerApplicationToBusinessStation+adminCoreRealHttpsCustomerToIndependentActivation`.
Both outputs passed schema/correlation validation, APPROVAL_DONE, HTTP200/200,
contexts CLOSED. BIA recorded no resource reason; the existing intentionally held
admission/replay case recorded REVIEW_SQL_TIMEOUT. This validates an actual SQL
timeout signal under the controlled fixture condition, not a retrospective cause
for the failed CI approval. Root cause of that approval503 remains unproven.

A follow-up required CI execution is justified specifically to capture
APPROVAL/STEPUP resource reason and safe response classification if503 recurs;
the prior run proved the failed assertion but not its admission/SQL cause.
Independent review remains requested; no behavioral correction or merge yet.

## Admission-holder follow-up — 42a8ada / run46250340432

The required jobs failed for two distinct reasons:

- [Architecture job141306905300](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46250340432/job/141306905300):
  Maven bootstrap stopped at WRAPPER_VERSION, exit1, DOWNLOAD_FAILED. Architecture
  tests did not execute; missing report upload is consequential. This is an
  environment dependency failure, not evidence of an architecture violation.
- [PG18 job141306905063](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46250340432/job/141306905063):
  1346 PASS/one FAIL/five allowed skips. BIA failed at
  `admin-core.spec.ts:165`, APPROVAL HTTP expected200/received503. The instrumented
  resource reason is **APPROVAL_READ_LOCK_BUSY**. Step-up returned200; the last
  successful application read was UNDER_REVIEW version10; cleanup CLOSED, exit1.
  Approval response itself has no observed lifecycle state/version. The read
  admission try-lock rejection is established; the competing holder is unknown.

This narrows the immediate cause to population admission contention. It does not
establish TEST_FIXTURE_DEFECT, TEST_ISOLATION/RACE or PRODUCT_RUNTIME_DEFECT, nor
prove the historical ASSIGNMENT and REVIEW failures had the same cause. Overall
regression classification remains INSUFFICIENT_EVIDENCE; no behavioral fix.

The three-file follow-up (Java test harness, classifier and its privacy tests)
tracks only the existing population key's lock acquisitions and releases through
the existing JDBC proxy. Internal connection tokens never leave the process.
A BLOCKED_BY category is emitted only if the identical observed acquisition
exists both before the attempted query and when its false result is read;
release/reacquire or absent evidence produces UNKNOWN. Caller categories are
fixed URI classes, with a fixed class-category fallback for pre-dispatch security
calls. StackWalker frames are neither stored nor emitted. This identifies which
observed caller holds the shared lock without publishing SQL, paths, identifiers
or a stack. No extra SQL/HTTP, retries, timeout, assertion, security, workflow or
production changes. The reducer still validates exact finite values and bounds.

Actual validation:

- `python -B -m unittest discover -s scripts/ci -p test_classify_failures.py -v`:
  **14/14 PASS**, including rejection of a sensitive BLOCKED_BY value.
- Local observer-only Java proxy fixtures: **5/5 PASS** against final compiled
  harness. Stable holder attributed; closed, reacquired, other-key and committed
  holders are not attributed. These execute no SQL/network/business workflow and
  are unit evidence only, not E2E. Local fixture source is retained at
  `.demo/t1-nam-20261129/PopulationProbeUnit.java`; execution uses
  `java -cp ($probeClassPath+';'+(Resolve-Path .demo/t1-nam-20261129).Path) PopulationProbeUnit`,
  where `$probeClassPath` is the focused run's compiled test classpath.
- Initial holder tracker genuine BIA + existing controlled Admin Core scenario:
  run `3209c310f8d14cc2b89def023b307f90`, **2/2 PASS**, Maven0, no skips,
  source unchanged; modified-source manifest SHA256
  `9d1e5668bce885972c90dbff8cd328e341a9ee3f1dec055c8ccb1ceb16b3da92`.
  The controlled case retained REVIEW_SQL_TIMEOUT. Passing BIA recorded
  OTHER_READ_LOCK_BUSY/OTHER_BLOCKED_BY_OTHER, motivating the pre-dispatch fixed
  caller fallback; this nonterminal observation does not explain CI APPROVAL.
- Final targeted command:
  `powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\ci\run-cskh-focused.ps1 -Tests 'IdentityGrantApplicationTests#biaRealHttpsCustomerApplicationToBusinessStation' -Offline`.
  Run `c8490c0b84fb4c118e14f0823d91ae76`: **1/1 PASS**, Maven0, no skips,
  sourceUnchanged=true; modified-source manifest SHA256
  `933cd1642a312dba52c8bd12877805b1fc11e8465c2f48ed0ec6b7828ed8b2ed`.
  Strict schema and correlation match; APPROVAL_DONE, HTTP200/200, CLOSED, exit0,
  resources empty. Final contention failure remains NOT_REPRODUCED_LOCAL.
- TypeScript is unchanged from42a8ada; its existing typecheck/lint evidence is
  reused. Original browser62/Java12 assertions and timeout literals are retained.

One new required CI run is justified by the newly proven try-lock cause and
missing holder attribution. A push also retries the infrastructure bootstrap gate
normally. Do not bypass that gate, run duplicate full suites or treat targeted
PASS as regression resolution. Independent review and exact-revision required CI
remain mandatory; PR54 remains docs-only and blocked.

## Worker scheduling correction — Nam, 29/11/2026

Exact833ff0e [PG18 job141326995615](https://github.com/phamquoainam/logistics-capstone-project/actions/runs/46256756828/job/141326995615)
failed `adminCoreRealHttpsCustomerToIndependentActivation`, not the BIA case
previously failing. The failed browser assertion at `admin-core.spec.ts:157`
requires the decision control to be enabled. Safe metadata reaches APPROVAL_OPEN:
detail200 but revisions503. The recorded REVIEW_REPLAY_HTTP200 is the last
successful comparison, not the failed assertion. Resources include the intentional
REVIEW_SQL_TIMEOUT plus OTHER_READ_LOCK_BUSY/OTHER_BLOCKED_BY_UNKNOWN. Cleanup
closed. Architecture/H2/Compose passed. The older PR54 REVIEW failure's exact
assertion remains unavailable; historical failures are not silently equated.

Source establishes an uncontrolled fixture participant: production Customer
Delivery scheduling polls every1000ms; `runOne()` expires and claims using owned
transactions that take the same Identity population lock even without pending
mail. Admin read admission intentionally rejects a busy population try-lock with
503. Browser Web Locks cannot serialize a server-side scheduled worker.

The Java test harness now captures the actual Spring fixed-delay task runnables
in its own TaskScheduler and invokes them at the nonce-protected SMTP observation
boundaries (`/contact`, `/ops-invitation`). Actual worker methods, DB leases,
current-authority checks, encryption, SMTP transport and delivery postconditions
still execute. No worker, SMTP response, transaction or admission is mocked.
The fixture controls timing; production scheduling and security are unchanged.
The browser's deliberate admission503/replay scenario remains unchanged.

A new mandatory harness regression invokes the real captured Customer Delivery
worker on its own thread. A thread-local JDBC observation hook pauses only that
worker after its existing population xact-lock succeeds. A separate real PG18
try-lock must return false; after releasing and joining the worker it must return
true and unlock successfully. Latches, futures and executor have bounded cleanup.
The fixed, private proof record contains only worker category, booleans and
OWNED_MANUAL; no SQL text, stack, business data or credential is exported. This
demonstrates actual worker contention independently of browser execution speed.
The exact holder in the old CI remains unknown; new exact-HEAD CI must validate
the correction against the full suite.

Classification: **TEST_ISOLATION/RACE** for the demonstrated uncontrolled worker
overlap in this acceptance fixture. Confidence is high in the lock mechanism and
the isolated correction; attribution of each historical redacted failure remains
limited. No production runtime defect or flaky-test label is inferred.

Validation command:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\ci\run-cskh-focused.ps1 -Tests 'IdentityGrantApplicationTests#biaRealHttpsCustomerApplicationToBusinessStation+adminCoreRealHttpsCustomerToIndependentActivation' -Offline
```

Run `f08a3cb5a3d04c62aeeac04ac8dadd1d`: **2/2 PASS**, Maven0, zero fail/error/skip,
sourceUnchanged=true. Modified-source manifest SHA256:
`10c28527fee79de78f25111e620b06b7a8327c939a1ec7dc6e74cdf21a3aade9`.
Both real-worker contention/release proofs passed before browser execution.
Both browsers exited0 and contexts CLOSED. All original browser/Java assertions
and timeout expressions remain; new Java assertions add controlled contention
coverage. TypeScript and classifier source are unchanged, so their prior
typecheck/lint/privacy14/14 evidence is reused.

The initial implementation-only run `ec80713cc1ea41138008ba7654ec9f43` stopped
both cases before browser execution: the probe incorrectly assumed Spring's
captured Runnable was directly a ScheduledMethodRunnable. The corrected probe
invokes captured tasks through Spring's actual wrapper and scopes its latch to
the Customer Delivery JDBC call. This initial probe failure is retained, not
represented as a historical product reproduction or a passing run.

Resource-bounded repeat on the final unchanged source:
`powershell.exe -NoProfile -ExecutionPolicy Bypass -File .demo/t1-nam-20261129/run-worker-isolation-two-cpu.ps1`.
The local wrapper restricts its own process tree to two available logical CPUs
and executes the same focused command. Run `e44068a0bb4d4153b219afb801cc0c38`:
**2/2 PASS**, Maven0, zero fail/error/skip, sourceUnchanged=true and identical
modified-source manifest10c28527. Both worker proofs, schema/correlation checks,
approval200 and CLOSED cleanup passed. This constrains JVM/browser resources;
it does not claim that Windows, the DB container and Linux full CI are identical.
Observer-only local units were rerun against the final harness:5/5 PASS.
`git diff --check` PASS. No local full PG18 suite rerun.

The corrective change is confined to the already assigned Java test harness,
with evidence/traceability updates. Nam is CODE_WRITER; independent review is
still required. Publish on PR55; one new mandatory full CI run is warranted by
the actual isolation correction and worker regression assertions. Regression
remains CI_OPEN until required checks pass on that exact revision. PR54 cannot
be merged based on these focused results or an unreviewed PR55.

## Integration baseline advanced during review

Develop moved from bb007e7 to `a9b3852f4a4d93306dc713bade0ef591f10fc730`
when PR56 merged. PR55 was synchronized by a history-preserving merge; the sole
content conflict was append-only traceability and both evidence sections were
retained. Production Backend/Web source and CI workflows match this new baseline;
the diagnostic/isolation patch remains test-only. Old c9d4794 CI_PASS is preserved
as historical evidence, not a substitute for the new revision's required checks.
Independent review is requested from both Hoàng HiHonnn and Triết
trietnguyenminh1502-nmt; review packet comment7259296959. PR54 synchronization
remains conditional on a legal PR55 merge.
