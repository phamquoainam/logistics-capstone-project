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
