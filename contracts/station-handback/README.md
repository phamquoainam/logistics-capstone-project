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

V95.1 through V95.9 are **isolated TEST migrations** only. Select the matching
V91.1 owner profile described above for a fresh database. Both functions
remain off the normal application path. The isolated path includes Courier confirmation,
Station scans and a final Station receipt.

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
V95.4 (historical non-COD verification), V95.5 (Station scan), V95.6 (Station
receipt), V95.7 (original Release proof), V95.8 (Station history non-COD
check) and V95.9 (prior transaction required) in order after V95. Both signatures
are fixed. No shared target is enabled.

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

### Failed second attempt

Only a fresh Courier confirmation can ask for the proof of an earlier
Release. Resolve the designation on the server. Acquire the original command
key via `JdbcCourierHandbackEvidence.withKey` before Station scope. Use the
issued connection throughout. On RECORDED use the historical read alone.
On VERIFIED_UNUSED, read the current Orders designation. For each second
failure obtain the original approval from Orders, and the effective
Assignment and immutable link from Dispatch. Call

```java
locked.requireOriginalRelease(resource, link, second);
```

Here `link` is the DeliveryReattemptLink with the first approval, and
`second` is the exact current FailedDeliveryReads.AttemptEvidence. Require
the physical holder, assignment and terminal checks separately. Never fetch
a second Release using the successor ID. Never require unrelated parcels to
remain with that Courier. The TEST owner compares the full immutable V73 load,
versions, scan set, command receipt and audit with V93 and V94. The read
returns the same key state, without disclosing the original manifest.
An unavailable proof aborts the transaction. The private guard repeats
before commit. This proof grants no right to record POD or move custody.

### Station receipt

Use the same clerk and the same approved Station version throughout.
The `STATION_RECEIPT` read takes `{key, command}`. The exact command contains
confirmation, request, requestVersion, stationVersion, shipment, scanIds
(sorted ascending by canonical UUID text) and confirmed=true. The scan set
must match the full designated subset for that clerk. Neither an outbound
manifest nor a scan from another clerk supplies an item.

After a VERIFIED_UNUSED result, keep the key lock and run the current
Station review. Only after explicit confirmation and EXACT_SET submit
`HANDBACK_CONFIRM` with that command. Station confirmation, receipt, item
versions, audit and the STATION_HANDBACK movement are one transaction.
For a fresh write, compare confirmedAt exactly with the PostgreSQL transaction
instant returned by the locked read. A historical receipt keeps its own time.
The receipt ID and movement ID must differ.
The existing unique movement_id links to the receipt. Every parcel moves
from the original Release version to the next version at the designated
Station. Only publish after commit. On a lost response read with the same
key and selection, and return the recorded receipt. Never assume the write
failed or infer an authorization to redeliver or return to sender.

### Station receipt lookup in an admitted transaction

[JdbcStationHandbackRecovery](../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcStationHandbackRecovery.java)
uses only STATION_RECEIPT. Run it in a fresh TEST Identity callback for
the original clerk. Keep the same physical READ COMMITTED transaction. Use the existing
JdbcStationReceivingScope.operations admission from OPS-10 with HANDBACK_CONFIRM.
Identity locks administration before Network. The lookup has no submit fallback.

Pass the original operation key, target and distinct scan IDs. Obtain the
original designation, committed Courier proof and recorded scans independently
on the server. Never construct them from a form or from the current holder. The
adapter checks the persisted result against those records, including every
scan-to-parcel binding, custody increment and the original confirmation.
A disabled gate, missing result, wrong key, changed selection or unavailable
proof aborts the transaction. The caller must wait for commit before publishing
any result. The adapter registers a private read-back before commit, after
the Identity callback has closed.

The [PG18 fixture](../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/infrastructure/StationHandbackRecoveryPostgresCases.java)
uses the scan results returned by verifyRecorded and the committed result from
StationHandbackReceiptPostgresCases.verify. Run each lookup with its own Ops
transaction. The isolated Business check on V95.7 recovered the same receipt
and movement after both parcels changed holders. Wrong key, partial selection,
foreign transaction resource, disabled feature and disabling before commit
were rejected. Both Station grants and the Courier grant were revoked and
PostgreSQL stopped. Log SHA-256
`CD53799B2E09CA70155D4CD33D1EECA272EC382E990EDC9D9965A8CEA0D660A9`.
This fixture retains the independently committed observations across transactions.
Durable rehydration after process restart still needs verification.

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

### Station history from a fresh client

Use [JdbcStationHandbackRecovery.lookup](../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcStationHandbackRecovery.java)
in a fresh Identity transaction at READ COMMITTED with the original clerk, current
HANDBACK_CONFIRM scope and the original command locator. Supply request and Station
IDs with revisions, confirmation ID, shipment ID, clerk operation key and the
distinct scan IDs. Actor, session and security version come from admission.
Use [Orders StationHistory](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7806421251)
on the same data source.

1. Call STATION_RECEIPT with the exact existing key and command plus top-level
   `stored: true`. [V95.8](../../app/backend/src/test/resources/handback-migration/V95_8__station_handback_history_non_cod.sql)
   reuses the existing locked receipt check. Only after RECORDED does it verify
   the consumed non-COD quote, owner, shipment snapshot, absence of a COD obligation
   and, for Business, the matching organization booking receipt.
2. [V95.9](../../app/backend/src/test/resources/handback-migration/V95_9__station_history_committed_only.sql)
   requires the persisted confirmation to predate the recovery transaction.
   V95.6 stamps the receipt with the writer transaction start, even inside
   a savepoint. If the timestamp is equal or later, retry only the read in a
   fresh transaction. A transaction cannot prove its own uncommitted receipt.
   The command still verifies its provisional write before commit.
3. Bind the receipt to its movement and exact scan set. Only during the callback
   can Orders use the same transaction, clerk key and StationRecord to recover V93.
   Match every original parcel and its previous custody version to the movement.
4. Recheck the persisted record and authority through commit. Return only the
   internal acknowledgement after commit. No lookup grants permission to write,
   retries the operation or needs a Courier key. An unused key, an unavailable
   source or a mismatch cannot produce an acknowledgement.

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

At V95.4 this was source integration only. A different active Station with sufficient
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
This test exercised the SQL and admission path before the final Station command.

[Combined historical lookup](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7802503375)
with PR144 `34b2f849`, PR201 `c328c4a7` and the JDBC Station binding from
PR217 `c9def06f` passed on PG18 with V95.5. The lookup reconstructed the
original confirmation from persistent storage. A different transaction
resource, another key and a callback used after return were refused. Custody
remained with the Courier. Temporary grants were revoked and PG18 stopped.
Log SHA-256 `D0283BFFD3ECBF3EEF1B1B7D29D0F9E7F24814A62F951726B004130F9743B2CF`.

### V95.6 and V95.7 integrated TEST

PG18 on a fresh two-parcel Personal shipment, one actual V94 successor,
V93 history revisions 3 and 5. Joined Orders c328c4a7, the Station scope
from c9def06f, and [Courier recovery at 047713ce](https://github.com/phamquoainam/logistics-capstone-project/commit/047713ce1c58faf7ba98c1461c6c025e9c41228e)
(unchanged at dd1fa2a9). The combined fixture used isolated test admissions
and the persisted history of the original assignment.

- Supply the retained first approval and second evidence to
  [verifyReattempt](../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/infrastructure/CourierHandbackPostgresCases.java).
  The original load and receipt passed, and a different Ops key, a foreign
  transaction resource and substituting the first failure for the second failed.
- Use the two committed scan IDs with the [Station fixture](../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/infrastructure/StationHandbackReceiptPostgresCases.java).
  Incomplete, foreign and duplicate scans and absent consent failed. Forced
  rollback left both parcels with the Courier and the key unused. On commit
  both moved to the designated Station. Replay returned the same receipt and
  movement. Another key could not take the same set again.
- In a fresh transaction, JdbcCourierHandbackRecovery returned the same
  Courier confirmation after movement. A fresh login after revocation failed.
  Two Station grants and one Courier grant were revoked and the cluster stopped.

Log SHA-256 `8285F71173E5A751BA34679B8473352A9CB582CB946B5E5BDC2E3216E3DDFD14`.
The [Business two-Station check](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7803666287)
covers the earlier V95.4 boundary. The subsequent Business exercise on
[56f243ea](https://github.com/phamquoainam/logistics-capstone-project/commit/56f243eacee083a92ad6a6b113ccbd63f513e16e)
also passed the same V95.6 and V95.7 cases, including the two-parcel receipt,
movement, rollback and post-movement recovery. The isolated runner used
`genuineBusinessStationReleaseWorkflowFromFreshCleanReceiving`. Temporary
grants were revoked and PG18 stopped. Log SHA-256
`1E6D27D821ACA7A0B59E595FDFD2043CAD8362AA4EF91ADB34ED4CE49B3C8730`.

### Joined second attempt

[Business and Personal PG18 TEST](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7804569165)
used Orders `d3f7c165`, Dispatch `17cfe8dd` and Station `52e38596`. Inside the
unused key callback, pass the same transaction resource to both readers.
Use the following check for each designated item with a second failure.
The first failure alone has no reattempt approval.

```java
var proof = view.requireUndelivered(resource, item);
view.requireCurrent(resource);
assignments.requireReattempt(resource, original.station(), proof.approval().orElseThrow(),
        proof.current(), locked::requireOriginalRelease);
view.requireCurrent(resource);
```

The joined fixture verified both items, the original Release, Station receipt,
two custody changes, rollback and recovery after the movement. It supplied
the Orders access callback and feature gates. Each run revoked the two Station
grants and one Courier grant, denied recovery on a fresh login, and stopped
its private cluster. Both runs used fresh local PGDATA after earlier bootstrap
HTTP 503 responses. The cause of those responses remains unverified.

| Cohort | Log SHA-256 |
|---|---|
| Business | `4E019D78081337C786C8B688CAFF4487493E18CBEE3008FCE168D3260AAFC3F1` |
| Personal | `9345FDE58AA93332695C18D1B54D052B9EC1185FE464EFEC1FBE7AAD357CA84D` |

### Courier confirmation and Station recovery

The next Business PG18 TEST used the [Courier confirmation implementation](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7804938869)
from #144 `8c026620`, the existing #201 Orders implementation `d3f7c165`
and #220 Booking mode verification `3323aca1`. The isolated launcher supplied
the original designation from Orders, the same V95.7 location and the OPS-10
Station scope from `c9def06f`. Adapt the Booking callback as follows.

```java
(admission, anchor, reject, verify) ->
        restrictions.verifyMode(admission, anchor, reject, verify) == PendingCodBookings.Mode.NON_COD
```

Use this callback with CourierHandbackRequests and pass requests::requireNonCod
to JdbcCourierHandbackConfirmation. Each fresh invocation checked both parcels.
A forced rollback left no confirmation. A new transaction with the same key
committed, then replay returned the original confirmation without re-entering
the Booking callback. One parcel had a first failure and the other a second.
Both remained with the Courier until Station confirmation.

The same cohort passed Station scans, receipt, atomic movement and recovery by
both actors. After each revocation a fresh login failed to recover the original
result. Two Station grants and one Courier grant were revoked. PG18 stopped.
Log SHA-256 `DC901469ABBC7974DB598874EEA3771562C7B3CA4EFCAF2A4CCC1989F04F3D16`.

The launcher used isolated Identity test admission and explicit test inputs.
Station writes used the PostgreSQL fixtures. Production composition, an
end-to-end Station command adapter, restart recovery, HTTP, Web, Android and
shared acceptance remain unverified in that run.

### Admitted Station commands

Use [JdbcStationHandbackCommands](../../app/backend/src/main/java/com/elogistic/backend/dispatch/internal/infrastructure/JdbcStationHandbackCommands.java)
inside the same live Identity and Network scope as receipt lookup. Pass the
DataSource of that transaction, a disabled-by-default gate and one Orders
provider implementing both HandbackRequestReads and FailedDeliveryReads.
The joined test uses JdbcFailedDelivery from #201 `d3f7c165`. A provider
without requireUndelivered cannot authorize a new scan or confirmation.

The issuer supplies the committed Courier proof, previous committed scans
and the original Release proof for each reattempt. Never bind Evidence
from a client. For a scan supply one binding and its physical label. Keep
the original operation key, binding and digest for recovery. For confirmation
supply the exact scan IDs and explicit consent. These operations share the
V95.5 and V95.6 transaction checks. Only VERIFIED_UNUSED enters the current
Orders, assignment and custody checks. RECORDED reuses the original result.
On lost response call recoverScan or recover in a fresh authorized transaction.
Neither lookup submits a command. Publish only after commit.

[PG18 cases](../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/infrastructure/StationHandbackCommandPostgresCases.java)
ran on the same Business journey described above, replacing the Station SQL
fixture writes with admitted application commands. Crossed labels, missing
parcels, absent consent and switching off the gate before commit all failed.
Both parcels stayed with the Courier through rollback. A retry with the
original key moved both in one transaction. Reversed selection returned
the original receipt. Another confirmation key failed. Both actors recovered
after movement and lost access after revocation. Two Station grants and one
Courier grant were revoked. The private PG18 cluster stopped.
Business log SHA-256 `E2CDB529569D671528A88A9CBDBE63CD9281CDDBF6E059BDC936492C2E0C1859`.

The test retains independently committed observations across transactions.
[Station history after restart](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7805496295)
was still pending at that revision. See the fresh client check below. No new migration, grant,
bean, HTTP route, shared activation or Web/Android acceptance.

### Joined Dispatcher and Station commands

[PG18 on 1777f298](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7805796369)
also passed on a separate Personal shipment using the same command adapters,
revocation checks and cleanup. Personal log SHA-256
`62AC7BEB4A87CC8F636E49AA80DD86DC4DA3A373B34DE2F3522A895B393B36FB`.

A fresh Business run then used [DispatcherReattemptCommands from #144](https://github.com/phamquoainam/logistics-capstone-project/commit/9ac203fff35441ad3aae4ef3fd417bbc0312db27)
with the same Orders provider, Courier confirmation, Station commands and
schema. Supply JdbcFailedDelivery directly to DeliveryReattemptPostgresCases.verifyCommand.
The approved revision came from the persisted decision joined to its V94 link.
After the rollback check, the Dispatcher committed one successor assignment.
Recovery and replay preserved the assignment. The second failure on that parcel
and a first failure on the other led to one request and one two-parcel movement.

The test rejected a scan lookup before submission, a different scan key or parcel,
a disabled gate before commit and a receipt lookup after rollback. Both actors
recovered after movement and were denied after revocation. The two Station grants
and one Courier grant were revoked and the private PostgreSQL server stopped.
Business log SHA-256 `21BC4FB13A36CC4C878277ABF6DFD5FE83A445F83F5D3C5E3C2DFD4F4BBD5475`.
These are isolated Java and PostgreSQL results using the test token verifier and
server-side fixture inputs. The run did not exercise a process restart or a UI.

### Fresh Station client on Business

[Joined check](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7806645000)
on V95.7 with Orders eb7742a0 and the db6316c6 reattempt changes from #144.
A separate JVM logged in after Station receipt and recovered the original
receipt ID, movement ID and count of two using the clerk locator alone.
No designation or prior Courier observations crossed the process boundary.
A second JVM was denied after revocation. Both logged out. The private PostgreSQL
18 instance stopped. Log SHA-256
`045A6E348421029F0C93E54B67425693ACBD4E6E94B7502840F613A8AEEC3210`.
This first check relied on the non-COD validation at write time. It did not
exercise V95.8, a restart of the database or service, or any user interface.

### V95.8 on a fresh Business shipment

With Orders eb7742a0 and the [ab8bade5 changes in #144](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7806538698),
apply the Courier lookup operation to the two Station scope classes in #217
c9def06f. Preserve the Pickup confirmation projection and both COD operations.
Both Ops entry points must exclude COD, Courier tasks and both Courier handback
operations. The Courier lookup scope cannot admit confirmation.

Run [StationHandbackCommandPostgresCases.verify](../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/infrastructure/StationHandbackCommandPostgresCases.java)
with JdbcFailedDelivery as all three Orders ports. The TEST runtime role could
not execute the previous reader directly. An invalid stored selector failed.
Lookup with a partial StationRecord, a different resource or key, and access
after callback exit failed. The two-parcel receipt and movement matched in
a fresh JVM. After revocation a fresh Station login and the Courier lookup
were denied. Two Station grants and one Courier grant were revoked and the
private PostgreSQL 18 cluster stopped. Business log SHA-256
`B2FB721032F0AEF17FD31CDDAFEAF04ADC57C845FE086BB86AD0DBBBF3D0884E`.

The joined test uses the existing Identity test token verifier and a private
launcher. The separate Maven run on this branch passed 87 tests, including
architecture, role boundaries, handback and return review. The isolated
source check does not enable any shared service or prove physical receiving.

### Personal upgrade and recovery by both actors

[Joined result](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7807024824)
on d1f77d83 with Orders eb7742a0 and [Dispatcher and Courier from #144](https://github.com/phamquoainam/logistics-capstone-project/commit/202664d664e85aa5ed741019ab5a5cad4fdafd27).
The private Personal fixture validated V95.7, applied V95.8 once and applied
zero changes on the next migration. Use the binding and assignment revision
overload of DeliveryReattemptPostgresCases.verifyCommand, with JdbcFailedDelivery
for both Orders ports. At history v5, verifyRecorded matched the original
Dispatcher decision. Repeated submission returned that decision and an unknown
recovery key failed. One handback request covered both parcels.

After Station receipt, run each lookup in its own fresh JVM with a new login.
The clerk recovered the same receipt, movement and item count. For the Courier
use JdbcCourierHandbackLookup.recover with the assigned Station, request revision
and the original Courier key. The stored confirmation ID matched after custody
moved. Neither side received the other actor's key. After revoking the original
two Station grants and one Courier grant, two more fresh JVMs were denied.
The clients logged out and PostgreSQL stopped. Log SHA-256
`07D2294E188871B43E85D66C5A2C045607E15CE769B55FA68E273DDF9D4346D4`.

The test still used [fixture input for the first failure](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7806843602).
It did not restart the server or database, run the Web or Android flow, or
enable any shared environment.

### Committed receipt recovery

[Business upgrade](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7807303207)
with Orders eb7742a0 and Dispatcher and Courier 202664d6 reproduced the problem
on V95.8. In one transaction confirm returned a provisional movement and lookup
acknowledged it. Forced rollback left both parcels with the Courier. On this
same shipment, outside the failed transaction, V95.9 migrated once and then
zero times. The new lookup failed before invoking Orders. A later explicit
confirmation succeeded. Business log SHA-256
`1BD48588830872994B935186209EAF5738930F544903176027EE2DC157DEC34B`.

A fresh Personal run used V95.9 plus the two recovery methods taking
previously retained observations. [The joined cases](../../app/backend/src/test/java/com/elogistic/backend/dispatch/internal/infrastructure/StationHandbackCommandPostgresCases.java)
first verified that the writer returned a result, then denied recovery inside
that same transaction for the scan, the full receipt and the locator lookup.
Both parcels stayed with the Courier after each rollback. An explicit retry
with the original key committed one movement. Recovery from separate Station
and Courier JVMs succeeded after transfer, then failed after the two Station
grants and one Courier grant were revoked. Private PostgreSQL 18 stopped after
each run. Personal log SHA-256
`EC6150CD045DE5E04ADC33117823BA1D2F08C8AD7295B83A319E6543E7A6A669`.

The time comparison is deliberately conservative. An equal timestamp or
clock regression makes the prior result unavailable until a later read can
demonstrate ordering. Never infer that the operation key is unused. These
tests used the existing isolated token verifier and first failure fixture.

### First failure from the original release

For a new Business non-COD shipment on PostgreSQL 18, the first parcel
used [Dispatch selection and Courier admission](https://github.com/phamquoainam/logistics-capstone-project/commit/cc76c073e4fd5a717979853b9d06bb0a7696b66a)
and [Orders initial history](https://github.com/phamquoainam/logistics-capstone-project/commit/31e6367d3477685968c964174837009941e9605a).
The isolated composition used OPS-11 8a5842ed with Station scope from
#217 c9def06f and Booking mode verification from #220 3323aca1.
The ten V95 through V95.9 migration files matched the Station branch.

1. Grant the released Courier the finite failure action through TEST Workforce
   at the assigned Station. Authenticate again. Resolve the parcel with
   `failureSelections` in the native transaction. Check the actual Booking mode,
   Courier, permissions, assignment and custody on this resource.
2. Use the same `JdbcFailedDelivery` instance for `initial` and the command.
   Confirm the refusal from v1 to v2, then recover the matching receipt with
   the same key and observation in a new transaction. Assert one attempt.
3. Follow the second parcel through the V94 successor and the joint request.
   This Business run retained a fixture for the second parcel's failure inputs.
   Revoke the failure action. Confirm the handback as Courier, scan and
   receive both parcels at the designated Station. Verify one movement.
4. Read the original Station receipt and Courier confirmation in separate JVMs
   after transfer. Revoke the two Station grants and the Courier handback grant.
   New logins could no longer recover the results. PostgreSQL stopped.

Log SHA-256 `83D84FD74180AA32D29222AB8D50C13A03E43937684584891AC36420100D57EA`.
The test used an isolated token verifier and a private Java composition.
It did not exercise the subsequent HTTP controller, HTTPS, Web or Android.

### Both parcels and a second attempt on Personal

The next isolated Personal shipment used the same revisions, this time with
the Courier admission for all three failure commands. Run
[verifySelection and verifyPendingLookup](https://github.com/phamquoainam/logistics-capstone-project/blob/cc76c073e4fd5a717979853b9d06bb0a7696b66a/app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/DeliveryReattemptPostgresCases.java)
on the same cohort as the Station commands.

- The first recipient refused. For the second parcel two concurrent submissions
  of the same absence observation returned one receipt. V94 supplied v3 for
  the actual successor. The next refusal advanced that history to v4.
  The final joint request referenced v3 and v5. Changing Courier, Station,
  shipment, parcel or assignment version failed, as did disabling selection.
- Before the Courier confirmation committed, both lookup and recovery failed.
  Each rollback left the original key unused. After explicit confirmation,
  the Station received both parcels in one movement. Fresh JVM checks for
  both actors passed after transfer and denied access after revocation.
- All four temporary failure and handback grants were revoked. The isolated
  cluster stopped. Log SHA-256
  `A3D5B01627C34E6DA64324C352CCE0DC6568A1641AC35020733345EBCD2016A7`.

The Station designation still used the joined TEST assignment adapter.
This verifies the Java and database boundary. Web and Android acceptance
remain open.

### Controller and Station on Business

The next Business cohort used [CourierFailureHttp and the reporting workflow](https://github.com/phamquoainam/logistics-capstone-project/commit/3e0d3a922865442058bda0834f1d341e1b976bba)
with Orders 31e6367d and the same V95.9 Station implementation. The TEST
adapter supplied servlet requests and token verification. The controller
entered the JDBC Courier transaction itself. For each report the test
compared the public attempt ID and time with a separate protected recovery
and required `Cache-Control: no-store`.

Both the refusal and the reattempt receipt matched. Two concurrent absence
reports with the same key returned one result. After revoking
`DELIVERY_FAILURE_CONFIRM`, a fresh login failed both receipt lookup and
replay with `AUTHORITY_REQUIRED`. The attempt count stayed at three.
The two parcels then completed handback and the same Station and Courier
recovery and revocation checks. The isolated cluster stopped.
Log SHA-256 `E3A8C008C3C28E380D9813CF25046D9536E2149A1AE5BF264DD87E31CBA9680B`.

### Mobile payloads through Station on Personal

The next isolated shipment used [the Mobile request builder and receipt parser](https://github.com/phamquoainam/logistics-capstone-project/blob/36049746887167fb07f7902f7e083d83eaed155f/app/frontend/mobile/src/features/delivery/courierFailureReport.ts),
the same 3e0d3a92 controller and [Orders c85a020d](https://github.com/phamquoainam/logistics-capstone-project/commit/c85a020d001b0bd050993d8b8fede7f2928b0600).
Use the preceding Business sequence with these changes.

- Transpile the six TypeScript modules from 36049746. Pass only synthetic
  command data over local pipes. Use the path, two headers and JSON body
  from `failureEnvelope` for the controller fixture. Validate the serialized
  response with `failureResult`. Reject an extra history field or a key in
  place of the attempt ID. Compare the successful response with a fresh
  authorized receipt lookup.
- Use the c85a020d `JdbcFailedDelivery` for both writing and reading.
  Before commit, try recovering the attempt, viewing the reattempt decision
  and reading the handback request from distinct reader instances in the
  writer transaction. All three reads failed. Rollback left no corresponding
  record. Subsequent committed commands and lookups passed.
- The original refusal, concurrent absence reports and failed second attempt
  produced three attempts. Revocation blocked both controller actions on a
  fresh login. Courier and Station rejected provisional lookups, transferred
  both parcels together and recovered each actor's own committed result in
  new JVMs. After the four revocations the corresponding denials passed.
  PostgreSQL stopped. Log SHA-256
  `774B6CEF0BA22100E7844394D8223CF4EEB3AFB2A58201E22E2E1FF28B0DD327`.

These tests ran the Mobile serialization code in Node with a servlet fixture.
They leave device login, HTTPS routing, the Station Web flow, service restart
and shared runtime acceptance open.

## Station pending queue

[BC077-STATION-WEB-1](../../specs/016-returns-reverse-logistics/spec.md#bc077-station-web-1--nhận-lại-kiện-tại-trạm-trong-test-cô-lập)
is limited to isolated TEST. [Source c68d7b4f](https://github.com/phamquoainam/logistics-capstone-project/commit/c68d7b4f6d3cbad5b924708fcd59e8903961de3f)
adds V95.10 in test resources after V95.9. Retain the same Runtime entry point
`dispatch.station_handback_read`. The older reader is private. No new role,
privilege or table is required. The index orders confirmations by Station,
version and confirmation ID. This increment registers no bean or HTTP route.

Within the existing Identity transaction, issue the HANDBACK_CONFIRM scope
for the active receiving Station. Invoke `JdbcStationHandbackQueue.pending`
with the previous page's cursor or null and a limit from 1 to 20.
Use `detail` with that Station and the selected Courier confirmation ID.
Only the current clerk's committed scans appear. Never serialize SQL rows.
The Java adapter resolves each private request version with Orders and
requires current undelivered evidence for every designated parcel before
projecting the response. An unavailable source fails the read. The journal
repeats the guarded query before commit and rejects a changed snapshot.

### Reproduction and limits

Use the preceding Mobile payload sequence with Orders c85a020d,
Spring Reporting 2e8fcbfe, Mobile codec 36049746 and Booking 3323aca1.
Include V95.10 and invoke `StationHandbackCommandPostgresCases.verify`
with the same authenticated two-parcel cohort. Keep reads in independent
transactions. Check a single pending confirmation, invalid page size,
wrong cursor version, extra fields and an unknown confirmation. Verify
zero scans after rollback, then one and two committed scans. A failed
final confirmation leaves the row pending. Committing the complete set
removes it, closes detail and preserves receipt recovery.

- Business, PostgreSQL 18. The SQL checks above passed on V95.10.
  Log SHA-256 `C68C598C3E45DF3C0E27FD544ACB19BA9E0B0CFA55FC56C4CB66CBCB75079CDD`.
- Personal, PostgreSQL 18. The same SQL checks plus the typed adapter,
  Orders evidence and disabling the feature after reading but before commit
  passed. Log SHA-256 `4C7EE1A34F2C6182A5EB3BD8B8AE2A0C68826B31F70E3CB29A496B5BE5035361`.
- Both runs recovered the original receipts in fresh JVMs, revoked the
  temporary grants, denied access after revocation and stopped PostgreSQL.
  The Business run predates the typed adapter. Multi-page and second-clerk
  integration, the HTTP endpoints, Web, Android and shared target acceptance
  remain open. No activation or change to T14.

## Station queue HTTP reads

[854b5d97](https://github.com/phamquoainam/logistics-capstone-project/commit/854b5d97d6ec2acf90cb333cff10519a2fd7dd30)
adds two GET routes under `/api/v1/ops/sites/{siteId}/handbacks`.
These reads require the Ops guard, a current session, the three permissions
above and an active receiving Station. The feature stays off by default.

- The root returns `stationVersion`, `items` and a nullable `next`. The optional
  `limit` defaults to 20 and must be between 1 and 20. When `next` exists,
  pass both `after` and `stationVersion` from that object. Restart at the first
  page on a changed Station. Each summary carries `confirmation`, `shipment`,
  `count` and `confirmedAt`.
- Append `/{confirmationId}` without a query to read `stationVersion`,
  `summary` and `parcels`. A parcel has its ID in `parcel`, with `scan` and
  `scannedAt` both null until the current clerk's scan commits.
- Both routes reject bodies, unknown parameters, duplicate parameters and
  command keys. Responses use `Cache-Control: no-store`. On 401 clear session
  state. On 403 clear the selection. On 404 refresh the list. On 503 discard
  the previous data and offer a fresh read. None of these failures means the
  clerk has received a parcel.

### Isolated host composition

Use the `customer`, `identity`, `postgres` and `test` profiles, SANDBOX rollout,
TEST for both Operations and shipping, and the existing Operations configuration.
The only additional switch is `shipping.pilot.station-handback-enabled`.
The isolated host must supply the Orders `HandbackRequestReads` implementation
and one `JdbcStationHandbackQueue.Admission`. Bind the latter to the same
Station issuer used for Pickup. In its `receive` callback use
`network.operations(actor, station, Operation.HANDBACK_CONFIRM, (tx, who, scope) -> work.apply(tx, scope))`.
Use one DataSource. The standalone branch does not supply the joined host.
Missing owners prevent startup with the feature enabled. No new DB access
or HTTP command routes are included.

### Verification on 18 December 2026

Twelve JUnit tests passed across the guard, HTTP and two configuration suites.
The isolated PostgreSQL 18 Business run used the preceding cohort with the
actual Ops transaction, Station issuer and Orders adapter. The test supplied
the admitted request context and bound the reader directly through MockMvc.
The guard and Spring bean registration were tested separately.

Before receipt, GET with limit 1 found the expected shipment and confirmation.
Detail showed two parcels. Limit 21, a partial cursor and a clerk parameter
returned 400. Wrong Station returned 403, unknown confirmation 404 and loss
of the feature flag 503. After receipt the page was empty and detail returned
404. Both actors recovered the original results in new JVMs. Subsequent
revocations denied access. The private cluster stopped. Log SHA-256
`4C25E90A2CDE4FA230A224D43EF6EF0FDD8D54A612CF881BA6C7FAB656ED3431`.

At that revision the open items were the combined host, browser transport, POST scans, confirmation
and read-only recovery using server-resolved evidence, second-clerk and
multi-page tests, Android and integrated acceptance.

Triết's [compatibility check](https://github.com/phamquoainam/logistics-capstone-project/pull/219#issuecomment-7814552932)
matches the backend tree of 944d18f0 to 2e8fcbfe and the four failure
modules to 36049746. Mobile service and client changes need their own
integration checks.

## Operations Web and HTTPS evidence

Use the existing TEST Station queue settings above. Build the Operations
bundle with `VITE_STATION_HANDBACK_ENABLED=true` for the isolated run.
The menu and `/ops/handbacks` require a TEST operator. The flag defaults
to off. A clerk can inspect a pending shipment and their own scan progress.
Viewing or refreshing a record never transfers custody.

### Business, 18 December 2026

[Web f5d3152a](https://github.com/phamquoainam/logistics-capstone-project/commit/f5d3152aebc5ecb0d93c4a69cf35643c080a60b2)
and [Station reads 854b5d97](https://github.com/phamquoainam/logistics-capstone-project/commit/854b5d97d6ec2acf90cb333cff10519a2fd7dd30)
passed the two-parcel Business read in Edge over HTTPS on an isolated
Spring host with PG18 V95.10. The host used the existing Station issuer,
Orders c85a020d and the real Ops guard on the same DataSource. The test
checked the temporary certificate and hostname, logged in as the assigned
clerk, selected the Station, opened the expected shipment, verified two
unscanned parcels, checked no-store and keyboard focus, and logged out.
Neither HTTP route was intercepted. This run used a private test launcher.

After that read the same cohort exercised scan and confirmation through
the JDBC service. MockMvc checked disappearance from the queue and 404
on the previous detail. A fresh JVM read the receipt. Revocation removed
two Station grants and the Courier grant. Fresh sessions could no longer
recover the prior result. The isolated server stopped. A Staff delivery
worker warning occurred during setup. No email acceptance is inferred.

| SHA-256 | Artifact |
| --- | --- |
| `D49FD95E925DFA6ADFDBAA6B17D951D1571030F440ECF783BC6721059FE3BB52` | Operations JavaScript |
| `517471CB2607D1F3F336EF57644F03B2CEFFD852E748EBE98707AAC8710A96B2` | Filtered Edge report |
| `78C795B34A5372D5D31D3F3BC1EFA75B7370D1C4F36752B3A921C7FD0AF4EF4E` | PG18 integration log |

### Personal and repeatable browser check, 18 December 2026

The Personal cohort used Web dabe74dd with the same two real GETs, guard,
Station and Orders integration. It used the
[checked-in browser helper](https://github.com/phamquoainam/logistics-capstone-project/commit/2b383788a95e1400c89cd71881f38ccad7c0d768)
inside the isolated integration fixture. Edge recorded one pass and
LOGGED_OUT. The input and temporary key store were removed. The report
contains only test status and counts, so its digest matches Business.

The service rejected mismatched labels and incomplete scans. After
confirmation the two movements committed together. MockMvc verified
removal. A fresh JVM recovered the original Station receipt and another
recovered the Courier confirmation. Both actors were denied recovery
after the fixture revoked the three temporary grants. PG18 stopped.

| SHA-256 | Artifact |
| --- | --- |
| `13CA75D001DE92C6F62992A9C559F2B2A26A655A4221C04D1032D0313964A6BE` | Operations JavaScript |
| `8B391B485375C9B81BB2459723303D85BC6F689192C75E7043E471B398886D5C` | PG18 integration log |

To repeat the read, run `npm run build:customer` with the flag above
in the Web project. Use the isolated two-parcel integration fixture,
the existing private browser directory and the same TEST issuer as
[the queue](#station-queue-http-reads). After Courier confirmation commits
and before the first scan, call
`S003CustomerBrowserRuntime.verifyStationHandback(source, issuer, orders, email, password, site, confirmation, shipment, until)`
from the backend test directory outside a transaction. Supply the original
deadline and a scoped TEST clerk. The helper starts a loopback host with
`shipping.pilot.station-handback-enabled=true`. It creates no grant and
never extends the deadline. The caller owns fixture setup and revocation.

The read is verified on a joined test host. Remaining work includes Web
scan, confirmation and lost-response recovery with server-resolved facts,
multiple pages in PG18, service restart, Android and integrated
acceptance on the agreed target. No browser write or Mobile completion
is claimed here.

### Client regressions

The earlier millisecond comparison accepted a scan one microsecond before
Courier confirmation. f5d3152a now uses the shared UTC nanosecond comparator.
[Web dabe74dd](https://github.com/phamquoainam/logistics-capstone-project/commit/dabe74dd52d9915f250f87ba762ee18324ee06a9)
also rejects a successful queue or detail response missing the no-store
directive. The added tests reproduced both defects before correction.
Ten client cases, 34 related authorization cases, TypeScript and targeted
ESLint passed. Four Edge UI cases across 1280×900 and 390×900 with the flag
on and off used intercepted responses. These covered page navigation over
21 rows, clearing a selection on denial, missing cache policy, recovery,
and hiding the menu when disabled. The build still warns about a main
chunk over 500 kB.

The first report validation found three failures among 196 cases.
[697c339f](https://github.com/phamquoainam/logistics-capstone-project/commit/697c339f8dda71fd11f82a262e6814404f27e17d)
updated the totals and multi-method fixture. The three failed cases passed
on rerun. Required CI must be checked on the published revision.

### Two sessions at the same Station

The Personal run on 18 December 2026 opened the same shipment in Edge
after the first scan committed. A second session for the same clerk
completed the other scan and the receipt through the existing service.
The browser had already checked the exact scanned parcel, the remaining
unscanned parcel and the 1/2 status. After receipt it reopened the stale
row and received 404 with no-store. Both the shipment and the parcel
disappeared. Refresh returned an empty queue and logout returned 204.

For this case the isolated launcher supplied the two test callbacks in
`StationHandbackCommandPostgresCases.verify`. After the first scan it
started the browser helper with the scanned parcel and waited for the
`partial-read` marker in its temporary directory. After the receipt commit
it created `receipt-committed` and waited for the browser result. Both
markers were local to this test. No controller or response was replaced.

The two movements, recovery in separate JVMs, denial after revocation and
shutdown passed. The filtered Edge report matched the one-pass report
above. PG18 log SHA-256
`D9E3547FE51C14885E3F411B3B165F7FEBAE2715120F30A3371C17B4C05B750D`.

### Two clerks at the same Station

On 18 December 2026 the Personal fixture ran at
[7a227978](https://github.com/phamquoainam/logistics-capstone-project/commit/7a227978363c53b8d172752338a2f0e8544ca05a).
After the first clerk's scan committed, the service verified one of two
parcels scanned. In the same callback a different synthetic Ops account
signed in through Edge over HTTPS. With SITE_READ, STATION_HANDBACK_READ
and STATION_HANDBACK_CONFIRM at that Station, the second clerk saw both
parcels and no scans. Both remained with the Courier. The original clerk
finished the receipt through the service. Recovery in a fresh JVM, two
movements and denial after revocation passed. The runner revoked all
three additional grants, both handback grants for the first clerk and
the Courier confirmation grant, then stopped its PG18 instance.

PG18 log SHA-256
`525CD4BB493CFB66065D0238FD1B2A2B008C27FBFB60D711E79D0A5CFF19EFA5`.
Filtered Edge report SHA-256
`517471CB2607D1F3F336EF57644F03B2CEFFD852E748EBE98707AAC8710A96B2`.

### Recover a pending clerk scan

The isolated TEST host uses the same default-off Station handback flag
and Operations browser guard. A POST to
`/api/v1/ops/sites/{siteId}/handbacks/recovery` requires HTTPS, the
current Ops session, the matching origin and CSRF proof. Supply the
original Idempotency-Key and exactly six JSON fields.

| Field | Meaning |
| --- | --- |
| operation | Only SCAN |
| stationVersion | Original positive Station revision |
| confirmation | Courier confirmation from the pending detail |
| shipment | Original shipment ID |
| parcel | Original parcel ID |
| label | Exact label that was scanned |

The lookup takes the V95.5 key lock before the pending request lock.
V95.10 and Orders must still agree on the designation and the authorized
clerk's committed scan. The service checks that the ID and timestamp
match the original SCAN_RECEIPT and retains both observations through
commit. A successful no-store response contains only the scan ID in
`scan`. No recovery request can submit a scan, confirm a receipt or move
custody. If no result can be verified, do not retry the write automatically.
The pending lookup cannot recover a Station receipt after the shipment
leaves the queue.

Eleven isolated controller, guard and configuration tests passed. The
HTTP tests used MockMvc.

The service test used a fresh PG18 Personal cohort, including two parcels
and one second attempt. The pending lookup matched the first scan ID.
Invalid Station versions, confirmation IDs, keys, labels, shipments and
unscanned parcels failed. Disabling the feature before commit prevented
the service from returning a result. After Station receipt, recovery
through the queue was denied. Original receipt recovery still passed in a
fresh JVM. All temporary grants were revoked and the instance stopped.
PG18 log SHA-256
`CAB3360CFB4119E9FA428AC96D5D071F33E022250DC892CAB2E420DE4DBC5B24`.

### HTTPS scan recovery on 18 December 2026

[Source a93b95db](https://github.com/phamquoainam/logistics-capstone-project/commit/a93b95db4a8e59ddbf8ee28b09b5332ec17033fe)
ran against an isolated Personal cohort. After the first scan committed,
the private fixture passed its original key, parcel and label to the test
client in memory. A fresh Ops login through the loopback HTTPS host
obtained session-bound CSRF protection. The client used the fixture
certificate only. Two recovery requests returned 200 with the same scan
ID, no other result fields and no-store. Missing CSRF returned 403.
A different key returned 404 without the scan ID. Logout returned 204.

The original service completed the receipt for both parcels. Fresh JVM
recovery and denial after revocation passed. The runner revoked both
Station grants and the Courier grant, removed the temporary key store
and stopped PostgreSQL. The HTTPS client was WorkforceHttpsRuntime.Client.
This run covers the API. Browser submission, Station receipt lookup from
a closed queue and Android acceptance remain open.
PG18 log SHA-256
`C79357D0C8DCE92AC22D76FD6977CD877D90B213E69426CB974E6FF2035EAFFC`.

### Courier pending filter

[BC077-COURIER-PENDING-1](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7828918764)
applies only to isolated SOURCE/TEST. Use the same V91.1 profile and V93–V95.10,
then [V95.11](../../app/backend/src/test/resources/handback-migration/V95_11__courier_handback_pending.sql)
in the private test location. The two existing Runtime signatures and grants stay
the same. No client route or new Spring bean.

For each revision from [Orders](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7828841848)
call `JdbcCourierHandbackEvidence.pending(actor, stationId, revision)` on the
same READ COMMITTED Courier resource. Keep the issuer live for the whole projection.
The internal mode COURIER_PENDING accepts exactly request and requestVersion.
It returns one JSON boolean. No operation key, parcel, person or receipt leaves this filter.

- True requires the caller's exact committed non-COD designation, the designated
  Station revision, current possession and no confirmation. Use Orders.read and
  verify assignment and holder before presenting the request.
- False requires a prior committed confirmation with its original receipt, audit
  and non-COD evidence. It remains false after Station receipt.
- Invalid or stale input, wrong Station or actor, incomplete evidence, an uncommitted
  confirmation or loss of authority aborts the transaction. Never turn an exception
  into an empty result. Continue using the Orders cursor even if a page filters to zero.

Keep the original-key recovery path for an uncertain command. A pending check
cannot prove the outcome of a particular key. For a joined PG18 test, invoke
`CourierHandbackPostgresCases.verifyPending` before confirmation and
`verifyNotPending` after each committed confirmation and Station receipt.

### Station scan and uncertain response

[Implementation b98c38fa](https://github.com/phamquoainam/logistics-capstone-project/commit/b98c38faa729e3d86d775e3a8ab3bde35d7ff83d).
POST to `/api/v1/ops/sites/{siteId}/handbacks/scans` with the exact fields and
headers defined for [recovery](#recover-a-pending-clerk-scan). Use the current
clerk session, CSRF and a fresh key per physical scan. The service resolves the
designation, committed Courier confirmation, prior scans of this clerk and retries
under locks. A scan never transfers custody. Only a successful private response
and the same scan ID for the same parcel on a fresh detail read advance the UI.

On an uncertain response the screen retains the original command in memory.
It permits an explicit recovery lookup and blocks a second write. A different
parcel's receipt cannot complete the command. After loss of the page or session,
read the pending detail again. No label or operation key goes into browser storage.

For a V94 successor, current code replays the original V73 confirmation only if
this clerk owns it and still has Assignment read and Release access. It does not
submit a release on a miss. Another clerk cannot read a colleague's V73 receipt.
For a different receiving clerk, see [the V95.13 proof](#original-release-proof-for-a-different-receiving-clerk).

On 18 December 2026 an isolated PG18 Personal cohort with two parcels and a
second attempt exercised V95.11. The Courier pending filter returned true before
confirmation, false after commit and false after Station receipt. Wrong Station,
missing request, wrong revision, provisional confirmation and lost flag failed.
Fresh login after revocation was denied. Assignment, Release and Handback switches
were withdrawn separately before commit with no retained scan or custody change.

The first HTTPS run used an unpooled fixture and exceeded 15 seconds. A diagnostic
run returned 503 after 15.503 s. Sampling showed repeated browser verification
opening JDBC connections. Using Hikari in the isolated host with unchanged CSRF
and a 15 s client deadline, POST returned 200 in 794 ms. Two lookups returned the
same ID, missing CSRF returned 403 and a different key returned 404. The service
confirmed both parcels and checked the receipt on restart. Logout, temporary grant
revocation and PG18 shutdown passed. Private log SHA-256
`067E97D7580C2AC66C4FF62EA2567415AF9ADC906D627E9E223F8528415AD128`.
This timing describes one isolated run.

Web typecheck, targeted lint, five client checks and two intercepted Edge cases
at 390 and 1280 px passed. The API and guard checks passed 11/11. The UI cases
are separate from the HTTPS service test. Full Web/Android acceptance, a joined
Orders cursor and confirmation race, final Web receipt and recovery remain open.

### Receipt for a complete pending Station handback

[Source c2abf1f7](https://github.com/phamquoainam/logistics-capstone-project/commit/c2abf1f7688cb7713fa620b57800d5760aaee0b5)
adds the internal confirmPending command for isolated TEST. Use the existing
Station admission in the same transaction. Bind the clerk, Station and
version, Courier confirmation, shipment and original key. Supply explicit
consent and the complete scan ID set in any order. Resolve the designation,
V94 predecessor and exact current clerk scans from the locked sources. A
missing, repeated or foreign scan cannot move custody.

The original key is locked before the pending request. Success removes the
row from the queue. Identity rechecks the session and the command journal
rechecks the recorded receipt and its scope at commit. Calling the expired
request callback there failed with SESSION_INVALID in the first implementation.
Ordinary detail and scan reads still retain their original pending projection.

On 18 December 2026, the isolated Personal two-parcel PG18 V95.11 cohort
passed with a V94 reattempt and the same releasing and receiving clerk.
Edge signed into Operations over HTTPS, opened the pending detail, entered
the first parcel label, verified no-store, reread that exact saved scan at
1/2 and logged out. The TEST runner used the original browser key for
replay and lookup, then scanned the second parcel through the Station service.
StationHandbackCommandPostgresCases checked missing consent, another shipment,
incomplete, duplicate and foreign scans, plus withdrawal before commit.
The failed attempts left both parcels with the Courier. A complete reversed
set produced one movement for both parcels, removed the pending entry and
returned the original receipt after a fresh JVM. Two Station grants and one
Courier grant were revoked. New sessions were denied and the cluster stopped.

- Filter, configuration, HTTP and domain JUnit cases passed 60/60.
- Redacted runner log SHA-256 `762C11E592AACA62E2D741C76474B03CD06AA592CD9AE3C9B376AF761F0D35C7`.
- The browser tested the first scan only. Final HTTP confirmation, lost response
  recovery after removal from the queue, cross-clerk retry evidence, Android
  and shared target acceptance are still open. This adds no route or grant.

### Confirm and recover after queue removal

[Station Web implementation](https://github.com/phamquoainam/logistics-capstone-project/commit/ff69c2b511c7a67d3953d30b6a964deeabf3e5c3)
uses [V95.12](../../app/backend/src/test/resources/handback-migration/V95_12__station_handback_receipt_locator.sql)
in isolated TEST only. Apply it after V95.11 in the joint fixture. Keep the
same default-off Web and server flags. The guarded Orders provider must also
implement StationHistory. An incomplete host cannot accept a final confirmation.

After scanning every designated parcel, the clerk checks the physical load and
explicitly confirms receipt. POST to the Station handbacks endpoint with suffix
`/confirm`, the current OPS session, Origin, CSRF and the original Idempotency-Key.
Supply exactly `operation: CONFIRM`, stationVersion, confirmation, shipment,
scanIds and `confirmed: true`. On an uncertain outcome keep that command in
memory and use only `/recovery` with the same body and key. A missing or
malformed receipt proves neither custody nor permission to resubmit. Never
cache the submitted labels or keys in browser storage. If the page or session
is lost, the in-memory key is lost too. Do not infer receipt from an empty queue.

Navigating to Inventory and back in the same tab keeps one unresolved scan
or confirmation in memory. Wait for any outstanding request, refresh the
Station directory and check the operator, Station ID and code. Offer only
the original receipt lookup. Never redisplay the previous parcel list or
repeat the write. A recovered scan must match the fresh detail before
another scan or confirmation. On logout or a change of operator or Station
identity discard the lookup. Reloading the document still loses the key.

The database locks the clerk, site and original operation key. STATION_LOCATOR
uses the existing historical receipt verification with the exact scan set
before returning the internal request revision to Dispatch. The normal Orders
history lookup and commit checks still apply. The browser receives only receipt
ID and count. No new Runtime signature, table grants or cross-clerk disclosure.

On 18 December 2026 the isolated Personal two-parcel PG18 cohort included a V94
reattempt. Edge over HTTPS recorded and reread the first label. The Station
service recorded the second. The same clerk signed back in and used the Web
confirmation with both scans. The response contained only receipt and count.
The queue was empty. Both parcels shared one Station movement. The original key
and reversed scans recovered the same receipt using V95.12. A fresh JVM also
verified the receipt and movement. Wrong version, confirmation, shipment, key,
partial and duplicate sets failed. Two Station grants and one Courier grant were
revoked. Fresh access failed and the owned cluster stopped.

- PG18 log SHA-256 `333CC12633401BBA775706F2C1666089C4AD66D7CA53DF13A81240CA184A2099`.
- 81 Java tests passed including architecture, Station Sorting and Handback.
  The CI inventory checks passed 2/2 and the Web client suite passed 5/5.
- Separate intercepted Edge tests at 390 and 1280 px verified lost response,
  wrong count and read-only recovery with the original key. The real database
  run exercised the successful Web response and the internal recovery path.
- Business, Mobile on the integrated target and the
  later Return decision remain separate acceptance items.

### Original release proof for a different receiving clerk

[Source f91dd02a](https://github.com/phamquoainam/logistics-capstone-project/commit/f91dd02a65d2e0c0b950a6cd9c4d8bae27fc9ed7)
uses [V95.13](../../app/backend/src/test/resources/handback-migration/V95_13__station_handback_original_proof.sql)
after V95.12 in the isolated TEST fixture. Keep Station Handback off by
default. A second attempt can reach a different receiving clerk. That clerk
needs only SITE_READ, STATION_HANDBACK_READ and STATION_HANDBACK_CONFIRM at
the original Station. Use the existing scan and confirm requests.

For each V94 retry, the Station adapter checks the locked Orders evidence for
the entire set before checking the original movement. The private
STATION_ORIGINAL_PROOF mode of station_handback_read admits a pending
non-COD request confirmed by its Courier. It matches both attempts, the
approval, the assignments and the V73 load and receipt against the movement.
It returns a boolean. A missing or mismatched proof stops the command.
A closed request cannot be queried through this mode. The release operator,
original operation key and release receipt never enter the Web response.
V95.12 recovery stays bound to the receiving clerk. No new Runtime signature,
table access, HTTP endpoint or authority to release parcels is required.

On 18 December 2026 an isolated PostgreSQL 18 Personal run used two parcels,
one V94 retry and a second clerk with only the three scopes above. The test
rejected changed parcel, movement, approval and second attempt IDs and an
extra operation key. Edge over HTTPS scanned one label, the Station service
recorded the other, and the clerk confirmed both in Edge. One movement
covered both parcels. The queue emptied, the proof became unavailable,
and the original receiving key recovered the same receipt. A fresh JVM
verified the movement. The three receiving scopes and temporary Courier
authority were revoked. Fresh access failed and the owned cluster stopped.

- PG18 log SHA-256 `8BC0C0BBBA83DA5CBFC08AA92B85F301C69A06B91A1A35C2847197514290C5F2`.
- 81 Java tests passed including the architecture and Web guards.
- A separate Business run on the same source passed with two parcels,
  a V94 retry and different releasing and receiving clerks. It covered
  the same five altered inputs, Edge scan and confirmation, queue removal,
  recovery, a fresh JVM, withdrawal of access and cluster shutdown.
  PG18 log SHA-256 `D398395F34A33D41CA0B9E82F51CDFD1CA3915A1AFB9E1A18F7BE97FFF1F4B01`.
- Both runs used the Courier service. Android on the same cohort and
  the later Return decision still need separate evidence.

## T14 approval receipt after Station handback (isolated TEST)

V95.20 adds only the boolean mode `T14_RECEIPT_DUTY` to the existing
`dispatch.station_handback_read`. Apply it after Orders V95.19 in an
isolated TEST fixture. Keep `T14_CURRENT` restricted to an open request
and `T14_PLAN` restricted to the independently assigned planner.

In `ReturnApprovals.Receipts.receipt`, bind the original v1 command and
its UUID key. At every `ReceiptAccess.requireReceiptDuty` call, including
before commit, verify the admitted OPS actor and original connection holder.
Use the same data source at READ COMMITTED with the actor, session and
auth version from Identity. Pass TEST, a null Station and exactly
`{"actionId":"<request UUID>","revision":1}` to the duty mode. Require
true before returning that actor's duty. No client supplies the actor.
Orders alone matches the original actor, key, request digest, committed
APPROVED v2 and receipt. An empty result remains unresolved. Do not repeat
the approval, infer eligibility or authorize a trip from this boolean.

The isolated Business regression used a new organization, one facility and
two parcels. The temporary organization-wide facility grants ended before
Booking. The V38 coverage check applied only from that Booking onward.
The Customer entered REQUESTED v1 through the session guard in a servlet
test. Edge over HTTPS recovered two scans on the same Station handback.
PostgreSQL verified the two held parcels and the common receipt. The
decision denied an unavailable eligibility source, then committed APPROVED
v2 using the current Business source. The closed v1 was no longer selectable.
Recovery returned the same receipt for the original key and nothing for a
different key. Revoked duty was denied.

The first planner session failed before entering SQL after two scope changes.
The fixture revoked its temporary scopes and stopped. Log SHA-256
`27A3CAD1B9940F2EFD9942A3780A5245672973491C04F0D6A963925994F2F420`.

A separate run with a fresh planner login confirmed the old session was
invalid. The fixture then attempted to re-enter the request context after
the admission callback. The transaction failed at commit. Permissions were
revoked and the cluster stopped. Log SHA-256
`C11A3EF9D250DF48A61209B3C58747FCFFD73ED12AF6B7896FE934AE7FA33C53`.

On the final fresh fixture the planner checked the OPS context inside
the admission callback. Identity kept its own commit guard. The test
rechecked the same connection holder and the SQL proof at commit with the
captured actor, session and security version. The independent planner passed
for exactly two accepted parcels. Missing duty, an incomplete set and
revoked duty were denied. A fresh JVM read the original Station receipt.
New sessions lost access after withdrawal. Both clerks, the Courier and
Business fixture lost their temporary scopes and the PG18 cluster stopped.
Log SHA-256 `46850F1B54414C149B4E726BD564074A54D91BACA4D39CE4863220B18BB7B05B`.

This verifies preflight only. Both parcels stayed at the Station. No reverse
trip, sender handover, refund, Android acceptance or shared activation
was performed. The isolated driver used Customer `661607db`, approval
`996b4a37`, receipt `822a82d8` and V94 blob `65ccf859` with V94.1
from `c74443b8`.

### Drop-off origin at planning

V95.18 checks the holding Station and holds the Network lock. For a
Drop-off return, Dispatch also checks the original Shipment's MATCHED
Intake, site ID, code and frozen site revision against the current active
Station at planning and immediately before commit. An inactive or expired
replacement cannot revive an older revision. Keep the separate route and
blocking-condition checks. A Pickup request is not a Station identifier.

The scoped H2 regression failed against 7565e378 when no Intake existed.
The revised query passed all three ReturnPlanningTests, including rollback
when the Station closes before commit. The H2 test substitutes the clock,
Orders view and V95.18 gate. It cannot prove live PostgreSQL authorization
or that a usable reverse link exists. The earlier PG18 receipt run predates
this query. Verify the combined path on a fresh authorized TEST fixture
before reporting end-to-end planning.

### Booked service and receiving at the original Station

The TEST planning check requires both SITE_READ and LINEHAUL_RECEIVING
at the original Drop-off Station revision. It repeats the check before
commit under the existing Network lock. The ability to accept the original
Booking alone cannot establish that the Station can receive a return.

[Orders c72e13c0](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7881734263)
checks the handback before disclosing the booked service. Dispatch checks
the receipts and the original Intake on each call. The caller must bind
the service in the Orders callback before invoking the supplied work.
Dispatch verifies the same route through the live view and calls Network
there and again before commit. A result that bypasses that callback fails.

The isolated Java/H2 check used the Orders projection and tariff resolver,
JDBC tariff lookup and Dispatch planning query with synthetic inputs.
It did not exercise the live Booking query, prove a published reverse
route or authorize a trip. The closed C fixture lacks receiving at the
original Station revision. Keep its two parcels in Station custody.

### Reverse route preflight on PostgreSQL 18

The original fixture above remains closed. [C1418](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7884708488)
used a new two-parcel Business Drop-off with receiving enabled at the
original Station at Booking. Admin published SIM-DROP-A2 → SIM-DROP-A1.
The driver reused the explicit inventory column list from `e83cf52b`
(blob `cfd70113`) after V89 changed the shape of the earlier query.

Edge confirmed both parcels at the holding Station. Recovery used the
original key. Orders committed APPROVED v2 and the independent planner
checked both parcels against the published route and current inventory
at admission and before commit. Missing or revoked duty and an incomplete
set failed. The fixture revoked all temporary scopes and stopped.
Log SHA-256 `A2112E1852768E48A2D37F2AD24AA0EAFDEC5FC8E3C474F59C81619E4459A7BB`.

[Recipient storage](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7884876065)
was tested separately on an empty PG18 database with V95.20 and V95.22
from `6898bd97` without V95.21. Runtime had SELECT only. Missing authority,
rollback and lock contention were verified. No mandate was issued.
Log SHA-256 `908CED8443A801A6BD5627C27C8F102F81594AD5A2EF3292321ADE3E96C07C33`.

Both C1418 parcels remained at the holding Station. The Courier used HTTPS.
Android acceptance, the actual return trip, receipt at origin and handover
to an authorized recipient remain open.

### Return planning and command receipts in isolated TEST

After the joined V95.20 baseline, include Nam's
[V95.23](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7890099528)
from `classpath:return-planning-migration` once. Its blob is
`14c1e4a9d641fc4fabe65a92e06a7353777be27b`. Include
`classpath:return-binding-migration` for V95.24 only in the isolated
C fixture. Neither location is part of the default application migrations.

The [planning limit](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7890002366)
is two SORT_CONFIRM receipts, then MANIFEST_CREATE, MANIFEST_SEAL and
TRIP_CREATE up to ASSIGNED. Use the same independent planner at the holding
Station. Keep each original command and key. The internal SQL adapter must pass
the exact V95.18 selection as `returnPlan` in sort and manifest facts, or at
the top level of the trip input. Pass it alongside the key in COMMAND and
REPLAY. Recovery requires current authority. An omitted or different selection
cannot recover a bound receipt. No HTTP request or response carries the field.

Resolve both availability and validity with `OperationsCoverageReads.resolve`
on the transaction connection before the operation and at commit, including
reads of previous receipts. Use the original service and dataset with the
areas reversed. The Dispatch check loads the actual V68 link and calls
V95.23. The [private coverage predicate](https://github.com/phamquoainam/logistics-capstone-project/pull/201#issuecomment-7890296372)
compares the unique current publication, its stored link fact and live
revision. Only the Dispatch owner may invoke it outside its own owner.
The migration revokes the reader's temporary schema creation privilege.
The existing six Runtime functions retain their signatures and ACLs.

On a fresh, empty fixture call `ReturnBindingPostgresCases.verifyEmpty`
with separate owner and Runtime transactions and roll both back. PG18
verified the upgrade, unchanged function OIDs and ACLs, validation and a
zero-change second migration. An otherwise valid window without publication
failed, as did changed receipt selections and ten invalid-session calls.
No operational receipts were created. Log SHA-256
`80A3C2F0ADA428B146FEA4062F3189305185822F19AEE49639FD1C29E8F1C972`.

The positive command chain, concurrent changes, recovery on a committed
return and Mobile acceptance still require a new authorized fixture. No
trip, handover, change of custody or final return is evidenced by this check.

### Return receipt route comparison (V95.25, isolated TEST)

Apply V95.25 after V95.24 without changing the earlier checksum. The
deferred check and original-key lookup must compare the manifest route
with the route saved on the receipt. An unqualified PL/pgSQL variable in
V95.24 caused SQLSTATE 42702 on the first manifest commit. The failed
transaction must not be counted as a manifest or a trip.

On PG18, `ReturnBindingPostgresCases.verifyEmpty` now exercises both
`MANIFEST_CREATE` and `MANIFEST_SEAL` through the receipt function. With
no allocation and incomplete evidence both reach `RETURN_PLAN_REQUIRED`
(42501). The upgrade preserved the function identity, owner, execution
privileges and settings. Validation and a second migration applied no
further changes. No operational receipts were created. Log SHA-256
`82125A211027E75B65B17C8C3CBE4A7777DCCFD83DB192AC81C5342BF02F281F`.

[C1467](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7900403822)
subsequently used a fresh Business TEST booking. Both sorts, manifest creation
and seal, and trip assignment recovered the same five committed results in
separate transactions. Both parcels remained at the holding Station. The
cohort is closed. No onward transfer was exercised.

### Return handover checks (V95.26, isolated TEST only, blocked)

The optional `return-handover-migration` location is separate from planning
and default migrations. Do not add it to an operating target. The original
V82 admission resolves the trip for commands, recovery, replay and deferred
validation. A committed T14 trip selects the check from its private receipt.
The client cannot supply the planner or the return decision. Use the original
route without rerouting, the approved pair and its sealed manifest, and the
original driver. Before transfer both parcels must match their Station
handback movements. After dual confirmation each must match its immediate
outbound movement and the assigned driver. V82 remains responsible for
both confirmations and scans. The [Android contract](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7900508938)
keeps separate keys for each side and operation.

**No positive T14 command is enabled.** V95.23 covers planning. The
[post-assignment authority question](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7900448613)
now has an [Orders callback](https://github.com/phamquoainam/logistics-capstone-project/pull/220#issuecomment-7901080027) for disputes and requester authority through commit.
Even a matching pair ends in `RETURN_HANDOVER_SOURCE_UNAVAILABLE` until
the command and direct SQL path both enforce it. Do not substitute the original approval for a
live check or treat this as evidence of transport.

In an empty isolated PG18 database, apply V95.23 through V95.26 and call
`ReturnBindingPostgresCases.verifyHandoverEmpty` with owner and Runtime
transactions, then roll back both. The upgrade preserved the V82 function
identity and ACL. Validation and repeat migration passed. Missing trip,
absent custody proof and direct Runtime calls were denied. Zero receipts.
Log SHA-256 `F05CE69BA2F2487208119E8369C7901C7E60910A5524820EA96E8540E22574B0`.
No Android, populated handover, race or transport acceptance is implied.

## B273 · expired successor in isolated TEST

Use Orders `expired-successor-migration` from [#201 cb73aa86](https://github.com/phamquoainam/logistics-capstone-project/commit/cb73aa8654d2f48b609584b8e28f5948a7894b31)
after the V95.25 baseline. Then include `expired-successor-dispatch-migration`
for V95.27. Keep the C-only `return-handover-migration` out of this database.
Both scenarios have an isolated V95.26. Never replace a previously applied script.

For a single failed parcel with an expired approval, Orders validates the
24-hour cutoff, the original failure (history 2), approval (history 3), and
absence of a second delivery or POD. Station reads the failure by its original
release and validates the current V94 successor at the same site with the
same Courier, movement and custody version. A valid second failure still
requires its own evidence. The normal reattempt goes directly to delivery.

The existing `COURIER_RECEIPT` mode compares exactly these `originalRelease`
keys for expiry, with the original operation key and `stored=true`:
`parcel`, `original`, `version`, `releaseKey`, `firstAttempt`, `approval`,
`revision`, `firstReason`, `firstAt`, `assignedAt`, `successor`, `successorVersion`.
The last field is 1. Omit `secondReason` and `secondAt`. Likewise the internal
`STATION_ORIGINAL_PROOF` omits `secondAttempt` for this branch only.

In an empty isolated PG18 database call
`ReturnBindingPostgresCases.verifyExpiredSuccessorEmpty(owner, runtime)`
with two transactions and roll both back. Upgrade, validation, repeat migration,
function identity, permissions and denials passed (log `43D51634A69F`).
This does not establish real 24-hour expiry, populated recovery or Android
acceptance. Those require the joined Orders and Courier producers and a
committed eligible parcel.

The joined B281 check used Orders `cb73aa86` and Courier `bcef8503` with
the Station sources here (105/105 JUnit, log SHA256 `D192F9238B40`).
Take `DeliveryReattemptLink`, `HandbackStations`, `JdbcHandbackStations`
and `CourierHandbackRequests` from the same Courier revision as the
confirmation and recovery code. Use its single `JdbcCourierHandbackEvidence`
(blob `0eb70504`) for both sides. Mixing the earlier Station interfaces
with the new Courier code fails compilation.
