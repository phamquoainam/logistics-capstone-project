-- Owner-approved OPS09.b custody assembly, source/test LOCAL/TEST only.
-- OUTSIDE Flyway. Requires private-storage.sql and native-read.sql first;
-- closed writer/receipt completion must be assembled before deployable V73.
DO $$ DECLARE owner_name NAME;BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper
  AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'DISPATCH_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;
ALTER TABLE dispatch.custody_movement
 ADD COLUMN delivery_assignment_id UUID,
 ADD COLUMN delivery_assignment_version BIGINT,
 ADD COLUMN release_ops_confirmation_id UUID REFERENCES dispatch.delivery_release_confirmation(id),
 ADD COLUMN release_courier_confirmation_id UUID REFERENCES dispatch.delivery_release_confirmation(id),
 ADD CONSTRAINT custody_release_assignment_reference FOREIGN KEY(delivery_assignment_id,delivery_assignment_version)
  REFERENCES dispatch.delivery_assignment(id,version);
ALTER TABLE dispatch.custody_movement ALTER COLUMN trip_id DROP NOT NULL;
ALTER TABLE dispatch.custody_movement ALTER COLUMN trip_version DROP NOT NULL;
ALTER TABLE dispatch.custody_movement ALTER COLUMN assignment_id DROP NOT NULL;
ALTER TABLE dispatch.custody_movement ALTER COLUMN ops_confirmation_id DROP NOT NULL;
ALTER TABLE dispatch.custody_movement ALTER COLUMN driver_confirmation_id DROP NOT NULL;
ALTER TABLE dispatch.custody_movement DROP CONSTRAINT custody_movement_movement_kind_check;
ALTER TABLE dispatch.custody_movement ADD CONSTRAINT custody_movement_movement_kind_check
 CHECK(movement_kind IN('OUTBOUND_HANDOVER','DESTINATION_RECEIVING','STATION_DELIVERY_RELEASE'));
ALTER TABLE dispatch.custody_movement DROP CONSTRAINT custody_movement_typed_cause;
ALTER TABLE dispatch.custody_movement ADD CONSTRAINT custody_movement_typed_cause CHECK(
 (movement_kind IN('OUTBOUND_HANDOVER','DESTINATION_RECEIVING')
  AND trip_id IS NOT NULL AND trip_version IS NOT NULL AND assignment_id IS NOT NULL
  AND ops_confirmation_id IS NOT NULL AND driver_confirmation_id IS NOT NULL
  AND delivery_assignment_id IS NULL AND delivery_assignment_version IS NULL
  AND release_ops_confirmation_id IS NULL AND release_courier_confirmation_id IS NULL
  AND((movement_kind='OUTBOUND_HANDOVER' AND receiving_receipt_id IS NULL)
    OR(movement_kind='DESTINATION_RECEIVING' AND receiving_receipt_id IS NOT NULL)))
 OR(movement_kind='STATION_DELIVERY_RELEASE'
  AND trip_id IS NULL AND trip_version IS NULL AND assignment_id IS NULL
  AND ops_confirmation_id IS NULL AND driver_confirmation_id IS NULL AND receiving_receipt_id IS NULL
  AND delivery_assignment_id IS NOT NULL AND delivery_assignment_version IS NOT NULL AND delivery_assignment_version BETWEEN 1 AND 9007199254740991
  AND release_ops_confirmation_id IS NOT NULL AND release_courier_confirmation_id IS NOT NULL
  AND release_ops_confirmation_id<>release_courier_confirmation_id));
CREATE UNIQUE INDEX custody_release_whole_assignment
 ON dispatch.custody_movement(delivery_assignment_id,delivery_assignment_version) WHERE movement_kind='STATION_DELIVERY_RELEASE';

CREATE FUNCTION dispatch.station_release_require_movement(p_movement UUID,p_complete BOOLEAN) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.custody_movement;a dispatch.delivery_assignment;o dispatch.delivery_release_confirmation;
 c dispatch.delivery_release_confirmation;confirmation dispatch.delivery_release_confirmation;r dispatch.station_command_receipt;
 expected BIGINT;recorded BIGINT;matched BIGINT;BEGIN
 SELECT * INTO m FROM dispatch.custody_movement WHERE id=p_movement;
 SELECT * INTO a FROM dispatch.delivery_assignment WHERE id=m.delivery_assignment_id AND version=m.delivery_assignment_version;
 SELECT * INTO o FROM dispatch.delivery_release_confirmation WHERE id=m.release_ops_confirmation_id;
 SELECT * INTO c FROM dispatch.delivery_release_confirmation WHERE id=m.release_courier_confirmation_id;
 IF m.id IS NULL OR m.movement_kind<>'STATION_DELIVERY_RELEASE' OR NOT EXISTS(SELECT 1 FROM dispatch.custody_movement current_row WHERE current_row.id=m.id AND current_row.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR a.id IS NULL OR a.state<>'ASSIGNED' OR a.version<>(SELECT max(version) FROM dispatch.delivery_assignment WHERE id=a.id)
  OR a.environment<>m.environment OR a.site_id<>m.origin_site_id OR a.courier_id<>m.driver_id
  OR o.id IS NULL OR c.id IS NULL OR o.side<>'OPS' OR c.side<>'COURIER' OR o.actor_id=c.actor_id
  OR o.assignment_id<>a.id OR c.assignment_id<>a.id OR o.assignment_version<>a.version OR c.assignment_version<>a.version
  OR o.site_id<>a.site_id OR c.site_id<>a.site_id OR o.environment<>a.environment OR c.environment<>a.environment
  OR c.actor_id<>a.courier_id OR NOT o.load_checked OR NOT c.load_checked
  OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_release_confirmation committed_row WHERE committed_row.id=c.id AND committed_row.xmin::TEXT<>pg_current_xact_id()::TEXT)
  OR m.occurred_at<>o.confirmed_at OR c.confirmed_at>o.confirmed_at OR o.confirmed_at>clock_timestamp()
  OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_release_confirmation current_row WHERE current_row.id=o.id AND current_row.xmin::TEXT=pg_current_xact_id()::TEXT) THEN RAISE EXCEPTION 'TWO_SIDED_STATION_RELEASE_REQUIRED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_release_admit(o.actor_id,o.session_id,o.security_version,o.environment,o.site_id,'OPS');
 PERFORM dispatch.station_release_admit(c.actor_id,c.session_id,c.security_version,c.environment,c.site_id,'COURIER');
 SELECT count(*) INTO expected FROM dispatch.delivery_assignment_item WHERE assignment_id=a.id AND assignment_version=a.version;
 IF expected=0 OR EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation p JOIN dispatch.delivery_assignment_item i ON i.parcel_id=p.parcel_id
   WHERE i.assignment_id=a.id AND i.assignment_version=a.version) THEN RAISE EXCEPTION 'STATION_RELEASE_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
 FOR confirmation IN SELECT * FROM dispatch.delivery_release_confirmation WHERE id IN(o.id,c.id) LOOP
  SELECT count(*),count(DISTINCT scan.id) INTO recorded,matched FROM dispatch.delivery_release_scan scan
   JOIN dispatch.delivery_assignment_item i ON i.assignment_id=scan.assignment_id AND i.assignment_version=scan.assignment_version
    AND i.parcel_id=scan.parcel_id AND i.shipment_id=scan.shipment_id AND i.custody_version=scan.custody_version
   WHERE scan.id=ANY(confirmation.scan_ids) AND scan.assignment_id=a.id AND scan.assignment_version=a.version
    AND scan.actor_id=confirmation.actor_id AND scan.session_id=confirmation.session_id AND scan.security_version=confirmation.security_version
    AND scan.site_id=confirmation.site_id AND scan.environment=confirmation.environment AND scan.side=confirmation.side
    AND scan.observed_at<=confirmation.confirmed_at;
  IF cardinality(confirmation.scan_ids)<>expected OR recorded<>expected OR matched<>expected THEN
   RAISE EXCEPTION 'STATION_RELEASE_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
 END LOOP;
 SELECT count(*) INTO recorded FROM dispatch.custody_movement_item i WHERE i.movement_id=m.id;
 SELECT count(*) INTO matched FROM dispatch.custody_movement_item i JOIN dispatch.delivery_assignment_item source
  ON source.assignment_id=a.id AND source.assignment_version=a.version AND source.parcel_id=i.parcel_id AND source.shipment_id=i.shipment_id
   AND source.custody_version=i.previous_version AND i.current_version=i.previous_version+1
  WHERE i.movement_id=m.id AND i.xmin::TEXT=pg_current_xact_id()::TEXT;
 IF recorded<>expected OR matched<>expected THEN RAISE EXCEPTION 'STATION_RELEASE_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
 IF p_complete THEN
  SELECT count(*) INTO matched FROM dispatch.custody_movement_item i JOIN dispatch.pilot_custody held
   ON held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id AND held.custody_version=i.current_version
   AND held.current_holder_kind='COURIER' AND held.current_courier_id=a.courier_id AND held.current_site_code IS NULL
   AND held.current_movement_id=m.id WHERE i.movement_id=m.id;
  SELECT * INTO r FROM dispatch.station_command_receipt WHERE actor_id=o.actor_id AND site_id=o.site_id AND operation_key=o.operation_key;
  IF matched<>expected OR r.operation_key IS NULL OR r.operation<>'RELEASE_OPS_CONFIRM' OR r.permission<>'DELIVERY_RELEASE'
   OR r.target_id<>a.id OR r.result_version<>a.version OR r.session_id<>o.session_id OR r.security_version<>o.security_version
   OR r.environment<>o.environment OR(r.facts->>'movementId')::UUID IS DISTINCT FROM m.id
   OR NOT EXISTS(SELECT 1 FROM dispatch.station_command_receipt current_row WHERE current_row.actor_id=r.actor_id AND current_row.site_id=r.site_id AND current_row.operation_key=r.operation_key AND current_row.xmin::TEXT=pg_current_xact_id()::TEXT) OR NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit audit WHERE audit.id=r.audit_id
    AND ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,
      audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
     IS NOT DISTINCT FROM ROW(r.actor_id,r.site_id,r.operation_key,r.session_id,r.security_version,r.request_id,r.operation,
      r.target_id,r.result_version,r.input_digest,r.created_at)) THEN
   RAISE EXCEPTION 'STATION_RELEASE_RECEIPT_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
 END IF;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_require_movement(UUID,BOOLEAN) FROM PUBLIC,"${runtimeRole}";

-- Original V65 body retained below the new typed-cause branch.
CREATE OR REPLACE FUNCTION dispatch.guard_linehaul_current_holder() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
BEGIN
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

-- Every original handover/transport/receiving completion branch retained.
CREATE OR REPLACE FUNCTION dispatch.check_linehaul_handover_rows() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt dispatch.station_command_receipt;confirmation dispatch.linehaul_handover_confirmation;movement UUID;BEGIN
 IF TG_TABLE_NAME IN('custody_movement','custody_movement_item') THEN
  IF TG_TABLE_NAME='custody_movement' THEN movement:=NEW.id;ELSE movement:=NEW.movement_id;END IF;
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

-- Last-mile holder continues the existing Site open-custody protection.
-- Native Network actor/locking/purpose and every old path remain unchanged.
CREATE OR REPLACE FUNCTION dispatch.network_site_has_open_custody(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_code TEXT)
RETURNS BOOLEAN LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF NOT identity.network_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 LOCK TABLE dispatch.pilot_custody IN SHARE MODE;
 RETURN EXISTS(SELECT 1 FROM dispatch.pilot_custody WHERE current_holder_kind='SITE' AND current_site_code=p_code) OR EXISTS(SELECT 1 FROM dispatch.linehaul_trip t JOIN dispatch.carrier_site s ON s.id IN(t.origin_site_id,t.destination_site_id) WHERE s.code=p_code AND t.state IN('ASSIGNED','HANDOVER_CONFIRMED','IN_TRANSIT','ARRIVED','RECEIVING')) OR EXISTS(SELECT 1 FROM dispatch.pilot_custody held JOIN dispatch.custody_movement movement ON movement.id=held.current_movement_id JOIN dispatch.carrier_site site ON site.id=movement.origin_site_id WHERE site.code=p_code AND held.current_holder_kind='COURIER' AND movement.movement_kind='STATION_DELIVERY_RELEASE' AND held.current_courier_id=movement.driver_id);
END $$;
