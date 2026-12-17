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
