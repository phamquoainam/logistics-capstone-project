-- V81: close legacy Handover/Transport/Receiving pagination gaps after actual reroute.
-- Accepted bb5 SOURCE/TEST; same three existing function OIDs/signatures/owners/ACLs.
-- No new function/EXECUTE/table/column/IAM/policy/flag, physical mutation or activation.
DO $$ DECLARE owner_name NAME;f RECORD;BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper
   AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')
 THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
 FOR f IN SELECT p.*,n.nspowner FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE p.oid IN(
  'dispatch.linehaul_handover_read(uuid,uuid,bigint,text,text,uuid,text,jsonb)'::regprocedure,
  'dispatch.linehaul_transport_read(uuid,uuid,bigint,text,text,jsonb)'::regprocedure,
  'dispatch.linehaul_receiving_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure)
 LOOP
  IF f.proowner<>f.nspowner OR f.proconfig IS DISTINCT FROM ARRAY['search_path=pg_catalog']::TEXT[]
   OR f.prosecdef IS DISTINCT FROM(f.proname<>'linehaul_handover_read')
   OR EXISTS(SELECT 1 FROM aclexplode(coalesce(f.proacl,acldefault('f',f.proowner)))a WHERE a.grantee=0 AND a.privilege_type='EXECUTE')
  THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
 END LOOP;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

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
 -- The old projection has no effective-leg field. Deny the whole scoped list
 -- before pagination, including a cursor past the diverted Trip.
 PERFORM dispatch.linehaul_reroute_legacy_guard(CASE WHEN p_side='COURIER' THEN p_actor END,
  CASE WHEN p_side='OPS' THEN p_site END,p_input,TRUE);
 FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id
  WHERE(p_side='OPS' AND lt.origin_site_id=p_site OR p_side='COURIER' AND a.driver_id=p_actor) ORDER BY lt.id LOOP
  IF p_side='COURIER' AND NOT dispatch.linehaul_handover_courier_allowed(p_actor,p_session,p_auth,p_environment,t.id,FALSE) THEN CONTINUE;END IF;
  total:=total+1;IF after_id IS NULL OR t.id>after_id THEN seen:=seen+1;IF seen<=page_size THEN items:=items||jsonb_build_array(dispatch.linehaul_trip_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;END IF;
 END LOOP;
 IF p_side='OPS' THEN RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id,'canHandover',dispatch.linehaul_ops_allowed(p_actor,p_site,p_environment,'TRANSFER_HANDOVER'));END IF;
 RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id);
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_transport_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_mode TEXT,p_input JSONB)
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
 -- Existing native phase grant checks above precede data-dependent availability.
 PERFORM dispatch.linehaul_reroute_legacy_guard(p_actor,NULL,p_input,TRUE);
 FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id WHERE a.driver_id=p_actor ORDER BY lt.id LOOP
  IF NOT dispatch.linehaul_transport_allowed(p_actor,p_session,p_auth,p_environment,t.id) THEN CONTINUE;END IF;
  total:=total+1;
  IF after_id IS NULL OR t.id>after_id THEN
   seen:=seen+1;IF seen<=page_size THEN items:=items||jsonb_build_array(dispatch.linehaul_lifecycle_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;
  END IF;
 END LOOP;
 RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id);
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_receiving_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB)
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
 -- Validate both original and approved receiver scope before the legacy WHERE
 -- predicate could disguise a diverted incoming Trip as a checked empty source.
 PERFORM dispatch.linehaul_reroute_legacy_guard(NULL,p_site,p_input,TRUE);
 SELECT count(*) INTO total FROM dispatch.linehaul_trip trip WHERE trip.destination_site_id=p_site;
 FOR t IN SELECT trip.* FROM dispatch.linehaul_trip trip WHERE trip.destination_site_id=p_site AND(after_id IS NULL OR trip.id>after_id) ORDER BY trip.id LIMIT page_size+1 LOOP
  seen:=seen+1;IF seen<=page_size THEN items:=items||jsonb_build_array(dispatch.linehaul_lifecycle_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;
 END LOOP;
 RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id);
END $$;
