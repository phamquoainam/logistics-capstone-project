# ADR-0019 — Dedicated Operations admission and Dispatch site foundation

Status: **ACCEPTED — Owner-approved NWS-V1, isolated SOURCE/TEST only** (2026-11-25).

Authority: NWS manifest SHA-256
`8adc4229ff00e728f322dd9341cb146a82e2dc16e1470dc077ec05eb55ac4ce5`
and separately approved NWS-ACL-02. No deployment authorization.

The ADR-0014 Customer-admitted Station pilot remains backward compatible. New
dedicated OPERATIONS Staff uses Identity-owned OPS admission, genuine invitation,
verification and the existing credential/session engine. It does not inherit
Customer, SUPPORT, SYSTEM/Admin, Finance or Courier privileges.

Dispatch owns site/version/topology and current SITE_READ/STATION_INTAKE scopes.
The architecture exception permits only its dependency on the exact public
`OperationalStaffAdmission` port/nested records for owner-verifiable context;
Identity internals remain inaccessible. Workflow composes the existing Orders,
Merchant, Finance and Dispatch ports in one physical transaction. Same intake,
custody and tracking engine, not a parallel authority or state source.

V44/V45 preserve historical migration bytes and legacy FK evidence. No runtime
registry/assignment write or operator membership. Admin directory READ uses
existing dashboard/network permissions and does not imply Ops authority. Private
Dispatch physical-stamp EXECUTE is limited to new owned isolated prerequisites.

Acceptance and limitations: see the [execution report](../../implementation/carrier-network-operational-staff-execution.md).
Sorting, Manifest, Transfer, Dispatch, Business intake, Pickup and collection remain
outside this decision. Admin commercial network KPIs do not treat SIM registry
records as official operational data.

## Bounded LOCAL/TEST M2 amendment —03/12/2026

Accepted authority: repository Owner Nam's
[NAM-M2-STATION-OPS-LOCAL-20261203](https://github.com/phamquoainam/logistics-capstone-project/pull/95#issuecomment-7364956843),
baseline develop208. This supersedes the Sorting/Manifest exclusion only for
exact Station M2: SITE_READ plus explicit STATION_INVENTORY_READ permits current
custody reads across accepting Staff; separate STATION_SORT_WRITE,
STATION_MANIFEST_READ, STATION_MANIFEST_WRITE and STATION_MANIFEST_SEAL control
their respective operations. No permission implies another. Multiple explicit
functions may be held by one Staff subject to existing canonical SoD.

Reuse the existing Identity session, Workforce grant/revoke, Network, custody
and physical transaction engines. Full behavior and verification are bound in
[Inventory](../../../contracts/station-inventory/README.md) and
[Sorting/Manifest](../../../contracts/station-inventory/sorting-manifest-dependency.md).
Sorting, Draft and Seal never move custody or create transfer/tracking/payment
facts. Directly affected code, catalog and forward migrations are authorized;
historical migrations, DB logins/membership, Hub/Transfer,
unrelated policy and Production remain outside this amendment. Policy acceptance
is not implementation, runtime, CI or full Spec012 acceptance.

The subsequent Owner decision
[NAM-M2-DISPATCH-EXECUTE-LOCAL-20261203](https://github.com/phamquoainam/logistics-capstone-project/pull/96#issuecomment-7371471168)
amends only the no-new-runtime-privileges clause for OPS-05/06. Existing runtime
may EXECUTE exact narrow Sorting/Manifest functions under an existing NOLOGIN
domain owner, with no private table SELECT/DML, new login/role/membership,
GRANT OPTION/SET ROLE/high flags or unrelated ACL/Production expansion. Publish
signatures/DDL/effective privileges/ACL allowlist before activation, REVOKE PUBLIC
and grant exact EXECUTE atomically; trusted search_path, genuine current OPS,
exact-site/finite/action authority and existing transaction/lock/revocation,
audit/replay/race/rollback invariants remain mandatory. See the
[canonical bounded contract](../../../contracts/station-inventory/sorting-manifest-dependency.md#bounded-dispatch-function-acl-amendment-03122026).
No further administrative approval is needed for implementation inside that scope.
