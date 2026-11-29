# D5 Own SYSTEM session security events

[ADR-0022](../../docs/architecture/decisions/ADR-0022-own-system-security-events.md)
records Owner authorization of the D5A–D5C source/test packet. The accepted
[OpenAPI](../openapi/admin-security-events.yaml) adds one GET only, separate from
unchanged Identity API contracts. No role/ACL/schema/migration change.

Current exact SYSTEM IAM reads only its own account's four canonical SYSTEM
session events, through shared current admission and the existing administration
transaction. The query chooses no caller-supplied actor or Realm. Staff/Customer
events, other actors, raw reason/contact/session/token data and unknown types
cannot be emitted. Coverage labels explicitly identify the missing feeds.

UTC window is at most31 days, exclusive upper bound no later than server time.
Cursor is canonical JSON/base64url bound to actor/Realm/window/type and a strict
descending timestamp/UUID boundary. It is untrusted pagination, never authority.
Runtime SELECT/INSERT and the existing target/time index are reused. Every200,
including authorized empty, appends an immutable self-target read audit in the
same transaction; audit/final authorization failure cannot publish the result.

`identity.security-events.enabled` defaults false. Direct TLS, SANDBOX, isolated
identity/postgres and physical Admin LOCAL/TEST binding are required to enable.
No Staff binding, new bootstrap or default grants are needed for own SYSTEM data.
Test Docker preview explicitly opts in; standard runtime remains default-off.

Run `node contracts/admin-security-events/validate.mjs`. It uses the existing
pinned Ajv8.20.0/ajv-formats3.0.1 from API-client dependencies and performs only
local schema/reference/policy checks, without HTTP, child processes or writes.
Its CONTRACT_ONLY_NOT_RUNTIME result is separate from real PG/HTTPS evidence.

This delivers own history, not full ADM-15 Security Events, incident handling,
failed-auth/anomaly telemetry, cross-user audit, privilege review or full Spec027
acceptance. D4 Staff list and its audit decision remain paused.
