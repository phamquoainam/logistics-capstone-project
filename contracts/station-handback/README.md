# OPS-11 · Station handback, BC-077

[Approved isolated SOURCE/TEST boundary](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7795390692).
Only fresh non-COD shipments with an explicit immutable Orders designation at the assigned Station.
No shared activation, automatic reattempt, Return or RETURNED event.

## Integration order

Use the combined V91 baseline. Generate only one Workforce addendum directly after V91
with [4af849b9](https://github.com/phamquoainam/logistics-capstone-project/commit/4af849b9a6c9cf7ad6c7ad79be0412524af1be50)
and `failure-workforce.py --task-c --handback` in a private Task C TEST location.
Use `--handback` without `--task-c` for the separate CI owner layout.
The V91.1 digest with the CI owner layout in the joined test was
`5993745E483BE59334BA02B39D0AAB687D3271BDABF434E04115D14BFBFE5C6C`.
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

V95.1 through V95.5 are **isolated TEST migrations** only. Select the matching
V91.1 owner profile described above for a fresh database. Both functions
remain off the normal application path. Courier confirmation and Station scans are available for
integration. Station confirmation is still rejected.

Use the existing V90 actor/session/security version/TEST/Station binding. Only these
two functions have Runtime EXECUTE in the isolated location. No public execution, new roles,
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

### Courier key and receipt

Use V95.1 (reader), V95.2 (command), V95.3 (stored fields),
V95.4 (historical non-COD verification) and V95.5 (Station scan) in order
after V95. Both signatures are fixed. No shared target, Station confirmation
or custody movement is enabled.

In a single READ COMMITTED transaction, use the verified Courier actor, session,
security version, environment TEST and exact designated Station. Call the read
function with mode `COURIER_RECEIPT` and input `{key, command}`. The key is the
original operation UUID. Build the command from the independently read V93
designation and the Courier's explicit confirmation. Never accept release history,
identity or a timestamp from the device.

| Command field | Source |
|---|---|
| request, requestVersion | Orders handback request ID and revision |
| stationVersion, shipment, courier | Original Station version, shipment ID and Courier ID |
| confirmed | Boolean true only |
| items | Exact designated subset sorted by ascending canonical UUID text of parcel |

Each item has `parcel`, `assignment`, `assignmentVersion`, `movement`,
`custodyVersion`, `attempt`, `attemptVersion`, `history` and `historyVersion`.
The effective assignment may be the V94 successor. Movement and custody version
still come from the original Release. Attempt version is 1. History identifies
the V93 source and its handback decision revision (3 or 5). UUIDs are canonical
lowercase strings. Versions are JSON numbers.

- `{state: VERIFIED_UNUSED, observedAt}` is an internal lock result. It requires
  a fully verified committed V93 designation and both unused keys. Keep the
  transaction open and use the PostgreSQL transaction instant for Locked.observedAt.
  Recheck Orders, the whole release and current possession before writing. On
  receipt lookup after lost response, do not submit a command automatically.
- Supply only the command object as the last argument of
  `station_handback_command` with the same key and `HANDBACK_COURIER_CONFIRM`.
  The response has `replayed` and `entry: {id, confirmedAt}`. The source generates
  the ID. Confirmed time is the same transaction instant at PostgreSQL precision.
- `{state: RECORDED, result: {id, confirmedAt}}` permits comparing the original
  inside that transaction, and historical lookup by the same authorized actor.
  Do not expose the result until commit. Lookup never needs current possession.
  Conflicting payloads or keys fail. Missing history, invalid session, incomplete
  evidence, DB error and unknown results must never become VERIFIED_UNUSED.

### Binding the native consumer

[JdbcCourierHandbackEvidence](../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcCourierHandbackEvidence.java)
is opt-in. It has no bean or route. Supply the Runtime datasource and a default-off
feature gate. Enter `withKey(actor, key, designation, confirmed, work)` from
the issuer's live callback. Keep the same connection until commit. Never retain
the callback, and never generate a new key to recover a lost response.

- Map `Locked.state()` to Store.lock. Treat exceptions as unavailable or conflict.
  On VERIFIED_UNUSED only, resolve current Orders and possession under lock.
  Use `Locked.observedAt()` as the server time and pass the checked request and that
  exact instant to `record`. The caller is responsible for the live Orders view.
- On RECORDED use `Locked.stored()`. Construct
  [Triết's StoredConfirmation](https://github.com/phamquoainam/logistics-capstone-project/blob/9a3fccba90b7b8319bfbb5a14397d01df1212f09/app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/CourierHandback.java)
  from those fields in record order. Call `bind(expected, designated, verifiedNonCod)`
  with the original V93 designation and the verified non-COD decision.
  Do not fill any stored field from the mobile command. The SQL admission
  checks V93 even for a replay. The write and deferred check enforce non-COD.
- V95.3 uses the same COURIER_RECEIPT mode with `stored: true` alongside
  `key` and `command`. Only RECORDED adds the internal `stored` object.
  Its fields are id, request, requestVersion, shipment, courier, station,
  stationVersion, itemCount, environment, key and confirmedAt from V95.
  V95.2 continues to use the original shape without this projection.
  No raw label, contact, reason or additional Runtime privilege is needed.

- V95.4 rechecks the consumed quote, shipment and absence of any COD obligation.
  A recorded projection requires `verifiedNonCod: true`. This must never be a
  client value or a default. V95.4 keeps the signature and ACL unchanged.
- For the [independent Orders lookup](https://github.com/phamquoainam/logistics-capstone-project/blob/c328c4a786b28f07f1c20aad4620f0ed7f1d7d5b/specs/015-lastmile-attempt-pod/design.md#bc077-original-designation),
  use the following **inside** the live callback. Here `history` is the
  Orders History port, `command` comes from the Courier workflow and
  `locked` is the JDBC evidence callback. Never use the V93 creation key.

```java
var row = locked.stored();
var designated = history.original(locked::requireRecorded, command.key(), command.original());
var evidence = new CourierHandback.StoredConfirmation(
        row.id(), row.request(), row.shipmentId(), row.courierId(), row.station(),
        row.itemCount(), row.environment(), row.operationKey(), row.confirmedAt());
return evidence.bind(command, designated, locked.original().verifiedNonCod());
```

Do not retain the receipt callback until commit. Orders and Dispatch install
their own checks on the original transaction. This result is for recovery only.
A new scan or command needs the current evidence and its own admission.

[Joined PG fixture](../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/infrastructure/CourierHandbackPostgresCases.java)
requires an isolated fresh non-COD V93 request with physical Courier custody.
Pass an issuer that creates a new transaction per invocation, the original
designation and the independently checked physical request. The fixture returns
the winning key and ID. Verify recovery under a fresh login after permission
revocation is denied. Never reuse a shared or already confirmed cohort.

### PR144 historical lookup

For the [recordedHistory consumer](https://github.com/phamquoainam/logistics-capstone-project/blob/34b2f849794bd3ee1a402e1007fbb4d85fc184c6/app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/CourierHandback.java),
use the following adapter in the same callback. The implementation is unchanged
at `b064de0b`. `orders` is the V93 History port, `resource` is the original
ConnectionHolder, and `scope` is the StationReceivingScope of the issued
Courier. Check the original Station version and the live Station grants, even
if the last physical holder has changed. Do not use an assignment lookup as a
substitute for authorization or require an active assignment to recover.

```java
var confirmations = new CourierHandback.ConfirmationSource() {
    public CourierHandback.StoredConfirmation requireRecorded(Object tx, CourierHandback.Command cmd) {
        locked.requireRecorded(tx, cmd.key(), cmd.original());
        var row = locked.stored();
        return new CourierHandback.StoredConfirmation(row.id(), row.request(), row.shipmentId(),
                row.courierId(), row.station(), row.itemCount(), row.environment(),
                row.operationKey(), row.confirmedAt());
    }
    public boolean verifiedNonCod(Object tx, CourierHandback.Command cmd) {
        locked.requireRecorded(tx, cmd.key(), cmd.original());
        return locked.original().verifiedNonCod();
    }
};
var history = CourierHandback.recordedHistory(scope, resource, command, confirmations, orders);
return CourierHandback.recover(scope, command, history, resource);
```



### Station scan

[V95.5](../../app/backend/src/test/resources/handback-migration/V95_5__station_handback_scan.sql)
requires an admitted Ops clerk with SITE_READ, STATION_HANDBACK_READ and
STATION_HANDBACK_CONFIRM at the active designated Station. The Courier
confirmation must already be committed. A new scan requires the original
Courier to hold the designated parcels under the effective assignments.

1. Use `SCAN_RECEIPT` with `{key, command}`. Supply exactly confirmation,
   request, requestVersion, stationVersion, shipment, parcel and labelSha256
   in the command. The digest covers the original UTF-8 barcode without
   trimming. The server checks the selected parcel against V93 and the digest
   against the expected label. Do not persist or send the raw label to SQL.
2. RECORDED returns the original result for this clerk and key. On response
   loss only read. A different key for the same clerk, confirmation and parcel
   is a conflict. A missing confirmation or unknown result never permits a write.
3. On VERIFIED_UNUSED alone, keep the transaction open. Perform the current
   application review with Orders and use the returned observedAt. Only then
   submit `HANDBACK_SCAN` with the same command plus `scan`, the UUID generated
   by StationHandbackScans. The public operation key remains separate.
   Compare entry.id and entry.scannedAt with the original in this transaction.
   A replay returns the initial ID even if a new candidate ID was supplied.
4. Disclose only the ID after commit. Scans never transfer custody, issue a
   Station receipt, authorize another clerk, or count as sender delivery.

## Recovery after commit

- [Courier](https://github.com/phamquoainam/logistics-capstone-project/blob/9a3fccba90b7b8319bfbb5a14397d01df1212f09/app/backend/src/main/java/com/elogistic/backend/dispatch/internal/application/CourierHandback.java)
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

On PG18 in a separate private database, V95 through V95.2 applied three
migrations then zero. The 16 ACL denials, orphan and version guards, and
finite grant cleanup passed. Log SHA-256
`E4D7F50ECD764CBFC6977F8EF2E05A0FED24778923491AA9CABFA9F6B0F799F5`.

Joined PG18 with V93, V94 and V95.2 exercised a Personal shipment with two
parcels, one reassignment for reattempt and a real release. The Courier
confirmation rolled back on an exception. Concurrent keys produced a single
winner. Re-reading returned the exact confirmation ID and instant.
A changed Station version, mismatched confirmation and disabled gate failed.
Both parcels remained with the Courier. The temporary confirmation permission
was revoked and the cluster stopped. Log SHA-256
`57F2A0950B997092859A76A9D3F8CA07A3B77B93747D7B8119B417716F14E14C`.

With V95.3, the joined fixture exercised a disabled gate immediately before
commit, verified the write was rolled back, and successfully bound the stored
fields to the designation using PR144 at `9a3fccba`. A fresh login after
revocation could not recover with the winning key. PG18 stopped. Log SHA-256
`04EBA17155D343D120DA5B35C1C2C8BD53544B25213FECEC410A9C664945B441`.

PG18 with V95.4 also passed the combined receipt lookup. PR201
`c328c4a7` reconstructed the designation from the database. PR144
`9a3fccba` bound the stored confirmation. A different operation key and
transaction resource failed. The isolated exercise used test admissions,
a Personal shipment and no live handset. Guard rollback, concurrent keys,
unchanged Courier custody, revoke and a fresh login after revocation passed.
The owned cluster stopped. Log SHA-256
`74B8FE020E95DBE04B7C4F0C91119A9F078EAF3658734E9B531812FE02CA5583`.

This is source integration only. A different active Station with sufficient
grants, Business, post-movement recovery, Station receipt,
the production workflow composition, HTTPS and Android are still pending.

V95.5 · [Station scan fixture](../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/infrastructure/StationHandbackScanPostgresCases.java)
exercised both original Booking labels using a new Ops login on the same
two-parcel Personal shipment after the Courier confirmation. Crossed labels,
reusing a key on another parcel and duplicating a scan under another key failed.
A forced rollback left the key unused. A successful replay returned the same
scan ID and timestamp. Both parcels remained with the Courier. The two Station
grants and the Courier confirmation grant were revoked and PG18 stopped.
Log SHA-256 `EDDB2634BCB6BDAF6D535A9A1798D1B95D66200EBB3FC686B138CA11BCD01F59`.
This test exercised the SQL and admission path. The Station application store,
final receipt, movement and Web/Android acceptance are pending.

[Combined historical lookup](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7802503375)
with PR144 `34b2f849`, PR201 `c328c4a7` and the JDBC Station binding from
PR217 `c9def06f` passed on PG18 with V95.5. The lookup reconstructed the
original confirmation from persistent storage. A different transaction
resource, another key and a callback used after return were refused. Custody
remained with the Courier. Temporary grants were revoked and PG18 stopped.
Log SHA-256 `D0283BFFD3ECBF3EEF1B1B7D29D0F9E7F24814A62F951726B004130F9743B2CF`.
