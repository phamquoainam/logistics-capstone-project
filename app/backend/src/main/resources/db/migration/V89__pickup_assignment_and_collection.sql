-- DSP-02 / CUR-05. LOCAL/TEST source only. No slot, grant, account or evidence seed.
-- A BOOK row is a positive observation of the original load, never an assignment.
CREATE TABLE dispatch.pickup_assignment (
    entry_id uuid PRIMARY KEY CHECK (entry_id <> '00000000-0000-0000-0000-000000000000'),
    kind text NOT NULL CHECK (kind IN ('BOOK','ASSIGN')),
    request_id uuid NOT NULL, request_revision bigint NOT NULL,
    shipment_id uuid NOT NULL, station_id uuid NOT NULL, station_version bigint NOT NULL,
    assignment_id uuid, assignment_version bigint,
    dispatcher_id uuid REFERENCES identity.user_account(id),
    courier_id uuid REFERENCES identity.user_account(id),
    operation_key uuid, fingerprint bytea,
    recorded_at timestamptz NOT NULL,
    UNIQUE (request_id,kind),
    UNIQUE (dispatcher_id,operation_key),
    UNIQUE (entry_id,shipment_id),
    UNIQUE (assignment_id,assignment_version),
    UNIQUE (assignment_id,assignment_version,shipment_id,courier_id),
    FOREIGN KEY (request_id,request_revision,shipment_id,station_id,station_version)
        REFERENCES orders.pickup_request_revision(request_id,revision,shipment_id,station_id,station_version),
    CHECK (CASE WHEN kind='BOOK' THEN
        request_revision=1 AND assignment_id IS NULL AND assignment_version IS NULL AND dispatcher_id IS NULL
        AND courier_id IS NULL AND operation_key IS NULL AND fingerprint IS NULL
      ELSE assignment_id IS NOT NULL AND assignment_id=entry_id
        AND assignment_version IS NOT DISTINCT FROM 1 AND dispatcher_id IS NOT NULL AND courier_id IS NOT NULL
        AND operation_key IS NOT NULL AND operation_key <> '00000000-0000-0000-0000-000000000000'
        AND fingerprint IS NOT NULL AND octet_length(fingerprint)=32 END)
);
CREATE INDEX pickup_assignment_by_station ON dispatch.pickup_assignment(station_id,recorded_at,entry_id);
CREATE INDEX pickup_assignment_by_courier ON dispatch.pickup_assignment(courier_id,recorded_at,entry_id);

CREATE TABLE dispatch.pickup_assignment_item (
    entry_id uuid NOT NULL, parcel_id uuid NOT NULL, shipment_id uuid NOT NULL,
    PRIMARY KEY (entry_id,parcel_id),
    UNIQUE (entry_id,parcel_id,shipment_id),
    FOREIGN KEY (entry_id,shipment_id) REFERENCES dispatch.pickup_assignment(entry_id,shipment_id),
    FOREIGN KEY (parcel_id,shipment_id) REFERENCES orders.pilot_parcel(id,shipment_id)
);

-- One immutable operation per row. All scans and the outcome refer to the same attempt.
CREATE TABLE dispatch.pickup_attempt (
    action_id uuid PRIMARY KEY CHECK (action_id <> '00000000-0000-0000-0000-000000000000'),
    assignment_id uuid NOT NULL, assignment_version bigint NOT NULL,
    attempt_id uuid NOT NULL CHECK (attempt_id <> '00000000-0000-0000-0000-000000000000'),
    first_action boolean NOT NULL,
    attempt_version bigint NOT NULL CHECK (attempt_version > 0),
    shipment_id uuid NOT NULL, courier_id uuid NOT NULL,
    operation_key uuid NOT NULL CHECK (operation_key <> '00000000-0000-0000-0000-000000000000'),
    fingerprint bytea NOT NULL CHECK (octet_length(fingerprint)=32),
    kind text NOT NULL CHECK (kind IN ('SCAN','COLLECT','FAIL')),
    received boolean NOT NULL, reason text,
    recorded_at timestamptz NOT NULL,
    UNIQUE (courier_id,operation_key),
    UNIQUE (action_id,assignment_id,assignment_version,shipment_id),
    FOREIGN KEY (assignment_id,assignment_version,shipment_id,courier_id)
        REFERENCES dispatch.pickup_assignment(assignment_id,assignment_version,shipment_id,courier_id),
    CHECK (received=(kind='COLLECT')),
    CHECK (CASE WHEN kind='FAIL' THEN reason IS NOT NULL AND reason IN
        ('SENDER_ABSENT','GOODS_NOT_READY','HANDOVER_REFUSED','INACCESSIBLE') ELSE reason IS NULL END)
);
CREATE UNIQUE INDEX pickup_attempt_identity ON dispatch.pickup_attempt(attempt_id) WHERE first_action;
CREATE UNIQUE INDEX pickup_single_attempt ON dispatch.pickup_attempt(assignment_id,assignment_version) WHERE first_action;
CREATE INDEX pickup_attempt_history ON dispatch.pickup_attempt(assignment_id,assignment_version,recorded_at,action_id);
CREATE UNIQUE INDEX pickup_one_outcome ON dispatch.pickup_attempt(assignment_id,assignment_version)
    WHERE kind IN ('COLLECT','FAIL');

CREATE TABLE dispatch.pickup_attempt_item (
    action_id uuid NOT NULL, assignment_id uuid NOT NULL, assignment_version bigint NOT NULL,
    shipment_id uuid NOT NULL, parcel_id uuid NOT NULL, scan_id uuid NOT NULL, proof_id uuid,
    label_sha256 text NOT NULL CHECK (label_sha256 ~ '^[0-9a-f]{64}$'),
    PRIMARY KEY (action_id,parcel_id),
    UNIQUE (proof_id,parcel_id),
    UNIQUE (proof_id,parcel_id,shipment_id,assignment_id,assignment_version),
    UNIQUE (proof_id,parcel_id,shipment_id,scan_id),
    FOREIGN KEY (action_id,assignment_id,assignment_version,shipment_id)
        REFERENCES dispatch.pickup_attempt(action_id,assignment_id,assignment_version,shipment_id),
    FOREIGN KEY (assignment_id,parcel_id,shipment_id)
        REFERENCES dispatch.pickup_assignment_item(entry_id,parcel_id,shipment_id),
    FOREIGN KEY (scan_id,parcel_id) REFERENCES dispatch.pickup_attempt_item(action_id,parcel_id),
    CHECK ((proof_id IS NULL AND scan_id=action_id)
        OR (proof_id IS NOT NULL AND proof_id=action_id AND scan_id<>action_id))
);
CREATE UNIQUE INDEX pickup_one_scan_per_parcel ON dispatch.pickup_attempt_item(assignment_id,parcel_id)
    WHERE proof_id IS NULL;
CREATE UNIQUE INDEX pickup_scan_single_item ON dispatch.pickup_attempt_item(scan_id) WHERE proof_id IS NULL;

-- Keep both legacy composite Intake FKs. A partial source never qualifies for either path.
ALTER TABLE dispatch.pilot_custody
    ALTER COLUMN acceptance_id DROP NOT NULL,
    ALTER COLUMN scan_id DROP NOT NULL,
    ADD COLUMN pickup_proof_id uuid,
    ADD COLUMN pickup_scan_id uuid,
    ADD CONSTRAINT custody_exact_initial_source CHECK (
        (acceptance_id IS NOT NULL AND scan_id IS NOT NULL AND pickup_proof_id IS NULL AND pickup_scan_id IS NULL)
        OR (acceptance_id IS NULL AND scan_id IS NULL AND pickup_proof_id IS NOT NULL AND pickup_scan_id IS NOT NULL)),
    ADD CONSTRAINT custody_pickup_evidence FOREIGN KEY (pickup_proof_id,parcel_id,shipment_id,pickup_scan_id)
        REFERENCES dispatch.pickup_attempt_item(proof_id,parcel_id,shipment_id,scan_id),
    DROP CONSTRAINT custody_current_holder_shape,
    ADD CONSTRAINT custody_current_holder_shape CHECK (
        ((current_holder_kind='SITE' AND current_site_code IS NOT NULL AND current_courier_id IS NULL)
         OR (current_holder_kind='COURIER' AND current_site_code IS NULL AND current_courier_id IS NOT NULL))
        AND custody_version BETWEEN 1 AND 9007199254740991
        AND ((custody_version=1 AND current_movement_id IS NULL AND
             ((acceptance_id IS NOT NULL AND current_holder_kind='SITE' AND current_site_code=station_code)
              OR (pickup_proof_id IS NOT NULL AND current_holder_kind='COURIER' AND current_courier_id=actor_id)))
             OR (custody_version>1 AND current_movement_id IS NOT NULL)));

CREATE FUNCTION dispatch.guard_pickup_write() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE
    req orders.pickup_request_revision;
    slot merchant.pickup_slot_revision;
    selected dispatch.pickup_assignment;
    observed timestamptz;
    target uuid;
BEGIN
    IF TG_OP <> 'INSERT' OR current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION 'PICKUP_APPEND_ONLY' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='pickup_assignment_item' THEN
        IF NOT EXISTS (SELECT FROM dispatch.pickup_assignment
              WHERE entry_id=NEW.entry_id AND xmin=pg_current_xact_id()::xid) THEN
            RAISE EXCEPTION 'PICKUP_ASSIGNMENT_ITEM_CLOSED' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    ELSIF TG_TABLE_NAME='pickup_attempt_item' THEN
        -- PilotLabelRenderer v1. Only retain the digest and bind it to this exact parcel.
        IF NEW.label_sha256 IS DISTINCT FROM encode(sha256(convert_to(
             'AP-P-' || replace(NEW.parcel_id::text,'-',''),'UTF8')),'hex') THEN
            RAISE EXCEPTION 'PICKUP_LABEL_MISMATCH' USING ERRCODE='23514';
        END IF;
        IF NOT EXISTS (SELECT FROM dispatch.pickup_attempt a WHERE a.action_id=NEW.action_id
            AND a.xmin=pg_current_xact_id()::xid AND
            ((a.kind='SCAN' AND NEW.proof_id IS NULL) OR
             (a.kind='COLLECT' AND NEW.proof_id=a.action_id AND EXISTS (
                SELECT FROM dispatch.pickup_attempt_item i JOIN dispatch.pickup_attempt s ON s.action_id=i.action_id
                WHERE i.action_id=NEW.scan_id AND i.parcel_id=NEW.parcel_id AND i.proof_id IS NULL
                AND i.label_sha256=NEW.label_sha256 AND s.kind='SCAN' AND s.recorded_at<=a.recorded_at
                AND (s.assignment_id,s.assignment_version,s.attempt_id,s.attempt_version)
                    =(a.assignment_id,a.assignment_version,a.attempt_id,a.attempt_version))))) THEN
            RAISE EXCEPTION 'PICKUP_SCAN_BINDING_REQUIRED' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    ELSIF TG_TABLE_NAME='pickup_assignment' THEN
        target := NEW.request_id;
    ELSE
        SELECT * INTO selected FROM dispatch.pickup_assignment WHERE kind='ASSIGN'
            AND assignment_id=NEW.assignment_id AND assignment_version=NEW.assignment_version;
        target := selected.request_id;
    END IF;
    IF target IS NULL THEN RAISE EXCEPTION 'PICKUP_REQUEST_REQUIRED' USING ERRCODE='23514'; END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('orders.pickup_request_revision/v1:' || target::text,0));
    SELECT * INTO req FROM orders.pickup_request_revision WHERE request_id=target ORDER BY revision DESC LIMIT 1;
    SELECT * INTO slot FROM merchant.pickup_slot_revision WHERE slot_id=req.slot_id ORDER BY revision DESC LIMIT 1;
    observed := clock_timestamp();
    IF req.request_id IS NULL OR req.operation='CANCEL' OR slot.slot_id IS NULL
        OR slot.revision<>req.slot_version OR observed<req.recorded_at OR observed>=slot.ends_at
        OR (slot.station_id,slot.station_version)<>(req.station_id,req.station_version)
        OR EXISTS (SELECT FROM dispatch.pilot_custody WHERE shipment_id=req.shipment_id) THEN
        RAISE EXCEPTION 'PICKUP_REQUEST_UNAVAILABLE' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='pickup_assignment' THEN
        IF NEW.request_revision IS DISTINCT FROM req.revision THEN
            RAISE EXCEPTION 'PICKUP_STALE_REVISION' USING ERRCODE='23514';
        END IF;
        IF NEW.kind='BOOK' THEN
            IF NOT EXISTS (SELECT FROM orders.pickup_request_revision
                WHERE request_id=target AND revision=1 AND xmin=pg_current_xact_id()::xid) THEN
                RAISE EXCEPTION 'ORIGINAL_PICKUP_BOOKING_REQUIRED' USING ERRCODE='23514';
            END IF;
        ELSIF NOT EXISTS (SELECT FROM dispatch.pickup_assignment WHERE request_id=target AND kind='BOOK'
                AND xmin<>pg_current_xact_id()::xid) THEN
            RAISE EXCEPTION 'PICKUP_BASELINE_REQUIRED' USING ERRCODE='23514';
        END IF;
    ELSE
        NEW.first_action := NOT EXISTS (SELECT FROM dispatch.pickup_attempt a WHERE a.assignment_id=selected.assignment_id);
        IF selected.request_revision<>req.revision OR observed<slot.starts_at OR observed<selected.recorded_at
            OR EXISTS (SELECT FROM dispatch.pickup_attempt a WHERE a.assignment_id=selected.assignment_id
              AND (a.kind<>'SCAN' OR a.recorded_at>observed OR
                  (a.attempt_id,a.attempt_version) IS DISTINCT FROM (NEW.attempt_id,NEW.attempt_version))) THEN
            RAISE EXCEPTION 'PICKUP_ATTEMPT_UNAVAILABLE' USING ERRCODE='23514';
        END IF;
    END IF;
    NEW.recorded_at := observed;
    RETURN NEW;
END $$;

-- At commit, a header alone, partial load or a successful attempt without all holders is invalid.
CREATE FUNCTION dispatch.require_pickup_load() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE
    expected bigint;
    items bigint;
    source_entry uuid;
BEGIN
    IF TG_TABLE_NAME='pickup_assignment' THEN source_entry := NEW.entry_id;
    ELSE source_entry := NEW.assignment_id; END IF;
    IF NOT EXISTS (SELECT FROM dispatch.pickup_assignment d
        JOIN orders.pickup_request_revision r ON r.request_id=d.request_id AND r.revision=d.request_revision
        JOIN merchant.pickup_slot_revision s ON s.slot_id=r.slot_id AND s.revision=r.slot_version
        WHERE d.entry_id=source_entry AND r.operation<>'CANCEL' AND clock_timestamp()<s.ends_at
          AND NOT EXISTS (SELECT FROM orders.pickup_request_revision later
              WHERE later.request_id=r.request_id AND later.revision>r.revision)
          AND NOT EXISTS (SELECT FROM merchant.pickup_slot_revision later
              WHERE later.slot_id=s.slot_id AND later.revision>s.revision)) THEN
        RAISE EXCEPTION 'PICKUP_SELECTION_EXPIRED' USING ERRCODE='23514';
    END IF;
    SELECT count(*) INTO expected FROM orders.pilot_parcel WHERE shipment_id=NEW.shipment_id;
    IF TG_TABLE_NAME='pickup_assignment' THEN
        SELECT count(*) INTO items FROM dispatch.pickup_assignment_item WHERE entry_id=NEW.entry_id;
    ELSE
        SELECT count(*) INTO items FROM dispatch.pickup_attempt_item WHERE action_id=NEW.action_id;
        IF NEW.kind='SCAN' THEN expected := 1;
        ELSIF NEW.kind='FAIL' THEN
            IF items<>0 THEN RAISE EXCEPTION 'PICKUP_FAILURE_HAS_NO_PROOF' USING ERRCODE='23514'; END IF;
            RETURN NULL;
        ELSIF (SELECT count(*) FROM dispatch.pilot_custody
            WHERE pickup_proof_id=NEW.action_id AND shipment_id=NEW.shipment_id AND custody_version=1
             AND current_holder_kind='COURIER' AND current_courier_id=NEW.courier_id) <> expected THEN
            RAISE EXCEPTION 'PICKUP_HOLDERS_REQUIRED' USING ERRCODE='23514';
        END IF;
    END IF;
    IF expected=0 OR expected<>items THEN
        RAISE EXCEPTION 'PICKUP_EXACT_LOAD_REQUIRED' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_pickup_write(),dispatch.require_pickup_load() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER pickup_assignment_write BEFORE INSERT OR UPDATE OR DELETE ON dispatch.pickup_assignment
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_pickup_write();
CREATE TRIGGER pickup_assignment_item_write BEFORE INSERT OR UPDATE OR DELETE ON dispatch.pickup_assignment_item
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_pickup_write();
CREATE TRIGGER pickup_attempt_write BEFORE INSERT OR UPDATE OR DELETE ON dispatch.pickup_attempt
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_pickup_write();
CREATE TRIGGER pickup_attempt_item_write BEFORE INSERT OR UPDATE OR DELETE ON dispatch.pickup_attempt_item
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_pickup_write();
CREATE CONSTRAINT TRIGGER pickup_assignment_complete AFTER INSERT ON dispatch.pickup_assignment
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.require_pickup_load();
CREATE CONSTRAINT TRIGGER pickup_attempt_complete AFTER INSERT ON dispatch.pickup_attempt
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.require_pickup_load();

REVOKE ALL ON dispatch.pickup_assignment,dispatch.pickup_assignment_item,dispatch.pickup_attempt,
    dispatch.pickup_attempt_item FROM PUBLIC,"${runtimeRole}";
GRANT SELECT,INSERT ON dispatch.pickup_assignment,dispatch.pickup_assignment_item,dispatch.pickup_attempt,
    dispatch.pickup_attempt_item TO "${runtimeRole}";

-- Preserve V73 movement checks. Both original source references are immutable across movements.
CREATE OR REPLACE FUNCTION dispatch.guard_linehaul_current_holder() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
BEGIN
 IF TG_OP='UPDATE' AND (NEW.pickup_proof_id,NEW.pickup_scan_id)
    IS DISTINCT FROM (OLD.pickup_proof_id,OLD.pickup_scan_id) THEN
  RAISE EXCEPTION 'CUSTODY_HISTORY_IMMUTABLE' USING ERRCODE='23514';
 END IF;
 IF TG_OP='UPDATE' AND EXISTS(SELECT 1 FROM dispatch.custody_movement m WHERE m.id=NEW.current_movement_id AND m.movement_kind='STATION_DELIVERY_RELEASE') THEN
  IF ROW(NEW.acceptance_id,NEW.parcel_id,NEW.scan_id,NEW.shipment_id,NEW.station_code,NEW.actor_id,NEW.occurred_at)
    IS DISTINCT FROM ROW(OLD.acceptance_id,OLD.parcel_id,OLD.scan_id,OLD.shipment_id,OLD.station_code,OLD.actor_id,OLD.occurred_at)
   OR OLD.current_holder_kind<>'SITE' OR NEW.current_holder_kind<>'COURIER' OR NEW.current_site_code IS NOT NULL
   OR NEW.current_courier_id IS NULL OR NEW.custody_version IS DISTINCT FROM OLD.custody_version+1 THEN
   RAISE EXCEPTION 'TWO_SIDED_STATION_RELEASE_REQUIRED' USING ERRCODE='23514';END IF;
  PERFORM dispatch.station_release_require_movement(NEW.current_movement_id,FALSE);
  IF NOT EXISTS(SELECT 1 FROM dispatch.custody_movement m JOIN dispatch.custody_movement_item i ON i.movement_id=m.id
    JOIN dispatch.carrier_site site ON site.id=m.origin_site_id WHERE m.id=NEW.current_movement_id
    AND site.code=OLD.current_site_code AND m.driver_id=NEW.current_courier_id AND i.parcel_id=NEW.parcel_id
    AND i.shipment_id=NEW.shipment_id AND i.previous_version=OLD.custody_version AND i.current_version=NEW.custody_version) THEN
   RAISE EXCEPTION 'TWO_SIDED_STATION_RELEASE_REQUIRED' USING ERRCODE='23514';END IF;
  RETURN NEW;
 END IF;
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'CUSTODY_HISTORY_IMMUTABLE' USING ERRCODE='23514';END IF;
 IF TG_OP='INSERT' THEN
  IF NEW.current_holder_kind IS NOT NULL OR NEW.current_site_code IS NOT NULL OR NEW.current_courier_id IS NOT NULL
   OR NEW.custody_version IS NOT NULL OR NEW.current_movement_id IS NOT NULL
  THEN RAISE EXCEPTION 'INITIAL_CUSTODY_PROJECTION_REQUIRED' USING ERRCODE='23514';END IF;
  IF NEW.pickup_proof_id IS NOT NULL THEN
   IF NEW.acceptance_id IS NOT NULL OR NEW.scan_id IS NOT NULL OR NOT EXISTS (
     SELECT FROM dispatch.pickup_attempt a
      JOIN dispatch.pickup_attempt_item i ON i.action_id=a.action_id
      JOIN dispatch.pickup_assignment d ON d.assignment_id=a.assignment_id AND d.assignment_version=a.assignment_version
      JOIN dispatch.carrier_site s ON s.id=d.station_id
     WHERE a.action_id=NEW.pickup_proof_id AND a.kind='COLLECT' AND a.received
       AND a.xmin=pg_current_xact_id()::xid AND i.xmin=pg_current_xact_id()::xid
       AND a.courier_id=NEW.actor_id AND s.code=NEW.station_code AND s.type='STATION'
       AND a.recorded_at=NEW.occurred_at AND i.parcel_id=NEW.parcel_id
       AND i.shipment_id=NEW.shipment_id AND i.scan_id=NEW.pickup_scan_id AND i.proof_id=a.action_id)
   THEN RAISE EXCEPTION 'PICKUP_PROOF_REQUIRED' USING ERRCODE='23514';END IF;
   NEW.current_holder_kind:='COURIER';NEW.current_courier_id:=NEW.actor_id;NEW.custody_version:=1;RETURN NEW;
  END IF;
  IF NEW.pickup_scan_id IS NOT NULL OR EXISTS (
    SELECT FROM orders.pilot_shipment sh JOIN pricing.pilot_quote q ON q.id=sh.quote_id
     WHERE sh.id=NEW.shipment_id AND q.pickup_selection IS NOT NULL)
  THEN RAISE EXCEPTION 'PICKUP_CANNOT_USE_INTAKE' USING ERRCODE='23514';END IF;
  NEW.current_holder_kind:='SITE';NEW.current_site_code:=NEW.station_code;NEW.custody_version:=1;RETURN NEW;
 END IF;
 IF ROW(NEW.acceptance_id,NEW.parcel_id,NEW.scan_id,NEW.shipment_id,NEW.station_code,NEW.actor_id,NEW.occurred_at)
  IS DISTINCT FROM ROW(OLD.acceptance_id,OLD.parcel_id,OLD.scan_id,OLD.shipment_id,OLD.station_code,OLD.actor_id,OLD.occurred_at)
  OR NEW.custody_version<>OLD.custody_version+1
 THEN RAISE EXCEPTION 'TWO_SIDED_CUSTODY_MOVEMENT_REQUIRED' USING ERRCODE='23514';END IF;
 IF OLD.current_holder_kind='SITE' AND NEW.current_holder_kind='COURIER' THEN
  IF NEW.current_site_code IS NOT NULL OR NEW.current_courier_id IS NULL OR NOT EXISTS(
   SELECT 1 FROM dispatch.custody_movement m JOIN dispatch.custody_movement_item i ON i.movement_id=m.id
   JOIN dispatch.carrier_site site ON site.id=m.origin_site_id
   WHERE m.id=NEW.current_movement_id AND m.movement_kind='OUTBOUND_HANDOVER' AND m.receiving_receipt_id IS NULL
    AND site.code=OLD.current_site_code AND m.driver_id=NEW.current_courier_id
    AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id AND i.previous_version=OLD.custody_version AND i.current_version=NEW.custody_version
    AND m.xmin::TEXT=pg_current_xact_id()::TEXT AND i.xmin::TEXT=pg_current_xact_id()::TEXT)
  THEN RAISE EXCEPTION 'TWO_SIDED_CUSTODY_MOVEMENT_REQUIRED' USING ERRCODE='23514';END IF;
 ELSIF OLD.current_holder_kind='COURIER' AND NEW.current_holder_kind='SITE' THEN
  IF NEW.current_courier_id IS NOT NULL OR NEW.current_site_code IS NULL OR NOT EXISTS(
   SELECT 1 FROM dispatch.custody_movement m JOIN dispatch.custody_movement_item i ON i.movement_id=m.id
   JOIN dispatch.linehaul_receiving_receipt r ON r.id=m.receiving_receipt_id AND r.trip_id=m.trip_id
   JOIN dispatch.linehaul_receiving_item received ON received.receipt_id=r.id AND received.movement_id=m.id AND received.parcel_id=i.parcel_id
   JOIN dispatch.linehaul_transport_event arrival ON arrival.id=r.arrival_id AND arrival.trip_id=r.trip_id AND arrival.kind='ARRIVE'
   JOIN dispatch.carrier_site site ON site.id=r.site_id
   WHERE m.id=NEW.current_movement_id AND m.movement_kind='DESTINATION_RECEIVING' AND m.driver_id=OLD.current_courier_id
    AND arrival.handover_id=OLD.current_movement_id AND site.code=NEW.current_site_code
    AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id AND i.previous_version=OLD.custody_version AND i.current_version=NEW.custody_version
    AND received.shipment_id=i.shipment_id AND received.previous_version=i.previous_version AND received.current_version=i.current_version
    AND m.xmin::TEXT=pg_current_xact_id()::TEXT AND i.xmin::TEXT=pg_current_xact_id()::TEXT AND r.xmin::TEXT=pg_current_xact_id()::TEXT)
  THEN RAISE EXCEPTION 'DESTINATION_RECEIVING_REQUIRED' USING ERRCODE='23514';END IF;
 ELSE RAISE EXCEPTION 'TWO_SIDED_CUSTODY_MOVEMENT_REQUIRED' USING ERRCODE='23514';END IF;
 RETURN NEW;
END $$;
