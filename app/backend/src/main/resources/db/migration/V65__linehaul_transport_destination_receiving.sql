-- Forward OPS08 native transport, destination receiving and retained lifecycle.
-- Closed owner functions, deferred integrity, explicit flags and least privilege.
-- M3-OPS08-LOCAL-20261204: effective named LOCAL/TEST scope only.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
 OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')
 OR EXISTS(SELECT 1 FROM pg_class c WHERE c.oid IN('dispatch.pilot_custody'::regclass,
  'dispatch.linehaul_trip'::regclass,'dispatch.custody_movement'::regclass,'dispatch.station_command_receipt'::regclass)
  AND c.relowner<>(SELECT nspowner FROM pg_namespace WHERE nspname='dispatch'))
 THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.linehaul_trip ADD CONSTRAINT linehaul_destination_identity UNIQUE(id,destination_site_id);
ALTER TABLE dispatch.linehaul_trip DROP CONSTRAINT linehaul_trip_state_check;
ALTER TABLE dispatch.linehaul_trip ADD CONSTRAINT linehaul_trip_state_check
 CHECK(state IN('ASSIGNED','HANDOVER_CONFIRMED','IN_TRANSIT','ARRIVED','RECEIVING','RECEIVED'));

CREATE TABLE dispatch.linehaul_transport_event (
 id UUID PRIMARY KEY,trip_id UUID NOT NULL REFERENCES dispatch.linehaul_trip(id),
 trip_version BIGINT NOT NULL CHECK(trip_version BETWEEN 3 AND 9007199254740991),
 assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL,
 receipt_site_id UUID NOT NULL,destination_site_id UUID NOT NULL,
 seal_id UUID NOT NULL REFERENCES dispatch.station_manifest_seal(id),
 kind TEXT NOT NULL CHECK(kind IN('DEPART','ARRIVE')),
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version>0),
 request_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 operation_key UUID NOT NULL,occurred_at TIMESTAMPTZ NOT NULL,
 handover_id UUID NOT NULL REFERENCES dispatch.custody_movement(id),departure_event_id UUID,
 UNIQUE(trip_id,kind),UNIQUE(trip_id,trip_version),UNIQUE(id,trip_id),UNIQUE(actor_id,operation_key),
 FOREIGN KEY(trip_id,trip_version) REFERENCES dispatch.linehaul_trip_revision(trip_id,version) DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(assignment_id,trip_id,assignment_version) REFERENCES dispatch.linehaul_trip_assignment(id,trip_id,version),
 FOREIGN KEY(trip_id,receipt_site_id) REFERENCES dispatch.linehaul_trip(id,origin_site_id),
 FOREIGN KEY(trip_id,destination_site_id) REFERENCES dispatch.linehaul_trip(id,destination_site_id),
 FOREIGN KEY(departure_event_id,trip_id) REFERENCES dispatch.linehaul_transport_event(id,trip_id),
 FOREIGN KEY(handover_id,trip_id) REFERENCES dispatch.custody_movement(id,trip_id),
 FOREIGN KEY(actor_id,receipt_site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 CHECK((kind='DEPART' AND departure_event_id IS NULL) OR(kind='ARRIVE' AND departure_event_id IS NOT NULL AND departure_event_id<>id))
);

CREATE TABLE dispatch.linehaul_receiving_scan (
 id UUID PRIMARY KEY,trip_id UUID NOT NULL,trip_version BIGINT NOT NULL,
 arrival_id UUID NOT NULL,assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL,
 site_id UUID NOT NULL,seal_id UUID NOT NULL REFERENCES dispatch.station_manifest_seal(id),
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version>0),
 request_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 operation_key UUID NOT NULL,observed_at TIMESTAMPTZ NOT NULL,
 kind TEXT NOT NULL CHECK(kind IN('SEAL','PARCEL')),
 scan_value TEXT NOT NULL CHECK(length(scan_value) BETWEEN 1 AND 160 AND scan_value=btrim(scan_value)),
 classification TEXT NOT NULL CHECK(classification IN('MATCHED','SEAL_MISMATCH','EXTRA','ALREADY_RECEIVED')),
 parcel_id UUID,shipment_id UUID,
 UNIQUE(id,trip_id),UNIQUE(arrival_id,actor_id,session_id,kind,scan_value),UNIQUE(actor_id,site_id,operation_key),
 FOREIGN KEY(trip_id,trip_version) REFERENCES dispatch.linehaul_trip_revision(trip_id,version),
 FOREIGN KEY(arrival_id,trip_id) REFERENCES dispatch.linehaul_transport_event(id,trip_id),
 FOREIGN KEY(assignment_id,trip_id,assignment_version) REFERENCES dispatch.linehaul_trip_assignment(id,trip_id,version),
 FOREIGN KEY(trip_id,site_id) REFERENCES dispatch.linehaul_trip(id,destination_site_id),
 FOREIGN KEY(parcel_id,shipment_id) REFERENCES dispatch.pilot_custody(parcel_id,shipment_id),
 FOREIGN KEY(actor_id,site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 CHECK((kind='SEAL' AND classification IN('MATCHED','SEAL_MISMATCH') AND parcel_id IS NULL AND shipment_id IS NULL)
  OR(kind='PARCEL' AND classification='EXTRA' AND parcel_id IS NULL AND shipment_id IS NULL)
  OR(kind='PARCEL' AND classification IN('MATCHED','ALREADY_RECEIVED') AND parcel_id IS NOT NULL AND shipment_id IS NOT NULL))
);
CREATE INDEX linehaul_receiving_scan_trip ON dispatch.linehaul_receiving_scan(trip_id,observed_at,id);

CREATE TABLE dispatch.linehaul_receiving_receipt (
 id UUID PRIMARY KEY,trip_id UUID NOT NULL,trip_version BIGINT NOT NULL,
 arrival_id UUID NOT NULL,assignment_id UUID NOT NULL,assignment_version BIGINT NOT NULL,
 site_id UUID NOT NULL,seal_id UUID NOT NULL REFERENCES dispatch.station_manifest_seal(id),
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version>0),
 request_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 operation_key UUID NOT NULL,confirmed_at TIMESTAMPTZ NOT NULL,movement_id UUID NOT NULL UNIQUE,
 expected_remaining UUID[] NOT NULL,accepted_parcel_ids UUID[] NOT NULL,scan_ids UUID[] NOT NULL,
 reconciliation JSONB NOT NULL CHECK(jsonb_typeof(reconciliation)='object'),
 UNIQUE(id,trip_id),UNIQUE(trip_id,trip_version),UNIQUE(actor_id,site_id,operation_key),
 FOREIGN KEY(trip_id,trip_version) REFERENCES dispatch.linehaul_trip_revision(trip_id,version) DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(arrival_id,trip_id) REFERENCES dispatch.linehaul_transport_event(id,trip_id),
 FOREIGN KEY(assignment_id,trip_id,assignment_version) REFERENCES dispatch.linehaul_trip_assignment(id,trip_id,version),
 FOREIGN KEY(trip_id,site_id) REFERENCES dispatch.linehaul_trip(id,destination_site_id),
 FOREIGN KEY(movement_id,trip_id) REFERENCES dispatch.custody_movement(id,trip_id) DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(actor_id,site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 CHECK(cardinality(expected_remaining) BETWEEN 1 AND 200 AND array_position(expected_remaining,NULL) IS NULL),
 CHECK(cardinality(accepted_parcel_ids) BETWEEN 1 AND 200 AND array_position(accepted_parcel_ids,NULL) IS NULL AND accepted_parcel_ids<@expected_remaining),
 CHECK(cardinality(scan_ids) BETWEEN 1 AND 201 AND array_position(scan_ids,NULL) IS NULL)
);
CREATE INDEX linehaul_receiving_receipt_trip ON dispatch.linehaul_receiving_receipt(trip_id,trip_version);

CREATE TABLE dispatch.linehaul_receiving_item (
 receipt_id UUID NOT NULL,trip_id UUID NOT NULL,movement_id UUID NOT NULL,
 parcel_id UUID NOT NULL,shipment_id UUID NOT NULL,scan_id UUID NOT NULL,
 previous_version BIGINT NOT NULL CHECK(previous_version>0),
 current_version BIGINT NOT NULL CHECK(current_version=previous_version+1 AND current_version<=9007199254740991),
 PRIMARY KEY(receipt_id,parcel_id),UNIQUE(trip_id,parcel_id),UNIQUE(parcel_id,current_version),
 FOREIGN KEY(receipt_id,trip_id) REFERENCES dispatch.linehaul_receiving_receipt(id,trip_id),
 FOREIGN KEY(scan_id,trip_id) REFERENCES dispatch.linehaul_receiving_scan(id,trip_id),
 FOREIGN KEY(movement_id,trip_id) REFERENCES dispatch.custody_movement(id,trip_id),
 FOREIGN KEY(movement_id,parcel_id,current_version) REFERENCES dispatch.custody_movement_item(movement_id,parcel_id,current_version),
 FOREIGN KEY(parcel_id,shipment_id) REFERENCES dispatch.pilot_custody(parcel_id,shipment_id)
);

CREATE TABLE dispatch.linehaul_receiving_discrepancy (
 id UUID PRIMARY KEY,trip_id UUID NOT NULL,arrival_id UUID NOT NULL,site_id UUID NOT NULL,
 receipt_id UUID,kind TEXT NOT NULL CHECK(kind IN('MISSING','EXTRA','SEAL_MISMATCH','DAMAGED')),
 parcel_id UUID,shipment_id UUID,extra_locator TEXT,
 held_parcel_ids UUID[] NOT NULL CHECK(cardinality(held_parcel_ids)<=200 AND array_position(held_parcel_ids,NULL) IS NULL),
 state TEXT NOT NULL DEFAULT 'OPEN' CHECK(state='OPEN'),
 actor_id UUID NOT NULL,session_id UUID NOT NULL,security_version BIGINT NOT NULL CHECK(security_version>0),
 request_id UUID NOT NULL,environment TEXT NOT NULL CHECK(environment IN('LOCAL','TEST')),
 operation_key UUID NOT NULL,recorded_at TIMESTAMPTZ NOT NULL,
 FOREIGN KEY(arrival_id,trip_id) REFERENCES dispatch.linehaul_transport_event(id,trip_id),
 FOREIGN KEY(trip_id,site_id) REFERENCES dispatch.linehaul_trip(id,destination_site_id),
 FOREIGN KEY(receipt_id,trip_id) REFERENCES dispatch.linehaul_receiving_receipt(id,trip_id) DEFERRABLE INITIALLY DEFERRED,
 FOREIGN KEY(parcel_id,shipment_id) REFERENCES dispatch.pilot_custody(parcel_id,shipment_id),
 FOREIGN KEY(actor_id,site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED,
 CHECK((kind='EXTRA' AND parcel_id IS NULL AND shipment_id IS NULL AND extra_locator IS NOT NULL AND length(extra_locator) BETWEEN 1 AND 160)
  OR(kind='SEAL_MISMATCH' AND parcel_id IS NULL AND shipment_id IS NULL AND extra_locator IS NULL)
  OR(kind IN('MISSING','DAMAGED') AND parcel_id IS NOT NULL AND shipment_id IS NOT NULL AND extra_locator IS NULL))
);
CREATE INDEX linehaul_receiving_discrepancy_trip ON dispatch.linehaul_receiving_discrepancy(trip_id,kind,parcel_id);
CREATE UNIQUE INDEX linehaul_discrepancy_expected_once ON dispatch.linehaul_receiving_discrepancy(trip_id,kind,parcel_id)
 WHERE kind IN('MISSING','DAMAGED');
CREATE UNIQUE INDEX linehaul_discrepancy_extra_once ON dispatch.linehaul_receiving_discrepancy(trip_id,extra_locator) WHERE kind='EXTRA';
CREATE UNIQUE INDEX linehaul_discrepancy_seal_once ON dispatch.linehaul_receiving_discrepancy(trip_id) WHERE kind='SEAL_MISMATCH';

-- Existing outbound-only uniqueness becomes explicit, not a second custody engine.
ALTER TABLE dispatch.custody_movement ADD COLUMN movement_kind TEXT NOT NULL DEFAULT 'OUTBOUND_HANDOVER'
 CHECK(movement_kind IN('OUTBOUND_HANDOVER','DESTINATION_RECEIVING'));
ALTER TABLE dispatch.custody_movement ADD COLUMN receiving_receipt_id UUID;
ALTER TABLE dispatch.custody_movement DROP CONSTRAINT custody_movement_trip_id_key;
ALTER TABLE dispatch.custody_movement DROP CONSTRAINT custody_movement_ops_confirmation_id_key;
ALTER TABLE dispatch.custody_movement DROP CONSTRAINT custody_movement_driver_confirmation_id_key;
CREATE UNIQUE INDEX custody_outbound_trip ON dispatch.custody_movement(trip_id) WHERE movement_kind='OUTBOUND_HANDOVER';
CREATE UNIQUE INDEX custody_outbound_ops_confirmation ON dispatch.custody_movement(ops_confirmation_id) WHERE movement_kind='OUTBOUND_HANDOVER';
CREATE UNIQUE INDEX custody_outbound_driver_confirmation ON dispatch.custody_movement(driver_confirmation_id) WHERE movement_kind='OUTBOUND_HANDOVER';
ALTER TABLE dispatch.custody_movement ADD CONSTRAINT custody_receiving_receipt UNIQUE(receiving_receipt_id);
ALTER TABLE dispatch.custody_movement ADD CONSTRAINT custody_receiving_cause
 FOREIGN KEY(receiving_receipt_id,trip_id) REFERENCES dispatch.linehaul_receiving_receipt(id,trip_id) DEFERRABLE INITIALLY DEFERRED;
ALTER TABLE dispatch.custody_movement ADD CONSTRAINT custody_movement_typed_cause CHECK(
 (movement_kind='OUTBOUND_HANDOVER' AND receiving_receipt_id IS NULL)
 OR(movement_kind='DESTINATION_RECEIVING' AND receiving_receipt_id IS NOT NULL));

ALTER TABLE dispatch.linehaul_shipment_occurrence DROP CONSTRAINT linehaul_shipment_occurrence_event_type_check;
ALTER TABLE dispatch.linehaul_shipment_occurrence ADD CONSTRAINT linehaul_shipment_occurrence_event_type_check
 CHECK(event_type IN('HANDOVER_CONFIRMED','DEPARTED','ARRIVED','RECEIVING_CONFIRMED'));
ALTER TABLE dispatch.linehaul_shipment_occurrence ADD COLUMN transport_event_id UUID;
ALTER TABLE dispatch.linehaul_shipment_occurrence ADD COLUMN receiving_receipt_id UUID;
ALTER TABLE dispatch.linehaul_shipment_occurrence DROP CONSTRAINT linehaul_shipment_occurrence_movement_id_shipment_id_key;
CREATE UNIQUE INDEX linehaul_occurrence_handover_once ON dispatch.linehaul_shipment_occurrence(movement_id,shipment_id) WHERE event_type='HANDOVER_CONFIRMED';
CREATE UNIQUE INDEX linehaul_occurrence_transport_once ON dispatch.linehaul_shipment_occurrence(transport_event_id,shipment_id) WHERE transport_event_id IS NOT NULL;
CREATE UNIQUE INDEX linehaul_occurrence_receiving_once ON dispatch.linehaul_shipment_occurrence(receiving_receipt_id,shipment_id) WHERE receiving_receipt_id IS NOT NULL;
ALTER TABLE dispatch.linehaul_shipment_occurrence ADD CONSTRAINT linehaul_occurrence_transport
 FOREIGN KEY(transport_event_id,trip_id) REFERENCES dispatch.linehaul_transport_event(id,trip_id);
ALTER TABLE dispatch.linehaul_shipment_occurrence ADD CONSTRAINT linehaul_occurrence_receiving
 FOREIGN KEY(receiving_receipt_id,trip_id) REFERENCES dispatch.linehaul_receiving_receipt(id,trip_id);
ALTER TABLE dispatch.linehaul_shipment_occurrence ADD CONSTRAINT linehaul_occurrence_typed_cause CHECK(
 (event_type='HANDOVER_CONFIRMED' AND transport_event_id IS NULL AND receiving_receipt_id IS NULL)
 OR(event_type IN('DEPARTED','ARRIVED') AND transport_event_id IS NOT NULL AND receiving_receipt_id IS NULL)
 OR(event_type='RECEIVING_CONFIRMED' AND transport_event_id IS NULL AND receiving_receipt_id IS NOT NULL));

REVOKE ALL ON dispatch.linehaul_transport_event,dispatch.linehaul_receiving_scan,
 dispatch.linehaul_receiving_receipt,dispatch.linehaul_receiving_item,
 dispatch.linehaul_receiving_discrepancy FROM PUBLIC,"${runtimeRole}";

CREATE TRIGGER linehaul_transport_event_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_transport_event
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER linehaul_receiving_scan_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_receiving_scan
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER linehaul_receiving_receipt_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_receiving_receipt
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER linehaul_receiving_item_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_receiving_item
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER linehaul_receiving_discrepancy_immutable BEFORE UPDATE OR DELETE ON dispatch.linehaul_receiving_discrepancy
 FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();


-- Unapplied assembly. The existing deferred completion/row guards must be
-- extended and verified before this becomes a Flyway resource or is installed.
CREATE FUNCTION dispatch.linehaul_transport_allowed(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_trip UUID)
RETURNS BOOLEAN LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT coalesce(identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment)
  AND EXISTS(SELECT 1 FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_assignment a ON a.id=t.assignment_id
   WHERE t.id=p_trip AND a.driver_id=p_actor AND dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,t.destination_site_id) IS NOT NULL
    AND NOT EXISTS(SELECT 1 FROM unnest(ARRAY[t.origin_site_id,t.destination_site_id]) endpoint(id)
     WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=endpoint.id
      AND g.permission='LINEHAUL_TRANSPORT' AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()))),FALSE)
$$;

CREATE FUNCTION dispatch.linehaul_transport_admit(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT coalesce(identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment),FALSE)
 THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
END $$;

CREATE FUNCTION dispatch.linehaul_complete_transport(p_receipt dispatch.station_command_receipt)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;r dispatch.linehaul_trip_revision;
 event dispatch.linehaul_transport_event;handover dispatch.custody_movement;departure dispatch.linehaul_transport_event;
 m dispatch.station_manifest;expected INTEGER;kind TEXT;BEGIN
 IF p_receipt.operation NOT IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') OR p_receipt.permission<>'LINEHAUL_TRANSPORT'
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 kind:=substring(p_receipt.operation FROM 11);
 PERFORM dispatch.linehaul_transport_admit(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment);
 PERFORM dispatch.linehaul_validate_transport_command(kind,p_receipt.facts->'command');
 t:=dispatch.linehaul_transport_trip(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_receipt.target_id);
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 SELECT * INTO r FROM dispatch.linehaul_trip_revision WHERE id=t.revision_id;
 SELECT * INTO event FROM dispatch.linehaul_transport_event WHERE id=(p_receipt.facts->>'eventId')::UUID;
 SELECT * INTO handover FROM dispatch.custody_movement WHERE id=event.handover_id AND movement_kind='OUTBOUND_HANDOVER';
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
 IF event.id IS NULL OR handover.id IS NULL OR r.id IS NULL OR a.id IS NULL OR m.id IS NULL
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_receipt.facts)k) IS DISTINCT FROM ARRAY['command','eventId','handoverId']::TEXT[]
  OR event.kind<>kind OR event.trip_id<>t.id OR event.trip_version<>t.version
  OR event.assignment_id<>a.id OR event.assignment_version<>a.version OR event.seal_id<>t.seal_id
  OR event.receipt_site_id<>t.origin_site_id OR event.destination_site_id<>t.destination_site_id
  OR event.id IS DISTINCT FROM(p_receipt.facts->>'eventId')::UUID
  OR event.handover_id IS DISTINCT FROM(p_receipt.facts->>'handoverId')::UUID OR handover.trip_id<>t.id OR handover.assignment_id<>a.id
  OR handover.driver_id<>p_receipt.actor_id OR handover.environment<>p_receipt.environment
  OR ROW(event.actor_id,event.session_id,event.security_version,event.request_id,event.environment,event.operation_key,event.occurred_at)
   IS DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.environment,p_receipt.operation_key,p_receipt.created_at)
  OR p_receipt.site_id<>t.origin_site_id OR p_receipt.result_version<>t.version
  OR(p_receipt.facts->'command'->>'tripId')::UUID<>t.id OR(p_receipt.facts->'command'->>'expectedVersion')::BIGINT<>t.version-1
  OR r.trip_id<>t.id OR r.version<>t.version OR r.assignment_id<>a.id OR r.actor_id<>p_receipt.actor_id
  OR r.site_id<>p_receipt.site_id OR r.operation_key<>p_receipt.operation_key OR r.recorded_at<>p_receipt.created_at
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_transport_event x WHERE x.id=event.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip_revision x WHERE x.id=r.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR p_receipt.input_digest<>sha256(convert_to(jsonb_build_array('LINEHAUL_TRANSPORT_V1',p_receipt.actor_id,p_receipt.environment,kind,p_receipt.facts->'command')::TEXT,'UTF8'))
 THEN RAISE EXCEPTION 'TRANSPORT_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 IF kind='DEPART' THEN
  IF t.state<>'IN_TRANSIT' OR event.departure_event_id IS NOT NULL OR event.trip_version<>handover.trip_version+1 OR event.occurred_at<handover.occurred_at
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 ELSE
  SELECT * INTO departure FROM dispatch.linehaul_transport_event WHERE id=event.departure_event_id;
  IF t.state<>'ARRIVED' OR departure.id IS NULL OR departure.kind<>'DEPART' OR departure.trip_id<>t.id
   OR departure.assignment_id<>a.id OR departure.assignment_version<>a.version OR departure.handover_id<>handover.id
   OR departure.trip_version<>event.trip_version-1 OR departure.occurred_at>event.occurred_at OR departure.environment<>event.environment
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
 PERFORM dispatch.linehaul_handover_manifest(t.id);
 expected:=(SELECT count(*) FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id);
 IF cardinality(dispatch.linehaul_transport_held(t.id))<>expected OR expected NOT BETWEEN 1 AND 200
  OR(SELECT count(*) FROM dispatch.linehaul_shipment_occurrence e WHERE e.transport_event_id=event.id)
   <>(SELECT count(DISTINCT i.shipment_id) FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id)
  OR EXISTS(SELECT 1 FROM dispatch.linehaul_shipment_occurrence e WHERE e.transport_event_id=event.id AND(
   e.trip_id<>t.id OR e.movement_id<>handover.id OR e.receiving_receipt_id IS NOT NULL OR e.environment<>p_receipt.environment
   OR e.event_type<>CASE WHEN kind='DEPART' THEN 'DEPARTED' ELSE 'ARRIVED' END OR e.occurred_at<>event.occurred_at
   OR e.site_code<>(SELECT site.code FROM dispatch.carrier_site site WHERE site.id=CASE WHEN kind='DEPART' THEN t.origin_site_id ELSE t.destination_site_id END)
   OR e.parcel_ids IS DISTINCT FROM ARRAY(SELECT i.parcel_id FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id AND i.shipment_id=e.shipment_id ORDER BY i.parcel_id)))
 THEN RAISE EXCEPTION 'TRANSPORT_EXACT_SOURCE_REQUIRED' USING ERRCODE='23514';END IF;
 IF p_receipt.result->'workspace' IS DISTINCT FROM dispatch.linehaul_transport_workspace(t.id,t.version)
  OR p_receipt.result->'receipt' IS DISTINCT FROM jsonb_build_object('operationId',p_receipt.operation_key,'targetId',t.id,
   'operation',p_receipt.operation,'committedVersion',t.version,'outcome','COMMITTED','replayed',FALSE)
 THEN RAISE EXCEPTION 'TRANSPORT_RESULT_REQUIRED' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit audit WHERE audit.id=p_receipt.audit_id
  AND ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
   IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at)
  AND audit.xmin::TEXT=pg_current_xact_id()::TEXT)
 THEN RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_transport_trip(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_trip UUID)
RETURNS dispatch.linehaul_trip LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;BEGIN
 SELECT lt.* INTO t FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id
  WHERE lt.id=p_trip AND a.driver_id=p_actor;
 IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF NOT dispatch.linehaul_transport_allowed(p_actor,p_session,p_auth,p_environment,t.id)
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 RETURN t;
END $$;

CREATE FUNCTION dispatch.linehaul_lifecycle_state(p_trip UUID,p_version BIGINT) RETURNS TEXT LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT CASE
 WHEN EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_receipt r WHERE r.trip_id=t.id AND r.trip_version<=p_version) THEN
  CASE WHEN(SELECT count(*) FROM dispatch.linehaul_receiving_item i JOIN dispatch.linehaul_receiving_receipt r ON r.id=i.receipt_id
    WHERE i.trip_id=t.id AND r.trip_version<=p_version)=(SELECT count(*) FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id)
   THEN 'RECEIVED' ELSE 'RECEIVING' END
 WHEN EXISTS(SELECT 1 FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='ARRIVE' AND e.trip_version<=p_version) THEN 'ARRIVED'
 WHEN EXISTS(SELECT 1 FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='DEPART' AND e.trip_version<=p_version) THEN 'IN_TRANSIT'
 WHEN EXISTS(SELECT 1 FROM dispatch.custody_movement c WHERE c.trip_id=t.id AND c.movement_kind='OUTBOUND_HANDOVER' AND c.trip_version<=p_version) THEN 'HANDOVER_CONFIRMED'
 ELSE 'ASSIGNED' END
 FROM dispatch.linehaul_trip t JOIN dispatch.station_manifest m ON m.id=t.manifest_id WHERE t.id=p_trip
$$;

CREATE FUNCTION dispatch.linehaul_lifecycle_trip_json(p_trip UUID,p_version BIGINT) RETURNS JSONB LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_set(dispatch.linehaul_trip_json(p_trip,p_version),'{state}',to_jsonb(dispatch.linehaul_lifecycle_state(p_trip,p_version)))
$$;
CREATE FUNCTION dispatch.linehaul_lifecycle_summary(p_trip UUID,p_version BIGINT) RETURNS JSONB LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT(j-ARRAY['items','seal','provenance'])||jsonb_build_object('sealId',j->'seal'->'id','itemCount',jsonb_array_length(j->'items'))
 FROM(SELECT dispatch.linehaul_lifecycle_trip_json(p_trip,p_version) j)x
$$;

CREATE FUNCTION dispatch.linehaul_transport_event_json(p_event UUID) RETURNS JSONB LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('id',e.id,'operation',e.kind,'tripVersion',e.trip_version,'occurredAt',e.occurred_at,
  'handoverId',e.handover_id,'departureEventId',e.departure_event_id) FROM dispatch.linehaul_transport_event e WHERE e.id=p_event
$$;

CREATE FUNCTION dispatch.linehaul_transport_held(p_trip UUID) RETURNS UUID[] LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT coalesce(array_agg(c.parcel_id ORDER BY c.parcel_id),'{}'::UUID[])
 FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_assignment a ON a.id=t.assignment_id
 JOIN dispatch.custody_movement movement ON movement.trip_id=t.id AND movement.movement_kind='OUTBOUND_HANDOVER'
 JOIN dispatch.custody_movement_item item ON item.movement_id=movement.id
 JOIN dispatch.pilot_custody c ON c.parcel_id=item.parcel_id AND c.shipment_id=item.shipment_id
  AND c.current_movement_id=movement.id AND c.custody_version=item.current_version
  AND c.current_holder_kind='COURIER' AND c.current_courier_id=a.driver_id
 WHERE t.id=p_trip
$$;

CREATE FUNCTION dispatch.linehaul_transport_workspace(p_trip UUID,p_version BIGINT) RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE trip JSONB;handover UUID;departure UUID;arrival UUID;held UUID[];BEGIN
 trip:=dispatch.linehaul_lifecycle_trip_json(p_trip,p_version);
 IF trip IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 SELECT m.id INTO handover FROM dispatch.custody_movement m WHERE m.trip_id=p_trip AND m.movement_kind='OUTBOUND_HANDOVER' AND m.trip_version<=p_version;
 SELECT e.id INTO departure FROM dispatch.linehaul_transport_event e WHERE e.trip_id=p_trip AND e.kind='DEPART' AND e.trip_version<=p_version;
 SELECT e.id INTO arrival FROM dispatch.linehaul_transport_event e WHERE e.trip_id=p_trip AND e.kind='ARRIVE' AND e.trip_version<=p_version;
 held:=dispatch.linehaul_transport_held(p_trip);
 RETURN jsonb_build_object('schemaVersion','LINEHAUL_TRANSPORT_1','trip',trip,'handoverId',handover,
  'departure',dispatch.linehaul_transport_event_json(departure),'arrival',dispatch.linehaul_transport_event_json(arrival),
  'courierHeldParcelIds',to_jsonb(held),'canDepart',trip->>'state'='HANDOVER_CONFIRMED' AND cardinality(held)=jsonb_array_length(trip->'items'),
  'canArrive',trip->>'state'='IN_TRANSIT' AND cardinality(held)=jsonb_array_length(trip->'items'));
END $$;

CREATE FUNCTION dispatch.linehaul_validate_transport_command(p_operation TEXT,p_input JSONB) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF p_operation IS NULL OR p_operation NOT IN('DEPART','ARRIVE') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['expectedVersion','tripId']::TEXT[]
  OR jsonb_typeof(p_input->'tripId') IS DISTINCT FROM 'string' OR p_input->>'tripId' !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
  OR p_input->>'tripId'='00000000-0000-0000-0000-000000000000' OR jsonb_typeof(p_input->'expectedVersion') IS DISTINCT FROM 'number'
  OR p_input->>'expectedVersion' !~ '^[1-9][0-9]{0,15}$' OR(p_input->>'expectedVersion')::BIGINT NOT BETWEEN 1 AND 9007199254740990
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_transport_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;r dispatch.station_command_receipt;trip UUID;key UUID;command JSONB;
 page_size INTEGER;after_id UUID;items JSONB:='[]'::JSONB;seen BIGINT:=0;total BIGINT:=0;last_id UUID;next_id UUID;BEGIN
 PERFORM dispatch.linehaul_transport_admit(p_actor,p_session,p_auth,p_environment);
 IF p_mode IS NULL OR p_mode NOT IN('LIST','DETAIL','COMMAND','REPLAY') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_mode='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['tripId']::TEXT[]
   OR jsonb_typeof(p_input->'tripId') IS DISTINCT FROM 'string' OR(p_input->>'tripId')::UUID='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  t:=dispatch.linehaul_transport_trip(p_actor,p_session,p_auth,p_environment,(p_input->>'tripId')::UUID);
  RETURN dispatch.linehaul_transport_workspace(t.id,t.version);
 ELSIF p_mode IN('COMMAND','REPLAY') THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM
   (CASE WHEN p_mode='COMMAND' THEN ARRAY['key']::TEXT[] ELSE ARRAY['command','key','operation']::TEXT[] END)
   OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string' OR(p_input->>'key')::UUID='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  key:=(p_input->>'key')::UUID;
  IF p_mode='REPLAY' THEN
   command:=p_input->'command';PERFORM dispatch.linehaul_validate_transport_command(p_input->>'operation',command);
   t:=dispatch.linehaul_transport_trip(p_actor,p_session,p_auth,p_environment,(command->>'tripId')::UUID);
  END IF;
  SELECT * INTO r FROM dispatch.station_command_receipt receipt WHERE receipt.actor_id=p_actor AND receipt.operation_key=key
   AND receipt.operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM','TRANSPORT_DEPART','TRANSPORT_ARRIVE');
  IF r.operation_key IS NULL THEN
   IF p_mode='REPLAY' THEN RETURN jsonb_build_object('result',NULL);END IF;
   RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';
  END IF;
  IF r.operation NOT IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') THEN
   IF p_mode='REPLAY' THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
   RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';
  END IF;
  t:=dispatch.linehaul_transport_trip(p_actor,p_session,p_auth,p_environment,r.target_id);
  IF r.environment<>p_environment OR(p_mode='REPLAY' AND(r.operation<>'TRANSPORT_'||(p_input->>'operation') OR r.facts->'command' IS DISTINCT FROM command))
  THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  IF p_mode='REPLAY' THEN RETURN jsonb_build_object('result',jsonb_set(r.result,'{receipt,replayed}','true'::JSONB));END IF;
  RETURN jsonb_set(r.result,'{receipt,replayed}','true'::JSONB);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[]
  OR jsonb_typeof(p_input->'after') NOT IN('string','null') OR jsonb_typeof(p_input->'limit') IS DISTINCT FROM 'number'
  OR p_input->>'limit' !~ '^[0-9]{1,2}$' OR(p_input->>'limit')::INTEGER NOT BETWEEN 1 AND 50
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 after_id:=(p_input->>'after')::UUID;page_size:=(p_input->>'limit')::INTEGER;
 IF after_id='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF(SELECT count(DISTINCT g.site_id) FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.permission='LINEHAUL_TRANSPORT'
  AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()
  AND NOT EXISTS(SELECT 1 FROM unnest(ARRAY['SITE_READ','LINEHAUL_TRIP_READ'])required(permission)
   WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment x WHERE x.account_id=p_actor AND x.site_id=g.site_id AND x.permission=required.permission
    AND x.state='ACTIVE' AND x.effective_from<=clock_timestamp() AND x.effective_to>clock_timestamp())))<2
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id WHERE a.driver_id=p_actor ORDER BY lt.id LOOP
  IF NOT dispatch.linehaul_transport_allowed(p_actor,p_session,p_auth,p_environment,t.id) THEN CONTINUE;END IF;
  total:=total+1;
  IF after_id IS NULL OR t.id>after_id THEN
   seen:=seen+1;IF seen<=page_size THEN items:=items||jsonb_build_array(dispatch.linehaul_lifecycle_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;
  END IF;
 END LOOP;
 RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id);
END $$;

CREATE FUNCTION dispatch.linehaul_transport_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_key UUID,p_request UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;m dispatch.station_manifest;handover dispatch.custody_movement;
 departure dispatch.linehaul_transport_event;replay JSONB;event UUID:=gen_random_uuid();revision UUID:=gen_random_uuid();audit UUID:=gen_random_uuid();
 stamp TIMESTAMPTZ;result JSONB;hash BYTEA;position BIGINT;item RECORD;BEGIN
 PERFORM dispatch.linehaul_transport_admit(p_actor,p_session,p_auth,p_environment);
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_validate_transport_command(p_operation,p_input);
 replay:=dispatch.linehaul_transport_read(p_actor,p_session,p_auth,p_environment,'REPLAY',jsonb_build_object('key',p_key,'operation',p_operation,'command',p_input));
 IF replay->'result' IS DISTINCT FROM 'null'::JSONB THEN RETURN replay->'result';END IF;
 t:=dispatch.linehaul_transport_trip(p_actor,p_session,p_auth,p_environment,(p_input->>'tripId')::UUID);
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=t.id FOR UPDATE;
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
 IF t.version<>(p_input->>'expectedVersion')::BIGINT THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF(p_operation='DEPART' AND t.state<>'HANDOVER_CONFIRMED') OR(p_operation='ARRIVE' AND t.state<>'IN_TRANSIT')
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 SELECT * INTO handover FROM dispatch.custody_movement cm WHERE cm.trip_id=t.id AND cm.movement_kind='OUTBOUND_HANDOVER';
 IF handover.id IS NULL OR handover.assignment_id<>a.id OR handover.driver_id<>p_actor OR handover.environment<>p_environment
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_handover_manifest(t.id);
 FOR item IN SELECT i.parcel_id FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id ORDER BY i.parcel_id LOOP
  PERFORM 1 FROM dispatch.pilot_custody c WHERE c.parcel_id=item.parcel_id FOR UPDATE;
 END LOOP;
 IF cardinality(dispatch.linehaul_transport_held(t.id))<>(SELECT count(*) FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id)
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();
 IF p_operation='ARRIVE' THEN
  SELECT * INTO departure FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='DEPART';
  IF departure.id IS NULL OR departure.assignment_id<>a.id OR departure.handover_id<>handover.id OR departure.occurred_at>stamp OR departure.trip_version<>t.version
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
 INSERT INTO dispatch.linehaul_trip_revision VALUES(revision,t.id,t.version+1,a.id,p_actor,t.origin_site_id,p_key,stamp);
 INSERT INTO dispatch.linehaul_transport_event VALUES(event,t.id,t.version+1,a.id,a.version,t.origin_site_id,t.destination_site_id,t.seal_id,
  p_operation,p_actor,p_session,p_auth,p_request,p_environment,p_key,stamp,handover.id,departure.id);
 UPDATE dispatch.linehaul_trip trip SET version=t.version+1,revision_id=revision,state=CASE WHEN p_operation='DEPART' THEN 'IN_TRANSIT' ELSE 'ARRIVED' END,
  updated_by=p_actor,updated_at=stamp WHERE trip.id=t.id;
 -- No custody UPDATE: milestones are actual Driver attestations, not receiving.
 FOR item IN SELECT i.shipment_id,array_agg(i.parcel_id ORDER BY i.parcel_id) parcels FROM dispatch.custody_movement_item i
  WHERE i.movement_id=handover.id GROUP BY i.shipment_id ORDER BY i.shipment_id LOOP
  SELECT coalesce(max(e.position),0)+1 INTO position FROM dispatch.linehaul_shipment_occurrence e;
  INSERT INTO dispatch.linehaul_shipment_occurrence VALUES(gen_random_uuid(),position,item.shipment_id,handover.id,t.id,
   CASE WHEN p_operation='DEPART' THEN 'DEPARTED' ELSE 'ARRIVED' END,stamp,
   (SELECT site.code FROM dispatch.carrier_site site WHERE site.id=CASE WHEN p_operation='DEPART' THEN t.origin_site_id ELSE t.destination_site_id END),
   p_environment,item.parcels,event,NULL);
 END LOOP;
 hash:=sha256(convert_to(jsonb_build_array('LINEHAUL_TRANSPORT_V1',p_actor,p_environment,p_operation,p_input)::TEXT,'UTF8'));
 result:=jsonb_build_object('workspace',dispatch.linehaul_transport_workspace(t.id,t.version+1),
  'receipt',jsonb_build_object('operationId',p_key,'targetId',t.id,'operation','TRANSPORT_'||p_operation,'committedVersion',t.version+1,'outcome','COMMITTED','replayed',FALSE));
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,t.origin_site_id,p_key,p_session,p_auth,p_request,p_environment,'TRANSPORT_'||p_operation,
  'LINEHAUL_TRANSPORT',hash,t.id,t.version+1,result,jsonb_build_object('command',p_input,'eventId',event,'handoverId',handover.id),audit,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,t.origin_site_id,p_key,p_session,p_auth,p_request,'TRANSPORT_'||p_operation,t.id,t.version+1,hash,stamp);
 RETURN result;
END $$;


-- Forward OPS08 core: native transport, actual destination receiving and retained
-- lifecycle metadata. Activation flags and consumer composition remain explicit.
CREATE FUNCTION dispatch.linehaul_receiving_allowed(p_actor UUID,p_site UUID,p_environment TEXT,p_permission TEXT)
RETURNS BOOLEAN LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT coalesce(p_permission IN('RECEIVING_READ','RECEIVING_CONFIRM') AND EXISTS(
  SELECT 1 FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
  WHERE s.id=p_site AND s.type IN('STATION','HUB') AND v.environment=p_environment AND v.state='ACTIVE'
   AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
   AND v.effective_from<=clock_timestamp() AND(v.effective_to IS NULL OR v.effective_to>clock_timestamp())
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=clock_timestamp()))
 AND NOT EXISTS(SELECT 1 FROM unnest(ARRAY['SITE_READ','RECEIVING_READ',p_permission])needed(permission)
  WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=p_site
   AND g.permission=needed.permission AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp())),FALSE)
$$;

CREATE FUNCTION dispatch.linehaul_receiving_admit(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_write BOOLEAN)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT coalesce(identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment),FALSE)
 THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
 IF NOT dispatch.linehaul_receiving_allowed(p_actor,p_site,p_environment,CASE WHEN p_write THEN 'RECEIVING_CONFIRM' ELSE 'RECEIVING_READ' END)
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_complete_receiving(p_receipt dispatch.station_command_receipt)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;m dispatch.station_manifest;arrival dispatch.linehaul_transport_event;
 scan dispatch.linehaul_receiving_scan;received dispatch.linehaul_receiving_receipt;movement dispatch.custody_movement;outbound dispatch.custody_movement;
 command JSONB;operation TEXT;before_remaining UUID[];selected UUID[];accepted UUID[];expected UUID[];before_reconciliation JSONB;parcel UUID;shipment UUID;classification TEXT;v_site_code TEXT;BEGIN
 IF p_receipt.operation NOT IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') OR p_receipt.permission<>'RECEIVING_CONFIRM'
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 operation:=substring(p_receipt.operation FROM 11);command:=p_receipt.facts->'command';
 PERFORM dispatch.linehaul_receiving_admit(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_receipt.site_id,TRUE);
 PERFORM dispatch.linehaul_validate_receiving_command(operation,command);
 t:=dispatch.linehaul_receiving_trip(p_receipt.site_id,p_receipt.target_id,p_receipt.environment);
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
 SELECT e.* INTO arrival FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='ARRIVE';
 SELECT * INTO outbound FROM dispatch.custody_movement cm WHERE cm.trip_id=t.id AND cm.movement_kind='OUTBOUND_HANDOVER';
 SELECT s.code INTO v_site_code FROM dispatch.carrier_site s WHERE s.id=p_receipt.site_id;
 IF a.id IS NULL OR m.id IS NULL OR arrival.id IS NULL OR outbound.id IS NULL OR a.driver_id=p_receipt.actor_id
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_receipt.facts)k) IS DISTINCT FROM ARRAY['arrivalId','command','expectedRemaining','movementId','receivingReceiptId','scanId']::TEXT[]
  OR arrival.id IS DISTINCT FROM(p_receipt.facts->>'arrivalId')::UUID OR arrival.handover_id<>outbound.id OR arrival.assignment_id<>a.id OR arrival.assignment_version<>a.version
  OR(command->>'tripId')::UUID IS DISTINCT FROM t.id OR t.version<>p_receipt.result_version
  OR t.version<>(command->>'expectedVersion')::BIGINT+(CASE WHEN operation='CONFIRM' THEN 1 ELSE 0 END)
  OR p_receipt.input_digest<>sha256(convert_to(jsonb_build_array('LINEHAUL_RECEIVING_V1',p_receipt.actor_id,p_receipt.environment,p_receipt.site_id,operation,command)::TEXT,'UTF8'))
 THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 SELECT array_agg(i.parcel_id ORDER BY i.parcel_id) INTO expected FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id;
 before_remaining:=ARRAY(SELECT i.parcel_id FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id
  AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_item accepted_item JOIN dispatch.linehaul_receiving_receipt old_receipt ON old_receipt.id=accepted_item.receipt_id
   WHERE accepted_item.trip_id=t.id AND accepted_item.parcel_id=i.parcel_id AND old_receipt.trip_version<=(command->>'expectedVersion')::BIGINT) ORDER BY i.parcel_id);
 IF cardinality(before_remaining) NOT BETWEEN 1 AND 200 OR p_receipt.facts->'expectedRemaining' IS DISTINCT FROM to_jsonb(before_remaining)
 THEN RAISE EXCEPTION 'RECEIVING_EXACT_SOURCE_REQUIRED' USING ERRCODE='23514';END IF;
 before_reconciliation:=dispatch.linehaul_receiving_reconciliation(t.id,p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,before_remaining);
 IF operation='SCAN' THEN
  SELECT * INTO scan FROM dispatch.linehaul_receiving_scan WHERE id=(p_receipt.facts->>'scanId')::UUID;
  IF scan.id IS NULL OR ROW(scan.trip_id,scan.trip_version,scan.arrival_id,scan.assignment_id,scan.assignment_version,scan.site_id,scan.seal_id,
   scan.actor_id,scan.session_id,scan.security_version,scan.request_id,scan.environment,scan.operation_key,scan.observed_at,scan.kind,scan.scan_value)
   IS DISTINCT FROM ROW(t.id,t.version,arrival.id,a.id,a.version,p_receipt.site_id,t.seal_id,
   p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.environment,p_receipt.operation_key,p_receipt.created_at,command->'scan'->>'kind',command->'scan'->>'value')
   OR p_receipt.facts->'receivingReceiptId' IS DISTINCT FROM 'null'::JSONB OR p_receipt.facts->'movementId' IS DISTINCT FROM 'null'::JSONB
   OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan x WHERE x.id=scan.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  THEN RAISE EXCEPTION 'RECEIVING_SCAN_REQUIRED' USING ERRCODE='23514';END IF;
  IF scan.kind='SEAL' THEN classification:=CASE WHEN scan.scan_value=t.seal_id::TEXT THEN 'MATCHED' ELSE 'SEAL_MISMATCH' END;
  ELSE
   IF scan.scan_value ~ '^AP-P-[0-9a-f]{32}$' THEN
    parcel:=substring(scan.scan_value FROM 6)::UUID;SELECT i.shipment_id INTO shipment FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id AND i.parcel_id=parcel;
   END IF;
   IF shipment IS NULL THEN parcel:=NULL;classification:='EXTRA';
   ELSIF parcel=ANY(before_remaining) THEN classification:='MATCHED';ELSE classification:='ALREADY_RECEIVED';END IF;
  END IF;
  IF ROW(scan.classification,scan.parcel_id,scan.shipment_id) IS DISTINCT FROM ROW(classification,parcel,shipment)
  THEN RAISE EXCEPTION 'RECEIVING_SCAN_REQUIRED' USING ERRCODE='23514';END IF;
 ELSE
  selected:=ARRAY(SELECT id::UUID FROM jsonb_array_elements_text(command->'scanIds')id ORDER BY id::UUID);
  IF p_receipt.facts->'scanId' IS DISTINCT FROM 'null'::JSONB OR EXISTS(SELECT 1 FROM unnest(selected)wanted(id)
   LEFT JOIN dispatch.linehaul_receiving_scan s ON s.id=wanted.id WHERE s.id IS NULL
   OR ROW(s.trip_id,s.arrival_id,s.assignment_id,s.assignment_version,s.site_id,s.seal_id,s.actor_id,s.session_id,s.security_version,s.environment)
    IS DISTINCT FROM ROW(t.id,arrival.id,a.id,a.version,p_receipt.site_id,t.seal_id,p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment)
   OR s.trip_version>(command->>'expectedVersion')::BIGINT OR s.observed_at>p_receipt.created_at)
  THEN RAISE EXCEPTION 'RECEIVING_SCAN_REQUIRED' USING ERRCODE='23514';END IF;
  IF operation='RECONCILE' THEN
   IF p_receipt.facts->'receivingReceiptId' IS DISTINCT FROM 'null'::JSONB OR p_receipt.facts->'movementId' IS DISTINCT FROM 'null'::JSONB
    OR EXISTS(SELECT 1 FROM jsonb_array_elements_text(command->'damagedParcelIds')damaged
     WHERE NOT(damaged::UUID=ANY(before_remaining)) OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.id=ANY(selected)
      AND s.kind='PARCEL' AND s.classification='MATCHED' AND s.parcel_id=damaged::UUID))
   THEN RAISE EXCEPTION 'RECEIVING_RECONCILIATION_REQUIRED' USING ERRCODE='23514';END IF;
  ELSE
   SELECT * INTO received FROM dispatch.linehaul_receiving_receipt WHERE id=(p_receipt.facts->>'receivingReceiptId')::UUID;
   SELECT * INTO movement FROM dispatch.custody_movement WHERE id=received.movement_id;
   SELECT coalesce(array_agg(DISTINCT s.parcel_id ORDER BY s.parcel_id),'{}'::UUID[]) INTO accepted FROM dispatch.linehaul_receiving_scan s
    WHERE s.id=ANY(selected) AND s.kind='PARCEL' AND s.classification='MATCHED' AND s.parcel_id=ANY(before_remaining)
     AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_discrepancy d WHERE d.trip_id=t.id AND d.kind='DAMAGED' AND d.state='OPEN' AND d.parcel_id=s.parcel_id);
   IF received.id IS NULL OR movement.id IS NULL OR cardinality(accepted)=0
    OR ROW(received.trip_id,received.trip_version,received.arrival_id,received.assignment_id,received.assignment_version,received.site_id,received.seal_id,
     received.actor_id,received.session_id,received.security_version,received.request_id,received.environment,received.operation_key,received.confirmed_at)
     IS DISTINCT FROM ROW(t.id,t.version,arrival.id,a.id,a.version,p_receipt.site_id,t.seal_id,
     p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.environment,p_receipt.operation_key,p_receipt.created_at)
    OR received.expected_remaining IS DISTINCT FROM before_remaining OR received.accepted_parcel_ids IS DISTINCT FROM accepted OR received.scan_ids IS DISTINCT FROM selected
    OR received.reconciliation IS DISTINCT FROM before_reconciliation OR movement.id IS DISTINCT FROM(p_receipt.facts->>'movementId')::UUID
    OR ROW(movement.trip_id,movement.trip_version,movement.assignment_id,movement.origin_site_id,movement.driver_id,movement.ops_confirmation_id,movement.driver_confirmation_id,
     movement.environment,movement.occurred_at,movement.movement_kind,movement.receiving_receipt_id)
     IS DISTINCT FROM ROW(t.id,t.version,a.id,t.origin_site_id,a.driver_id,outbound.ops_confirmation_id,outbound.driver_confirmation_id,
     p_receipt.environment,p_receipt.created_at,'DESTINATION_RECEIVING'::TEXT,received.id)
    OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.id=ANY(selected) AND s.kind='SEAL' AND s.classification='MATCHED' AND s.scan_value=t.seal_id::TEXT)
    OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_receipt x WHERE x.id=received.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
    OR NOT EXISTS(SELECT 1 FROM dispatch.custody_movement x WHERE x.id=movement.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
    OR t.state IS DISTINCT FROM(CASE WHEN cardinality(accepted)=cardinality(before_remaining) THEN 'RECEIVED' ELSE 'RECEIVING' END)
   THEN RAISE EXCEPTION 'RECEIVING_CONFIRMATION_REQUIRED' USING ERRCODE='23514';END IF;
   IF(SELECT count(*) FROM dispatch.linehaul_receiving_item i WHERE i.receipt_id=received.id)<>cardinality(accepted)
    OR(SELECT count(*) FROM dispatch.custody_movement_item i WHERE i.movement_id=movement.id)<>cardinality(accepted)
    OR EXISTS(SELECT 1 FROM unnest(accepted)expected_item(id)
     LEFT JOIN dispatch.linehaul_receiving_item i ON i.receipt_id=received.id AND i.parcel_id=expected_item.id
     LEFT JOIN dispatch.station_manifest_item source ON source.revision_id=m.revision_id AND source.parcel_id=i.parcel_id
     LEFT JOIN dispatch.custody_movement_item previous ON previous.movement_id=outbound.id AND previous.parcel_id=i.parcel_id
     LEFT JOIN dispatch.custody_movement_item current_item ON current_item.movement_id=movement.id AND current_item.parcel_id=i.parcel_id
     LEFT JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id
     LEFT JOIN dispatch.linehaul_receiving_scan s ON s.id=i.scan_id
     WHERE i.parcel_id IS NULL OR source.parcel_id IS NULL OR previous.parcel_id IS NULL OR current_item.parcel_id IS NULL OR c.parcel_id IS NULL OR s.id IS NULL
      OR i.trip_id<>t.id OR i.movement_id<>movement.id OR i.shipment_id<>source.shipment_id OR i.previous_version<>previous.current_version OR i.current_version<>i.previous_version+1
      OR current_item.shipment_id<>i.shipment_id OR current_item.previous_version<>i.previous_version OR current_item.current_version<>i.current_version
      OR c.current_holder_kind<>'SITE' OR c.current_site_code IS DISTINCT FROM v_site_code OR c.current_courier_id IS NOT NULL OR c.current_movement_id<>movement.id OR c.custody_version<>i.current_version
      OR s.id<>ALL(selected) OR s.kind<>'PARCEL' OR s.classification<>'MATCHED' OR s.parcel_id<>i.parcel_id OR s.shipment_id<>i.shipment_id
      OR i.xmin::TEXT<>pg_current_xact_id()::TEXT OR current_item.xmin::TEXT<>pg_current_xact_id()::TEXT)
    OR EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation old_projection WHERE old_projection.parcel_id=ANY(accepted) AND old_projection.manifest_id=t.manifest_id)
   THEN RAISE EXCEPTION 'RECEIVING_EXACT_CUSTODY_REQUIRED' USING ERRCODE='23514';END IF;
   IF(SELECT count(*) FROM dispatch.linehaul_shipment_occurrence e WHERE e.receiving_receipt_id=received.id)
     <>(SELECT count(DISTINCT i.shipment_id) FROM dispatch.linehaul_receiving_item i WHERE i.receipt_id=received.id)
    OR EXISTS(SELECT 1 FROM dispatch.linehaul_shipment_occurrence e WHERE e.receiving_receipt_id=received.id AND(
     e.trip_id<>t.id OR e.movement_id<>movement.id OR e.transport_event_id IS NOT NULL OR e.event_type<>'RECEIVING_CONFIRMED'
     OR e.environment<>p_receipt.environment OR e.occurred_at<>p_receipt.created_at OR e.site_code<>v_site_code
     OR e.parcel_ids IS DISTINCT FROM ARRAY(SELECT i.parcel_id FROM dispatch.linehaul_receiving_item i WHERE i.receipt_id=received.id AND i.shipment_id=e.shipment_id ORDER BY i.parcel_id)))
   THEN RAISE EXCEPTION 'RECEIVING_EXACT_SOURCE_REQUIRED' USING ERRCODE='23514';END IF;
  END IF;
 END IF;
 PERFORM dispatch.linehaul_receiving_verify_cases(p_receipt,before_remaining,before_reconciliation);
 IF p_receipt.result->'workspace' IS DISTINCT FROM dispatch.linehaul_receiving_workspace(t.id,t.version,p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment)
  OR p_receipt.result->'receipt' IS DISTINCT FROM jsonb_build_object('operationId',p_receipt.operation_key,'targetId',t.id,'operation',p_receipt.operation,
   'committedVersion',t.version,'outcome','COMMITTED','replayed',FALSE)
 THEN RAISE EXCEPTION 'RECEIVING_RESULT_REQUIRED' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit audit WHERE audit.id=p_receipt.audit_id
  AND ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
   IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at)
  AND audit.xmin::TEXT=pg_current_xact_id()::TEXT)
 THEN RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_receiving_verify_cases(p_receipt dispatch.station_command_receipt,p_remaining UUID[],p_reconciliation JSONB)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;expected UUID[];d dispatch.linehaul_receiving_discrepancy;operation TEXT;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_receipt.target_id;operation:=substring(p_receipt.operation FROM 11);
 SELECT array_agg(i.parcel_id ORDER BY i.parcel_id) INTO expected FROM dispatch.station_manifest m JOIN dispatch.station_manifest_item i ON i.revision_id=m.revision_id WHERE m.id=t.manifest_id;
 FOR d IN SELECT discrepancy.* FROM dispatch.linehaul_receiving_discrepancy discrepancy
  WHERE discrepancy.actor_id=p_receipt.actor_id AND discrepancy.site_id=p_receipt.site_id AND discrepancy.operation_key=p_receipt.operation_key LOOP
  IF ROW(d.trip_id,d.arrival_id,d.site_id,d.actor_id,d.session_id,d.security_version,d.request_id,d.environment,d.operation_key,d.recorded_at,d.state)
   IS DISTINCT FROM ROW(t.id,(p_receipt.facts->>'arrivalId')::UUID,p_receipt.site_id,p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.environment,p_receipt.operation_key,p_receipt.created_at,'OPEN'::TEXT)
   OR d.receipt_id IS NOT NULL THEN RAISE EXCEPTION 'RECEIVING_DISCREPANCY_REQUIRED' USING ERRCODE='23514';END IF;
  IF d.kind IN('EXTRA','SEAL_MISMATCH') THEN
   IF d.held_parcel_ids IS DISTINCT FROM expected OR d.parcel_id IS NOT NULL OR d.shipment_id IS NOT NULL
    OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.trip_id=t.id AND s.actor_id=p_receipt.actor_id AND s.session_id=p_receipt.session_id AND s.security_version=p_receipt.security_version
     AND((d.kind='EXTRA' AND s.classification='EXTRA' AND s.scan_value=d.extra_locator)
      OR(d.kind='SEAL_MISMATCH' AND s.classification='SEAL_MISMATCH' AND d.extra_locator IS NULL)))
   THEN RAISE EXCEPTION 'RECEIVING_DISCREPANCY_REQUIRED' USING ERRCODE='23514';END IF;
  ELSE
   IF operation='SCAN' OR d.held_parcel_ids IS DISTINCT FROM ARRAY[d.parcel_id] OR NOT(d.parcel_id=ANY(p_remaining))
    OR NOT EXISTS(SELECT 1 FROM dispatch.station_manifest m JOIN dispatch.station_manifest_item i ON i.revision_id=m.revision_id
     WHERE m.id=t.manifest_id AND i.parcel_id=d.parcel_id AND i.shipment_id=d.shipment_id)
    OR(d.kind='MISSING' AND NOT EXISTS(SELECT 1 FROM jsonb_array_elements_text(p_reconciliation->'missingParcelIds')missing WHERE missing::UUID=d.parcel_id))
    OR(d.kind='DAMAGED' AND(operation<>'RECONCILE' OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements_text(p_receipt.facts->'command'->'damagedParcelIds')damaged WHERE damaged::UUID=d.parcel_id)))
   THEN RAISE EXCEPTION 'RECEIVING_DISCREPANCY_REQUIRED' USING ERRCODE='23514';END IF;
  END IF;
 END LOOP;
 IF EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.trip_id=t.id AND s.actor_id=p_receipt.actor_id AND s.session_id=p_receipt.session_id AND s.security_version=p_receipt.security_version
  AND s.classification IN('EXTRA','SEAL_MISMATCH') AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_discrepancy discrepancy
   WHERE discrepancy.trip_id=t.id AND discrepancy.state='OPEN' AND discrepancy.held_parcel_ids=expected
    AND((s.classification='EXTRA' AND discrepancy.kind='EXTRA' AND discrepancy.extra_locator=s.scan_value)
     OR(s.classification='SEAL_MISMATCH' AND discrepancy.kind='SEAL_MISMATCH'))))
 THEN RAISE EXCEPTION 'RECEIVING_DISCREPANCY_REQUIRED' USING ERRCODE='23514';END IF;
 IF operation<>'SCAN' AND EXISTS(SELECT 1 FROM jsonb_array_elements_text(p_reconciliation->'missingParcelIds')missing
  WHERE NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_discrepancy discrepancy WHERE discrepancy.trip_id=t.id AND discrepancy.kind='MISSING'
   AND discrepancy.parcel_id=missing::UUID AND discrepancy.state='OPEN' AND discrepancy.held_parcel_ids=ARRAY[missing::UUID]))
 THEN RAISE EXCEPTION 'RECEIVING_DISCREPANCY_REQUIRED' USING ERRCODE='23514';END IF;
 IF operation='RECONCILE' AND EXISTS(SELECT 1 FROM jsonb_array_elements_text(p_receipt.facts->'command'->'damagedParcelIds')damaged
  WHERE NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_discrepancy discrepancy WHERE discrepancy.trip_id=t.id AND discrepancy.kind='DAMAGED'
   AND discrepancy.parcel_id=damaged::UUID AND discrepancy.state='OPEN' AND discrepancy.held_parcel_ids=ARRAY[damaged::UUID]))
 THEN RAISE EXCEPTION 'RECEIVING_DISCREPANCY_REQUIRED' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_receiving_trip(p_site UUID,p_trip UUID,p_environment TEXT)
RETURNS dispatch.linehaul_trip LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_transport_event;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip AND destination_site_id=p_site;
 IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 SELECT * INTO a FROM dispatch.linehaul_transport_event WHERE trip_id=t.id AND kind='ARRIVE';
 IF t.state NOT IN('ARRIVED','RECEIVING','RECEIVED') OR a.id IS NULL OR a.assignment_id<>t.assignment_id
  OR a.destination_site_id<>p_site OR a.seal_id<>t.seal_id OR a.environment<>p_environment
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_handover_manifest(t.id);
 RETURN t;
END $$;

CREATE FUNCTION dispatch.linehaul_receiving_remaining(p_trip UUID) RETURNS UUID[] LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT coalesce(array_agg(i.parcel_id ORDER BY i.parcel_id),'{}'::UUID[])
 FROM dispatch.linehaul_trip t JOIN dispatch.station_manifest m ON m.id=t.manifest_id
 JOIN dispatch.station_manifest_item i ON i.revision_id=m.revision_id
 WHERE t.id=p_trip AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_item accepted WHERE accepted.trip_id=t.id AND accepted.parcel_id=i.parcel_id)
$$;

CREATE FUNCTION dispatch.linehaul_receiving_reconciliation(p_trip UUID,p_actor UUID,p_session UUID,p_auth BIGINT,p_remaining UUID[] DEFAULT NULL)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE remaining UUID[];observed UUID[];damaged UUID[];valid UUID[];missing UUID[];extras JSONB;discrepancies JSONB;seal BOOLEAN;BEGIN
 remaining:=coalesce(p_remaining,dispatch.linehaul_receiving_remaining(p_trip));
 SELECT coalesce(array_agg(DISTINCT s.parcel_id ORDER BY s.parcel_id),'{}'::UUID[]) INTO observed
  FROM dispatch.linehaul_receiving_scan s WHERE s.trip_id=p_trip AND s.actor_id=p_actor AND s.session_id=p_session AND s.security_version=p_auth
   AND s.kind='PARCEL' AND s.classification='MATCHED' AND s.parcel_id=ANY(remaining);
 SELECT coalesce(array_agg(DISTINCT d.parcel_id ORDER BY d.parcel_id),'{}'::UUID[]) INTO damaged
  FROM dispatch.linehaul_receiving_discrepancy d WHERE d.trip_id=p_trip AND d.kind='DAMAGED' AND d.state='OPEN' AND d.parcel_id=ANY(remaining);
 valid:=ARRAY(SELECT id FROM unnest(observed)id WHERE NOT(id=ANY(damaged)) ORDER BY id);
 missing:=ARRAY(SELECT id FROM unnest(remaining)id WHERE NOT(id=ANY(observed)) AND NOT(id=ANY(damaged)) ORDER BY id);
 SELECT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.trip_id=p_trip AND s.actor_id=p_actor AND s.session_id=p_session AND s.security_version=p_auth
  AND s.kind='SEAL' AND s.classification='MATCHED') INTO seal;
 SELECT coalesce(jsonb_agg(d.extra_locator ORDER BY d.extra_locator),'[]'::JSONB) INTO extras FROM dispatch.linehaul_receiving_discrepancy d
  WHERE d.trip_id=p_trip AND d.kind='EXTRA' AND d.state='OPEN';
 SELECT coalesce(jsonb_agg(jsonb_build_object('id',d.id,'kind',d.kind,'parcelId',d.parcel_id,'extraLocator',d.extra_locator,
  'state',d.state,'recordedAt',d.recorded_at) ORDER BY d.recorded_at,d.id),'[]'::JSONB) INTO discrepancies
  FROM dispatch.linehaul_receiving_discrepancy d WHERE d.trip_id=p_trip;
 RETURN jsonb_build_object('sealVerified',seal,'remainingParcelIds',to_jsonb(remaining),'validScannedParcelIds',to_jsonb(valid),
  'missingParcelIds',to_jsonb(missing),'damagedParcelIds',to_jsonb(damaged),'extraLocators',extras,'discrepancies',discrepancies);
END $$;

CREATE FUNCTION dispatch.linehaul_receiving_workspace(p_trip UUID,p_version BIGINT,p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;trip JSONB;arrival UUID;scans JSONB;receipts JSONB;held UUID[];reconciliation JSONB;can_confirm BOOLEAN;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 SELECT e.id INTO arrival FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='ARRIVE' AND e.trip_version<=p_version;
 IF t.id IS NULL OR arrival IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 trip:=dispatch.linehaul_lifecycle_trip_json(t.id,p_version);
 -- Live unconfirmed observations are this native caller's own. Immutable Parcel
 -- scans referenced by completed receipts remain available for history validation;
 -- another actor's unfinished seal/scan cannot become this actor's confirmation.
 SELECT coalesce(jsonb_agg(jsonb_build_object('id',s.id,'kind',s.kind,'value',s.scan_value,'classification',s.classification,
  'parcelId',s.parcel_id,'observedAt',s.observed_at) ORDER BY s.observed_at,s.id),'[]'::JSONB) INTO scans
  FROM dispatch.linehaul_receiving_scan s WHERE s.trip_id=t.id AND s.trip_version<=p_version
   AND((s.actor_id=p_actor AND s.session_id=p_session AND s.security_version=p_auth)
    OR EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_item i JOIN dispatch.linehaul_receiving_receipt r ON r.id=i.receipt_id
     WHERE i.scan_id=s.id AND r.trip_version<=p_version));
 SELECT coalesce(jsonb_agg(jsonb_build_object('id',r.id,'movementId',r.movement_id,'arrivalId',r.arrival_id,'tripVersion',r.trip_version,
  'items',(SELECT jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'shipmentId',i.shipment_id,'scanId',i.scan_id,
   'previousCustodyVersion',i.previous_version,'currentCustodyVersion',i.current_version) ORDER BY i.parcel_id)
   FROM dispatch.linehaul_receiving_item i WHERE i.receipt_id=r.id),'confirmedAt',r.confirmed_at) ORDER BY r.trip_version),'[]'::JSONB)
  INTO receipts FROM dispatch.linehaul_receiving_receipt r WHERE r.trip_id=t.id AND r.trip_version<=p_version;
 SELECT coalesce(array_agg(i.parcel_id ORDER BY i.parcel_id),'{}'::UUID[]) INTO held
  FROM dispatch.linehaul_receiving_item i JOIN dispatch.linehaul_receiving_receipt r ON r.id=i.receipt_id
  JOIN dispatch.carrier_site site ON site.id=t.destination_site_id
  JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id
   AND c.current_holder_kind='SITE' AND c.current_site_code=site.code AND c.current_courier_id IS NULL
   AND c.current_movement_id=i.movement_id AND c.custody_version=i.current_version
  WHERE r.trip_id=t.id AND r.trip_version<=p_version;
 reconciliation:=dispatch.linehaul_receiving_reconciliation(t.id,p_actor,p_session,p_auth);
 can_confirm:=trip->>'state' IN('ARRIVED','RECEIVING') AND(reconciliation->>'sealVerified')::BOOLEAN
  AND jsonb_array_length(reconciliation->'validScannedParcelIds')>0
  AND dispatch.linehaul_receiving_remaining(t.id)<@dispatch.linehaul_transport_held(t.id)
  AND dispatch.linehaul_receiving_allowed(p_actor,t.destination_site_id,p_environment,'RECEIVING_CONFIRM');
 RETURN jsonb_build_object('schemaVersion','LINEHAUL_RECEIVING_1','destinationSiteId',t.destination_site_id,'trip',trip,
  'arrival',dispatch.linehaul_transport_event_json(arrival),'scans',scans,'reconciliation',reconciliation,
  'receivingReceipts',receipts,'destinationHeldParcelIds',to_jsonb(held),'canConfirm',can_confirm);
END $$;

CREATE FUNCTION dispatch.linehaul_validate_receiving_command(p_operation TEXT,p_input JSONB) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE scan JSONB;ids JSONB;damaged JSONB;BEGIN
 IF p_operation IS NULL OR p_operation NOT IN('SCAN','RECONCILE','CONFIRM') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['damagedParcelIds','expectedVersion','scan','scanIds','tripId']::TEXT[]
  OR jsonb_typeof(p_input->'tripId') IS DISTINCT FROM 'string' OR p_input->>'tripId' !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
  OR p_input->>'tripId'='00000000-0000-0000-0000-000000000000' OR jsonb_typeof(p_input->'expectedVersion') IS DISTINCT FROM 'number'
  OR p_input->>'expectedVersion' !~ '^[1-9][0-9]{0,15}$' OR(p_input->>'expectedVersion')::BIGINT NOT BETWEEN 1 AND 9007199254740990
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 scan:=p_input->'scan';ids:=p_input->'scanIds';damaged:=p_input->'damagedParcelIds';
 IF p_operation='SCAN' THEN
  IF ids IS DISTINCT FROM 'null'::JSONB OR damaged IS DISTINCT FROM 'null'::JSONB OR jsonb_typeof(scan) IS DISTINCT FROM 'object'
   OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(scan)k) IS DISTINCT FROM ARRAY['kind','value']::TEXT[]
   OR scan->>'kind' IS NULL OR scan->>'kind' NOT IN('SEAL','PARCEL') OR jsonb_typeof(scan->'value') IS DISTINCT FROM 'string'
   OR length(scan->>'value') NOT BETWEEN 1 AND 160 OR scan->>'value'<>btrim(scan->>'value') OR btrim(scan->>'value')=''
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 ELSE
  IF scan IS DISTINCT FROM 'null'::JSONB OR jsonb_typeof(ids) IS DISTINCT FROM 'array' OR jsonb_array_length(ids)>201
   OR EXISTS(SELECT 1 FROM jsonb_array_elements(ids)x WHERE jsonb_typeof(x) IS DISTINCT FROM 'string'
    OR x#>>'{}' !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' OR x#>>'{}'='00000000-0000-0000-0000-000000000000')
   OR jsonb_array_length(ids)<>(SELECT count(DISTINCT x) FROM jsonb_array_elements_text(ids)x)
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  IF p_operation='CONFIRM' THEN
   IF jsonb_array_length(ids)=0 OR damaged IS DISTINCT FROM 'null'::JSONB THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  ELSIF jsonb_typeof(damaged) IS DISTINCT FROM 'array' OR jsonb_array_length(damaged)>200
   OR EXISTS(SELECT 1 FROM jsonb_array_elements(damaged)x WHERE jsonb_typeof(x) IS DISTINCT FROM 'string'
    OR x#>>'{}' !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' OR x#>>'{}'='00000000-0000-0000-0000-000000000000')
   OR jsonb_array_length(damaged)<>(SELECT count(DISTINCT x) FROM jsonb_array_elements_text(damaged)x)
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_receiving_record_cases(p_trip UUID,p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_request UUID,p_key UUID,p_stamp TIMESTAMPTZ,p_damaged UUID[],p_reconcile BOOLEAN)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;arrival UUID;reconciliation JSONB;item RECORD;expected UUID[];BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 SELECT e.id INTO arrival FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='ARRIVE';
 SELECT array_agg(i.parcel_id ORDER BY i.parcel_id) INTO expected FROM dispatch.station_manifest m JOIN dispatch.station_manifest_item i ON i.revision_id=m.revision_id WHERE m.id=t.manifest_id;
 FOR item IN SELECT s.* FROM dispatch.linehaul_receiving_scan s WHERE s.trip_id=t.id AND s.actor_id=p_actor AND s.session_id=p_session AND s.security_version=p_auth
  AND s.classification IN('EXTRA','SEAL_MISMATCH') ORDER BY s.observed_at,s.id LOOP
  IF item.classification='EXTRA' THEN
   INSERT INTO dispatch.linehaul_receiving_discrepancy VALUES(gen_random_uuid(),t.id,arrival,t.destination_site_id,NULL,'EXTRA',NULL,NULL,item.scan_value,expected,
    'OPEN',p_actor,p_session,p_auth,p_request,p_environment,p_key,p_stamp)
    ON CONFLICT(trip_id,extra_locator) WHERE kind='EXTRA' DO NOTHING;
  ELSE
   INSERT INTO dispatch.linehaul_receiving_discrepancy VALUES(gen_random_uuid(),t.id,arrival,t.destination_site_id,NULL,'SEAL_MISMATCH',NULL,NULL,NULL,expected,
    'OPEN',p_actor,p_session,p_auth,p_request,p_environment,p_key,p_stamp)
    ON CONFLICT(trip_id) WHERE kind='SEAL_MISMATCH' DO NOTHING;
  END IF;
 END LOOP;
 IF NOT p_reconcile THEN RETURN;END IF;
 FOR item IN SELECT i.parcel_id,i.shipment_id FROM dispatch.station_manifest m JOIN dispatch.station_manifest_item i ON i.revision_id=m.revision_id
  WHERE m.id=t.manifest_id AND i.parcel_id=ANY(coalesce(p_damaged,'{}'::UUID[])) ORDER BY i.parcel_id LOOP
  INSERT INTO dispatch.linehaul_receiving_discrepancy VALUES(gen_random_uuid(),t.id,arrival,t.destination_site_id,NULL,'DAMAGED',item.parcel_id,item.shipment_id,NULL,ARRAY[item.parcel_id],
   'OPEN',p_actor,p_session,p_auth,p_request,p_environment,p_key,p_stamp)
   ON CONFLICT(trip_id,kind,parcel_id) WHERE kind IN('MISSING','DAMAGED') DO NOTHING;
 END LOOP;
 reconciliation:=dispatch.linehaul_receiving_reconciliation(t.id,p_actor,p_session,p_auth);
 FOR item IN SELECT i.parcel_id,i.shipment_id FROM dispatch.station_manifest m JOIN dispatch.station_manifest_item i ON i.revision_id=m.revision_id
  WHERE m.id=t.manifest_id AND EXISTS(SELECT 1 FROM jsonb_array_elements_text(reconciliation->'missingParcelIds')missing WHERE missing::UUID=i.parcel_id) ORDER BY i.parcel_id LOOP
  INSERT INTO dispatch.linehaul_receiving_discrepancy VALUES(gen_random_uuid(),t.id,arrival,t.destination_site_id,NULL,'MISSING',item.parcel_id,item.shipment_id,NULL,ARRAY[item.parcel_id],
   'OPEN',p_actor,p_session,p_auth,p_request,p_environment,p_key,p_stamp)
   ON CONFLICT(trip_id,kind,parcel_id) WHERE kind IN('MISSING','DAMAGED') DO NOTHING;
 END LOOP;
END $$;

CREATE FUNCTION dispatch.linehaul_receiving_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_key UUID,p_request UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;m dispatch.station_manifest;a dispatch.linehaul_trip_assignment;
 arrival dispatch.linehaul_transport_event;handover dispatch.custody_movement;v_site_code TEXT;
 remaining UUID[];scans UUID[];damaged UUID[];accepted UUID[];reconciliation JSONB;replay JSONB;
 scan_id UUID;receiving_id UUID;movement UUID;revision UUID;parcel UUID;shipment UUID;
 v_scan_kind TEXT;v_scan_value TEXT;v_scan_classification TEXT;stamp TIMESTAMPTZ;version BIGINT;result JSONB;
 audit UUID:=gen_random_uuid();hash BYTEA;position BIGINT;item RECORD;BEGIN
 PERFORM dispatch.linehaul_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,TRUE);
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_validate_receiving_command(p_operation,p_input);
 replay:=dispatch.linehaul_receiving_read(p_actor,p_session,p_auth,p_environment,p_site,'REPLAY',jsonb_build_object('key',p_key,'operation',p_operation,'command',p_input));
 IF replay->'result' IS DISTINCT FROM 'null'::JSONB THEN RETURN replay->'result';END IF;
 t:=dispatch.linehaul_receiving_trip(p_site,(p_input->>'tripId')::UUID,p_environment);
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id FOR UPDATE;
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=t.id FOR UPDATE;
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 SELECT e.* INTO arrival FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='ARRIVE';
 SELECT * INTO handover FROM dispatch.custody_movement cm WHERE cm.trip_id=t.id AND cm.movement_kind='OUTBOUND_HANDOVER';
 SELECT s.code INTO v_site_code FROM dispatch.carrier_site s WHERE s.id=p_site;
 IF t.version<>(p_input->>'expectedVersion')::BIGINT THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF t.state NOT IN('ARRIVED','RECEIVING') OR arrival.id IS NULL OR handover.id IS NULL OR a.id IS NULL OR m.id IS NULL
  OR arrival.handover_id<>handover.id OR arrival.assignment_id<>a.id OR arrival.assignment_version<>a.version
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF p_actor=a.driver_id THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 remaining:=dispatch.linehaul_receiving_remaining(t.id);
 IF cardinality(remaining)=0 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 FOR item IN SELECT id FROM unnest(remaining)id ORDER BY id LOOP
  PERFORM 1 FROM dispatch.pilot_custody c WHERE c.parcel_id=item.id FOR UPDATE;
 END LOOP;
 IF NOT remaining<@dispatch.linehaul_transport_held(t.id) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();version:=t.version;
 IF stamp<arrival.occurred_at THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF p_operation='SCAN' THEN
  v_scan_kind:=p_input->'scan'->>'kind';v_scan_value:=p_input->'scan'->>'value';
  IF(SELECT count(*) FROM dispatch.linehaul_receiving_scan s WHERE s.trip_id=t.id)>=1000
   OR EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.arrival_id=arrival.id AND s.actor_id=p_actor AND s.session_id=p_session AND s.kind=v_scan_kind AND s.scan_value=v_scan_value)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  IF v_scan_kind='SEAL' THEN v_scan_classification:=CASE WHEN v_scan_value=t.seal_id::TEXT THEN 'MATCHED' ELSE 'SEAL_MISMATCH' END;
  ELSE
   -- Decode only the owning renderer's public format, then look solely in this
   -- already-authorized immutable expected set. Never resolve a foreign Order.
   IF v_scan_value ~ '^AP-P-[0-9a-f]{32}$' THEN
    parcel:=substring(v_scan_value FROM 6)::UUID;
    SELECT i.shipment_id INTO shipment FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id AND i.parcel_id=parcel;
   END IF;
   IF shipment IS NULL THEN parcel:=NULL;v_scan_classification:='EXTRA';
   ELSIF EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_item i WHERE i.trip_id=t.id AND i.parcel_id=parcel) THEN v_scan_classification:='ALREADY_RECEIVED';
   ELSE v_scan_classification:='MATCHED';END IF;
  END IF;
  IF v_scan_classification='EXTRA' AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_discrepancy d WHERE d.trip_id=t.id AND d.kind='EXTRA' AND d.extra_locator=v_scan_value)
   AND(SELECT count(*) FROM dispatch.linehaul_receiving_discrepancy d WHERE d.trip_id=t.id AND d.kind='EXTRA')>=200
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  scan_id:=gen_random_uuid();
  INSERT INTO dispatch.linehaul_receiving_scan VALUES(scan_id,t.id,t.version,arrival.id,a.id,a.version,p_site,t.seal_id,
   p_actor,p_session,p_auth,p_request,p_environment,p_key,stamp,v_scan_kind,v_scan_value,v_scan_classification,parcel,shipment);
  PERFORM dispatch.linehaul_receiving_record_cases(t.id,p_actor,p_session,p_auth,p_environment,p_request,p_key,stamp,'{}'::UUID[],FALSE);
 ELSE
  scans:=ARRAY(SELECT id::UUID FROM jsonb_array_elements_text(p_input->'scanIds')id ORDER BY id::UUID);
  IF EXISTS(SELECT 1 FROM unnest(scans)wanted(id) LEFT JOIN dispatch.linehaul_receiving_scan s ON s.id=wanted.id
   WHERE s.id IS NULL OR ROW(s.trip_id,s.arrival_id,s.assignment_id,s.assignment_version,s.site_id,s.seal_id,s.actor_id,s.session_id,s.security_version,s.environment)
    IS DISTINCT FROM ROW(t.id,arrival.id,a.id,a.version,p_site,t.seal_id,p_actor,p_session,p_auth,p_environment)
    OR s.trip_version>t.version OR s.observed_at>stamp)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  IF p_operation='RECONCILE' THEN
   damaged:=ARRAY(SELECT id::UUID FROM jsonb_array_elements_text(p_input->'damagedParcelIds')id ORDER BY id::UUID);
   IF NOT damaged<@remaining OR EXISTS(SELECT 1 FROM unnest(damaged)expected(id)
    WHERE NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.id=ANY(scans) AND s.kind='PARCEL' AND s.classification='MATCHED' AND s.parcel_id=expected.id))
   THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
   PERFORM dispatch.linehaul_receiving_record_cases(t.id,p_actor,p_session,p_auth,p_environment,p_request,p_key,stamp,damaged,TRUE);
  ELSE
   IF NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.id=ANY(scans) AND s.kind='SEAL' AND s.classification='MATCHED' AND s.scan_value=t.seal_id::TEXT)
   THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
   SELECT coalesce(array_agg(DISTINCT s.parcel_id ORDER BY s.parcel_id),'{}'::UUID[]) INTO accepted
    FROM dispatch.linehaul_receiving_scan s WHERE s.id=ANY(scans) AND s.kind='PARCEL' AND s.classification='MATCHED' AND s.parcel_id=ANY(remaining)
     AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_discrepancy d WHERE d.trip_id=t.id AND d.kind='DAMAGED' AND d.state='OPEN' AND d.parcel_id=s.parcel_id);
   IF cardinality(accepted)=0 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
   PERFORM dispatch.linehaul_receiving_record_cases(t.id,p_actor,p_session,p_auth,p_environment,p_request,p_key,stamp,'{}'::UUID[],TRUE);
   reconciliation:=dispatch.linehaul_receiving_reconciliation(t.id,p_actor,p_session,p_auth);
   receiving_id:=gen_random_uuid();movement:=gen_random_uuid();revision:=gen_random_uuid();version:=t.version+1;
   INSERT INTO dispatch.linehaul_trip_revision VALUES(revision,t.id,version,a.id,p_actor,p_site,p_key,stamp);
   INSERT INTO dispatch.linehaul_receiving_receipt VALUES(receiving_id,t.id,version,arrival.id,a.id,a.version,p_site,t.seal_id,
    p_actor,p_session,p_auth,p_request,p_environment,p_key,stamp,movement,remaining,accepted,scans,reconciliation);
   -- Original outbound confirmation columns stay as historical causal anchors.
   -- This receipt is the independent destination actor/arrival/scan proof.
   INSERT INTO dispatch.custody_movement(id,trip_id,trip_version,assignment_id,origin_site_id,driver_id,ops_confirmation_id,driver_confirmation_id,environment,occurred_at,movement_kind,receiving_receipt_id)
    VALUES(movement,t.id,version,a.id,t.origin_site_id,a.driver_id,handover.ops_confirmation_id,handover.driver_confirmation_id,p_environment,stamp,'DESTINATION_RECEIVING',receiving_id);
   INSERT INTO dispatch.custody_movement_item SELECT movement,c.parcel_id,c.shipment_id,c.custody_version,c.custody_version+1
    FROM dispatch.pilot_custody c WHERE c.parcel_id=ANY(accepted) ORDER BY c.parcel_id;
   INSERT INTO dispatch.linehaul_receiving_item SELECT receiving_id,t.id,movement,i.parcel_id,i.shipment_id,
    (SELECT s.id FROM dispatch.linehaul_receiving_scan s WHERE s.id=ANY(scans) AND s.kind='PARCEL' AND s.classification='MATCHED' AND s.parcel_id=i.parcel_id ORDER BY s.id LIMIT 1),
    i.previous_version,i.current_version FROM dispatch.custody_movement_item i WHERE i.movement_id=movement ORDER BY i.parcel_id;
   UPDATE dispatch.pilot_custody c SET current_holder_kind='SITE',current_site_code=v_site_code,current_courier_id=NULL,
    custody_version=c.custody_version+1,current_movement_id=movement WHERE c.parcel_id=ANY(accepted);
   -- Retire only the received current allocation projection, never sealed items,
   -- revisions, decisions, historical manifest allocation or any receipt.
   DELETE FROM dispatch.station_parcel_allocation allocation WHERE allocation.parcel_id=ANY(accepted)
    AND allocation.manifest_id=t.manifest_id AND allocation.site_id=t.origin_site_id AND allocation.state='SEALED';
   UPDATE dispatch.linehaul_trip trip SET version=t.version+1,revision_id=revision,
    state=CASE WHEN cardinality(accepted)=cardinality(remaining) THEN 'RECEIVED' ELSE 'RECEIVING' END,updated_by=p_actor,updated_at=stamp WHERE trip.id=t.id;
   FOR item IN SELECT i.shipment_id,array_agg(i.parcel_id ORDER BY i.parcel_id) parcels FROM dispatch.custody_movement_item i
    WHERE i.movement_id=movement GROUP BY i.shipment_id ORDER BY i.shipment_id LOOP
    SELECT coalesce(max(e.position),0)+1 INTO position FROM dispatch.linehaul_shipment_occurrence e;
    INSERT INTO dispatch.linehaul_shipment_occurrence VALUES(gen_random_uuid(),position,item.shipment_id,movement,t.id,'RECEIVING_CONFIRMED',stamp,
     v_site_code,p_environment,item.parcels,NULL,receiving_id);
   END LOOP;
  END IF;
 END IF;
 hash:=sha256(convert_to(jsonb_build_array('LINEHAUL_RECEIVING_V1',p_actor,p_environment,p_site,p_operation,p_input)::TEXT,'UTF8'));
 result:=jsonb_build_object('workspace',dispatch.linehaul_receiving_workspace(t.id,version,p_actor,p_session,p_auth,p_environment),
  'receipt',jsonb_build_object('operationId',p_key,'targetId',t.id,'operation','RECEIVING_'||p_operation,'committedVersion',version,'outcome','COMMITTED','replayed',FALSE));
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_request,p_environment,'RECEIVING_'||p_operation,
  'RECEIVING_CONFIRM',hash,t.id,version,result,jsonb_build_object('command',p_input,'arrivalId',arrival.id,'scanId',scan_id,
   'receivingReceiptId',receiving_id,'movementId',movement,'expectedRemaining',to_jsonb(remaining)),audit,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,p_site,p_key,p_session,p_auth,p_request,'RECEIVING_'||p_operation,t.id,version,hash,stamp);
 RETURN result;
END $$;

CREATE FUNCTION dispatch.linehaul_receiving_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;r dispatch.station_command_receipt;key UUID;command JSONB;after_id UUID;page_size INTEGER;
 items JSONB:='[]'::JSONB;total BIGINT;last_id UUID;next_id UUID;seen BIGINT:=0;BEGIN
 PERFORM dispatch.linehaul_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,p_mode IN('COMMAND','REPLAY'));
 IF p_mode IS NULL OR p_mode NOT IN('LIST','DETAIL','COMMAND','REPLAY') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_mode='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['tripId']::TEXT[]
   OR jsonb_typeof(p_input->'tripId') IS DISTINCT FROM 'string' OR(p_input->>'tripId')::UUID='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  t:=dispatch.linehaul_receiving_trip(p_site,(p_input->>'tripId')::UUID,p_environment);
  RETURN dispatch.linehaul_receiving_workspace(t.id,t.version,p_actor,p_session,p_auth,p_environment);
 ELSIF p_mode IN('COMMAND','REPLAY') THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM
   (CASE WHEN p_mode='COMMAND' THEN ARRAY['key']::TEXT[] ELSE ARRAY['command','key','operation']::TEXT[] END)
   OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string' OR(p_input->>'key')::UUID='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  key:=(p_input->>'key')::UUID;
  IF p_mode='REPLAY' THEN
   command:=p_input->'command';PERFORM dispatch.linehaul_validate_receiving_command(p_input->>'operation',command);
   PERFORM 1 FROM dispatch.linehaul_trip WHERE id=(command->>'tripId')::UUID AND destination_site_id=p_site;
   IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  END IF;
  SELECT * INTO r FROM dispatch.station_command_receipt receipt WHERE receipt.actor_id=p_actor AND receipt.site_id=p_site AND receipt.operation_key=key;
  IF r.operation_key IS NULL THEN
   IF p_mode='REPLAY' THEN RETURN jsonb_build_object('result',NULL);END IF;
   RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';
  END IF;
  IF r.operation NOT IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') THEN
   IF p_mode='REPLAY' THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
   RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';
  END IF;
  PERFORM 1 FROM dispatch.linehaul_trip WHERE id=r.target_id AND destination_site_id=p_site;
  IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  IF r.environment<>p_environment OR(p_mode='REPLAY' AND(r.operation<>'RECEIVING_'||(p_input->>'operation') OR r.facts->'command' IS DISTINCT FROM command))
  THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  IF p_mode='REPLAY' THEN RETURN jsonb_build_object('result',jsonb_set(r.result,'{receipt,replayed}','true'::JSONB));END IF;
  RETURN jsonb_set(r.result,'{receipt,replayed}','true'::JSONB);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[]
  OR jsonb_typeof(p_input->'after') NOT IN('string','null') OR jsonb_typeof(p_input->'limit') IS DISTINCT FROM 'number'
  OR p_input->>'limit' !~ '^[0-9]{1,2}$' OR(p_input->>'limit')::INTEGER NOT BETWEEN 1 AND 50
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 after_id:=(p_input->>'after')::UUID;page_size:=(p_input->>'limit')::INTEGER;
 IF after_id='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT count(*) INTO total FROM dispatch.linehaul_trip trip WHERE trip.destination_site_id=p_site;
 FOR t IN SELECT trip.* FROM dispatch.linehaul_trip trip WHERE trip.destination_site_id=p_site AND(after_id IS NULL OR trip.id>after_id) ORDER BY trip.id LIMIT page_size+1 LOOP
  seen:=seen+1;IF seen<=page_size THEN items:=items||jsonb_build_array(dispatch.linehaul_lifecycle_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;
 END LOOP;
 RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id);
END $$;


-- Forward-only truthful lifecycle; original operation-version history remains unchanged.
CREATE OR REPLACE FUNCTION dispatch.linehaul_trip_json(p_trip UUID,p_version BIGINT) RETURNS JSONB
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('id',t.id,'code',t.code,'version',r.version,'state',dispatch.linehaul_lifecycle_state(t.id,r.version),'manifestId',t.manifest_id,'manifestVersion',t.manifest_version,
 'seal',jsonb_build_object('id',s.id,'manifestVersion',s.manifest_version,'sealedAt',s.sealed_at),'route',m.route,
 'assignment',jsonb_build_object('id',a.id,'version',a.version,'driverId',a.driver_id,'driverDisplayName',a.driver_name),
 'items',(SELECT jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'shipmentId',i.shipment_id,'barcode',NULL) ORDER BY i.parcel_id) FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id),
 'createdAt',t.created_at,'updatedAt',r.recorded_at,'provenance','LOCAL_TEST')
 FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_revision r ON r.trip_id=t.id AND r.version=p_version
 JOIN dispatch.linehaul_trip_assignment a ON a.id=r.assignment_id AND a.trip_id=t.id
 JOIN dispatch.station_manifest m ON m.id=t.manifest_id JOIN dispatch.station_manifest_seal s ON s.id=t.seal_id WHERE t.id=p_trip
$$;


-- Preserve the existing Network identity/ACL/locking boundary through every unfinished physical leg.
CREATE OR REPLACE FUNCTION dispatch.network_site_has_open_custody(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_code TEXT)
RETURNS BOOLEAN LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF NOT identity.network_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 LOCK TABLE dispatch.pilot_custody IN SHARE MODE;
 RETURN EXISTS(SELECT 1 FROM dispatch.pilot_custody WHERE current_holder_kind='SITE' AND current_site_code=p_code) OR EXISTS(SELECT 1 FROM dispatch.linehaul_trip t JOIN dispatch.carrier_site s ON s.id IN(t.origin_site_id,t.destination_site_id) WHERE s.code=p_code AND t.state IN('ASSIGNED','HANDOVER_CONFIRMED','IN_TRANSIT','ARRIVED','RECEIVING'));
END $$;


-- Unapplied forward guards. Existing owners, purpose isolation and all prior
-- command validation remain; only the accepted OPS08 delta is added.
-- This file is an assembly fragment, not a standalone deployable migration.
-- New row guards are declared before activation and remain private.
ALTER TABLE dispatch.operational_site_assignment DROP CONSTRAINT operational_site_assignment_permission_check;
ALTER TABLE dispatch.operational_site_assignment ADD CONSTRAINT operational_site_assignment_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM'));
SET LOCAL ROLE dispatch_network_writer;
ALTER TABLE dispatch.workforce_assignment_receipt DROP CONSTRAINT workforce_assignment_receipt_permission_check;
ALTER TABLE dispatch.workforce_assignment_receipt ADD CONSTRAINT workforce_assignment_receipt_permission_check CHECK(permission IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM'));
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;
ALTER TABLE dispatch.carrier_site_version DROP CONSTRAINT carrier_site_version_capabilities_check;
ALTER TABLE dispatch.carrier_site_version ADD CONSTRAINT carrier_site_version_capabilities_check CHECK(capabilities<@ARRAY['SITE_READ','STATION_INTAKE','LINEHAUL_RECEIVING']::TEXT[]);
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_operation_permission;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM'));
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM'));
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_operation_permission CHECK(
 (operation='SORT_CONFIRM' AND permission='STATION_SORT_WRITE') OR
 (operation IN('MANIFEST_CREATE','MANIFEST_REPLACE') AND permission='STATION_MANIFEST_WRITE') OR
 (operation='MANIFEST_SEAL' AND permission='STATION_MANIFEST_SEAL') OR
 (operation IN('TRIP_CREATE','TRIP_REASSIGN') AND permission='TRANSFER_PREPARE') OR
 (operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM') AND permission='TRANSFER_HANDOVER') OR
 (operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM') AND permission='LINEHAUL_HANDOVER') OR
 (operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') AND permission='LINEHAUL_TRANSPORT') OR
 (operation IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') AND permission='RECEIVING_CONFIRM'));
DROP INDEX dispatch.linehaul_courier_operation_key;
CREATE UNIQUE INDEX linehaul_courier_operation_key ON dispatch.station_command_receipt(actor_id,operation_key)
 WHERE operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM','TRANSPORT_DEPART','TRANSPORT_ARRIVE');
DO $$ DECLARE target NAME;matches INTEGER;BEGIN
 SELECT count(*),min(c.conname::TEXT) INTO matches,target FROM pg_constraint c
 WHERE c.conrelid='dispatch.linehaul_trip_revision'::regclass AND c.confrelid='dispatch.linehaul_trip'::regclass
  AND c.contype='f' AND cardinality(c.conkey)=2;
 IF matches<>1 THEN RAISE EXCEPTION 'LINEHAUL_REVISION_SITE_FK_REQUIRED';END IF;
 EXECUTE format('ALTER TABLE dispatch.linehaul_trip_revision DROP CONSTRAINT %I',target);
END $$;
ALTER TABLE dispatch.linehaul_trip_revision ADD CONSTRAINT linehaul_revision_registered_site FOREIGN KEY(site_id) REFERENCES dispatch.carrier_site(id);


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
   IF (p_input->>'siteId')::UUID IS NULL OR p_input->>'grantId' IS NOT NULL OR p_input->>'permission' IS NULL OR p_input->>'permission' NOT IN('SITE_READ','STATION_INTAKE','STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_READ','TRANSFER_PREPARE','LINEHAUL_TRIP_READ','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_READ','RECEIVING_CONFIRM')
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
  RETURN jsonb_build_object('receipt',jsonb_build_object('operationId',p_key,'targetId',target,'operation',action,'committedVersion',receipt.result_version,'outcome','COMMITTED','replayed',TRUE),'assignmentId',receipt.resource_id,'purpose',intent.purpose);
 END IF;
 SELECT * INTO a FROM identity.user_account WHERE id=target FOR UPDATE;SELECT * INTO sp FROM identity.local_staff_principal WHERE account_id=target;
 IF sp.account_id IS NULL OR sp.purpose NOT IN('OPERATIONS','COURIER') OR sp.environment<>p_environment THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF action='GRANT_SITE' AND a.auth_version<>expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF sp.state<>'ACTIVE' OR a.status NOT IN('ACTIVE','DISABLED') OR (action='GRANT_SITE' AND a.status<>'ACTIVE') OR NOT identity.workforce_credential_version_bound(target)
  OR (action='GRANT_SITE' AND sp.purpose='COURIER' AND p_input->>'permission' NOT IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT')) OR(action='GRANT_SITE' AND sp.purpose='OPERATIONS' AND p_input->>'permission' IN('LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT')) THEN RAISE EXCEPTION 'INVALID_ACCOUNT_STATE' USING ERRCODE='23514';END IF;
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
  (p_permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT') AND 'SITE_READ'=ANY(version.capabilities))
  OR(p_permission='STATION_INTAKE' AND 'STATION_INTAKE'=ANY(version.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=p_site AND resource.type='STATION'))
  OR(p_permission IN('RECEIVING_READ','RECEIVING_CONFIRM') AND 'LINEHAUL_RECEIVING'=ANY(version.capabilities))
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
  PERFORM identity.lock_local_operations_staff_subject(NEW.account_id,TG_OP='INSERT');
 END IF;PERFORM pg_advisory_xact_lock(730021,1);
 IF TG_OP='INSERT' THEN
  IF NEW.state<>'ACTIVE' OR NEW.version<>1 OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_version v WHERE v.site_id=NEW.site_id AND v.state='ACTIVE' AND (
  (NEW.permission IN('SITE_READ','LINEHAUL_TRIP_READ','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT') AND 'SITE_READ'=ANY(v.capabilities))
  OR(NEW.permission='STATION_INTAKE' AND 'STATION_INTAKE'=ANY(v.capabilities) AND EXISTS(SELECT 1 FROM dispatch.carrier_site resource WHERE resource.id=NEW.site_id AND resource.type='STATION'))
  OR(NEW.permission IN('RECEIVING_READ','RECEIVING_CONFIRM') AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities))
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


CREATE OR REPLACE FUNCTION dispatch.linehaul_ops_allowed(p_actor UUID,p_site UUID,p_environment TEXT,p_permission TEXT) RETURNS BOOLEAN
LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT p_permission IN('TRANSFER_READ','TRANSFER_PREPARE','TRANSFER_HANDOVER') AND EXISTS(
  SELECT 1 FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
  WHERE s.id=p_site AND v.environment=p_environment AND v.state='ACTIVE'
   AND((s.type='STATION' AND 'STATION_INTAKE'=ANY(v.capabilities)) OR 'LINEHAUL_RECEIVING'=ANY(v.capabilities)) AND v.effective_from<=clock_timestamp() AND(v.effective_to IS NULL OR v.effective_to>clock_timestamp())
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=clock_timestamp()))
 AND NOT EXISTS(SELECT 1 FROM unnest(ARRAY['SITE_READ','STATION_INVENTORY_READ','STATION_MANIFEST_READ',p_permission]) n(permission)
  WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site
   AND a.permission=n.permission AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()))
$$;

CREATE OR REPLACE FUNCTION dispatch.station_require_authority(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_permission TEXT)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE stamp TIMESTAMPTZ;BEGIN
 IF p_permission NOT IN('STATION_INVENTORY_READ','STATION_SORT_WRITE','STATION_MANIFEST_READ','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL')
  OR p_permission IS NULL THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 -- Reuse the existing Identity -> Network lock order, never add a second lock engine.
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) THEN
  RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);stamp:=clock_timestamp();
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
   WHERE s.id=p_site AND v.environment=p_environment AND v.state='ACTIVE'
    AND((s.type='STATION' AND 'STATION_INTAKE'=ANY(v.capabilities)) OR 'LINEHAUL_RECEIVING'=ANY(v.capabilities)) AND v.effective_from<=stamp AND(v.effective_to IS NULL OR v.effective_to>stamp)
    AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=stamp))
  OR EXISTS(SELECT 1 FROM unnest(ARRAY['SITE_READ','STATION_INVENTORY_READ',p_permission]) needed(permission)
    WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site
      AND a.permission=needed.permission AND a.state='ACTIVE' AND a.effective_from<=stamp AND a.effective_to>stamp)) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
END $$;

CREATE OR REPLACE FUNCTION dispatch.guard_linehaul_trip_current() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF TG_OP='DELETE' OR NEW.version<>OLD.version+1 OR NOT((OLD.state='ASSIGNED' AND NEW.state IN('ASSIGNED','HANDOVER_CONFIRMED'))
  OR(OLD.state='HANDOVER_CONFIRMED' AND NEW.state='IN_TRANSIT') OR(OLD.state='IN_TRANSIT' AND NEW.state='ARRIVED')
  OR(OLD.state IN('ARRIVED','RECEIVING') AND NEW.state IN('RECEIVING','RECEIVED')))
 OR(OLD.state<>'ASSIGNED' AND NEW.assignment_id<>OLD.assignment_id)
 OR ROW(NEW.id,NEW.code,NEW.manifest_id,NEW.manifest_version,NEW.seal_id,NEW.origin_site_id,NEW.destination_site_id,NEW.created_by,NEW.created_at)
 IS DISTINCT FROM ROW(OLD.id,OLD.code,OLD.manifest_id,OLD.manifest_version,OLD.seal_id,OLD.origin_site_id,OLD.destination_site_id,OLD.created_by,OLD.created_at)
 OR(NEW.state='HANDOVER_CONFIRMED' AND NEW.assignment_id<>OLD.assignment_id)
 THEN RAISE EXCEPTION 'TRIP_REVISION_REQUIRED' USING ERRCODE='23514';END IF;RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION dispatch.check_station_command_completion() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;r dispatch.station_manifest_revision;items JSONB;ref JSONB;BEGIN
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

CREATE OR REPLACE FUNCTION dispatch.check_linehaul_rows() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE target UUID;t dispatch.linehaul_trip;r dispatch.linehaul_trip_revision;receipt dispatch.station_command_receipt;BEGIN
 IF TG_TABLE_NAME='linehaul_trip' THEN target:=NEW.id;ELSE target:=NEW.trip_id;END IF;
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=target;
 SELECT * INTO r FROM dispatch.linehaul_trip_revision WHERE id=t.revision_id;
 SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=r.actor_id AND site_id=r.site_id AND operation_key=r.operation_key
  AND operation IN('TRIP_CREATE','TRIP_REASSIGN','HANDOVER_OPS_CONFIRM','TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_CONFIRM') AND target_id=t.id AND xmin::TEXT=pg_current_xact_id()::TEXT;
 IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'TRIP_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 IF receipt.operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') THEN PERFORM dispatch.linehaul_complete_transport(receipt);RETURN NULL;END IF;
 IF receipt.operation='RECEIVING_CONFIRM' THEN PERFORM dispatch.linehaul_complete_receiving(receipt);RETURN NULL;END IF;
 IF receipt.operation='HANDOVER_OPS_CONFIRM' THEN PERFORM dispatch.linehaul_complete_handover(receipt);ELSE PERFORM dispatch.linehaul_complete_command(receipt);END IF;RETURN NULL;
END $$;


CREATE OR REPLACE FUNCTION dispatch.check_linehaul_handover_rows() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt dispatch.station_command_receipt;confirmation dispatch.linehaul_handover_confirmation;movement UUID;BEGIN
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


-- Unapplied assembly; exact causal current-holder evolution, not a new ledger.
CREATE OR REPLACE FUNCTION dispatch.guard_linehaul_current_holder() RETURNS TRIGGER
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
BEGIN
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

CREATE FUNCTION dispatch.linehaul_receiving_allocation_delete_guard() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF OLD.state='DRAFT' THEN RETURN OLD;END IF;
 IF OLD.state<>'SEALED' OR NOT EXISTS(
  SELECT 1 FROM dispatch.linehaul_receiving_item item JOIN dispatch.linehaul_receiving_receipt receiving ON receiving.id=item.receipt_id
  JOIN dispatch.linehaul_trip trip ON trip.id=receiving.trip_id
  JOIN dispatch.carrier_site site ON site.id=receiving.site_id
  JOIN dispatch.pilot_custody c ON c.parcel_id=item.parcel_id AND c.shipment_id=item.shipment_id
  WHERE item.parcel_id=OLD.parcel_id AND trip.manifest_id=OLD.manifest_id AND trip.origin_site_id=OLD.site_id
   AND c.current_holder_kind='SITE' AND c.current_site_code=site.code AND c.current_movement_id=item.movement_id AND c.custody_version=item.current_version
   AND item.xmin::TEXT=pg_current_xact_id()::TEXT AND receiving.xmin::TEXT=pg_current_xact_id()::TEXT)
 THEN RAISE EXCEPTION 'SEALED_ALLOCATION_HISTORY_REQUIRED' USING ERRCODE='23514';END IF;
 RETURN OLD;
END $$;
CREATE TRIGGER receiving_allocation_retirement BEFORE DELETE ON dispatch.station_parcel_allocation
 FOR EACH ROW EXECUTE FUNCTION dispatch.linehaul_receiving_allocation_delete_guard();

CREATE FUNCTION dispatch.check_linehaul_receiving_rows() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt dispatch.station_command_receipt;BEGIN
 -- Bind every row to its current-XID root receipt. The existing unconditional
 -- deferred station_command trigger validates the complete aggregate once;
 -- avoid repeating every exact-set query for each of up to200 Parcel rows.
 IF TG_TABLE_NAME='linehaul_transport_event' THEN
  SELECT * INTO receipt FROM dispatch.station_command_receipt r WHERE r.actor_id=NEW.actor_id AND r.site_id=NEW.receipt_site_id
   AND r.operation_key=NEW.operation_key AND r.xmin::TEXT=pg_current_xact_id()::TEXT;
  IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'TRANSPORT_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
  IF receipt.operation NOT IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') OR receipt.target_id<>NEW.trip_id OR(receipt.facts->>'eventId')::UUID IS DISTINCT FROM NEW.id
  THEN RAISE EXCEPTION 'TRANSPORT_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 ELSIF TG_TABLE_NAME IN('linehaul_receiving_scan','linehaul_receiving_receipt','linehaul_receiving_discrepancy') THEN
  SELECT * INTO receipt FROM dispatch.station_command_receipt r WHERE r.actor_id=NEW.actor_id AND r.site_id=NEW.site_id
   AND r.operation_key=NEW.operation_key AND r.xmin::TEXT=pg_current_xact_id()::TEXT;
  IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
  IF receipt.operation NOT IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') OR receipt.target_id<>NEW.trip_id
  THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 ELSIF TG_TABLE_NAME='linehaul_receiving_item' THEN
  SELECT r.* INTO receipt FROM dispatch.station_command_receipt r JOIN dispatch.linehaul_receiving_receipt receiving
   ON receiving.actor_id=r.actor_id AND receiving.site_id=r.site_id AND receiving.operation_key=r.operation_key
   WHERE receiving.id=NEW.receipt_id AND r.xmin::TEXT=pg_current_xact_id()::TEXT;
  IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
  IF receipt.operation NOT IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') OR receipt.target_id<>NEW.trip_id
  THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 ELSE RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER linehaul_transport_complete AFTER INSERT ON dispatch.linehaul_transport_event
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_receiving_rows();
CREATE CONSTRAINT TRIGGER linehaul_receiving_scan_complete AFTER INSERT ON dispatch.linehaul_receiving_scan
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_receiving_rows();
CREATE CONSTRAINT TRIGGER linehaul_receiving_receipt_complete AFTER INSERT ON dispatch.linehaul_receiving_receipt
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_receiving_rows();
CREATE CONSTRAINT TRIGGER linehaul_receiving_item_complete AFTER INSERT ON dispatch.linehaul_receiving_item
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_receiving_rows();
CREATE CONSTRAINT TRIGGER linehaul_receiving_discrepancy_complete AFTER INSERT ON dispatch.linehaul_receiving_discrepancy
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_linehaul_receiving_rows();


-- Same accepted five-argument ABI, three legacy HANDOVER-only modes and three
-- explicit lifecycle modes. A lifecycle consumer uses its own checkpoint and
-- current recipient authorization; metadata itself is never recipient authority.
CREATE OR REPLACE FUNCTION dispatch.linehaul_occurrences_read(p_environment TEXT,p_mode TEXT,p_selector UUID,p_after BIGINT,p_limit INTEGER) RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE items JSONB;last_position BIGINT;more BOOLEAN;lifecycle BOOLEAN;BEGIN
 IF NOT identity.linehaul_source_environment_bound(p_environment) THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='42501';END IF;
 IF p_mode IS NULL OR p_mode NOT IN('FEED','SHIPMENT','EVENT','FEED_LIFECYCLE','SHIPMENT_LIFECYCLE','EVENT_LIFECYCLE')
  OR p_after IS NULL OR p_after NOT BETWEEN 0 AND 9007199254740991 OR p_limit IS NULL OR p_limit NOT BETWEEN 1 AND 50
  OR (p_mode IN('FEED','FEED_LIFECYCLE') AND p_selector IS NOT NULL)
  OR (p_mode IN('SHIPMENT','EVENT','SHIPMENT_LIFECYCLE','EVENT_LIFECYCLE') AND (p_selector IS NULL OR p_selector='00000000-0000-0000-0000-000000000000'::UUID))
  OR (p_mode IN('EVENT','EVENT_LIFECYCLE') AND (p_after<>0 OR p_limit<>1)) THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 lifecycle:=p_mode IN('FEED_LIFECYCLE','SHIPMENT_LIFECYCLE','EVENT_LIFECYCLE');
 -- Separate closed branches retain indexed global/Shipment/primary-key plans.
 -- One statement snapshot includes the lookahead, never a second RC snapshot.
 WITH eligible AS (
  SELECT x.* FROM dispatch.linehaul_shipment_occurrence x WHERE p_mode IN('FEED','FEED_LIFECYCLE') AND x.environment=p_environment AND x.position>p_after
   AND x.xmin::TEXT IS DISTINCT FROM pg_current_xact_id_if_assigned()::TEXT
   AND(lifecycle OR x.event_type='HANDOVER_CONFIRMED')
  UNION ALL
  SELECT x.* FROM dispatch.linehaul_shipment_occurrence x WHERE p_mode IN('SHIPMENT','SHIPMENT_LIFECYCLE') AND x.environment=p_environment AND x.shipment_id=p_selector AND x.position>p_after
   AND x.xmin::TEXT IS DISTINCT FROM pg_current_xact_id_if_assigned()::TEXT
   AND(lifecycle OR x.event_type='HANDOVER_CONFIRMED')
  UNION ALL
  SELECT x.* FROM dispatch.linehaul_shipment_occurrence x WHERE p_mode IN('EVENT','EVENT_LIFECYCLE') AND x.environment=p_environment AND x.id=p_selector
   AND x.xmin::TEXT IS DISTINCT FROM pg_current_xact_id_if_assigned()::TEXT
   AND(lifecycle OR x.event_type='HANDOVER_CONFIRMED')
 ), bounded AS MATERIALIZED(SELECT * FROM eligible ORDER BY position LIMIT p_limit+1),
 page AS(SELECT * FROM bounded ORDER BY position LIMIT p_limit)
 SELECT coalesce(jsonb_agg((jsonb_build_object('id',e.id,'position',e.position,'shipmentId',e.shipment_id,'parcelIds',e.parcel_ids,'type',e.event_type,'occurredAt',e.occurred_at,'siteCode',e.site_code,'tripId',e.trip_id,'movementId',e.movement_id)||(CASE WHEN lifecycle THEN jsonb_build_object(
  'causeKind',CASE WHEN e.event_type='HANDOVER_CONFIRMED' THEN 'OUTBOUND_HANDOVER' WHEN e.event_type IN('DEPARTED','ARRIVED') THEN 'TRANSPORT_EVENT' ELSE 'RECEIVING_RECEIPT' END,
  'causeId',coalesce(e.transport_event_id,e.receiving_receipt_id,e.movement_id)) ELSE '{}'::JSONB END)) ORDER BY e.position),'[]'::JSONB),max(e.position),(SELECT count(*)>p_limit FROM bounded)
 INTO items,last_position,more FROM page e;
 RETURN jsonb_build_object('items',items,'nextPosition',CASE WHEN more THEN last_position END);
END $$;



DO $$ DECLARE routine REGPROCEDURE;BEGIN
 FOR routine IN SELECT f.oid::REGPROCEDURE FROM pg_proc f JOIN pg_namespace n ON n.oid=f.pronamespace WHERE n.nspname='dispatch'
  AND(f.proname LIKE 'linehaul_transport_%' OR f.proname LIKE 'linehaul_receiving_%' OR f.proname LIKE 'linehaul_lifecycle_%'
   OR f.proname IN('linehaul_validate_transport_command','linehaul_validate_receiving_command','linehaul_complete_transport','linehaul_complete_receiving','check_linehaul_receiving_rows')) LOOP
  EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC,%I',routine,'${runtimeRole}');
 END LOOP;
END $$;
GRANT EXECUTE ON FUNCTION dispatch.linehaul_transport_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB),
 dispatch.linehaul_transport_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,TEXT,JSONB),
 dispatch.linehaul_receiving_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB),
 dispatch.linehaul_receiving_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,TEXT,JSONB) TO "${runtimeRole}";
