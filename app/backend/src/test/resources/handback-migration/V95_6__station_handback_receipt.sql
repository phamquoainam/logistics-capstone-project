DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- BC-077 TEST. V90 guards retain all existing branches. V95 binds the typed cause by unique movement_id.
ALTER TABLE dispatch.custody_movement
    DROP CONSTRAINT custody_movement_movement_kind_check,
    DROP CONSTRAINT custody_movement_typed_cause,
    ADD CONSTRAINT custody_movement_movement_kind_check CHECK(movement_kind IN
        ('OUTBOUND_HANDOVER','DESTINATION_RECEIVING','STATION_DELIVERY_RELEASE','PICKUP_STATION_RECEIVING','STATION_HANDBACK')),
    ADD CONSTRAINT custody_movement_typed_cause CHECK(
        (((movement_kind='PICKUP_STATION_RECEIVING' AND pickup_receipt_id IS NOT NULL)
          OR (movement_kind='STATION_HANDBACK' AND environment='TEST' AND pickup_receipt_id IS NULL))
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

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM',
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM',
 'LINEHAUL_INCIDENT_REPORT','LINEHAUL_INCIDENT_HANDLE','LINEHAUL_REROUTE_APPROVE',
 'PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM','HANDBACK_COURIER_CONFIRM','HANDBACK_SCAN','HANDBACK_CONFIRM'));

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER',
 'LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM',
 'LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE','PICKUP_RECEIVING_CONFIRM',
 'DELIVERY_HANDBACK_CONFIRM','STATION_HANDBACK_CONFIRM'));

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
 (operation='LINEHAUL_INCIDENT_HANDLE' AND permission='TRANSFER_INCIDENT_HANDLE') OR
 (operation='LINEHAUL_REROUTE_APPROVE' AND permission='TRANSFER_REROUTE') OR
 (operation IN('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM') AND permission='PICKUP_RECEIVING_CONFIRM') OR
 (operation='HANDBACK_COURIER_CONFIRM' AND permission='DELIVERY_HANDBACK_CONFIRM') OR
 (operation IN('HANDBACK_SCAN','HANDBACK_CONFIRM') AND permission='STATION_HANDBACK_CONFIRM'));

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
 IF EXISTS(SELECT FROM dispatch.custody_movement WHERE id=NEW.current_movement_id AND movement_kind='STATION_HANDBACK') THEN
  IF OLD.current_holder_kind IS DISTINCT FROM 'COURIER' OR NEW.current_holder_kind IS DISTINCT FROM 'SITE'
     OR NEW.current_courier_id IS NOT NULL OR NEW.current_site_code IS NULL OR NOT EXISTS(
   SELECT FROM dispatch.station_handback_receipt r
   JOIN dispatch.carrier_site s ON s.id=r.site_id AND s.type='STATION'
   JOIN dispatch.station_handback_item h ON h.receipt_id=r.id
   JOIN orders.handback_request_item q ON q.request_id=r.request_id AND q.parcel_id=h.parcel_id
   JOIN orders.failed_delivery_source f ON f.id=q.source_id AND f.environment='TEST'
   JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.driver_id=r.courier_id AND m.environment='TEST'
   JOIN dispatch.custody_movement_item i ON i.movement_id=m.id AND i.parcel_id=h.parcel_id
   WHERE r.movement_id=NEW.current_movement_id AND s.code=NEW.current_site_code
     AND r.shipment_id=NEW.shipment_id AND r.courier_id=OLD.current_courier_id
     AND f.movement_id=OLD.current_movement_id AND f.custody_version=OLD.custody_version
     AND i.parcel_id=NEW.parcel_id AND i.shipment_id=NEW.shipment_id
     AND i.previous_version=OLD.custody_version AND i.current_version=NEW.custody_version
     AND h.previous_version=i.previous_version AND h.current_version=i.current_version
     AND m.xmin=pg_current_xact_id()::xid AND i.xmin=pg_current_xact_id()::xid
     AND r.xmin=pg_current_xact_id()::xid AND h.xmin=pg_current_xact_id()::xid)
  THEN RAISE EXCEPTION 'STATION_HANDBACK_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
  RETURN NEW;
 END IF;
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
  IF EXISTS(SELECT FROM dispatch.custody_movement m WHERE m.id=movement AND m.movement_kind='STATION_HANDBACK') THEN
   IF NOT EXISTS(
    SELECT FROM dispatch.station_handback_receipt r
    JOIN dispatch.station_command_receipt c ON (c.actor_id,c.site_id,c.operation_key)=(r.clerk_id,r.site_id,r.operation_key)
    JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.driver_id=r.courier_id AND m.environment=c.environment
    WHERE r.movement_id=movement AND c.operation='HANDBACK_CONFIRM' AND c.target_id=r.request_id
      AND r.confirmed_at=m.occurred_at AND c.created_at=m.occurred_at
      AND r.xmin=pg_current_xact_id()::xid AND c.xmin=pg_current_xact_id()::xid AND m.xmin=pg_current_xact_id()::xid)
   THEN RAISE EXCEPTION 'STATION_HANDBACK_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
   -- The command's deferred guard verifies the full set once, including final custody.
   RETURN NULL;
  END IF;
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

ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_before_station_read;
REVOKE ALL ON FUNCTION dispatch.handback_before_station_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
ALTER FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    RENAME TO handback_before_station_command;
REVOKE ALL ON FUNCTION dispatch.handback_before_station_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.require_handback_state(p_request uuid,p_site uuid,p_courier uuid,p_stamp timestamptz,p_receipt uuid)
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE parcels uuid[]; item uuid; shipment uuid; owner_kind text; matched integer;
BEGIN
    SELECT array_agg(i.parcel_id ORDER BY i.parcel_id),r.shipment_id,s.owner_type
      INTO parcels,shipment,owner_kind
      FROM orders.handback_request r
      JOIN orders.handback_request_item i ON i.request_id=r.id
      JOIN orders.pilot_shipment s ON s.id=r.shipment_id AND s.booking_state='CONFIRMED'
     WHERE r.id=p_request AND r.courier_id=p_courier AND r.station_id=p_site AND r.created_at<=p_stamp
     GROUP BY r.shipment_id,s.owner_type,r.item_count HAVING count(*)=r.item_count;
    IF parcels IS NULL OR owner_kind IS NULL OR owner_kind NOT IN ('PERSONAL','BUSINESS')
       OR p_stamp IS NULL OR NOT isfinite(p_stamp)
    THEN RAISE EXCEPTION 'HANDBACK_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    IF owner_kind='BUSINESS' AND NOT EXISTS (
        SELECT FROM orders.pilot_shipment s
        JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.organization_id=s.organization_id
        JOIN orders.organization_booking_receipt b ON b.target_id=s.id AND b.quote_id=q.id
          AND b.organization_id=s.organization_id
        WHERE s.id=shipment AND q.owner_type='BUSINESS' AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL
          AND q.cod_selection IS NULL AND NOT (s.quote_snapshot ? 'codSelection')
    ) OR EXISTS(SELECT FROM finance.cod_obligation f WHERE f.shipment_id=shipment)
    THEN RAISE EXCEPTION 'HANDBACK_NON_COD_REQUIRED' USING ERRCODE='23514'; END IF;

    FOREACH item IN ARRAY parcels LOOP
        PERFORM pg_advisory_xact_lock_shared(hashtextextended('orders.delivery_restriction_revision/v1:'||item::text,0));
    END LOOP;
    FOREACH item IN ARRAY parcels LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('orders.terminal_delivery_revision/v1:'||item::text,0));
    END LOOP;
    FOREACH item IN ARRAY parcels LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment_revision/v1:'||item::text,0));
        PERFORM 1 FROM dispatch.pilot_custody h WHERE h.parcel_id=item FOR UPDATE;
    END LOOP;

    SELECT count(*) INTO matched
      FROM orders.handback_request_item i
      JOIN orders.failed_delivery_source f ON f.id=i.source_id AND f.environment='TEST'
      JOIN orders.failed_delivery_attempt a ON a.id=i.attempt_id AND a.source_id=f.id
        AND a.courier_confirmed AND a.failed_at<=p_stamp
      JOIN orders.failed_delivery_disposition d ON d.attempt_id=a.id AND d.request_id=i.request_id
        AND d.kind='HANDBACK' AND d.decided_at<=p_stamp
      JOIN orders.terminal_delivery_revision t ON t.parcel_id=i.parcel_id AND t.shipment_id=i.shipment_id
        AND t.revision=1 AND t.observation='NONE'
      JOIN orders.terminal_delivery_source ts ON ts.reference=t.source_reference AND ts.environment='TEST'
        AND ts.schema_version='TERMINAL_DELIVERY_SOURCE_1' AND ts.revision=1
        AND ts.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND ts.policy_version='1'
      JOIN LATERAL (SELECT rr.* FROM orders.delivery_restriction_revision rr
          WHERE rr.parcel_id=i.parcel_id AND rr.shipment_id=i.shipment_id
          ORDER BY rr.revision DESC LIMIT 1) restriction ON true
      JOIN dispatch.delivery_assignment_revision ar ON ar.parcel_id=i.parcel_id AND ar.shipment_id=i.shipment_id
        AND ar.assignment_id=a.assignment_id AND ar.assignment_version=a.assignment_version AND ar.observation='ACTIVE'
        AND ar.revision=(SELECT max(x.revision) FROM dispatch.delivery_assignment_revision x WHERE x.parcel_id=i.parcel_id)
      JOIN dispatch.delivery_assignment_source src ON src.reference=ar.source_reference AND src.environment='TEST'
        AND src.schema_version='DELIVERY_ASSIGNMENT_SOURCE_1' AND src.revision=1
        AND src.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND src.policy_version='1'
      JOIN dispatch.delivery_assignment active ON active.id=a.assignment_id AND active.version=a.assignment_version
        AND active.environment='TEST' AND active.state='ASSIGNED' AND active.site_id=p_site AND active.courier_id=p_courier
      JOIN dispatch.delivery_assignment original ON original.id=f.assignment_id AND original.version=f.assignment_version
        AND original.environment='TEST' AND original.state='ASSIGNED' AND original.site_id=p_site AND original.courier_id=p_courier
      JOIN dispatch.delivery_assignment_item load ON load.assignment_id=original.id AND load.assignment_version=original.version
        AND load.parcel_id=i.parcel_id AND load.shipment_id=i.shipment_id
      JOIN dispatch.custody_movement m ON m.id=f.movement_id AND m.delivery_assignment_id=original.id
        AND m.delivery_assignment_version=original.version AND m.movement_kind='STATION_DELIVERY_RELEASE'
        AND m.origin_site_id=p_site AND m.driver_id=p_courier AND m.environment='TEST' AND m.occurred_at<=a.failed_at
      JOIN dispatch.custody_movement_item moved ON moved.movement_id=m.id AND moved.parcel_id=i.parcel_id
        AND moved.shipment_id=i.shipment_id AND moved.previous_version=load.custody_version
        AND moved.current_version=load.custody_version+1 AND moved.current_version=f.custody_version
      JOIN dispatch.pilot_custody held ON held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id
        AND ((p_receipt IS NULL AND held.current_movement_id=m.id AND held.custody_version=moved.current_version
          AND held.current_holder_kind='COURIER' AND held.current_courier_id=p_courier AND held.current_site_code IS NULL)
        OR (p_receipt IS NOT NULL AND held.current_holder_kind='SITE' AND held.current_courier_id IS NULL
          AND held.custody_version=moved.current_version+1 AND held.xmin=pg_current_xact_id()::xid
          AND EXISTS (SELECT FROM dispatch.station_handback_receipt r
            JOIN dispatch.station_handback_item hi ON hi.receipt_id=r.id AND hi.parcel_id=held.parcel_id
            JOIN dispatch.carrier_site site ON site.id=r.site_id
           WHERE r.id=p_receipt AND r.request_id=i.request_id AND r.confirmed_at=p_stamp
             AND r.movement_id=held.current_movement_id AND site.code=held.current_site_code
             AND hi.previous_version=moved.current_version AND hi.current_version=held.custody_version)))
      JOIN dispatch.delivery_release_confirmation o ON o.id=m.release_ops_confirmation_id AND o.side='OPS'
        AND o.assignment_id=original.id AND o.assignment_version=original.version AND o.operation_key=f.release_operation_id
      JOIN dispatch.delivery_release_confirmation c ON c.id=m.release_courier_confirmation_id AND c.side='COURIER'
        AND c.assignment_id=original.id AND c.assignment_version=original.version AND c.actor_id=p_courier
      JOIN dispatch.station_command_receipt r ON r.actor_id=o.actor_id AND r.site_id=p_site
        AND r.operation_key=o.operation_key AND r.operation='RELEASE_OPS_CONFIRM'
        AND r.target_id=original.id AND r.result_version=original.version AND (r.facts->>'movementId')::uuid=m.id
     WHERE i.request_id=p_request AND i.courier_id=p_courier AND i.shipment_id=shipment
       AND restriction.policy_reference='M3-OPS09A-LOCAL-20261204' AND restriction.policy_version='1'
       AND restriction.restriction_disposition='CLEAR' AND restriction.hold_disposition='CLEAR'
       AND restriction.cancellation_disposition='CLEAR' AND restriction.return_disposition='CLEAR'
       AND NOT EXISTS(SELECT FROM orders.terminal_delivery_revision x WHERE x.parcel_id=i.parcel_id AND x.revision<>1)
       AND NOT EXISTS(SELECT FROM orders.delivery_pod_evidence x WHERE x.parcel_id=i.parcel_id)
       AND NOT EXISTS(SELECT FROM orders.delivery_attempt x WHERE x.parcel_id=i.parcel_id)
       AND NOT EXISTS(SELECT FROM dispatch.delivery_assignment x
                       WHERE (x.id=active.id AND x.version>active.version) OR (x.id=original.id AND x.version>original.version))
       AND ((a.attempt_number=1 AND active.id=original.id AND active.version=original.version)
         OR (a.attempt_number=2 AND EXISTS(
             SELECT FROM dispatch.delivery_reattempt_link link
             JOIN orders.failed_delivery_attempt first_failure ON first_failure.id=link.attempt_id
               AND first_failure.attempt_number=1 AND first_failure.source_id=f.id
             JOIN orders.failed_delivery_disposition approval ON approval.id=link.decision_id
               AND approval.attempt_id=first_failure.id AND approval.kind='REATTEMPT_APPROVED'
             WHERE link.assignment_id=active.id AND link.assignment_version=active.version
               AND link.original_id=original.id AND link.original_version=original.version
               AND link.source_id=f.id AND link.parcel_id=i.parcel_id AND link.shipment_id=i.shipment_id
               AND link.movement_id=m.id AND link.custody_version=f.custody_version
               AND link.release_operation_id=f.release_operation_id)));
    IF matched<>cardinality(parcels)
    THEN RAISE EXCEPTION 'HANDBACK_POSSESSION_REQUIRED' USING ERRCODE='23514'; END IF;
END $$;
REVOKE ALL ON FUNCTION dispatch.require_handback_state(uuid,uuid,uuid,timestamptz,uuid)
    FROM PUBLIC,"${runtimeRole}";
CREATE OR REPLACE FUNCTION dispatch.require_handback_possession(p_request uuid,p_site uuid,p_courier uuid,p_stamp timestamptz)
RETURNS void LANGUAGE sql SET search_path=pg_catalog AS $$
    SELECT dispatch.require_handback_state(p_request,p_site,p_courier,p_stamp,NULL)
$$;

CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    command jsonb;
    operation_id uuid;
    confirmation dispatch.handback_courier_confirmation;
    scans jsonb;
    expected jsonb;
    recovered jsonb;
    observed timestamptz:=transaction_timestamp();
BEGIN
    IF p_mode IS DISTINCT FROM 'STATION_RECEIPT' THEN
        RETURN dispatch.handback_before_station_read(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false);
    command:=p_input->'command';
    operation_id:=(p_input->>'key')::uuid;
    IF operation_id IS NULL OR operation_id='00000000-0000-0000-0000-000000000000'
       OR jsonb_typeof(command) IS DISTINCT FROM 'object' OR octet_length(p_input::text)>65536
       OR p_input IS DISTINCT FROM jsonb_build_object('key',operation_id,'command',command)
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.station_command_receipt/v1:'||
        p_actor::text||':'||p_site::text||':'||operation_id::text,0));
    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.handback_request/v1:'||
        (command->>'request')::uuid::text,0));
    SELECT c.* INTO confirmation FROM dispatch.handback_courier_confirmation c
      WHERE c.id=(command->>'confirmation')::uuid AND c.request_id=(command->>'request')::uuid
        AND c.courier_id<>p_actor AND c.site_id=p_site AND c.environment=p_environment
        AND c.site_version=(admission->>'stationVersion')::bigint
        AND c.xmin<>pg_current_xact_id()::xid AND c.confirmed_at<=observed;
    IF NOT FOUND THEN RAISE EXCEPTION 'HANDBACK_CONFIRMATION_REQUIRED' USING ERRCODE='23514'; END IF;
    expected:=dispatch.handback_designation(confirmation.request_id,p_site,confirmation.site_version,confirmation.courier_id);
    SELECT jsonb_agg(s.id ORDER BY s.id) INTO scans FROM dispatch.station_handback_scan s
      WHERE s.confirmation_id=confirmation.id AND s.clerk_id=p_actor AND s.site_id=p_site
        AND s.scanned_at BETWEEN confirmation.confirmed_at AND observed AND s.xmin<>pg_current_xact_id()::xid
        AND s.label_sha256=encode(sha256(convert_to('AP-P-'||replace(s.parcel_id::text,'-',''),'UTF8')),'hex');
    IF expected IS NULL OR jsonb_array_length(expected->'items') IS DISTINCT FROM confirmation.item_count
       OR expected->>'shipment' IS DISTINCT FROM confirmation.shipment_id::text
       OR jsonb_array_length(scans) IS DISTINCT FROM confirmation.item_count
       OR command IS DISTINCT FROM jsonb_build_object('confirmation',confirmation.id,'request',confirmation.request_id,
            'requestVersion',confirmation.request_revision,'stationVersion',confirmation.site_version,
            'shipment',confirmation.shipment_id,'scanIds',scans,'confirmed',true)
    THEN RAISE EXCEPTION 'HANDBACK_EXACT_SET_REQUIRED' USING ERRCODE='23514'; END IF;

    IF NOT EXISTS (SELECT FROM dispatch.station_command_receipt r
                    WHERE (r.actor_id,r.site_id,r.operation_key)=(p_actor,p_site,operation_id)) THEN
        IF EXISTS (SELECT FROM dispatch.station_command_audit a
                    WHERE (a.actor_id,a.site_id,a.operation_key)=(p_actor,p_site,operation_id))
           OR EXISTS (SELECT FROM dispatch.station_handback_receipt r WHERE r.request_id=confirmation.request_id
                    OR (r.clerk_id,r.site_id,r.operation_key)=(p_actor,p_site,operation_id))
        THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
        recovered:=jsonb_build_object('state','VERIFIED_UNUSED','observedAt',observed);
    ELSE
        -- V95.1 historical reads intentionally exclude a Station result from the current transaction.
        -- The internal compare-before-commit path must also bind this write to its live audit.
        SELECT r.result INTO recovered FROM dispatch.station_command_receipt r
          JOIN dispatch.station_command_audit a ON a.id=r.audit_id
           AND (a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,
                a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
             =(p_actor,p_site,operation_id,r.session_id,r.security_version,r.request_id,
                r.operation,r.target_id,r.result_version,r.input_digest,r.created_at)
         WHERE (r.actor_id,r.site_id,r.operation_key)=(p_actor,p_site,operation_id)
           AND r.xmin=pg_current_xact_id()::xid AND a.xmin=pg_current_xact_id()::xid
           AND r.operation='HANDBACK_CONFIRM' AND r.environment=p_environment AND r.target_id=confirmation.request_id
           AND r.permission='STATION_HANDBACK_CONFIRM' AND r.result_version=1 AND r.created_at=observed
           AND r.facts=jsonb_build_object('command',command,'admission',admission)
           AND r.input_digest=sha256(convert_to(jsonb_build_array(
                'STATION_HANDBACK_1',p_actor,p_site,p_environment,'HANDBACK_CONFIRM',command)::text,'UTF8'));
        IF NOT FOUND THEN
            recovered:=dispatch.handback_before_station_read(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
        END IF;
        IF NOT EXISTS (
            SELECT FROM dispatch.station_handback_receipt r
            WHERE r.id=(recovered->>'id')::uuid AND r.confirmation_id=confirmation.id
              AND r.movement_id=(recovered->>'movement')::uuid AND r.confirmed_at=(recovered->>'confirmedAt')::timestamptz
              AND r.request_id=confirmation.request_id AND r.site_version=confirmation.site_version
              AND (r.clerk_id,r.site_id,r.operation_key)=(p_actor,p_site,operation_id)
              AND recovered->'items'=(SELECT jsonb_agg(jsonb_build_object('parcel',h.parcel_id,
                    'scan',h.scan_id,'before',h.previous_version,'after',h.current_version) ORDER BY h.parcel_id)
                  FROM dispatch.station_handback_item h
                  JOIN dispatch.custody_movement_item i ON i.movement_id=h.movement_id AND i.parcel_id=h.parcel_id
                    AND i.shipment_id=r.shipment_id AND i.previous_version=h.previous_version AND i.current_version=h.current_version
                  WHERE h.receipt_id=r.id)
              AND jsonb_array_length(recovered->'items')=confirmation.item_count)
        THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
        recovered:=jsonb_build_object('state','RECORDED','result',recovered);
    END IF;
    IF admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false)
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN recovered;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";

CREATE FUNCTION dispatch.station_handback_command(p_actor uuid,p_session uuid,p_auth bigint,p_correlation uuid,
    p_environment text,p_site uuid,p_key uuid,p_operation text,p_command jsonb)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    checked jsonb;
    admission jsonb;
    confirmation dispatch.handback_courier_confirmation;
    receipt uuid:=gen_random_uuid();
    movement uuid:=gen_random_uuid();
    audit uuid:=gen_random_uuid();
    stamp timestamptz:=transaction_timestamp();
    result jsonb;
    digest bytea;
    affected integer;
BEGIN
    IF p_operation IS DISTINCT FROM 'HANDBACK_CONFIRM' THEN
        RETURN dispatch.handback_before_station_command(p_actor,p_session,p_auth,p_correlation,
            p_environment,p_site,p_key,p_operation,p_command);
    END IF;
    IF p_correlation IS NULL OR p_correlation='00000000-0000-0000-0000-000000000000'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    checked:=dispatch.station_handback_read(p_actor,p_session,p_auth,p_environment,p_site,'STATION_RECEIPT',
        jsonb_build_object('key',p_key,'command',p_command));
    IF checked->>'state'='RECORDED' THEN
        RETURN jsonb_build_object('replayed',true,'entry',checked->'result');
    END IF;
    IF checked->>'state' IS DISTINCT FROM 'VERIFIED_UNUSED' OR (checked->>'observedAt')::timestamptz IS DISTINCT FROM stamp
    THEN RAISE EXCEPTION 'HANDBACK_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    SELECT c.* INTO STRICT confirmation FROM dispatch.handback_courier_confirmation c
     WHERE c.id=(p_command->>'confirmation')::uuid;
    PERFORM dispatch.require_handback_possession(confirmation.request_id,p_site,confirmation.courier_id,stamp);
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false);
    IF admission->'stationVersion' IS DISTINCT FROM p_command->'stationVersion'
    THEN RAISE EXCEPTION 'HANDBACK_STATION_CHANGED' USING ERRCODE='23514'; END IF;

    INSERT INTO dispatch.station_handback_receipt(id,confirmation_id,request_id,shipment_id,courier_id,
        site_id,site_version,clerk_id,operation_key,movement_id,confirmed_at)
    VALUES(receipt,confirmation.id,confirmation.request_id,confirmation.shipment_id,
        confirmation.courier_id,p_site,confirmation.site_version,p_actor,p_key,movement,stamp);
    INSERT INTO dispatch.custody_movement(id,movement_kind,driver_id,environment,occurred_at)
    VALUES(movement,'STATION_HANDBACK',confirmation.courier_id,p_environment,stamp);
    INSERT INTO dispatch.custody_movement_item(movement_id,parcel_id,shipment_id,previous_version,current_version)
        SELECT movement,q.parcel_id,q.shipment_id,f.custody_version,f.custody_version+1
          FROM orders.handback_request_item q JOIN orders.failed_delivery_source f ON f.id=q.source_id
         WHERE q.request_id=confirmation.request_id;
    INSERT INTO dispatch.station_handback_item(receipt_id,confirmation_id,request_id,clerk_id,
        parcel_id,scan_id,movement_id,previous_version,current_version)
        SELECT receipt,confirmation.id,confirmation.request_id,p_actor,i.parcel_id,s.id,movement,
               i.previous_version,i.current_version
          FROM dispatch.custody_movement_item i JOIN dispatch.station_handback_scan s
            ON s.confirmation_id=confirmation.id AND s.clerk_id=p_actor AND s.parcel_id=i.parcel_id
         WHERE i.movement_id=movement;
    UPDATE dispatch.pilot_custody h SET current_holder_kind='SITE',current_site_code=s.code,
        current_courier_id=NULL,current_movement_id=movement,custody_version=i.current_version
      FROM dispatch.station_handback_item i, dispatch.carrier_site s
     WHERE s.id=p_site AND i.receipt_id=receipt AND h.parcel_id=i.parcel_id
       AND h.shipment_id=confirmation.shipment_id AND h.current_holder_kind='COURIER'
       AND h.current_courier_id=confirmation.courier_id AND h.custody_version=i.previous_version;
    GET DIAGNOSTICS affected=ROW_COUNT;
    IF affected<>confirmation.item_count THEN RAISE EXCEPTION 'HANDBACK_CUSTODY_CHANGED' USING ERRCODE='23514'; END IF;

    SELECT jsonb_build_object('id',receipt,'movement',movement,'confirmedAt',stamp,
        'items',jsonb_agg(jsonb_build_object('parcel',h.parcel_id,'scan',h.scan_id,
            'before',h.previous_version,'after',h.current_version) ORDER BY h.parcel_id))
      INTO result FROM dispatch.station_handback_item h WHERE h.receipt_id=receipt;
    digest:=sha256(convert_to(jsonb_build_array(
        'STATION_HANDBACK_1',p_actor,p_site,p_environment,p_operation,p_command)::text,'UTF8'));
    INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_correlation,
        p_environment,p_operation,'STATION_HANDBACK_CONFIRM',digest,confirmation.request_id,1,result,
        jsonb_build_object('command',p_command,'admission',admission),audit,stamp);
    INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,p_site,p_key,p_session,p_auth,p_correlation,
        p_operation,confirmation.request_id,1,digest,stamp);
    RETURN jsonb_build_object('replayed',false,'entry',result);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)
    TO "${runtimeRole}";

CREATE FUNCTION dispatch.check_handback_station_commit() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE recovered jsonb; saved dispatch.station_handback_receipt; expected_count integer;
BEGIN
    SELECT r.* INTO STRICT saved FROM dispatch.station_handback_receipt r
     WHERE r.id=(NEW.result->>'id')::uuid AND r.xmin=pg_current_xact_id()::xid;
    SELECT c.item_count INTO STRICT expected_count FROM dispatch.handback_courier_confirmation c
     WHERE c.id=saved.confirmation_id AND c.request_id=NEW.target_id;
    PERFORM dispatch.require_handback_state(NEW.target_id,NEW.site_id,saved.courier_id,NEW.created_at,saved.id);
    recovered:=dispatch.station_handback_read(NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,
        NEW.site_id,'STATION_RECEIPT',jsonb_build_object('key',NEW.operation_key,'command',NEW.facts->'command'));
    IF recovered IS DISTINCT FROM jsonb_build_object('state','RECORDED','result',NEW.result)
        OR NEW.facts->'admission' IS DISTINCT FROM dispatch.handback_admit(
           NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,false)
        OR (SELECT count(*) FROM dispatch.custody_movement_item WHERE movement_id=saved.movement_id)<>expected_count
        OR (SELECT count(*) FROM dispatch.station_handback_item WHERE receipt_id=saved.id)<>expected_count
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.check_handback_station_commit() FROM PUBLIC,"${runtimeRole}";
DROP TRIGGER station_command_completion ON dispatch.station_command_receipt;
CREATE CONSTRAINT TRIGGER station_command_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.operation NOT IN ('HANDBACK_COURIER_CONFIRM','HANDBACK_SCAN','HANDBACK_CONFIRM'))
 EXECUTE FUNCTION dispatch.check_station_command_completion();
CREATE CONSTRAINT TRIGGER handback_station_completion AFTER INSERT ON dispatch.station_command_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.operation='HANDBACK_CONFIRM')
 EXECUTE FUNCTION dispatch.check_handback_station_commit();
RESET ROLE;
