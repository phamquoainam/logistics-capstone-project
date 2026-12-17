# OPS-11 · Station handback, BC-077

[Approved isolated SOURCE/TEST boundary](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7795390692).
Only fresh non-COD shipments with an explicit immutable Orders designation at the assigned Station.
No shared activation, automatic reattempt, Return or RETURNED event.

## Integration order

Use the combined V91 baseline. Generate only one Workforce addendum directly after V91
with [9dac51a7](https://github.com/phamquoainam/logistics-capstone-project/commit/9dac51a7c629bcc39807eb9704b0b304116aaf78)
and `failure-workforce.py --task-c --handback` in a private Task C TEST location.
Preserve V92 where present, then Orders V93, Dispatch V94 and the separate
[V95 test location](../../app/backend/src/test/resources/handback-migration/V95__station_handback.sql).
Do not apply a second variant, repair Flyway history or add this location to the default path.
The initial DDL check covered V91 + 91.1 + V93–95 without V92.

## Private evidence

| Relation in dispatch | Binding |
|---|---|
| handback_courier_confirmation | One confirmation per V93 request. Persist courier, original operation key, request and Station revisions, shipment and count. |
| station_handback_scan | One scan per confirmation, clerk and designated parcel. Persist only the digest of the label. |
| station_handback_receipt | One clerk confirmation per request linked to one movement. |
| station_handback_item | Bind the clerk's scan, V93 selection and increment by exactly one in the existing movement ledger. |

All four deny direct Runtime access and reuse the immutable guard. Physical actions
must share the existing Station command receipt and audit transaction. A designation,
a Courier confirmation or a scan alone never changes custody.

## Closed interfaces for integration

The following two signatures are reserved for this increment. The initial storage
slice has no executable command or read grant. Do not treat it as a callable provider.
Use the existing V90 actor/session/security version/TEST/Station binding. Only these
two functions may ultimately have Runtime EXECUTE. No public execution, new roles,
additional SQL readers or private table privileges.

- `dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb) RETURNS jsonb`
  takes actor, session, auth version, environment, Station, mode and exact selection.
  Modes are COURIER_RECEIPT, SCAN_RECEIPT and STATION_RECEIPT.
- `dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb) RETURNS jsonb`
  takes actor, session, auth version, request correlation ID, environment, Station,
  operation key, operation and input. Operations are HANDBACK_COURIER_CONFIRM,
  HANDBACK_SCAN and HANDBACK_CONFIRM.

Courier needs SITE_READ + DELIVERY_HANDBACK_CONFIRM. Ops needs SITE_READ +
STATION_HANDBACK_READ and STATION_HANDBACK_CONFIRM for scanning, confirming
and recovering their own command. Keep the original actor, exact Station and
original key. A fresh transaction rechecks identity, purpose, finite grants and
Station version through commit. Never reuse a callback past its scope.

## Recovery after commit

- [Courier](https://github.com/phamquoainam/logistics-capstone-project/blob/49f4354808b3c05f6b21391bcedcfe3b88da98f4/app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/CourierHandback.java)
  uses the original confirmation key and entire immutable designation. Return the
  original saved confirmation even after the Station receipt, subject to current
  authority. A new key cannot replace an existing confirmation.
- [Station](../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/StationHandbackReview.java)
  recovers with the original clerk, key, Station ID/version, request ID/revision,
  confirmation ID and identical distinct scan ID set. Order is immaterial.
  Compare the independent designation, confirmed request, each Release and failed
  attempt revision, original scans, receipt and movement. A changed payload is a
  conflict. Missing evidence is unavailable. Do not retry a write on an unknown result.
- Orders must supply the immutable V93 designation and exact per-parcel release,
  attempt and history selected at commit. Historical reads must not require the
  Courier to still hold the parcels. For new commands recheck current holder,
  current assignment including V94 lineage, no accepted POD, non-COD source,
  applicable Station, current grants and exact set again under lock before commit.
  A current failure, a reattempt decision and a handback receipt are separate facts.

## Verification so far

PG18 with TEST Task C role layout applied V95 once then zero, rejected 16/16 direct
Runtime table operations, verified four immutable triggers, rejected an orphan and
a skipped custody version. Issued and revoked two Courier and three Ops scopes with
the synthetic Station. Loss of receiving capability denied all three original grants
on replay while revoke and its replay remained available. Zero active grants after
cleanup. SHA256 of the log
`BF0E72A62047375377EFE1593191A4A709383763805F48299ABDC97FB4B5180B`.
The writer, movement, rollback, concurrent confirmation and post-commit receipt
still need integrated verification with Orders and the Mobile consumer.
