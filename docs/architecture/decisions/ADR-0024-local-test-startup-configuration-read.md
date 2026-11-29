# ADR-0024 — Bounded Local/Test startup configuration read

Status: **ACCEPTED_FOR_SOURCE_TEST_D8** — Owner explicitly approved D8A–D8C on
2026-11-27. This is not Production enablement or full Spec027 acceptance.

The [reviewed packet](../../implementation/admin-platform-configuration-read.local-test.proposed.md)
and [accepted OpenAPI](../../../contracts/openapi/admin-platform-configuration.yaml)
freeze one GET for eight non-secret startup booleans. Dedicated current SYSTEM
Admin must hold existing entry and technical read permissions in the same
physically bound LOCAL/TEST environment. No IAM/Staff/Customer authority union,
new grant, migration, provider, arbitrary environment read, or flag mutation.

Platform owns an immutable snapshot, captured once at successful startup.
Identity checks its existing physical binding at opt-in startup and supplies
current session/authority through AdminAdmission. Workflow composes only public
ports within the existing read-only repeatable-read transaction, checking current
authority before source and before publication. Invalid source/binding/time or
disabled feature fails closed. No idle extension or persisted config-read audit;
safe request ID tracing only. Do not write an audit in the read-only admission
or reuse Merchant command authority. Staff-list/audit pause remains effective.

Feature defaults off: `platform.admin-configuration-read.enabled=false`.
Opt-in requires identity/postgres, SANDBOX, direct TLS, forwarded NONE, matching
physical Admin binding and LOCAL/TEST classification. No Production opt-in.
Snapshot values describe configuration, not runtime capability/health/delivery.
Refresh does not reread live environment. Version/approval/rollout sources remain
unimplemented and the UI must say so.

Implementation and genuine owned PG/SMTP/HTTPS/browser evidence must close the
D8 component tasks. Existing user preview grants, invitations and databases must
be preserved. ConfigVersion/ChangeApproval/RolloutPlan, controlled writes,
rollout/rollback and BC350/351/full ADM-13 acceptance remain separate work.
