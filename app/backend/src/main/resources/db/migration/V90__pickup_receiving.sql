-- LOCAL/TEST source fragment for V90 after V88 and V89. Outside Flyway until the
-- Station commands, audit checks and old column privileges can be assembled together.
-- This fragment neither issues grants nor permits runtime access to the new tables.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'DISPATCH_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;

-- OPS-10 / L011. Only a committed Courier collection can start Station receiving.
-- The original request, assignment and proof have independent revisions.
CREATE TABLE dispatch.pickup_receiving_scan (
    id uuid PRIMARY KEY CHECK(id <> '00000000-0000-0000-0000-000000000000'),
    actor_id uuid NOT NULL REFERENCES identity.user_account(id),
    site_id uuid NOT NULL, site_version bigint NOT NULL,
    operation_key uuid NOT NULL, proof_id uuid NOT NULL,
    assignment_id uuid NOT NULL, assignment_version bigint NOT NULL,
    shipment_id uuid NOT NULL, parcel_id uuid NOT NULL,
    label_sha256 text NOT NULL CHECK(label_sha256 ~ '^[0-9a-f]{64}$'),
    observed_at timestamptz NOT NULL CHECK(isfinite(observed_at)),
    UNIQUE(actor_id,site_id,operation_key),
    UNIQUE(proof_id,parcel_id,actor_id),
    UNIQUE(id,proof_id,parcel_id,shipment_id,actor_id,site_id,site_version),
    FOREIGN KEY(site_id,site_version) REFERENCES dispatch.carrier_site_version(site_id,version),
    FOREIGN KEY(proof_id,parcel_id,shipment_id,assignment_id,assignment_version)
        REFERENCES dispatch.pickup_attempt_item(proof_id,parcel_id,shipment_id,assignment_id,assignment_version),
    FOREIGN KEY(actor_id,site_id,operation_key)
        REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE dispatch.pickup_receiving_receipt (
    id uuid PRIMARY KEY CHECK(id <> '00000000-0000-0000-0000-000000000000'),
    proof_id uuid NOT NULL UNIQUE,
    attempt_id uuid NOT NULL, attempt_version bigint NOT NULL CHECK(attempt_version>0),
    request_id uuid NOT NULL, request_revision bigint NOT NULL,
    assignment_id uuid NOT NULL, assignment_version bigint NOT NULL,
    shipment_id uuid NOT NULL, courier_id uuid NOT NULL,
    actor_id uuid NOT NULL REFERENCES identity.user_account(id) CHECK(actor_id<>courier_id),
    site_id uuid NOT NULL, site_version bigint NOT NULL,
    station_code varchar(32) NOT NULL CHECK(btrim(station_code)<>''),
    environment text NOT NULL CHECK(environment IN ('LOCAL','TEST')),
    operation_key uuid NOT NULL, occurred_at timestamptz NOT NULL CHECK(isfinite(occurred_at)),
    movement_id uuid NOT NULL UNIQUE REFERENCES dispatch.custody_movement(id) DEFERRABLE INITIALLY DEFERRED,
    tracking_event_id uuid NOT NULL UNIQUE CHECK(tracking_event_id <> '00000000-0000-0000-0000-000000000000'),
    UNIQUE(tracking_event_id,shipment_id,station_code,actor_id,environment,occurred_at),
    UNIQUE(actor_id,site_id,operation_key), UNIQUE(id,movement_id),
    UNIQUE(id,movement_id,proof_id,shipment_id,actor_id,site_id,site_version),
    FOREIGN KEY(proof_id,assignment_id,assignment_version,shipment_id)
        REFERENCES dispatch.pickup_attempt(action_id,assignment_id,assignment_version,shipment_id),
    FOREIGN KEY(assignment_id,assignment_version,shipment_id,courier_id)
        REFERENCES dispatch.pickup_assignment(assignment_id,assignment_version,shipment_id,courier_id),
    FOREIGN KEY(request_id,request_revision,shipment_id,site_id,site_version)
        REFERENCES orders.pickup_request_revision(request_id,revision,shipment_id,station_id,station_version),
    FOREIGN KEY(actor_id,site_id,operation_key)
        REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX pickup_receipt_by_station ON dispatch.pickup_receiving_receipt(site_id,occurred_at,id);

CREATE TABLE dispatch.pickup_receiving_item (
    receipt_id uuid NOT NULL, movement_id uuid NOT NULL, proof_id uuid NOT NULL,
    parcel_id uuid NOT NULL, shipment_id uuid NOT NULL, scan_id uuid NOT NULL UNIQUE,
    actor_id uuid NOT NULL, site_id uuid NOT NULL, site_version bigint NOT NULL,
    previous_version bigint NOT NULL CHECK(previous_version=1),
    current_version bigint NOT NULL CHECK(current_version=2),
    PRIMARY KEY(receipt_id,parcel_id), UNIQUE(proof_id,parcel_id),
    FOREIGN KEY(receipt_id,movement_id,proof_id,shipment_id,actor_id,site_id,site_version)
        REFERENCES dispatch.pickup_receiving_receipt(id,movement_id,proof_id,shipment_id,actor_id,site_id,site_version),
    FOREIGN KEY(scan_id,proof_id,parcel_id,shipment_id,actor_id,site_id,site_version)
        REFERENCES dispatch.pickup_receiving_scan(id,proof_id,parcel_id,shipment_id,actor_id,site_id,site_version),
    FOREIGN KEY(movement_id,parcel_id,current_version)
        REFERENCES dispatch.custody_movement_item(movement_id,parcel_id,current_version)
);
REVOKE ALL ON dispatch.pickup_receiving_scan,dispatch.pickup_receiving_receipt,
    dispatch.pickup_receiving_item FROM PUBLIC,"${runtimeRole}";

CREATE TRIGGER pickup_receiving_scan_immutable BEFORE UPDATE OR DELETE ON dispatch.pickup_receiving_scan
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER pickup_receiving_receipt_immutable BEFORE UPDATE OR DELETE ON dispatch.pickup_receiving_receipt
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER pickup_receiving_item_immutable BEFORE UPDATE OR DELETE ON dispatch.pickup_receiving_item
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();

-- Origin is deliberately absent for a Station intake from a Courier, never for existing causes.
ALTER TABLE dispatch.custody_movement
    ADD COLUMN pickup_receipt_id uuid UNIQUE,
    ADD CONSTRAINT pickup_receiving_cause FOREIGN KEY(pickup_receipt_id,id)
        REFERENCES dispatch.pickup_receiving_receipt(id,movement_id) DEFERRABLE INITIALLY DEFERRED,
    ALTER COLUMN origin_site_id DROP NOT NULL,
    DROP CONSTRAINT custody_movement_movement_kind_check,
    DROP CONSTRAINT custody_movement_typed_cause,
    ADD CONSTRAINT custody_movement_movement_kind_check CHECK(movement_kind IN
        ('OUTBOUND_HANDOVER','DESTINATION_RECEIVING','STATION_DELIVERY_RELEASE','PICKUP_STATION_RECEIVING')),
    ADD CONSTRAINT custody_movement_typed_cause CHECK(
        (movement_kind='PICKUP_STATION_RECEIVING' AND pickup_receipt_id IS NOT NULL
            AND origin_site_id IS NULL AND trip_id IS NULL AND trip_version IS NULL AND assignment_id IS NULL
            AND ops_confirmation_id IS NULL AND driver_confirmation_id IS NULL AND receiving_receipt_id IS NULL
            AND delivery_assignment_id IS NULL AND delivery_assignment_version IS NULL
            AND release_ops_confirmation_id IS NULL AND release_courier_confirmation_id IS NULL)
        OR (origin_site_id IS NOT NULL AND pickup_receipt_id IS NULL AND (
            (movement_kind IN('OUTBOUND_HANDOVER','DESTINATION_RECEIVING')
                AND trip_id IS NOT NULL AND trip_version IS NOT NULL AND assignment_id IS NOT NULL
                AND ops_confirmation_id IS NOT NULL AND driver_confirmation_id IS NOT NULL
                AND delivery_assignment_id IS NULL AND delivery_assignment_version IS NULL
                AND release_ops_confirmation_id IS NULL AND release_courier_confirmation_id IS NULL
                AND ((movement_kind='OUTBOUND_HANDOVER' AND receiving_receipt_id IS NULL)
                  OR (movement_kind='DESTINATION_RECEIVING' AND receiving_receipt_id IS NOT NULL)))
            OR (movement_kind='STATION_DELIVERY_RELEASE'
                AND trip_id IS NULL AND trip_version IS NULL AND assignment_id IS NULL
                AND ops_confirmation_id IS NULL AND driver_confirmation_id IS NULL AND receiving_receipt_id IS NULL
                AND delivery_assignment_id IS NOT NULL AND delivery_assignment_version IS NOT NULL
                AND delivery_assignment_version BETWEEN 1 AND 9007199254740991
                AND release_ops_confirmation_id IS NOT NULL AND release_courier_confirmation_id IS NOT NULL
                AND release_ops_confirmation_id<>release_courier_confirmation_id)
        )));

-- A successful V89 COLLECT is the only upstream proof. No scan can take custody.
-- Workflow has admitted Identity, locked Network and acquired PickupRequestLock.CHANGE.
-- Verify that lock rather than upgrading a read lock while holding a parcel lock.
CREATE FUNCTION dispatch.require_pickup_station_proof(p_proof uuid,p_site uuid,p_version bigint,p_actor uuid)
RETURNS dispatch.pickup_assignment LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE
    a dispatch.pickup_assignment;
    lock_id bigint;
    expected bigint;
    matched bigint;
BEGIN
    SELECT d.* INTO a FROM dispatch.pickup_assignment d
    JOIN dispatch.pickup_attempt p ON (d.assignment_id,d.assignment_version)=(p.assignment_id,p.assignment_version)
    WHERE p.action_id=p_proof AND p.kind='COLLECT' AND p.received AND d.kind='ASSIGN'
      AND p.xmin<>pg_current_xact_id()::xid AND d.courier_id<>p_actor
      AND d.station_id=p_site AND d.station_version=p_version;
    IF NOT FOUND OR current_setting('transaction_isolation')<>'read committed' THEN
        RAISE EXCEPTION 'PICKUP_PROOF_REQUIRED' USING ERRCODE='23514';
    END IF;
    lock_id:=hashtextextended('orders.pickup_request_revision/v1:'||a.request_id::text,0);
    IF NOT EXISTS(SELECT FROM pg_locks l WHERE l.pid=pg_backend_pid() AND l.locktype='advisory'
        AND l.objsubid=1 AND l.granted AND l.mode='ExclusiveLock'
        AND l.classid::bigint=((lock_id>>32)&4294967295) AND l.objid::bigint=(lock_id&4294967295))
    THEN RAISE EXCEPTION 'PICKUP_REQUEST_LOCK_REQUIRED' USING ERRCODE='23514'; END IF;

    IF NOT EXISTS(SELECT FROM orders.pickup_request_revision r WHERE r.request_id=a.request_id
        AND r.revision=a.request_revision AND r.operation<>'CANCEL' AND r.shipment_id=a.shipment_id
        AND (r.station_id,r.station_version)=(p_site,p_version)
        AND NOT EXISTS(SELECT FROM orders.pickup_request_revision n
                       WHERE n.request_id=r.request_id AND n.revision>r.revision))
      OR EXISTS(SELECT FROM dispatch.pickup_receiving_receipt WHERE proof_id=p_proof)
    THEN RAISE EXCEPTION 'PICKUP_REQUEST_STALE' USING ERRCODE='23514'; END IF;

    SELECT count(*) INTO expected FROM dispatch.pickup_assignment_item WHERE entry_id=a.entry_id;
    PERFORM c.parcel_id FROM dispatch.pilot_custody c
        JOIN dispatch.pickup_assignment_item i ON i.parcel_id=c.parcel_id AND i.entry_id=a.entry_id
        ORDER BY c.parcel_id FOR UPDATE OF c;
    SELECT count(*) INTO matched FROM dispatch.pickup_attempt_item i
        JOIN dispatch.pickup_attempt p ON p.action_id=i.proof_id
        JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id
        JOIN dispatch.carrier_site s ON s.id=p_site AND s.type='STATION' AND s.code=c.station_code
        WHERE i.proof_id=p_proof AND i.assignment_id=a.assignment_id AND i.assignment_version=a.assignment_version
          AND c.pickup_proof_id=p_proof AND c.pickup_scan_id=i.scan_id AND c.actor_id=a.courier_id
          AND c.occurred_at=p.recorded_at AND c.current_holder_kind='COURIER' AND c.custody_version=1
          AND c.current_courier_id=a.courier_id AND c.current_site_code IS NULL AND c.current_movement_id IS NULL;
    IF expected=0 OR matched<>expected THEN
        RAISE EXCEPTION 'PICKUP_CUSTODY_CHANGED' USING ERRCODE='23514';
    END IF;
    RETURN a;
END $$;
REVOKE ALL ON FUNCTION dispatch.require_pickup_station_proof(uuid,uuid,bigint,uuid) FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.guard_pickup_station_evidence() RETURNS trigger
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE
    a dispatch.pickup_assignment;
    p dispatch.pickup_attempt;
BEGIN
    IF TG_TABLE_NAME='pickup_receiving_item' THEN
        IF NOT EXISTS(SELECT FROM dispatch.pickup_receiving_receipt r
            JOIN dispatch.pickup_receiving_scan s ON s.id=NEW.scan_id
            WHERE r.id=NEW.receipt_id AND r.xmin=pg_current_xact_id()::xid
              AND s.xmin<>pg_current_xact_id()::xid AND s.observed_at<=r.occurred_at)
        THEN RAISE EXCEPTION 'PICKUP_SCAN_REQUIRED' USING ERRCODE='23514'; END IF;
        RETURN NEW;
    END IF;
    a:=dispatch.require_pickup_station_proof(NEW.proof_id,NEW.site_id,NEW.site_version,NEW.actor_id);
    SELECT * INTO STRICT p FROM dispatch.pickup_attempt WHERE action_id=NEW.proof_id;
    IF (NEW.assignment_id,NEW.assignment_version,NEW.shipment_id)
        IS DISTINCT FROM (a.assignment_id,a.assignment_version,a.shipment_id)
    THEN RAISE EXCEPTION 'PICKUP_ASSIGNMENT_STALE' USING ERRCODE='23514'; END IF;
    IF TG_TABLE_NAME='pickup_receiving_scan' THEN
        IF NEW.observed_at<p.recorded_at OR NEW.observed_at>clock_timestamp() OR NOT EXISTS(
            SELECT FROM dispatch.pickup_attempt_item i WHERE i.proof_id=NEW.proof_id
             AND i.parcel_id=NEW.parcel_id AND i.label_sha256=NEW.label_sha256)
        THEN RAISE EXCEPTION 'PICKUP_SCAN_MISMATCH' USING ERRCODE='23514'; END IF;
    ELSE
        IF NEW.occurred_at<p.recorded_at OR NEW.occurred_at>clock_timestamp()
          OR (NEW.attempt_id,NEW.attempt_version,NEW.request_id,NEW.request_revision,NEW.courier_id)
             IS DISTINCT FROM (p.attempt_id,p.attempt_version,a.request_id,a.request_revision,p.courier_id)
          OR NOT EXISTS(SELECT FROM dispatch.carrier_site s
             JOIN dispatch.carrier_site_version v ON v.site_id=s.id AND v.version=NEW.site_version
             WHERE s.id=NEW.site_id AND s.code=NEW.station_code AND v.environment=NEW.environment)
        THEN RAISE EXCEPTION 'PICKUP_RECEIPT_MISMATCH' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION dispatch.guard_pickup_station_evidence() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER pickup_station_scan_guard BEFORE INSERT ON dispatch.pickup_receiving_scan
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_pickup_station_evidence();
CREATE TRIGGER pickup_station_receipt_guard BEFORE INSERT ON dispatch.pickup_receiving_receipt
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_pickup_station_evidence();
CREATE TRIGGER pickup_station_item_guard BEFORE INSERT ON dispatch.pickup_receiving_item
    FOR EACH ROW EXECUTE FUNCTION dispatch.guard_pickup_station_evidence();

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
 IF OLD.current_holder_kind='COURIER' AND OLD.custody_version=1 AND OLD.pickup_proof_id IS NOT NULL THEN
  IF NEW.current_holder_kind IS DISTINCT FROM 'SITE' OR NEW.current_courier_id IS NOT NULL
    OR NEW.current_site_code IS DISTINCT FROM OLD.station_code OR NEW.custody_version IS DISTINCT FROM 2
    OR NOT EXISTS (
     SELECT FROM dispatch.custody_movement m
       JOIN dispatch.custody_movement_item i ON i.movement_id=m.id
       JOIN dispatch.pickup_receiving_receipt r ON r.id=m.pickup_receipt_id AND r.movement_id=m.id
       JOIN dispatch.pickup_receiving_item received ON received.receipt_id=r.id AND received.parcel_id=i.parcel_id
      WHERE m.id=NEW.current_movement_id AND m.movement_kind='PICKUP_STATION_RECEIVING'
        AND m.driver_id=OLD.current_courier_id AND r.courier_id=m.driver_id AND r.proof_id=OLD.pickup_proof_id
        AND r.station_code=NEW.current_site_code AND r.environment=m.environment AND r.occurred_at=m.occurred_at
        AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id AND i.previous_version=1 AND i.current_version=2
        AND m.xmin=pg_current_xact_id()::xid AND i.xmin=pg_current_xact_id()::xid
        AND r.xmin=pg_current_xact_id()::xid AND received.xmin=pg_current_xact_id()::xid)
  THEN RAISE EXCEPTION 'PICKUP_STATION_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
  RETURN NEW;
 END IF;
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


CREATE OR REPLACE FUNCTION dispatch.check_linehaul_handover_rows() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt dispatch.station_command_receipt;confirmation dispatch.linehaul_handover_confirmation;movement UUID;BEGIN
 IF TG_TABLE_NAME IN('custody_movement','custody_movement_item') THEN
  IF TG_TABLE_NAME='custody_movement' THEN movement:=NEW.id;ELSE movement:=NEW.movement_id;END IF;
  IF EXISTS(SELECT FROM dispatch.custody_movement m WHERE m.id=movement AND m.movement_kind='PICKUP_STATION_RECEIVING') THEN
   IF NOT EXISTS (
    SELECT FROM dispatch.pickup_receiving_receipt r
     JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.pickup_receipt_id=r.id
     JOIN dispatch.station_command_receipt cmd ON (cmd.actor_id,cmd.site_id,cmd.operation_key)=(r.actor_id,r.site_id,r.operation_key)
     JOIN dispatch.station_command_audit audit ON audit.id=cmd.audit_id
    WHERE m.id=movement AND r.courier_id=m.driver_id AND r.environment=m.environment AND r.occurred_at=m.occurred_at
      AND cmd.operation='PICKUP_RECEIVING_CONFIRM' AND cmd.target_id=r.proof_id
      AND cmd.environment=r.environment AND cmd.created_at=r.occurred_at
      AND cmd.xmin=pg_current_xact_id()::xid AND r.xmin=pg_current_xact_id()::xid AND m.xmin=pg_current_xact_id()::xid
      AND audit.xmin=pg_current_xact_id()::xid
      AND EXISTS (SELECT FROM dispatch.pickup_attempt_item WHERE proof_id=r.proof_id)
      AND NOT EXISTS (
        SELECT FROM dispatch.pickup_attempt_item p
        LEFT JOIN dispatch.pickup_receiving_item ri ON ri.receipt_id=r.id AND ri.parcel_id=p.parcel_id
        LEFT JOIN dispatch.pilot_custody h ON h.parcel_id=p.parcel_id AND h.shipment_id=p.shipment_id
        WHERE p.proof_id=r.proof_id AND (ri.scan_id IS NULL OR h.current_movement_id IS DISTINCT FROM m.id
           OR h.custody_version IS DISTINCT FROM 2 OR h.current_holder_kind IS DISTINCT FROM 'SITE'
           OR h.current_site_code IS DISTINCT FROM r.station_code OR h.pickup_proof_id IS DISTINCT FROM p.proof_id))
      AND NOT EXISTS (
        SELECT FROM dispatch.custody_movement_item i
        LEFT JOIN dispatch.pickup_receiving_item ri ON ri.receipt_id=r.id AND ri.parcel_id=i.parcel_id
        WHERE i.movement_id=m.id AND (ri.scan_id IS NULL OR ri.shipment_id<>i.shipment_id
           OR ri.previous_version<>i.previous_version OR ri.current_version<>i.current_version)))
   THEN RAISE EXCEPTION 'PICKUP_STATION_EXACT_SET_REQUIRED' USING ERRCODE='23514'; END IF;
   RETURN NULL;
  END IF;
  IF EXISTS(SELECT 1 FROM dispatch.custody_movement m WHERE m.id=movement AND m.movement_kind='STATION_DELIVERY_RELEASE') THEN
   PERFORM dispatch.station_release_require_movement(movement,TRUE);RETURN NULL;
  END IF;
 END IF;
 IF TG_TABLE_NAME='linehaul_shipment_occurrence' THEN
 IF NEW.event_type IN('DEPARTED','ARRIVED') THEN
  SELECT r.* INTO receipt FROM dispatch.station_command_receipt r JOIN dispatch.linehaul_transport_event e
   ON e.actor_id=r.actor_id AND e.receipt_site_id=r.site_id AND e.operation_key=r.operation_key
   WHERE e.id=NEW.transport_event_id AND r.xmin::TEXT=pg_current_xact_id()::TEXT;
  IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'TRANSPORT_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
  IF receipt.operation NOT IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') OR receipt.target_id<>NEW.trip_id
   OR(receipt.facts->>'eventId')::UUID IS DISTINCT FROM NEW.transport_event_id THEN RAISE EXCEPTION 'TRANSPORT_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;RETURN NULL;
 ELSIF NEW.event_type='RECEIVING_CONFIRMED' THEN
  SELECT r.* INTO receipt FROM dispatch.station_command_receipt r JOIN dispatch.linehaul_receiving_receipt receiving
   ON receiving.actor_id=r.actor_id AND receiving.site_id=r.site_id AND receiving.operation_key=r.operation_key
   WHERE receiving.id=NEW.receiving_receipt_id AND r.xmin::TEXT=pg_current_xact_id()::TEXT;
  IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
  IF receipt.operation<>'RECEIVING_CONFIRM' OR receipt.target_id<>NEW.trip_id
   OR(receipt.facts->>'receivingReceiptId')::UUID IS DISTINCT FROM NEW.receiving_receipt_id THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;RETURN NULL;
 END IF;
 ELSIF TG_TABLE_NAME IN('custody_movement','custody_movement_item') THEN
  IF TG_TABLE_NAME='custody_movement' THEN movement:=NEW.id;ELSE movement:=NEW.movement_id;END IF;
  IF EXISTS(SELECT 1 FROM dispatch.custody_movement m WHERE m.id=movement AND m.movement_kind='DESTINATION_RECEIVING') THEN
   SELECT r.* INTO receipt FROM dispatch.station_command_receipt r JOIN dispatch.linehaul_receiving_receipt receiving
    ON receiving.actor_id=r.actor_id AND receiving.site_id=r.site_id AND receiving.operation_key=r.operation_key
    WHERE receiving.movement_id=movement AND r.xmin::TEXT=pg_current_xact_id()::TEXT;
   IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
   IF receipt.operation<>'RECEIVING_CONFIRM' OR(receipt.facts->>'movementId')::UUID IS DISTINCT FROM movement
   THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;RETURN NULL;
  END IF;
 END IF;

 IF TG_TABLE_NAME IN('linehaul_handover_scan','linehaul_handover_confirmation') THEN
  SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=NEW.actor_id AND site_id=NEW.site_id AND operation_key=NEW.operation_key AND xmin::TEXT=pg_current_xact_id()::TEXT;
 ELSE
  IF TG_TABLE_NAME='custody_movement' THEN movement:=NEW.id;ELSE movement:=NEW.movement_id;END IF;
  SELECT c.* INTO confirmation FROM dispatch.linehaul_handover_confirmation c JOIN dispatch.custody_movement m ON m.ops_confirmation_id=c.id WHERE m.id=movement;
  SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=confirmation.actor_id AND site_id=confirmation.site_id AND operation_key=confirmation.operation_key AND xmin::TEXT=pg_current_xact_id()::TEXT;
 END IF;
 IF receipt.operation_key IS NULL THEN
  RAISE EXCEPTION 'HANDOVER_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_complete_handover(receipt);RETURN NULL;
END $$;

-- L010/L011 LOCAL/TEST. Extend V78 Workforce in place. No role, membership, grant row or runtime EXECUTE.
-- Station SITE_READ plus purpose-specific grants. Receiving, assignment and collection stay separate.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;


DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;

ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM'));

SET LOCAL ROLE dispatch_network_writer;

ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;

ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM'));

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));END $$;

GRANT CREATE ON SCHEMA identity TO identity_staff_writer;

SET LOCAL ROLE identity_staff_writer;

CREATE OR REPLACE FUNCTION identity.prepare_workforce_site_change(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_key UUID,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE a identity.user_account;sp identity.local_staff_principal;receipt identity.workforce_command_receipt;intent identity.workforce_scope_intent;
 target UUID;resource UUID;expected BIGINT;action TEXT;reason TEXT;h BYTEA;audit UUID;stamp TIMESTAMPTZ;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.workforce_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_input IS NULL OR jsonb_typeof(p_input)<>'object'
  OR (SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['accountId','effectiveFrom','effectiveTo','expectedVersion','grantId','operation','permission','reason','siteId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 BEGIN target:=(p_input->>'accountId')::UUID;expected:=(p_input->>'expectedVersion')::BIGINT;action:=p_input->>'operation';reason:=p_input->>'reason';
  IF target IS NULL OR target='00000000-0000-0000-0000-000000000000' OR expected IS NULL OR expected<1 OR action IS NULL OR action NOT IN('GRANT_SITE','REVOKE_SITE') OR reason IS NULL OR reason<>btrim(reason) OR length(reason) NOT BETWEEN 1 AND 500 OR reason ~ '[[:cntrl:]]' THEN RAISE EXCEPTION 'INVALID_SCOPE_INPUT';END IF;
  IF action='GRANT_SITE' THEN
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM')
    OR (p_input->>'effectiveFrom')::TIMESTAMPTZ IS NULL OR (p_input->>'effectiveTo')::TIMESTAMPTZ IS NULL OR (p_input->>'effectiveTo')::TIMESTAMPTZ<=(p_input->>'effectiveFrom')::TIMESTAMPTZ THEN RAISE EXCEPTION 'INVALID_SCOPE_INPUT';END IF;
  ELSE
   IF (p_input->>'grantId')::UUID IS NULL OR p_input->>'siteId' IS NOT NULL OR p_input->>'permission' IS NOT NULL OR p_input->>'effectiveFrom' IS NOT NULL OR p_input->>'effectiveTo' IS NOT NULL THEN RAISE EXCEPTION 'INVALID_SCOPE_INPUT';END IF;
  END IF;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
 IF target=p_actor THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 h:=sha256(convert_to(jsonb_build_array('WORKFORCE_SITE_V1',p_actor,p_realm,p_environment,p_input)::text,'UTF8'));
 SELECT * INTO receipt FROM identity.workforce_command_receipt WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
 IF receipt.operation_key IS NOT NULL THEN
  IF receipt.operation<>action OR receipt.target_id<>target OR receipt.payload_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  SELECT * INTO intent FROM identity.workforce_scope_intent WHERE actor_id=p_actor AND realm_id=p_realm AND operation_key=p_key;
  IF action='GRANT_SITE' AND p_input->>'permission' IN('PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM')
     AND intent.purpose IS DISTINCT FROM (CASE WHEN p_input->>'permission' IN('PICKUP_TASK_READ','PICKUP_CONFIRM')
                                              THEN 'COURIER' ELSE 'OPERATIONS' END)
  THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514'; END IF;
  RETURN jsonb_build_object('receipt',jsonb_build_object('operationId',p_key,'targetId',target,'operation',action,'committedVersion',receipt.result_version,'outcome','COMMITTED','replayed',TRUE),'assignmentId',receipt.resource_id,'purpose',intent.purpose);
 END IF;
 SELECT * INTO a FROM identity.user_account WHERE id=target FOR UPDATE;SELECT * INTO sp FROM identity.local_staff_principal WHERE account_id=target;
 IF sp.account_id IS NULL OR sp.purpose NOT IN('OPERATIONS','COURIER') OR sp.environment<>p_environment THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF action='GRANT_SITE' AND a.auth_version<>expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF sp.state<>'ACTIVE' OR a.status NOT IN('ACTIVE','DISABLED') OR (action='GRANT_SITE' AND a.status<>'ACTIVE') OR NOT identity.workforce_credential_version_bound(target)
  OR (action='GRANT_SITE' AND sp.purpose='COURIER' AND p_input->>'permission' NOT IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_ASSIGNMENT_READ','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','PICKUP_TASK_READ','PICKUP_CONFIRM')) OR(action='GRANT_SITE' AND sp.purpose='OPERATIONS' AND p_input->>'permission' IN('LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM','LINEHAUL_INCIDENT_REPORT','PICKUP_TASK_READ','PICKUP_CONFIRM')) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
 resource:=CASE action WHEN 'GRANT_SITE' THEN gen_random_uuid() ELSE (p_input->>'grantId')::UUID END;stamp:=clock_timestamp();audit:=gen_random_uuid();
 INSERT INTO identity.workforce_command_receipt VALUES(p_actor,p_realm,p_key,p_session,p_auth,p_environment,action,h,target,resource,a.auth_version,a.auth_version+1,CASE action WHEN 'GRANT_SITE' THEN 201 ELSE 200 END,NULL,audit,stamp);
 INSERT INTO identity.workforce_audit VALUES(audit,p_actor,p_session,p_auth,p_realm,p_environment,target,action,p_key,h,reason,stamp);
 INSERT INTO identity.workforce_account_change VALUES(target,a.version,a.version+1,a.auth_version,a.auth_version+1,p_actor,p_realm,p_key,action,a.status,a.status,stamp);
 INSERT INTO identity.workforce_scope_intent VALUES(p_actor,p_realm,p_key,target,resource,sp.purpose,p_input);
 UPDATE identity.user_account SET version=version+1,auth_version=auth_version+1,updated_at=stamp WHERE id=target;
 UPDATE identity.auth_session SET revoked_at=stamp WHERE account_id=target AND revoked_at IS NULL;
 UPDATE identity.refresh_token SET revoked_at=stamp WHERE session_id IN(SELECT id FROM identity.auth_session WHERE account_id=target) AND revoked_at IS NULL;
 RETURN jsonb_build_object('receipt',jsonb_build_object('operationId',p_key,'targetId',target,'operation',action,'committedVersion',a.auth_version+1,'outcome','COMMITTED','replayed',FALSE),'assignmentId',resource,'purpose',sp.purpose);
END $$;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='identity'));END $$;

REVOKE CREATE ON SCHEMA identity FROM identity_staff_writer;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;

SET LOCAL ROLE dispatch_network_writer;

CREATE OR REPLACE FUNCTION dispatch.grant_workforce_site(p_actor UUID,p_realm UUID,p_key UUID,p_target UUID,p_assignment UUID,p_site UUID,p_permission TEXT,p_from TIMESTAMPTZ,p_to TIMESTAMPTZ) RETURNS VOID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE stamp TIMESTAMPTZ;env TEXT;
BEGIN
 IF NOT identity.workforce_scope_intent_bound(p_actor,p_realm,p_key,p_target,p_assignment,p_site,p_permission,p_from,p_to,0) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);stamp:=clock_timestamp();env:=CASE WHEN identity.local_staff_environment_matches('LOCAL') THEN 'LOCAL' WHEN identity.local_staff_environment_matches('TEST') THEN 'TEST' END;
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site WHERE id=p_site) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF env IS NULL OR EXISTS(SELECT 1 FROM dispatch.operational_site_assignment WHERE account_id=p_target AND site_id=p_site AND permission=p_permission AND state='ACTIVE')
  OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version version WHERE version.site_id=p_site AND version.environment=env AND version.state='ACTIVE' AND (
  (p_permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE') AND 'SITE_READ'=ANY(version.capabilities))
  OR(p_permission IN('PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM') AND 'SITE_READ'=ANY(version.capabilities)
    AND EXISTS(SELECT FROM dispatch.carrier_site resource WHERE resource.id=p_site AND resource.type='STATION'))
  OR(p_permission='STATION_INTAKE' AND 'STATION_INTAKE'=ANY(version.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=p_site AND resource.type='STATION'))
  OR(p_permission IN('RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM') AND 'LINEHAUL_RECEIVING'=ANY(version.capabilities))
  OR(p_permission IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','TRANSFER_HANDOVER') AND(
   ('LINEHAUL_RECEIVING'=ANY(version.capabilities)) OR('STATION_INTAKE'=ANY(version.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=p_site AND resource.type='STATION')))))
   AND version.effective_from<=stamp AND (version.effective_to IS NULL OR version.effective_to>stamp)
   AND version.version=(SELECT max(v.version) FROM dispatch.carrier_site_version v WHERE v.site_id=p_site AND v.effective_from<=stamp)) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 INSERT INTO dispatch.workforce_assignment_receipt VALUES(p_actor,p_realm,p_key,p_target,p_assignment,p_site,p_permission,p_from,p_to,'GRANT_SITE',0,1,stamp);
 INSERT INTO dispatch.operational_site_assignment VALUES(p_assignment,p_target,p_site,p_permission,'ACTIVE',p_from,p_to,1);
 PERFORM identity.seal_workforce_site_change(p_actor,p_realm,p_key,p_target,p_assignment,1);
END $$;

CREATE OR REPLACE FUNCTION dispatch.guard_operational_site_assignment() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF current_user<>'dispatch_network_writer' OR TG_OP='DELETE' THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_WRITE_DENIED' USING ERRCODE='42501';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.workforce_assignment_receipt r WHERE r.assignment_id=NEW.id AND r.target_id=NEW.account_id AND r.site_id=NEW.site_id AND r.permission=NEW.permission
  AND r.effective_from=NEW.effective_from AND r.effective_to=NEW.effective_to AND r.result_version=NEW.version AND r.xmin::text=pg_current_xact_id()::text
  AND NEW.state=CASE r.operation WHEN 'GRANT_SITE' THEN 'ACTIVE' ELSE 'REVOKED' END
  AND identity.workforce_scope_intent_bound(r.actor_id,r.realm_id,r.operation_key,r.target_id,r.assignment_id,r.site_id,r.permission,r.effective_from,r.effective_to,r.original_version)) THEN
  IF NEW.permission IN('PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM') THEN RAISE EXCEPTION 'WORKFORCE_INTENT_REQUIRED' USING ERRCODE='42501'; END IF;
  PERFORM identity.lock_local_operations_staff_subject(NEW.account_id,TG_OP='INSERT');
 END IF;PERFORM pg_advisory_xact_lock(730021,1);
 IF TG_OP='INSERT' THEN
  IF NEW.permission IN('PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM') AND (NOT isfinite(NEW.effective_from) OR NOT isfinite(NEW.effective_to))
  THEN RAISE EXCEPTION 'FINITE_PICKUP_GRANT_REQUIRED' USING ERRCODE='23514'; END IF;
  IF NEW.state<>'ACTIVE' OR NEW.version<>1 OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version v WHERE v.site_id=NEW.site_id AND v.state='ACTIVE' AND (
  (NEW.permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_READ','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE') AND 'SITE_READ'=ANY(v.capabilities))
  OR(NEW.permission IN('PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM','PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM') AND 'SITE_READ'=ANY(v.capabilities)
    AND EXISTS(SELECT FROM dispatch.carrier_site resource WHERE resource.id=NEW.site_id AND resource.type='STATION'))
  OR(NEW.permission='STATION_INTAKE' AND 'STATION_INTAKE'=ANY(v.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=NEW.site_id AND resource.type='STATION'))
  OR(NEW.permission IN('RECEIVING_READ','RECEIVING_CONFIRM','DELIVERY_ELIGIBILITY_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_ASSIGNMENT_WRITE','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','DELIVERY_CONFIRM') AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities))
  OR(NEW.permission IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','TRANSFER_HANDOVER') AND(
   ('LINEHAUL_RECEIVING'=ANY(v.capabilities)) OR('STATION_INTAKE'=ANY(v.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=NEW.site_id AND resource.type='STATION')))))
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=v.site_id AND x.effective_from<=NEW.effective_from) AND (v.effective_to IS NULL OR v.effective_to>NEW.effective_from)) THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_INVALID' USING ERRCODE='23514';END IF;
 ELSE
  IF OLD.state<>'ACTIVE' OR NEW.state<>'REVOKED' OR NEW.version<>OLD.version+1
  OR ROW(NEW.id,NEW.account_id,NEW.site_id,NEW.permission,NEW.effective_from,NEW.effective_to) IS DISTINCT FROM ROW(OLD.id,OLD.account_id,OLD.site_id,OLD.permission,OLD.effective_from,OLD.effective_to) THEN RAISE EXCEPTION 'SITE_ASSIGNMENT_IMMUTABLE' USING ERRCODE='23514';END IF;
 END IF;RETURN NEW;
END $$;

DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

REVOKE CREATE ON SCHEMA dispatch FROM dispatch_network_writer;

-- Reuse the existing Ops session and Network locks. Return only the authorization
-- revision for private comparisons after reads and before commit.
CREATE FUNCTION dispatch.pickup_receiving_admit(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_confirm boolean
) RETURNS jsonb LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE
    stamp timestamptz;
    site_version bigint;
    grants jsonb;
    required text[]:=ARRAY['SITE_READ','PICKUP_RECEIVING_READ'];
BEGIN
    IF p_actor IS NULL OR p_session IS NULL OR p_auth IS NULL OR p_auth<1 OR p_confirm IS NULL
      OR p_site IS NULL OR p_environment IS NULL OR p_environment NOT IN ('LOCAL','TEST')
      OR current_setting('transaction_isolation')<>'read committed'
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    PERFORM pg_advisory_xact_lock(5279420865908921433);
    IF identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) IS NOT TRUE
    THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501'; END IF;
    PERFORM pg_advisory_xact_lock_shared(730021,1);
    stamp:=clock_timestamp();
    SELECT v.version INTO site_version
    FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
    WHERE s.id=p_site AND s.type='STATION' AND v.environment=p_environment AND v.state='ACTIVE'
      AND 'SITE_READ'=ANY(v.capabilities) AND (v.effective_to IS NULL OR v.effective_to>stamp)
      AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                     WHERE x.site_id=p_site AND x.effective_from<=stamp);
    IF p_confirm THEN required:=array_append(required,'PICKUP_RECEIVING_CONFIRM'); END IF;
    SELECT jsonb_agg(jsonb_build_array(g.permission,g.id,g.version) ORDER BY g.permission) INTO grants
    FROM dispatch.operational_site_assignment g
    WHERE g.site_id=p_site AND g.account_id=p_actor AND g.state='ACTIVE' AND g.permission=ANY(required)
      AND isfinite(g.effective_from) AND isfinite(g.effective_to)
      AND g.effective_from<=stamp AND g.effective_to>stamp;
    -- uq_operational_site_active permits only one active grant per permission.
    IF site_version IS NULL OR jsonb_array_length(grants) IS DISTINCT FROM cardinality(required)
      OR identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) IS NOT TRUE
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN jsonb_build_object('stationVersion',site_version,'grants',grants);
END $$;
REVOKE ALL ON FUNCTION dispatch.pickup_receiving_admit(uuid,uuid,bigint,text,uuid,boolean)
    FROM PUBLIC,"${runtimeRole}";

-- L011 LOCAL/TEST. Assemble after private-storage and station-scope.
-- COMMAND is private recovery for the issuing clerk. Only that branch can return
-- the original command selection and scan digests. The queue has no label or key.
CREATE FUNCTION dispatch.pickup_receiving_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    checked_scope jsonb;
    stamp timestamptz;
    output jsonb;
    command_row dispatch.station_command_receipt;
    locator uuid;
    page_size integer;
    zero_id constant uuid:='00000000-0000-0000-0000-000000000000';
BEGIN
    -- CUR05-HANDOVER-READ: the original Courier is not a receiving clerk. Keep
    -- the two audiences disjoint even for an empty page or an invalid cursor.
    IF p_mode IN ('COURIER_PENDING','COURIER_RECEIVED') THEN
        IF p_actor IS NULL OR p_session IS NULL OR p_auth IS NULL OR p_auth<1 OR p_site IS NULL
          OR p_environment IS NULL OR p_environment NOT IN ('LOCAL','TEST')
          OR current_setting('transaction_isolation')<>'read committed'
        THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
        PERFORM pg_advisory_xact_lock(5279420865908921433);
        PERFORM pg_advisory_xact_lock_shared(730021,1);
        FOR pass IN 1..2 LOOP
            IF identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment) IS NOT TRUE
            THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501'; END IF;
            stamp:=clock_timestamp();
            SELECT jsonb_build_array(v.version,jsonb_agg(jsonb_build_array(g.permission,g.id,g.version)
                                                         ORDER BY g.permission))
            INTO checked_scope
            FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
            JOIN dispatch.operational_site_assignment g ON g.site_id=s.id AND g.account_id=p_actor
            WHERE s.id=p_site AND s.type='STATION' AND v.environment=p_environment AND v.state='ACTIVE'
              AND 'SITE_READ'=ANY(v.capabilities) AND (v.effective_to IS NULL OR v.effective_to>stamp)
              AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                             WHERE x.site_id=p_site AND x.effective_from<=stamp)
              AND g.permission IN ('SITE_READ','PICKUP_TASK_READ') AND g.state='ACTIVE'
              AND isfinite(g.effective_from) AND isfinite(g.effective_to)
              AND g.effective_from<=stamp AND g.effective_to>stamp
            GROUP BY v.version HAVING count(*)=2 AND count(DISTINCT g.permission)=2;
            IF checked_scope IS NULL OR (pass=2 AND admission IS DISTINCT FROM checked_scope)
            THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
            IF pass=2 THEN RETURN output; END IF;
            admission:=checked_scope;
            BEGIN
                locator:=(p_input->>'after')::uuid;
                page_size:=(p_input->>'limit')::integer;
                IF locator=zero_id OR page_size IS NULL OR page_size NOT BETWEEN 1 AND 50
                  OR p_input IS DISTINCT FROM jsonb_build_object('after',locator,'limit',page_size)
                THEN RAISE EXCEPTION 'INVALID_PAGE'; END IF;
            EXCEPTION WHEN invalid_text_representation OR numeric_value_out_of_range OR raise_exception THEN
                RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
            END;

            -- One snapshot for the proof, holder and receipt. Select before checking
            -- evidence: a broken set must stop the page, never become an empty list.
            WITH page AS MATERIALIZED (
                SELECT d.assignment_id,d.assignment_version,d.station_id,d.station_version,d.shipment_id,
                       d.request_id,d.request_revision,p.recorded_at,p.action_id,p.attempt_id,p.attempt_version,
                       r.id AS receipt_id,r.occurred_at AS received_at,r.movement_id,
                       r.xmin AS receipt_tx,p.xmin AS proof_tx
                FROM dispatch.pickup_assignment d
                JOIN dispatch.pickup_attempt p ON p.assignment_id=d.assignment_id
                  AND p.assignment_version=d.assignment_version AND p.kind='COLLECT' AND p.received
                LEFT JOIN dispatch.pickup_receiving_receipt r ON r.proof_id=p.action_id
                WHERE d.kind='ASSIGN' AND d.station_id=p_site AND d.courier_id=p_actor AND p.courier_id=p_actor
                  AND (locator IS NULL OR d.assignment_id>locator)
                  AND (r.id IS NULL)=(p_mode='COURIER_PENDING')
                ORDER BY d.assignment_id LIMIT page_size+1
            ), checked AS (
                SELECT a.*,row_number() OVER (ORDER BY a.assignment_id) AS pos,
                       parcels.ids,
                       a.proof_tx IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                       AND cardinality(parcels.ids)>0 AND parcels.intact
                       AND EXISTS (SELECT FROM dispatch.carrier_site_version v WHERE v.site_id=p_site
                                   AND v.version=a.station_version AND v.environment=p_environment)
                       AND CASE WHEN a.receipt_id IS NULL THEN parcels.in_custody ELSE
                           a.receipt_tx IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                           AND a.received_at>=a.recorded_at
                           AND EXISTS (
                               SELECT FROM dispatch.pickup_receiving_receipt r
                               JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.pickup_receipt_id=r.id
                               JOIN dispatch.carrier_site s ON s.id=r.site_id AND s.code=r.station_code
                               WHERE r.id=a.receipt_id AND r.courier_id=p_actor AND r.environment=p_environment
                                 AND (r.site_id,r.site_version,r.assignment_id,r.assignment_version,r.shipment_id)
                                     =(p_site,a.station_version,a.assignment_id,a.assignment_version,a.shipment_id)
                                 AND (r.attempt_id,r.attempt_version,r.request_id,r.request_revision)
                                     =(a.attempt_id,a.attempt_version,a.request_id,a.request_revision)
                                 AND m.movement_kind='PICKUP_STATION_RECEIVING' AND m.driver_id=p_actor
                                 AND m.environment=p_environment AND m.occurred_at=a.received_at)
                           AND parcels.ids=ARRAY(SELECT i.parcel_id FROM dispatch.pickup_receiving_item i
                               WHERE i.receipt_id=a.receipt_id AND i.movement_id=a.movement_id
                                 AND i.previous_version=1 AND i.current_version=2 ORDER BY i.parcel_id)
                           AND parcels.ids=ARRAY(SELECT m.parcel_id FROM dispatch.custody_movement_item m
                               WHERE m.movement_id=a.movement_id AND m.shipment_id=a.shipment_id
                                 AND m.previous_version=1 AND m.current_version=2 ORDER BY m.parcel_id)
                           AND cardinality(parcels.ids)=(SELECT count(*) FROM dispatch.custody_movement_item m
                                                        WHERE m.movement_id=a.movement_id)
                       END AS verified
                FROM page a
                CROSS JOIN LATERAL (
                    SELECT array_agg(e.parcel_id ORDER BY e.parcel_id) AS ids,
                           bool_and(i.scan_id IS NOT NULL) AS intact,
                           bool_and(c.parcel_id IS NOT NULL AND c.current_holder_kind='COURIER'
                               AND c.current_courier_id IS NOT DISTINCT FROM p_actor AND c.custody_version=1
                               AND c.current_site_code IS NULL AND c.current_movement_id IS NULL) AS in_custody
                    FROM dispatch.pickup_assignment_item e
                    LEFT JOIN dispatch.pickup_attempt_item i ON i.proof_id=a.action_id AND i.parcel_id=e.parcel_id
                    LEFT JOIN dispatch.pilot_custody c ON c.parcel_id=e.parcel_id AND c.shipment_id=a.shipment_id
                      AND c.pickup_proof_id=i.proof_id AND c.pickup_scan_id=i.scan_id
                      AND c.actor_id=p_actor AND c.occurred_at=a.recorded_at
                    WHERE e.entry_id=a.assignment_id
                ) parcels
            )
            SELECT CASE WHEN count(*) FILTER (WHERE verified IS NOT TRUE)=0 THEN jsonb_build_object(
                'items',coalesce(jsonb_agg(jsonb_build_object(
                    'assignmentId',assignment_id,'assignmentVersion',assignment_version,'stationId',station_id,
                    'parcelIds',ids,'collectedAt',recorded_at,'receiptId',receipt_id,'receivedAt',received_at)
                    ORDER BY pos) FILTER (WHERE pos<=page_size),'[]'::jsonb),
                'nextAfter',CASE WHEN count(*)>page_size THEN (array_agg(assignment_id ORDER BY pos))[page_size] END)
                END INTO output FROM checked;
            IF output IS NULL THEN RAISE EXCEPTION 'PICKUP_EVIDENCE_UNAVAILABLE' USING ERRCODE='23514'; END IF;
        END LOOP;
    END IF;

    admission:=dispatch.pickup_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,
                                              p_mode='COMMAND');
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    BEGIN
        CASE p_mode
            WHEN 'COMMAND' THEN
                locator:=(p_input->>'key')::uuid;
                IF locator IS NULL OR locator=zero_id OR p_input<>jsonb_build_object('key',locator)
                THEN RAISE EXCEPTION 'INVALID_KEY'; END IF;
            WHEN 'DETAIL','RECEIPT' THEN
                locator:=(p_input->>'proofId')::uuid;
                IF locator IS NULL OR locator=zero_id OR p_input<>jsonb_build_object('proofId',locator)
                THEN RAISE EXCEPTION 'INVALID_PROOF'; END IF;
            WHEN 'LIST' THEN
                locator:=(p_input->>'after')::uuid;
                page_size:=(p_input->>'limit')::integer;
                IF locator=zero_id OR page_size IS NULL OR page_size NOT BETWEEN 1 AND 50
                  OR p_input<>jsonb_build_object('after',locator,'limit',page_size)
                THEN RAISE EXCEPTION 'INVALID_PAGE'; END IF;
            ELSE RAISE EXCEPTION 'INVALID_MODE';
        END CASE;
    EXCEPTION WHEN invalid_text_representation OR numeric_value_out_of_range OR raise_exception THEN
        RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
    END;

    IF p_mode='COMMAND' THEN
        -- A key used by another Station operation cannot become a verified miss.
        SELECT * INTO command_row FROM dispatch.station_command_receipt
         WHERE actor_id=p_actor AND site_id=p_site AND operation_key=locator;
        IF NOT FOUND THEN
            output:=jsonb_build_object('state','ABSENT','key',locator);
        ELSIF command_row.environment=p_environment
          AND command_row.operation IN ('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM')
          AND command_row.permission='PICKUP_RECEIVING_CONFIRM'
          AND command_row.result->>'operation'=command_row.operation
          AND command_row.result->>'key'=locator::text
          AND command_row.result#>>'{target,actorId}'=p_actor::text
          AND command_row.result#>>'{target,station,id}'=p_site::text
          AND command_row.result#>>'{target,proofId}'=command_row.target_id::text
          AND EXISTS(SELECT FROM dispatch.station_command_audit a
                     WHERE a.id=command_row.audit_id AND a.actor_id=p_actor AND a.site_id=p_site
                       AND a.operation_key=locator AND a.operation=command_row.operation
                       AND a.target_id=command_row.target_id AND a.input_digest=command_row.input_digest)
        THEN output:=command_row.result;
        ELSE RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
    ELSIF p_mode='RECEIPT' THEN
        SELECT jsonb_build_object('receiptId',r.id,'proofId',r.proof_id,'shipmentId',r.shipment_id,
               'stationVersion',r.site_version,'confirmedAt',r.occurred_at,'parcelCount',count(i.parcel_id))
          INTO output FROM dispatch.pickup_receiving_receipt r
          JOIN dispatch.pickup_receiving_item i ON i.receipt_id=r.id
         WHERE r.proof_id=locator AND r.site_id=p_site AND r.environment=p_environment
         GROUP BY r.id;
    ELSE
        -- The queue is discovery only. The caller must relock every source before mutation.
        -- A proof in the current transaction has not been handed off by the Courier yet.
        WITH available AS (
            SELECT p.action_id AS proof_id,p.attempt_id,p.attempt_version,p.courier_id,p.recorded_at,
                   d.request_id,d.request_revision,d.assignment_id,d.assignment_version,d.station_version,
                   d.shipment_id
            FROM dispatch.pickup_assignment d JOIN dispatch.pickup_attempt p
              ON (p.assignment_id,p.assignment_version)=(d.assignment_id,d.assignment_version)
            JOIN dispatch.carrier_site_version v ON v.site_id=d.station_id AND v.version=d.station_version
              AND v.environment=p_environment
            WHERE d.kind='ASSIGN' AND d.station_id=p_site AND p.kind='COLLECT' AND p.received
              AND p.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
              AND (p_mode='DETAIL' AND p.action_id=locator
                   OR p_mode='LIST' AND (locator IS NULL OR p.action_id>locator))
              AND NOT EXISTS(SELECT FROM dispatch.pickup_receiving_receipt r WHERE r.proof_id=p.action_id)
            ORDER BY p.action_id LIMIT CASE WHEN p_mode='DETAIL' THEN 1 ELSE page_size+1 END
        ), rows AS (
            SELECT a.proof_id, row_number() OVER (ORDER BY a.proof_id) AS pos,
                jsonb_build_object('proofId',a.proof_id,'attemptId',a.attempt_id,
                    'attemptVersion',a.attempt_version,'assignmentId',a.assignment_id,
                    'assignmentVersion',a.assignment_version,'requestId',a.request_id,
                    'requestVersion',a.request_revision,'stationVersion',a.station_version,
                    'shipmentId',a.shipment_id,'courierId',a.courier_id,'recordedAt',a.recorded_at,
                    'expected',count(i.parcel_id),'scanned',count(s.id)) ||
                CASE WHEN p_mode='DETAIL' THEN jsonb_build_object('parcels',
                    jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'scanId',s.id,'observedAt',s.observed_at)
                              ORDER BY i.parcel_id))
                ELSE '{}'::jsonb END AS item
            FROM available a JOIN dispatch.pickup_attempt_item i ON i.proof_id=a.proof_id
            LEFT JOIN dispatch.pickup_receiving_scan s ON s.proof_id=a.proof_id AND s.parcel_id=i.parcel_id
                AND s.actor_id=p_actor AND s.site_id=p_site AND s.site_version=a.station_version
                AND s.label_sha256=i.label_sha256 AND s.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
            GROUP BY a.proof_id,a.attempt_id,a.attempt_version,a.assignment_id,a.assignment_version,
                     a.request_id,a.request_revision,a.station_version,a.shipment_id,a.courier_id,a.recorded_at
        )
        SELECT CASE WHEN p_mode='DETAIL' THEN (jsonb_agg(item)->0)
                    ELSE jsonb_build_object('items',coalesce(jsonb_agg(item ORDER BY pos)
                                FILTER(WHERE pos<=page_size),'[]'::jsonb),
                         'nextAfter',CASE WHEN count(*)>page_size THEN (array_agg(proof_id ORDER BY pos))[page_size] END)
               END INTO output FROM rows;
    END IF;
    IF admission IS DISTINCT FROM dispatch.pickup_receiving_admit(
        p_actor,p_session,p_auth,p_environment,p_site,p_mode='COMMAND')
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    IF output IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514'; END IF;
    RETURN output;
END $$;
REVOKE ALL ON FUNCTION dispatch.pickup_receiving_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.pickup_receiving_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";

-- L011 LOCAL/TEST. Source assembly after storage, scope and read only. No target activation.

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM',
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM','LINEHAUL_INCIDENT_REPORT','LINEHAUL_INCIDENT_HANDLE','LINEHAUL_REROUTE_APPROVE',
 'PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM'));


ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_CONFIRM'));


ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_operation_permission;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_operation_permission CHECK(
 (operation='SORT_CONFIRM' AND permission='STATION_SORT_WRITE') OR
 (operation IN('MANIFEST_CREATE','MANIFEST_REPLACE') AND permission='STATION_MANIFEST_WRITE') OR
 (operation='MANIFEST_SEAL' AND permission='STATION_MANIFEST_SEAL') OR
 (operation IN('TRIP_CREATE','TRIP_REASSIGN') AND permission='TRANSFER_PREPARE') OR
 (operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM') AND permission='TRANSFER_HANDOVER') OR
 (operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM') AND permission='LINEHAUL_HANDOVER') OR
 (operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') AND permission='LINEHAUL_TRANSPORT') OR
 (operation IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') AND permission='RECEIVING_CONFIRM') OR
 (operation IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM') AND permission='DELIVERY_RELEASE') OR
 (operation IN('RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') AND permission='DELIVERY_LOAD_CONFIRM') OR
 (operation='LINEHAUL_INCIDENT_REPORT' AND permission='LINEHAUL_INCIDENT_REPORT') OR
 (operation='LINEHAUL_INCIDENT_HANDLE' AND permission='TRANSFER_INCIDENT_HANDLE') OR(operation='LINEHAUL_REROUTE_APPROVE' AND permission='TRANSFER_REROUTE') OR
 (operation IN('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM') AND permission='PICKUP_RECEIVING_CONFIRM'));

-- L011. Project PickupReceivingHistory.Entry from immutable observations only.
-- Never re-resolve the current holder when replaying a committed response.
CREATE FUNCTION dispatch.pickup_station_entry(p_actor uuid,p_site uuid,p_key uuid,p_operation text,p_proof uuid)
RETURNS jsonb LANGUAGE plpgsql SET search_path=pg_catalog SET timezone='UTC' AS $$
DECLARE
    a dispatch.pickup_assignment;
    p dispatch.pickup_attempt;
    r dispatch.pickup_receiving_receipt;
    receiving jsonb;
    handoff jsonb;
    booked jsonb;
    collected jsonb;
    scans jsonb;
    items jsonb;
    receipt jsonb;
BEGIN
    SELECT * INTO STRICT p FROM dispatch.pickup_attempt
    WHERE action_id=p_proof AND kind='COLLECT' AND received;
    SELECT * INTO STRICT a FROM dispatch.pickup_assignment
    WHERE assignment_id=p.assignment_id AND assignment_version=p.assignment_version AND station_id=p_site;
    receiving:=jsonb_build_object('proofId',p_proof,'stationId',p_site,'actorId',p_actor);
    handoff:=jsonb_build_object('request',jsonb_build_object('id',a.request_id,'version',a.request_revision),
             'assignment',jsonb_build_object('id',a.assignment_id,'version',a.assignment_version),
             'shipmentId',a.shipment_id,'courierId',p.courier_id,'receivingStationId',p_site);
    SELECT jsonb_agg(jsonb_build_object('parcelId',parcel_id,'shipmentId',shipment_id) ORDER BY parcel_id)
      INTO booked FROM dispatch.pickup_assignment_item WHERE entry_id=a.entry_id;
    SELECT jsonb_agg(jsonb_build_object('parcel',jsonb_build_object('parcelId',parcel_id,'shipmentId',shipment_id),
             'courierId',p.courier_id,'custodyVersion',1) ORDER BY parcel_id)
      INTO collected FROM dispatch.pickup_attempt_item WHERE proof_id=p_proof;
    IF booked IS NULL OR collected IS NULL OR jsonb_array_length(booked)<>jsonb_array_length(collected)
    THEN RAISE EXCEPTION 'PICKUP_PROOF_REQUIRED' USING ERRCODE='23514'; END IF;

    IF p_operation='PICKUP_RECEIVING_CONFIRM' THEN
        SELECT * INTO STRICT r FROM dispatch.pickup_receiving_receipt
         WHERE actor_id=p_actor AND site_id=p_site AND operation_key=p_key AND proof_id=p_proof;
        SELECT jsonb_agg(jsonb_build_object('scanId',scan_id,
                   'parcel',jsonb_build_object('parcelId',parcel_id,'shipmentId',shipment_id),
                   'previousVersion',previous_version,'currentVersion',current_version) ORDER BY parcel_id)
          INTO items FROM dispatch.pickup_receiving_item WHERE receipt_id=r.id;
        IF items IS NULL OR jsonb_array_length(items)<>jsonb_array_length(booked)
        THEN RAISE EXCEPTION 'PICKUP_STATION_EXACT_SET_REQUIRED' USING ERRCODE='23514'; END IF;
        receipt:=jsonb_build_object('id',r.id,'movementId',r.movement_id,'receiving',receiving,
                 'handoff',handoff,'confirmedAt',r.occurred_at,'items',items);
    ELSIF p_operation IS DISTINCT FROM 'PICKUP_RECEIVING_SCAN' THEN
        RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
    END IF;
    SELECT jsonb_agg(jsonb_build_object('id',s.id,'receiving',receiving,
             'parcel',jsonb_build_object('parcelId',s.parcel_id,'shipmentId',s.shipment_id),
             'observedAt',s.observed_at,'labelSha256',s.label_sha256) ORDER BY s.parcel_id)
    INTO scans FROM dispatch.pickup_receiving_scan s
    WHERE s.proof_id=p_proof AND s.site_id=p_site AND s.actor_id=p_actor AND s.site_version=a.station_version
      AND ((r.id IS NULL AND s.operation_key=p_key)
       OR EXISTS(SELECT FROM dispatch.pickup_receiving_item i WHERE i.receipt_id=r.id AND i.scan_id=s.id));
    IF scans IS NULL OR jsonb_array_length(scans)<>coalesce(jsonb_array_length(items),1)
    THEN RAISE EXCEPTION 'PICKUP_SCAN_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN jsonb_build_object('key',p_key,'operation',p_operation,
        'target',jsonb_build_object('actorId',p_actor,'station',jsonb_build_object('id',p_site,'version',a.station_version),
           'request',handoff->'request','assignment',handoff->'assignment','proofId',p_proof,
           'attempt',jsonb_build_object('id',p.attempt_id,'version',p.attempt_version)),
        'proofCommittedAt',p.recorded_at,
        'proof',jsonb_build_object('proofId',p_proof,'handoff',handoff,'parcels',collected),
        'booked',booked,'scans',scans,'receipt',receipt,
        'tracking',CASE WHEN r.id IS NOT NULL THEN jsonb_build_object(
            'eventId',r.tracking_event_id,'shipmentId',r.shipment_id,'stationCode',r.station_code,
            'actorId',r.actor_id,'environment',r.environment,'occurredAt',r.occurred_at) END);
END $$;
REVOKE ALL ON FUNCTION dispatch.pickup_station_entry(uuid,uuid,uuid,text,uuid) FROM PUBLIC,"${runtimeRole}";

-- Orders supplies the generated Pickup-only event key and reciprocal constraint.
-- Until both validated bindings exist even a privileged caller cannot confirm a load.
CREATE FUNCTION dispatch.pickup_tracking_bound() RETURNS boolean
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT EXISTS (
   SELECT FROM pg_constraint back_link
    JOIN pg_constraint forward_link ON forward_link.conrelid=back_link.confrelid
                                  AND forward_link.confrelid=back_link.conrelid
    JOIN pg_attribute generated_key ON generated_key.attrelid=back_link.confrelid
                                  AND generated_key.attnum=back_link.confkey[1]
   WHERE back_link.contype='f' AND back_link.convalidated AND back_link.condeferrable
     AND back_link.condeferred AND forward_link.contype='f' AND forward_link.convalidated
     AND back_link.conrelid='dispatch.pickup_receiving_receipt'::regclass
     AND back_link.confrelid='orders.pilot_tracking_event'::regclass
     AND generated_key.attgenerated IN ('s','v') AND generated_key.atttypid='uuid'::regtype
     AND (SELECT array_agg(attname::text ORDER BY pos) FROM unnest(back_link.conkey) WITH ORDINALITY k(num,pos)
          JOIN pg_attribute ON attrelid=back_link.conrelid AND attnum=k.num)
          =ARRAY['tracking_event_id','shipment_id']
     AND (SELECT array_agg(attname::text ORDER BY pos) FROM unnest(back_link.confkey) WITH ORDINALITY k(num,pos)
          JOIN pg_attribute ON attrelid=back_link.confrelid AND attnum=k.num)
          =ARRAY[generated_key.attname::text,'shipment_id']
     AND (SELECT array_agg(attname::text ORDER BY pos) FROM unnest(forward_link.conkey) WITH ORDINALITY k(num,pos)
          JOIN pg_attribute ON attrelid=forward_link.conrelid AND attnum=k.num)
          =ARRAY[generated_key.attname::text,'shipment_id','station_code','actor_id','environment','occurred_at']
     AND (SELECT array_agg(attname::text ORDER BY pos) FROM unnest(forward_link.confkey) WITH ORDINALITY k(num,pos)
          JOIN pg_attribute ON attrelid=forward_link.confrelid AND attnum=k.num)
          =ARRAY['tracking_event_id','shipment_id','station_code','actor_id','environment','occurred_at']
 )
$$;
REVOKE ALL ON FUNCTION dispatch.pickup_tracking_bound() FROM PUBLIC,"${runtimeRole}";

CREATE OR REPLACE FUNCTION dispatch.check_station_command_completion() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;r dispatch.station_manifest_revision;items JSONB;ref JSONB;BEGIN
 IF NEW.operation IN ('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM') THEN
  IF NEW.permission IS DISTINCT FROM 'PICKUP_RECEIVING_CONFIRM'
    OR NEW.facts->'admission' IS DISTINCT FROM dispatch.pickup_receiving_admit(
      NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,TRUE)
    OR NEW.input_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array(
      'PICKUP_STATION_1',NEW.actor_id,NEW.site_id,NEW.environment,NEW.operation,NEW.facts->'command')::text,'UTF8'))
    OR NEW.result IS DISTINCT FROM dispatch.pickup_station_entry(
      NEW.actor_id,NEW.site_id,NEW.operation_key,NEW.operation,NEW.target_id)
    OR NOT EXISTS(SELECT FROM dispatch.station_command_audit a WHERE a.id=NEW.audit_id
      AND (a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,
           a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
        =(NEW.actor_id,NEW.site_id,NEW.operation_key,NEW.session_id,NEW.security_version,NEW.request_id,
           NEW.operation,NEW.target_id,NEW.result_version,NEW.input_digest,NEW.created_at))
  THEN RAISE EXCEPTION 'PICKUP_COMMAND_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
  IF NEW.operation='PICKUP_RECEIVING_SCAN' THEN
    IF NOT EXISTS(SELECT FROM dispatch.pickup_receiving_scan s WHERE s.operation_key=NEW.operation_key
       AND s.actor_id=NEW.actor_id AND s.site_id=NEW.site_id AND s.proof_id=NEW.target_id
       AND s.observed_at=NEW.created_at AND s.xmin=pg_current_xact_id()::xid)
    THEN RAISE EXCEPTION 'PICKUP_SCAN_REQUIRED' USING ERRCODE='23514'; END IF;
  ELSIF NOT dispatch.pickup_tracking_bound() OR NOT EXISTS(
       SELECT FROM dispatch.pickup_receiving_receipt pr WHERE pr.operation_key=NEW.operation_key
        AND pr.actor_id=NEW.actor_id AND pr.site_id=NEW.site_id AND pr.proof_id=NEW.target_id
        AND pr.occurred_at=NEW.created_at AND pr.xmin=pg_current_xact_id()::xid)
  THEN RAISE EXCEPTION 'PICKUP_STATION_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
  RETURN NULL;
 END IF;
 IF NEW.operation='LINEHAUL_REROUTE_APPROVE' THEN PERFORM dispatch.linehaul_reroute_complete(NEW);RETURN NULL;END IF;
 IF NEW.operation='LINEHAUL_INCIDENT_HANDLE' THEN PERFORM dispatch.linehaul_incident_case_complete(NEW);RETURN NULL;END IF;
 IF NEW.operation='LINEHAUL_INCIDENT_REPORT' THEN PERFORM dispatch.linehaul_incident_complete(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') THEN PERFORM dispatch.station_release_complete_command(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') THEN PERFORM dispatch.linehaul_complete_transport(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') THEN PERFORM dispatch.linehaul_complete_receiving(NEW);RETURN NULL;END IF;
 IF NEW.operation LIKE 'HANDOVER_%' THEN PERFORM dispatch.linehaul_complete_handover(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('TRIP_CREATE','TRIP_REASSIGN') THEN PERFORM dispatch.linehaul_complete_command(NEW);RETURN NULL;END IF;
 PERFORM dispatch.station_require_authority(NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,NEW.permission);
 IF NEW.operation='SORT_CONFIRM' THEN
  PERFORM dispatch.station_require_sort_facts(NEW.site_id,NEW.environment,NEW.facts);
  IF NOT EXISTS(SELECT 1 FROM dispatch.station_sort_decision d WHERE d.id=NEW.target_id AND d.site_id=NEW.site_id AND d.actor_id=NEW.actor_id AND d.operation_key=NEW.operation_key AND d.version=NEW.result_version AND d.facts=NEW.facts AND d.decided_at=NEW.created_at) THEN RAISE EXCEPTION 'SORT_DECISION_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 ELSE
  PERFORM dispatch.station_require_coverage_window(NEW.facts->'coverage');
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=NEW.target_id AND site_id=NEW.site_id;
  SELECT * INTO r FROM dispatch.station_manifest_revision WHERE manifest_id=NEW.target_id AND version=NEW.result_version;
  IF m.id IS NULL OR r.id IS NULL OR r.actor_id<>NEW.actor_id OR r.operation_key<>NEW.operation_key OR r.recorded_at<>NEW.created_at OR m.revision_id<>r.id OR m.version<>r.version OR m.state<>r.state OR m.route<>r.route THEN RAISE EXCEPTION 'MANIFEST_REVISION_REQUIRED' USING ERRCODE='23514';END IF;
  ref:=dispatch.station_manifest_reference(NEW.facts->'route');
  IF NOT dispatch.station_manifest_same_route(dispatch.station_manifest_route(NEW.site_id,NEW.environment,ref),r.route) THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
  SELECT coalesce(jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'decisionId',i.decision_id,'decisionVersion',i.decision_version,'handlingVersion',i.handling_version) ORDER BY i.parcel_id),'[]'::JSONB) INTO items FROM dispatch.station_manifest_item i WHERE i.revision_id=r.id;
  PERFORM dispatch.station_require_manifest_items(NEW.site_id,NEW.environment,r.route,items,NEW.facts->'items');
  IF EXISTS(SELECT 1 FROM dispatch.station_manifest_item i LEFT JOIN dispatch.station_parcel_allocation a ON a.parcel_id=i.parcel_id WHERE i.revision_id=r.id AND(a.parcel_id IS NULL OR a.manifest_id<>m.id OR a.site_id<>m.site_id OR a.decision_id<>i.decision_id OR a.decision_version<>i.decision_version OR a.state<>m.state))
   OR(SELECT count(*) FROM dispatch.station_parcel_allocation a WHERE a.manifest_id=m.id)<>jsonb_array_length(items)
   OR NEW.result->'manifest' IS DISTINCT FROM dispatch.station_manifest_json(m.id,r.id) THEN RAISE EXCEPTION 'MANIFEST_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
  IF(NEW.operation='MANIFEST_SEAL')<>(r.state='SEALED') OR(r.state='SEALED' AND(jsonb_array_length(items)=0 OR NOT EXISTS(SELECT 1 FROM dispatch.station_manifest_seal s WHERE s.manifest_id=m.id AND s.revision_id=r.id AND s.manifest_version=r.version AND s.actor_id=NEW.actor_id AND s.operation_key=NEW.operation_key AND s.sealed_at=NEW.created_at))) THEN RAISE EXCEPTION 'MANIFEST_SEAL_REQUIRED' USING ERRCODE='23514';END IF;
 END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit a WHERE a.id=NEW.audit_id AND ROW(a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at) IS NOT DISTINCT FROM ROW(NEW.actor_id,NEW.site_id,NEW.operation_key,NEW.session_id,NEW.security_version,NEW.request_id,NEW.operation,NEW.target_id,NEW.result_version,NEW.input_digest,NEW.created_at)) THEN RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;RETURN NULL;
END $$;

-- The workflow must hold CHANGE before it observes Orders and before locking
-- any parcel. Re-check the exact persisted selection; never accept actor, time,
-- recipient or owner facts in the caller's JSON.
CREATE FUNCTION dispatch.pickup_receiving_command(
    p_actor uuid,p_session uuid,p_auth bigint,p_request uuid,p_environment text,p_site uuid,
    p_key uuid,p_operation text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    prior dispatch.station_command_receipt;
    a dispatch.pickup_assignment;
    p dispatch.pickup_attempt;
    proof uuid;
    parcel uuid;
    selected uuid[];
    expected uuid[];
    identified jsonb;
    result_entry jsonb;
    digest bytea;
    stamp timestamptz;
    receipt_id uuid:=gen_random_uuid();
    movement uuid:=gen_random_uuid();
    audit_id uuid:=gen_random_uuid();
    zero_id constant uuid:='00000000-0000-0000-0000-000000000000';
    affected integer;
BEGIN
    admission:=dispatch.pickup_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,TRUE);
    IF p_request IS NULL OR p_request=zero_id OR p_key IS NULL OR p_key=zero_id
       OR p_operation IS NULL OR p_operation NOT IN ('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM')
       OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    digest:=sha256(convert_to(jsonb_build_array('PICKUP_STATION_1',p_actor,p_site,p_environment,p_operation,p_input)::text,'UTF8'));
    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.station_command_receipt/v1:'||
            p_actor::text||':'||p_site::text||':'||p_key::text,0));
    SELECT * INTO prior FROM dispatch.station_command_receipt
      WHERE actor_id=p_actor AND site_id=p_site AND operation_key=p_key;
    IF FOUND THEN
        IF prior.input_digest IS DISTINCT FROM digest OR prior.operation<>p_operation OR prior.environment<>p_environment
        THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
        result_entry:=dispatch.pickup_receiving_read(p_actor,p_session,p_auth,p_environment,p_site,'COMMAND',
                                                     jsonb_build_object('key',p_key));
        IF admission IS DISTINCT FROM dispatch.pickup_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,TRUE)
        THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
        -- The receipt stays immutable. A retry never asks Orders for another event.
        RETURN jsonb_build_object('replayed',true,'entry',result_entry);
    END IF;
    BEGIN
        proof:=(p_input->>'proofId')::uuid;
        IF proof IS NULL OR proof=zero_id THEN RAISE EXCEPTION 'INVALID_PROOF'; END IF;
        IF p_operation='PICKUP_RECEIVING_SCAN' THEN
            parcel:=(p_input#>>'{parcel,parcelId}')::uuid;
            IF parcel IS NULL OR parcel=zero_id OR jsonb_typeof(p_input->'labelSha256') IS DISTINCT FROM 'string'
              OR p_input->>'labelSha256' !~ '^[0-9a-f]{64}$' THEN RAISE EXCEPTION 'INVALID_SCAN'; END IF;
        ELSE
            IF jsonb_typeof(p_input->'scanIds') IS DISTINCT FROM 'array'
            THEN RAISE EXCEPTION 'INVALID_SCANS'; END IF;
            SELECT array_agg(id::uuid ORDER BY id::uuid) INTO selected FROM jsonb_array_elements_text(p_input->'scanIds') v(id);
            IF selected IS NULL OR array_position(selected,NULL) IS NOT NULL OR zero_id=ANY(selected)
              OR cardinality(selected)<>(SELECT count(DISTINCT x) FROM unnest(selected) v(x))
            THEN RAISE EXCEPTION 'INVALID_SCANS'; END IF;
        END IF;
    EXCEPTION WHEN invalid_text_representation OR raise_exception THEN
        RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
    END;
    a:=dispatch.require_pickup_station_proof(proof,p_site,(admission->>'stationVersion')::bigint,p_actor);
    SELECT * INTO STRICT p FROM dispatch.pickup_attempt WHERE action_id=proof;
    identified:=jsonb_build_object('request',jsonb_build_object('id',a.request_id,'version',a.request_revision),
        'assignment',jsonb_build_object('id',a.assignment_id,'version',a.assignment_version),
        'attempt',jsonb_build_object('id',p.attempt_id,'version',p.attempt_version),
        'proofId',proof,'stationVersion',a.station_version);
    IF p_operation='PICKUP_RECEIVING_SCAN' THEN
        identified:=identified||jsonb_build_object('parcel',jsonb_build_object('parcelId',parcel,'shipmentId',a.shipment_id),
                                                    'labelSha256',p_input->>'labelSha256');
    ELSE
        identified:=identified||jsonb_build_object('scanIds',p_input->'scanIds');
    END IF;
    IF identified IS DISTINCT FROM p_input THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514'; END IF;
    stamp:=clock_timestamp();
    IF p_operation='PICKUP_RECEIVING_SCAN' THEN
        INSERT INTO dispatch.pickup_receiving_scan(id,actor_id,site_id,site_version,operation_key,
            proof_id,assignment_id,assignment_version,shipment_id,parcel_id,label_sha256,observed_at)
        VALUES(gen_random_uuid(),p_actor,p_site,a.station_version,p_key,
            proof,a.assignment_id,a.assignment_version,a.shipment_id,parcel,p_input->>'labelSha256',stamp);
    ELSE
        SELECT array_agg(s.id ORDER BY s.id) INTO expected
        FROM dispatch.pickup_receiving_scan s WHERE s.actor_id=p_actor AND s.site_id=p_site
          AND s.site_version=a.station_version AND s.proof_id=proof AND s.xmin<>pg_current_xact_id()::xid;
        IF expected IS DISTINCT FROM selected
          OR cardinality(expected)<>(SELECT count(*) FROM dispatch.pickup_attempt_item WHERE proof_id=proof)
        THEN RAISE EXCEPTION 'PICKUP_STATION_EXACT_SET_REQUIRED' USING ERRCODE='23514'; END IF;
        IF NOT dispatch.pickup_tracking_bound()
        THEN RAISE EXCEPTION 'PICKUP_TRACKING_UNAVAILABLE' USING ERRCODE='23514'; END IF;
        INSERT INTO dispatch.pickup_receiving_receipt(id,proof_id,attempt_id,attempt_version,request_id,request_revision,
            assignment_id,assignment_version,shipment_id,courier_id,actor_id,site_id,site_version,station_code,
            environment,operation_key,occurred_at,movement_id,tracking_event_id)
        SELECT receipt_id,proof,p.attempt_id,p.attempt_version,a.request_id,a.request_revision,
            a.assignment_id,a.assignment_version,a.shipment_id,p.courier_id,p_actor,p_site,a.station_version,s.code,
            p_environment,p_key,stamp,movement,gen_random_uuid() FROM dispatch.carrier_site s WHERE s.id=p_site;
        INSERT INTO dispatch.custody_movement(id,movement_kind,driver_id,environment,occurred_at,pickup_receipt_id)
            VALUES(movement,'PICKUP_STATION_RECEIVING',p.courier_id,p_environment,stamp,receipt_id);
        INSERT INTO dispatch.custody_movement_item(movement_id,parcel_id,shipment_id,previous_version,current_version)
            SELECT movement,i.parcel_id,i.shipment_id,1,2 FROM dispatch.pickup_attempt_item i WHERE i.proof_id=proof;
        INSERT INTO dispatch.pickup_receiving_item(receipt_id,movement_id,proof_id,parcel_id,shipment_id,scan_id,
            actor_id,site_id,site_version,previous_version,current_version)
            SELECT receipt_id,movement,proof,s.parcel_id,a.shipment_id,s.id,p_actor,p_site,a.station_version,1,2
            FROM dispatch.pickup_receiving_scan s WHERE s.id=ANY(expected);
        UPDATE dispatch.pilot_custody c SET current_holder_kind='SITE',current_site_code=c.station_code,
            current_courier_id=NULL,current_movement_id=movement,custody_version=2
        WHERE c.pickup_proof_id=proof AND c.custody_version=1 AND c.current_courier_id=p.courier_id
          AND c.current_holder_kind='COURIER' AND c.shipment_id=a.shipment_id;
        GET DIAGNOSTICS affected=ROW_COUNT;
        IF affected<>cardinality(expected) THEN RAISE EXCEPTION 'PICKUP_CUSTODY_CHANGED' USING ERRCODE='23514'; END IF;
    END IF;
    result_entry:=dispatch.pickup_station_entry(p_actor,p_site,p_key,p_operation,proof);
    INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_request,p_environment,
        p_operation,'PICKUP_RECEIVING_CONFIRM',digest,proof,p.attempt_version,result_entry,
        jsonb_build_object('command',identified,'admission',admission),audit_id,stamp);
    INSERT INTO dispatch.station_command_audit VALUES(audit_id,p_actor,p_site,p_key,p_session,p_auth,p_request,
        p_operation,proof,p.attempt_version,digest,stamp);
    IF admission IS DISTINCT FROM dispatch.pickup_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,TRUE)
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN jsonb_build_object('replayed',false,'entry',result_entry);
END $$;
REVOKE ALL ON FUNCTION dispatch.pickup_receiving_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.pickup_receiving_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    TO "${runtimeRole}";

-- CUR-05 LOCAL/TEST fragment. Assemble with L011 private-storage after V89, outside live Flyway.
-- V21 granted whole-table access. Keep reads of the 12 legacy columns and only Intake inputs for writes.
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM pg_namespace n JOIN pg_roles r ON r.oid=n.nspowner
        JOIN pg_class c ON c.relnamespace=n.oid AND c.relowner=r.oid
        JOIN pg_proc p ON p.proowner=r.oid
        WHERE n.nspname='dispatch' AND r.rolname=current_user AND NOT r.rolcanlogin
          AND NOT (r.rolsuper OR r.rolcreaterole OR r.rolcreatedb OR r.rolreplication OR r.rolbypassrls)
          AND NOT pg_has_role('${runtimeRole}',r.oid,'MEMBER')
          AND c.oid='dispatch.pilot_custody'::regclass
          AND has_table_privilege('${runtimeRole}',c.oid,'SELECT')
          AND has_table_privilege('${runtimeRole}',c.oid,'INSERT')
          AND p.oid='dispatch.require_pickup_load()'::regprocedure
          AND p.proconfig=ARRAY['search_path=pg_catalog']
          AND NOT EXISTS (SELECT FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a
                          WHERE a.grantee<>p.proowner AND a.privilege_type='EXECUTE')
    ) THEN RAISE EXCEPTION 'PICKUP_PRIVATE_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
END $$;

REVOKE SELECT,INSERT ON dispatch.pilot_custody FROM "${runtimeRole}";
GRANT SELECT (acceptance_id,parcel_id,scan_id,shipment_id,station_code,actor_id,occurred_at,
              current_holder_kind,current_site_code,current_courier_id,custody_version,current_movement_id),
      INSERT (acceptance_id,parcel_id,scan_id,shipment_id,station_code,actor_id,occurred_at)
    ON dispatch.pilot_custody TO "${runtimeRole}";

-- Preserve V89's exact deferred check, including the private proof FK and v1 at commit.
-- The function is trigger-only. Its original owner, locked search_path, body and ACL are retained.
ALTER FUNCTION dispatch.require_pickup_load() SECURITY DEFINER;

CREATE FUNCTION dispatch.initialize_pickup_holders() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    expected bigint;
    written bigint;
    item uuid;
BEGIN
    IF TG_OP<>'INSERT' OR TG_RELID<>'dispatch.pickup_attempt_item'::regclass
       OR NEW.proof_id IS NULL OR NEW.proof_id<>NEW.action_id THEN
        RAISE EXCEPTION 'PICKUP_COLLECTION_REQUIRED' USING ERRCODE='23514';
    END IF;

    -- V89 has taken the request CHANGE lock. The immutable load has one item per Parcel.
    -- For a batched insert several AFTER callbacks may already see the complete set.
    IF EXISTS (SELECT FROM dispatch.pilot_custody WHERE pickup_proof_id=NEW.proof_id) THEN
        RETURN NULL;
    END IF;
    SELECT count(*) INTO expected FROM dispatch.pickup_assignment_item WHERE entry_id=NEW.assignment_id;
    IF expected=0 OR expected<>(SELECT count(*) FROM orders.pilot_parcel WHERE shipment_id=NEW.shipment_id) THEN
        RAISE EXCEPTION 'PICKUP_EXACT_LOAD_REQUIRED' USING ERRCODE='23514';
    END IF;
    IF (SELECT count(*) FROM dispatch.pickup_attempt_item WHERE proof_id=NEW.proof_id)<>expected THEN
        RETURN NULL; -- still incomplete. V89 rejects an incomplete transaction at commit.
    END IF;
    FOR item IN SELECT parcel_id FROM dispatch.pickup_assignment_item
                WHERE entry_id=NEW.assignment_id ORDER BY parcel_id
    LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment_revision/v1:'||item::text,0));
    END LOOP;

    -- Only a previously committed assignment and previously committed scans can become a proof.
    -- The V89/V90 current-holder guard independently checks each proof item and projects Courier v1.
    INSERT INTO dispatch.pilot_custody
        (parcel_id,shipment_id,station_code,actor_id,occurred_at,pickup_proof_id,pickup_scan_id)
    SELECT i.parcel_id,i.shipment_id,s.code,a.courier_id,a.recorded_at,a.action_id,i.scan_id
      FROM dispatch.pickup_attempt a
      JOIN dispatch.pickup_assignment d ON d.assignment_id=a.assignment_id AND d.assignment_version=a.assignment_version
      JOIN dispatch.carrier_site s ON s.id=d.station_id AND s.type='STATION'
      JOIN dispatch.pickup_attempt_item i ON i.proof_id=a.action_id AND i.action_id=a.action_id
      JOIN dispatch.pickup_attempt scan ON scan.action_id=i.scan_id AND scan.kind='SCAN'
      JOIN dispatch.pickup_attempt_item src ON src.action_id=scan.action_id AND src.proof_id IS NULL
             AND src.parcel_id=i.parcel_id AND src.label_sha256=i.label_sha256
     WHERE a.action_id=NEW.proof_id AND a.kind='COLLECT' AND a.received AND d.kind='ASSIGN'
       AND a.xmin=pg_current_xact_id()::xid AND i.xmin=pg_current_xact_id()::xid
       AND d.xmin<>pg_current_xact_id()::xid AND scan.xmin<>pg_current_xact_id()::xid
       AND src.xmin<>pg_current_xact_id()::xid AND scan.recorded_at<=a.recorded_at
       AND (scan.assignment_id,scan.assignment_version,scan.attempt_id,scan.attempt_version,scan.courier_id,scan.shipment_id)
          =(a.assignment_id,a.assignment_version,a.attempt_id,a.attempt_version,a.courier_id,a.shipment_id)
     ORDER BY i.parcel_id;
    GET DIAGNOSTICS written=ROW_COUNT;
    IF written<>expected THEN
        RAISE EXCEPTION 'PICKUP_COMMITTED_SCANS_REQUIRED' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.initialize_pickup_holders() FROM PUBLIC,"${runtimeRole}";
CREATE TRIGGER pickup_initialize_holders AFTER INSERT ON dispatch.pickup_attempt_item
    FOR EACH ROW WHEN (NEW.proof_id IS NOT NULL) EXECUTE FUNCTION dispatch.initialize_pickup_holders();

DO $$
BEGIN
    IF has_table_privilege('${runtimeRole}','dispatch.pilot_custody','SELECT,INSERT,UPDATE,DELETE,TRUNCATE,TRIGGER,REFERENCES')
       OR has_column_privilege('${runtimeRole}','dispatch.pilot_custody','pickup_proof_id','SELECT,INSERT,UPDATE,REFERENCES')
       OR has_column_privilege('${runtimeRole}','dispatch.pilot_custody','pickup_scan_id','SELECT,INSERT,UPDATE,REFERENCES')
       OR has_function_privilege('${runtimeRole}','dispatch.initialize_pickup_holders()','EXECUTE')
       OR has_function_privilege('${runtimeRole}','dispatch.require_pickup_load()','EXECUTE') THEN
        RAISE EXCEPTION 'PICKUP_PRIVATE_ACL_REQUIRED' USING ERRCODE='42501';
    END IF;
END $$;

-- L011 / Orders. Assemble once at the end of V90, after Dispatch and CUR-05.
-- No receipt reads by runtime. Only the already visible event UUID can appear here.
ALTER TABLE orders.pilot_tracking_event
    ALTER COLUMN source_acceptance_id DROP NOT NULL,
    ADD COLUMN pickup_receiving_event_id uuid GENERATED ALWAYS AS
        (CASE WHEN source_acceptance_id IS NULL THEN id END) STORED,
    ADD CONSTRAINT pickup_tracking_event_key UNIQUE (pickup_receiving_event_id, shipment_id),
    ADD CONSTRAINT pickup_tracking_receipt_fk
        FOREIGN KEY (pickup_receiving_event_id, shipment_id, station_code, actor_id, environment, occurred_at)
        REFERENCES dispatch.pickup_receiving_receipt
            (tracking_event_id, shipment_id, station_code, actor_id, environment, occurred_at);

-- Dispatch inserts its receipt first. Only this direction needs to wait for Orders.
ALTER TABLE dispatch.pickup_receiving_receipt
    ADD CONSTRAINT pickup_receipt_tracking_fk
        FOREIGN KEY (tracking_event_id, shipment_id)
        REFERENCES orders.pilot_tracking_event (pickup_receiving_event_id, shipment_id)
        DEFERRABLE INITIALLY DEFERRED;

-- Retain the existing V21 deferred trigger, V48 Drop-off FK and function ACL.
CREATE OR REPLACE FUNCTION orders.require_complete_pilot_tracking() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path = pg_catalog AS $$
DECLARE
    shipment orders.pilot_shipment;
BEGIN
    SELECT * INTO shipment FROM orders.pilot_shipment WHERE id=NEW.shipment_id;
    IF shipment.id IS NULL OR shipment.owner_type IS DISTINCT FROM NEW.owner_type
       OR shipment.owner_id IS DISTINCT FROM NEW.owner_id
       OR shipment.organization_id IS DISTINCT FROM NEW.organization_id
       OR shipment.facility_id IS DISTINCT FROM NEW.facility_id
       OR NOT (shipment.created_at <= NEW.occurred_at)
       OR (SELECT count(*) FROM orders.pilot_parcel_event WHERE event_id=NEW.id)
            <> (SELECT count(*) FROM orders.pilot_parcel WHERE shipment_id=NEW.shipment_id)
       OR EXISTS (SELECT FROM orders.pilot_parcel_event p
                  WHERE p.event_id=NEW.id AND p.occurred_at<>NEW.occurred_at)
    THEN RAISE EXCEPTION 'ALL_PILOT_PARCEL_EVENTS_REQUIRED' USING ERRCODE='23514'; END IF;

    IF NEW.source_acceptance_id IS NOT NULL THEN
        IF shipment.quote_snapshot ? 'pickupSelection' OR NOT EXISTS (
            SELECT FROM dispatch.pilot_intake_acceptance a
            WHERE a.id=NEW.source_acceptance_id AND a.shipment_id=NEW.shipment_id
              AND a.owner_type=NEW.owner_type AND a.station_code=NEW.station_code
              AND a.actor_id=NEW.actor_id AND a.occurred_at=NEW.occurred_at)
        THEN RAISE EXCEPTION 'ALL_PILOT_PARCEL_EVENTS_REQUIRED' USING ERRCODE='23514'; END IF;
    ELSE
        -- The V88 immutable Quote and original request establish the method.
        -- Dispatch owns the accepted proof, effective revision and actual Station.
        IF NEW.pickup_receiving_event_id IS DISTINCT FROM NEW.id
           OR shipment.booking_state IS DISTINCT FROM 'CONFIRMED'
           OR shipment.quote_snapshot->'pickupSelection'->>'environment' IS DISTINCT FROM NEW.environment
           OR NOT EXISTS (SELECT FROM orders.pilot_parcel WHERE shipment_id=NEW.shipment_id)
           OR NOT EXISTS (
               SELECT FROM orders.pickup_request_revision r
               JOIN pricing.pilot_quote q ON q.id=r.quote_id AND q.consumed_by=r.shipment_id
               WHERE r.shipment_id=NEW.shipment_id AND r.quote_id=shipment.quote_id
                 AND r.revision=1 AND r.operation='BOOK' AND r.recorded_at<=NEW.occurred_at
                 AND q.drop_off_code IS NULL AND q.pickup_selection=shipment.quote_snapshot->'pickupSelection'
                 AND NOT EXISTS (SELECT FROM orders.pickup_request_revision c
                                 WHERE c.request_id=r.request_id AND c.operation='CANCEL'))
        THEN RAISE EXCEPTION 'PICKUP_RECEIVING_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NULL;
END $$;
