-- Compatible original-site handover read after genuine transport/receiving.
-- No new Runtime EXECUTE/table/role/purpose/scope; V1-V65 remain unchanged.
DO $$ DECLARE owner_name NAME; BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin
  AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
 OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')
 THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

-- Immutable completed membership only. Never a statement about present custody
-- and never a replacement for the legacy actual-held source check.
CREATE FUNCTION dispatch.linehaul_handover_origin_source(p_trip UUID,p_environment TEXT)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;m dispatch.station_manifest;
 h dispatch.custody_movement;co dispatch.linehaul_handover_confirmation;cd dispatch.linehaul_handover_confirmation;
 expected_count INTEGER;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 IF t.id IS NULL OR t.state NOT IN('HANDOVER_CONFIRMED','IN_TRANSIT','ARRIVED','RECEIVING','RECEIVED')
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_handover_manifest(t.id);
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id AND trip_id=t.id;
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
 SELECT * INTO h FROM dispatch.custody_movement WHERE trip_id=t.id AND movement_kind='OUTBOUND_HANDOVER';
 SELECT * INTO co FROM dispatch.linehaul_handover_confirmation WHERE id=h.ops_confirmation_id;
 SELECT * INTO cd FROM dispatch.linehaul_handover_confirmation WHERE id=h.driver_confirmation_id;
 IF a.id IS NULL OR m.id IS NULL OR h.id IS NULL OR co.id IS NULL OR cd.id IS NULL
  OR h.assignment_id<>a.id OR h.origin_site_id<>t.origin_site_id OR h.driver_id<>a.driver_id
  OR h.environment<>p_environment OR h.trip_version<>a.version+1 OR h.trip_version>t.version
  OR h.receiving_receipt_id IS NOT NULL OR h.occurred_at>t.updated_at
  OR ROW(co.trip_id,co.assignment_id,co.assignment_version,co.site_id,co.environment,co.side,co.seal_id)
   IS DISTINCT FROM ROW(t.id,a.id,a.version,t.origin_site_id,p_environment,'OPS'::TEXT,t.seal_id)
  OR ROW(cd.trip_id,cd.assignment_id,cd.assignment_version,cd.site_id,cd.environment,cd.side,cd.seal_id)
   IS DISTINCT FROM ROW(t.id,a.id,a.version,t.origin_site_id,p_environment,'COURIER'::TEXT,t.seal_id)
  OR cd.actor_id<>a.driver_id OR cd.vehicle_checked IS NOT TRUE OR cd.load_checked IS NOT TRUE
  OR co.confirmed_at>h.occurred_at OR cd.confirmed_at>h.occurred_at
  OR NOT EXISTS(SELECT 1 FROM dispatch.station_command_receipt r JOIN dispatch.station_command_audit audit ON audit.id=r.audit_id
    WHERE r.actor_id=co.actor_id AND r.site_id=co.site_id AND r.operation_key=co.operation_key
     AND r.operation='HANDOVER_OPS_CONFIRM' AND r.target_id=t.id AND r.environment=p_environment
     AND r.created_at=co.confirmed_at AND audit.actor_id=r.actor_id AND audit.operation_key=r.operation_key)
  OR NOT EXISTS(SELECT 1 FROM dispatch.station_command_receipt r JOIN dispatch.station_command_audit audit ON audit.id=r.audit_id
    WHERE r.actor_id=cd.actor_id AND r.site_id=cd.site_id AND r.operation_key=cd.operation_key
     AND r.operation='HANDOVER_COURIER_CONFIRM' AND r.target_id=t.id AND r.environment=p_environment
     AND r.created_at=cd.confirmed_at AND audit.actor_id=r.actor_id AND audit.operation_key=r.operation_key)
  OR NOT EXISTS(SELECT 1 FROM dispatch.station_command_receipt r
    WHERE r.target_id=t.id AND r.result_version=h.trip_version AND r.environment=p_environment
     AND r.operation IN('HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_CONFIRM')
     AND r.result#>>'{workspace,handover,movementId}'=h.id::TEXT)
 THEN RAISE EXCEPTION 'HANDOVER_COMMITTED_SOURCE_REQUIRED' USING ERRCODE='23514';END IF;
 SELECT count(*) INTO expected_count FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id;
 IF expected_count NOT BETWEEN 1 AND 200
  OR(SELECT count(*) FROM dispatch.custody_movement_item i WHERE i.movement_id=h.id)<>expected_count
  OR EXISTS(SELECT 1 FROM dispatch.station_manifest_item i LEFT JOIN dispatch.custody_movement_item moved
    ON moved.movement_id=h.id AND moved.parcel_id=i.parcel_id AND moved.shipment_id=i.shipment_id
    WHERE i.revision_id=m.revision_id AND moved.parcel_id IS NULL)
  OR EXISTS(SELECT 1 FROM dispatch.custody_movement_item moved LEFT JOIN dispatch.station_manifest_item i
    ON i.revision_id=m.revision_id AND i.parcel_id=moved.parcel_id AND i.shipment_id=moved.shipment_id
    WHERE moved.movement_id=h.id AND i.parcel_id IS NULL)
 THEN RAISE EXCEPTION 'HANDOVER_COMMITTED_SOURCE_REQUIRED' USING ERRCODE='23514';END IF;
END $$;
REVOKE ALL ON FUNCTION dispatch.linehaul_handover_origin_source(UUID,TEXT) FROM PUBLIC,"${runtimeRole}";


CREATE OR REPLACE FUNCTION dispatch.linehaul_handover_workspace(p_trip UUID,p_version BIGINT,p_actor UUID,p_session UUID,p_auth BIGINT,p_side TEXT,p_environment TEXT)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;r dispatch.linehaul_trip_revision;j JSONB;scans JSONB;seal BOOLEAN;confirmed BOOLEAN;completed JSONB;can_write BOOLEAN;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 SELECT * INTO r FROM dispatch.linehaul_trip_revision WHERE trip_id=t.id AND version=p_version;
 j:=dispatch.linehaul_trip_json(p_trip,p_version);
 SELECT coalesce(jsonb_agg(x.parcel_id ORDER BY x.parcel_id) FILTER(WHERE x.kind='PARCEL'),'[]'::JSONB),coalesce(bool_or(x.kind='SEAL'),FALSE)
  INTO scans,seal FROM dispatch.linehaul_handover_scan x WHERE x.trip_id=t.id AND x.assignment_id=r.assignment_id
   AND x.actor_id=p_actor AND x.session_id=p_session AND x.security_version=p_auth AND x.side=p_side;
 SELECT jsonb_build_object('movementId',cm.id,'tripVersion',cm.trip_version,'confirmedAt',cm.occurred_at)
  INTO completed FROM dispatch.custody_movement cm WHERE cm.trip_id=t.id AND cm.movement_kind='OUTBOUND_HANDOVER' AND cm.trip_version<=p_version;
 confirmed:=completed IS NOT NULL OR EXISTS(SELECT 1 FROM dispatch.linehaul_handover_confirmation c
  WHERE c.trip_id=t.id AND c.assignment_id=r.assignment_id AND c.side='COURIER'
   AND dispatch.linehaul_handover_courier_allowed(c.actor_id,c.session_id,c.security_version,p_environment,t.id,TRUE));
 can_write:=completed IS NULL AND(CASE WHEN p_side='OPS' THEN dispatch.linehaul_ops_allowed(p_actor,t.origin_site_id,p_environment,'TRANSFER_HANDOVER')
  ELSE dispatch.linehaul_handover_courier_allowed(p_actor,p_session,p_auth,p_environment,t.id,TRUE) END);
 RETURN jsonb_build_object('trip',j,'scans',jsonb_build_object('sealVerified',seal,'parcelIds',scans),'driverConfirmed',confirmed,'handover',completed,'canHandover',can_write);
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_handover_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_side TEXT,p_site UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;receipt dispatch.station_command_receipt;command JSONB;key UUID;op TEXT;h BYTEA;page_size INTEGER;after_id UUID;
 items JSONB:='[]'::JSONB;total BIGINT:=0;seen INTEGER:=0;last_id UUID;next_id UUID;BEGIN
 PERFORM dispatch.linehaul_handover_admit(p_actor,p_session,p_auth,p_environment,p_side,p_site,p_operation IN('COMMAND','REPLAY'));
 IF p_operation IS NULL OR p_operation NOT IN('LIST','DETAIL','LIFECYCLE_DETAIL','COMMAND','REPLAY') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation IN('COMMAND','REPLAY') THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM
   (CASE WHEN p_operation='COMMAND' THEN ARRAY['key'] ELSE ARRAY['command','key','operation'] END)::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  key:=(p_input->>'key')::UUID;IF key IS NULL OR key='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  IF p_operation='REPLAY' THEN command:=p_input->'command';op:=p_input->>'operation';PERFORM dispatch.linehaul_handover_validate(op,command,p_side);
   t:=dispatch.linehaul_handover_trip(p_actor,p_session,p_auth,p_environment,p_side,p_site,(command->>'tripId')::UUID,TRUE);
  END IF;
  SELECT x.* INTO receipt FROM dispatch.station_command_receipt x WHERE x.actor_id=p_actor AND x.operation_key=key
   AND(p_side='COURIER' AND x.operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM') OR p_side='OPS' AND x.site_id=p_site AND x.operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM'));
  IF receipt.operation_key IS NOT NULL THEN
   t:=dispatch.linehaul_handover_trip(p_actor,p_session,p_auth,p_environment,p_side,p_site,receipt.target_id,TRUE);
   IF p_operation='REPLAY' THEN
    h:=sha256(convert_to(jsonb_build_array('LINEHAUL_HANDOVER_V1',p_side,p_actor,t.origin_site_id,op,command)::TEXT,'UTF8'));
    IF receipt.operation<>'HANDOVER_'||p_side||'_'||op OR receipt.input_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
    RETURN jsonb_build_object('result',jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB),'route',NULL);
   END IF;
   RETURN jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB);
  END IF;
  IF p_operation='COMMAND' THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('result',NULL,'route',(dispatch.linehaul_handover_manifest(t.id))->'route');
 ELSIF p_operation='LIFECYCLE_DETAIL' THEN
  IF p_side<>'OPS' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['tripId']::TEXT[]
   OR jsonb_typeof(p_input->'tripId') IS DISTINCT FROM 'string'
   OR p_input->>'tripId' !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
   OR p_input->>'tripId'='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  t:=dispatch.linehaul_handover_trip(p_actor,p_session,p_auth,p_environment,p_side,p_site,(p_input->>'tripId')::UUID,FALSE);
  IF t.state='ASSIGNED' THEN PERFORM dispatch.linehaul_handover_current_source(t.id,p_environment);
  ELSE PERFORM dispatch.linehaul_handover_origin_source(t.id,p_environment);END IF;
  RETURN dispatch.linehaul_handover_workspace(t.id,t.version,p_actor,p_session,p_auth,p_side,p_environment);
 ELSIF p_operation='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['tripId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  t:=dispatch.linehaul_handover_trip(p_actor,p_session,p_auth,p_environment,p_side,p_site,(p_input->>'tripId')::UUID,FALSE);
  PERFORM dispatch.linehaul_handover_current_source(t.id,p_environment);
  RETURN dispatch.linehaul_handover_workspace(t.id,t.version,p_actor,p_session,p_auth,p_side,p_environment);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 page_size:=(p_input->>'limit')::INTEGER;after_id:=(p_input->>'after')::UUID;
 IF page_size IS NULL OR page_size NOT BETWEEN 1 AND 50 OR after_id='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_side='COURIER' AND(SELECT count(DISTINCT g.site_id) FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.permission='LINEHAUL_TRIP_READ'
  AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()
  AND EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=g.site_id AND a.permission='SITE_READ' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()))<2
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id
  WHERE(p_side='OPS' AND lt.origin_site_id=p_site OR p_side='COURIER' AND a.driver_id=p_actor) ORDER BY lt.id LOOP
  IF p_side='COURIER' AND NOT dispatch.linehaul_handover_courier_allowed(p_actor,p_session,p_auth,p_environment,t.id,FALSE) THEN CONTINUE;END IF;
  total:=total+1;IF after_id IS NULL OR t.id>after_id THEN seen:=seen+1;IF seen<=page_size THEN items:=items||jsonb_build_array(dispatch.linehaul_trip_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;END IF;
 END LOOP;
 IF p_side='OPS' THEN RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id,'canHandover',dispatch.linehaul_ops_allowed(p_actor,p_site,p_environment,'TRANSFER_HANDOVER'));END IF;
 RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id);
END $$;
