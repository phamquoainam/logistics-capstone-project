-- Approved source/test assembly ONLY, OUTSIDE Flyway. After private-storage,
-- native-read and custody-extension. No shared-target deployment authority.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

CREATE FUNCTION dispatch.station_release_validate_command(p_operation TEXT,p_input JSONB) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE assignment UUID;parcel UUID;shipment UUID;expected BIGINT;
BEGIN
 IF p_operation IS NULL OR p_operation NOT IN('SCAN','CONFIRM') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
  OR pg_column_size(p_input)>65536 OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k)
   IS DISTINCT FROM ARRAY['assignmentId','barcode','expectedVersion','loadChecked','parcelId','shipmentId']::TEXT[] THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 BEGIN
  IF jsonb_typeof(p_input->'assignmentId') IS DISTINCT FROM 'string' OR jsonb_typeof(p_input->'expectedVersion') IS DISTINCT FROM 'number'
   OR p_input->>'expectedVersion' !~ '^[1-9][0-9]{0,15}$' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  assignment:=(p_input->>'assignmentId')::UUID;expected:=(p_input->>'expectedVersion')::BIGINT;
  IF assignment IS NULL OR assignment='00000000-0000-0000-0000-000000000000'::UUID
   OR assignment::TEXT IS DISTINCT FROM p_input->>'assignmentId' OR expected NOT BETWEEN 1 AND 9007199254740991 THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  IF p_operation='SCAN' THEN
   IF jsonb_typeof(p_input->'parcelId') IS DISTINCT FROM 'string' OR jsonb_typeof(p_input->'shipmentId') IS DISTINCT FROM 'string'
    OR jsonb_typeof(p_input->'barcode') IS DISTINCT FROM 'string' OR jsonb_typeof(p_input->'loadChecked') IS DISTINCT FROM 'null'
    OR p_input->>'barcode' !~ '^AP-P-[0-9a-f]{32}$' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   parcel:=(p_input->>'parcelId')::UUID;shipment:=(p_input->>'shipmentId')::UUID;
   IF parcel IS NULL OR shipment IS NULL OR parcel='00000000-0000-0000-0000-000000000000'::UUID
    OR shipment='00000000-0000-0000-0000-000000000000'::UUID OR parcel::TEXT IS DISTINCT FROM p_input->>'parcelId'
    OR shipment::TEXT IS DISTINCT FROM p_input->>'shipmentId' OR p_input->>'barcode'<>'AP-P-'||replace(parcel::TEXT,'-','') THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  ELSE
   IF jsonb_typeof(p_input->'parcelId') IS DISTINCT FROM 'null' OR jsonb_typeof(p_input->'shipmentId') IS DISTINCT FROM 'null'
    OR jsonb_typeof(p_input->'barcode') IS DISTINCT FROM 'null' OR p_input->'loadChecked' IS DISTINCT FROM 'true'::JSONB THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  END IF;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_validate_command(TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.station_release_workspace(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_side TEXT,p_assignment UUID)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE a dispatch.delivery_assignment;movement dispatch.custody_movement;items JSONB;scans UUID[];courier_confirmed BOOLEAN;ops_confirmed BOOLEAN;BEGIN
 PERFORM dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,p_side);
 SELECT * INTO a FROM dispatch.delivery_assignment WHERE id=p_assignment ORDER BY version DESC LIMIT 1;
 IF a.id IS NULL OR a.site_id<>p_site OR a.environment<>p_environment OR a.state<>'ASSIGNED'
  OR(p_side IN('COURIER','DELIVERY') AND a.courier_id<>p_actor) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 SELECT coalesce(jsonb_agg(jsonb_build_object('binding',jsonb_build_object('parcelId',i.parcel_id,'shipmentId',i.shipment_id),'custodyVersion',i.custody_version) ORDER BY i.parcel_id),'[]'::JSONB)
 INTO items FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version;
 IF jsonb_array_length(items)=0 THEN RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 SELECT * INTO movement FROM dispatch.custody_movement WHERE movement_kind='STATION_DELIVERY_RELEASE' AND delivery_assignment_id=a.id AND delivery_assignment_version=a.version;
 SELECT coalesce(array_agg(s.parcel_id ORDER BY s.parcel_id),'{}'::UUID[]) INTO scans FROM dispatch.delivery_release_scan s
  WHERE s.assignment_id=a.id AND s.assignment_version=a.version AND s.site_id=p_site AND s.actor_id=p_actor
   AND s.session_id=p_session AND s.security_version=p_auth AND s.environment=p_environment AND s.side=p_side;
 courier_confirmed:=movement.id IS NOT NULL OR EXISTS(SELECT 1 FROM dispatch.delivery_release_confirmation c WHERE c.assignment_id=a.id AND c.assignment_version=a.version
  AND c.side='COURIER' AND c.actor_id=a.courier_id AND c.site_id=p_site AND c.environment=p_environment
  AND identity.linehaul_courier_session_bound(c.actor_id,c.session_id,c.security_version,c.environment));
 ops_confirmed:=movement.id IS NOT NULL;
 RETURN jsonb_build_object('load',jsonb_build_object('reference',jsonb_build_object('assignmentId',a.id,'assignmentVersion',a.version),'siteId',a.site_id,'courierId',a.courier_id,'items',items),
  'side',p_side,'scans',jsonb_build_object('parcelIds',to_jsonb(scans)),'courierConfirmed',courier_confirmed,'opsConfirmed',ops_confirmed,
  'completed',CASE WHEN movement.id IS NOT NULL THEN jsonb_build_object('movementId',movement.id,'confirmedAt',movement.occurred_at) ELSE NULL END,
  'canConfirm',movement.id IS NULL AND cardinality(scans)=jsonb_array_length(items) AND(p_side='COURIER' OR courier_confirmed)
   AND NOT EXISTS(SELECT 1 FROM dispatch.delivery_release_confirmation c WHERE c.assignment_id=a.id AND c.assignment_version=a.version AND c.actor_id=p_actor AND c.session_id=p_session AND c.side=p_side));
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_workspace(UUID,UUID,BIGINT,TEXT,UUID,TEXT,UUID) FROM PUBLIC,"${runtimeRole}";

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_operation_permission;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM',
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM'));
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM'));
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
 (operation IN('RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') AND permission='DELIVERY_LOAD_CONFIRM'));
DROP INDEX dispatch.linehaul_courier_operation_key;
CREATE UNIQUE INDEX linehaul_courier_operation_key ON dispatch.station_command_receipt(actor_id,operation_key)
 WHERE operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM','TRANSPORT_DEPART','TRANSPORT_ARRIVE','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM');

CREATE FUNCTION dispatch.station_release_complete_command(p_receipt dispatch.station_command_receipt) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE command_side TEXT;command_operation TEXT;scan dispatch.delivery_release_scan;confirmation dispatch.delivery_release_confirmation;
 a dispatch.delivery_assignment;expected BIGINT;actual BIGINT;BEGIN
 command_side:=CASE WHEN p_receipt.operation IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM') THEN 'OPS'
  WHEN p_receipt.operation IN('RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') THEN 'COURIER' END;
 command_operation:=CASE WHEN p_receipt.operation IN('RELEASE_OPS_SCAN','RELEASE_COURIER_SCAN') THEN 'SCAN'
  WHEN p_receipt.operation IN('RELEASE_OPS_CONFIRM','RELEASE_COURIER_CONFIRM') THEN 'CONFIRM' END;
 IF command_side IS NULL OR command_operation IS NULL OR p_receipt.permission IS DISTINCT FROM (CASE command_side WHEN 'OPS' THEN 'DELIVERY_RELEASE' ELSE 'DELIVERY_LOAD_CONFIRM' END) THEN
  RAISE EXCEPTION 'STATION_RELEASE_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_release_admit(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_receipt.site_id,command_side);
 PERFORM dispatch.station_release_validate_command(command_operation,p_receipt.facts->'command');
 IF p_receipt.input_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array('STATION_RELEASE_V1',p_receipt.actor_id,p_receipt.site_id,p_receipt.environment,command_side,command_operation,p_receipt.facts->'command')::TEXT,'UTF8'))
  OR (p_receipt.facts->'command'->>'assignmentId')::UUID IS DISTINCT FROM p_receipt.target_id
  OR (p_receipt.facts->'command'->>'expectedVersion')::BIGINT IS DISTINCT FROM p_receipt.result_version THEN
  RAISE EXCEPTION 'STATION_RELEASE_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 SELECT * INTO a FROM dispatch.delivery_assignment WHERE id=p_receipt.target_id ORDER BY version DESC LIMIT 1;
 IF a.id IS NULL OR a.version<>p_receipt.result_version OR a.site_id<>p_receipt.site_id OR a.environment<>p_receipt.environment OR a.state<>'ASSIGNED'
  OR(command_side='COURIER' AND a.courier_id<>p_receipt.actor_id) THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF command_operation='SCAN' THEN
  SELECT * INTO scan FROM dispatch.delivery_release_scan s WHERE s.actor_id=p_receipt.actor_id AND s.site_id=p_receipt.site_id AND s.operation_key=p_receipt.operation_key AND s.xmin::TEXT=pg_current_xact_id()::TEXT;
  IF scan.id IS NULL OR ROW(scan.assignment_id,scan.assignment_version,scan.session_id,scan.security_version,scan.environment,scan.side,scan.observed_at)
   IS DISTINCT FROM ROW(a.id,a.version,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,command_side,p_receipt.created_at)
   OR scan.parcel_id IS DISTINCT FROM(p_receipt.facts->'command'->>'parcelId')::UUID OR scan.shipment_id IS DISTINCT FROM(p_receipt.facts->'command'->>'shipmentId')::UUID
   OR scan.scan_value IS DISTINCT FROM p_receipt.facts->'command'->>'barcode'
   OR NOT EXISTS(SELECT 1 FROM dispatch.delivery_assignment_item i JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id
    JOIN dispatch.carrier_site site ON site.id=a.site_id WHERE i.assignment_id=a.id AND i.assignment_version=a.version AND i.parcel_id=scan.parcel_id
     AND i.shipment_id=scan.shipment_id AND i.custody_version=scan.custody_version AND c.current_holder_kind='SITE' AND c.current_site_code=site.code AND c.custody_version=scan.custody_version) THEN
   RAISE EXCEPTION 'STATION_RELEASE_SCAN_REQUIRED' USING ERRCODE='23514';END IF;
 ELSE
  SELECT * INTO confirmation FROM dispatch.delivery_release_confirmation c WHERE c.actor_id=p_receipt.actor_id AND c.site_id=p_receipt.site_id AND c.operation_key=p_receipt.operation_key AND c.xmin::TEXT=pg_current_xact_id()::TEXT;
  IF confirmation.id IS NULL OR ROW(confirmation.assignment_id,confirmation.assignment_version,confirmation.session_id,confirmation.security_version,confirmation.environment,confirmation.side,confirmation.confirmed_at)
   IS DISTINCT FROM ROW(a.id,a.version,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,command_side,p_receipt.created_at) OR NOT confirmation.load_checked THEN
   RAISE EXCEPTION 'STATION_RELEASE_CONFIRMATION_REQUIRED' USING ERRCODE='23514';END IF;
  SELECT count(*) INTO expected FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version;
  SELECT count(*) INTO actual FROM dispatch.delivery_release_scan s JOIN dispatch.delivery_assignment_item i ON i.assignment_id=s.assignment_id AND i.assignment_version=s.assignment_version
   AND i.parcel_id=s.parcel_id AND i.shipment_id=s.shipment_id AND i.custody_version=s.custody_version
   WHERE s.id=ANY(confirmation.scan_ids) AND s.actor_id=confirmation.actor_id AND s.session_id=confirmation.session_id AND s.security_version=confirmation.security_version
    AND s.environment=confirmation.environment AND s.site_id=confirmation.site_id AND s.side=confirmation.side AND s.observed_at<=confirmation.confirmed_at;
  IF expected=0 OR cardinality(confirmation.scan_ids)<>expected OR actual<>expected THEN RAISE EXCEPTION 'STATION_RELEASE_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
  IF command_side='OPS' THEN PERFORM dispatch.station_release_require_movement((p_receipt.facts->>'movementId')::UUID,TRUE);
  ELSE
   IF p_receipt.facts->>'movementId' IS NOT NULL THEN RAISE EXCEPTION 'COURIER_CANNOT_MOVE_CUSTODY' USING ERRCODE='23514';END IF;
   PERFORM dispatch.station_release_pending_snapshot(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_receipt.site_id,command_side,a.id);
  END IF;
 END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit audit WHERE audit.id=p_receipt.audit_id AND
  ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
  IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at)) THEN
  RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
 IF p_receipt.result->'workspace' IS DISTINCT FROM dispatch.station_release_workspace(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_receipt.site_id,command_side,a.id)
  OR p_receipt.result->'receipt' IS DISTINCT FROM jsonb_build_object('operationId',p_receipt.operation_key,'assignmentId',a.id,'operation',command_operation,'assignmentVersion',a.version,'replayed',FALSE) THEN
  RAISE EXCEPTION 'STATION_RELEASE_RESULT_REQUIRED' USING ERRCODE='23514';END IF;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_complete_command(dispatch.station_command_receipt) FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.check_station_release_rows() RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE receipt dispatch.station_command_receipt;BEGIN
 SELECT * INTO receipt FROM dispatch.station_command_receipt r WHERE r.actor_id=NEW.actor_id AND r.site_id=NEW.site_id AND r.operation_key=NEW.operation_key AND r.xmin::TEXT=pg_current_xact_id()::TEXT;
 IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'STATION_RELEASE_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_release_complete_command(receipt);RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION dispatch.check_station_release_rows() FROM PUBLIC,"${runtimeRole}";
CREATE CONSTRAINT TRIGGER delivery_release_scan_complete AFTER INSERT ON dispatch.delivery_release_scan DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_station_release_rows();
CREATE CONSTRAINT TRIGGER delivery_release_confirmation_complete AFTER INSERT ON dispatch.delivery_release_confirmation DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.check_station_release_rows();

CREATE FUNCTION dispatch.station_release_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_request UUID,p_environment TEXT,p_side TEXT,p_site UUID,p_key UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE a dispatch.delivery_assignment;receipt dispatch.station_command_receipt;scan dispatch.delivery_release_scan;
 courier_confirmation dispatch.delivery_release_confirmation;selected UUID[];expected BIGINT;actual BIGINT;command_name TEXT;action_permission TEXT;
 h BYTEA;stamp TIMESTAMPTZ;record_id UUID;audit_id UUID;movement_id UUID;result JSONB;snapshot JSONB;BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF p_side IS NULL OR p_side NOT IN('OPS','COURIER') OR p_environment IS NULL OR p_environment NOT IN('LOCAL','TEST')
  OR(p_side='OPS' AND NOT coalesce(identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment),FALSE))
  OR(p_side='COURIER' AND NOT coalesce(identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment),FALSE)) THEN
  RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 IF p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000'::UUID OR p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000'::UUID THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_release_validate_command(p_operation,p_input);
 command_name:='RELEASE_'||p_side||'_'||p_operation;action_permission:=CASE p_side WHEN 'OPS' THEN 'DELIVERY_RELEASE' ELSE 'DELIVERY_LOAD_CONFIRM' END;
 IF p_side='COURIER' THEN
  SELECT * INTO receipt FROM dispatch.station_command_receipt r WHERE r.actor_id=p_actor AND r.operation_key=p_key;
  IF receipt.operation_key IS NOT NULL THEN p_site:=receipt.site_id;
  ELSE
   SELECT site_id INTO p_site FROM dispatch.delivery_assignment candidate WHERE candidate.id=(p_input->>'assignmentId')::UUID AND candidate.courier_id=p_actor AND candidate.environment=p_environment
    AND candidate.version=(SELECT max(current_row.version) FROM dispatch.delivery_assignment current_row WHERE current_row.id=candidate.id) AND candidate.state='ASSIGNED';
   IF p_site IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  END IF;
 END IF;
 PERFORM dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,p_side);
 PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.station_release_command/v1:'||p_actor::TEXT||':'||p_key::TEXT,0));
 h:=sha256(convert_to(jsonb_build_array('STATION_RELEASE_V1',p_actor,p_site,p_environment,p_side,p_operation,p_input)::TEXT,'UTF8'));
 SELECT * INTO receipt FROM dispatch.station_command_receipt r WHERE r.actor_id=p_actor AND r.site_id=p_site AND r.operation_key=p_key;
 IF receipt.operation_key IS NOT NULL THEN
  IF receipt.operation<>command_name OR receipt.environment<>p_environment OR receipt.input_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('result',jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB));
 END IF;
 -- Native prefix precedes original registry/assignment locks. Original Orders
 -- routing/restriction/terminal callbacks are orchestrated by the owning workflow.
 PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment_site/v1:'||p_environment||':'||p_site::TEXT,0));
 PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment/v1:'||(p_input->>'assignmentId'),0));
 SELECT * INTO a FROM dispatch.delivery_assignment WHERE id=(p_input->>'assignmentId')::UUID ORDER BY version DESC LIMIT 1;
 IF a.id IS NULL OR a.site_id<>p_site OR a.environment<>p_environment OR a.state<>'ASSIGNED' OR(p_side='COURIER' AND a.courier_id<>p_actor) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF a.version<>(p_input->>'expectedVersion')::BIGINT THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 snapshot:=dispatch.station_release_pending_snapshot(p_actor,p_session,p_auth,p_environment,p_site,p_side,a.id);
 IF EXISTS(SELECT 1 FROM dispatch.delivery_release_confirmation c WHERE c.assignment_id=a.id AND c.assignment_version=a.version AND c.actor_id=p_actor AND c.session_id=p_session AND c.side=p_side) THEN
  RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();record_id:=gen_random_uuid();audit_id:=gen_random_uuid();
 IF p_operation='SCAN' THEN
  IF EXISTS(SELECT 1 FROM dispatch.delivery_release_scan s WHERE s.assignment_id=a.id AND s.assignment_version=a.version AND s.actor_id=p_actor AND s.session_id=p_session AND s.side=p_side AND s.parcel_id=(p_input->>'parcelId')::UUID) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  INSERT INTO dispatch.delivery_release_scan(id,assignment_id,assignment_version,site_id,actor_id,session_id,security_version,environment,side,parcel_id,shipment_id,custody_version,scan_value,operation_key,observed_at)
   SELECT record_id,a.id,a.version,p_site,p_actor,p_session,p_auth,p_environment,p_side,i.parcel_id,i.shipment_id,i.custody_version,p_input->>'barcode',p_key,stamp
    FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version AND i.parcel_id=(p_input->>'parcelId')::UUID AND i.shipment_id=(p_input->>'shipmentId')::UUID;
  IF NOT FOUND THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 ELSE
  SELECT count(*) INTO expected FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version;
  SELECT coalesce(array_agg(s.id ORDER BY s.parcel_id),'{}'::UUID[]),count(*) INTO selected,actual FROM dispatch.delivery_release_scan s JOIN dispatch.delivery_assignment_item i
   ON i.assignment_id=s.assignment_id AND i.assignment_version=s.assignment_version AND i.parcel_id=s.parcel_id AND i.shipment_id=s.shipment_id AND i.custody_version=s.custody_version
   WHERE s.assignment_id=a.id AND s.assignment_version=a.version AND s.actor_id=p_actor AND s.session_id=p_session AND s.security_version=p_auth AND s.site_id=p_site AND s.environment=p_environment AND s.side=p_side;
  IF expected=0 OR actual<>expected THEN RAISE EXCEPTION 'STATION_RELEASE_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
  IF p_side='OPS' THEN
   SELECT * INTO courier_confirmation FROM dispatch.delivery_release_confirmation c WHERE c.assignment_id=a.id AND c.assignment_version=a.version AND c.site_id=p_site AND c.environment=p_environment AND c.side='COURIER'
    AND c.actor_id=a.courier_id AND c.actor_id<>p_actor AND c.xmin::TEXT<>pg_current_xact_id()::TEXT
    AND identity.linehaul_courier_session_bound(c.actor_id,c.session_id,c.security_version,c.environment) ORDER BY c.confirmed_at DESC,c.id LIMIT 1;
   IF courier_confirmation.id IS NULL THEN RAISE EXCEPTION 'COURIER_CONFIRMATION_REQUIRED' USING ERRCODE='23514';END IF;
   PERFORM dispatch.station_release_admit(courier_confirmation.actor_id,courier_confirmation.session_id,courier_confirmation.security_version,p_environment,p_site,'COURIER');
  END IF;
  INSERT INTO dispatch.delivery_release_confirmation VALUES(record_id,a.id,a.version,p_site,p_actor,p_session,p_auth,p_environment,p_side,selected,TRUE,p_key,stamp);
  IF p_side='OPS' THEN
   movement_id:=gen_random_uuid();
   INSERT INTO dispatch.custody_movement(id,origin_site_id,driver_id,environment,occurred_at,movement_kind,delivery_assignment_id,delivery_assignment_version,release_ops_confirmation_id,release_courier_confirmation_id)
    VALUES(movement_id,p_site,a.courier_id,p_environment,stamp,'STATION_DELIVERY_RELEASE',a.id,a.version,record_id,courier_confirmation.id);
   INSERT INTO dispatch.custody_movement_item SELECT movement_id,i.parcel_id,i.shipment_id,i.custody_version,i.custody_version+1 FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version;
   UPDATE dispatch.pilot_custody held SET current_holder_kind='COURIER',current_site_code=NULL,current_courier_id=a.courier_id,custody_version=held.custody_version+1,current_movement_id=movement_id
    FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version AND held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id;
  END IF;
 END IF;
 result:=jsonb_build_object('workspace',dispatch.station_release_workspace(p_actor,p_session,p_auth,p_environment,p_site,p_side,a.id),
  'receipt',jsonb_build_object('operationId',p_key,'assignmentId',a.id,'operation',p_operation,'assignmentVersion',a.version,'replayed',FALSE));
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_request,p_environment,command_name,action_permission,h,a.id,a.version,result,jsonb_build_object('command',p_input,'movementId',movement_id),audit_id,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(audit_id,p_actor,p_site,p_key,p_session,p_auth,p_request,command_name,a.id,a.version,h,stamp);
 RETURN jsonb_build_object('result',result);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_command(UUID,UUID,BIGINT,UUID,TEXT,TEXT,UUID,UUID,TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.delivery_release_ops_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,JSONB) RETURNS JSONB LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT dispatch.station_release_command($1,$2,$3,$4,$5,'OPS',$6,$7,$8,$9) $$;
CREATE FUNCTION dispatch.delivery_release_courier_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,TEXT,JSONB) RETURNS JSONB LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog AS $$
 SELECT dispatch.station_release_command($1,$2,$3,$4,$5,'COURIER',NULL,$6,$7,$8) $$;
REVOKE ALL ON FUNCTION dispatch.delivery_release_ops_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,JSONB),dispatch.delivery_release_courier_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.delivery_release_ops_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,UUID,TEXT,JSONB),dispatch.delivery_release_courier_command(UUID,UUID,BIGINT,UUID,TEXT,UUID,TEXT,JSONB) TO "${runtimeRole}";

-- Original V65 completion body retained below the bounded release branch.
CREATE OR REPLACE FUNCTION dispatch.check_station_command_completion() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;r dispatch.station_manifest_revision;items JSONB;ref JSONB;BEGIN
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

